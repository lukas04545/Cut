package app.cut.media

import android.content.Context
import android.media.Image
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import app.cut.core.CropPath
import app.cut.core.CropPlanner
import app.cut.core.Face
import app.cut.core.FaceFrame
import app.cut.core.ShotDetector
import app.cut.data.Clip
import app.cut.data.Project
import app.cut.data.Store
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

const val OUTPUT_WIDTH = 1080
const val OUTPUT_HEIGHT = 1920
private const val OUTPUT_ASPECT = OUTPUT_WIDTH.toFloat() / OUTPUT_HEIGHT

/** Fraction of the source width that a full-height vertical crop covers; 1 if the source is already that narrow. */
val Project.cropWidth get() = minOf(1f, OUTPUT_ASPECT * height / width)

/** Works out how the crop should follow the speakers. The result is cached, so preview and export always agree. */
object Framer {
    private const val SAMPLE_US = 200_000L
    private val lock = Mutex()

    suspend fun cropPath(context: Context, project: Project, clip: Clip, onProgress: (Float) -> Unit = {}): CropPath {
        if (project.cropWidth >= 1f) return CropPath.CENTER
        return lock.withLock {
            val file = File(Store.dir(project.id), "crop-${clip.startMs}-${clip.endMs}.json")
            withContext(Dispatchers.Default) {
                if (file.exists()) return@withContext Store.json.decodeFromString<CropPath>(file.readText())
                val frames = try {
                    scan(context, Uri.parse(project.uri), clip.startMs, clip.endMs, onProgress)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Some decoders cannot hand out readable frames. A centred crop is still a usable clip.
                    Log.w("Framer", "Face scan failed; centring", e)
                    return@withContext CropPath.CENTER
                }
                CropPlanner.plan(frames, project.cropWidth).also { Store.writeAtomically(file, Store.json.encodeToString(it)) }
            }
        }
    }

    private fun brightness(image: Image): IntArray {
        val plane = image.planes[0]
        return IntArray(32 * 18) { i ->
            val x = (i % 32 * 2 + 1) * image.width / 64
            val y = (i / 32 * 2 + 1) * image.height / 36
            plane.buffer.get(y * plane.rowStride + x * plane.pixelStride).toInt() and 0xFF
        }
    }

    private suspend fun scan(context: Context, uri: Uri, startMs: Long, endMs: Long, onProgress: (Float) -> Unit): List<FaceFrame> {
        val job = kotlin.coroutines.coroutineContext
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setMinFaceSize(0.06f)
                .build(),
        )
        val frames = ArrayList<FaceFrame>()
        val startUs = startMs * 1000
        val endUs = endMs * 1000
        var nextUs = startUs
        val shots = ShotDetector()
        var rotation = 0
        try {
            decodeTrack(
                context, uri, "video", startUs, endUs,
                configure = {
                    rotation = it.getInteger(MediaFormat.KEY_ROTATION, 0)
                    it.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                },
            ) { codec, index, info, _ ->
                job.ensureActive()
                if (info.presentationTimeUs < startUs) return@decodeTrack
                val image = codec.getOutputImage(index) ?: error("Decoder gives no readable image")
                val newShot = shots.isNewShot(brightness(image))
                if (info.presentationTimeUs < nextUs && !newShot) return@decodeTrack
                nextUs = info.presentationTimeUs + SAMPLE_US
                val sideways = rotation % 180 != 0
                val width = (if (sideways) image.height else image.width).toFloat()
                val height = (if (sideways) image.width else image.height).toFloat()
                val faces = Tasks.await(detector.process(InputImage.fromMediaImage(image, rotation))).map { face ->
                    val box = face.boundingBox
                    val nose = face.getLandmark(FaceLandmark.NOSE_BASE)?.position
                    val mouth = face.getLandmark(FaceLandmark.MOUTH_BOTTOM)?.position
                    Face(
                        centerX = (box.exactCenterX() / width).coerceIn(0f, 1f),
                        width = box.width() / width,
                        height = box.height() / height,
                        mouth = if (nose != null && mouth != null) (mouth.y - nose.y) / box.height() else null,
                    )
                }
                frames += FaceFrame((info.presentationTimeUs - startUs) / 1000, faces, newShot)
                onProgress(((info.presentationTimeUs - startUs).toFloat() / (endUs - startUs)).coerceIn(0f, 1f))
            }
        } finally {
            detector.close()
        }
        return frames
    }
}

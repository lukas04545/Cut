package app.cut.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.cut.core.CropPath
import app.cut.core.Word
import app.cut.data.Clip
import app.cut.data.Framing
import app.cut.data.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@UnstableApi
class Exporter(private val context: Context) {

    /** Renders the clip and returns its address in the gallery (Movies/Cut). */
    suspend fun export(project: Project, clip: Clip, words: List<Word>, path: CropPath, onProgress: (Float) -> Unit): Uri {
        val file = File(context.cacheDir, "export-${clip.id}.mp4")
        try {
            render(project, clip, words, path, file, onProgress)
            return withContext(Dispatchers.IO) { saveToGallery(file, clip) }
        } finally {
            file.delete()
        }
    }

    private suspend fun render(
        project: Project, clip: Clip, words: List<Word>, path: CropPath, file: File, onProgress: (Float) -> Unit,
    ): Unit = withContext(Dispatchers.Main) {
        val source = MediaItem.Builder()
            .setUri(project.uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clip.startMs).setEndPositionMs(clip.endMs).build(),
            )
            .build()
        val framing = when (clip.framing) {
            Framing.FOLLOW -> ReframeEffect(path)
            Framing.MANUAL -> ReframeEffect(CropPath(listOf(app.cut.core.CropKey(0, clip.manualX, true))))
            Framing.FIT -> ReframeEffect(null)
        }
        val overlay = OverlayEffect(listOf(TextOverlay(OverlayRenderer(clip, words))))
        val item = EditedMediaItem.Builder(source).setEffects(Effects(emptyList(), listOf(framing, overlay))).build()
        val composition = Composition.Builder(EditedMediaItemSequence.withAudioAndVideoFrom(listOf(item)))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(10_000_000).build())
            .build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoders)
            .build()

        val ticker = launch {
            val holder = ProgressHolder()
            while (isActive) {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                delay(300)
            }
        }
        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                transformer.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) = continuation.resume(Unit)

                    override fun onError(composition: Composition, result: ExportResult, exception: ExportException) =
                        continuation.resumeWithException(exception)
                })
                transformer.start(composition, file.path)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            transformer.cancel()
            throw e
        } finally {
            ticker.cancel()
        }
    }

    private fun saveToGallery(file: File, clip: Clip): Uri {
        val name = clip.title.replace(Regex("[^\\p{L}\\p{N} ]"), "").trim().take(60).ifEmpty { "Clip" }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Cut")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("The gallery refused the file")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Could not write to the gallery")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** One full-frame bitmap, redrawn only when a different word or caption is due. */
    private class TextOverlay(private val renderer: OverlayRenderer) : BitmapOverlay() {
        private val bitmap = Bitmap.createBitmap(OUTPUT_WIDTH, OUTPUT_HEIGHT, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(bitmap)
        private var shown: Any? = Unit

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val timeMs = presentationTimeUs / 1000
            val key = renderer.key(timeMs)
            if (key != shown) {
                bitmap.eraseColor(0)
                renderer.draw(canvas, timeMs)
                shown = key
            }
            return bitmap
        }
    }
}

package app.cut

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cut.core.ClipFinder
import app.cut.core.ClipLength
import app.cut.data.Clip
import app.cut.data.Framing
import app.cut.data.Language
import app.cut.data.Project
import app.cut.data.Store
import app.cut.media.Exporter
import app.cut.media.Framer
import app.cut.media.SpeechModels
import app.cut.media.Transcriber
import app.cut.media.VideoFiles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Runs the real pipeline, from recording to gallery, on a video with English speech that the app can read:
 * `adb shell am instrument -w -e video <path> app.cut.clips.test/androidx.test.runner.AndroidJUnitRunner`.
 * Skipped if no video is given.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PipelineTest {
    @Test fun recordingBecomesClip() = runBlocking {
        val path = InstrumentationRegistry.getArguments().getString("video")
        assumeTrue("needs -e video <path>", path != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = Uri.fromFile(File(path!!))
        val info = VideoFiles.read(context, uri)
        val project = Project(
            UUID.randomUUID().toString(), info.name, uri.toString(), info.durationMs, info.width, info.height,
            0, Language.ENGLISH, ClipLength.SHORT, false,
        )
        Store.add(project)
        try {
            val model = SpeechModels.ensure(context, Language.ENGLISH) {}
            val transcript = Transcriber(context, uri, model)
                .transcribe(info.durationMs, File(Store.dir(project.id), "chunks")) { log("transcribed $it") }
            log(transcript.words.joinToString(" ") { "${it.text}@${it.startMs}" })
            assertTrue(transcript.words.size > 5)

            val found = ClipFinder.find(transcript, ClipLength.SHORT).first().also { log("$it") }
            val clip = Clip(UUID.randomUUID().toString(), found.startMs, found.endMs, found.title, found.score, found.reasons)
            val crop = Framer.cropPath(context, project, clip).also { log("$it") }
            for (framing in listOf(Framing.FOLLOW, Framing.FIT)) {
                val saved = Exporter(context).export(project, clip.copy(framing = framing), transcript.words, crop) {}
                log("saved $framing $saved")
                val result = VideoFiles.read(context, saved)
                assertEquals(1080 to 1920, result.width to result.height)
                assertEquals((clip.endMs - clip.startMs).toDouble(), result.durationMs.toDouble(), 250.0)
            }
        } finally {
            Store.delete(project.id)
        }
    }

    private fun log(text: String) {
        Log.i("PipelineTest", text)
    }
}

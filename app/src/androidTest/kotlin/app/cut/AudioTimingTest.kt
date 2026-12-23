package app.cut

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cut.core.Chunk
import app.cut.media.decodeAudio
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Word timings are only right if audio decoded from the middle of a file starts exactly where it was asked to. */
@RunWith(AndroidJUnit4::class)
class AudioTimingTest {
    /** beeps.m4a is ten seconds of silence with beeps at 5.0–5.5 s and 8.0–8.25 s. */
    @Test fun midFileAudioIsAligned() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File(instrumentation.targetContext.cacheDir, "beeps.m4a")
        instrumentation.context.assets.open("beeps.m4a").use { input -> file.outputStream().use { input.copyTo(it) } }
        for ((from, to) in listOf(0L to 10_000L, 3_210L to 9_000L, 5_200L to 9_500L)) {
            val samples = ArrayList<Short>()
            decodeAudio(instrumentation.targetContext, Uri.fromFile(file), Chunk(0, from, to, from, to)) { samples += it }
            fun firstLoudMs(afterMs: Long) = from + samples.withIndex()
                .first { (i, s) -> from + i / 16 >= afterMs && abs(s.toInt()) > 3_000 }.index / 16
            assertEquals("length from $from", (to - from).toDouble(), samples.size / 16.0, 60.0)
            assertEquals("first beep from $from", maxOf(from, 5_000L).toDouble(), firstLoudMs(from).toDouble(), 30.0)
            assertEquals("second beep from $from", 8_000.0, firstLoudMs(7_000).toDouble(), 30.0)
        }
    }
}

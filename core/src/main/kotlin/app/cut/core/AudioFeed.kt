package app.cut.core

import kotlin.math.sqrt

/**
 * Streams interleaved PCM down to 16 kHz mono. Each output sample averages the input it spans, which is enough of a
 * low-pass filter for speech recognition.
 */
class Resampler(private val inputRate: Int, private val channels: Int) {
    private var position = 0L // input frames consumed
    private var produced = 0L
    private var sum = 0.0
    private var count = 0
    private var last = 0.0

    fun feed(pcm: ShortArray, length: Int, out: (Short) -> Unit) {
        var i = 0
        while (i + channels <= length) {
            var mono = 0.0
            for (c in 0 until channels) mono += pcm[i + c]
            mono /= channels
            i += channels
            sum += mono
            count++
            position++
            // Emit every output sample whose span ends at or before the input consumed so far.
            while ((produced + 1) * inputRate <= position * OUTPUT_RATE) {
                if (count > 0) last = sum / count
                out(last.toInt().coerceIn(-32768, 32767).toShort())
                sum = 0.0
                count = 0
                produced++
            }
        }
    }

    companion object {
        const val OUTPUT_RATE = 16_000
    }
}

/** Collects one loudness value per [Loudness.WINDOW_MS] of 16 kHz mono audio inside the chunk's own range. */
class LoudnessMeter(private val chunk: Chunk) {
    private val perWindow = Resampler.OUTPUT_RATE * Loudness.WINDOW_MS / 1000
    private val skip = (chunk.startMs - chunk.readStartMs) * Resampler.OUTPUT_RATE / 1000
    private val limit = (chunk.endMs - chunk.readStartMs) * Resampler.OUTPUT_RATE / 1000
    private var index = 0L
    private var energy = 0.0
    private var filled = 0
    private val values = ArrayList<Float>()

    fun add(sample: Short) {
        val at = index++
        if (at < skip || at >= limit) return
        val s = sample / 32768.0
        energy += s * s
        if (++filled == perWindow) flush()
    }

    fun finish(): List<Float> {
        if (filled > 0) flush()
        return values
    }

    private fun flush() {
        values += sqrt(energy / filled).toFloat()
        energy = 0.0
        filled = 0
    }
}

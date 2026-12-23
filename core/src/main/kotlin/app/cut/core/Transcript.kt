package app.cut.core

import kotlinx.serialization.Serializable

@Serializable
data class Word(val text: String, val startMs: Long, val endMs: Long)

/** Loudness of the audio track, one RMS value (0..1) per [windowMs]. */
@Serializable
data class Loudness(val windowMs: Int, val rms: List<Float>) {
    companion object {
        const val WINDOW_MS = 200
    }
}

@Serializable
data class Transcript(val words: List<Word>, val loudness: Loudness)

/** A run of words spoken without a noticeable pause: the smallest unit a clip may start or end on. */
data class Utterance(val firstWord: Int, val lastWord: Int, val startMs: Long, val endMs: Long, val text: String)

object Utterances {
    /** Recognisers stretch words into the pause after them, so a full stop often shows up as only a third of a second. */
    const val PAUSE_MS = 300L
    private const val MAX_MS = 12_000L

    fun split(words: List<Word>): List<Utterance> {
        val out = ArrayList<Utterance>()
        var from = 0
        for (i in words.indices) {
            val last = i == words.lastIndex
            if (last || words[i + 1].startMs - words[i].endMs >= PAUSE_MS || words[i].endsSentence()) {
                splitLong(words, from, i, out)
                from = i + 1
            }
        }
        return out
    }

    /** People who never pause still need cut points, so over-long runs break at their widest gap. */
    private fun splitLong(words: List<Word>, from: Int, to: Int, out: MutableList<Utterance>) {
        if (to - from >= 3 && words[to].endMs - words[from].startMs > MAX_MS) {
            val middle = (from + to) / 2
            val cut = (from + 1 until to - 1).maxByOrNull { i ->
                val gap = words[i + 1].startMs - words[i].endMs
                // Prefer gaps, then the middle, so that gapless speech halves instead of shedding single words.
                gap * 1000L - kotlin.math.abs(i - middle)
            } ?: middle
            splitLong(words, from, cut, out)
            splitLong(words, cut + 1, to, out)
            return
        }
        out += Utterance(
            from, to, words[from].startMs, words[to].endMs,
            words.subList(from, to + 1).joinToString(" ") { it.text },
        )
    }

    private fun Word.endsSentence() = text.isNotEmpty() && text.last() in ".?!…。？！"
}

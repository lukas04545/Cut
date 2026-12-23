package app.cut.core

import kotlinx.serialization.Serializable

/**
 * One slice of the audio that is transcribed on its own. The recogniser hears [readStartMs]..[readEndMs], but only words
 * centred in [startMs]..<[endMs] are kept, so a word on a boundary is neither cut in half nor counted twice.
 */
data class Chunk(val index: Int, val startMs: Long, val endMs: Long, val readStartMs: Long, val readEndMs: Long)

@Serializable
data class ChunkResult(val words: List<Word>, val rms: List<Float>)

object Chunks {
    const val LENGTH_MS = 120_000L
    const val OVERLAP_MS = 3_000L

    fun plan(durationMs: Long, lengthMs: Long = LENGTH_MS, overlapMs: Long = OVERLAP_MS): List<Chunk> {
        require(lengthMs % Loudness.WINDOW_MS == 0L)
        if (durationMs <= 0) return emptyList()
        val count = ((durationMs + lengthMs - 1) / lengthMs).toInt()
        return List(count) { i ->
            val start = i * lengthMs
            val end = minOf(durationMs, start + lengthMs)
            Chunk(i, start, end, maxOf(0, start - overlapMs), minOf(durationMs, end + overlapMs))
        }
    }

    fun merge(chunks: List<Chunk>, results: List<ChunkResult>): Transcript {
        require(chunks.size == results.size)
        val words = ArrayList<Word>()
        val rms = ArrayList<Float>()
        chunks.zip(results).forEach { (chunk, result) ->
            words += result.words.filter { (it.startMs + it.endMs) / 2 in chunk.startMs until chunk.endMs }
            val windows = ((chunk.endMs - chunk.startMs + Loudness.WINDOW_MS - 1) / Loudness.WINDOW_MS).toInt()
            repeat(windows) { rms += result.rms.getOrElse(it) { 0f } }
        }
        words.sortBy { it.startMs }
        return Transcript(words, Loudness(Loudness.WINDOW_MS, rms))
    }
}

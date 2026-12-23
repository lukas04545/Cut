package app.cut.core

/** A few words shown together. Times are relative to the clip. */
data class Caption(val words: List<Word>, val startMs: Long, val endMs: Long)

data class CaptionState(val caption: Caption, val activeWord: Int)

object Captions {
    private const val MAX_WORDS = 4
    private const val MAX_CHARS = 20
    private const val BREAK_MS = Utterances.PAUSE_MS
    private const val LINGER_MS = 600L

    fun build(words: List<Word>, clipStartMs: Long, clipEndMs: Long): List<Caption> {
        val inside = words
            .filter { (it.startMs + it.endMs) / 2 in clipStartMs until clipEndMs && it.text.isNotBlank() }
            .map { Word(it.text, maxOf(0, it.startMs - clipStartMs), minOf(clipEndMs, it.endMs) - clipStartMs) }
        val groups = ArrayList<MutableList<Word>>()
        for (word in inside) {
            val group = groups.lastOrNull()
            val fits = group != null && group.size < MAX_WORDS &&
                group.sumOf { it.text.length + 1 } + word.text.length <= MAX_CHARS &&
                word.startMs - group.last().endMs < BREAK_MS && group.last().text.last() !in ".?!"
            if (fits) group += word else groups += mutableListOf(word)
        }
        return groups.mapIndexed { i, group ->
            // Hold through short gaps so captions do not flicker, but clear them in a real silence.
            val next = groups.getOrNull(i + 1)?.first()?.startMs ?: Long.MAX_VALUE
            Caption(group, group.first().startMs, minOf(next, group.last().endMs + LINGER_MS))
        }
    }

    fun at(captions: List<Caption>, timeMs: Long): CaptionState? {
        val found = captions.binarySearch { if (timeMs < it.startMs) 1 else if (timeMs >= it.endMs) -1 else 0 }
        if (found < 0) return null
        val caption = captions[found]
        return CaptionState(caption, caption.words.indexOfLast { it.startMs <= timeMs }.coerceAtLeast(0))
    }
}

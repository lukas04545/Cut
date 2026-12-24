package app.cut.core

import kotlin.math.exp
import kotlin.math.roundToInt

/** A language model running on this device. Both calls take the full prompt, including the model's turn markers. */
interface LocalModel {
    /** Natural log of the probability that the model answers [prompt] with [answer]. */
    fun logProbability(prompt: String, answer: String): Float

    fun write(prompt: String): String
}

/** How a model family marks who is speaking. */
enum class ChatFormat(private val open: String, private val close: String, private val model: String, private val reply: String = "") {
    /** The empty thinking block tells Qwen to answer straight away. */
    QWEN("<|im_start|>", "<|im_end|>\n", "assistant", "<think>\n\n</think>\n\n"),
    GEMMA("<|turn>", "<turn|>\n", "model");

    fun prompt(system: String, examples: List<Pair<String, String>>, question: String) = buildString {
        append(open).append("system\n").append(system).append(close)
        for ((asked, answered) in examples) {
            append(open).append("user\n").append(asked).append(close)
            append(open).append(model).append('\n').append(reply).append(answered).append(close)
        }
        append(open).append("user\n").append(question).append(close)
        append(open).append(model).append('\n').append(reply)
    }
}

/**
 * Lets a small on-device model choose the clips. Such models lose the thread of an hour-long transcript, but judge a
 * single passage well. So [ClipFinder] proposes several times more passages than needed, and the model reads each one and
 * answers a yes-or-no question. Its confidence in "Yes" is what ranks them.
 */
class LocalPicker(
    private val model: LocalModel,
    private val format: ChatFormat,
    /** Language to write headlines in. Null keeps the opening line, for models that would get the facts wrong. */
    private val headlineLanguage: String?,
) {
    /** Blocking and slow. [onProgress] is called between passages with the fraction done, and may throw to stop. */
    fun find(
        transcript: Transcript,
        length: ClipLength,
        max: Int = ClipFinder.suggestedCount(transcript),
        onProgress: (Float) -> Unit = {},
    ): List<ClipSuggestion> {
        val shortlist = ClipFinder.find(transcript, length, max * SHORTLIST)
        val steps = shortlist.size + if (headlineLanguage == null) 0 else minOf(max, shortlist.size)
        var step = 0
        fun next() = onProgress(step++.toFloat() / steps)

        val judged = shortlist.map { clip ->
            next()
            val yes = exp(model.logProbability(judgePrompt(passage(transcript, clip)), "Yes")).takeIf { it.isFinite() } ?: 0f
            clip.copy(
                score = (100 * MODEL_WEIGHT * yes + (1 - MODEL_WEIGHT) * clip.score).roundToInt().coerceIn(1, 99),
                reasons = (if (yes >= 0.6f) listOf("Works on its own") + clip.reasons else clip.reasons).take(3),
            )
        }
        return judged.sortedByDescending { it.score }.take(max).map { clip ->
            if (headlineLanguage == null) return@map clip
            next()
            clip.copy(title = headline(model.write(headlinePrompt(passage(transcript, clip), headlineLanguage))) ?: clip.title)
        }
    }

    private fun judgePrompt(passage: String) = format.prompt(SYSTEM, JUDGED.map { judge(it.first) to it.second }, judge(passage))

    private fun headlinePrompt(passage: String, language: String) =
        format.prompt(SYSTEM, HEADLINES.map { (text, lang, title) -> write(text, lang) to title }, write(passage, language))

    internal companion object {
        /** Passages read per clip wanted. More finds better clips but takes proportionally longer. */
        const val SHORTLIST = 3
        private const val MODEL_WEIGHT = 0.7
        /** Keeps the prompt within the context window in scripts that need about a token per letter. */
        private const val MAX_CHARS = 1_600

        private const val SYSTEM = "You choose passages from podcasts to post as short vertical videos."

        private fun judge(passage: String) = "Transcript of a passage:\n\n$passage\n\nDoes this passage tell a gripping story or " +
            "make a surprising point that makes sense on its own? Answer Yes or No."

        private fun write(passage: String, language: String) = "Transcript of a passage:\n\n$passage\n\nWrite the headline to show on " +
            "this video in $language: at most 8 words, true to what is said. Reply with the headline only."

        private const val HOUSE = "I sold the house to pay for the trial and the week the money ran out the judge called my name and " +
            "said you were right all along"
        private const val HONEY = "honey never goes bad they found some in a pyramid three thousand years old and you could still eat it"

        private val JUDGED = listOf(
            HOUSE to "Yes",
            "okay so as I said that's the second one and then the third one is more or less the same so we can skip it" to "No",
            "don't forget to subscribe and check out our sponsor the link is in the show notes" to "No",
            HONEY to "Yes",
        )
        private val HEADLINES = listOf(
            Triple(HOUSE, "English", "I sold my house to prove them wrong"),
            Triple(HONEY, "English", "You could eat this 3,000-year-old honey"),
            Triple(
                "dormí en el aeropuerto once noches y nadie me preguntó nada hasta que una limpiadora me trajo un café",
                "Spanish", "Once noches durmiendo en el aeropuerto",
            ),
        )

        fun passage(transcript: Transcript, clip: ClipSuggestion): String {
            val text = transcript.words.filter { it.startMs >= clip.startMs && it.endMs <= clip.endMs }.joinToString(" ") { it.text }
            return if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS).substringBeforeLast(' ')
        }

        /** Null when the reply is not usable as a headline. */
        fun headline(reply: String): String? {
            val line = reply.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
            val clean = line.trim('"', '“', '”', '„', '*', '#', ' ').removeSuffix(".")
            return clean.takeIf { it.isNotEmpty() && it.length <= 80 && '<' !in it }?.replaceFirstChar { it.uppercase() }
        }
    }
}

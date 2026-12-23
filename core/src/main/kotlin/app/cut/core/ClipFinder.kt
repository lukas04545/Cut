package app.cut.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sqrt

@Serializable
enum class ClipLength(val label: String, val minMs: Long, val maxMs: Long) {
    SHORT("15–30 s", 15_000, 30_000),
    MEDIUM("30–60 s", 30_000, 60_000),
    LONG("60–90 s", 60_000, 90_000),
}

data class ClipSuggestion(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val score: Int,
    val reasons: List<String>,
)

/**
 * Ranks every sensible start/end pair in a transcript by signals that tend to hold attention: how the clip opens, how
 * charged the language is, how animated the speaker sounds compared with the rest of the recording, and whether it ends
 * cleanly. The word lists are English; other languages are ranked by the audio and structure signals alone.
 */
object ClipFinder {
    fun find(transcript: Transcript, length: ClipLength, max: Int = suggestedCount(transcript)): List<ClipSuggestion> {
        val words = transcript.words
        val utterances = Utterances.split(words)
        if (utterances.isEmpty()) return emptyList()
        val scorer = Scorer(transcript, utterances)
        val candidates = ArrayList<Candidate>()
        for (from in utterances.indices) {
            for (to in from until utterances.size) {
                val duration = utterances[to].endMs - utterances[from].startMs
                if (duration > length.maxMs) break
                if (duration >= length.minMs) candidates += scorer.score(from, to)
            }
        }
        // A recording shorter than the requested length still deserves one clip.
        if (candidates.isEmpty()) candidates += scorer.score(0, lastWithin(utterances, length.maxMs))

        val chosen = ArrayList<Candidate>()
        for (c in candidates.sortedByDescending { it.rank }) {
            if (chosen.size == max) break
            if (chosen.none { overlaps(it.startMs, it.endMs, c.startMs, c.endMs) }) chosen += c
        }
        return chosen.map { c ->
            val pad = padded(c.startMs, c.endMs, utterances.getOrNull(c.from - 1)?.endMs, utterances.getOrNull(c.to + 1)?.startMs)
            ClipSuggestion(pad.first, pad.second, title(utterances, c), c.score, c.reasons)
        }
    }

    /** About one clip per four minutes, within reason. */
    fun suggestedCount(t: Transcript): Int = ((t.words.lastOrNull()?.endMs ?: 0) / 240_000).toInt().coerceIn(3, 20)

    /** Leaves a breath either side of the speech without running into the neighbouring words. */
    fun padded(startMs: Long, endMs: Long, previousEndMs: Long?, nextStartMs: Long?): Pair<Long, Long> {
        val start = maxOf(startMs - 150, previousEndMs?.let { (it + startMs) / 2 } ?: 0, 0)
        val end = minOf(endMs + 350, nextStartMs?.let { maxOf(endMs, (it + endMs) / 2) } ?: Long.MAX_VALUE)
        return start to end
    }

    /** Clips may share a sliver, but not a fifth of the shorter one. */
    fun overlaps(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean {
        val shared = minOf(aEnd, bEnd) - maxOf(aStart, bStart)
        return shared > 0.2 * minOf(aEnd - aStart, bEnd - bStart)
    }

    private fun lastWithin(u: List<Utterance>, maxMs: Long): Int =
        u.indices.last { it == 0 || u[it].endMs - u[0].startMs <= maxMs }

    private fun title(utterances: List<Utterance>, c: Candidate): String {
        // The opening line is what the viewer hears first, so it doubles as the title unless it is only a few words.
        var text = utterances[c.from].text
        var next = c.from + 1
        while (text.count { it == ' ' } < 4 && next <= c.to) text += " " + utterances[next++].text
        val words = text.split(' ').dropWhile { it.normalized() in Lexicon.fillers }.ifEmpty { text.split(' ') }
        val short = words.take(9).joinToString(" ")
        return short.replaceFirstChar { it.uppercase() } + if (words.size > 9) "…" else ""
    }

    internal class Candidate(
        val from: Int, val to: Int, val startMs: Long, val endMs: Long, val rank: Double, val reasons: List<String>,
    ) {
        /** Real passages rank between roughly 0.2 and 0.75; stretch that over a scale people can read. */
        val score get() = (30 + 90 * (rank - 0.2)).toInt().coerceIn(1, 99)
    }

    private class Scorer(private val t: Transcript, private val u: List<Utterance>) {
        private val norm = t.words.map { it.text.normalized() }
        private val charged = prefix { if (norm[it] in Lexicon.charged) 1.0 else 0.0 }
        private val personal = prefix { if (norm[it] in Lexicon.personal) 1.0 else 0.0 }
        private val filler = prefix { if (norm[it] in Lexicon.fillers) 1.0 else 0.0 }
        private val specific = run {
            // Words that are rare in this episode but not one-offs mark what a passage is about.
            val counts = norm.groupingBy { it }.eachCount()
            prefix { i -> if (norm[i].length > 4 && counts.getValue(norm[i]) in 2..maxOf(6, norm.size / 500)) 1.0 else 0.0 }
        }
        private val spoken = prefix { (t.words[it].endMs - t.words[it].startMs).toDouble() }
        private val episodeRate = u.sumOf { it.lastWord - it.firstWord + 1.0 } / maxOf(1.0, u.sumOf { it.endMs - it.startMs } / 60_000.0)

        private val db = t.loudness.rms.map { 20 * log10(maxOf(it, 1e-4f)) }
        private val dbSum = DoubleArray(db.size + 1).also { for (i in db.indices) it[i + 1] = it[i] + db[i] }
        private val voiced = db.filter { it > -50 }
        private val dbMean = voiced.average().takeIf { !it.isNaN() } ?: -30.0
        private val dbDeviation = maxOf(1.0, sqrt(voiced.sumOf { (it - dbMean) * (it - dbMean) } / maxOf(1, voiced.size)))

        private fun prefix(value: (Int) -> Double) =
            DoubleArray(t.words.size + 1).also { for (i in t.words.indices) it[i + 1] = it[i] + value(i) }

        private fun DoubleArray.rate(from: Int, to: Int) = (this[to + 1] - this[from]) / (to - from + 1)

        fun score(from: Int, to: Int): Candidate {
            val first = u[from].firstWord
            val last = u[to].lastWord
            val start = u[from].startMs
            val end = u[to].endMs
            val seconds = (end - start) / 1000.0

            val hook = hook(first, last)
            val emotion = squash(charged.rate(first, last) / 0.04)
            val story = squash(personal.rate(first, last) / 0.12)
            val topic = squash(specific.rate(first, last) / 0.12)
            val energy = energy(start, end)
            val rate = (last - first + 1) / (seconds / 60)
            val pace = 1 / (1 + exp(-6 * (rate / episodeRate - 1)))
            val silence = 1 - (spoken[last + 1] - spoken[first]) / (end - start)
            val ending = ending(to, last)

            val total = 0.30 * hook + 0.18 * emotion + 0.16 * energy + 0.10 * story + 0.08 * topic + 0.06 * pace + 0.12 * ending -
                0.20 * maxOf(0.0, silence - 0.25) - 0.5 * maxOf(0.0, filler.rate(first, last) - 0.06)
            val reasons = listOf(
                "Strong opening line" to hook - 0.55,
                "Emotionally charged" to emotion - 0.6,
                "Speaker gets animated" to energy - 0.6,
                "Personal story" to story - 0.6,
                "Focused on one topic" to topic - 0.6,
                "Fast-paced" to pace - 0.6,
                "Ends on a clean beat" to ending - 0.7,
            ).filter { it.second > 0 }.sortedByDescending { it.second }.take(3).map { it.first }
            return Candidate(from, to, start, end, total, reasons)
        }

        private fun hook(first: Int, last: Int): Double {
            val opening = norm.subList(first, minOf(last + 1, first + 16))
            val text = opening.joinToString(" ")
            var s = 0.35
            if (opening.first() in Lexicon.questions || t.words.subList(first, first + opening.size).any { it.text.endsWith('?') }) s += 0.2
            if (Lexicon.hooks.any { " $text ".contains(" $it ") }) s += 0.35
            if (opening.any { it in Lexicon.charged }) s += 0.12
            if (opening.any { it == "you" || it == "your" }) s += 0.1
            if (opening.any { it in Lexicon.numbers || it.any(Char::isDigit) }) s += 0.1
            // Openers that lean on something the viewer has not heard.
            if (opening.first() in Lexicon.danglingStarts) s -= 0.3
            if (opening.first() in Lexicon.fillers) s -= 0.15
            return s.coerceIn(0.0, 1.0)
        }

        private fun energy(startMs: Long, endMs: Long): Double {
            val a = (startMs / t.loudness.windowMs).toInt().coerceIn(0, db.size)
            val b = (endMs / t.loudness.windowMs).toInt().coerceIn(a, db.size)
            if (b - a < 2) return 0.5
            val louder = ((dbSum[b] - dbSum[a]) / (b - a) - dbMean) / dbDeviation
            return 1 / (1 + exp(-1.2 * louder))
        }

        private fun ending(to: Int, last: Int): Double {
            val pause = (u.getOrNull(to + 1)?.startMs ?: Long.MAX_VALUE) - u[to].endMs
            var s = when {
                pause >= 700 -> 0.8
                pause >= Utterances.PAUSE_MS -> 0.55
                else -> 0.2
            }
            if (t.words[last].text.last() in ".!?") s += 0.2
            if (norm[last] in Lexicon.danglingEnds) s -= 0.5
            // Whoever speaks next starting afresh means the thought was finished.
            val next = u.getOrNull(to + 1)?.let { norm[it.firstWord] }
            if (next != null && next in Lexicon.freshStarts) s += 0.15
            return s.coerceIn(0.0, 1.0)
        }

        private fun squash(x: Double) = 1 - exp(-x)
    }
}

internal fun String.normalized() = lowercase().replace('’', '\'').trim { !it.isLetterOrDigit() }

internal object Lexicon {
    private fun set(words: String) = words.split(' ', '\n').filter { it.isNotBlank() }.toSet()

    val fillers = set("um uh uhm er ah hmm mm like yeah yep okay ok right well anyway basically actually")
    val questions = set("what why how who when where which is are do does did can could would should have")
    val danglingStarts = set("and but so because or then which that it he she they this those these also than of to")
    val danglingEnds = set("and but so because or the a an to of in with that which if is are was were my your his her their our for")
    val freshStarts = set("so okay ok well now yeah right um uh what how why")
    val personal = set("i i'm i've i'd i'll me my myself we our us mom dad mother father wife husband son daughter friend brother sister")
    val numbers = set(
        "two three four five six seven eight nine ten twenty thirty forty fifty sixty seventy eighty ninety hundred " +
            "thousand million billion percent half double",
    )
    val charged = set(
        """amazing insane crazy incredible unbelievable shocking terrifying scary horrible terrible awful worst best greatest
        biggest never always nobody everybody everyone impossible secret truth lie lies lied lying hate hated love loved fear
        afraid scared angry furious cried crying died dead death kill killed dangerous illegal wrong mistake mistakes failed
        failure broke broken bankrupt lost win winning won rich poor money fired quit fight fighting war pain painful suffering
        addicted addiction obsessed genius stupid dumb ridiculous hilarious funny laugh laughing weird wild huge massive destroy
        destroyed ruined saved changed change life regret embarrassing shame brutal honest honestly literally exactly suddenly
        million billion dream power powerful success successful happiness depressed anxiety lonely god hell damn shit fuck fucking""",
    )
    val hooks = listOf(
        "the truth is", "the truth about", "nobody talks", "no one talks", "nobody tells", "no one tells", "most people",
        "biggest mistake", "the secret", "the problem is", "the problem with", "here's the thing", "here's why", "here's what",
        "let me tell you", "i'll tell you", "i'll never forget", "i was wrong", "changed my life", "you need to", "you have to",
        "you should", "stop doing", "never do", "imagine", "what if", "did you know", "the reason", "the first time", "one day",
        "the best", "the worst", "the craziest", "the hardest", "the number one", "i almost", "i realized", "unpopular opinion",
        "people don't", "if you want", "if you're", "the difference between", "turns out", "you know what",
    )
}

package app.cut.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class LocalPickerTest {
    private class Fake(val yes: (String) -> Float, val headline: String = "") : LocalModel {
        val prompts = ArrayList<String>()
        override fun logProbability(prompt: String, answer: String): Float {
            assertEquals("Yes", answer)
            prompts += prompt
            return ln(yes(asked(prompt)))
        }
        override fun write(prompt: String): String { prompts += prompt; return headline }
        /** The passage in the last question, past the worked examples. */
        private fun asked(prompt: String) = prompt.substringAfterLast("Transcript of a passage:")
    }

    /** Twelve passages of 20 seconds with a clear pause after each. Every word names its passage. */
    private val transcript = run {
        val words = ArrayList<Word>()
        for (p in 0 until 12) for (w in 0 until 50) {
            val start = p * 22_000L + w * 400
            words += Word("p${p}x", start, start + 380)
        }
        Transcript(words, Loudness(200, List(1_320) { 0.1f }))
    }

    @Test fun `the model's opinion decides the order`() {
        val fake = Fake({ if ("p7x" in it) 0.95f else 0.05f })
        val clips = LocalPicker(fake, ChatFormat.QWEN, null).find(transcript, ClipLength.SHORT, 3)
        assertEquals(3, clips.size)
        assertTrue(clips[0].title, clips[0].title.startsWith("P7x"))
        assertEquals("Works on its own", clips[0].reasons.first())
        assertTrue(clips[0].score > clips[1].score + 50)
        assertEquals(9, fake.prompts.size)
    }

    @Test fun `headlines are written only for the chosen clips`() {
        val fake = Fake({ 0.5f }, "\"Ein guter Titel.\"\n")
        val seen = ArrayList<Float>()
        val clips = LocalPicker(fake, ChatFormat.GEMMA, "German").find(transcript, ClipLength.SHORT, 3) { seen += it }
        assertEquals(List(3) { "Ein guter Titel" }, clips.map { it.title })
        assertEquals(12, fake.prompts.size)
        assertTrue("in German" in fake.prompts.last())
        assertEquals(seen.sorted(), seen)
        assertTrue(seen.first() == 0f && seen.last() < 1f && seen.size == 12)
    }

    @Test fun `an unusable headline keeps the opening line`() {
        for (bad in listOf("", "  \n", "\"\"", "word ".repeat(40), "<think>")) assertEquals(null, LocalPicker.headline(bad))
        val clips = LocalPicker(Fake({ 0.5f }, ""), ChatFormat.GEMMA, "English").find(transcript, ClipLength.SHORT, 1)
        assertTrue(clips[0].title.startsWith("P"))
    }

    @Test fun `broken probabilities do not break the ranking`() {
        val clips = LocalPicker(object : LocalModel {
            override fun logProbability(prompt: String, answer: String) = Float.NaN
            override fun write(prompt: String) = ""
        }, ChatFormat.QWEN, null).find(transcript, ClipLength.SHORT, 3)
        assertEquals(3, clips.size)
    }

    @Test fun `prompts use the model's own turn markers and end where it should answer`() {
        assertEquals(
            "<|im_start|>system\ns<|im_end|>\n<|im_start|>user\na<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\nb<|im_end|>\n" +
                "<|im_start|>user\nq<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n",
            ChatFormat.QWEN.prompt("s", listOf("a" to "b"), "q"),
        )
        assertEquals("<|turn>system\ns<turn|>\n<|turn>user\nq<turn|>\n<|turn>model\n", ChatFormat.GEMMA.prompt("s", emptyList(), "q"))
    }

    @Test fun `long passages are cut at a word`() {
        val words = List(600) { Word("wörter", it * 100L, it * 100L + 90) }
        val text = LocalPicker.passage(Transcript(words, Loudness(200, emptyList())), ClipSuggestion(0, 60_000, "", 1, emptyList()))
        assertTrue(text.length <= 1_600 && text.endsWith("wörter"))
    }
}

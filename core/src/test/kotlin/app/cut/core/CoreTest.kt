package app.cut.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CoreTest {
    /** Speaks [lines] at a steady pace with [gapMs] between them. */
    private fun speak(lines: List<String>, gapMs: Long = 700, startMs: Long = 0): List<Word> {
        var t = startMs
        return lines.flatMap { line ->
            line.split(' ').map { w -> Word(w, t, t + 280).also { t += 320 } }.also { t += gapMs }
        }
    }

    private fun transcript(words: List<Word>, rms: (Long) -> Float = { 0.1f }) =
        Transcript(words, Loudness(200, List((words.last().endMs / 200).toInt() + 5) { rms(it * 200L) }))

    private val dull = "and then the schedule for the other thing was moved around a little bit for them"

    @Test fun chunksCoverTheRecordingOnce() {
        val chunks = Chunks.plan(250_000)
        assertEquals(listOf(0L to 120_000L, 120_000L to 240_000L, 240_000L to 250_000L), chunks.map { it.startMs to it.endMs })
        assertEquals(117_000L, chunks[1].readStartMs)
        assertEquals(250_000L, chunks[2].readEndMs)
    }

    @Test fun boundaryWordsAreKeptOnce() {
        val chunks = Chunks.plan(240_000)
        val w = Word("edge", 119_900, 120_200) // heard by both chunks
        val merged = Chunks.merge(chunks, listOf(ChunkResult(listOf(w), List(600) { 1f }), ChunkResult(listOf(w), List(600) { 2f })))
        assertEquals(listOf(w), merged.words)
        assertEquals(1200, merged.loudness.rms.size)
        assertEquals(2f, merged.loudness.rms[600])
    }

    @Test fun resamplerKeepsDurationAndTone() {
        for (rate in listOf(44_100, 48_000, 16_000, 8_000)) {
            val r = Resampler(rate, 2)
            val input = ShortArray(rate * 2) { i -> (10_000 * sin(2 * PI * 440 * (i / 2) / rate)).toInt().toShort() }
            val out = ArrayList<Short>()
            input.toList().chunked(1000).forEach { r.feed(it.toShortArray(), it.size) { s -> out += s } }
            assertEquals("$rate", 16_000, out.size)
            val crossings = out.zipWithNext().count { (a, b) -> a < 0 && b >= 0 }
            assertTrue("$rate: $crossings", crossings in 438..441)
        }
    }

    @Test fun loudnessIgnoresTheOverlap() {
        val chunk = Chunk(1, 1_000, 2_000, 0, 3_000)
        val meter = LoudnessMeter(chunk)
        repeat(48_000) { meter.add(if (it in 16_000 until 32_000) 16_384 else 0) }
        val rms = meter.finish()
        assertEquals(5, rms.size)
        assertTrue(rms.all { it == 0.5f })
    }

    @Test fun nonstopSpeechStillGetsCutPoints() {
        val words = List(300) { Word("word", it * 300L, it * 300L + 300) }
        val u = Utterances.split(words)
        assertTrue(u.all { it.endMs - it.startMs in 1_000..12_000 })
        assertEquals(words.indices.toList(), u.flatMap { it.firstWord..it.lastWord })
    }

    @Test fun findsTheStrongPassage() {
        val good = listOf(
            "the biggest mistake i made almost destroyed my life",
            "i lost a million dollars and nobody told me the truth",
            "my father cried when i told him i was bankrupt",
            "i was terrified and i never want you to feel that pain",
            "and honestly that failure is the best thing that ever happened",
        )
        val words = speak(List(12) { dull } + good + List(12) { dull })
        val goodStart = words.first { it.text == "biggest" }.startMs - 320
        val clips = ClipFinder.find(transcript(words), ClipLength.SHORT)
        assertTrue("${clips.first()} vs $goodStart", kotlin.math.abs(clips.first().startMs - goodStart) < 500)
        assertEquals("The biggest mistake i made almost destroyed my life", clips.first().title)
        assertTrue(clips.first().reasons.contains("Strong opening line"))
    }

    /** Actual recogniser output, misheard words included, for a dull intro, a strong story and a dull outro. */
    @Test fun findsTheStoryInRealRecogniserOutput() {
        val words = javaClass.getResource("/recognised.txt")!!.readText().trim().lines().map {
            val (start, end, text) = it.split(' ')
            Word(text, start.toLong(), end.toLong())
        }
        val clip = ClipFinder.find(transcript(words), ClipLength.SHORT).first()
        val heard = words.filter { it.startMs >= clip.startMs && it.endMs <= clip.endMs }.joinToString(" ") { it.text }
        assertTrue(heard, heard.startsWith("the biggest mistake"))
        assertTrue(heard, heard.contains("ever happened to me"))
    }

    @Test fun clipsRespectLengthAndDoNotOverlap() {
        val words = speak(List(120) { if (it % 7 == 0) "why do most people never tell you the truth about money" else dull })
        for (length in ClipLength.entries) {
            val clips = ClipFinder.find(transcript(words), length, max = 6)
            assertTrue(clips.size >= 3)
            clips.forEach { assertTrue("$it", it.endMs - it.startMs in length.minMs..length.maxMs + 500) }
            for (a in clips) for (b in clips) if (a !== b) {
                assertFalse(ClipFinder.overlaps(a.startMs, a.endMs, b.startMs, b.endMs))
            }
        }
    }

    @Test fun louderPassageWinsWhenWordsAreEqual() {
        val words = speak(List(60) { dull })
        val clips = ClipFinder.find(transcript(words) { if (it in 150_000..175_000) 0.4f else 0.05f }, ClipLength.SHORT)
        assertTrue("${clips.first()}", clips.first().startMs in 145_000..170_000)
    }

    @Test fun shortOrSilentRecordings() {
        assertEquals(1, ClipFinder.find(transcript(speak(listOf("hello there my friend"))), ClipLength.MEDIUM).size)
        assertEquals(emptyList<ClipSuggestion>(), ClipFinder.find(Transcript(emptyList(), Loudness(200, emptyList())), ClipLength.SHORT))
    }

    @Test fun threeHourEpisodeIsRankedQuickly() {
        val words = speak(List(1900) { if (it % 11 == 0) "why did nobody tell me the truth" else dull }, gapMs = 500)
        val t0 = System.nanoTime()
        assertEquals(20, ClipFinder.find(transcript(words), ClipLength.LONG).size)
        assertTrue((System.nanoTime() - t0) / 1e9 < 5)
    }

    @Test fun captionsFollowTheWords() {
        val words = speak(listOf("one two three four five six", "seven"), startMs = 10_000, gapMs = 2_000)
        val captions = Captions.build(words, 10_000, 20_000)
        assertEquals(listOf("one two three four", "five six", "seven"), captions.map { c -> c.words.joinToString(" ") { it.text } })
        assertEquals(1, Captions.at(captions, 330)!!.activeWord)
        assertNull("clears in silence", Captions.at(captions, 3_500))
        assertEquals("seven", Captions.at(captions, captions[2].startMs)!!.caption.words.single().text)
    }

    private fun frames(seconds: Int, faces: (Long) -> List<Face>) =
        List(seconds * 5) { FaceFrame(it * 200L, faces(it * 200L)) }

    private fun face(x: Float, talking: Boolean, t: Long) =
        Face(x, 0.12f, 0.2f, if (talking && (t / 200) % 2 == 0L) 0.4f else 0.3f)

    @Test fun cameraCutsToWhoeverTalks() {
        val path = CropPlanner.plan(
            frames(20) { t -> listOf(face(0.25f, t < 10_000, t), face(0.75f, t >= 10_000, t)) }, 0.316f,
        )
        assertEquals(0.25f, path.centerAt(0), 0.01f)
        assertEquals(0.25f, path.centerAt(9_000), 0.01f)
        assertEquals(0.75f, path.centerAt(12_000), 0.01f)
        assertEquals("one cut", 2, path.keys.size)
        assertTrue((9_000L..12_000L step 20).all { path.centerAt(it).let { x -> x < 0.26f || x > 0.74f } })
    }

    @Test fun cameraHoldsStillForSmallMovesAndGlidesForBigOnes() {
        val still = CropPlanner.plan(frames(10) { t -> listOf(face(0.5f + 0.01f * sin(t / 500.0).toFloat(), true, t)) }, 0.316f)
        assertEquals(1, still.keys.size)
        val walk = CropPlanner.plan(frames(10) { t -> listOf(face(0.3f + 0.4f * t / 10_000, true, t)) }, 0.316f)
        assertEquals(0.67f, walk.centerAt(10_000), 0.06f)
        val steps = (0L..10_000L step 33).map { walk.centerAt(it) }.zipWithNext { a, b -> kotlin.math.abs(a - b) }
        assertTrue("${steps.max()}", steps.max() < 0.02f)
    }

    @Test fun shotDetectorIgnoresMovementButSeesEdits() {
        val detector = ShotDetector()
        val a = IntArray(576) { it % 200 }
        assertFalse(detector.isNewShot(a))
        assertFalse(detector.isNewShot(IntArray(576) { if (it in 100 until 160) a[it] + 60 else a[it] }))
        assertTrue(detector.isNewShot(IntArray(576) { 200 - it % 200 }))
    }

    @Test fun cameraFollowsAnEditedShotChangeAndStaysInFrame() {
        val cutAt = 5_120L // between two regular samples
        val before = List(26) { FaceFrame(it * 200L, listOf(face(0.05f, true, it * 200L))) }
        // The face is missed in the first two frames of the new shot, which must not delay the cut.
        val after = List(20) { FaceFrame(cutAt + it * 200L, if (it < 2) emptyList() else listOf(face(0.95f, true, it * 200L)), it == 0) }
        val path = CropPlanner.plan(before + after, 0.316f)
        assertEquals(0.158f, path.centerAt(cutAt - 1), 0.001f)
        assertEquals(0.842f, path.centerAt(cutAt), 0.001f)
        assertEquals(0.5f, CropPlanner.plan(frames(5) { emptyList() }, 0.316f).centerAt(100), 0f)
    }
}

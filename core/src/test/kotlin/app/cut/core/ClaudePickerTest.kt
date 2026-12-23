package app.cut.core

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class ClaudePickerTest {
    private val words = List(60) { line -> List(8) { i -> Word("w$line", line * 4_000L + i * 400, line * 4_000L + i * 400 + 380) } }.flatten()
    private val transcript = Transcript(words, Loudness(200, emptyList()))
    private val utterances = Utterances.split(words)

    private fun pick(start: Int, end: Int, title: String = "T", score: Int = 80) =
        """{"start_line":$start,"end_line":$end,"title":"$title","reason":"r","score":$score}"""

    private fun parse(vararg picks: String) =
        ClaudePicker.parse("""{"clips":[${picks.joinToString(",")}]}""", utterances, ClipLength.SHORT, 5)

    @Test fun keepsOnlyUsablePicks() {
        assertEquals(60, utterances.size)
        val clips = parse(
            pick(0, 5, "keep", 70), pick(1, 6, "overlaps"), pick(50, 99, "out of range"), pick(9, 8, "backwards"),
            pick(20, 20, "too short"), pick(30, 45, "trimmed", 500),
        )
        assertEquals(listOf("trimmed", "keep"), clips.map { it.title })
        assertEquals(99, clips[0].score)
        assertTrue(clips[0].endMs - clips[0].startMs <= 38_000)
    }

    @Test fun rejectsUnusableReplies() {
        assertThrows(ClaudePickerException::class.java) { parse() }
        assertThrows(ClaudePickerException::class.java) { ClaudePicker.parse("sorry", utterances, ClipLength.SHORT, 5) }
    }

    private fun <T> withServer(status: Int, body: String, type: String, use: (String, () -> Pair<String, String?>) -> T): T {
        var seen: Pair<String, String?>? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            seen = x.requestBody.reader().readText() to x.requestHeaders.getFirst("Authorization")
            x.responseHeaders.add("content-type", type)
            x.sendResponseHeaders(status, 0)
            x.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()
        try {
            return use("http://127.0.0.1:${server.address.port}") { seen!! }
        } finally {
            server.stop(0)
        }
    }

    private fun stream(text: String, stop: String) = listOf(
        "message_start" to """{"type":"message_start","message":{"id":"m","type":"message","role":"assistant","model":"x","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1}}}""",
        "content_block_start" to """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
        "content_block_delta" to """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":${JsonPrimitive(text)}}}""",
        "content_block_stop" to """{"type":"content_block_stop","index":0}""",
        "message_delta" to """{"type":"message_delta","delta":{"stop_reason":"$stop","stop_sequence":null},"usage":{"output_tokens":5}}""",
        "message_stop" to """{"type":"message_stop"}""",
    ).joinToString("") { (e, d) -> "event: $e\ndata: $d\n\n" }

    @Test fun talksToTheApi() = withServer(200, stream("""{"clips":[${pick(2, 7)}]}""", "end_turn"), "text/event-stream") { url, seen ->
        val clips = ClaudePicker("key", url).find(transcript, ClipLength.SHORT)
        assertEquals(1, clips.size)
        val (body, key) = seen()
        assertEquals("Bearer key", key)
        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals(ClaudePicker.MODEL, json["model"]!!.jsonPrimitive.content)
        assertEquals("json_schema", json["output_config"]!!.jsonObject["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(body.contains("0 0 3 w0 w0"))
    }

    @Test fun explainsFailures() {
        withServer(401, """{"type":"error","error":{"type":"authentication_error","message":"no"}}""", "application/json") { url, _ ->
            val e = assertThrows(ClaudePickerException::class.java) { ClaudePicker("bad", url).find(transcript, ClipLength.SHORT) }
            assertEquals("The Claude API key was rejected", e.message)
        }
        withServer(200, stream("{", "refusal"), "text/event-stream") { url, _ ->
            assertThrows(ClaudePickerException::class.java) { ClaudePicker("k", url).find(transcript, ClipLength.SHORT) }
        }
    }
}

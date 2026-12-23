package app.cut.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaFormat
import android.net.Uri
import app.cut.core.Chunk
import app.cut.core.ChunkResult
import app.cut.core.Chunks
import app.cut.core.LoudnessMeter
import app.cut.core.Resampler
import app.cut.core.Transcript
import app.cut.core.Word
import app.cut.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** On-device speech recognition with word timings. */
class Transcriber(private val context: Context, private val uri: Uri, private val modelDir: File) {

    /** Every finished chunk is kept in [cacheDir], so work resumes where it stopped if the system kills the app. */
    suspend fun transcribe(durationMs: Long, cacheDir: File, onProgress: (Float) -> Unit): Transcript = coroutineScope {
        cacheDir.mkdirs()
        val chunks = Chunks.plan(durationMs)
        val totalMs = chunks.sumOf { it.readEndMs - it.readStartMs }.toFloat()
        val heardMs = AtomicLong()
        fun heard(ms: Long) = onProgress((heardMs.addAndGet(ms) / totalMs).coerceAtMost(1f))
        val parallel = Semaphore((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
        val model = Model(modelDir.path)
        try {
            val results = coroutineScope {
                chunks.map { chunk ->
                    async(Dispatchers.Default) {
                        parallel.withPermit {
                            val file = File(cacheDir, "${chunk.index}.json")
                            if (file.exists()) {
                                heard(chunk.readEndMs - chunk.readStartMs)
                                Store.json.decodeFromString<ChunkResult>(file.readText())
                            } else {
                                recognise(model, chunk, ::heard).also { Store.writeAtomically(file, Store.json.encodeToString(it)) }
                            }
                        }
                    }
                }.awaitAll()
            }
            Chunks.merge(chunks, results).also { cacheDir.deleteRecursively() }
        } finally {
            model.close()
        }
    }

    private suspend fun recognise(model: Model, chunk: Chunk, onHeard: (Long) -> Unit): ChunkResult {
        val job = coroutineContext
        val words = ArrayList<Word>()
        val loudness = LoudnessMeter(chunk)
        Recognizer(model, Resampler.OUTPUT_RATE.toFloat()).use { recognizer ->
            recognizer.setWords(true)
            val block = ShortArray(4_000)
            var filled = 0
            fun flush() {
                job.ensureActive()
                if (recognizer.acceptWaveForm(block, filled)) words += parse(recognizer.result, chunk.readStartMs)
                onHeard(filled * 1000L / Resampler.OUTPUT_RATE)
                filled = 0
            }
            decodeAudio(context, uri, chunk) { sample ->
                loudness.add(sample)
                block[filled++] = sample
                if (filled == block.size) flush()
            }
            if (filled > 0) flush()
            words += parse(recognizer.finalResult, chunk.readStartMs)
        }
        return ChunkResult(words, loudness.finish())
    }

    @Serializable
    private data class Result(val result: List<Item> = emptyList())

    @Serializable
    private data class Item(val word: String, val start: Double, val end: Double)

    private fun parse(json: String, offsetMs: Long) = Store.json.decodeFromString<Result>(json).result.map {
        Word(it.word, offsetMs + (it.start * 1000).toLong(), offsetMs + (it.end * 1000).toLong())
    }
}

/** Delivers 16 kHz mono samples; the first one belongs to exactly [Chunk.readStartMs]. */
internal fun decodeAudio(context: Context, uri: Uri, chunk: Chunk, onSample: (Short) -> Unit) {
    val startUs = chunk.readStartMs * 1000
    var resampler: Resampler? = null
    var pcm = ShortArray(0)
    decodeTrack(context, uri, "audio", startUs, chunk.readEndMs * 1000) { codec, index, info, format ->
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val float = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT
        val buffer = codec.getOutputBuffer(index)!!.order(java.nio.ByteOrder.nativeOrder())
        val count = info.size / if (float) 4 else 2
        if (pcm.size < count) pcm = ShortArray(count)
        if (float) {
            val floats = buffer.asFloatBuffer()
            for (i in 0 until count) pcm[i] = (floats.get(i) * 32767).toInt().coerceIn(-32768, 32767).toShort()
        } else {
            buffer.asShortBuffer().get(pcm, 0, count)
        }
        // Only the first buffer can start off target: drop what precedes the chunk, or pad a track that starts late.
        var from = 0
        val target = resampler ?: Resampler(rate, channels).also { fresh ->
            resampler = fresh
            val offset = ((info.presentationTimeUs - startUs) * rate / 1_000_000).toInt()
            if (offset < 0) {
                from = minOf(-offset * channels, count)
                if (from == count) resampler = null
            } else {
                val silence = ShortArray(offset * channels)
                fresh.feed(silence, silence.size, onSample)
            }
        }
        if (from < count) target.feed(pcm.copyOfRange(from, count), count - from, onSample)
    }
}

package app.cut.media

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import app.cut.core.LocalModel
import app.cut.data.LocalLlm
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.Session
import com.google.ai.edge.litertlm.SessionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Downloads and runs the on-device language models. */
object LocalLlms {
    /** Carries a message for the user, without a full stop. */
    class Unavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

    /**
     * The runtime only exists for 64-bit processors. Both models use up to 2 GB while they run, and on phones sold with less
     * than 6 GB (which report a little under that) Android would probably kill the app halfway.
     */
    fun isSupported(context: Context): Boolean {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return Process.is64Bit() && memory.totalMem >= 5_000_000_000
    }

    fun isInstalled(context: Context, llm: LocalLlm) = file(context, llm).exists()

    /** Also true for a download that was interrupted, which takes up space too. */
    fun hasFiles(context: Context, llm: LocalLlm) = isInstalled(context, llm) || part(context, llm).exists()

    fun delete(context: Context, llm: LocalLlm) {
        file(context, llm).delete()
        part(context, llm).delete()
    }

    private fun file(context: Context, llm: LocalLlm) = File(context.filesDir, "llm/${llm.name}-${llm.sha256.take(8)}.litertlm")
    private fun part(context: Context, llm: LocalLlm) = File(file(context, llm).path + ".part")

    /** Picks up an interrupted download where it stopped. */
    suspend fun ensure(context: Context, llm: LocalLlm, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val target = file(context, llm)
        if (target.exists()) return@withContext target
        val part = part(context, llm)
        part.parentFile!!.mkdirs()
        if (part.length() > llm.bytes) part.delete()
        if (part.parentFile!!.usableSpace < llm.bytes - part.length() + 200_000_000) {
            throw Unavailable("There isn't enough free space for ${llm.label}")
        }
        try {
            var failures = 0
            while (part.length() < llm.bytes) {
                val before = part.length()
                try {
                    download(llm, part) { ensureActive(); onProgress(it) }
                } catch (e: IOException) {
                    // Connections drop during downloads this long. Give up only when several tries in a row get nowhere.
                    if (part.length() > before) failures = 0
                    if (++failures == 4) throw e
                    delay(3_000L * failures)
                }
            }
        } catch (e: IOException) {
            throw Unavailable("${llm.label} couldn't be downloaded", e)
        }
        if (part.length() != llm.bytes || sha256(part) { ensureActive() } != llm.sha256) {
            part.delete()
            throw Unavailable("The download of ${llm.label} was damaged")
        }
        // Renaming last means a model file that exists is complete.
        if (!part.renameTo(target)) throw Unavailable("${llm.label} couldn't be stored")
        target
    }

    private fun download(llm: LocalLlm, part: File, onProgress: (Float) -> Unit) {
        val connection = URL(llm.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
        try {
            val resumed = connection.responseCode == HttpURLConnection.HTTP_PARTIAL
            if (!resumed && connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            var done = if (resumed) part.length() else 0
            connection.inputStream.use { input ->
                FileOutputStream(part, resumed).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        onProgress(done.toFloat() / llm.bytes)
                    }
                }
            }
            if (done < llm.bytes) throw IOException("Download was cut off")
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File, check: () -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                check()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Loads the model, which takes a few seconds and over a gigabyte of memory. Close it when done. */
    fun open(context: Context, file: File): OpenModel {
        try {
            val engine = Engine(
                EngineConfig(file.path, Backend.CPU(threadCount = 4), maxNumTokens = 4_096, cacheDir = context.cacheDir.path),
            )
            engine.initialize()
            return OpenModel(engine)
        } catch (e: LinkageError) {
            throw Unavailable("The on-device AI doesn't run on this phone", e)
        }
    }

    class OpenModel internal constructor(private val engine: Engine) : LocalModel, AutoCloseable {
        override fun logProbability(prompt: String, answer: String) = session(1) {
            it.runPrefill(listOf(InputData.Text(prompt)))
            it.runTextScoring(listOf(answer)).first().score
        }

        override fun write(prompt: String) = session(40) { it.generateContent(listOf(InputData.Text(prompt))) }

        /** Always takes the likeliest word, so the same recording gives the same clips. The prompt already has turn markers. */
        private fun <T> session(maxTokens: Int, use: (Session) -> T): T = engine.createSession(
            SessionConfig(SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0), maxOutputTokens = maxTokens, applyPromptTemplate = false),
        ).use(use)

        override fun close() = engine.close()
    }
}

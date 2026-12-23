package app.cut.media

import android.content.Context
import app.cut.data.Language
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Downloads speech models (about 40 MB each) the first time a language is used. */
object SpeechModels {
    private const val BASE = "https://alphacephei.com/vosk/models/"

    fun isInstalled(context: Context, language: Language) = dir(context, language).exists()

    private fun dir(context: Context, language: Language) = File(context.filesDir, "models/${language.model}")

    suspend fun ensure(context: Context, language: Language, onProgress: (Float?) -> Unit): File = withContext(Dispatchers.IO) {
        val target = dir(context, language)
        if (target.exists()) return@withContext target
        val zip = File(context.cacheDir, "${language.model}.zip")
        val unpacked = File(target.path + ".tmp").apply { deleteRecursively() }
        try {
            val connection = URL(BASE + language.model + ".zip").openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            try {
                if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
                val total = connection.contentLengthLong
                connection.inputStream.use { input ->
                    zip.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 16)
                        var done = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            onProgress(if (total > 0) done.toFloat() / total else null)
                        }
                        if (total > 0 && done != total) throw IOException("Download was cut off")
                    }
                }
            } finally {
                connection.disconnect()
            }
            unzip(zip, unpacked)
            // Renaming last means a model directory that exists is complete.
            if (!unpacked.renameTo(target)) throw IOException("Could not store the speech model")
            target
        } finally {
            zip.delete()
            unpacked.deleteRecursively()
        }
    }

    /** The archives hold a single top-level folder, which is dropped. */
    private fun unzip(zip: File, into: File) {
        into.mkdirs()
        val root = into.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = entry.name.substringAfter('/', "")
                if (name.isEmpty()) continue
                val file = File(into, name)
                if (!file.canonicalPath.startsWith(root)) throw IOException("Unsafe path in archive")
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    file.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }
}

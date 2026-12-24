package app.cut.work

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.cut.core.ClaudePicker
import app.cut.core.ClaudePickerException
import app.cut.core.ClipFinder
import app.cut.core.ClipSuggestion
import app.cut.core.LocalPicker
import app.cut.core.Transcript
import app.cut.core.Word
import app.cut.data.Clip
import app.cut.data.Language
import app.cut.data.LocalLlm
import app.cut.data.Picker
import app.cut.data.Progress
import app.cut.data.Project
import app.cut.data.ProjectState
import app.cut.data.Settings
import app.cut.data.Store
import app.cut.media.LocalLlms
import app.cut.media.SpeechModels
import app.cut.media.Transcriber
import app.cut.media.VideoFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Recording → transcript → ranked clips. */
class AnalyzeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val project = Store.project(inputData.getString(Jobs.PROJECT)!!) ?: return Result.success()
        goForeground("Finding clips in ${project.name}")
        whileProjectExists(project.id) { analyze(project) }
        // Always success: the outcome is stored with the project, and a failure would cancel whatever is queued behind it.
        return Result.success()
    }

    private suspend fun analyze(project: Project) {
        try {
            val transcript = Store.transcript(project.id) ?: transcribe(project)
            if (transcript.words.isEmpty()) throw NoSpeechException(project)
            val (found, note) = pick(project, transcript)
            val clips = found.map { Clip(UUID.randomUUID().toString(), it.startMs, it.endMs, it.title, it.score, it.reasons) }
            withContext(Dispatchers.IO) {
                VideoFiles.saveThumbnails(
                    applicationContext, Uri.parse(project.uri),
                    clips.associate { Store.thumbnail(project.id, it.id) to it.startMs + 1_000 },
                )
            }
            Store.update(project.id) { it.copy(state = ProjectState.READY, message = note, clips = clips) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Analyze", "Failed", e)
            val reason = when (e) {
                is SecurityException -> "Cut no longer has access to this video. Add it again."
                else -> e.message ?: "Something went wrong (${e.javaClass.simpleName})"
            }
            Store.update(project.id) { it.copy(state = ProjectState.FAILED, message = reason) }
        } finally {
            Store.setProgress(project.id, null)
        }
    }

    private suspend fun transcribe(project: Project): Transcript {
        val model = try {
            SpeechModels.ensure(applicationContext, project.language) {
                Store.setProgress(project.id, Progress("Downloading ${project.language.label} speech model", it))
            }
        } catch (e: java.io.IOException) {
            throw java.io.IOException("Couldn't download the ${project.language.label} speech model. Check your connection and try again.", e)
        }
        Store.setProgress(project.id, Progress("Listening", 0f))
        return Transcriber(applicationContext, Uri.parse(project.uri), model)
            .transcribe(project.durationMs, File(Store.dir(project.id), "chunks")) {
                Store.setProgress(project.id, Progress("Listening", it))
            }
            .let { if (project.language == Language.ENGLISH) it.copy(words = it.words.map(::capitalizeI)) else it }
            .also { Store.saveTranscript(project.id, it) }
    }

    /** The recogniser writes everything in lower case, which only looks wrong for this one. */
    private fun capitalizeI(word: Word) = if (word.text == "i" || word.text.startsWith("i'")) word.copy(text = "I" + word.text.drop(1)) else word

    private suspend fun pick(project: Project, transcript: Transcript): Pair<List<ClipSuggestion>, String?> {
        val key = Settings.claudeKey.value
        val llm = project.picker.llm
        var note: String? = null
        if (llm != null) {
            try {
                return pickLocally(project, transcript, llm) to null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Analyze", "On-device model failed", e)
                val reason = (e as? LocalLlms.Unavailable)?.message ?: "The on-device AI stopped working"
                note = "$reason, so these clips come from the quick ranking instead."
            }
        }
        if (project.picker == Picker.CLAUDE && key != null) {
            Store.setProgress(project.id, Progress("Claude is choosing clips", null))
            try {
                return withContext(Dispatchers.IO) { ClaudePicker(key).find(transcript, project.length) } to null
            } catch (e: ClaudePickerException) {
                Log.w("Analyze", "Claude failed", e)
                note = "${e.message}, so these clips were picked on your phone instead."
            }
        }
        Store.setProgress(project.id, Progress("Choosing clips", null))
        return withContext(Dispatchers.Default) { ClipFinder.find(transcript, project.length) } to note
    }

    private suspend fun pickLocally(project: Project, transcript: Transcript, llm: LocalLlm): List<ClipSuggestion> {
        // If the model took the whole app down last time, running it again would only repeat that, forever.
        val running = File(Store.dir(project.id), "llm-running")
        if (running.exists()) {
            running.delete()
            throw LocalLlms.Unavailable("The on-device AI was cut off, because the phone ran out of memory or Cut was closed")
        }
        val file = LocalLlms.ensure(applicationContext, llm) {
            Store.setProgress(project.id, Progress("Downloading ${llm.label}", it))
        }
        Store.setProgress(project.id, Progress("Starting ${llm.label}", null))
        return withContext(Dispatchers.Default) {
            running.createNewFile()
            try {
                LocalLlms.open(applicationContext, file).use { model ->
                    LocalPicker(model, llm.format, project.language.label.takeIf { llm.writesHeadlines })
                        .find(transcript, project.length) {
                            ensureActive()
                            Store.setProgress(project.id, Progress("${llm.label} is choosing clips", it))
                        }
                }
            } finally {
                running.delete()
            }
        }
    }

    private class NoSpeechException(project: Project) :
        Exception("No ${project.language.label} speech was recognised in this video.")
}

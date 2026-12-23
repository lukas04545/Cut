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
import app.cut.core.Transcript
import app.cut.core.Word
import app.cut.data.Clip
import app.cut.data.Language
import app.cut.data.Progress
import app.cut.data.Project
import app.cut.data.ProjectState
import app.cut.data.Settings
import app.cut.data.Store
import app.cut.media.SpeechModels
import app.cut.media.Transcriber
import app.cut.media.VideoFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
        var note: String? = null
        if (project.useClaude && key != null) {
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

    private class NoSpeechException(project: Project) :
        Exception("No ${project.language.label} speech was recognised in this video.")
}

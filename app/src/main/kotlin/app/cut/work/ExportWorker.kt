package app.cut.work

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.cut.core.CropPath
import app.cut.data.Clip
import app.cut.data.Framing
import app.cut.data.Progress
import app.cut.data.Project
import app.cut.data.Store
import app.cut.media.Exporter
import app.cut.media.Framer
import kotlinx.coroutines.CancellationException

class ExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val project = Store.project(inputData.getString(Jobs.PROJECT)!!)
        val clip = project?.clips?.find { it.id == inputData.getString(Jobs.CLIP) } ?: return Result.success()
        goForeground("Exporting ${clip.title}")
        whileProjectExists(project.id) { export(project, clip) }
        // Always success: the outcome is stored with the project, and a failure would cancel whatever is queued behind it.
        return Result.success()
    }

    @OptIn(UnstableApi::class)
    private suspend fun export(project: Project, clip: Clip) {
        try {
            val path = if (clip.framing != Framing.FOLLOW) CropPath.CENTER else {
                Framer.cropPath(applicationContext, project, clip) { Store.setProgress(clip.id, Progress("Finding the speaker", it)) }
            }
            Store.setProgress(clip.id, Progress("Exporting", 0f))
            val words = Store.transcript(project.id)?.words.orEmpty()
            val uri = Exporter(applicationContext).export(project, clip, words, path) {
                Store.setProgress(clip.id, Progress("Exporting", it))
            }
            // If the clip was edited meanwhile, the file no longer matches it, so do not offer it as the current export.
            Store.updateClip(project.id, clip.id) { now ->
                if (now.copy(exportedUri = null, exportError = null) == clip.copy(exportedUri = null, exportError = null)) {
                    now.copy(exportedUri = uri.toString())
                } else {
                    now
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Export", "Failed", e)
            val reason = when (e) {
                is SecurityException -> "Cut no longer has access to the original video."
                else -> "Export failed: ${e.message ?: e.javaClass.simpleName}"
            }
            Store.updateClip(project.id, clip.id) { it.copy(exportError = reason) }
        } finally {
            Store.setProgress(clip.id, null)
        }
    }
}

package app.cut.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.cut.MainActivity
import app.cut.R
import app.cut.data.Clip
import app.cut.data.Progress
import app.cut.data.Project
import app.cut.data.ProjectState
import app.cut.data.Store
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Long-running work goes through WorkManager so it survives leaving the app. Each kind runs one at a time. */
object Jobs {
    const val CHANNEL = "progress"
    const val PROJECT = "project"
    const val CLIP = "clip"

    fun analyze(context: Context, project: Project) {
        Store.update(project.id) { it.copy(state = ProjectState.WORKING, message = null) }
        Store.setProgress(project.id, Progress("Waiting", null))
        val request = OneTimeWorkRequestBuilder<AnalyzeWorker>()
            .setInputData(workDataOf(PROJECT to project.id)).build()
        WorkManager.getInstance(context).enqueueUniqueWork("analyze", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun export(context: Context, project: Project, clips: List<Clip>) {
        for (clip in clips) {
            if (clip.id in Store.progress.value) continue
            Store.setProgress(clip.id, Progress("Waiting", null))
            Store.updateClip(project.id, clip.id) { it.copy(exportError = null) }
            val request = OneTimeWorkRequestBuilder<ExportWorker>()
                .setInputData(workDataOf(PROJECT to project.id, CLIP to clip.id)).build()
            WorkManager.getInstance(context).enqueueUniqueWork("export", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }

    fun delete(project: Project) {
        // Running work notices by itself, see [whileProjectExists]. Cancelling it here would take down the queue behind it.
        Store.delete(project.id)
        (project.clips.map { it.id } + project.id).forEach { Store.setProgress(it, null) }
    }
}

/** Runs [work], and stops it early if the user deletes the project. */
suspend fun whileProjectExists(id: String, work: suspend () -> Unit) = coroutineScope {
    val job = launch { work() }
    val watch = launch {
        Store.projects.first { all -> all.none { it.id == id } }
        job.cancel()
    }
    job.join()
    watch.cancel()
}

/** Shows a notification while working. Without it Android stops background work after ten minutes. */
suspend fun CoroutineWorker.goForeground(title: String) {
    val open = PendingIntent.getActivity(
        applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )
    val notification = NotificationCompat.Builder(applicationContext, Jobs.CHANNEL)
        .setSmallIcon(R.drawable.ic_clip)
        .setContentTitle(title)
        .setContentIntent(open)
        .setProgress(0, 0, true)
        .setOngoing(true)
        .build()
    val type = if (Build.VERSION.SDK_INT >= 35) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
    } else {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    }
    try {
        setForeground(ForegroundInfo(id.hashCode(), notification, type))
    } catch (e: IllegalStateException) {
        // Not allowed when restarted from the background; carry on for as long as the system lets us.
        Log.w("Jobs", "Running without a foreground service", e)
    }
}

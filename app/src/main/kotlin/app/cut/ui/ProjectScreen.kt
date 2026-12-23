package app.cut.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.cut.MainActivity
import app.cut.R
import app.cut.data.Clip
import app.cut.data.Progress
import app.cut.data.Project
import app.cut.data.ProjectState
import app.cut.data.Store
import app.cut.work.Jobs

@Composable
fun ProjectScreen(id: String, back: () -> Unit, openClip: (String) -> Unit, openSettings: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? MainActivity
    val projects by Store.projects.collectAsStateWithLifecycle()
    val progress by Store.progress.collectAsStateWithLifecycle()
    val project = projects.find { it.id == id } ?: return
    var deleting by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }

    Scaffold(topBar = { Bar(project.name, back) { Action(R.drawable.ic_delete, "Delete") { deleting = true } } }) { padding ->
        when (project.state) {
            ProjectState.WORKING -> Column(Modifier.padding(padding).padding(24.dp), Arrangement.spacedBy(24.dp)) {
                ProgressLine(progress[id])
                Text(
                    "You can leave the app; this carries on in the background. Long recordings take a while and use a fair bit of battery.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ProjectState.FAILED -> Column(Modifier.padding(padding).padding(24.dp), Arrangement.spacedBy(16.dp)) {
                Text(project.message ?: "Something went wrong.", style = MaterialTheme.typography.bodyLarge)
                Button({ Jobs.analyze(context, project) }) { Text("Try again") }
            }

            ProjectState.READY -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                project.message?.let { item { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val waiting = project.clips.filter { it.exportedUri == null && it.id !in progress }
                        Button({
                            activity?.askForNotifications()
                            Jobs.export(context, project, waiting)
                        }, enabled = waiting.isNotEmpty()) { Text("Export all") }
                        OutlinedButton({ finding = true }, enabled = project.clips.none { it.id in progress }) { Text("Find new clips") }
                    }
                }
                items(project.clips, key = { it.id }) { ClipRow(project, it, progress[it.id]) { openClip(it.id) } }
            }
        }
    }

    if (finding) FindClipsSheet(
        title = "Find new clips", newVideo = false, onDismiss = { finding = false }, openSettings = openSettings,
        initial = FindOptions(project.language, project.length, project.useClaude),
    ) { options ->
        finding = false
        Store.update(id) { it.copy(length = options.length, useClaude = options.useClaude) }
        Jobs.analyze(context, Store.project(id)!!)
    }

    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this project?") },
        text = { Text("The clips and their edits are removed from Cut. The original video and exported clips stay on your phone.") },
        confirmButton = {
            TextButton({
                deleting = false
                back()
                Jobs.delete(project)
            }) { Text("Delete") }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Keep") } },
    )
}

@Composable
private fun ClipRow(project: Project, clip: Clip, progress: Progress?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick), Arrangement.spacedBy(16.dp)) {
        Thumbnail(
            Store.thumbnail(project.id, clip.id), null,
            Modifier.size(width = 72.dp, height = 128.dp).clip(MaterialTheme.shapes.medium),
        )
        Column(Modifier.weight(1f).align(Alignment.CenterVertically), Arrangement.spacedBy(6.dp)) {
            Text(clip.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Score ${clip.score}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    "${clock(clip.endMs - clip.startMs)} long, at ${clock(clip.startMs)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                progress != null -> ProgressLine(progress)
                clip.exportError != null -> Text(clip.exportError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                clip.exportedUri != null -> Text("Saved to gallery", style = MaterialTheme.typography.bodySmall)
                clip.reasons.isNotEmpty() -> Text(
                    clip.reasons.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

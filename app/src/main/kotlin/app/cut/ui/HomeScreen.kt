package app.cut.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.cut.MainActivity
import app.cut.R
import app.cut.data.Progress
import app.cut.data.Project
import app.cut.data.ProjectState
import app.cut.data.Store
import app.cut.media.VideoFiles
import app.cut.media.VideoInfo
import app.cut.work.Jobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun HomeScreen(openProject: (String) -> Unit, openSettings: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? MainActivity
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val projects by Store.projects.collectAsStateWithLifecycle()
    val progress by Store.progress.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf<Pair<Uri, VideoInfo>?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                picked = uri to withContext(Dispatchers.IO) { VideoFiles.read(context, uri) }
            } catch (e: Exception) {
                snackbar.showSnackbar(e.message ?: "This video can't be opened")
            }
        }
    }

    Scaffold(
        topBar = { Bar("Cut", actions = { Action(R.drawable.ic_settings, "Settings", openSettings) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text("Add video") }, icon = { Icon(painterResource(R.drawable.ic_add), "Add video") },
                onClick = { picker.launch(arrayOf("video/*")) },
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        },
    ) { padding ->
        if (projects.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(32.dp),
                Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                Text("Turn a long video into shorts", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Add a podcast or interview. Cut listens to it, finds the moments worth sharing, and makes vertical clips with captions.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(projects, key = { it.id }) { ProjectRow(it, progress[it.id]) { openProject(it.id) } }
            }
        }
    }

    picked?.let { (uri, info) ->
        FindClipsSheet(
            title = info.name, newVideo = true, onDismiss = { picked = null }, openSettings = openSettings,
        ) { options ->
            picked = null
            activity?.askForNotifications()
            scope.launch {
                try {
                    openProject(create(context, uri, info, options))
                } catch (e: SecurityException) {
                    snackbar.showSnackbar("Cut can't keep access to this video. Copy it to your phone first.")
                }
            }
        }
    }
}

private suspend fun create(context: Context, uri: Uri, info: VideoInfo, options: FindOptions): String = withContext(Dispatchers.IO) {
    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val project = Project(
        id = UUID.randomUUID().toString(), name = info.name, uri = uri.toString(), durationMs = info.durationMs,
        width = info.width, height = info.height, createdAt = System.currentTimeMillis(),
        language = options.language, length = options.length, useClaude = options.useClaude,
    )
    Store.add(project)
    VideoFiles.saveThumbnails(context, uri, mapOf(Store.thumbnail(project.id, "cover") to info.durationMs / 5))
    Jobs.analyze(context, project)
    project.id
}

@Composable
private fun ProjectRow(project: Project, progress: Progress?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Thumbnail(
            Store.thumbnail(project.id, "cover"), project.state,
            Modifier.size(width = 128.dp, height = 72.dp).clip(MaterialTheme.shapes.medium),
        )
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            when (project.state) {
                ProjectState.WORKING -> ProgressLine(progress)
                ProjectState.FAILED -> Text(
                    "Couldn't finish", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                )
                ProjectState.READY -> Text(
                    "${project.clips.size} ${if (project.clips.size == 1) "clip" else "clips"} from ${clock(project.durationMs)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

package app.cut.ui

import android.content.Intent
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.cut.MainActivity
import app.cut.R
import app.cut.core.CropPath
import app.cut.core.Transcript
import app.cut.core.Word
import app.cut.data.CaptionStyle
import app.cut.data.Clip
import app.cut.data.Framing
import app.cut.data.Project
import app.cut.data.Store
import app.cut.media.Framer
import app.cut.media.OUTPUT_WIDTH
import app.cut.media.OverlayRenderer
import app.cut.media.cropWidth
import app.cut.work.Jobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** How far a clip can be extended beyond where it was found, on each side. */
private const val MARGIN_MS = 30_000L
private const val SHORTEST_MS = 3_000L

@Composable
fun EditorScreen(projectId: String, clipId: String, back: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? MainActivity
    val scope = rememberCoroutineScope()
    val projects by Store.projects.collectAsStateWithLifecycle()
    val progress by Store.progress.collectAsStateWithLifecycle()
    val project = projects.find { it.id == projectId } ?: return
    val clip = project.clips.find { it.id == clipId } ?: return
    var transcript by remember { mutableStateOf<Transcript?>(null) }
    LaunchedEffect(projectId) { transcript = withContext(Dispatchers.IO) { Store.transcript(projectId) } }
    val words = transcript?.words.orEmpty()

    fun edit(change: (Clip) -> Clip) =
        Store.updateClip(projectId, clipId) { change(it).copy(exportedUri = null, exportError = null) }

    Scaffold(topBar = { Bar("Edit clip", back) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            Arrangement.spacedBy(20.dp),
        ) {
            Preview(project, clip, words, Modifier.align(Alignment.CenterHorizontally).height(440.dp).aspectRatio(9f / 16)) { x ->
                edit { it.copy(framing = Framing.MANUAL, manualX = x) }
            }

            val working = progress[clip.id]
            if (working != null) {
                ProgressLine(working)
            } else {
                clip.exportError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (clip.exportedUri == null) {
                        Button({
                            activity?.askForNotifications()
                            Jobs.export(context, project, listOf(clip))
                        }) { Text("Export") }
                    } else {
                        Button({
                            val send = Intent(Intent.ACTION_SEND).setType("video/mp4")
                                .putExtra(Intent.EXTRA_STREAM, Uri.parse(clip.exportedUri))
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, null))
                        }) { Text("Share") }
                        Text("Saved in Movies/Cut", Modifier.align(Alignment.CenterVertically), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Trim(project, clip, words) { start, end -> edit { it.copy(startMs = start, endMs = end) } }

            Column {
                Text("Framing", style = MaterialTheme.typography.titleSmall)
                Choice(Framing.entries, clip.framing, { it.label }) { framing -> edit { it.copy(framing = framing) } }
                if (project.cropWidth < 1f && clip.framing != Framing.FIT) Text(
                    "Drag the preview sideways to frame it yourself.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column {
                Text("Captions", style = MaterialTheme.typography.titleSmall)
                Choice(CaptionStyle.entries, clip.captions, { it.label }) { style -> edit { it.copy(captions = style) } }
                if (clip.captions != CaptionStyle.NONE) Words(clip, words) { index, text ->
                    val old = transcript ?: return@Words
                    val new = old.copy(words = old.words.toMutableList().also { it[index] = it[index].copy(text = text) })
                    transcript = new
                    edit { it }
                    scope.launch(Dispatchers.IO) { Store.saveTranscript(projectId, new) }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Headline", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Switch(
                        clip.showTitle, { on -> edit { it.copy(showTitle = on) } },
                        Modifier.semantics { contentDescription = "Show headline" },
                    )
                }
                if (clip.showTitle) {
                    var title by remember(clip.id) { mutableStateOf(clip.title) }
                    OutlinedTextField(
                        title, { title = it; edit { c -> c.copy(title = it) } }, Modifier.fillMaxWidth(),
                        supportingText = { Text("Shown for the first 5 seconds") }, maxLines = 3,
                    )
                }
            }
        }
    }
}

@Composable
private fun Preview(project: Project, clip: Clip, words: List<Word>, modifier: Modifier, onDrag: (Float) -> Unit) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE } }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }

    LaunchedEffect(clip.startMs, clip.endMs) {
        player.setMediaItem(
            MediaItem.Builder().setUri(project.uri).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clip.startMs).setEndPositionMs(clip.endMs).build(),
            ).build(),
        )
        player.prepare()
    }

    var path by remember { mutableStateOf<CropPath?>(null) }
    var scanning by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(clip.startMs, clip.endMs, clip.framing) {
        if (clip.framing != Framing.FOLLOW) return@LaunchedEffect
        path = null
        scanning = 0f
        try {
            path = Framer.cropPath(context, project, clip) { scanning = it }
        } finally {
            scanning = null
        }
    }

    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                position = player.currentPosition
                playing = player.isPlaying
            }
        })
        onDispose {}
    }
    LaunchedEffect(playing) {
        while (playing) withFrameNanos { position = player.currentPosition }
    }

    // Headline, trims and style all feed the renderer; it is cheap to rebuild.
    val renderer = remember(clip, words) { OverlayRenderer(clip, words) }
    val poster = rememberPicture(Store.thumbnail(project.id, clip.id))
    val cropWidth = project.cropWidth
    val current by rememberUpdatedState(clip)
    val currentPath by rememberUpdatedState(path)

    BoxWithConstraints(
        modifier.clip(MaterialTheme.shapes.large).background(Color.Black).clipToBounds()
            .clickable(onClickLabel = if (playing) "Pause" else "Play") { if (player.isPlaying) player.pause() else player.play() }
            .pointerInput(cropWidth) {
                if (cropWidth >= 1f) return@pointerInput
                var x = 0.5f
                detectHorizontalDragGestures(
                    onDragStart = {
                        x = if (current.framing == Framing.MANUAL) current.manualX else currentPath?.centerAt(position) ?: 0.5f
                    },
                ) { change, dx ->
                    if (current.framing == Framing.FIT) return@detectHorizontalDragGestures
                    change.consume()
                    x = (x - dx / size.width * cropWidth).coerceIn(cropWidth / 2, 1 - cropWidth / 2)
                    onDrag(x)
                }
            },
    ) {
        val fit = clip.framing == Framing.FIT && cropWidth < 1f
        val videoWidth = if (fit) maxWidth else maxWidth / cropWidth
        val videoHeight = videoWidth * (project.height.toFloat() / project.width)
        if (fit && poster != null) {
            Image(poster, null, Modifier.fillMaxSize().blur(24.dp).alpha(0.5f), contentScale = ContentScale.Crop)
        }
        AndroidView(
            factory = { TextureView(it).also(player::setVideoTextureView) },
            modifier = Modifier.align(Alignment.Center)
                .offset {
                    if (fit) return@offset IntOffset.Zero
                    val center = if (clip.framing == Framing.MANUAL) clip.manualX else path?.centerAt(position) ?: 0.5f
                    val safe = center.coerceIn(cropWidth / 2, 1 - cropWidth / 2)
                    IntOffset(((0.5f - safe) * videoWidth.toPx()).roundToInt(), 0)
                }
                .requiredSize(videoWidth, videoHeight),
        )
        Canvas(Modifier.fillMaxSize()) {
            val factor = size.width / OUTPUT_WIDTH
            scale(factor, factor, androidx.compose.ui.geometry.Offset.Zero) {
                drawIntoCanvas { renderer.draw(it.nativeCanvas, position) }
            }
        }
        if (!playing) Icon(
            painterResource(R.drawable.ic_play), "Play",
            Modifier.align(Alignment.Center).background(Color(0x99000000), MaterialTheme.shapes.extraLarge).padding(12.dp).size(36.dp),
            tint = Color.White,
        )
        scanning?.let {
            Text(
                "Finding the speaker · ${(it * 100).toInt()}%",
                Modifier.align(Alignment.BottomCenter).padding(12.dp).background(Color(0xCC000000), MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium, color = Color.White,
            )
        }
    }
}

@Composable
private fun Trim(project: Project, clip: Clip, words: List<Word>, onChange: (Long, Long) -> Unit) {
    // The window stays put while trimming, so the handles do not jump.
    val window = remember(clip.id) {
        maxOf(0, clip.startMs - MARGIN_MS).toFloat()..minOf(project.durationMs, clip.endMs + MARGIN_MS).toFloat()
    }
    var range by remember(clip.startMs, clip.endMs) { mutableStateOf(clip.startMs.toFloat()..clip.endMs.toFloat()) }
    Column {
        Row {
            Text("Trim", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(
                "${clock(range.start.toLong())} to ${clock(range.endInclusive.toLong())}, ${clock((range.endInclusive - range.start).toLong())} long",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RangeSlider(
            value = range,
            onValueChange = { if (it.endInclusive - it.start >= SHORTEST_MS) range = it },
            valueRange = window,
            onValueChangeFinished = {
                var start = range.start.toLong()
                var end = range.endInclusive.toLong()
                // Snap to the nearest word so that nothing starts or stops mid-syllable. An untouched handle stays exact.
                if (start != clip.startMs) {
                    words.minByOrNull { abs(it.startMs - start) }?.takeIf { abs(it.startMs - start) < 700 }?.let { start = maxOf(0, it.startMs - 80) }
                }
                if (end != clip.endMs) {
                    words.minByOrNull { abs(it.endMs - end) }?.takeIf { abs(it.endMs - end) < 700 }?.let { end = minOf(project.durationMs, it.endMs + 150) }
                }
                range = start.toFloat()..end.toFloat()
                if (end - start >= SHORTEST_MS / 2 && (start != clip.startMs || end != clip.endMs)) onChange(start, end)
            },
        )
    }
}

/** The clip's words; tapping one corrects what the recogniser misheard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Words(clip: Clip, words: List<Word>, onEdit: (Int, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    if (!open) {
        OutlinedButton({ open = true }) { Text("Correct the words") }
        return
    }
    Text("Tap a word to correct it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(Modifier.padding(top = 8.dp)) {
        words.forEachIndexed { i, word ->
            if ((word.startMs + word.endMs) / 2 in clip.startMs until clip.endMs) Text(
                word.text.ifBlank { "·" },
                Modifier.clip(MaterialTheme.shapes.small).clickable { editing = i }.padding(horizontal = 5.dp, vertical = 8.dp),
            )
        }
    }
    editing?.let { index ->
        var text by remember(index) { mutableStateOf(words[index].text) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Correct caption") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, supportingText = { Text("Leave empty to hide the word") }) },
            confirmButton = { TextButton({ onEdit(index, text.trim()); editing = null }) { Text("Save") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
}

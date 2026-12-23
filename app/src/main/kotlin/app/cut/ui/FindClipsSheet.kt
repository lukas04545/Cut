package app.cut.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.cut.core.ClipLength
import app.cut.data.Language
import app.cut.data.Settings
import app.cut.media.SpeechModels
import java.util.Locale

data class FindOptions(val language: Language, val length: ClipLength, val useClaude: Boolean)

private fun phoneLanguage() = when (Locale.getDefault().language) {
    "de" -> Language.GERMAN
    "es" -> Language.SPANISH
    "fr" -> Language.FRENCH
    "it" -> Language.ITALIAN
    "pt" -> Language.PORTUGUESE
    "nl" -> Language.DUTCH
    "pl" -> Language.POLISH
    "tr" -> Language.TURKISH
    "ru" -> Language.RUSSIAN
    "hi" -> Language.HINDI
    else -> Language.ENGLISH
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindClipsSheet(
    title: String,
    newVideo: Boolean,
    onDismiss: () -> Unit,
    openSettings: () -> Unit,
    initial: FindOptions = FindOptions(phoneLanguage(), ClipLength.MEDIUM, true),
    onConfirm: (FindOptions) -> Unit,
) {
    var options by remember { mutableStateOf(initial) }
    val key by Settings.claudeKey.collectAsStateWithLifecycle()
    val context = LocalContext.current

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp), Arrangement.spacedBy(20.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
            if (!newVideo) Text(
                "This replaces the current clips and their edits. Exported videos stay in your gallery.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // The transcript is reused later, so its language can only be chosen once.
            if (newVideo) Column {
                Text("Spoken language", style = MaterialTheme.typography.titleSmall)
                Choice(Language.entries, options.language, { it.label }) { options = options.copy(language = it) }
                if (!SpeechModels.isInstalled(context, options.language)) Text(
                    "Needs a one-time download of about 40 MB.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column {
                Text("Clip length", style = MaterialTheme.typography.titleSmall)
                Choice(ClipLength.entries, options.length, { it.label }) { options = options.copy(length = it) }
            }
            Row(
                Modifier.fillMaxWidth().clickable { if (key == null) openSettings() else options = options.copy(useClaude = !options.useClaude) },
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Let Claude choose", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (key == null) "Better picks and titles. Add an API key in Settings to use it."
                        else "Sends the transcript, not the video, to Anthropic.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(key != null && options.useClaude, { options = options.copy(useClaude = it) }, enabled = key != null)
            }
            Button({ onConfirm(options) }, Modifier.fillMaxWidth()) { Text("Find clips") }
        }
    }
}

@Composable
fun <T> Choice(all: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        // The current choice may be far down the list, so long lists start with it.
        val order = remember(all) { if (all.size > 5) listOf(selected) + (all - selected) else all }
        for (item in order) FilterChip(item == selected, { onSelect(item) }, { Text(label(item)) })
    }
}

package app.cut.ui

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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.cut.core.ClipLength
import app.cut.data.Language
import app.cut.data.LocalLlm
import app.cut.data.Picker
import app.cut.data.Settings
import app.cut.media.LocalLlms
import app.cut.media.SpeechModels
import java.util.Locale

data class FindOptions(val language: Language, val length: ClipLength, val picker: Picker)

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

private fun defaultPicker() = Settings.picker ?: if (Settings.claudeKey.value != null) Picker.CLAUDE else Picker.QUICK

fun LocalLlm.size() = String.format(Locale.getDefault(), "%.1f GB", bytes / 1e9)

private fun describe(picker: Picker, hasKey: Boolean, installed: Boolean): String {
    val llm = picker.llm
    val download = if (llm == null || installed) "" else " Needs a one-time download of ${llm.size()}, best on Wi-Fi."
    return when (picker) {
        Picker.QUICK -> "Ranks passages by keywords, delivery and pacing. Fast, but it doesn't understand what is said."
        Picker.SMALL_AI -> "Reads the best passages on your phone and keeps the ones that work on their own. Takes longer.$download"
        Picker.LARGE_AI -> "Like Small AI, with better judgement, and it writes the headlines.$download"
        Picker.CLAUDE -> if (hasKey) "Reads everything and writes headlines. Sends the transcript, not the video, to Anthropic."
        else "Reads everything and writes headlines. Needs an API key."
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindClipsSheet(
    title: String,
    newVideo: Boolean,
    onDismiss: () -> Unit,
    openSettings: () -> Unit,
    initial: FindOptions = FindOptions(phoneLanguage(), ClipLength.MEDIUM, defaultPicker()),
    onConfirm: (FindOptions) -> Unit,
) {
    val context = LocalContext.current
    val pickers = remember { Picker.entries.filter { it.llm == null || LocalLlms.isSupported(context, it.llm) } }
    var options by remember { mutableStateOf(if (initial.picker in pickers) initial else initial.copy(picker = Picker.QUICK)) }
    val key by Settings.claudeKey.collectAsStateWithLifecycle()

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
            Column {
                Text("Who picks the clips", style = MaterialTheme.typography.titleSmall)
                Choice(pickers, options.picker, { it.label }) { options = options.copy(picker = it) }
                Text(
                    describe(options.picker, key != null, options.picker.llm?.let { LocalLlms.isInstalled(context, it) } == true),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (options.picker == Picker.CLAUDE && key == null) TextButton(openSettings) { Text("Add API key") }
            }
            Button({
                Settings.picker = options.picker
                onConfirm(options)
            }, Modifier.fillMaxWidth(), enabled = options.picker != Picker.CLAUDE || key != null) { Text("Find clips") }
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

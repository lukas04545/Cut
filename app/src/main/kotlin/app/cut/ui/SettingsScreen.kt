package app.cut.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.cut.data.LocalLlm
import app.cut.data.ProjectState
import app.cut.data.Settings
import app.cut.data.Store
import app.cut.media.LocalLlms

@Composable
fun SettingsScreen(back: () -> Unit) {
    val saved by Settings.claudeKey.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var installed by remember { mutableStateOf(LocalLlm.entries.filter { LocalLlms.hasFiles(context, it) }) }
    val projects by Store.projects.collectAsStateWithLifecycle()
    val busy = projects.any { it.state == ProjectState.WORKING }
    var entry by remember { mutableStateOf("") }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    Scaffold(topBar = { Bar("Settings", back) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(16.dp),
        ) {
            Text("On-device AI", style = MaterialTheme.typography.titleLarge)
            Text(
                if (LocalLlm.entries.none { LocalLlms.isSupported(context, it) }) "This phone can't run it. It needs a 64-bit system and at least 4 GB of memory."
                else if (installed.isEmpty()) "Nothing downloaded. Choose an AI when you find clips, and it downloads then."
                else "Runs on this phone and sends nothing anywhere. Delete a model to free up space; it downloads again when you next use it.",
                style = MaterialTheme.typography.bodyMedium, color = quiet,
            )
            for (llm in installed) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${llm.label}, ${llm.size()}", Modifier.weight(1f).padding(top = 12.dp))
                TextButton({
                    LocalLlms.delete(context, llm)
                    installed = installed - llm
                }, enabled = !busy) { Text("Delete") }
            }
            Text("Claude", style = MaterialTheme.typography.titleLarge)
            Text(
                "With an API key, Claude can read the whole transcript, pick the clips and write the headlines.",
                style = MaterialTheme.typography.bodyMedium, color = quiet,
            )
            if (saved == null) {
                OutlinedTextField(
                    entry, { entry = it }, Modifier.fillMaxWidth(), label = { Text("API key") }, singleLine = true,
                    placeholder = { Text("sk-ant-…") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Button({ Settings.setClaudeKey(entry); entry = "" }, enabled = entry.isNotBlank()) { Text("Save key") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A key is saved.", Modifier.weight(1f).padding(top = 12.dp))
                    TextButton({ Settings.setClaudeKey(null) }) { Text("Remove key") }
                }
            }
            Text(
                "Create a key at platform.claude.com. Usage is billed to your Anthropic account; an hour of talking typically costs " +
                    "well under a dollar. The key is stored encrypted on this phone, and only the transcript is sent, never audio or video.",
                style = MaterialTheme.typography.bodySmall, color = quiet,
            )
        }
    }
}

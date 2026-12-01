package app.veil.ui.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.veil.protocol.Limits
import app.veil.ui.ChatViewModel
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.RooftopArt
import app.veil.ui.theme.Veil
import app.veil.ui.widget.HudButton
import app.veil.ui.widget.Portrait
import app.veil.ui.widget.ScreenTopBar

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewGroupScreen(viewModel: ChatViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    val selected = remember { mutableStateOf(setOf<String>()) }
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val verified = contacts.filter { it.verified }
    val focus = LocalFocusManager.current
    val limit = Limits.MAX_GROUP_MEMBERS - 1
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("New private group", onBack = viewModel::goBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!WindowInsets.isImeVisible) {
                ArtworkView(RooftopArt, Modifier.widthIn(max = 420.dp).fillMaxWidth())
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text("Group name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Select up to seven verified contacts. All members must be online during setup.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth()
            )
            verified.forEach { contact ->
                val checked = contact.userId in selected.value
                val enabled = checked || selected.value.size < limit
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Veil.palette.panel)
                        .border(1.dp, if (checked) Veil.accent else Veil.palette.line)
                        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox) { on ->
                            selected.value =
                                if (on) selected.value + contact.userId else selected.value - contact.userId
                        }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Portrait(contact.displayName, size = 48.dp)
                    Text(
                        contact.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(horizontal = 14.dp)
                    )
                    Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
                }
            }
            if (verified.isEmpty()) {
                Text("Verify at least one contact first.", color = MaterialTheme.colorScheme.error)
            }
        }
        HudButton(
            "Create group",
            { viewModel.createGroup(name, selected.value.toList()) },
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            enabled = name.isNotBlank() && selected.value.isNotEmpty()
        )
    }
}

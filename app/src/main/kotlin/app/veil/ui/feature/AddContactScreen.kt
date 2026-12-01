package app.veil.ui.feature

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.Role
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.ScannerArt
import app.veil.ui.widget.HudButton
import app.veil.ui.widget.HudOutlineButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import app.veil.ui.ChatViewModel
import app.veil.ui.widget.PairingCard
import app.veil.ui.widget.ScreenTopBar
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddContactScreen(viewModel: ChatViewModel) {
    var pasted by remember { mutableStateOf("") }
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.takeIf { it.isNotBlank() }?.let(viewModel::importInvite)
    }
    // An invite is a few thousand characters, so it is read as a whole and only described here.
    val preview = remember(pasted) {
        if (pasted.isBlank()) null else runCatching { viewModel.invitePreview(pasted) }.getOrNull()
    }

    fun pasteFromClipboard() {
        val clip = context.getSystemService(android.content.ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString()
            ?.trim()
        if (!text.isNullOrEmpty()) pasted = text.take(32 * 1024)
    }

    fun scan() {
        scanner.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(com.google.zxing.BarcodeFormat.QR_CODE.name)
                .setPrompt("Scan a Veil invite")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
        )
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Add a contact", onBack = viewModel::goBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                "Ask your contact for a Veil invite, then paste it here. Never accept one from a " +
                    "source you do not trust: the link is what grants access."
            )
            if (!WindowInsets.isImeVisible) {
                ArtworkView(
                    ScannerArt,
                    Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = "Scan invite QR") { scan() },
                    description = "Scan invite QR"
                )
            }
            HudButton("Paste invite from clipboard", ::pasteFromClipboard, Modifier.fillMaxWidth())
            HudOutlineButton("Scan invite QR", ::scan, Modifier.fillMaxWidth())

            // Capped to three lines: the field scrolls internally instead of pushing the actions
            // off the screen, which is what a multi-thousand-character paste used to do.
            OutlinedTextField(
                value = pasted,
                onValueChange = { pasted = it.take(32 * 1024) },
                label = { Text("Signed invite or veil:// link") },
                minLines = 3,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            PairingCard(status, onCancel = viewModel::cancelPairing)
            status.lastError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            if (preview != null) {
                Text(
                    "Invite from ${preview.displayName}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    preview.onionAddress,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (preview.expired) {
                    Text(
                        "This invite has expired. Ask for a new one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else if (pasted.isNotBlank()) {
                Text(
                    "That does not look like a complete Veil invite. Copy the whole link, including " +
                        "everything after veil://invite?.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        // Actions stay pinned so they are reachable whatever the pasted text does to the layout.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HudButton(
                "Connect",
                { viewModel.importInvite(pasted) },
                Modifier.weight(1f),
                enabled = pasted.isNotBlank() && !busy
            )
            TextButton(onClick = { pasted = "" }, enabled = pasted.isNotEmpty()) { Text("Clear") }
        }
    }
}

package app.veil.ui.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.veil.data.ContactRecord
import app.veil.data.ConversationRecord
import app.veil.ui.ChatViewModel
import app.veil.ui.Screen
import app.veil.ui.theme.Veil
import app.veil.ui.widget.HudButton
import app.veil.ui.widget.HudOutlineButton
import app.veil.ui.widget.HudPanel
import app.veil.ui.widget.PairingCard
import app.veil.ui.widget.Portrait
import app.veil.ui.widget.PortraitKind
import app.veil.ui.widget.ScreenTopBar
import app.veil.ui.widget.SectionTag

@Composable
fun ContactsScreen(viewModel: ChatViewModel) {
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    var revokeTarget by remember { mutableStateOf<ContactRecord?>(null) }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Contacts", onBack = viewModel::goBack)

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HudButton("Invite", { viewModel.createInvite() }, Modifier.weight(1f), enabled = status.tor == "on")
            HudOutlineButton("Add", { viewModel.navigate(Screen.AddContact) }, Modifier.weight(1f))
            HudOutlineButton("Group", { viewModel.navigate(Screen.NewGroup) }, Modifier.weight(1f))
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            if (status.tor != "on") {
                item(key = "tor") {
                    Text(
                        "Connect to Tor in Settings before creating an invite.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Veil.palette.warning,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
            if (status.pairing != null) {
                item(key = "pairing") { PairingCard(status, onCancel = viewModel::cancelPairing) }
            }
            status.lastError?.let { error ->
                item(key = "error") {
                    HudPanel(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) {
                        Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::dismissError) { Text("Dismiss") }
                    }
                }
            }
            item(key = "heading") { SectionTag("Known devices", Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
            if (contacts.isEmpty()) {
                item(key = "empty") {
                    HudPanel(Modifier.padding(horizontal = 16.dp)) {
                        Text("No contacts yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Share your invite or scan someone else’s.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(contacts, key = { it.userId }) { contact ->
                    ContactRow(
                        contact = contact,
                        online = status.peers[contact.userId]?.connected == true,
                        onClick = {
                            if (contact.verified) {
                                viewModel.navigate(Screen.Chat(ConversationRecord.directId(contact.userId)))
                            } else {
                                viewModel.navigate(Screen.VerifyContact(contact.userId))
                            }
                        },
                        onVerify = { viewModel.navigate(Screen.VerifyContact(contact.userId)) },
                        onRemove = { revokeTarget = contact }
                    )
                }
            }
        }
    }

    revokeTarget?.let { contact ->
        AlertDialog(
            onDismissRequest = { revokeTarget = null },
            title = { Text("Remove ${contact.displayName}?") },
            text = {
                Text(
                    "This deletes the direct conversation, cryptographic session, and local Tor " +
                        "authorization files. The other device is blocked by the app but retains its own copy."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteContact(contact.userId)
                    revokeTarget = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { revokeTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ContactRow(
    contact: ContactRecord,
    online: Boolean,
    onClick: () -> Unit,
    onVerify: () -> Unit,
    onRemove: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val warning = Veil.palette.warning
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .background(Veil.palette.panel)
            .border(1.dp, if (contact.verified) Veil.palette.line else warning)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Portrait(
            contact.displayName,
            kind = if (contact.verified) PortraitKind.Person else PortraitKind.Unverified
        )
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                contact.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                when {
                    !contact.verified -> "VERIFICATION REQUIRED"
                    online -> "ONLINE"
                    else -> "OFFLINE"
                },
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    !contact.verified -> warning
                    online -> Veil.accent
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        if (!contact.verified) {
            TextButton(onClick = onVerify) { Text("VERIFY", color = warning) }
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More options for ${contact.displayName}")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (!contact.verified) {
                    DropdownMenuItem(
                        text = { Text("Verify safety number") },
                        onClick = { menuOpen = false; onVerify() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Remove") },
                    onClick = { menuOpen = false; onRemove() }
                )
            }
        }
    }
}

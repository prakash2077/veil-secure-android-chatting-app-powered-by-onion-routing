package app.veil.ui.feature

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.veil.data.ConversationRecord
import app.veil.engine.EngineStatus
import app.veil.ui.ChatViewModel
import app.veil.ui.Screen
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.CityMapArt
import app.veil.ui.theme.Veil
import app.veil.ui.widget.GlitchText
import app.veil.ui.widget.HudButton
import app.veil.ui.widget.HudPanel
import app.veil.ui.widget.PairingCard
import app.veil.ui.widget.Portrait
import app.veil.ui.widget.PortraitKind
import app.veil.ui.widget.SectionTag
import app.veil.ui.widget.UpdatePanel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun listTimestamp(epochMillis: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = epochMillis }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    val date = Date(epochMillis)
    // Built per call so a locale change while the app is running is honoured.
    val format = if (sameDay) "HH:mm" else "MMM d"
    return SimpleDateFormat(format, Locale.getDefault()).format(date)
}

@Composable
fun HomeScreen(viewModel: ChatViewModel) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.markNotificationPromptAsked()
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !viewModel.notificationPromptAsked) {
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Column(Modifier.fillMaxSize()) {
        HomeTopBar(
            onContacts = { viewModel.navigate(Screen.Contacts) },
            onSettings = { viewModel.navigate(Screen.Settings()) }
        )
        // Everything between the bar and the primary action scrolls, so short or landscape screens
        // never squeeze the conversation list to nothing.
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            item(key = "map") { TorMap(status) }
            if (status.tor != "on" || status.lastError != null) {
                item(key = "connection") {
                    ConnectionBanner(status, onConnect = viewModel::startTor, onDismiss = viewModel::dismissError)
                }
            }
            if (status.pairing != null) {
                item(key = "pairing") { PairingCard(status, onCancel = viewModel::cancelPairing) }
            }
            item(key = "update") { UpdatePanel(viewModel, Modifier.padding(horizontal = 20.dp)) }
            item(key = "heading") { SectionTag("Channels", Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
            if (conversations.isEmpty()) {
                item(key = "empty") {
                    HudPanel(Modifier.padding(horizontal = 20.dp)) {
                        Text("No conversations yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Add a verified contact or create a private group.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(conversations, key = { it.id }) { conversation ->
                    val online = conversation.type == ConversationRecord.DIRECT &&
                        status.peers[conversation.id.removePrefix("direct:")]?.connected == true
                    ConversationRow(conversation, online) { viewModel.navigate(Screen.Chat(conversation.id)) }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Veil sends only while Tor is connected. Nothing is queued for offline contacts.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HudButton("+ New chat", { viewModel.navigate(Screen.Contacts) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun TorMap(status: EngineStatus) {
    val headline = when (status.tor) {
        "on" -> "TOR LINK ACTIVE"
        "starting" -> "TOR LINKING ${status.torProgress}%"
        else -> "TOR LINK DOWN"
    }
    val detail = when (status.tor) {
        "on" -> "ONION SERVICE UP"
        "starting" -> "PLEASE WAIT"
        else -> "NOT REACHABLE"
    }
    ArtworkView(
        CityMapArt,
        Modifier.widthIn(max = 520.dp).fillMaxWidth(),
        description = "$headline. $detail.",
        labels = mapOf("TOR LINK ACTIVE" to headline, "ONION SERVICE UP" to detail)
    )
}

@Composable
private fun HomeTopBar(onContacts: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.weight(1f).padding(start = 8.dp)) {
            GlitchText("VEIL_", MaterialTheme.typography.headlineMedium.copy(letterSpacing = 5.sp))
        }
        val frame = Modifier.size(48.dp).border(1.dp, Veil.palette.line)
        IconButton(onClick = onContacts, modifier = frame) {
            Icon(Icons.Filled.People, contentDescription = "Contacts")
        }
        IconButton(onClick = onSettings, modifier = frame) {
            Icon(Icons.Filled.Settings, contentDescription = "Settings")
        }
    }
}

/** Only visible while Tor is unusable or something failed. */
@Composable
private fun ConnectionBanner(status: EngineStatus, onConnect: () -> Unit, onDismiss: () -> Unit) {
    HudPanel(Modifier.padding(horizontal = 20.dp), color = Veil.palette.warning) {
        Text(
            when {
                status.tor == "on" -> "Something needs attention"
                status.tor == "starting" && status.torProgress > 0 ->
                    "Connecting to Tor… ${status.torProgress}%"
                status.tor == "starting" -> "Connecting to Tor…"
                else -> "Not connected to Tor"
            },
            style = MaterialTheme.typography.titleSmall,
            color = Veil.palette.warning
        )
        status.lastError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (status.tor == "on") {
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        } else if (status.tor != "starting") {
            HudButton("Connect", onConnect)
        }
    }
}

@Composable
private fun ConversationRow(conversation: ConversationRecord, online: Boolean, onClick: () -> Unit) {
    val group = conversation.type == ConversationRecord.GROUP
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .background(Veil.palette.panel)
            .border(1.dp, if (online) Veil.accent else Veil.palette.line)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Portrait(conversation.title, kind = if (group) PortraitKind.Group else PortraitKind.Person)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                conversation.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                when {
                    group -> "PRIVATE GROUP"
                    online -> "DIRECT · ONLINE"
                    else -> "DIRECT · OFFLINE"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (online) Veil.accent else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            listTimestamp(conversation.updatedAt),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

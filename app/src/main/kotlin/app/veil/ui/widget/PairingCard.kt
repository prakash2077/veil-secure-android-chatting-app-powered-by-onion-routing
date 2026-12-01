package app.veil.ui.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.veil.engine.EngineStatus
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.PairingArt
import app.veil.ui.theme.Veil

/**
 * Progress of a pairing this device started. Pairing runs in the background for as long as the
 * other phone takes to become reachable, so its state has to stay visible until it ends.
 */
@Composable
fun PairingCard(status: EngineStatus, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val pairing = status.pairing ?: return
    val connected = status.peers[pairing.userId]?.connected == true
    HudPanel(modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = Veil.accent) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "Pairing with ${pairing.displayName}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f)
            )
            StatusTag("In progress", Veil.palette.warning)
        }
        // Decoration only: Tor reports no per-hop progress, so the route never claims any.
        ArtworkView(
            PairingArt,
            Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            labels = mapOf("WREN" to pairing.displayName.take(6).uppercase())
        )
        Text(
            when {
                status.tor != "on" -> "Waiting for Tor to connect…"
                pairing.requestSent -> "Request sent. Waiting for their answer…"
                connected -> "Connected. Sending the pairing request…"
                else -> "Reaching their device over Tor. This can take a few minutes."
            },
            style = MaterialTheme.typography.bodySmall
        )
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(
            "Keep Veil connected on both phones.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onCancel) { Text("Cancel pairing", color = MaterialTheme.colorScheme.error) }
    }
}

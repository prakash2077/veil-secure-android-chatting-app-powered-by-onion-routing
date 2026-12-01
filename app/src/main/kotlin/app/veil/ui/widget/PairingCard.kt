package app.veil.ui.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.veil.engine.EngineStatus

/**
 * Progress of a pairing this device started. Pairing runs in the background for as long as the
 * other phone takes to become reachable, so its state has to stay visible until it ends.
 */
@Composable
fun PairingCard(status: EngineStatus, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val pairing = status.pairing ?: return
    val connected = status.peers[pairing.userId]?.connected == true
    Card(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Pairing with ${pairing.displayName}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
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
            TextButton(onClick = onCancel) { Text("Cancel pairing") }
        }
    }
}

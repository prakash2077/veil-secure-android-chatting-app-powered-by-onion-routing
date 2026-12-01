package app.veil.ui.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.veil.ui.ChatViewModel
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.ScanArt
import app.veil.ui.theme.Veil
import app.veil.ui.widget.HudButton
import app.veil.ui.widget.HudPanel
import app.veil.ui.widget.ScreenTopBar

@Composable
fun VerifyContactScreen(contactId: String, viewModel: ChatViewModel) {
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val contact = contacts.firstOrNull { it.userId == contactId }
    val verified = contact?.verified == true
    val safetyNumber = remember(contactId, contact != null) {
        if (contact == null) "" else viewModel.safetyNumber(contactId)
    }
    val name = contact?.displayName ?: "Unknown contact"
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar("Verify contact", onBack = viewModel::goBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val state = if (verified) "VERIFIED" else "UNVERIFIED"
            ArtworkView(
                ScanArt,
                Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                description = "Identity check: $name, $state",
                labels = mapOf(
                    "NOVA" to name.take(11).uppercase(),
                    "UNVERIFIED" to state,
                    "?" to if (verified) "OK" else "?"
                )
            )
            Text(name, style = MaterialTheme.typography.titleLarge)
            Text(
                "Compare these 60 digits using a second channel: a call, in person, or another trusted messenger.",
                style = MaterialTheme.typography.bodyMedium
            )
            DigitGrid(safetyNumber)
            HudPanel(color = MaterialTheme.colorScheme.error) {
                Text(
                    "If any digit differs, do not verify. Remove the contact and exchange a new invite.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                "Your contact has to do the same on their phone: messages are accepted only after " +
                    "each side has verified the other.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HudButton(
            if (verified) "Verified" else "The digits match",
            { viewModel.verifyContact(contactId) },
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            enabled = contact != null && !verified
        )
    }
}

/** The number in groups of five, three to a row, in reading order. */
@Composable
private fun DigitGrid(number: String) {
    SelectionContainer {
        Column(
            Modifier.fillMaxWidth().semantics { contentDescription = number.chunked(5).joinToString(", ") },
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            number.chunked(5).chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { group ->
                        Text(
                            group,
                            style = MaterialTheme.typography.titleMedium,
                            color = Veil.accent,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier
                                .weight(1f)
                                .background(Veil.palette.panel)
                                .border(1.dp, Veil.palette.line)
                                .padding(vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }
}

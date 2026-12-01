package app.veil.ui.feature

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.veil.ui.ChatViewModel
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.HeroArt
import app.veil.ui.theme.Veil
import app.veil.ui.widget.GlitchText
import app.veil.ui.widget.HudButton
import app.veil.ui.widget.StatusTag

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun OnboardingScreen(viewModel: ChatViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val typing = WindowInsets.isImeVisible
    fun create() {
        if (!busy && name.isNotBlank()) viewModel.createIdentity(name)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // The artwork makes way for the keyboard, so the field and button stay on screen.
        if (!typing) ArtworkView(HeroArt, Modifier.widthIn(max = 420.dp).fillMaxWidth())
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            GlitchText("VEIL", MaterialTheme.typography.displayMedium.copy(letterSpacing = 8.sp))
            StatusTag("Go dark", Veil.palette.warning)
            Text(
                "Private messaging over Tor. No account, phone number, or central provider.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text("Display name") },
                supportingText = { Text("Use a name your contacts will recognize.") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { create() }),
                modifier = Modifier.fillMaxWidth()
            )
            HudButton(
                "Create private identity",
                ::create,
                Modifier.fillMaxWidth(),
                enabled = !busy && name.isNotBlank()
            )
            Text(
                "Online-only: messages are not queued while a contact is offline. " +
                    "Verify every contact’s safety number through a second channel before sending.",
                style = MaterialTheme.typography.bodySmall,
                color = Veil.palette.warning
            )
        }
    }
}

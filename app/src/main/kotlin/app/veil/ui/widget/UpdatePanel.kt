package app.veil.ui.widget

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.veil.ui.ChatViewModel
import app.veil.ui.theme.Veil
import app.veil.update.UpdateState

/** A downloaded update and what, if anything, it still needs from the user. */
@Composable
fun UpdatePanel(viewModel: ChatViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(viewModel.canInstallUpdates) }
    // The permission is granted on a system screen, so it is re-read on the way back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = viewModel.canInstallUpdates }

    when (val current = state) {
        is UpdateState.Downloading -> HudPanel(modifier, color = Veil.accent) {
            Text("Downloading Veil ${current.versionName}… ${(current.progress * 100).toInt()}%")
            LinearProgressIndicator(progress = { current.progress })
        }
        is UpdateState.Ready -> HudPanel(modifier, color = Veil.accent) {
            Text("Veil ${current.versionName} is ready", style = MaterialTheme.typography.titleSmall)
            Text(
                if (allowed) {
                    "Installing restarts Veil. With automatic updates on, it also installs by itself " +
                        "while the app is closed."
                } else {
                    "Android needs your permission before Veil can install its own updates."
                },
                style = MaterialTheme.typography.bodySmall
            )
            if (allowed) {
                HudButton("Install now", viewModel::installUpdate)
            } else {
                HudButton("Allow updates", { context.startActivity(viewModel.installPermissionIntent()) })
            }
        }
        is UpdateState.Installing -> HudPanel(modifier, color = Veil.accent) {
            Text("Installing Veil ${current.versionName}…")
        }
        else -> Unit
    }
}

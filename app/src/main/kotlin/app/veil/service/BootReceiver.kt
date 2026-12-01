package app.veil.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.veil.VeilApplication

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!updated && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val application = context.applicationContext as? VeilApplication ?: return
        val settings = application.container.settings
        // An update stops the app; bring the connection back for anyone who had it automatic.
        val enabled = settings.bootRestart || (updated && settings.torAutoConnect)
        if (enabled && application.container.identity.current.value != null) {
            runCatching { VeilService.start(context) }
        }
    }
}

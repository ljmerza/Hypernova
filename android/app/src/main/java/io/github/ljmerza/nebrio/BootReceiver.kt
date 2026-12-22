package io.github.ljmerza.nebrio

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.ljmerza.nebrio.data.AndroidCore
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.entry.BootRules

/** Brings the connection service back after the phone restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BootRules.onBroadcast(
            BootRules.broadcast(intent.action, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED),
            startCore = { AndroidCore.init(context.applicationContext as Application) },
            wantsService = { Kernel.needsService() },
            startService = { ConnectionService.switchOn(context) },
        )
    }
}

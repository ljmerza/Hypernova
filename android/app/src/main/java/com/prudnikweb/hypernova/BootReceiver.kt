// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.entry.BootRules

/** Brings the connection service back after the phone restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BootRules.onBroadcast(
            BootRules.broadcast(intent.action, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED),
            startCore = { AndroidCore.init(context.applicationContext as Application) },
            wantsService = { Kernel.needsService() },
            startService = { ConnectionService.start(context) },
        )
    }
}

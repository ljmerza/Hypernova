// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.App
import com.prudnikweb.hypernova.data.AppUpgrader
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import com.prudnikweb.hypernova.data.ComputerResources
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.ui.theme.HypernovaTheme
import com.prudnikweb.hypernova.ui.share.ShareStart
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.prudnikweb.hypernova.entry.Arrival
import com.prudnikweb.hypernova.entry.ArrivalStep
import com.prudnikweb.hypernova.entry.Commands
import com.prudnikweb.hypernova.entry.ComponentForm
import com.prudnikweb.hypernova.entry.EntryNames
import com.prudnikweb.hypernova.entry.IntentForm
import com.prudnikweb.hypernova.entry.NotificationAsk
import com.prudnikweb.hypernova.entry.NotificationAsking
import com.prudnikweb.hypernova.entry.changesAfterFirst

/** The app's one Activity: holds the screens; every link and every tap on a notification, widget or shortcut arrives here. */
class MainActivity : ComponentActivity() {
    private val vm: StationViewModel by viewModels()

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (savedInstanceState == null) {
            if (Arrival.cleansUpOldUpdate(AppUpgrader.state)) AppUpgrader.cleanUp(this)
            handle(intent)
        }
        setContent { HypernovaTheme { App(vm, askNotifications = ::askNotifications) } }
        lifecycleScope.launch {
            snapshotFlow { HostWords.os }.changesAfterFirst().collect { recreate() }
        }
    }

    override fun getResources(): Resources = ComputerResources.wrap(super.getResources())

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.setVisible(true)
        AppUpgrader.resumed(this)
    }

    override fun onStop() {
        vm.setVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) DebugLog.stopped("the last screen closed; the background link may go on")
        super.onDestroy()
    }

    private fun handle(intent: Intent?) {
        if (intent == null) return
        val form = IntentForm(
            action = intent.action,
            dataString = intent.dataString,
            isView = intent.action == Intent.ACTION_VIEW,
            fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0,
            isCommand = isCommand(intent, packageName),
            session = intent.getStringExtra(EXTRA_SESSION),
            server = intent.getStringExtra(EXTRA_SERVER),
        )
        val plan = Arrival.plan(
            form,
            allServers = vm.allServers,
            sharedOwns = { ShareStart.owns(intent) },
            updateOffer = { Kernel.running?.appUpgrade },
        )
        for (step in plan.steps) {
            when (step) {
                ArrivalStep.ClearPendingServer -> vm.pendingServer = null
                is ArrivalStep.SetPendingServer -> vm.pendingServer = step.server
                is ArrivalStep.SwitchServer -> vm.switchServer(step.server)
                is ArrivalStep.OfferLink -> vm.offerLink(step.text)
                is ArrivalStep.OpenSession -> vm.pendingOpen = step.session
                ArrivalStep.HandOverShare -> ShareStart.handle(intent)
                is ArrivalStep.StartUpdate -> AppUpgrader.start(this, step.update)
                is ArrivalStep.OpenServerSettings -> vm.openServerSettings(step.server)
            }
        }
        if (plan.consumed) {
            val left = Arrival.consume(form, Intent.ACTION_MAIN)
            intent.action = left.action
            intent.data = null
            if (left.session == null) intent.removeExtra(EXTRA_SESSION)
            if (left.server == null) intent.removeExtra(EXTRA_SERVER)
            setIntent(intent)
        }
    }

    private fun askNotifications() {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val ask = NotificationAsking.decide(
            Build.VERSION.SDK_INT,
            granted = { ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED },
            askedBefore = vm.askedNotifications,
            rationale = { shouldShowRequestPermissionRationale(permission) },
        )
        when (ask) {
            NotificationAsk.Nothing -> {}
            NotificationAsk.Ask -> {
                vm.askedNotifications = true
                notificationPermission.launch(permission)
            }
            NotificationAsk.OpenSettings -> try {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                )
            } catch (_: Exception) {
                // No settings page to open: nothing more to do.
            }
        }
    }

    companion object {
        const val ACTION_OPEN_SESSION = EntryNames.ACTION_OPEN_SESSION
        const val ACTION_UPDATE = EntryNames.ACTION_UPDATE
        const val ACTION_SERVER_UPDATE = EntryNames.ACTION_SERVER_UPDATE
        const val EXTRA_SESSION = EntryNames.EXTRA_SESSION
        const val EXTRA_SERVER = EntryNames.EXTRA_SERVER

        /** A new intent through the app's command alias; notifications, the widget and shortcuts build on it. */
        fun command(context: Context): Intent = Intent().setClassName(context, Commands.ALIAS)

        internal fun isCommand(intent: Intent, packageName: String): Boolean =
            Commands.isCommand(intent.component?.let(::form), packageName)

        private fun form(c: ComponentName): ComponentForm = ComponentForm(c.packageName, c.className)
    }
}

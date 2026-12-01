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
import androidx.activity.result.contract.ActivityResultContracts
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.entry.Arrival
import com.prudnikweb.hypernova.entry.ArrivalStep
import com.prudnikweb.hypernova.entry.Commands
import androidx.activity.ComponentActivity
import com.prudnikweb.hypernova.entry.ComponentForm
import com.prudnikweb.hypernova.data.ComputerResources
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.entry.EntryNames
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.entry.IntentForm
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.entry.NotificationAsk
import com.prudnikweb.hypernova.entry.NotificationAsking
import com.prudnikweb.hypernova.ui.theme.PhoneTheme
import com.prudnikweb.hypernova.ui.RootScreen
import com.prudnikweb.hypernova.ui.share.ShareStart
import com.prudnikweb.hypernova.data.StationViewModel
import androidx.activity.SystemBarStyle
import com.prudnikweb.hypernova.entry.changesAfterFirst
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.setContent
import androidx.activity.viewModels

class MainActivity : ComponentActivity() {

    companion object {
        const val ACTION_OPEN_CHAT: String = EntryNames.ACTION_OPEN_SESSION
        const val ACTION_UPGRADE: String = EntryNames.ACTION_UPDATE
        const val ACTION_SERVER_UPDATE: String = EntryNames.ACTION_SERVER_UPDATE
        const val EXTRA_CHAT: String = EntryNames.EXTRA_SESSION
        const val EXTRA_SERVER: String = EntryNames.EXTRA_SERVER

        /** An empty intent aimed at the command alias; notifications, the widget and shortcuts fill it in. */
        fun command(context: Context): Intent =
            Intent().setComponent(ComponentName(context.packageName, Commands.ALIAS))

        internal fun isCommand(intent: Intent, packageName: String): Boolean {
            val c = intent.component
            return isCommandComponent(c?.packageName, c?.className, packageName)
        }
    }

    private val vm: StationViewModel by viewModels()

    // Android keeps the answer; the app reads the permission itself when it needs it.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        fitWindow()

        if (savedInstanceState == null) {
            if (Arrival.cleansUpOldUpdate(AppUpgrader.step)) AppUpgrader.sweep(this)
            handle(intent)
        }

        setContent {
            PhoneTheme {
                RootScreen(vm, askNotifications = ::askNotifications)
            }
        }

        // The computer's words name things on screen; when they change, build the screens again.
        lifecycleScope.launch {
            snapshotFlow { HostWords.os }.changesAfterFirst().collect { recreate() }
        }
    }

    private fun fitWindow() {
        val w = window
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) w.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            val attrs = w.attributes
            attrs.layoutInDisplayCutoutMode = mode
            w.attributes = attrs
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
        vm.markInView(true)
        AppUpgrader.cameBack(this)
    }

    override fun onStop() {
        vm.markInView(false)
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) DebugLog.stopped("the last screen closed; the background link may go on")
        super.onDestroy()
    }

    private fun handle(intent: Intent?) {
        if (intent == null) return
        val form = formOf(
            action = intent.action,
            dataString = intent.dataString,
            flags = intent.flags,
            isCommand = isCommand(intent, packageName),
            session = intent.getStringExtra(EXTRA_CHAT),
            server = intent.getStringExtra(EXTRA_SERVER),
        )
        val plan = Arrival.plan(
            form,
            allServers = vm.allServers,
            sharedOwns = { ShareStart.claims(intent) },
            updateOffer = { Kernel.running?.appUpgrade },
        )
        applyPlan(plan.steps, arrivalActions(intent))
        if (plan.consumed) {
            useUp(Arrival.consume(form, Intent.ACTION_MAIN), intentEdits(intent))
            setIntent(intent)
        }
    }

    private fun arrivalActions(intent: Intent): ArrivalActions = object : ArrivalActions {
        override fun clearPendingServer() { vm.pendingServer = null }
        override fun setPendingServer(server: String) { vm.pendingServer = server }
        override fun switchServer(server: String) = vm.switchServer(server)
        override fun offerLink(text: String?) = vm.offerLink(text)
        override fun openSession(session: String?) { vm.openNext = session }
        override fun handOverShare() = ShareStart.accept(intent)
        override fun startUpdate(update: AppOffer) = AppUpgrader.begin(this@MainActivity, update)
        override fun openServerSettings(server: String?) = vm.openServerSettings(server)
    }

    private fun intentEdits(intent: Intent): IntentEdits = object : IntentEdits {
        override fun setAction(action: String?) { intent.action = action }
        override fun clearData() { intent.data = null }
        override fun removeExtra(name: String) = intent.removeExtra(name)
    }

    private fun askNotifications() {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val ask = NotificationAsking.decide(
            Build.VERSION.SDK_INT,
            granted = { ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED },
            askedBefore = vm.alertsAsked,
            rationale = { shouldShowRequestPermissionRationale(permission) },
        )
        actOnAsk(ask, object : NotificationActions {
            override fun markAsked() { vm.alertsAsked = true }
            override fun askPermission() = notificationPermission.launch(permission)
            override fun openSettings() {
                try {
                    startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                    )
                } catch (_: Exception) {
                    // No settings screen on this device: leave it.
                }
            }
        })
    }
}

// ---- The plain rules the activity applies; tested without Android. ----

// Android's values, copied as compile-time constants so the rules below never touch Android's classes.
private const val VIEW_ACTION: String = Intent.ACTION_VIEW
private const val FROM_HISTORY: Int = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY

/** What each arrival step does to the app. */
internal interface ArrivalActions {
    fun clearPendingServer()
    fun setPendingServer(server: String)
    fun switchServer(server: String)
    fun offerLink(text: String?)
    fun openSession(session: String?)
    fun handOverShare()
    fun startUpdate(update: AppOffer)
    fun openServerSettings(server: String?)
}

internal fun applyPlan(steps: List<ArrivalStep>, actions: ArrivalActions) {
    for (step in steps) {
        when (step) {
            ArrivalStep.ClearPendingServer -> actions.clearPendingServer()
            is ArrivalStep.SetPendingServer -> actions.setPendingServer(step.server)
            is ArrivalStep.SwitchServer -> actions.switchServer(step.server)
            is ArrivalStep.OfferLink -> actions.offerLink(step.text)
            is ArrivalStep.OpenSession -> actions.openSession(step.session)
            ArrivalStep.HandOverShare -> actions.handOverShare()
            is ArrivalStep.StartUpdate -> actions.startUpdate(step.update)
            is ArrivalStep.OpenServerSettings -> actions.openServerSettings(step.server)
        }
    }
}

/** The changes a used-up intent takes. */
internal interface IntentEdits {
    fun setAction(action: String?)
    fun clearData()
    fun removeExtra(name: String)
}

/** Rewrites an intent to [left], what [Arrival.consume] says remains of it. */
internal fun useUp(left: IntentForm, edits: IntentEdits) {
    edits.setAction(left.action)
    edits.clearData()
    if (left.session == null) edits.removeExtra(EntryNames.EXTRA_SESSION)
    if (left.server == null) edits.removeExtra(EntryNames.EXTRA_SERVER)
}

internal fun isViewAction(action: String?): Boolean = action == VIEW_ACTION

internal fun cameFromHistory(flags: Int): Boolean = flags and FROM_HISTORY != 0

internal fun formOf(
    action: String?,
    dataString: String?,
    flags: Int,
    isCommand: Boolean,
    session: String?,
    server: String?,
): IntentForm = IntentForm(
    action = action,
    dataString = dataString,
    isView = isViewAction(action),
    fromHistory = cameFromHistory(flags),
    isCommand = isCommand,
    session = session,
    server = server,
)

internal fun isCommandComponent(componentPackage: String?, componentClass: String?, packageName: String): Boolean {
    val component = if (componentPackage != null && componentClass != null) ComponentForm(componentPackage, componentClass) else null
    return Commands.isCommand(component, packageName)
}

/** What the notification decision does. */
internal interface NotificationActions {
    fun markAsked()
    fun askPermission()
    fun openSettings()
}

internal fun actOnAsk(ask: NotificationAsk, actions: NotificationActions) {
    when (ask) {
        NotificationAsk.Nothing -> Unit
        NotificationAsk.Ask -> {
            actions.markAsked()
            actions.askPermission()
        }
        NotificationAsk.OpenSettings -> actions.openSettings()
    }
}

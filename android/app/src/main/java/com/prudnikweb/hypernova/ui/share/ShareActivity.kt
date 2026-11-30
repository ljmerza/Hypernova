// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.share

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Chosen
import com.prudnikweb.hypernova.data.seemsPicture
import com.prudnikweb.hypernova.data.share.ShareDelivery
import com.prudnikweb.hypernova.data.share.ShareDeliveryHost
import com.prudnikweb.hypernova.data.share.ShareStaged
import com.prudnikweb.hypernova.data.share.ShareTarget
import com.prudnikweb.hypernova.data.share.shareChoices
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.home.DRAFT
import com.prudnikweb.hypernova.ui.home.PhaseChip
import com.prudnikweb.hypernova.ui.session.EncloseState
import com.prudnikweb.hypernova.ui.theme.HypernovaTheme
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** Kept while the screen turns: the copies being made, and the delivery once a destination is tapped. */
class ShareState : ViewModel() {
    var staging: Deferred<ShareStaged<Uri>>? = null
    val delivery = ShareDelivery<Uri>(ShareStart.handOff)
}

/**
 * "Share" in another app lands here. The screen, the rules and the delivery are the share part's
 * (data/share, ui/share); this activity starts the copies while the sender lends the files and
 * answers what the delivery asks of the app.
 */
class ShareActivity : ComponentActivity() {
    private val content by lazy { readShared(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        HandOffStage.sweep(this)
        val model: ShareState by viewModels()
        if (model.staging == null && content.uris.isNotEmpty()) {
            val app = applicationContext
            val files = content.uris.take(EncloseDrafts.LIMIT)
            model.staging = model.viewModelScope.async { HandOffStage.stage(app, files) }
        }
        setContent { HypernovaTheme { KitScreen { Page(model) } } }
    }

    private fun send(model: ShareState, target: ShareTarget) {
        val staging = model.staging
        // In the app's scope: the copies' upload and the hand-over outlive this screen.
        model.delivery.deliver(Kernel.jobs, target, content.text, staged = { staging?.await() }, host = PhoneShareHost(applicationContext, this))
    }

    @Composable
    private fun Page(model: ShareState) {
        val context = LocalContext.current
        val hub = Kernel.running
        val shared = content
        val names = remember(shared) { shared.uris.map { Chosen.info(context, it).first } }
        val thumbnails by produceState(emptyList<ImageBitmap>(), shared) {
            value = shared.uris.filter { seemsPicture(Chosen.mime(context, it), Chosen.info(context, it).first) }.take(4)
                .mapNotNull { Chosen.thumbnail(context, it, 240) }
        }
        val sessions = hub?.chats.orEmpty()
        val projects = hub?.workspaces.orEmpty()
        val choices = remember(sessions, projects) { shareChoices(sessions.map { it.forShare() }, projects.map { it.forShare() }) }
        SharePage(
            look = phoneShareLook(), words = phoneShareWords(hub),
            shown = ShareShown(shared.text, names, thumbnails),
            paired = hub != null, delivering = model.delivery.delivering, choices = choices,
            onSession = { send(model, ShareTarget.Session(it)) },
            onProject = { send(model, ShareTarget.NewSession(it)) },
            onOpenApp = { startActivity(Intent(this, MainActivity::class.java)); finish() },
            onCancel = { finish() },
            sessionBadge = { s -> sessions.firstOrNull { it.ref == s.id }?.let { PhaseChip(it) } },
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
            bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        )
    }
}

/** What the delivery asks of the app: the composer's attachments and box, a note, and where to open. */
private class PhoneShareHost(private val app: Context, private val screen: Activity) : ShareDeliveryHost<Uri> {
    override fun attach(sessionId: String?, items: List<Uri>) {
        val hub = Kernel.running ?: return
        EncloseState(sessionId ?: DRAFT, hub, app, Kernel.jobs) { Kernel.flashSink?.invoke(it) }.add(items, temporary = true)
    }

    override fun warn(tooBig: Boolean) {
        Kernel.flashSink?.invoke(app.getString(if (tooBig) R.string.attach_too_big else R.string.share_unreadable))
    }

    override fun giveBack(sessionId: String, text: String) = EncloseDrafts.handBack(sessionId, text)

    override fun openSession(sessionId: String) = app.startActivity(
        MainActivity.command(app).setAction(MainActivity.ACTION_OPEN_SESSION).putExtra(MainActivity.EXTRA_SESSION, sessionId).addFlags(OPEN),
    )

    override fun openApp() = app.startActivity(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(OPEN))

    override fun finish() = screen.finish()

    private companion object {
        const val OPEN = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
}

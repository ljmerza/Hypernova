package com.prudnikweb.hypernova.ui.share

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import android.os.Bundle
import com.prudnikweb.hypernova.data.Chosen
import android.graphics.Color
import androidx.activity.ComponentActivity
import android.content.Context
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.ui.session.EncloseState
import android.content.Intent
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.ui.theme.PhoneTheme
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.share.ShareDelivery
import com.prudnikweb.hypernova.data.share.ShareDeliveryHost
import com.prudnikweb.hypernova.data.share.ShareStaged
import com.prudnikweb.hypernova.data.share.ShareTarget
import com.prudnikweb.hypernova.ui.home.StageChip
import androidx.activity.SystemBarStyle
import com.prudnikweb.hypernova.ui.home.UNSENT_TEXT
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.activity.enableEdgeToEdge
import com.prudnikweb.hypernova.data.seemsPicture
import androidx.activity.compose.setContent
import com.prudnikweb.hypernova.data.share.shareChoices
import androidx.lifecycle.viewModelScope
import androidx.activity.viewModels

/**
 * What the Share screen keeps while it turns: [copying], the copies of the shared files being made (null until
 * started), and [delivery], which hands the share to the destination tapped.
 */
class ShareState : ViewModel() {
    /** The copies of the shared files, being made while the sender still lends them; null until started. */
    var copying: Deferred<ShareStaged<Uri>>? = null

    /** The delivery, once a destination is tapped; it asks for the New session sheet through [ShareStart.handOff]. */
    val delivery: ShareDelivery<Uri> = ShareDelivery(ShareStart.handOff)
}

/**
 * Where "Share" in another app lands: reads what was shared, starts copying its files at once, shows where it can
 * go, and hands it to the session or New session chosen.
 */
class ShareActivity : ComponentActivity() {
    private val shared: SharedContent by lazy { readShared(intent) }

    /** Starts the screen edge to edge, tidies old copies, starts copying the shared files once, and shows the page. */
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        HandOffStage.tidy(this)
        val model: ShareState by viewModels()
        val files = shared.uris
        if (model.copying == null && files.isNotEmpty()) {
            val owner = applicationContext
            val first = files.take(EncloseDrafts.LIMIT)
            model.copying = model.viewModelScope.async { HandOffStage.copyIn(owner, first) }
        }
        setContent {
            PhoneTheme {
                KitScreen { SharePageHere(model) }
            }
        }
    }

    @Composable
    private fun SharePageHere(model: ShareState) {
        val hub = Kernel.running
        val content = shared
        val names = remember(content) { content.uris.map { Chosen.nameAndSize(this, it).first } }
        var thumbnails by remember(content) { mutableStateOf(emptyList<ImageBitmap>()) }
        LaunchedEffect(content) {
            thumbnails = withContext(Dispatchers.IO) { miniatures(content.uris, names) }
        }
        val chats = hub?.chats ?: emptyList()
        val workspaces = hub?.workspaces ?: emptyList()
        val choices = remember(chats, workspaces) {
            shareChoices(chats.map { it.forShare() }, workspaces.map { it.forShare() })
        }
        val density = LocalDensity.current
        val top = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
        val bottom = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }

        SharePage(
            look = phoneShareLook(),
            words = phoneShareWords(hub),
            shown = ShareShown(content.text, names, thumbnails),
            paired = hub != null,
            delivering = model.delivery.delivering,
            choices = choices,
            onSession = { id -> deliverTo(model, ShareTarget.Session(id)) },
            onProject = { path -> deliverTo(model, ShareTarget.NewSession(path)) },
            onOpenApp = {
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            },
            onCancel = { finish() },
            sessionBadge = { s -> hub?.chats?.firstOrNull { it.ref == s.id }?.let { StageChip(it) } },
            top = top,
            bottom = bottom,
        )
    }

    /** Small pictures of the first few shared pictures; the ones that can't be made are left out. */
    private suspend fun miniatures(uris: List<Uri>, names: List<String>): List<ImageBitmap> =
        uris.indices
            .filter { seemsPicture(Chosen.mediaType(this, uris[it]), names[it]) }
            .take(thumbnailCount)
            .mapNotNull { i ->
                try {
                    Chosen.miniature(this, uris[i], thumbnailPx)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }

    /** Hands the share to [target], in the app's scope: the uploads and the hand-over outlive this screen. */
    private fun deliverTo(model: ShareState, target: ShareTarget) {
        val copying = model.copying
        model.delivery.deliver(
            Kernel.jobs,
            target,
            shared.text,
            staged = {
                try {
                    copying?.await()
                } catch (e: Exception) {
                    // The copies failed: deliver what's left (the words). Our own cancellation still ends the work.
                    currentCoroutineContext().ensureActive()
                    null
                }
            },
            host = PhoneShareHost(applicationContext, this),
        )
    }

    private companion object {
        const val thumbnailCount = 4
        const val thumbnailPx = 192
    }
}

/** What a delivery asks of the phone: the boxes' attachments, short notes, and opening the app. */
private class PhoneShareHost(private val context: Context, private val screen: ShareActivity) : ShareDeliveryHost<Uri> {
    override fun attach(sessionId: String?, items: List<Uri>) {
        val hub = Kernel.running ?: return
        EncloseState(sessionId ?: UNSENT_TEXT, hub, context, Kernel.jobs, toast = { words -> Kernel.flashSink?.invoke(words) })
            .take(items, temporary = true)
    }

    override fun warn(tooBig: Boolean) {
        val sink = Kernel.flashSink ?: return
        sink(context.getString(if (tooBig) R.string.enclose_too_big else R.string.handoff_unreadable))
    }

    override fun giveBack(sessionId: String, text: String) {
        EncloseDrafts.handBack(sessionId, text)
    }

    override fun openSession(sessionId: String) {
        context.startActivity(
            MainActivity.command(context).apply {
                action = MainActivity.ACTION_OPEN_CHAT
                flags = startFlags
                putExtra(MainActivity.EXTRA_CHAT, sessionId)
            },
        )
    }

    override fun openApp() {
        context.startActivity(
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                flags = startFlags
            },
        )
    }

    override fun finish() {
        screen.finish()
    }

    private companion object {
        /** How both intents start the app: in a task of its own, over whatever of it is already open. */
        const val startFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
}

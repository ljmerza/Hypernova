// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.term

import com.prudnikweb.hypernova.ui.theme.Spacing
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.reply.LinkRules
import com.prudnikweb.hypernova.data.Mac
import com.prudnikweb.hypernova.data.TermTicket
import com.prudnikweb.hypernova.data.term.TermKey
import com.prudnikweb.hypernova.data.term.TermWords
import com.prudnikweb.hypernova.data.term.linkToOpen
import com.prudnikweb.hypernova.data.term.terminalSubtitle
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphButton
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.launch
import org.json.JSONObject

private fun phoneTermLook() = TermLook(
    background = HN.bg, keyFill = HN.ink.copy(alpha = 0.14f), keyFillAccent = HN.accent.copy(alpha = 0.18f),
    ink = HN.ink, inkMuted = HN.inkDim, inkDisabled = HN.inkGhost, accent = HN.accent, scrim = HN.bg.copy(alpha = 0.72f),
    body = Type.body, keyLabel = Type.monoSmall,
    side = Spacing.side,
)

/** The page's names for the keys in [TermKey] (assets/term/index.html, `hn.key`). */
private val PAGE_KEY = mapOf(
    TermKey.Esc to "esc", TermKey.Tab to "tab", TermKey.ShiftTab to "stab", TermKey.Up to "up", TermKey.Down to "down",
    TermKey.Left to "left", TermKey.Right to "right", TermKey.CtrlC to "ctrlc", TermKey.Slash to "slash", TermKey.Enter to "enter",
)

/** What [PageSocket] has for the page, as one call: the items are `o`, `b<base64>`, `t<text>`, `c<code>`. */
internal fun pageCall(id: Int, items: List<String>): String =
    items.joinToString(",", "hn.rx($id,[", "])") { JSONObject.quote(it) }

/** An address tapped in the terminal, if it may go anywhere (http or https, and of a sane length). */
internal fun termLink(url: String): String? = linkToOpen(url) { LinkRules.target(it) == LinkRules.Target.Never }

/**
 * A session's live terminal: the real screen, drawn by the page in a web view over a socket from the
 * server. [TerminalPanel] draws what's round it, [TerminalInputView] takes the keyboard. Connects the
 * page's bridge and the phone's parts: haptics, the clipboard, the keyboard, the top bar.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun TerminalScreen(hub: Hub, sessionId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val toast = LocalToast.current
    val links by rememberUpdatedState(LocalUriHandler.current)
    val scope = rememberCoroutineScope()
    val session = hub.session(sessionId)
    val term = session?.term
    val look = remember { phoneTermLook() }
    // The page is picked as the terminal opens: switching engines takes effect on the next one.
    val engine = remember { TermEnginePref.state(context).value }
    var web by remember { mutableStateOf<TerminalInputView?>(null) }

    val socket = remember { PageSocket(deliver = { id, items -> web?.evaluateJavascript(pageCall(id, items), null) }, sized = TermTicket::sized) }
    val state = remember {
        TerminalState(
            connect = {
                hub.terminal(sessionId).map { ticket ->
                    val client = ticket.client
                    if (client != null) {
                        socket.prepare(ticket.url, client)
                        web?.evaluateJavascript("hn.connect(null)", null)
                    } else {
                        socket.forget()
                        web?.evaluateJavascript("hn.connect(${JSONObject.quote(ticket.url)})", null)
                    }
                    Unit
                }
            },
            hasTerminal = { hub.session(sessionId)?.term != null },
        )
    }
    val bridge = remember {
        TermPageBridge(
            socket = socket,
            onReady = state::pageReady,
            onState = { json ->
                runCatching { JSONObject(json) }.getOrNull()?.let { o -> state.pageState(o.optInt("cols"), o.optInt("rows"), o.optInt("mac")) }
            },
            onClosed = { state.socketClosed() },
            onExited = { state.sessionEnded() },
            onTapped = { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) },
            onScrolled = state::onScrolled,
            // The chat's way: the web asks first and opens in the browser, a dev server in its preview.
            onLink = { links.openUri(it) },
        )
    }

    // The session left its terminal (it ended, or the terminal closed).
    LaunchedEffect(term == null, session == null) { state.sessionPresence(session != null, term != null) }
    LaunchedEffect(state.connectKey) { state.connectNow() }

    // In the background the socket closes; it reopens (with a fresh screen) when you come back.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> {
                    state.appStopped()
                    web?.evaluateJavascript("hn.close()", null)
                    socket.closeAll()
                }
                Lifecycle.Event.ON_START -> state.appStarted()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    DisposableEffect(Unit) {
        onDispose {
            web?.evaluateJavascript("hn.close()", null)
            // The page's own socket goes with the web view; the app's must be closed by the app.
            socket.closeAll()
            web?.destroy()
        }
    }

    val firstHint = remember { firstTerminalVisit(context) }
    LaunchedEffect(Unit) { if (firstHint) toast(TermWords.default.firstHint) }

    fun press(key: TermKey) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        web?.evaluateJavascript("hn.key('${PAGE_KEY.getValue(key)}')", null)
    }
    fun paste() {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (text.isNotEmpty()) web?.evaluateJavascript("hn.paste(${JSONObject.quote(text)})", null)
    }
    fun keyboard() {
        val w = web ?: return
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val imm = context.getSystemService(InputMethodManager::class.java)
        if (androidx.core.view.ViewCompat.getRootWindowInsets(w)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true) {
            imm?.hideSoftInputFromWindow(w.windowToken, 0)
        } else {
            w.requestFocus()
            w.evaluateJavascript("hn.focus()", null)
            imm?.showSoftInput(w, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    ScreenScaffold(
        sourceKey = "terminal:$sessionId",
        title = session?.name ?: stringResource(R.string.terminal),
        subtitle = terminalSubtitle(TermWords.default, state.info?.cols, state.info?.rows, state.info?.windows ?: term?.mac ?: 0, session?.project),
        onBack = onBack,
        actions = {
            // A window on the computer's own screen: a Mac's (a Linux server has none to open).
            if (term != null && hub.mac.has(Mac.FEATURE_OPEN_WINDOW)) {
                GlyphButton(Glyph.Laptop, stringResource(R.string.open_on_mac), {
                    scope.launch {
                        hub.openOnMac(sessionId)
                            .onSuccess { (app, already) -> toast(context.getString(if (already) R.string.already_on_mac else R.string.opened_on_mac, app)) }
                            .onFailure { toast(it.message.orEmpty()) }
                    }
                })
            }
        },
    ) { top, _ ->
        // Native views can't sit under the blurred bar, so the terminal starts below it.
        Column(Modifier.fillMaxSize().background(HN.bg).padding(top = top + 10.dp).windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
            TerminalPanel(
                state = state,
                look = look,
                surface = { m ->
                    AndroidView(modifier = m, factory = { ctx ->
                        TerminalInputView(ctx).also { v ->
                            v.onText = { typed ->
                                val text = state.withCtrl(typed)
                                if (text.isNotEmpty()) v.evaluateJavascript("hn.text(${JSONObject.quote(text)})", null)
                            }
                            v.onKey = { key -> v.evaluateJavascript("hn.key('${PAGE_KEY.getValue(key)}')", null) }
                            configurePageWebView(v, bridge, "HN", engine.page, TERM_HOST, ::termAsset, HN.bg.toArgb(), ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
                            web = v
                        }
                    })
                },
                onKey = ::press,
                onPaste = ::paste,
                onKeyboard = ::keyboard,
                onLatest = { web?.evaluateJavascript("hn.latest()", null) },
                onBack = onBack,
            )
        }
    }
}

private fun firstTerminalVisit(ctx: Context): Boolean {
    val p = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
    if (p.getBoolean("terminalHinted", false)) return false
    p.edit().putBoolean("terminalHinted", true).apply()
    return true
}

/** The page's calls to the app: its events, moved to the main thread; the socket's go straight from the bridge's thread, so a keystroke doesn't wait. */
private class TermPageBridge(
    private val socket: PageSocket,
    private val onReady: () -> Unit,
    private val onState: (String) -> Unit,
    private val onClosed: (Int) -> Unit,
    private val onExited: (Int) -> Unit,
    private val onTapped: () -> Unit,
    private val onScrolled: (Boolean) -> Unit,
    private val onLink: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @JavascriptInterface fun ready() { main.post(onReady) }
    @JavascriptInterface fun state(json: String) { main.post { onState(json) } }
    @JavascriptInterface fun closed(code: Int) { main.post { onClosed(code) } }
    @JavascriptInterface fun exited(code: Int) { main.post { onExited(code) } }
    @JavascriptInterface fun tapped() { main.post(onTapped) }
    @JavascriptInterface fun scrolled(away: Boolean) { main.post { onScrolled(away) } }
    @JavascriptInterface fun link(url: String) { termLink(url)?.let { main.post { onLink(it) } } }
    @JavascriptInterface fun open(cols: Int, rows: Int): Int = socket.open(cols, rows)
    @JavascriptInterface fun send(id: Int, base64: String) = socket.send(id, base64)
    @JavascriptInterface fun sendText(id: Int, text: String) = socket.sendText(id, text)
    @JavascriptInterface fun shut(id: Int) = socket.shut(id)
    @JavascriptInterface fun took() = socket.took()
}

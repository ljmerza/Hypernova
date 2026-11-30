// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.term

import android.annotation.SuppressLint
import android.content.ClipboardManager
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.ui.viewinterop.AndroidView
import com.prudnikweb.hypernova.ui.components.GlyphButton
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.data.Station
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.prudnikweb.hypernova.data.reply.LinkRules
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.LocalToast
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.data.term.TermKey
import com.prudnikweb.hypernova.data.TtyPass
import com.prudnikweb.hypernova.data.term.TermWords
import com.prudnikweb.hypernova.ui.theme.Type
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.prudnikweb.hypernova.data.term.linkToOpen
import com.prudnikweb.hypernova.data.term.terminalSubtitle
import org.json.JSONObject

/** What the socket has for the page, as one call of the page's. */
internal fun pageCall(id: Int, items: List<String>): String =
    items.joinToString(separator = ",", prefix = "hn.rx($id,[", postfix = "])") { JSONObject.quote(it) }

/** An address tapped in the terminal, if it may be opened; null otherwise. */
internal fun termLink(url: String): String? =
    linkToOpen(url) { LinkRules.target(it) == LinkRules.Target.Never }

// ─── The page's scripts (plain: no Android) ─────────────────────────────────

/** The page's scripts, kept apart from anything Android so they stay plain. */
private object PageScripts {
    fun keyName(key: TermKey): String = when (key) {
        TermKey.Esc -> "esc"
        TermKey.Tab -> "tab"
        TermKey.ShiftTab -> "stab"
        TermKey.Up -> "up"
        TermKey.Down -> "down"
        TermKey.Left -> "left"
        TermKey.Right -> "right"
        TermKey.CtrlC -> "ctrlc"
        TermKey.Slash -> "slash"
        TermKey.Enter -> "enter"
    }
    fun key(key: TermKey): String = "hn.key('${keyName(key)}')"
    fun text(text: String): String = "hn.text(${JSONObject.quote(text)})"
    fun paste(text: String): String = "hn.paste(${JSONObject.quote(text)})"
    fun connect(url: String?): String = if (url == null) "hn.connect(null)" else "hn.connect(${JSONObject.quote(url)})"
    const val CLOSE = "hn.close()"
    const val FOCUS = "hn.focus()"
    const val LATEST = "hn.latest()"
}

// ─── The screen's web view ──────────────────────────────────────────────────

/** Holds the screen's web view once the surface has made one; runs the page's scripts in it. */
private class PageHolder {
    @Volatile var web: TerminalInputView? = null

    /** Runs [script] in the page; nothing when there's no web view yet. */
    fun run(script: String) {
        web?.evaluateJavascript(script, null)
    }
}

// ─── The bridge the page calls ──────────────────────────────────────────────

/** What the page calls in the app, handed to the web view as "HN". */
private class PageBridge(
    private val socket: PageSocket,
    private val state: TerminalState,
    private val haptic: (Int) -> Unit,
    private val openUri: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    private fun onMain(block: () -> Unit) {
        main.post { block() }
    }

    @JavascriptInterface fun ready() = onMain { state.pageReady() }

    @JavascriptInterface fun state(json: String) = onMain {
        val o = try { JSONObject(json) } catch (_: Exception) { null }
        if (o != null) state.pageState(o.optInt("cols", 0), o.optInt("rows", 0), o.optInt("mac", 0))
    }

    @JavascriptInterface fun closed(code: Int) = onMain { state.socketClosed() }

    @JavascriptInterface fun exited(code: Int) = onMain { state.sessionEnded() }

    @JavascriptInterface fun tapped() = onMain {
        haptic(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    @JavascriptInterface fun scrolled(away: Boolean) = onMain { state.onScrolled(away) }

    @JavascriptInterface fun link(url: String) {
        val target = termLink(url) ?: return
        onMain { openUri(target) }
    }

    @JavascriptInterface fun open(cols: Int, rows: Int): Int = socket.open(cols, rows)

    @JavascriptInterface fun send(id: Int, base64: String) = socket.send(id, base64)

    @JavascriptInterface fun sendText(id: Int, text: String) = socket.sendText(id, text)

    @JavascriptInterface fun shut(id: Int) = socket.shut(id)

    @JavascriptInterface fun took() = socket.took()
}

// ─── The phone's pieces ─────────────────────────────────────────────────────

/** The key row's key: a tap, then the key in the page. */
private fun pressKey(haptic: (Int) -> Unit, page: PageHolder, key: TermKey) {
    haptic(HapticFeedbackConstants.KEYBOARD_TAP)
    page.run(PageScripts.key(key))
}

/** Paste: a tap, then the clipboard's text (when there is some) into the page. */
private fun pasteClip(haptic: (Int) -> Unit, context: Context, page: PageHolder) {
    haptic(HapticFeedbackConstants.KEYBOARD_TAP)
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return
    if (clip.itemCount <= 0) return
    val text = clip.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    if (text.isNotEmpty()) page.run(PageScripts.paste(text))
}

/** The keyboard key: hides the keyboard when it shows, else focuses the page and shows it. */
@Suppress("DEPRECATION") // SHOW_IMPLICIT is what the specification asks for.
private fun toggleKeyboard(haptic: (Int) -> Unit, context: Context, page: PageHolder) {
    val web = page.web ?: return
    haptic(HapticFeedbackConstants.KEYBOARD_TAP)
    val imm = context.getSystemService(InputMethodManager::class.java) ?: return
    val showing = ViewCompat.getRootWindowInsets(web)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    if (showing) {
        imm.hideSoftInputFromWindow(web.windowToken, 0)
    } else {
        web.requestFocus()
        page.run(PageScripts.FOCUS)
        imm.showSoftInput(web, InputMethodManager.SHOW_IMPLICIT)
    }
}

/** Makes the screen's web view: typed words and keyboard keys go to the page; set up to show [page]. */
private fun makeWebView(
    ctx: Context,
    state: TerminalState,
    bridge: PageBridge,
    pageUrl: String,
    holder: PageHolder,
): TerminalInputView {
    val view = TerminalInputView(ctx)
    view.onText = { typed ->
        val text = state.withCtrl(typed)
        if (text.isNotEmpty()) view.evaluateJavascript(PageScripts.text(text), null)
    }
    view.onKey = { key -> view.evaluateJavascript(PageScripts.key(key), null) }
    val debuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    configurePageWebView(view, bridge, "HN", pageUrl, TERM_HOST, ::termAsset, HN.bg.toArgb(), debuggable)
    holder.web = view
    return view
}

private const val PREFS = "ui"
private const val HINTED = "terminalHinted"

/** Whether this is the first visit to a terminal; marks it as visited. */
private fun firstVisit(context: Context): Boolean {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    if (prefs.getBoolean(HINTED, false)) return false
    prefs.edit().putBoolean(HINTED, true).apply()
    return true
}

// ─── The screen ─────────────────────────────────────────────────────────────

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun TerminalScreen(hub: Station, sessionId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val latestView = rememberUpdatedState(view)
    val latestUri = rememberUpdatedState(LocalUriHandler.current)

    val session = hub.chat(sessionId)
    val term = session?.tty

    val look = remember {
        TermLook(
            background = HN.bg,
            keyFill = HN.ink.copy(alpha = 0.14f),
            keyFillAccent = HN.accent.copy(alpha = 0.18f),
            ink = HN.ink,
            inkMuted = HN.inkDim,
            inkDisabled = HN.inkGhost,
            accent = HN.accent,
            scrim = HN.bg.copy(alpha = 0.72f),
            body = Type.body,
            keyLabel = Type.monoSmall,
            side = Spacing.side,
        )
    }
    val engine = remember { TermEnginePref.state(context).value }
    val page = remember { PageHolder() }
    val socket = remember {
        PageSocket(deliver = { id, items -> page.run(pageCall(id, items)) }, sized = TtyPass::withCols)
    }
    val state = remember {
        TerminalState(
            connect = {
                hub.tty(sessionId).map { ticket ->
                    val client = ticket.http
                    if (client != null) {
                        socket.prepare(ticket.link, client)
                        page.run(PageScripts.connect(null))
                    } else {
                        socket.forget()
                        page.run(PageScripts.connect(ticket.link))
                    }
                }
            },
            hasTerminal = { hub.chat(sessionId)?.tty != null },
        )
    }
    val haptic: (Int) -> Unit = remember { { kind -> latestView.value.performHapticFeedback(kind) } }
    val bridge = remember { PageBridge(socket, state, haptic) { url -> latestUri.value.openUri(url) } }

    LaunchedEffect(term == null, session == null) {
        state.sessionPresence(session != null, term != null)
    }
    LaunchedEffect(state.connectKey) {
        scope.launch { state.connectNow() }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    state.appStopped()
                    page.run(PageScripts.CLOSE)
                    socket.closeAll()
                }
                Lifecycle.Event.ON_START -> state.appStarted()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose {
            page.run(PageScripts.CLOSE)
            socket.closeAll()
            page.web?.destroy()
            page.web = null
        }
    }
    LaunchedEffect(Unit) {
        if (firstVisit(context)) toast(TermWords.default.firstHint)
    }

    val info = state.info
    ScreenScaffold(
        sourceKey = "terminal:$sessionId",
        title = session?.name ?: context.getString(R.string.terminal),
        subtitle = terminalSubtitle(
            TermWords.default, info?.cols, info?.rows, info?.windows ?: term?.computerCols ?: 0, session?.workspace,
        ),
        onBack = onBack,
        actions = {
            if (term != null && hub.computer.offers(Computer.FEATURE_RAISE_WINDOW)) {
                GlyphButton(Glyph.Laptop, context.getString(R.string.open_on_mac), onClick = {
                    scope.launch {
                        hub.openOnComputer(sessionId).fold(
                            onSuccess = { (app, already) ->
                                toast(context.getString(if (already) R.string.already_on_mac else R.string.opened_on_mac, app))
                            },
                            onFailure = { toast(it.message.orEmpty()) },
                        )
                    }
                })
            }
        },
    ) { top, _ ->
        Column(
            Modifier
                .fillMaxSize()
                .background(HN.bg)
                .padding(top = top + 10.dp)
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
        ) {
            TerminalPanel(
                state = state,
                look = look,
                surface = { modifier ->
                    AndroidView(
                        modifier = modifier,
                        factory = { ctx -> makeWebView(ctx, state, bridge, engine.page, page) },
                    )
                },
                onKey = { key -> pressKey(haptic, page, key) },
                onPaste = { pasteClip(haptic, context, page) },
                onKeyboard = { toggleKeyboard(haptic, context, page) },
                onLatest = { page.run(PageScripts.LATEST) },
                onBack = onBack,
            )
        }
    }
}

package com.prudnikweb.hypernova.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.LruCache
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.prudnikweb.hypernova.ui.chat.CodeBlock
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.MarkButton
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.theme.Lettering
import org.json.JSONObject

// Mermaid diagrams in the chat. The file reads top to bottom as:
//   1. the contract's plain functions (mermaidFile, mermaidKey, diagramFit) and the plain helpers the tests reach
//      (the render call's text, the answer's reading, the cache's sizes, the served files' types, the viewer's page);
//   2. the hidden web view that draws (MmdStage, its bridge and its web view), Android only;
//   3. the composables: MermaidBlock, the drawn block (MmdShown and its parts) and the full-screen view.

// ─── Plain values ─────────────────────────────────────────────────────────────

/** How the page draws: part of every key, so raising it has every diagram drawn again. */
private const val DRAW_VERSION = 2

private const val ASSET_HOST = "appassets.androidplatform.net"
private const val ASSET_DIR = "/mermaid/"
private const val PAGE_URL = "https://$ASSET_HOST${ASSET_DIR}index.html"
private const val VIEWER_FILE = "view.html"
private const val VIEWER_URL = "https://$ASSET_HOST$ASSET_DIR$VIEWER_FILE"
private const val FONT_FILE = "PlusJakartaSans.ttf"
private val PAGE_FILES = setOf("index.html", "frames.js", "mermaid.min.js", "render.js", FONT_FILE)
private val VIEWER_FILES = setOf(VIEWER_FILE, FONT_FILE)

/** The memory cache's size, in bytes. */
private const val KEEP_BYTES = 32 * 1024 * 1024

/** What a kept failure counts for in the cache. */
private const val FAILED_COST = 64

/** How long a request waits for its answer. */
private const val ANSWER_MS = 20_000L

/** How long the hidden web view stays with nothing to draw. */
private const val IDLE_MS = 60_000L

/** The tallest a diagram shows in the chat, in dp. */
private const val MAX_SHOWN = 400f

private const val HEX = "0123456789abcdef"

/** The asset file a web view's request is answered with, or null for "not found". */
internal fun mermaidFile(scheme: String?, host: String?, path: String?, viewer: Boolean): String? {
    if (scheme != "https" || host != ASSET_HOST || path == null || !path.startsWith(ASSET_DIR)) return null
    val name = path.substring(ASSET_DIR.length)
    return name.takeIf { it in (if (viewer) VIEWER_FILES else PAGE_FILES) }
}

/** A diagram's cache key. */
internal fun mermaidKey(source: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest("$DRAW_VERSION\n${source.trim()}".toByteArray(Charsets.UTF_8))
    return buildString(digest.size * 2) {
        for (b in digest) {
            append(HEX[(b.toInt() shr 4) and 15])
            append(HEX[b.toInt() and 15])
        }
    }
}

internal data class DiagramFit(val width: Float, val height: Float, val shown: Float, val cut: Boolean)

internal fun diagramFit(width: Float, height: Float, column: Float, max: Float): DiagramFit {
    val fitted = minOf(width, column).coerceAtLeast(1f)
    val tall = height * fitted / width.coerceAtLeast(1f)
    return DiagramFit(fitted, tall, minOf(tall, max), tall > max)
}

/** [text] as a JSON string literal that is also safe anywhere in a script or a page (`<`, `>`, `&`, U+2028/9 escaped). */
private fun jsString(text: String): String = buildString(text.length + 2) {
    append('"')
    for (c in text) {
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '<', '>', '&', '\u2028', '\u2029', '\u007F' -> appendUnicodeEscape(c)
            else -> if (c < ' ') appendUnicodeEscape(c) else append(c)
        }
    }
    append('"')
}

private fun StringBuilder.appendUnicodeEscape(c: Char) {
    append("\\u")
    for (shift in intArrayOf(12, 8, 4, 0)) append(HEX[(c.code shr shift) and 15])
}

/** The script that asks the page for a drawing. */
private fun renderCall(key: String, source: String, scale: Float): String {
    val factor = if (scale.isFinite() && scale > 0f) scale.toString() else "1"
    return "hn.render(${jsString(key)}, ${jsString(source)}, $factor);"
}

/** What a request gets: a drawn diagram (its picture of type [P]) or a failure. */
private sealed interface MmdOutcome<out P>

private class MmdDrawn<P>(val picture: P, val svg: String, val width: Float, val height: Float) : MmdOutcome<P>

private class MmdFailed(val why: String) : MmdOutcome<Nothing>

/**
 * The page's `drawn` answer, [json], read into a drawn diagram or a failure; [decode] turns the PNG's base64 into a
 * picture, or null. Runs off the main thread.
 */
private fun <P> readAnswer(json: String, decode: (String) -> P?): MmdOutcome<P> = try {
    val answer = JSONObject(json)
    val svg = answer.getString("svg")
    val width = answer.getDouble("width").toFloat()
    val height = answer.getDouble("height").toFloat()
    val png = answer.getString("png")
    when {
        svg.isBlank() -> MmdFailed("No SVG")
        !(width.isFinite() && height.isFinite() && width > 0f && height > 0f) -> MmdFailed("Bad size")
        png.isEmpty() -> MmdFailed("No picture")
        else -> decode(png)?.let { MmdDrawn(it, svg, width, height) } ?: MmdFailed("Picture can't be decoded")
    }
} catch (e: Exception) {
    MmdFailed("Answer can't be read: ${e.message ?: e.javaClass.simpleName}")
} catch (e: OutOfMemoryError) {
    MmdFailed("Picture too big")
}

/** What a drawn diagram counts for in the cache: its bitmap's bytes and twice its SVG's length. */
private fun drawnCost(pictureBytes: Int, svgLength: Int): Int =
    (pictureBytes.toLong() + 2L * svgLength).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

/** A served file's MIME type and encoding (null for the font). */
private fun servedType(name: String): Pair<String, String?> = when {
    name.endsWith(".html") -> "text/html" to "UTF-8"
    name.endsWith(".js") -> "text/javascript" to "UTF-8"
    else -> "font/ttf" to null
}

/**
 * The full-screen view's page for one diagram's [svg]. The SVG goes in as given, directly inside the body with nothing
 * between, under a policy that lets no script run.
 */
internal fun viewerPage(svg: String): String = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=8, user-scalable=yes">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; font-src https://$ASSET_HOST; img-src data:">
<style>
@font-face { font-family: 'Plus Jakarta Sans'; src: url('$FONT_FILE') format('truetype'); font-weight: 200 800; font-style: normal; }
html, body { margin: 0; padding: 0; background: #060A17; }
body { font-family: 'Plus Jakarta Sans', sans-serif; box-sizing: border-box; min-height: 100vh; padding: 56px 12px 12px; text-align: center; }
body > svg { display: block; max-width: 100%; height: auto; margin: 0 auto; }
</style>
</head>
<body>""" + svg + """</body>
</html>
"""

// ─── The web views' parts (Android) ─────────────────────────────────────────

/**
 * The Android-typed helpers, kept out of the file's own class so that class loads where Android isn't (the tests
 * reach the plain helpers through it).
 */
private object MmdWebParts {
    /** The answer to a web view's request for [name] (null: not found); [page] is the viewer's own page. */
    fun served(context: Context, name: String?, page: String?): WebResourceResponse {
        val bytes = if (name == null) null else try {
            when (name) {
                FONT_FILE -> context.resources.openRawResource(R.font.plus_jakarta_sans).use { it.readBytes() }
                VIEWER_FILE -> page?.toByteArray(Charsets.UTF_8)
                else -> context.assets.open("mermaid/$name").use { it.readBytes() }
            }
        } catch (e: Exception) {
            null
        }
        if (name == null || bytes == null) {
            return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        val (type, encoding) = servedType(name)
        return WebResourceResponse(type, encoding, ByteArrayInputStream(bytes))
    }

    fun decodePng(base64: String): Bitmap? {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    /** Makes the full-screen view's web view (a lambda here, not in the composable, to keep Android types out of it). */
    fun viewerFactory(svg: String, onGone: () -> Unit): (Context) -> WebView = { context -> viewerWeb(context, svg, onGone) }

    /** Releases the full-screen view's web view. */
    val release: (WebView) -> Unit = { destroy(it) }

    /** Removes [view] from where it is and destroys it. */
    fun destroy(view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        try {
            view.destroy()
        } catch (e: Exception) {
            // Already gone.
        }
    }

    /** The full-screen view's web view: no JavaScript, zoomable, answered with [svg]'s page and the font only. */
    fun viewerWeb(context: Context, svg: String, onGone: () -> Unit): WebView {
        val app = context.applicationContext
        val page = viewerPage(svg)
        val view = WebView(context)
        view.setBackgroundColor(Hue.ground.toArgb())
        view.settings.run {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url
                return served(app, mermaidFile(url.scheme, url.host, url.path, viewer = true), page)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            @Deprecated("Android before 7")
            override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean = true

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                view.post { onGone() }
                return true
            }
        }
        view.loadUrl(VIEWER_URL)
        return view
    }
}

// ─── The hidden web view that draws (Android) ─────────────────────────────────

/** A web view that never takes a touch: what's underneath gets it. */
private class MmdHiddenWeb(context: Context) : WebView(context) {
    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false
    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}

/** The page's way back to the app, as `HN`. Called on a background thread; [life] is the web view it was added to. */
private class MmdBridge(private val life: Int) {
    @JavascriptInterface fun ready() = MmdStage.pageReady(life)
    @JavascriptInterface fun drawn(key: String?, json: String?) = MmdStage.pageDrew(life, key, json)
    @JavascriptInterface fun failed(key: String?, why: String?) = MmdStage.pageFailed(life, key, why)
}

/** The one hidden web view, its requests and the cache. Everything but the bridge's entry points runs on the main thread. */
private object MmdStage {
    private val main = Handler(Looper.getMainLooper())
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cache = object : LruCache<String, MmdOutcome<Bitmap>>(KEEP_BYTES) {
        override fun sizeOf(key: String, value: MmdOutcome<Bitmap>): Int = when (value) {
            is MmdDrawn -> drawnCost(value.picture.byteCount, value.svg.length)
            is MmdFailed -> FAILED_COST
        }
    }

    /** Requests waiting, by key: a key here is being drawn (or queued). */
    private val waiting = HashMap<String, MutableList<CompletableDeferred<MmdOutcome<Bitmap>?>>>()

    /** Render calls held until the page is ready, by key. */
    private val unsent = LinkedHashMap<String, String>()
    private var web: WebView? = null
    private var ready = false

    /** Which web view is current: a bridge or client of an older one is ignored. */
    private var life = 0
    private val rest = Runnable { close() }

    fun kept(key: String): MmdOutcome<Bitmap>? = cache.get(key)

    /** The drawing for [key], from the cache or drawn now; null when no answer came (in time, or before closing). */
    suspend fun draw(asker: View, key: String, source: String): MmdOutcome<Bitmap>? {
        cache.get(key)?.let { return it }
        main.removeCallbacks(rest)
        val answer = CompletableDeferred<MmdOutcome<Bitmap>?>()
        val list = waiting.getOrPut(key) { mutableListOf() }
        list += answer
        if (list.size == 1) {
            val view = open(asker)
            val script = renderCall(key, source, asker.resources.displayMetrics.density)
            if (ready) view.evaluateJavascript(script, null) else unsent[key] = script
        }
        return try {
            withTimeoutOrNull(ANSWER_MS) { answer.await() }
        } finally {
            val still = waiting[key]
            if (still != null) {
                still.remove(answer)
                if (still.isEmpty()) {
                    waiting.remove(key)
                    unsent.remove(key)
                }
            }
            restWhenIdle()
        }
    }

    private fun open(asker: View): WebView {
        web?.let { view ->
            if (!view.isAttachedToWindow) place(view, asker)
            return view
        }
        val app = asker.context.applicationContext
        val now = ++life
        val view = MmdHiddenWeb(app)
        view.settings.run {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
        }
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        view.isClickable = false
        view.isLongClickable = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.alpha = 0f
        view.setBackgroundColor(0)
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url
                return MmdWebParts.served(app, mermaidFile(url.scheme, url.host, url.path, viewer = false), null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            @Deprecated("Android before 7")
            override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean = true

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                main.post { if (life == now) close() }
                return true
            }
        }
        view.addJavascriptInterface(MmdBridge(now), "HN")
        web = view
        ready = false
        place(view, asker)
        view.loadUrl(PAGE_URL)
        return view
    }

    /** Puts [view] in the asking view's window, 1 x 1 pixel, so it runs as a page on screen does. */
    private fun place(view: WebView, asker: View) {
        (view.parent as? ViewGroup)?.removeView(view)
        (asker.rootView as? ViewGroup)?.addView(view, ViewGroup.LayoutParams(1, 1))
    }

    fun pageReady(from: Int) {
        main.post {
            val view = web
            if (from != life || view == null) return@post
            ready = true
            for (script in unsent.values) view.evaluateJavascript(script, null)
            unsent.clear()
        }
    }

    fun pageDrew(from: Int, key: String?, json: String?) {
        if (key == null) return
        work.launch {
            val outcome = readAnswer(json.orEmpty()) { MmdWebParts.decodePng(it) }
            main.post { if (from == life) settle(key, outcome) }
        }
    }

    fun pageFailed(from: Int, key: String?, why: String?) {
        if (key == null) return
        main.post { if (from == life) settle(key, MmdFailed(why ?: "Failed")) }
    }

    private fun settle(key: String, outcome: MmdOutcome<Bitmap>) {
        cache.put(key, outcome)
        unsent.remove(key)
        waiting.remove(key)?.forEach { it.complete(outcome) }
        restWhenIdle()
    }

    private fun restWhenIdle() {
        main.removeCallbacks(rest)
        if (web != null && waiting.isEmpty()) main.postDelayed(rest, IDLE_MS)
    }

    /** Removes and destroys the web view; every request still waiting gets no answer. */
    private fun close() {
        life++
        main.removeCallbacks(rest)
        val view = web
        web = null
        ready = false
        unsent.clear()
        val left = waiting.values.flatten()
        waiting.clear()
        left.forEach { it.complete(null) }
        view?.let { MmdWebParts.destroy(it) }
    }
}

// ─── The composables ──────────────────────────────────────────────────────────

private val SWITCH_SIZE = 48.dp
private val BOX_PADDING = 12.dp
private val FADE_HEIGHT = 56.dp
private val BOX_GROUND = Hue.ground950.copy(alpha = 0.85f)
private const val PICTURE_TAG = "mermaid-picture"

/** A closed ```mermaid block in the chat. */
@Composable internal fun MermaidBlock(source: String) {
    val key = remember(source) { mermaidKey(source) }
    val asker = LocalView.current
    var outcome by remember(key) { mutableStateOf(MmdStage.kept(key)) }
    LaunchedEffect(key) {
        if (outcome == null) outcome = MmdStage.draw(asker, key, source)
    }
    val drawn = outcome as? MmdDrawn<Bitmap>
    if (drawn == null) {
        CodeBlock(source)
        return
    }
    val picture = remember(drawn) { drawn.picture.asImageBitmap() }
    var open by remember(key) { mutableStateOf(false) }
    MmdShown(key, source, picture, drawn.width, drawn.height) { open = true }
    if (open) MmdFullView(drawn.svg) { open = false }
}

/** A drawn diagram in the chat: the picture's box, or the code, under the code switch. */
@Composable private fun MmdShown(key: String, source: String, picture: ImageBitmap, width: Float, height: Float, onOpen: () -> Unit) {
    var code by rememberSaveable(key) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        if (code) CodeBlock(source, endRoom = SWITCH_SIZE) else MmdPictureBox(picture, width, height, onOpen)
        MmdCodeSwitch(code, { code = it }, Modifier.align(Alignment.TopEnd))
    }
}

/** The picture in its square box, fitted to the column and cut at [MAX_SHOWN]; a quick tap calls [onOpen]. */
@Composable private fun MmdPictureBox(picture: ImageBitmap, width: Float, height: Float, onOpen: () -> Unit) {
    val described = stringResource(R.string.mermaid_diagram)
    val openWord = stringResource(R.string.mermaid_open)
    val latestOpen by rememberUpdatedState(onOpen)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .border(1.dp, Hue.rule, RectangleShape)
            .background(BOX_GROUND, RectangleShape)
            .mmdQuickTap { latestOpen() }
            .semantics {
                role = Role.Button
                contentDescription = described
                onClick(label = openWord) { latestOpen(); true }
            }
            .padding(BOX_PADDING),
    ) {
        val column = if (constraints.hasBoundedWidth) maxWidth.value else width
        val fit = diagramFit(width, height, column, MAX_SHOWN)
        Box(Modifier.fillMaxWidth().height(fit.shown.dp), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.testTag(PICTURE_TAG).size(fit.width.dp, fit.shown.dp).clipToBounds()) {
                Image(
                    picture,
                    contentDescription = null,
                    modifier = Modifier.wrapContentHeight(Alignment.Top, unbounded = true).requiredSize(fit.width.dp, fit.height.dp),
                    contentScale = ContentScale.FillBounds,
                )
            }
        }
        if (fit.cut) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(FADE_HEIGHT)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, BOX_GROUND))),
            )
            Prose(
                stringResource(R.string.mermaid_tap_expand).uppercase(),
                Modifier.align(Alignment.BottomCenter),
                style = Lettering.caption,
                color = Hue.textDim,
                maxLines = 1,
            )
        }
    }
}

/**
 * Calls [onTap] for a press released before the long-press time, without taking the press: nothing is consumed, so a
 * long press still reaches what's underneath and a scroll stays a scroll (moving past the touch slop ends it).
 */
private fun Modifier.mmdQuickTap(onTap: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
        val slop = viewConfiguration.touchSlop
        val quick = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                if (event.changes.any { it.id != down.id && it.pressed }) return@withTimeoutOrNull false
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                if (!change.pressed) return@withTimeoutOrNull true
                if (change.isConsumed || (change.position - down.position).getDistance() > slop) return@withTimeoutOrNull false
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        if (quick == true) onTap()
    }
}

/** The code switch: `</>` in a small box, on when the code shows. */
@Composable private fun MmdCodeSwitch(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier) {
    val word = stringResource(if (on) R.string.mermaid_show_diagram else R.string.mermaid_show_code)
    Box(
        modifier
            .size(SWITCH_SIZE)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = word },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.frostChoice(on).padding(horizontal = 6.dp, vertical = 2.dp)) {
            Prose("</>", style = Lettering.codeSmall, color = if (on) Hue.highlight else Hue.textMuted, maxLines = 1)
        }
    }
}

/** The diagram's SVG full screen, to pinch and move; Back, the close key or its renderer dying closes it. */
@Composable private fun MmdFullView(svg: String, onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    val factory = remember(svg) { MmdWebParts.viewerFactory(svg) { close() } }
    Dialog(
        onDismissRequest = { close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Hue.ground)) {
            AndroidView(
                factory = factory,
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars),
                onRelease = MmdWebParts.release,
            )
            MarkButton(
                Mark.Close,
                stringResource(R.string.mermaid_close),
                { close() },
                Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(top = 4.dp, end = 4.dp),
            )
        }
    }
}

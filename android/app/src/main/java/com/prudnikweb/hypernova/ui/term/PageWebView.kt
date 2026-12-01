package com.prudnikweb.hypernova.ui.term

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
fun configurePageWebView(
    view: WebView,
    bridge: Any, bridgeName: String,
    pageUrl: String, assetHost: String,
    assetFor: (path: String?) -> String?,
    backgroundArgb: Int, debuggable: Boolean,
) {
    val s = pageSettings(debuggable)
    view.layoutParams = ViewGroup.LayoutParams(s.layoutWidth, s.layoutHeight)
    view.setBackgroundColor(backgroundArgb)

    view.settings.apply {
        javaScriptEnabled = s.javaScript
        domStorageEnabled = s.domStorage
        allowFileAccess = s.fileAccess
        allowContentAccess = s.contentAccess
        setSupportZoom(s.supportZoom)
        builtInZoomControls = s.builtInZoomControls
        displayZoomControls = s.displayZoomControls
        textZoom = s.textZoom
        s.mixedContentMode?.let { mixedContentMode = it }
    }
    view.isVerticalScrollBarEnabled = s.verticalScrollBar
    view.isHorizontalScrollBarEnabled = s.horizontalScrollBar
    view.overScrollMode = s.overScrollMode

    view.addJavascriptInterface(bridge, bridgeName)
    view.webViewClient = PageClient(assetHost, assetFor)
    view.loadUrl(pageUrl)
}

private class PageClient(
    private val assetHost: String,
    private val assetFor: (String?) -> String?,
) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val answer = answerAssetRequest(url.host, url.path, assetHost, assetFor) { view.context.assets.open(it) }
            ?: return null
        return if (answer.status == 200) {
            WebResourceResponse(answer.mimeType, answer.encoding, answer.body)
        } else {
            WebResourceResponse(answer.mimeType, answer.encoding, answer.status, answer.reason, answer.headers, answer.body)
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        refusesNavigation(request.url?.toString())

    @Deprecated("Older callback, still refused")
    @Suppress("OVERRIDE_DEPRECATION")
    override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean = refusesNavigation(url)
}

/** Everything [configurePageWebView] applies to the view, as plain values. Null mixed content = leave default. */
internal data class PageSettings(
    val layoutWidth: Int,
    val layoutHeight: Int,
    val javaScript: Boolean,
    val domStorage: Boolean,
    val fileAccess: Boolean,
    val contentAccess: Boolean,
    val supportZoom: Boolean,
    val builtInZoomControls: Boolean,
    val displayZoomControls: Boolean,
    val textZoom: Int,
    val mixedContentMode: Int?,
    val verticalScrollBar: Boolean,
    val horizontalScrollBar: Boolean,
    val overScrollMode: Int,
)

internal fun pageSettings(debuggable: Boolean) = PageSettings(
    layoutWidth = ViewGroup.LayoutParams.MATCH_PARENT,
    layoutHeight = ViewGroup.LayoutParams.MATCH_PARENT,
    javaScript = true,
    domStorage = true,
    fileAccess = false,
    contentAccess = false,
    supportZoom = false,
    builtInZoomControls = false,
    displayZoomControls = false,
    textZoom = 100,
    mixedContentMode = if (debuggable) WebSettings.MIXED_CONTENT_ALWAYS_ALLOW else null,
    verticalScrollBar = false,
    horizontalScrollBar = false,
    overScrollMode = View.OVER_SCROLL_NEVER,
)

/** A response to an asset request, before it becomes a WebResourceResponse. */
internal class AssetAnswer(
    val mimeType: String,
    val encoding: String,
    val status: Int,
    val reason: String,
    val headers: Map<String, String>,
    val body: InputStream,
)

private fun missingAsset() = AssetAnswer(
    "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)),
)

/**
 * Null means "not ours, let the web view fetch it". [open] reads a named asset and may throw IOException.
 */
internal fun answerAssetRequest(
    host: String?,
    path: String?,
    assetHost: String,
    assetFor: (String?) -> String?,
    open: (String) -> InputStream,
): AssetAnswer? {
    if (host != assetHost) return null
    val name = assetFor(path) ?: return missingAsset()
    val body = try {
        open(name)
    } catch (_: IOException) {
        return missingAsset()
    }
    return AssetAnswer(mimeTypeFor(name), "utf-8", 200, "OK", emptyMap(), body)
}

internal fun mimeTypeFor(name: String): String {
    val file = name.substringAfterLast('/')
    if ('.' !in file) return "application/octet-stream"
    return when (file.substringAfterLast('.').lowercase()) {
        "html" -> "text/html"
        "js" -> "text/javascript"
        "css" -> "text/css"
        "ttf" -> "font/ttf"
        else -> "application/octet-stream"
    }
}

/** The page never leaves itself; only the app's own loadUrl loads anything. */
@Suppress("UNUSED_PARAMETER")
internal fun refusesNavigation(url: String?): Boolean = true

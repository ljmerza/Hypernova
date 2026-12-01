package com.prudnikweb.hypernova.ui.term

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/** Sets up the web view that shows the terminal page: assets from the app, nothing navigates away. */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
fun configurePageWebView(
    view: WebView,
    bridge: Any, bridgeName: String,
    pageUrl: String, assetHost: String,
    assetFor: (path: String?) -> String?,
    backgroundArgb: Int, debuggable: Boolean,
) {
    view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    view.setBackgroundColor(backgroundArgb)
    view.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        setSupportZoom(false)
        builtInZoomControls = false
        displayZoomControls = false
        textZoom = 100
        if (debuggable) mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    }
    view.isVerticalScrollBarEnabled = false
    view.isHorizontalScrollBarEnabled = false
    view.overScrollMode = View.OVER_SCROLL_NEVER
    view.addJavascriptInterface(bridge, bridgeName)
    view.webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            if (url.host != assetHost) return null
            val asset = assetFor(url.path) ?: return missingPage()
            return try {
                WebResourceResponse(typeOf(asset), "utf-8", view.context.assets.open(asset))
            } catch (e: okio.IOException) {
                missingPage()
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        @Deprecated("Deprecated in Java")
        override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean = true
    }
    view.loadUrl(pageUrl)
}

private fun typeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "html" -> "text/html"
    "js" -> "text/javascript"
    "css" -> "text/css"
    "ttf" -> "font/ttf"
    else -> "application/octet-stream"
}

private fun missingPage() = WebResourceResponse(
    "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArray(0).inputStream(),
)

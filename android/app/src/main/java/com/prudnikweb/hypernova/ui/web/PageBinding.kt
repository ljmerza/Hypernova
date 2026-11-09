package com.prudnikweb.hypernova.ui.web

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.ClientCertRequest
import android.webkit.DownloadListener
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.prudnikweb.hypernova.data.web.LinkFate
import com.prudnikweb.hypernova.data.web.PageState
import com.prudnikweb.hypernova.data.web.PinnedListener
import com.prudnikweb.hypernova.data.web.linkFateOf
import com.prudnikweb.hypernova.data.web.mayFetchDownload
import com.prudnikweb.hypernova.data.web.outsideAddress
import com.prudnikweb.hypernova.data.web.troubleOfLoadError
import com.prudnikweb.hypernova.data.web.troubleOfStatus

/** The device's client key and its chain, offered only to the listener (rule 15). */
class ClientKeys(val key: java.security.PrivateKey, val chain: Array<java.security.cert.X509Certificate>)

/** What the host app does for the binding. */
interface PageHostPort {
    /** Opens the system's file picker with this intent. False when it couldn't: nothing can pick. */
    fun startPicker(intent: Intent): Boolean

    /** A download the page started, already checked by mayFetchDownload. */
    fun download(url: String, contentDisposition: String?, mimeType: String?)
}

/**
 * Translates between an Android [WebView] and [PageState]. Every decision is made in
 * `nebrio.web.data`; this class only carries callbacks across.
 */
class PageBinding(
    private val state: PageState,
    private val listener: PinnedListener?,
    private val keys: ClientKeys?,
    private val previewPort: Int?,
    private val host: PageHostPort,
) {
    private var view: WebView? = null
    private var firstUrl: String = ""
    private var released = false
    private var waitingPick: ValueCallback<Array<Uri>>? = null

    /** Applies section 2's settings to [view], sets its clients and listeners, then starts the first load of [url]. */
    fun bind(view: WebView, pageBackground: Int, url: String) {
        this.view = view
        firstUrl = url
        view.setBackgroundColor(pageBackground)
        applySettings(view.settings)
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        view.setDownloadListener(DownloadListener { downloadUrl, _, contentDisposition, mimeType, _ ->
            if (released) return@DownloadListener
            if (mayFetchDownload(downloadUrl)) host.download(downloadUrl, contentDisposition, mimeType)
        })
        if (released) return
        if (listener?.isOnListener(url) == true) {
            // Rule 16: forget earlier client-certificate answers before the first listener load.
            WebView.clearClientCertPreferences { if (!released) view.loadUrl(url) }
        } else {
            view.loadUrl(url)
        }
    }

    /** Reloads the view and clears the state's trouble. */
    fun refresh() {
        if (released) return
        state.clearTrouble()
        view?.reload()
    }

    /** The view's back. */
    fun goBack() {
        if (released) return
        view?.goBack()
    }

    /** Rule 12: hands the current web address (or the listener's outside address) to the system. */
    fun openOutside() {
        if (released) return
        val v = view ?: return
        val target = outsideAddress(v.url, firstUrl, listener) ?: return
        startPlainView(v, target)
    }

    /** The picker's answer, delivered once to the waiting page. Only RESULT_OK is parsed. */
    fun onPickerResult(resultCode: Int, data: Intent?) {
        val callback = waitingPick ?: return
        waitingPick = null
        val result = if (resultCode == Activity.RESULT_OK) {
            try {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } catch (_: RuntimeException) {
                null
            }
        } else {
            null
        }
        callback.onReceiveValue(result)
    }

    /** The screen is going: a waiting picker request is answered null and no late callback does anything. */
    fun release() {
        released = true
        answerWaitingWithNull()
        view = null
    }

    private fun answerWaitingWithNull() {
        val callback = waitingPick ?: return
        waitingPick = null
        callback.onReceiveValue(null)
    }

    @Suppress("DEPRECATION")
    private fun applySettings(s: WebSettings) {
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.allowFileAccessFromFileURLs = false
        s.allowUniversalAccessFromFileURLs = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.setGeolocationEnabled(false)
        s.mediaPlaybackRequiresUserGesture = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.builtInZoomControls = true
        s.displayZoomControls = false
    }

    /** Rules 11 and 12: a plain view action, browsable, no flags, no grants; any failure is swallowed. */
    private fun startPlainView(v: WebView, url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            v.context.startActivity(intent)
        } catch (_: RuntimeException) {
            // ActivityNotFoundException, SecurityException and the like: nothing happens.
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url?.toString()
            return when (linkFateOf(url)) {
                LinkFate.StayHere -> released
                LinkFate.ToSystem -> {
                    if (!released && url != null) startPlainView(view, url)
                    true
                }
                LinkFate.Refuse -> true
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            if (released) return
            state.loadStarted(url, view.canGoBack())
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (released) return
            state.loadFinished(url, view.title, view.canGoBack())
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (released || !request.isForMainFrame) return
            state.failed(troubleOfLoadError(error.errorCode))
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            if (released || !request.isForMainFrame) return
            troubleOfStatus(errorResponse.statusCode, previewPort)?.let(state::failed)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            val cert = try {
                error.certificate?.x509Certificate
            } catch (_: RuntimeException) {
                null
            }
            if (!released && listener?.acceptsCertificate(cert, System.currentTimeMillis()) == true) {
                handler.proceed()
            } else {
                handler.cancel()
            }
        }

        override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
            val k = keys
            if (!released && k != null && listener?.offersKeyTo(request.host, request.port) == true) {
                request.proceed(k.key, k.chain)
            } else {
                request.cancel()
            }
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (released) return
            state.progressChanged(newProgress)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (released) return
            state.titleReceived(title)
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            // Rule 9: exactly one answer per request.
            answerWaitingWithNull()
            if (released) {
                filePathCallback.onReceiveValue(null)
                return true
            }
            waitingPick = filePathCallback
            val opened = try {
                host.startPicker(fileChooserParams.createIntent())
            } catch (_: RuntimeException) {
                false
            }
            if (!opened) {
                if (waitingPick === filePathCallback) {
                    waitingPick = null
                    filePathCallback.onReceiveValue(null)
                }
                return false
            }
            return true
        }
    }
}

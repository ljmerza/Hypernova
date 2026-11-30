package com.prudnikweb.hypernova.ui.web

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.webkit.ClientCertRequest
import android.webkit.CodedResourceError
import android.webkit.RecordingSslHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import com.prudnikweb.hypernova.data.Anchor
import com.prudnikweb.hypernova.data.web.PageState
import com.prudnikweb.hypernova.data.web.PageTrouble
import com.prudnikweb.hypernova.data.web.PinnedListener
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.security.PrivateKey
import java.security.cert.X509Certificate

/**
 * The web view's real settings and callbacks, on Robolectric's shadow of it, through the binding:
 * the rules a page can't get round. Robolectric has no engine, so nothing here shows a page drawing or a real TLS handshake.
 */
@RunWith(RobolectricTestRunner::class)
class PageBindingTest {
    private val activity: Activity by lazy { Robolectric.buildActivity(Activity::class.java).setup().get() }
    private val held = HeldCertificate.Builder().commonName("listener").build()
    private val listenerCert: X509Certificate = held.certificate
    private val pin = Anchor.certHash(listenerCert)
    private val base = "https://192.168.1.20:47323"
    private val paired = "https://mac.example.com:47321"
    private val keys = ClientKeys(held.keyPair.private as PrivateKey, arrayOf(listenerCert))

    private class Port : PageHostPort {
        var pickerOpens = true
        var pickerIntents = 0
        val downloads = mutableListOf<String>()
        override fun startPicker(intent: Intent): Boolean { pickerIntents++; return pickerOpens }
        override fun download(url: String, contentDisposition: String?, mimeType: String?) { downloads += url }
    }

    private class Req(private val u: String, private val main: Boolean = true) : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(u)
        override fun isForMainFrame() = main
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private class KeyAsk(private val h: String?, private val p: Int) : ClientCertRequest() {
        var gave: Array<X509Certificate>? = null
        var cancelled = false
        override fun getKeyTypes(): Array<String>? = null
        override fun getPrincipals() = null
        override fun getHost() = h
        override fun getPort() = p
        override fun proceed(privateKey: PrivateKey?, chain: Array<X509Certificate>?) { gave = chain }
        override fun ignore() {}
        override fun cancel() { cancelled = true }
    }

    private class Params : WebChromeClient.FileChooserParams() {
        override fun getMode() = MODE_OPEN
        override fun getAcceptTypes(): Array<String> = arrayOf("*/*")
        override fun isCaptureEnabled() = false
        override fun getTitle(): CharSequence? = null
        override fun getFilenameHint(): String? = null
        override fun createIntent() = Intent(Intent.ACTION_GET_CONTENT)
    }

    private class Answers : ValueCallback<Array<Uri>> {
        val got = mutableListOf<Array<Uri>?>()
        override fun onReceiveValue(value: Array<Uri>?) { got += value }
    }

    private fun bound(listener: PinnedListener? = null, keys: ClientKeys? = null, port: Int? = null, host: Port = Port(), address: String = "https://example.com/page"): Triple<WebView, PageBinding, PageState> {
        val view = WebView(activity)
        val state = PageState(address)
        val binding = PageBinding(state, listener, keys, port, host)
        binding.bind(view, 0, address)
        return Triple(view, binding, state)
    }

    private fun bound(host: Port) = bound(listener = null, keys = null, port = null, host = host)

    @Test fun everySettingIsTheOneTheRulesSay() {
        val (view) = bound()
        val s = view.settings
        assertTrue(s.javaScriptEnabled)
        assertTrue(s.domStorageEnabled)
        assertFalse(s.allowFileAccess)
        assertFalse(s.allowContentAccess)
        @Suppress("DEPRECATION") assertFalse(s.allowFileAccessFromFileURLs)
        @Suppress("DEPRECATION") assertFalse(s.allowUniversalAccessFromFileURLs)
        assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, s.mixedContentMode)
        assertFalse(s.javaScriptCanOpenWindowsAutomatically)
        assertFalse(s.supportMultipleWindows())
        assertTrue(s.mediaPlaybackRequiresUserGesture)
    }

    @Test fun onlyWebAddressesLoadInTheView() {
        val (view) = bound()
        val c = shadowOf(view).webViewClient
        assertFalse(c.shouldOverrideUrlLoading(view, Req("http://example.com/")))
        assertFalse(c.shouldOverrideUrlLoading(view, Req("HTTPS://example.com/")))
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun schemesThatMustNotLeaveGoNowhere() {
        val (view) = bound()
        val c = shadowOf(view).webViewClient
        listOf("file:///data/data/x", "content://x/y", "javascript:alert(1)", "data:text/html,x", "blob:https://a/b", "about:blank", "intent://x", "android-app://x", "hypernova://pair?c=1").forEach {
            assertTrue(it, c.shouldOverrideUrlLoading(view, Req(it)))
        }
        assertNull("none of them reached Android", shadowOf(activity).nextStartedActivity)
    }

    @Test fun otherLinksGoToAndroidAsAPlainBrowsableView() {
        val (view) = bound()
        assertTrue(shadowOf(view).webViewClient.shouldOverrideUrlLoading(view, Req("mailto:a@example.com")))
        val i = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertTrue(i.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(Uri.parse("mailto:a@example.com"), i.data)
        assertEquals(0, i.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
    }

    private fun ssl(cert: X509Certificate?) = SslError(SslError.SSL_UNTRUSTED, cert?.let { SslCertificate(it) }, "$base/p/t/")

    @Test fun aCertificateErrorIsAlwaysRefusedWithoutAListener() {
        val (view) = bound()
        val h = RecordingSslHandler()
        shadowOf(view).webViewClient.onReceivedSslError(view, h, ssl(listenerCert))
        assertEquals(false, h.went)
    }

    @Test fun onlyThePinnedCertificateGoesOnUnderAListener() {
        val (view) = bound(listener = PinnedListener(base, paired, pin), address = "$base/p/t/")
        val c = shadowOf(view).webViewClient
        val yes = RecordingSslHandler()
        c.onReceivedSslError(view, yes, ssl(listenerCert))
        assertEquals(true, yes.went)
        val other = RecordingSslHandler()
        c.onReceivedSslError(view, other, ssl(HeldCertificate.Builder().commonName("other").build().certificate))
        assertEquals(false, other.went)
    }

    @Test fun theDeviceKeyGoesToTheListenerAloneAndOnlyWhenThereIsOne() {
        val (view) = bound(listener = PinnedListener(base, paired, pin), keys = keys, address = "$base/p/t/")
        val c = shadowOf(view).webViewClient
        val mine = KeyAsk("192.168.1.20", 47323)
        c.onReceivedClientCertRequest(view, mine)
        assertSame(keys.chain, mine.gave)
        listOf(KeyAsk("192.168.1.21", 47323), KeyAsk("192.168.1.20", 443), KeyAsk("evil.example", 47323), KeyAsk(null, 47323)).forEach {
            c.onReceivedClientCertRequest(view, it)
            assertTrue(it.cancelled)
            assertNull(it.gave)
        }
        val (v2) = bound(listener = PinnedListener(base, paired, pin), keys = null, address = "$base/p/t/")
        val none = KeyAsk("192.168.1.20", 47323)
        shadowOf(v2).webViewClient.onReceivedClientCertRequest(v2, none)
        assertTrue(none.cancelled)
    }

    @Test fun nobodyElseGetsADeviceKeyEven() {
        val (view) = bound(listener = null, keys = keys)
        val ask = KeyAsk("192.168.1.20", 47323)
        shadowOf(view).webViewClient.onReceivedClientCertRequest(view, ask)
        assertTrue(ask.cancelled)
    }

    @Test fun aFailureCountsOnlyForTheMainDocument() {
        val (view, _, state) = bound(port = 5173)
        val c = shadowOf(view).webViewClient
        c.onReceivedError(view, Req("https://example.com/a.png", main = false), CodedResourceError(-6))
        assertNull(state.trouble)
        c.onReceivedError(view, Req("https://example.com/"), CodedResourceError(-6))
        assertEquals(PageTrouble.NoAnswer, state.trouble)
        state.clearTrouble()
        c.onReceivedHttpError(view, Req("https://example.com/x", main = false), WebResourceResponse("text/html", "utf-8", 502, "Bad", null, null))
        assertNull(state.trouble)
        c.onReceivedHttpError(view, Req("https://example.com/"), WebResourceResponse("text/html", "utf-8", 404, "Nope", null, null))
        assertNull("a 404 shows the page's own body", state.trouble)
        c.onReceivedHttpError(view, Req("https://example.com/"), WebResourceResponse("text/html", "utf-8", 503, "Bad", null, null))
        assertEquals(PageTrouble.DevServerStopped(5173), state.trouble)
    }

    @Test fun aPagesDownloadIsOnlyEverAWebAddress() {
        val host = Port()
        val (view) = bound(host)
        val d = shadowOf(view).downloadListener
        d.onDownloadStart("https://example.com/a.zip", "ua", "", "application/zip", 1)
        d.onDownloadStart("data:text/plain,x", "ua", "", "text/plain", 1)
        d.onDownloadStart("blob:https://example.com/x", "ua", "", "text/plain", 1)
        assertEquals(listOf("https://example.com/a.zip"), host.downloads)
    }

    @Test fun aFilePickerRequestGetsExactlyOneAnswer() {
        val host = Port()
        val (view, binding) = bound(host)
        val chrome = shadowOf(view).webChromeClient!!
        val first = Answers()
        val second = Answers()
        assertTrue(chrome.onShowFileChooser(view, first, Params()))
        assertTrue(chrome.onShowFileChooser(view, second, Params()))
        assertEquals("the first is answered when a second comes", 1, first.got.size)
        assertNull(first.got[0])
        binding.onPickerResult(Activity.RESULT_CANCELED, null)
        binding.onPickerResult(Activity.RESULT_CANCELED, null)
        assertEquals(1, second.got.size)
        assertNull(second.got[0])
        assertEquals(2, host.pickerIntents)
    }

    @Test fun aPickerThatCantOpenAnswersAtOnce() {
        val host = Port().apply { pickerOpens = false }
        val (view) = bound(host)
        val ask = Answers()
        assertFalse(shadowOf(view).webChromeClient!!.onShowFileChooser(view, ask, Params()))
        assertEquals(1, ask.got.size)
        assertNull(ask.got[0])
    }

    /** What the picker chose is Android's to read (parseResult, which Robolectric doesn't have); here, that the page gets one answer. */
    @Test fun aPickersAnswerIsDeliveredOnce() {
        val (view, binding) = bound(Port())
        val ask = Answers()
        shadowOf(view).webChromeClient!!.onShowFileChooser(view, ask, Params())
        binding.onPickerResult(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker/1")))
        binding.onPickerResult(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker/1")))
        assertEquals(1, ask.got.size)
    }

    @Test fun leavingAnswersAWaitingPickerAndStopsEverything() {
        val host = Port()
        val (view, binding, state) = bound(host)
        val chrome = shadowOf(view).webChromeClient!!
        val c = shadowOf(view).webViewClient
        val waiting = Answers()
        chrome.onShowFileChooser(view, waiting, Params())
        binding.release()
        assertEquals(1, waiting.got.size)
        assertNull(waiting.got[0])

        // Late callbacks from the view do nothing, and no new picker opens.
        val late = Answers()
        chrome.onShowFileChooser(view, late, Params())
        assertEquals(1, late.got.size)
        assertEquals(1, host.pickerIntents)
        c.onReceivedError(view, Req("https://example.com/"), CodedResourceError(-6))
        assertNull(state.trouble)
        chrome.onProgressChanged(view, 40)
        assertEquals(0f, state.progress)
        val shut = RecordingSslHandler()
        c.onReceivedSslError(view, shut, ssl(listenerCert))
        assertEquals(false, shut.went)
        assertTrue(c.shouldOverrideUrlLoading(view, Req("https://example.com/next")))
    }

    @Test fun openOutsideSendsTheCurrentAddressAsAPlainBrowsableView() {
        val (_, binding) = bound()
        binding.openOutside()
        val i = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertTrue(i.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(Uri.parse("https://example.com/page"), i.data)
    }

    /** Robolectric's clearClientCertPreferences never calls back, so the load after it can't be seen here: only that nothing loads before it. */
    @Test fun aListenerPageDoesntLoadUntilCertificateAnswersAreForgotten() {
        val (plain) = bound(address = "https://example.com/page")
        assertEquals("https://example.com/page", shadowOf(plain).lastLoadedUrl)
        val (onListener) = bound(listener = PinnedListener(base, paired, pin), address = "$base/p/t/")
        assertNull(shadowOf(onListener).lastLoadedUrl)
    }

    @Test fun refreshClearsTheFailure() {
        val (view, binding, state) = bound()
        shadowOf(view).webViewClient.onReceivedError(view, Req("https://example.com/"), CodedResourceError(-6))
        assertEquals(PageTrouble.NoAnswer, state.trouble)
        binding.refresh()
        assertNull(state.trouble)
        assertEquals(1, shadowOf(view).reloadInvocations)
    }
}

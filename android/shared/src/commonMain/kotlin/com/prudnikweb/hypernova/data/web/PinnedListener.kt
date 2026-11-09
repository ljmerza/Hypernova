package com.prudnikweb.hypernova.data.web

import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * The server's own listener, as recorded at pairing: [listenerBase] is the address in use,
 * [pairedBase] the server's other address, [pinSha256] the lowercase hex SHA-256 of the
 * listener's certificate (DER).
 */
class PinnedListener(val listenerBase: String, val pairedBase: String, val pinSha256: String) {

    private val base: WebAddress? = WebAddress.parse(listenerBase)?.takeIf { it.effectivePort != null }

    /** Same scheme, host and port as [listenerBase], a missing port counting as the scheme's own. */
    fun isOnListener(url: String?): Boolean {
        val b = base ?: return false
        val a = WebAddress.parse(url) ?: return false
        val bareHost = a.bareHost
        if (bareHost.isEmpty()) return false
        return a.scheme == b.scheme && bareHost == b.bareHost && a.effectivePort == b.effectivePort
    }

    /** Rules 13 and 14: the pinned certificate, inside its dates (both ends inclusive), and nothing else. */
    fun acceptsCertificate(cert: X509Certificate?, nowMs: Long): Boolean {
        if (cert == null) return false
        return try {
            val pin = pinSha256.trim()
            if (pin.isEmpty()) return false
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            val hex = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!hex.equals(pin, ignoreCase = true)) return false
            val from = cert.notBefore?.time ?: return false
            val until = cert.notAfter?.time ?: return false
            nowMs in from..until
        } catch (_: Throwable) {
            false
        }
    }

    /** Rule 15: the device's key goes only to the listener's own host and exact port. */
    fun offersKeyTo(host: String?, port: Int): Boolean {
        if (host == null) return false
        val b = base ?: return false
        val h = WebAddress.bareHostOf(host)
        if (h.isEmpty()) return false
        return h == b.bareHost && port == b.effectivePort
    }

    /** The same path, query and fragment on [pairedBase] when [url] is on the listener; else [url] unchanged. */
    fun addressOutside(url: String): String {
        if (!isOnListener(url)) return url
        val a = WebAddress.parse(url) ?: return url
        val rest = if (a.rest.startsWith("/")) a.rest else "/" + a.rest
        return pairedBase.trim().trimEnd('/') + rest
    }
}

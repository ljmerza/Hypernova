package com.prudnikweb.hypernova.data.web

import java.math.BigInteger
import java.security.MessageDigest
import java.security.Principal
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A certificate with fixed bytes and dates; nothing else about it is real. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
private class FixedCert(private val bytes: ByteArray, private val from: Long, private val until: Long) : X509Certificate() {
    override fun getEncoded(): ByteArray = bytes.copyOf()
    override fun getNotBefore(): Date = Date(from)
    override fun getNotAfter(): Date = Date(until)
    override fun checkValidity() = Unit
    override fun checkValidity(date: Date?) = Unit
    override fun getVersion(): Int = 3
    override fun getSerialNumber(): BigInteger = BigInteger.ONE
    override fun getIssuerDN(): Principal = Principal { "CN=test" }
    override fun getSubjectDN(): Principal = Principal { "CN=test" }
    override fun getTBSCertificate(): ByteArray = ByteArray(0)
    override fun getSignature(): ByteArray = ByteArray(0)
    override fun getSigAlgName(): String = "none"
    override fun getSigAlgOID(): String = "0"
    override fun getSigAlgParams(): ByteArray? = null
    override fun getIssuerUniqueID(): BooleanArray? = null
    override fun getSubjectUniqueID(): BooleanArray? = null
    override fun getKeyUsage(): BooleanArray? = null
    override fun getBasicConstraints(): Int = -1
    override fun verify(key: PublicKey?) = Unit
    override fun verify(key: PublicKey?, sigProvider: String?) = Unit
    override fun toString(): String = "FixedCert"
    override fun getPublicKey(): PublicKey? = null
    override fun hasUnsupportedCriticalExtension(): Boolean = false
    override fun getCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getNonCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getExtensionValue(oid: String?): ByteArray? = null
}

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
private class ThrowingCert : X509Certificate() {
    override fun getEncoded(): ByteArray = throw java.security.cert.CertificateEncodingException("no")
    override fun getNotBefore(): Date = Date(0)
    override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
    override fun checkValidity() = Unit
    override fun checkValidity(date: Date?) = Unit
    override fun getVersion(): Int = 3
    override fun getSerialNumber(): BigInteger = BigInteger.ONE
    override fun getIssuerDN(): Principal = Principal { "CN=test" }
    override fun getSubjectDN(): Principal = Principal { "CN=test" }
    override fun getTBSCertificate(): ByteArray = ByteArray(0)
    override fun getSignature(): ByteArray = ByteArray(0)
    override fun getSigAlgName(): String = "none"
    override fun getSigAlgOID(): String = "0"
    override fun getSigAlgParams(): ByteArray? = null
    override fun getIssuerUniqueID(): BooleanArray? = null
    override fun getSubjectUniqueID(): BooleanArray? = null
    override fun getKeyUsage(): BooleanArray? = null
    override fun getBasicConstraints(): Int = -1
    override fun verify(key: PublicKey?) = Unit
    override fun verify(key: PublicKey?, sigProvider: String?) = Unit
    override fun toString(): String = "ThrowingCert"
    override fun getPublicKey(): PublicKey? = null
    override fun hasUnsupportedCriticalExtension(): Boolean = false
    override fun getCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getNonCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getExtensionValue(oid: String?): ByteArray? = null
}

class PinnedListenerTest {
    private val bytes = "pretend DER bytes".toByteArray()
    private val pin = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val from = 1_700_000_000_000L
    private val until = 1_800_000_000_000L
    private val cert = FixedCert(bytes, from, until)
    private val listener = PinnedListener("https://192.168.1.20:47323", "https://mac.example.com:47321", pin)
    private val now = 1_750_000_000_000L

    @Test fun rightCertificate() = assertTrue(listener.acceptsCertificate(cert, now))

    @Test fun wrongHash() {
        assertFalse(listener.acceptsCertificate(FixedCert("other".toByteArray(), from, until), now))
        assertFalse(PinnedListener(listener.listenerBase, listener.pairedBase, "0".repeat(64)).acceptsCertificate(cert, now))
    }

    @Test fun hashCaseIgnored() =
        assertTrue(PinnedListener(listener.listenerBase, listener.pairedBase, pin.uppercase()).acceptsCertificate(cert, now))

    @Test fun nullCertificate() = assertFalse(listener.acceptsCertificate(null, now))

    @Test fun throwingCertificate() = assertFalse(listener.acceptsCertificate(ThrowingCert(), now))

    @Test fun expired() = assertFalse(listener.acceptsCertificate(cert, until + 1))

    @Test fun notYetValid() = assertFalse(listener.acceptsCertificate(cert, from - 1))

    @Test fun onExactlyNotBefore() = assertTrue(listener.acceptsCertificate(cert, from))

    @Test fun onExactlyNotAfter() = assertTrue(listener.acceptsCertificate(cert, until))

    @Test fun offersKey() {
        assertTrue(listener.offersKeyTo("192.168.1.20", 47323))
        assertTrue(listener.offersKeyTo(" 192.168.1.20 ", 47323))
        assertFalse(listener.offersKeyTo("192.168.1.20", 47321))
        assertFalse(listener.offersKeyTo("192.168.1.20", 443))
        assertFalse(listener.offersKeyTo("192.168.1.21", 47323))
        assertFalse(listener.offersKeyTo("mac.example.com", 47323))
        assertFalse(listener.offersKeyTo(null, 47323))
        assertFalse(listener.offersKeyTo("", 47323))
    }

    @Test fun offersKeyIpv6() {
        val v6 = PinnedListener("https://[FE80::1]:47323", "https://mac.example.com:47321", pin)
        assertTrue(v6.offersKeyTo("fe80::1", 47323))
        assertTrue(v6.offersKeyTo("[fe80::1]", 47323))
        assertTrue(v6.offersKeyTo("FE80::1", 47323))
        assertTrue(v6.offersKeyTo("[Fe80::1]", 47323))
        assertFalse(v6.offersKeyTo("fe80::2", 47323))
        assertFalse(v6.offersKeyTo("fe80::1", 47324))
    }

    @Test fun onListener() {
        assertTrue(listener.isOnListener("https://192.168.1.20:47323/"))
        assertTrue(listener.isOnListener("https://192.168.1.20:47323"))
        assertTrue(listener.isOnListener("HTTPS://192.168.1.20:47323/preview?x#y"))
        assertTrue(listener.isOnListener("  https://192.168.1.20:47323/a  "))
        assertFalse(listener.isOnListener("http://192.168.1.20:47323/"))
        assertFalse(listener.isOnListener("https://192.168.1.21:47323/"))
        assertFalse(listener.isOnListener("https://192.168.1.20:47324/"))
        assertFalse(listener.isOnListener("https://192.168.1.20/"))
        assertFalse(listener.isOnListener("https://192.168.1.20:47323@evil.example/"))
        assertFalse(listener.isOnListener("https://evil.example\\@192.168.1.20:47323/"))
        assertFalse(listener.isOnListener("nonsense"))
        assertFalse(listener.isOnListener(""))
        assertFalse(listener.isOnListener(null))
        assertFalse(listener.isOnListener("https:///x"))
    }

    @Test fun onListenerPortDefaulted() {
        val l = PinnedListener("https://Server.Example", "https://other.example", pin)
        assertTrue(l.isOnListener("https://server.example:443/x"))
        assertTrue(l.isOnListener("https://SERVER.example/x"))
        assertFalse(l.isOnListener("http://server.example/x"))
        assertTrue(l.offersKeyTo("server.example", 443))
        val h = PinnedListener("http://server.example:80", "https://other.example", pin)
        assertTrue(h.isOnListener("http://server.example/x"))
        assertFalse(h.isOnListener("https://server.example/x"))
    }

    @Test fun onListenerIpv6() {
        val v6 = PinnedListener("https://[fe80::1]:47323", "https://mac.example.com:47321", pin)
        assertTrue(v6.isOnListener("https://[FE80::1]:47323/a"))
        assertFalse(v6.isOnListener("https://[fe80::2]:47323/a"))
    }

    @Test fun addressOutside() {
        assertEquals(
            "https://mac.example.com:47321/preview/5173/index.html?a=1&b=2#top",
            listener.addressOutside("https://192.168.1.20:47323/preview/5173/index.html?a=1&b=2#top"),
        )
        assertEquals("https://mac.example.com:47321/", listener.addressOutside("https://192.168.1.20:47323"))
        assertEquals("https://mac.example.com:47321/?q=1", listener.addressOutside("https://192.168.1.20:47323?q=1"))
        assertEquals("https://mac.example.com:47321/#f", listener.addressOutside("https://192.168.1.20:47323#f"))
    }

    @Test fun addressOutsideTrailingSlash() {
        val l = PinnedListener("https://192.168.1.20:47323", "https://mac.example.com:47321//", pin)
        assertEquals("https://mac.example.com:47321/x", l.addressOutside("https://192.168.1.20:47323/x"))
        assertEquals("https://mac.example.com:47321/", l.addressOutside("https://192.168.1.20:47323"))
    }

    @Test fun addressOutsideNotOnListener() {
        assertEquals("https://other.example/x?y", listener.addressOutside("https://other.example/x?y"))
        assertEquals("nonsense", listener.addressOutside("nonsense"))
        assertEquals("", listener.addressOutside(""))
        assertEquals("https://[::1", listener.addressOutside("https://[::1"))
    }

    @Test fun badListenerBaseMatchesNothing() {
        val bad = PinnedListener("not an address", "https://mac.example.com", pin)
        assertFalse(bad.isOnListener("https://192.168.1.20:47323/"))
        assertFalse(bad.offersKeyTo("192.168.1.20", 47323))
        assertEquals("https://192.168.1.20:47323/", bad.addressOutside("https://192.168.1.20:47323/"))
    }
}

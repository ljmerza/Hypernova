package com.prudnikweb.hypernova.data

import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataPairingFakes.MemKeys
import com.prudnikweb.hypernova.data.DataPairingFakes.MemStorage
import com.prudnikweb.hypernova.data.DataPairingFakes.closeAll
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPair
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECParameterSpec
import java.util.Base64
import java.util.concurrent.TimeUnit

/** SECURITY rules 11 to 13 (PhoneCredential.kt), with real certificates signed here. */
class DataPairingSecurityCertTest {
    private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("device CA").build()

    private fun b64(c: java.security.cert.X509Certificate) = Base64.getEncoder().encodeToString(c.encoded)

    /** The server's answer to a CSR: a certificate for the device key's public half, signed by [ca]. */
    private fun certFor(pair: KeyPair, cn: String = "dev-1"): HeldCertificate =
        HeldCertificate.Builder().keyPair(pair).commonName(cn).signedBy(ca).build()

    private fun containsRun(hay: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    /** A private key that refuses to be read out: only signing (and TLS) may use it. */
    private class SealedKey(private val k: ECPrivateKey) : ECPrivateKey {
        @Volatile var readOuts = 0
        override fun getS(): BigInteger = k.s
        override fun getParams(): ECParameterSpec = k.params
        override fun getAlgorithm(): String = k.algorithm
        override fun getFormat(): String? = null
        override fun getEncoded(): ByteArray? {
            readOuts++
            return null
        }
    }

    // ---- rule 11 ----

    @Test
    fun rule11_theRequestCarriesOnlyThePublicKeyAndTheDeviceId() {
        val keys = MemKeys()
        val store = PhoneCredentialStore(MemStorage(), keys)
        val der = Base64.getDecoder().decode(store.signingRequest("device-42"))
        val pair = keys.pair!!
        assertTrue(containsRun(der, pair.public.encoded))
        assertTrue(containsRun(der, "device-42".toByteArray()))
        val s = (pair.private as ECPrivateKey).s.toByteArray()
        assertFalse("never the private scalar", containsRun(der, s))
        assertFalse("never the private key's encoding", containsRun(der, pair.private.encoded))
        // The request is exactly the info (version, subject, the public key, no attributes), the algorithm, the signature.
        val info = SigningRequest.body("device-42", pair.public.encoded)
        assertTrue(containsRun(der, info))
    }

    @Test
    fun rule11_theStoreKeepsOnlyPublicThingsAndNeverReadsTheKeyOut() {
        val real = DataPairingFakes.ecPair()
        val sealed = SealedKey(real.private as ECPrivateKey)
        val keys = object : DeviceKeys {
            var asked = 0
            override fun ensure() = real.public to (sealed as java.security.PrivateKey).also { asked++ }
            override fun privateKey(): java.security.PrivateKey = sealed.also { asked++ }
            override fun publicKey() = real.public
            override fun delete() {}
        }
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        val csr = store.signingRequest("dev-1") // signs with the sealed key
        assertTrue(csr.isNotEmpty())
        val cert = certFor(real)
        store.setUp(b64(cert.certificate), b64(ca.certificate), "ab".repeat(32))
        val id = store.keys()!!
        assertSame(sealed, id.secret)
        assertEquals("the key was never read out", 0, sealed.readOuts)

        val kept = storage.mem("hypernova.cert").all
        assertEquals(setOf("cert", "ca", "fp"), kept.keys)
        val priv64 = Base64.getEncoder().encodeToString(real.private.encoded)
        for (v in kept.values) {
            val text = v.toString()
            assertFalse(text.contains(priv64))
            val bytes = try { Base64.getMimeDecoder().decode(text) } catch (e: Exception) { ByteArray(0) }
            assertFalse(containsRun(bytes, real.private.encoded))
            assertFalse(containsRun(bytes, (real.private as ECPrivateKey).s.toByteArray()))
        }
        assertEquals(b64(cert.certificate), kept["cert"])
        assertEquals(b64(ca.certificate), kept["ca"])
    }

    // ---- rule 12 ----

    @Test
    fun rule12_noIdentityUntilBothCertificatesAndTheKeyAreThere() {
        val keys = MemKeys()
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        assertNull(store.keys())
        store.signingRequest("dev-1")
        assertNull("nothing stored yet", store.keys())
        storage.mem("hypernova.cert").edit().putString("cert", b64(certFor(keys.pair!!).certificate)).apply()
        assertNull("no CA", store.keys())
        store.setUp(b64(certFor(keys.pair!!).certificate), b64(ca.certificate), null)
        assertNotNull(store.keys())
        keys.pair = null
        assertNull("no private key", store.keys())
    }

    @Test
    fun rule12_aCertificateForAnotherKeyIsNeverPresented() {
        val keys = MemKeys()
        val store = PhoneCredentialStore(MemStorage(), keys)
        store.signingRequest("dev-1")
        val other = DataPairingFakes.ecPair()
        store.setUp(b64(certFor(other).certificate), b64(ca.certificate), null)
        assertNull(store.keys())
        // The right one is.
        store.setUp(b64(certFor(keys.pair!!).certificate), b64(ca.certificate), null)
        assertNotNull(store.keys())
    }

    @Test
    fun rule12_whenTheKeysCannotSayTheirPublicHalfTheStoredCertificateIsTrusted() {
        val keys = MemKeys(knowsPublic = false)
        val store = PhoneCredentialStore(MemStorage(), keys)
        store.signingRequest("dev-1")
        store.setUp(b64(certFor(keys.pair!!).certificate), b64(ca.certificate), null)
        val id = store.keys()!!
        assertEquals(keys.pair!!.public, id.certificates[0].publicKey)
    }

    @Test
    fun rule12_aMalformedInstallChangesNothing() {
        val keys = MemKeys()
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        store.signingRequest("dev-1")
        val good = certFor(keys.pair!!).certificate
        store.setUp(b64(good), b64(ca.certificate), "11".repeat(32))
        val before = storage.mem("hypernova.cert").all
        for ((cert, caText) in listOf("not base64 at all!" to b64(ca.certificate), b64(good) to "AAAA", "" to b64(ca.certificate), b64(good) to "")) {
            try {
                store.setUp(cert, caText, "22".repeat(32))
                fail("a malformed answer must throw")
            } catch (e: Exception) {
                // expected
            }
            assertEquals(before, storage.mem("hypernova.cert").all)
        }
        assertEquals(good, store.keys()!!.certificates[0])
    }

    @Test
    fun rule12_garbageOnDiskGivesNoIdentityAndNeverThrows() {
        val keys = MemKeys()
        val storage = MemStorage()
        keys.ensure()
        storage.mem("hypernova.cert").edit().putString("cert", "%%%").putString("ca", "AAAA").apply()
        assertNull(PhoneCredentialStore(storage, keys).keys())
        val throwing = object : DeviceKeys {
            override fun ensure() = throw IllegalStateException()
            override fun privateKey() = throw IllegalStateException("keystore locked")
            override fun delete() {}
        }
        val s2 = MemStorage()
        val k2 = MemKeys().also { it.ensure() }
        PhoneCredentialStore(s2, k2).setUp(b64(certFor(k2.pair!!).certificate), b64(ca.certificate), null)
        assertNull(PhoneCredentialStore(s2, throwing).keys())
    }

    // ---- rule 13 ----

    @Test
    fun rule13_theKeyManagerOffersOnlyItsOwnChainOnlyAsAClient() {
        val pair = DataPairingFakes.ecPair()
        val chain = arrayOf(certFor(pair).certificate, ca.certificate)
        val km = PhoneKeys(chain, pair.private).keyChooser()
        for (type in listOf("EC", "RSA", null)) {
            assertArrayEquals(arrayOf(PhoneKeys.KEY_NAME), km.getClientAliases(type, null))
            assertNull(km.getServerAliases(type, null))
            assertNull(km.chooseServerAlias(type, null, null))
            assertNull(km.chooseEngineServerAlias(type, null, null))
        }
        assertEquals(PhoneKeys.KEY_NAME, km.chooseClientAlias(arrayOf("EC"), null, null))
        assertEquals(PhoneKeys.KEY_NAME, km.chooseEngineClientAlias(arrayOf("RSA", "EC"), null, null))
        assertArrayEquals(chain, km.getCertificateChain(PhoneKeys.KEY_NAME))
        assertSame(pair.private, km.getPrivateKey(PhoneKeys.KEY_NAME))
        for (alias in listOf("other", "", null, "HYPERNOVA-DEVICE")) {
            assertNull(km.getCertificateChain(alias))
            assertNull(km.getPrivateKey(alias))
        }
        assertEquals("hypernova-device", PhoneKeys.KEY_NAME)
    }

    @Test
    fun rule13_aServerAskingForAClientCertificateReceivesExactlyTheChain() {
        val keys = MemKeys()
        val store = PhoneCredentialStore(MemStorage(), keys)
        store.signingRequest("dev-1")
        store.setUp(b64(certFor(keys.pair!!).certificate), b64(ca.certificate), null)
        val id = store.keys()!!

        val serverCert = DataPairingFakes.serverCert()
        val hs = HandshakeCertificates.Builder().heldCertificate(serverCert).addTrustedCertificate(ca.certificate).build()
        val server = okhttp3.mockwebserver.MockWebServer()
        server.useHttps(hs.sslSocketFactory(), false)
        server.requireClientAuth()
        server.start(DataPairingFakes.LOOPBACK, 0)
        server.enqueue(MockResponse().setBody("ok"))
        try {
            val client = AnchoredTls.http(DataPairingFakes.sha256Hex(serverCert.certificate.encoded), id)
            client.newCall(Request.Builder().url("https://127.0.0.1:${server.port}/api/health").build()).execute().use {
                assertEquals(200, it.code)
            }
            val r = server.takeRequest(10, TimeUnit.SECONDS)!!
            assertEquals(id.certificates.toList(), r.handshake!!.peerCertificates)
        } finally {
            closeAll(server)
        }
    }

    @Test
    fun rule13_withoutTheMatchingKeyNothingIsPresentedAndAServerRequiringOneRefuses() = runBlocking {
        val keys = MemKeys()
        val store = PhoneCredentialStore(MemStorage(), keys)
        store.signingRequest("dev-1")
        store.setUp(b64(certFor(DataPairingFakes.ecPair()).certificate), b64(ca.certificate), null)
        assertNull("another key's certificate is not an identity", store.keys())
        val serverCert = DataPairingFakes.serverCert()
        val hs = HandshakeCertificates.Builder().heldCertificate(serverCert).addTrustedCertificate(ca.certificate).build()
        val server = okhttp3.mockwebserver.MockWebServer()
        server.useHttps(hs.sslSocketFactory(), false)
        server.requireClientAuth()
        server.start(DataPairingFakes.LOOPBACK, 0)
        server.enqueue(MockResponse().setBody("ok"))
        try {
            val client = AnchoredTls.http(DataPairingFakes.sha256Hex(serverCert.certificate.encoded), store.keys())
            val ok = try {
                client.newCall(Request.Builder().url("https://127.0.0.1:${server.port}/api/health").build()).execute().use { it.code == 200 }
            } catch (e: java.io.IOException) {
                false
            }
            assertFalse(ok)
            assertEquals(0, server.requestCount)
        } finally {
            closeAll(server)
        }
    }
}

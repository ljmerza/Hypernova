package com.prudnikweb.hypernova.data

import kotlinx.coroutines.runBlocking
import com.prudnikweb.hypernova.data.DataPairingFakes.MemKeys
import com.prudnikweb.hypernova.data.DataPairingFakes.MemStorage
import com.prudnikweb.hypernova.data.DataPairingFakes.closeAll
import com.prudnikweb.hypernova.data.DataPairingFakes.json
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64
import java.util.concurrent.TimeUnit

/** PhoneCredentialStore: signingRequest, setUp and keys per server, forget, obtain. */
class DataPairingCertStoreTest {
    private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("device CA").build()
    private val servers = ArrayList<MockWebServer>()

    @After
    fun closeServers() = closeAll(*servers.toTypedArray())

    private fun b64(c: java.security.cert.X509Certificate) = Base64.getEncoder().encodeToString(c.encoded)
    private fun mime(c: java.security.cert.X509Certificate) = Base64.getMimeEncoder().encodeToString(c.encoded)
    private fun certFor(keys: MemKeys, cn: String = "dev-1") =
        HeldCertificate.Builder().keyPair(keys.pair!!).commonName(cn).signedBy(ca).build().certificate

    @Test
    fun csrMakesTheKeyOnce() {
        val keys = MemKeys()
        val store = PhoneCredentialStore(MemStorage(), keys)
        val a = store.signingRequest("dev-1")
        val b = store.signingRequest("dev-1")
        assertEquals(1, keys.made)
        assertTrue(a.isNotEmpty() && b.isNotEmpty())
        assertTrue(!a.contains('\n'))
    }

    @Test
    fun installAndIdentityPerServer() {
        val keys = MemKeys()
        val storage = MemStorage()
        val legacy = PhoneCredentialStore(storage, keys)
        val second = PhoneCredentialStore(storage, keys, "abc123")
        legacy.signingRequest("dev-legacy")
        val c1 = certFor(keys, "dev-legacy")
        val c2 = certFor(keys, "dev-second")
        legacy.setUp(b64(c1), b64(ca.certificate), "11".repeat(32))
        assertNull("the other server has none yet", second.keys())
        second.setUp(mime(c2), mime(ca.certificate), null)
        assertEquals(c1, legacy.keys()!!.certificates[0])
        assertEquals(ca.certificate, legacy.keys()!!.certificates[1])
        assertEquals(c2, second.keys()!!.certificates[0])
        assertEquals(keys.pair!!.private, second.keys()!!.secret)
        assertEquals(setOf("hypernova.cert", "hypernova.cert.abc123"), storage.files.keys)
        assertEquals("11".repeat(32), storage.mem("hypernova.cert").getString("fp", null))
        assertTrue(!storage.mem("hypernova.cert.abc123").contains("fp"))
        assertEquals(b64(c2), storage.mem("hypernova.cert.abc123").getString("cert", null))
        assertEquals(2, legacy.keys()!!.certificates.size)
    }

    @Test
    fun clearDropsTheKeyByDefault() {
        val keys = MemKeys()
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        store.signingRequest("dev-1")
        store.setUp(b64(certFor(keys)), b64(ca.certificate), "ab".repeat(32))
        store.forget()
        assertEquals(emptyMap<String, Any?>(), storage.mem("hypernova.cert").all)
        assertEquals(1, keys.deletes)
        assertNull(keys.pair)
        assertNull(store.keys())
    }

    @Test
    fun clearWithoutDroppingTheKeyKeepsItForTheOtherServer() {
        val keys = MemKeys()
        val storage = MemStorage()
        val a = PhoneCredentialStore(storage, keys)
        val b = PhoneCredentialStore(storage, keys, "s2")
        a.signingRequest("dev-1")
        a.setUp(b64(certFor(keys)), b64(ca.certificate), null)
        b.setUp(b64(certFor(keys)), b64(ca.certificate), null)
        a.forget(dropKey = false)
        assertEquals(0, keys.deletes)
        assertNull(a.keys())
        assertNotNull(b.keys())
    }

    @Test
    fun clearIgnoresADeleteThatThrows() {
        val keys = MemKeys(deleteThrows = true)
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        store.signingRequest("dev-1")
        store.setUp(b64(certFor(keys)), b64(ca.certificate), null)
        store.forget()
        assertEquals(1, keys.deletes)
        assertEquals(emptyMap<String, Any?>(), storage.mem("hypernova.cert").all)
    }

    // ---- obtain ----

    private fun server(vararg answers: okhttp3.mockwebserver.MockResponse) =
        DataPairingFakes.plain().also { s -> servers += s; answers.forEach(s::enqueue) }

    private fun api(s: MockWebServer) = Caller(DataPairingFakes.baseOf(s), "hn_tok_certstore01", HttpLane.far(DataPairingFakes.baseOf(s)))

    @Test
    fun requestPostsTheCsrWithTheBearerAndInstallsTheAnswer() = runBlocking {
        val keys = MemKeys()
        keys.ensure()
        val cert = certFor(keys)
        val s = server(json(200, JSONObject().put("certificate", mime(cert)).put("authority", b64(ca.certificate)).put("certHash", "cd".repeat(32)).toString()))
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        store.obtain(api(s), "dev-1")
        val r = s.takeRequest(10, TimeUnit.SECONDS)!!
        assertEquals("POST", r.method)
        assertEquals("/api/phones/certificate", r.path)
        assertEquals("Bearer hn_tok_certstore01", r.getHeader("Authorization"))
        val body = JSONObject(r.body.readUtf8())
        assertEquals(setOf("certRequest"), body.keys().asSequence().toSet())
        val der = Base64.getDecoder().decode(body.getString("certRequest"))
        assertEquals(0x30, der[0].toInt() and 0xff)
        assertEquals(cert, store.keys()!!.certificates[0])
        assertEquals("cd".repeat(32), storage.mem("hypernova.cert").getString("fp", null))
    }

    @Test
    fun requestWithoutCertOrCa() {
        val keys = MemKeys()
        keys.ensure()
        val cert = b64(certFor(keys))
        for ((answer, expected) in listOf(
            JSONObject().put("authority", b64(ca.certificate)) to "no_cert",
            JSONObject().put("certificate", "").put("authority", b64(ca.certificate)) to "no_cert",
            JSONObject().put("certificate", cert) to "no_ca",
        )) {
            val s = server(json(200, answer.toString()))
            val store = PhoneCredentialStore(MemStorage(), keys)
            val e = runBlocking {
                try {
                    store.obtain(api(s), "dev-1"); null
                } catch (x: CallerException) {
                    x
                }
            }
            assertNotNull(expected, e)
            assertEquals(Issue.HostFault, e!!.issue)
            assertEquals(200, e.httpCode)
            assertEquals(expected, e.causeWord)
            assertNull(store.keys())
        }
    }

    @Test
    fun aFailedRequestThrowsAsPostDoes() {
        val keys = MemKeys()
        val s = server(json(403, """{"refusal":{"cause":"off_limits","sentence":"no"}}"""))
        val store = PhoneCredentialStore(MemStorage(), keys)
        val e = runBlocking {
            try {
                store.obtain(api(s), "dev-1"); fail(); null
            } catch (x: CallerException) {
                x
            }
        }!!
        assertEquals(Issue.HostFault, e.issue)
        assertEquals(403, e.httpCode)
        assertEquals("off_limits", e.causeWord)
        assertEquals("no", e.sentence)
        assertNull(store.keys())
    }

    @Test
    fun aMalformedAnswerChangesNothing() {
        val keys = MemKeys()
        keys.ensure()
        val good = certFor(keys)
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        store.setUp(b64(good), b64(ca.certificate), null)
        val s = server(json(200, JSONObject().put("certificate", "bm90IGEgY2VydA==").put("authority", b64(ca.certificate)).toString()))
        val e = runBlocking {
            try {
                store.obtain(api(s), "dev-1"); null
            } catch (x: CallerException) {
                x
            }
        }
        assertEquals("bad_cert", e!!.causeWord)
        assertEquals(good, store.keys()!!.certificates[0])
    }

    @Test
    fun anAnswerInTheOldNamesIsNoLongerRead() {
        val keys = MemKeys()
        keys.ensure()
        val old = JSONObject().put("cert", b64(certFor(keys))).put("ca", b64(ca.certificate)).put("fingerprint", "cd".repeat(32))
        val s = server(json(200, old.toString()))
        val storage = MemStorage()
        val store = PhoneCredentialStore(storage, keys)
        val e = runBlocking {
            try {
                store.obtain(api(s), "dev-1"); null
            } catch (x: CallerException) {
                x
            }
        }
        assertEquals("no_cert", e!!.causeWord)
        assertNull(store.keys())
        assertEquals(emptyMap<String, Any?>(), storage.mem("hypernova.cert").all)
    }
}

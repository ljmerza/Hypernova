// Modified by Leonardo Merza, 2026. See NOTICE.
// The device certificate: a PKCS#10 request built by hand, the identity presented in TLS, and the store that keeps
// the server's answer. SPEC.md, "DeviceCert.kt"; rules 11 to 13 of its SECURITY section.
package com.prudnikweb.hypernova.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/** Just enough DER to write a certificate request. Nothing is parsed. */
object Der {
    fun tlv(tag: Int, body: ByteArray): ByteArray {
        val n = body.size
        val out = ByteArrayOutputStream(n + 5)
        out.write(tag and 0xff)
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            n < 0x10000 -> { out.write(0x82); out.write(n ushr 8); out.write(n and 0xff) }
            n < 0x1000000 -> { out.write(0x83); out.write(n ushr 16); out.write((n ushr 8) and 0xff); out.write(n and 0xff) }
            else -> throw IllegalArgumentException("too long for DER here: $n bytes")
        }
        out.write(body)
        return out.toByteArray()
    }

    fun seq(vararg parts: ByteArray): ByteArray = tlv(0x30, concat(parts))

    fun set(vararg parts: ByteArray): ByteArray = tlv(0x31, concat(parts))

    /** A small non-negative INTEGER (0 to 127), in one byte. */
    fun int(v: Int): ByteArray {
        require(v in 0..127) { "only 0 to 127" }
        return tlv(0x02, byteArrayOf(v.toByte()))
    }

    fun utf8(s: String): ByteArray = tlv(0x0c, s.toByteArray(Charsets.UTF_8))

    /** A BIT STRING with no unused bits. */
    fun bits(b: ByteArray): ByteArray = tlv(0x03, byteArrayOf(0) + b)

    /** Context-specific, constructed, number [n]. */
    fun ctx(n: Int, body: ByteArray): ByteArray = tlv(0xa0 + n, body)

    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        require(arcs.size >= 2 && arcs.all { it >= 0 }) { "not an OID" }
        val out = ByteArrayOutputStream()
        base128(out, 40 * arcs[0] + arcs[1])
        for (a in arcs.drop(2)) base128(out, a)
        return tlv(0x06, out.toByteArray())
    }

    private fun base128(out: ByteArrayOutputStream, v: Long) {
        val groups = ArrayList<Int>()
        var x = v
        do {
            groups.add((x and 0x7f).toInt())
            x = x ushr 7
        } while (x != 0L)
        for (i in groups.indices.reversed()) out.write(if (i == 0) groups[i] else groups[i] or 0x80)
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }
}

/** The PKCS#10 certificate request for the device's key (rule 11: the public key and the device id, nothing more). */
object Csr {
    private const val COMMON_NAME = "2.5.4.3"
    private const val ECDSA_WITH_SHA256 = "1.2.840.10045.4.3.2"

    fun build(cn: String, publicKey: PublicKey, privateKey: PrivateKey): ByteArray {
        val info = info(cn, publicKey.encoded)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey) // the key signs where it is kept; it is never read out
        signer.update(info)
        return Der.seq(info, Der.seq(Der.oid(ECDSA_WITH_SHA256)), Der.bits(signer.sign()))
    }

    fun info(cn: String, spki: ByteArray): ByteArray = Der.seq(
        Der.int(0),
        Der.seq(Der.set(Der.seq(Der.oid(COMMON_NAME), Der.utf8(cn)))),
        spki,
        Der.ctx(0, ByteArray(0)),
    )
}

/** The device's certificate chain (its own first, then the server's device CA) and the key behind it. */
class DeviceIdentity(val chain: Array<X509Certificate>, val key: PrivateKey) {
    /** Rule 13: [ALIAS] only, only as a client. */
    fun keyManager(): X509ExtendedKeyManager = ClientOnly(chain, key)

    /** Rule 1: no key material, no certificate text. */
    override fun toString(): String = "DeviceIdentity"

    private class ClientOnly(private val chain: Array<X509Certificate>, private val key: PrivateKey) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(ALIAS)
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String = ALIAS
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String? = null
        override fun getCertificateChain(alias: String?): Array<X509Certificate>? = if (alias == ALIAS) chain else null
        override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == ALIAS) key else null
        override fun toString(): String = "DeviceIdentity.keyManager"
    }

    companion object {
        const val ALIAS = "hypernova-device"
    }
}

/**
 * One server's device certificate, in `storage.prefs(Servers.scoped("hypernova.cert", server))`. Rule 11: only
 * public things are kept (the certificate, the CA's and the listener's fingerprint); the private key never leaves
 * [keys], which is only asked for it to sign and to hand to TLS.
 */
class DeviceCertStore(storage: Storage, private val keys: DeviceKeys, server: String = Servers.LEGACY_ID) {
    private val prefs: Prefs = storage.prefs(Servers.scoped(PREFS, server))

    /** The request for `POST /api/phones/certificate`, in base64; makes the key when there's none. */
    fun csr(deviceId: String): String {
        val (public, private) = keys.ensure()
        return Base64.getEncoder().encodeToString(Csr.build(deviceId, public, private))
    }

    /** Rule 12: both parsed before anything is stored; either failing throws and changes nothing. */
    fun install(certB64: String, caB64: String, fingerprint: String?) {
        val cert = parse(certB64)
        val ca = parse(caB64)
        val e = prefs.edit()
            .putString(CERT, Base64.getEncoder().encodeToString(cert.encoded))
            .putString(CA, Base64.getEncoder().encodeToString(ca.encoded))
        if (fingerprint == null) e.remove(FP) else e.putString(FP, fingerprint)
        e.apply()
    }

    fun clear(dropKey: Boolean = true) {
        prefs.edit().clear().apply()
        if (dropKey) {
            try {
                keys.delete()
            } catch (e: Exception) {
                // ignored: the certificate is gone either way
            }
        }
    }

    /** Rule 12: the chain and key to present, or null; never throws. */
    fun identity(): DeviceIdentity? = try {
        val certText = prefs.getString(CERT, null)
        val caText = prefs.getString(CA, null)
        if (certText == null || caText == null) {
            null
        } else {
            val cert = parse(certText)
            val ca = parse(caText)
            val key = keys.privateKey()
            val public = keys.publicKey()
            when {
                key == null -> null
                public != null && !public.encoded.contentEquals(cert.publicKey.encoded) -> null // another key's
                else -> DeviceIdentity(arrayOf(cert, ca), key)
            }
        }
    } catch (e: Exception) {
        null
    }

    /** `POST /api/phones/certificate` over whatever route [api] goes by; the answer installed. */
    suspend fun request(api: Api, deviceId: String) {
        val csr = withContext(Dispatchers.IO) { csr(deviceId) }
        val answer = api.post(PATH, JSONObject().put("certRequest", csr))
        val cert = answer.str("certificate")?.takeIf { it.isNotEmpty() } ?: throw ApiException(Problem.Server, 200, "no_cert")
        val ca = answer.str("authority")?.takeIf { it.isNotEmpty() } ?: throw ApiException(Problem.Server, 200, "no_ca")
        val fp = answer.str("certHash")?.takeIf { it.isNotEmpty() }
        try {
            install(cert, ca, fp)
        } catch (e: Exception) {
            throw ApiException(Problem.Server, 200, "bad_cert", cause = e)
        }
    }

    private companion object {
        const val PREFS = "hypernova.cert"
        const val CERT = "cert"
        const val CA = "ca"
        const val FP = "fp"
        const val PATH = "/api/phones/certificate"

        fun parse(b64: String): X509Certificate {
            val der = Base64.getMimeDecoder().decode(b64)
            if (der.isEmpty()) throw java.security.cert.CertificateException("no certificate")
            val c = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der))
            return c as? X509Certificate ?: throw java.security.cert.CertificateException("not X.509")
        }
    }
}

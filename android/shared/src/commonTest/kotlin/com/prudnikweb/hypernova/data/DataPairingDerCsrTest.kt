package com.prudnikweb.hypernova.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/** Asn1's table and examples; a request built for a fresh key, read back. */
class DataPairingDerCsrTest {
    private fun hex(b: ByteArray) = DataPairingFakes.hex(b).chunked(2).joinToString(" ")

    /** One DER element: its tag, its whole bytes and its body. A reader for the test only. */
    private class El(val tag: Int, val whole: ByteArray, val body: ByteArray) {
        fun children(): List<El> {
            val out = ArrayList<El>()
            var i = 0
            while (i < body.size) {
                val e = read(body, i)
                out += e
                i += e.whole.size
            }
            return out
        }

        companion object {
            fun read(b: ByteArray, at: Int = 0): El {
                val tag = b[at].toInt() and 0xff
                var i = at + 1
                val first = b[i++].toInt() and 0xff
                val len = if (first < 0x80) first else {
                    var n = 0
                    repeat(first and 0x7f) { n = (n shl 8) or (b[i++].toInt() and 0xff) }
                    n
                }
                return El(tag, b.copyOfRange(at, i + len), b.copyOfRange(i, i + len))
            }
        }
    }

    @Test
    fun derExamples() {
        assertEquals("06 08 2a 86 48 ce 3d 04 03 02", hex(Asn1.objectId("1.2.840.10045.4.3.2")))
        assertEquals("06 03 55 04 03", hex(Asn1.objectId("2.5.4.3")))
        assertEquals("02 01 00", hex(Asn1.integer(0)))
        assertEquals("02 01 7f", hex(Asn1.integer(127)))
        assertEquals("0c 02 68 69", hex(Asn1.chars("hi")))
        assertEquals("a0 00", hex(Asn1.tagged(0, ByteArray(0))))
        assertEquals("a3 01 05", hex(Asn1.tagged(3, byteArrayOf(5))))
        val big = Asn1.element(0x04, ByteArray(300))
        assertEquals("04 82 01 2c", hex(big.copyOfRange(0, 4)))
        assertEquals(304, big.size)
    }

    @Test
    fun derLengths() {
        assertEquals("04 7f", hex(Asn1.element(0x04, ByteArray(127)).copyOfRange(0, 2)))
        assertEquals("04 81 80", hex(Asn1.element(0x04, ByteArray(128)).copyOfRange(0, 3)))
        assertEquals("04 81 ff", hex(Asn1.element(0x04, ByteArray(255)).copyOfRange(0, 3)))
        assertEquals("04 82 01 00", hex(Asn1.element(0x04, ByteArray(256)).copyOfRange(0, 4)))
        assertEquals("04 82 ff ff", hex(Asn1.element(0x04, ByteArray(65_535)).copyOfRange(0, 4)))
        val huge = Asn1.element(0x04, ByteArray(65_536))
        assertEquals("04 83 01 00 00", hex(huge.copyOfRange(0, 5)))
        assertEquals(65_536 + 5, huge.size)
    }

    @Test
    fun derSequencesSetsAndBits() {
        assertEquals("30 05 02 01 00 0c 00", hex(Asn1.sequence(Asn1.integer(0), Asn1.chars(""))))
        assertEquals("31 03 02 01 01", hex(Asn1.set(Asn1.integer(1))))
        assertEquals("30 00", hex(Asn1.sequence()))
        assertEquals("03 03 00 ab cd", hex(Asn1.keyBlob(byteArrayOf(0xab.toByte(), 0xcd.toByte()))))
        assertEquals("0c 03 c3 a9 21", hex(Asn1.chars("é!")))
    }

    @Test
    fun derOidArcsInBase128() {
        // 2.999 → 40 × 2 + 999 = 1079 = 0x437 → 88 37; 1.3.6.1.4.1.311 → 2b 06 01 04 01 82 37
        assertEquals("06 02 88 37", hex(Asn1.objectId("2.999")))
        assertEquals("06 07 2b 06 01 04 01 82 37", hex(Asn1.objectId("1.3.6.1.4.1.311")))
        assertEquals("06 03 2a 86 48", hex(Asn1.objectId("1.2.840")))
    }

    @Test
    fun csrInfoIsTheStandardStructure() {
        val spki = DataPairingFakes.ecPair().public.encoded
        val info = SigningRequest.body("dev-7", spki)
        val expected = Asn1.sequence(
            Asn1.integer(0),
            Asn1.sequence(Asn1.set(Asn1.sequence(Asn1.objectId("2.5.4.3"), Asn1.chars("dev-7")))),
            spki,
            Asn1.tagged(0, ByteArray(0)),
        )
        assertArrayEquals(expected, info)
    }

    @Test
    fun aRequestForAFreshKeyReadsBack() {
        val pair = DataPairingFakes.ecPair()
        val der = SigningRequest.make("device-1234", pair.public, pair.private)
        val outer = El.read(der)
        assertEquals(0x30, outer.tag)
        assertEquals(der.size, outer.whole.size)
        val (info, alg, sig) = outer.children().also { assertEquals(3, it.size) }

        assertArrayEquals(SigningRequest.body("device-1234", pair.public.encoded), info.whole)
        assertEquals("30 0a 06 08 2a 86 48 ce 3d 04 03 02", hex(alg.whole))
        assertEquals(0x03, sig.tag)
        assertEquals(0, sig.body[0].toInt())

        val v = Signature.getInstance("SHA256withECDSA")
        v.initVerify(pair.public)
        v.update(info.whole)
        assertTrue("the signature verifies over the info", v.verify(sig.body.copyOfRange(1, sig.body.size)))

        val parts = info.children()
        assertEquals(4, parts.size)
        assertEquals("02 01 00", hex(parts[0].whole))
        val rdn = parts[1].children().single().children().single().children()
        assertEquals("06 03 55 04 03", hex(rdn[0].whole))
        assertEquals(0x0c, rdn[1].tag)
        assertEquals("device-1234", String(rdn[1].body, Charsets.UTF_8))
        assertArrayEquals(pair.public.encoded, parts[2].whole)
        assertEquals(pair.public, KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(parts[2].whole)))
        assertEquals("a0 00", hex(parts[3].whole))
    }

    @Test
    fun theStoresRequestIsBase64OfOneOfThese() {
        val keys = DataPairingFakes.MemKeys()
        val text = PhoneCredentialStore(DataPairingFakes.MemStorage(), keys).signingRequest("dev-1")
        assertTrue(text.matches(Regex("^[A-Za-z0-9+/]+=*$")))
        val der = java.util.Base64.getDecoder().decode(text)
        val (info, _, sig) = El.read(der).children()
        assertArrayEquals(SigningRequest.body("dev-1", keys.pair!!.public.encoded), info.whole)
        val v = Signature.getInstance("SHA256withECDSA")
        v.initVerify(keys.pair!!.public)
        v.update(info.whole)
        assertTrue(v.verify(sig.body.copyOfRange(1, sig.body.size)))
    }
}

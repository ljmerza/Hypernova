package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceLanInfoTest {
    private val fp = "0123456789abcdef".repeat(4)

    private fun parse(json: String) = LanInfo.parse(JSONObject(json))

    @Test
    fun fullObject() {
        val i = parse("""{"listenOn":47000,"ips":["192.168.1.20"," fd00::1 ",null,"",7],"certHash":"${fp.uppercase()}","hasDeviceCertificate":true}""")!!
        assertEquals(LanInfo(47000, listOf("192.168.1.20", "fd00::1", "7"), fp, true), i)
    }

    @Test
    fun nullObject() = assertNull(LanInfo.parse(null))

    @Test
    fun portForms() {
        fun port(v: String) = parse("""{"certHash":"$fp","listenOn":$v}""")!!.port
        assertEquals(47000, port("47000"))
        assertEquals(47000, port("47000.9"))
        assertEquals(47000, port("\"47000\""))
        assertEquals(47000, port("\" 47000.5 \""))
        assertEquals(1, port("1"))
        assertEquals(65535, port("65535"))
        assertEquals(65535, port("65535.99"))
        assertEquals(LanInfo.DEFAULT_PORT, port("0"))
        assertEquals(LanInfo.DEFAULT_PORT, port("0.5"))
        assertEquals(LanInfo.DEFAULT_PORT, port("-1"))
        assertEquals(LanInfo.DEFAULT_PORT, port("65536"))
        assertEquals(LanInfo.DEFAULT_PORT, port("4294967297")) // would wrap to 1 as an Int
        assertEquals(LanInfo.DEFAULT_PORT, port("1e30"))
        assertEquals(LanInfo.DEFAULT_PORT, port("null"))
        assertEquals(LanInfo.DEFAULT_PORT, port("\"abc\""))
        assertEquals(LanInfo.DEFAULT_PORT, port("\"\""))
        assertEquals(LanInfo.DEFAULT_PORT, port("\"NaN\""))
        assertEquals(LanInfo.DEFAULT_PORT, port("\"Infinity\""))
        assertEquals(LanInfo.DEFAULT_PORT, port("\"0x50\""))
        assertEquals(LanInfo.DEFAULT_PORT, port("true"))
        assertEquals(LanInfo.DEFAULT_PORT, port("[80]"))
        assertEquals(LanInfo.DEFAULT_PORT, port("{}"))
        assertEquals(LanInfo.DEFAULT_PORT, parse("""{"certHash":"$fp"}""")!!.port)
    }

    @Test
    fun addressForms() {
        fun addrs(v: String) = parse("""{"certHash":"$fp","ips":$v}""")!!.addresses
        assertEquals(emptyList<String>(), parse("""{"certHash":"$fp"}""")!!.addresses)
        assertEquals(emptyList<String>(), addrs("null"))
        assertEquals(emptyList<String>(), addrs("\"192.168.1.20\""))
        assertEquals(emptyList<String>(), addrs("{}"))
        assertEquals(emptyList<String>(), addrs("[]"))
        assertEquals(listOf("b", "a", "b"), addrs("""[" b ", null, "a", "  ", "b"]"""))
        assertEquals(listOf("1.5", "true"), addrs("""[1.5, true]"""))
        val o = JSONObject().put("certHash", fp).put("ips", JSONArray().put(JSONObject.NULL).put("x"))
        assertEquals(listOf("x"), LanInfo.parse(o)!!.addresses)
    }

    @Test
    fun deviceCertForms() {
        fun dc(v: String) = parse("""{"certHash":"$fp","hasDeviceCertificate":$v}""")!!.deviceCert
        assertTrue(dc("true"))
        assertTrue(dc("\"true\""))
        assertTrue(dc("\"TrUe\""))
        assertFalse(dc("false"))
        assertFalse(dc("\"false\""))
        assertFalse(dc("\" true\""))
        assertFalse(dc("1"))
        assertFalse(dc("null"))
        assertFalse(dc("\"yes\""))
        assertFalse(parse("""{"certHash":"$fp"}""")!!.deviceCert)
    }

    @Test
    fun fingerprintForms() {
        assertEquals(fp, parse("""{"certHash":"${fp.uppercase()}"}""")!!.fingerprint)
        assertNull(parse("""{"certHash":true}"""))
        assertNull(parse("""{"certHash":["$fp"]}"""))
        assertNull(parse("""{"certHash":"${fp.dropLast(1)}"}"""))
        assertNull(parse("""{"certHash":"${fp}0"}"""))
        assertNull(parse("""{"certHash":"${fp.dropLast(1)}z"}"""))
        assertNull(parse("""{"certHash":"${fp.dropLast(1)} "}"""))
        assertNull(parse("""{}"""))
        // A good fingerprint is enough; everything else falls back.
        assertEquals(LanInfo(LanInfo.DEFAULT_PORT, emptyList(), fp, false), parse("""{"certHash":"$fp"}"""))
    }

    @Test
    fun oldWireNamesAreNoLongerRead() {
        // Protocol 1's names: without a certHash there is nothing to pin, so nothing at all.
        assertNull(parse("""{"port":47000,"addresses":["192.168.1.20"],"fingerprint":"$fp","deviceCert":true}"""))
        // Beside a new certHash, the old port, addresses and deviceCert are ignored: every field falls back.
        assertEquals(
            LanInfo(LanInfo.DEFAULT_PORT, emptyList(), fp, false),
            parse("""{"certHash":"$fp","port":47000,"addresses":["192.168.1.20"],"deviceCert":true}"""),
        )
    }
}

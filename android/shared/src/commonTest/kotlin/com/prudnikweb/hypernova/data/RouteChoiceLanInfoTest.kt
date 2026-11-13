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
        val i = parse("""{"port":47000,"addresses":["192.168.1.20"," fd00::1 ",null,"",7],"fingerprint":"${fp.uppercase()}","deviceCert":true}""")!!
        assertEquals(LanInfo(47000, listOf("192.168.1.20", "fd00::1", "7"), fp, true), i)
    }

    @Test
    fun nullObject() = assertNull(LanInfo.parse(null))

    @Test
    fun portForms() {
        fun port(v: String) = parse("""{"fingerprint":"$fp","port":$v}""")!!.port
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
        assertEquals(LanInfo.DEFAULT_PORT, parse("""{"fingerprint":"$fp"}""")!!.port)
    }

    @Test
    fun addressForms() {
        fun addrs(v: String) = parse("""{"fingerprint":"$fp","addresses":$v}""")!!.addresses
        assertEquals(emptyList<String>(), parse("""{"fingerprint":"$fp"}""")!!.addresses)
        assertEquals(emptyList<String>(), addrs("null"))
        assertEquals(emptyList<String>(), addrs("\"192.168.1.20\""))
        assertEquals(emptyList<String>(), addrs("{}"))
        assertEquals(emptyList<String>(), addrs("[]"))
        assertEquals(listOf("b", "a", "b"), addrs("""[" b ", null, "a", "  ", "b"]"""))
        assertEquals(listOf("1.5", "true"), addrs("""[1.5, true]"""))
        val o = JSONObject().put("fingerprint", fp).put("addresses", JSONArray().put(JSONObject.NULL).put("x"))
        assertEquals(listOf("x"), LanInfo.parse(o)!!.addresses)
    }

    @Test
    fun deviceCertForms() {
        fun dc(v: String) = parse("""{"fingerprint":"$fp","deviceCert":$v}""")!!.deviceCert
        assertTrue(dc("true"))
        assertTrue(dc("\"true\""))
        assertTrue(dc("\"TrUe\""))
        assertFalse(dc("false"))
        assertFalse(dc("\"false\""))
        assertFalse(dc("\" true\""))
        assertFalse(dc("1"))
        assertFalse(dc("null"))
        assertFalse(dc("\"yes\""))
        assertFalse(parse("""{"fingerprint":"$fp"}""")!!.deviceCert)
    }

    @Test
    fun fingerprintForms() {
        assertEquals(fp, parse("""{"fingerprint":"${fp.uppercase()}"}""")!!.fingerprint)
        assertNull(parse("""{"fingerprint":true}"""))
        assertNull(parse("""{"fingerprint":["$fp"]}"""))
        assertNull(parse("""{"fingerprint":"${fp.dropLast(1)}"}"""))
        assertNull(parse("""{"fingerprint":"${fp}0"}"""))
        assertNull(parse("""{"fingerprint":"${fp.dropLast(1)}z"}"""))
        assertNull(parse("""{"fingerprint":"${fp.dropLast(1)} "}"""))
        assertNull(parse("""{}"""))
        // A good fingerprint is enough; everything else falls back.
        assertEquals(LanInfo(LanInfo.DEFAULT_PORT, emptyList(), fp, false), parse("""{"fingerprint":"$fp"}"""))
    }
}

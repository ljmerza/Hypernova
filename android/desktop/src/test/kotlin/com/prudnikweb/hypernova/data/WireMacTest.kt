package com.prudnikweb.hypernova.data

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WireMacTest {
    private fun j(s: String) = JSONObject(s)

    @Test fun macDefaults() {
        val m = Wire.mac(JSONObject())
        assertEquals(MacInfo("", "Mac", null, null, null), m)
        assertEquals(Mac.DARWIN, m.platform)
        assertNull(m.browseOutsideProjects)
        assertEquals(emptyMap(), m.unavailable)
    }

    @Test fun macEmptyNameStays() {
        assertEquals("", Wire.mac(j("""{"name":""}""")).name)
        assertEquals("Mac", Wire.mac(j("""{"name":null}""")).name)
    }

    @Test fun macEveryField() {
        val o = j(
            """{"id":"mac-id","name":"server","daemonVersion":"0.0.0","claudeVersion":"2.1.314","projectsRoot":"/home/me/Projects",
               "app":{"versionCode":4200,"versionName":"0.42.0"},"battery":{"percent":84.5,"charging":true,"onAC":true,"minutesLeft":30},
               "files":{"browseOutsideProjects":true},"update":{"auto":true},"debug":{"on":false},"platform":"linux",
               "unavailable":{"battery":"No battery here.","x":null,"n":3}}"""
        )
        val m = Wire.mac(o)
        assertEquals("mac-id", m.id)
        assertEquals("server", m.name)
        assertEquals("0.0.0", m.daemonVersion)
        assertEquals("2.1.314", m.claudeVersion)
        assertEquals("/home/me/Projects", m.projectsRoot)
        assertEquals(4200, m.appVersionCode)
        assertEquals("0.42.0", m.appVersionName)
        assertEquals(MacBattery(85, true, true, 30), m.battery)
        assertEquals(Mac.LINUX, m.platform)
        assertEquals(true, m.browseOutsideProjects)
        assertEquals(ServerUpdate.parse(o.getJSONObject("update")), m.update)
        assertEquals(ServerDebug.parse(o.getJSONObject("debug")), m.debug)
        assertEquals(mapOf("battery" to "No battery here.", "n" to "3"), m.unavailable)
    }

    @Test fun macFilesWithoutFlag() {
        assertEquals(false, Wire.mac(j("""{"files":{}}""")).browseOutsideProjects)
        assertNull(Wire.mac(j("""{"files":true}""")).browseOutsideProjects)
    }

    @Test fun macPlatform() {
        assertEquals(Mac.LINUX, Wire.mac(j("""{"platform":"linux"}""")).platform)
        assertEquals(Mac.DARWIN, Wire.mac(j("""{"platform":"Linux"}""")).platform)
        assertEquals(Mac.DARWIN, Wire.mac(j("""{"platform":"darwin"}""")).platform)
        assertEquals(Mac.DARWIN, Wire.mac(JSONObject()).platform)
    }

    @Test fun macAppWithOnlyName() {
        val m = Wire.mac(j("""{"app":{"versionName":"1.2"}}"""))
        assertNull(m.appVersionCode)
        assertEquals("1.2", m.appVersionName)
        val n = Wire.mac(j("""{"app":null}"""))
        assertNull(n.appVersionCode)
        assertNull(n.appVersionName)
    }

    @Test fun macOpaqueMissing() {
        val m = Wire.mac(j("""{"update":"x","debug":null,"unavailable":[1]}"""))
        assertNull(m.update)
        assertNull(m.debug)
        assertEquals(emptyMap(), m.unavailable)
    }

    @Test fun withApp() {
        val base = Wire.mac(j("""{"id":"m","app":{"versionCode":1,"versionName":"0.1"}}"""))
        val withCode = Wire.withApp(base, j("""{"versionCode":7,"versionName":"0.7"}"""))
        assertEquals(base.copy(appVersionCode = 7, appVersionName = "0.7"), withCode)
        val noCode = Wire.withApp(base, j("""{"versionName":"0.7"}"""))
        assertEquals(base.copy(appVersionCode = null, appVersionName = null), noCode)
        val cleared = Wire.withApp(base, null)
        assertEquals(base.copy(appVersionCode = null, appVersionName = null), cleared)
        val codeOnly = Wire.withApp(base, j("""{"versionCode":"8"}"""))
        assertEquals(8, codeOnly.appVersionCode)
        assertNull(codeOnly.appVersionName)
    }

    @Test fun batteryMissing() {
        assertNull(Wire.battery(null))
        assertNull(Wire.battery(JSONObject()))
        assertNull(Wire.battery(j("""{"percent":null,"charging":true}""")))
        assertNull(Wire.battery(j("""{"percent":"lots"}""")))
    }

    @Test fun batteryRounding() {
        assertEquals(85, Wire.battery(j("""{"percent":84.5}"""))!!.percent)
        assertEquals(84, Wire.battery(j("""{"percent":84.49}"""))!!.percent)
        assertEquals(1, Wire.battery(j("""{"percent":0.5}"""))!!.percent)
        assertEquals(50, Wire.battery(j("""{"percent":"50"}"""))!!.percent)
    }

    @Test fun batteryClamping() {
        assertEquals(100, Wire.battery(j("""{"percent":130}"""))!!.percent)
        assertEquals(0, Wire.battery(j("""{"percent":-5}"""))!!.percent)
    }

    @Test fun batteryFlagsAndMinutes() {
        assertEquals(MacBattery(40, false, false, null), Wire.battery(j("""{"percent":40}""")))
        assertEquals(MacBattery(40, false, true, null), Wire.battery(j("""{"percent":40,"onAC":true,"minutesLeft":-1}""")))
        assertEquals(MacBattery(40, true, false, 0), Wire.battery(j("""{"percent":40,"charging":"TRUE","minutesLeft":0}""")))
    }
}

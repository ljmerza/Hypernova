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
        assertEquals("", Wire.mac(j("""{"handle":""}""")).name)
        assertEquals("Mac", Wire.mac(j("""{"handle":null}""")).name)
    }

    @Test fun macEveryField() {
        val o = j(
            """{"ref":"mac-id","handle":"server","release":"0.0.0","claudeRelease":"2.1.314","workspacesBase":"/home/me/Projects",
               "latestApk":{"build":4200,"release":"0.42.0"},"power":{"charge":84.5,"plugged":true,"onMains":true,"runtimeLeft":30},
               "browsing":{"openBeyondWorkspaces":true},"upgrade":{"automatic":true},"tracing":{"engaged":false},"os":"linux",
               "missingFeatures":{"power":"No battery here.","x":null,"n":3}}"""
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
        assertEquals(ServerUpdate.parse(o.getJSONObject("upgrade")), m.update)
        assertEquals(ServerDebug.parse(o.getJSONObject("tracing")), m.debug)
        assertEquals(mapOf("power" to "No battery here.", "n" to "3"), m.unavailable)
    }

    @Test fun macFilesWithoutFlag() {
        assertEquals(false, Wire.mac(j("""{"browsing":{}}""")).browseOutsideProjects)
        assertNull(Wire.mac(j("""{"browsing":true}""")).browseOutsideProjects)
    }

    @Test fun macPlatform() {
        assertEquals(Mac.LINUX, Wire.mac(j("""{"os":"linux"}""")).platform)
        assertEquals(Mac.DARWIN, Wire.mac(j("""{"os":"Linux"}""")).platform)
        assertEquals(Mac.DARWIN, Wire.mac(j("""{"os":"darwin"}""")).platform)
        assertEquals(Mac.DARWIN, Wire.mac(JSONObject()).platform)
    }

    @Test fun macAppWithOnlyName() {
        val m = Wire.mac(j("""{"latestApk":{"release":"1.2"}}"""))
        assertNull(m.appVersionCode)
        assertEquals("1.2", m.appVersionName)
        val n = Wire.mac(j("""{"latestApk":null}"""))
        assertNull(n.appVersionCode)
        assertNull(n.appVersionName)
    }

    @Test fun macOpaqueMissing() {
        val m = Wire.mac(j("""{"upgrade":"x","tracing":null,"missingFeatures":[1]}"""))
        assertNull(m.update)
        assertNull(m.debug)
        assertEquals(emptyMap(), m.unavailable)
    }

    @Test fun withApp() {
        val base = Wire.mac(j("""{"ref":"m","latestApk":{"build":1,"release":"0.1"}}"""))
        val withCode = Wire.withApp(base, j("""{"build":7,"release":"0.7"}"""))
        assertEquals(base.copy(appVersionCode = 7, appVersionName = "0.7"), withCode)
        val noCode = Wire.withApp(base, j("""{"release":"0.7"}"""))
        assertEquals(base.copy(appVersionCode = null, appVersionName = null), noCode)
        val cleared = Wire.withApp(base, null)
        assertEquals(base.copy(appVersionCode = null, appVersionName = null), cleared)
        val codeOnly = Wire.withApp(base, j("""{"build":"8"}"""))
        assertEquals(8, codeOnly.appVersionCode)
        assertNull(codeOnly.appVersionName)
    }

    @Test fun batteryMissing() {
        assertNull(Wire.battery(null))
        assertNull(Wire.battery(JSONObject()))
        assertNull(Wire.battery(j("""{"charge":null,"plugged":true}""")))
        assertNull(Wire.battery(j("""{"charge":"lots"}""")))
    }

    @Test fun batteryRounding() {
        assertEquals(85, Wire.battery(j("""{"charge":84.5}"""))!!.percent)
        assertEquals(84, Wire.battery(j("""{"charge":84.49}"""))!!.percent)
        assertEquals(1, Wire.battery(j("""{"charge":0.5}"""))!!.percent)
        assertEquals(50, Wire.battery(j("""{"charge":"50"}"""))!!.percent)
    }

    @Test fun batteryClamping() {
        assertEquals(100, Wire.battery(j("""{"charge":130}"""))!!.percent)
        assertEquals(0, Wire.battery(j("""{"charge":-5}"""))!!.percent)
    }

    @Test fun batteryFlagsAndMinutes() {
        assertEquals(MacBattery(40, false, false, null), Wire.battery(j("""{"charge":40}""")))
        assertEquals(MacBattery(40, false, true, null), Wire.battery(j("""{"charge":40,"onMains":true,"runtimeLeft":-1}""")))
        assertEquals(MacBattery(40, true, false, 0), Wire.battery(j("""{"charge":40,"plugged":"TRUE","runtimeLeft":0}""")))
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun oldNamesNoLongerRead() {
        val old = j(
            """{"id":"mac-id","name":"server","daemonVersion":"0.0.0","claudeVersion":"2.1.314","projectsRoot":"/home/me/Projects",
               "app":{"versionCode":4200,"versionName":"0.42.0"},"battery":{"percent":84.5,"charging":true,"onAC":true,"minutesLeft":30},
               "files":{"browseOutsideProjects":true},"update":{"auto":true},"debug":{"on":false},"platform":"linux",
               "unavailable":{"battery":"No battery here."}}"""
        )
        assertEquals(Wire.mac(JSONObject()), Wire.mac(old))
        // Old names inside the new containers aren't read either.
        val inner = Wire.mac(j("""{"latestApk":{"versionCode":7,"versionName":"0.7"},"power":{"percent":50},"browsing":{"browseOutsideProjects":true}}"""))
        assertNull(inner.appVersionCode)
        assertNull(inner.appVersionName)
        assertNull(inner.battery)
        assertEquals(false, inner.browseOutsideProjects)
        assertEquals(Wire.mac(j("""{"ref":"m"}""")), Wire.withApp(Wire.mac(j("""{"ref":"m"}""")), j("""{"versionCode":7,"versionName":"0.7"}""")))
    }
}

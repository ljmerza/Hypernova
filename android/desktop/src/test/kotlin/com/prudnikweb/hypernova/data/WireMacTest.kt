package com.prudnikweb.hypernova.data

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WireMacTest {
    private fun j(s: String) = JSONObject(s)

    @Test fun macDefaults() {
        val m = Decode.computer(JSONObject())
        assertEquals(ComputerFacts("", "Mac", null, null, null), m)
        assertEquals(Computer.DARWIN, m.os)
        assertNull(m.browseOutsideWorkspaces)
        assertEquals(emptyMap(), m.missingFeatures)
    }

    @Test fun macEmptyNameStays() {
        assertEquals("", Decode.computer(j("""{"handle":""}""")).name)
        assertEquals("Mac", Decode.computer(j("""{"handle":null}""")).name)
    }

    @Test fun macEveryField() {
        val o = j(
            """{"ref":"mac-id","handle":"server","release":"0.0.0","claudeRelease":"2.1.314","workspacesBase":"/home/me/Projects",
               "latestApk":{"build":4200,"release":"0.42.0"},"power":{"charge":84.5,"plugged":true,"onMains":true,"runtimeLeft":30},
               "browsing":{"openBeyondWorkspaces":true},"upgrade":{"automatic":true},"tracing":{"engaged":false},"os":"linux",
               "missingFeatures":{"power":"No battery here.","x":null,"n":3}}"""
        )
        val m = Decode.computer(o)
        assertEquals("mac-id", m.ref)
        assertEquals("server", m.name)
        assertEquals("0.0.0", m.release)
        assertEquals("2.1.314", m.claudeRelease)
        assertEquals("/home/me/Projects", m.workspacesBase)
        assertEquals(4200, m.appBuild)
        assertEquals("0.42.0", m.appRelease)
        assertEquals(Power(85, true, true, 30), m.power)
        assertEquals(Computer.LINUX, m.os)
        assertEquals(true, m.browseOutsideWorkspaces)
        assertEquals(ServerUpdate.parse(o.getJSONObject("upgrade")), m.update)
        assertEquals(ServerDebug.parse(o.getJSONObject("tracing")), m.debug)
        assertEquals(mapOf("power" to "No battery here.", "n" to "3"), m.missingFeatures)
    }

    @Test fun macFilesWithoutFlag() {
        assertEquals(false, Decode.computer(j("""{"browsing":{}}""")).browseOutsideWorkspaces)
        assertNull(Decode.computer(j("""{"browsing":true}""")).browseOutsideWorkspaces)
    }

    @Test fun macPlatform() {
        assertEquals(Computer.LINUX, Decode.computer(j("""{"os":"linux"}""")).os)
        assertEquals(Computer.DARWIN, Decode.computer(j("""{"os":"Linux"}""")).os)
        assertEquals(Computer.DARWIN, Decode.computer(j("""{"os":"darwin"}""")).os)
        assertEquals(Computer.DARWIN, Decode.computer(JSONObject()).os)
    }

    @Test fun macAppWithOnlyName() {
        val m = Decode.computer(j("""{"latestApk":{"release":"1.2"}}"""))
        assertNull(m.appBuild)
        assertEquals("1.2", m.appRelease)
        val n = Decode.computer(j("""{"latestApk":null}"""))
        assertNull(n.appBuild)
        assertNull(n.appRelease)
    }

    @Test fun macOpaqueMissing() {
        val m = Decode.computer(j("""{"upgrade":"x","tracing":null,"missingFeatures":[1]}"""))
        assertNull(m.update)
        assertNull(m.debug)
        assertEquals(emptyMap(), m.missingFeatures)
    }

    @Test fun withApp() {
        val base = Decode.computer(j("""{"ref":"m","latestApk":{"build":1,"release":"0.1"}}"""))
        val withCode = Decode.withApp(base, j("""{"build":7,"release":"0.7"}"""))
        assertEquals(base.copy(appBuild = 7, appRelease = "0.7"), withCode)
        val noCode = Decode.withApp(base, j("""{"release":"0.7"}"""))
        assertEquals(base.copy(appBuild = null, appRelease = null), noCode)
        val cleared = Decode.withApp(base, null)
        assertEquals(base.copy(appBuild = null, appRelease = null), cleared)
        val codeOnly = Decode.withApp(base, j("""{"build":"8"}"""))
        assertEquals(8, codeOnly.appBuild)
        assertNull(codeOnly.appRelease)
    }

    @Test fun batteryMissing() {
        assertNull(Decode.power(null))
        assertNull(Decode.power(JSONObject()))
        assertNull(Decode.power(j("""{"charge":null,"plugged":true}""")))
        assertNull(Decode.power(j("""{"charge":"lots"}""")))
    }

    @Test fun batteryRounding() {
        assertEquals(85, Decode.power(j("""{"charge":84.5}"""))!!.charge)
        assertEquals(84, Decode.power(j("""{"charge":84.49}"""))!!.charge)
        assertEquals(1, Decode.power(j("""{"charge":0.5}"""))!!.charge)
        assertEquals(50, Decode.power(j("""{"charge":"50"}"""))!!.charge)
    }

    @Test fun batteryClamping() {
        assertEquals(100, Decode.power(j("""{"charge":130}"""))!!.charge)
        assertEquals(0, Decode.power(j("""{"charge":-5}"""))!!.charge)
    }

    @Test fun batteryFlagsAndMinutes() {
        assertEquals(Power(40, false, false, null), Decode.power(j("""{"charge":40}""")))
        assertEquals(Power(40, false, true, null), Decode.power(j("""{"charge":40,"onMains":true,"runtimeLeft":-1}""")))
        assertEquals(Power(40, true, false, 0), Decode.power(j("""{"charge":40,"plugged":"TRUE","runtimeLeft":0}""")))
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun oldNamesNoLongerRead() {
        val old = j(
            """{"id":"mac-id","name":"server","daemonVersion":"0.0.0","claudeVersion":"2.1.314","projectsRoot":"/home/me/Projects",
               "app":{"versionCode":4200,"versionName":"0.42.0"},"battery":{"percent":84.5,"charging":true,"onAC":true,"minutesLeft":30},
               "files":{"browseOutsideProjects":true},"update":{"auto":true},"debug":{"on":false},"platform":"linux",
               "unavailable":{"battery":"No battery here."}}"""
        )
        assertEquals(Decode.computer(JSONObject()), Decode.computer(old))
        // Old names inside the new containers aren't read either.
        val inner = Decode.computer(j("""{"latestApk":{"versionCode":7,"versionName":"0.7"},"power":{"percent":50},"browsing":{"browseOutsideProjects":true}}"""))
        assertNull(inner.appBuild)
        assertNull(inner.appRelease)
        assertNull(inner.power)
        assertEquals(false, inner.browseOutsideWorkspaces)
        assertEquals(Decode.computer(j("""{"ref":"m"}""")), Decode.withApp(Decode.computer(j("""{"ref":"m"}""")), j("""{"versionCode":7,"versionName":"0.7"}""")))
    }
}

package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The server updating itself, as the app reads it (data/ServerUpdate.kt; docs/PROTOCOL.md, "The server's own update"). */
class ServerUpdateTest {
    @Test fun aDaemonTooOldToSayHasNoSwitch() {
        assertNull(ServerUpdate.parse(null))
        assertNull(ServerUpdate.parse(JSONObject()))
    }

    @Test fun offUnlessTheServerSaysOn() {
        val u = ServerUpdate.parse(JSONObject("""{"automatic":false,"present":true,"cause":null,"condition":"resting","aim":null,"previous":null}"""))!!
        assertFalse(u.auto)
        assertTrue(u.available)
        assertNull(u.reason)
        assertEquals(ServerUpdate.IDLE, u.state)
        assertNull(u.last)
    }

    @Test fun notAvailableHereSaysWhy() {
        val u = ServerUpdate.parse(JSONObject("""{"automatic":true,"present":false,"cause":"Installed from a checkout.","condition":"resting"}"""))!!
        assertTrue(u.auto)
        assertFalse(u.available)
        assertEquals("Installed from a checkout.", u.reason)
    }

    @Test fun waitingAndInstallingCarryTheirTag_anUnknownStateIsIdle() {
        assertEquals("v0.9.0", ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"queued_up","aim":"v0.9.0"}"""))!!.target)
        assertEquals(ServerUpdate.INSTALLING, ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"setting_up","aim":"v0.9.0"}"""))!!.state)
        val odd = ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"exploding","aim":"v0.9.0"}"""))!!
        assertEquals(ServerUpdate.IDLE, odd.state)
        assertNull(odd.target)
    }

    @Test fun theLastUpdate() {
        val u = ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"resting","previous":{"startPoint":"0.8.0","toward":"0.9.0","moment":1800000000000}}"""))!!
        assertEquals(ServerUpdate.Last("0.8.0", "0.9.0", 1800000000000L), u.last)
        assertNull(ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"previous":{"startPoint":"","toward":"0.9.0"}}"""))!!.last)
    }

    @Test fun aFailureSaysWhatAndWhatNext_anOlderDaemonSaysNothing() {
        val u = ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"resting","failure":{"marker":"v0.9.0","because":"it broke","moment":5,"remedy":9}}"""))!!
        assertEquals(ServerUpdate.Failure("v0.9.0", "it broke", 5L, 9L), u.failure)
        assertEquals("0.9.0", u.failure!!.version)
        val final = ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"resting","failure":{"marker":"v0.9.0","because":null,"moment":null,"remedy":null}}"""))!!
        assertNull(final.failure!!.next)
        assertNull(final.failure!!.why)
        assertNull(ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"resting"}"""))!!.failure)
        assertNull(ServerUpdate.parse(JSONObject("""{"automatic":true,"present":true,"condition":"resting","failure":{"marker":""}}"""))!!.failure)
    }

    @Test fun aVersionChangeIsALogLine() {
        assertEquals("the server updated: 0.8.0 → 0.9.0", ServerUpdate.versionChange("0.8.0", "0.9.0"))
        assertNull(ServerUpdate.versionChange("0.9.0", "0.9.0"))
        assertNull(ServerUpdate.versionChange(null, "0.9.0"))
    }

    @Test fun theSnapshotCarriesIt() {
        val mac = Decode.computer(JSONObject("""{"ref":"m","handle":"vega","upgrade":{"automatic":true,"present":true,"condition":"resting"}}"""))
        assertTrue(mac.update!!.auto)
        assertNull(Decode.computer(JSONObject("""{"ref":"m","handle":"vega"}""")).update)
    }
}

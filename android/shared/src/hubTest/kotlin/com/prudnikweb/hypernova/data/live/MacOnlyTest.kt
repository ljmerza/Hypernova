package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Mac-only features (docs/PROTOCOL.md, "Mac-only features") as the hub has them: a Mac's battery
 * from its message, the route that opens a terminal window, and a Linux server's refusal with its
 * sentence. Every message and answer is its contract fixture (protocol/fixtures/), which the
 * daemon's own code made.
 */
@RunWith(RigRunner::class)
class MacOnlyTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    private fun fx(name: String) = JSONObject(javaClass.classLoader!!.getResource("fixtures/$name.json")!!.readText())

    private fun mac(platform: String = Computer.DARWIN, unavailable: JSONObject? = null) {
        daemon.snapshot = snapshot(platform = platform, sessions = listOf(session("s1"))) {
            if (unavailable != null) getJSONObject("computer").put("missingFeatures", unavailable)
        }
        rig.connect()
    }

    @Test fun aMacsBatteryComesFromItsMessage() {
        mac()
        assertNull(rig.hub.computer.power)
        rig.push(fx("ws-battery")) { rig.hub.computer.power != null }
        val b = rig.hub.computer.power!!
        assertEquals(84, b.charge)
        assertFalse(b.plugged)
        assertFalse(b.onMains)
        assertEquals(312, b.runtimeLeft)
    }

    @Test fun openOnTheMacSaysWhichAppAndWhetherItWasOpenAlready() {
        mac()
        daemon.ok("POST", "/api/chats/s1/show-window", JSONObject().put("program", "iTerm").put("beforehand", true))
        assertEquals("iTerm" to true, rig.call { rig.hub.openOnComputer("s1") }.getOrThrow())
        daemon.ok("POST", "/api/chats/s1/show-window", JSONObject())
        assertEquals("Terminal" to false, rig.call { rig.hub.openOnComputer("s1") }.getOrThrow())
        assertEquals(2, daemon.count("POST", "/api/chats/s1/show-window"))
    }

    @Test fun aLinuxServerLacksThemAndSaysWhyWhenAskedAnyway() {
        val lacks = JSONObject()
            .put(Computer.FEATURE_RAISE_WINDOW, fx("rest-session-open-unavailable").getJSONObject("refusal").getString("sentence"))
        mac(Computer.LINUX, lacks)
        val m = rig.hub.computer
        assertFalse(m.onDarwin)
        assertFalse(m.offers(Computer.FEATURE_RAISE_WINDOW))
        assertEquals(lacks.getString(Computer.FEATURE_RAISE_WINDOW), m.missingFeatures[Computer.FEATURE_RAISE_WINDOW])

        // Asked anyway (an older app's way): the server's own sentence, nothing unpaired.
        daemon.on("POST", "/api/chats/s1/show-window") { json(501, fx("rest-session-open-unavailable")) }
        val open = rig.call { rig.hub.openOnComputer("s1") }
        assertEquals(lacks.getString(Computer.FEATURE_RAISE_WINDOW), open.exceptionOrNull()?.message)
        assertEquals(com.prudnikweb.hypernova.data.ReachState.Open, rig.hub.reach.condition)
    }

    @Test fun aMacHasEveryFeature() {
        mac(Computer.DARWIN, JSONObject())
        assertTrue(rig.hub.computer.onDarwin)
        assertTrue(rig.hub.computer.offers(Computer.FEATURE_RAISE_WINDOW))
    }
}

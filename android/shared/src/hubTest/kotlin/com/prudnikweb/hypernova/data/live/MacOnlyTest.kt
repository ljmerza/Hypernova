package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.Mac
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

    private fun mac(platform: String = Mac.DARWIN, unavailable: JSONObject? = null) {
        daemon.snapshot = snapshot(platform = platform, sessions = listOf(session("s1"))) {
            if (unavailable != null) getJSONObject("computer").put("missingFeatures", unavailable)
        }
        rig.connect()
    }

    @Test fun aMacsBatteryComesFromItsMessage() {
        mac()
        assertNull(rig.hub.mac.battery)
        rig.push(fx("ws-battery")) { rig.hub.mac.battery != null }
        val b = rig.hub.mac.battery!!
        assertEquals(84, b.percent)
        assertFalse(b.charging)
        assertFalse(b.onAC)
        assertEquals(312, b.minutesLeft)
    }

    @Test fun openOnTheMacSaysWhichAppAndWhetherItWasOpenAlready() {
        mac()
        daemon.ok("POST", "/api/chats/s1/show-window", JSONObject().put("latestApk", "iTerm").put("beforehand", true))
        assertEquals("iTerm" to true, rig.call { rig.hub.openOnMac("s1") }.getOrThrow())
        daemon.ok("POST", "/api/chats/s1/show-window", JSONObject())
        assertEquals("Terminal" to false, rig.call { rig.hub.openOnMac("s1") }.getOrThrow())
        assertEquals(2, daemon.count("POST", "/api/chats/s1/show-window"))
    }

    @Test fun aLinuxServerLacksThemAndSaysWhyWhenAskedAnyway() {
        val lacks = JSONObject()
            .put(Mac.FEATURE_OPEN_WINDOW, fx("rest-session-open-unavailable").getJSONObject("refusal").getString("sentence"))
        mac(Mac.LINUX, lacks)
        val m = rig.hub.mac
        assertFalse(m.isMac)
        assertFalse(m.has(Mac.FEATURE_OPEN_WINDOW))
        assertEquals(lacks.getString(Mac.FEATURE_OPEN_WINDOW), m.unavailable[Mac.FEATURE_OPEN_WINDOW])

        // Asked anyway (an older app's way): the server's own sentence, nothing unpaired.
        daemon.on("POST", "/api/chats/s1/show-window") { json(501, fx("rest-session-open-unavailable")) }
        val open = rig.call { rig.hub.openOnMac("s1") }
        assertEquals(lacks.getString(Mac.FEATURE_OPEN_WINDOW), open.exceptionOrNull()?.message)
        assertEquals(com.prudnikweb.hypernova.data.LinkState.Connected, rig.hub.link.state)
    }

    @Test fun aMacHasEveryFeature() {
        mac(Mac.DARWIN, JSONObject())
        assertTrue(rig.hub.mac.isMac)
        assertTrue(rig.hub.mac.has(Mac.FEATURE_OPEN_WINDOW))
    }
}

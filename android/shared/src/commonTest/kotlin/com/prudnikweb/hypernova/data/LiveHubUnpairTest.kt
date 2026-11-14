package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec "Tests", 5: a 401 on an action unpairs the link, and nothing is requested after. */
class LiveHubUnpairTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    private val refused = """{"error":{"code":"unauthorized","message":"this device was removed"}}"""

    private fun assertNothingMoreAfterUnpairing(hub: LiveHub) {
        val before = rig.server.requests.size
        val sockets = rig.server.opened.get()
        hub.retry()
        hub.foreground(true)
        hub.start()
        rig.platform.net.linkChanged?.invoke()
        rig.platform.screenWatch.onScreenOn?.invoke()
        rig.later(5 * 60_000)
        rig.idle(400)
        assertEquals("nothing is requested after unpairing", before, rig.server.requests.size)
        assertEquals(sockets, rig.server.opened.get())
        assertEquals(LinkState.Unpaired, hub.link.state)
    }

    @Test
    fun a401OnAnActionUnpairsTheLinkAndItStopsForGood() {
        rig.server.reply("POST", "/v1/sessions/s1/mode", 401, refused)
        val hub = rig.make()
        rig.connect(hub)

        val r = rig.call { hub.setMode("s1", "plan") }
        assertTrue(r.isFailure)
        assertEquals(LinkState.Unpaired, hub.link.state)
        assertEquals(Problem.Unauthorized, hub.link.problem)
        assertTrue(!hub.mac.online)
        rig.pump("the socket to go") { rig.server.gone.get() >= 1 }
        assertNothingMoreAfterUnpairing(hub)
    }

    @Test
    fun a401OnAChatRequestUnpairsTheLinkToo() {
        rig.server.reply("POST", "/v1/sessions/s1/prompt", 401, refused)
        val hub = rig.make()
        rig.connect(hub)
        val r = rig.call { hub.send("s1", "hello") }
        assertTrue(r.isFailure)
        assertEquals(LinkState.Unpaired, hub.link.state)
        assertEquals("the prompt doesn't wait to go later", 0, hub.waitingCount("s1"))
        assertNothingMoreAfterUnpairing(hub)
    }

    @Test
    fun a401OnTheSnapshotUnpairsBeforeAnySocket() {
        rig.server.reply("GET", "/v1/snapshot", 401, refused)
        val hub = rig.make()
        hub.start()
        rig.pump("unpaired") { hub.link.state == LinkState.Unpaired }
        assertEquals(0, rig.server.opened.get())
        assertNothingMoreAfterUnpairing(hub)
    }
}

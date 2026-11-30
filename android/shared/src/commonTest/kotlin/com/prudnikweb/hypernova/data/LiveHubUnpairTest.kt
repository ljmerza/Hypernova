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

    private val refused = LiveJson.refusal("not_signed", "this device was removed")

    private fun assertNothingMoreAfterUnpairing(hub: NetStation) {
        val before = rig.server.requests.size
        val sockets = rig.server.opened.get()
        hub.tryAgain()
        hub.inView(true)
        hub.start()
        rig.platform.net.linkChanged?.invoke()
        rig.platform.screenWatch.onScreenOn?.invoke()
        rig.later(5 * 60_000)
        rig.idle(400)
        assertEquals("nothing is requested after unpairing", before, rig.server.requests.size)
        assertEquals(sockets, rig.server.opened.get())
        assertEquals(ReachState.Unenrolled, hub.reach.condition)
    }

    @Test
    fun a401OnAnActionUnpairsTheLinkAndItStopsForGood() {
        rig.server.reply("POST", "/api/chats/s1/ask-mode", 401, refused)
        val hub = rig.make()
        rig.connect(hub)

        val r = rig.call { hub.changeMode("s1", "plan") }
        assertTrue(r.isFailure)
        assertEquals(ReachState.Unenrolled, hub.reach.condition)
        assertEquals(Issue.Unenrolled, hub.reach.issue)
        assertTrue(!hub.computer.reachable)
        rig.pump("the socket to go") { rig.server.gone.get() >= 1 }
        assertNothingMoreAfterUnpairing(hub)
    }

    @Test
    fun a401OnAChatRequestUnpairsTheLinkToo() {
        rig.server.reply("POST", "/api/chats/s1/say", 401, refused)
        val hub = rig.make()
        rig.connect(hub)
        val r = rig.call { hub.deliver("s1", "hello") }
        assertTrue(r.isFailure)
        assertEquals(ReachState.Unenrolled, hub.reach.condition)
        assertEquals("the prompt doesn't wait to go later", 0, hub.pendingCount("s1"))
        assertNothingMoreAfterUnpairing(hub)
    }

    @Test
    fun a401OnTheSnapshotUnpairsBeforeAnySocket() {
        rig.server.reply("GET", "/api/overview", 401, refused)
        val hub = rig.make()
        hub.start()
        rig.pump("unpaired") { hub.reach.condition == ReachState.Unenrolled }
        assertEquals(0, rig.server.opened.get())
        assertNothingMoreAfterUnpairing(hub)
    }
}

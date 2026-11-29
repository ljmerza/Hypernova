package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec "Tests", 4: prompts typed while the link is down wait on the device and go when the socket opens. */
class LiveHubOfflinePromptsTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    private fun prompts() = rig.server.requests.filter { it.method == "POST" && it.route.endsWith("/say") }

    @Test
    fun promptsTypedBeforeTheLinkIsUpWaitThenGoInOrderWhenTheSocketOpens() {
        val hub = rig.make()
        assertEquals(Result.success("s1"), rig.call { hub.deliver("s1", "first for s1") })
        assertEquals(Result.success("s1"), rig.call { hub.deliver("s1", "  second for s1  ") })
        assertEquals(Result.success("s2"), rig.call { hub.deliver("s2", "one for s2") })

        assertEquals(2, hub.pendingCount("s1"))
        assertEquals(1, hub.pendingCount("s2"))
        val waiting = hub.pending("s1")
        assertEquals(listOf("first for s1", "second for s1"), waiting.map { it.content })
        assertTrue(waiting.all { it.delivery == Delivery.AwaitingComputer && it.pendingId != null })
        assertEquals("the transcript draws them", waiting.map { it.rowId }, hub.posts("s1").map { it.rowId })
        assertTrue(rig.server.requests.isEmpty())

        rig.connect(hub)
        rig.pump("every prompt to go") { prompts().size == 3 && hub.pendingCount("s1") == 0 && hub.pendingCount("s2") == 0 }

        val sent = prompts()
        val s1 = sent.filter { it.route == "/api/chats/s1/say" }
        assertEquals(listOf("first for s1", "second for s1"), s1.map { it.json.getString("content") })
        assertEquals("each goes under its waiting id", waiting.map { it.pendingId }, s1.map { it.json.getString("sendRef") })
        assertTrue(sent.all { it.json.optBoolean("park") && !it.json.has("overwrite") })
        assertEquals("one for s2", sent.single { it.route == "/api/chats/s2/say" }.json.getString("content"))
        val ws = rig.server.requests.indexOfFirst { it.route == "/api/live" }
        assertTrue("only once the socket opened", rig.server.requests.indexOf(sent.first()) > ws)
        assertTrue(hub.pending("s1").isEmpty())
    }

    @Test
    fun aPromptTypedWhileConnectedGoesAtOnce() {
        val hub = rig.make()
        rig.connect(hub)
        assertEquals(Result.success("s1"), rig.call { hub.deliver("s1", "right now") })
        assertEquals(0, hub.pendingCount("s1"))
        assertEquals("right now", prompts().single().json.getString("content"))
    }

    @Test
    fun aPromptTypedWhileTheLinkIsPausedWaitsForTheNextSocket() {
        val hub = rig.make()
        rig.connect(hub)
        hub.pause()
        rig.pump("the pause") { hub.reach.condition == ReachState.Cut }
        rig.call { hub.deliver("s2", "while away") }
        assertEquals(1, hub.pendingCount("s2"))
        rig.idle(200)
        assertTrue(prompts().isEmpty())

        hub.inView(true)
        rig.pump("the prompt to go") { prompts().size == 1 && hub.pendingCount("s2") == 0 }
        assertEquals(2, rig.server.opened.get())
        assertEquals("while away", prompts().single().json.getString("content"))
    }

    @Test
    fun aWaitingPromptCanBeChangedOrRemovedBeforeItGoes() {
        val hub = rig.make()
        rig.call { hub.deliver("s1", "draft") }
        rig.call { hub.deliver("s2", "never mind") }
        val one = hub.pending("s1").single().pendingId!!
        val two = hub.pending("s2").single().pendingId!!
        assertTrue(hub.editPending(one, "draft, edited"))
        hub.removePending(two)
        assertEquals(0, hub.pendingCount("s2"))

        rig.connect(hub)
        rig.pump("the edited prompt") { prompts().size == 1 && hub.pendingCount("s1") == 0 }
        rig.idle(200)
        assertEquals(listOf("draft, edited"), prompts().map { it.json.getString("content") })
    }
}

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

    private fun prompts() = rig.server.requests.filter { it.method == "POST" && it.route.endsWith("/prompt") }

    @Test
    fun promptsTypedBeforeTheLinkIsUpWaitThenGoInOrderWhenTheSocketOpens() {
        val hub = rig.make()
        assertEquals(Result.success("s1"), rig.call { hub.send("s1", "first for s1") })
        assertEquals(Result.success("s1"), rig.call { hub.send("s1", "  second for s1  ") })
        assertEquals(Result.success("s2"), rig.call { hub.send("s2", "one for s2") })

        assertEquals(2, hub.waitingCount("s1"))
        assertEquals(1, hub.waitingCount("s2"))
        val waiting = hub.waiting("s1")
        assertEquals(listOf("first for s1", "second for s1"), waiting.map { it.text })
        assertTrue(waiting.all { it.status == SendStatus.WaitingMac && it.waitingId != null })
        assertEquals("the transcript draws them", waiting.map { it.key }, hub.transcript("s1").map { it.key })
        assertTrue(rig.server.requests.isEmpty())

        rig.connect(hub)
        rig.pump("every prompt to go") { prompts().size == 3 && hub.waitingCount("s1") == 0 && hub.waitingCount("s2") == 0 }

        val sent = prompts()
        val s1 = sent.filter { it.route == "/v1/sessions/s1/prompt" }
        assertEquals(listOf("first for s1", "second for s1"), s1.map { it.json.getString("text") })
        assertEquals("each goes under its waiting id", waiting.map { it.waitingId }, s1.map { it.json.getString("clientId") })
        assertTrue(sent.all { it.json.optBoolean("hold") && !it.json.has("replace") })
        assertEquals("one for s2", sent.single { it.route == "/v1/sessions/s2/prompt" }.json.getString("text"))
        val ws = rig.server.requests.indexOfFirst { it.route == "/v1/ws" }
        assertTrue("only once the socket opened", rig.server.requests.indexOf(sent.first()) > ws)
        assertTrue(hub.waiting("s1").isEmpty())
    }

    @Test
    fun aPromptTypedWhileConnectedGoesAtOnce() {
        val hub = rig.make()
        rig.connect(hub)
        assertEquals(Result.success("s1"), rig.call { hub.send("s1", "right now") })
        assertEquals(0, hub.waitingCount("s1"))
        assertEquals("right now", prompts().single().json.getString("text"))
    }

    @Test
    fun aPromptTypedWhileTheLinkIsPausedWaitsForTheNextSocket() {
        val hub = rig.make()
        rig.connect(hub)
        hub.pause()
        rig.pump("the pause") { hub.link.state == LinkState.Offline }
        rig.call { hub.send("s2", "while away") }
        assertEquals(1, hub.waitingCount("s2"))
        rig.idle(200)
        assertTrue(prompts().isEmpty())

        hub.foreground(true)
        rig.pump("the prompt to go") { prompts().size == 1 && hub.waitingCount("s2") == 0 }
        assertEquals(2, rig.server.opened.get())
        assertEquals("while away", prompts().single().json.getString("text"))
    }

    @Test
    fun aWaitingPromptCanBeChangedOrRemovedBeforeItGoes() {
        val hub = rig.make()
        rig.call { hub.send("s1", "draft") }
        rig.call { hub.send("s2", "never mind") }
        val one = hub.waiting("s1").single().waitingId!!
        val two = hub.waiting("s2").single().waitingId!!
        assertTrue(hub.editWaiting(one, "draft, edited"))
        hub.removeWaiting(two)
        assertEquals(0, hub.waitingCount("s2"))

        rig.connect(hub)
        rig.pump("the edited prompt") { prompts().size == 1 && hub.waitingCount("s1") == 0 }
        rig.idle(200)
        assertEquals(listOf("draft, edited"), prompts().map { it.json.getString("text") })
    }
}

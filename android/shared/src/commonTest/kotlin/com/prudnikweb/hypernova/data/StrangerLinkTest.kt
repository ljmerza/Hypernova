package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.live.LoopbackStranger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Another program on the computer knocking on a fake server's port is not the link asking
 * (docs/DECISIONS.md, "No request after unpairing: the stray GET / (2026-11-17)"). The knock comes at a moment
 * the test chooses and is over before the test counts, so each of these fails every time if it's counted.
 */
class StrangerLinkTest : LinkHarness() {

    @Test
    fun aKnockAfterUnpairing_isNotARequestOfTheLinks() {
        val s = server()
        s.snapshot = { s.refuse(401) }
        val l = link(pairing(s.base))
        l.start()
        pump("unpaired") { l.link.condition == ReachState.Unenrolled }
        pump("the probe, the version check and the overview") { s.total == 3 }
        LoopbackStranger.knock(s.port)
        l.retry()
        l.foreground()
        net.change()
        screen.on()
        advance(30 * 60_000)
        settle(100)
        assertEquals("requests: ${s.paths}", 3, s.total)
        assertEquals(Reach(ReachState.Unenrolled, Issue.Unenrolled), l.link)
    }

    @Test
    fun aKnockBeforeStart_isNotARequestOfTheLinks() {
        val s = server()
        link(pairing(s.base))
        LoopbackStranger.knock(s.port)
        settle(100)
        assertEquals("requests: ${s.paths}", 0, s.total)
    }

    /** The other side: the app's own client asking for `/` is still counted, so the fakes can't hide a real stray. */
    @Test
    fun theAppsOwnClientAskingForTheRoot_isCounted() {
        val s = server()
        val code = runBlocking {
            withContext(Dispatchers.IO) {
                Http.plain.newCall(Request.Builder().url(s.base + "/").build()).execute().use { it.code }
            }
        }
        assertEquals(404, code)
        LoopbackStranger.knock(s.port)
        assertEquals(listOf("GET /"), s.paths.toList())
    }
}

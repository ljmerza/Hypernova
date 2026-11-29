package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.live.LoopbackStranger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hub's fake server and another program on the computer knocking on its port
 * (docs/DECISIONS.md, "No request after unpairing: the stray GET / (2026-11-17)"): the knock is not the hub's.
 * Each test plays the knock at the moment the failures showed it and counts once it's over, with no wait.
 */
class StrangerLiveHubTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    @Test
    fun aKnockAfterUnpairing_isNotARequestOfTheHubs() {
        rig.server.reply("GET", "/api/overview", 401, """{"refusal":{"cause":"not_signed","sentence":"this device was removed"}}""")
        val hub = rig.make()
        hub.start()
        rig.pump("unpaired") { hub.reach.condition == ReachState.Unenrolled }
        val before = rig.server.requests.size
        LoopbackStranger.knock(rig.server.port)
        hub.tryAgain()
        hub.inView(true)
        hub.start()
        rig.later(5 * 60_000)
        rig.idle(100)
        assertEquals("requests: ${rig.server.requests.map { "${it.method} ${it.path}" }}", before, rig.server.requests.size)
        assertEquals(ReachState.Unenrolled, hub.reach.condition)
    }

    @Test
    fun aKnockBeforeStart_isNotARequestOfTheHubs() {
        rig.make()
        LoopbackStranger.knock(rig.server.port)
        rig.idle(100)
        assertTrue("requests: ${rig.server.requests.map { "${it.method} ${it.path}" }}", rig.server.requests.isEmpty())
    }

    /** The other side: the app's own client asking for `/` is still counted, so the fake can't hide a real stray. */
    @Test
    fun theAppsOwnClientAskingForTheRoot_isCounted() {
        runBlocking {
            withContext(Dispatchers.IO) {
                Http.plain.newCall(Request.Builder().url(rig.server.baseUrl + "/").build()).execute().close()
            }
        }
        LoopbackStranger.knock(rig.server.port)
        assertEquals(listOf("GET /"), rig.server.requests.map { "${it.method} ${it.path}" })
    }
}

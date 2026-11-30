package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FakeDaemon] and another program on the computer knocking on its port
 * (docs/DECISIONS.md, "No request after unpairing: the stray GET / (2026-11-17)"): the knock is not the phone's.
 */
@RunWith(RigRunner::class)
class StrangerDaemonTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    private val port: Int get() = daemon.base.substringAfterLast(':').toInt()

    private fun asked(): List<String> = daemon.requests.map { "${it.method} ${it.path}" }

    @Test fun aKnockAfterUnpairing_isNotARequestOfThePhones() {
        daemon.unauthorized = true
        rig.hub.start()
        rig.until("unpaired") { rig.hub.reach.condition == ReachState.Unenrolled }
        LoopbackStranger.knock(port)
        assertEquals("requests: ${asked()}", emptyList<String>(), asked().filter { it == "GET /" })
    }

    @Test fun aKnockBeforeStart_isNotARequestOfThePhones() {
        rig.hub
        LoopbackStranger.knock(port)
        assertEquals(emptyList<String>(), asked())
    }

    /** The other side: the app's own client asking for `/` is still counted, so the fake can't hide a real stray. */
    @Test fun theAppsOwnClientAskingForTheRoot_isCounted() {
        runBlocking {
            withContext(Dispatchers.IO) {
                Http.plain.newCall(Request.Builder().url(daemon.base + "/").build()).execute().close()
            }
        }
        LoopbackStranger.knock(port)
        assertEquals(listOf("GET /"), asked())
    }
}

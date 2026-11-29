package com.prudnikweb.hypernova.data.live

import android.os.Looper
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.AllowanceRefresh
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Refresh usage now (data/UsageRefresh.kt, `POST /v1/usage/refresh`): opening the usage asks the
 * computer on screen for a fresh look, at most once in five minutes from this phone, and a computer
 * without the route (404) changes nothing. Through [Kernel], as the screens call it.
 */
@RunWith(RobolectricTestRunner::class)
class UsageRefreshCallTest {
    private val z2 = FakeDaemon("z2")

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    /** Lets whatever the app's scope has under way settle (a request that should not go, say). */
    private fun settle(ms: Long = 300) {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Before fun setUp() {
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
        AllowanceRefresh.reset()
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        z2.close()
        AllowanceRefresh.reset()
    }

    @Test fun nothingIsAskedWithNoComputerPaired() {
        AllowanceRefresh.request()
        settle()
        // Nothing paired is no look used up either: the first computer's ask goes.
        z2.snapshot = snapshot("z2")
        z2.on("POST", "/api/allowance/recheck") { json(200, JSONObject().put("allowance", JSONObject())) }
        Kernel.enrolled(Enrolment(z2.base, "tok-z2", "z2", "m-z2", "dev-1"))
        until("linked") { Kernel.running?.reach?.condition == ReachState.Connected }
        AllowanceRefresh.request()
        until("the look") { z2.count("POST", "/api/allowance/recheck") == 1 }
    }

    @Test fun oneLookThenNoneForFiveMinutesAndA404ChangesNothing() {
        z2.snapshot = snapshot("z2")
        z2.on("POST", "/api/allowance/recheck") { refusal(404, "nothing_there", "Unknown endpoint.") }
        Kernel.enrolled(Enrolment(z2.base, "tok-z2", "z2", "m-z2", "dev-1"))
        until("linked") { Kernel.running?.reach?.condition == ReachState.Connected }
        AllowanceRefresh.request()
        until("the look") { z2.count("POST", "/api/allowance/recheck") == 1 }
        assertEquals("Bearer tok-z2", z2.calls("POST", "/api/allowance/recheck").single().auth)
        // An older server's 404: the hub carries on linked, nothing said.
        settle()
        assertEquals(ReachState.Connected, Kernel.running?.reach?.condition)
        // Asked again at once (the sheet opened twice): no second look.
        AllowanceRefresh.request()
        AllowanceRefresh.request()
        settle()
        assertEquals(1, z2.count("POST", "/api/allowance/recheck"))
    }
}

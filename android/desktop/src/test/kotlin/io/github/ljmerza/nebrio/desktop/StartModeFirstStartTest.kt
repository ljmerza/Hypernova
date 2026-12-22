package io.github.ljmerza.nebrio.desktop

import io.github.ljmerza.nebrio.data.EngineKind
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.ChatDefaults
import io.github.ljmerza.nebrio.data.Enrolment
import io.github.ljmerza.nebrio.data.EnrolmentStore
import io.github.ljmerza.nebrio.data.Server
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

/**
 * The old phone-wide "New sessions start in", through the real [Kernel.boot], which only this test's own JVM runs first
 * (the desktop's tests fork per class). It's dropped at the
 * first start, nothing's sent anywhere, and the form opens on what the server says from the agent's own file.
 */
class StartModeFirstStartTest {
    private fun until(what: String, cond: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!cond()) {
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(5)
        }
    }

    @Test fun theOldValueIsDroppedAndTheFormFollowsTheFile() {
        val vega = FakeDaemon("vega").apply { snapshot = snapshot(name) { put("claude", JSONObject().put("present", true).put("startMode", "plan")) } }
        val storage = DesktopRig.platform.storage
        val prefs = storage.prefs("nebrio")
        try {
            EnrolmentStore(storage).servers.save(listOf(Server("vegaid", Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-vega"))), "vegaid")
            // As v0.27.0 left things: Auto on this client, and this server still owed it.
            prefs.edit().putString("newSession.startMode", "auto").putString("newSession.startModeOwed", "vegaid").apply()

            DesktopRig.main { Kernel.boot(DesktopRig.platform) }

            assertFalse("gone at the start", prefs.contains("newSession.startMode"))
            assertFalse(prefs.contains("newSession.startModeOwed"))
            until("linked") { Kernel.hub("vegaid")?.claude != null }
            Thread.sleep(300)
            assertEquals("nothing's moved or written", 0, vega.count("POST", "/api/claude-engine"))
            assertEquals("plan", ChatDefaults.startsIn(EngineKind.CLAUDE, Kernel.hub("vegaid")!!, ChatDefaults.recall(storage)))
        } finally {
            DesktopRig.main { for (s in Kernel.servers.map { it.id }) Kernel.forget(s) }
            vega.close()
        }
    }
}

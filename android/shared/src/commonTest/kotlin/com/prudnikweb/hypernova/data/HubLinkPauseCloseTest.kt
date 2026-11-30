package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class HubLinkPauseCloseTest : LinkHarness() {
    private val gate = CountDownLatch(1)

    @After
    fun openGate() = gate.countDown()

    private fun everyTrigger(l: HubLink<String>) {
        l.retry()
        net.change()
        screen.on()
        alarm.lastFire?.invoke()
        advance(10 * 60_000)
        slept += 60 * 60_000
        screen.on()
        settle(300)
    }

    @Test
    fun pause_dropsTheSocket_andNothingStartsUntilTheAppIsBack() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        l.pause()
        assertEquals(Reach(ReachState.Cut), l.link)
        assertLogHas("disconnected from the notification until the app opens")
        pump("the socket closed on the server") { s.socketsClosed.get() == 1 }
        val total = s.total
        everyTrigger(l)
        assertEquals(total, s.total)
        assertEquals(ReachState.Cut, l.link.condition)

        l.foreground()
        pump("connected again") { l.connected }
        assertTrue(logTexts().contains("the app is back: asking for the snapshot"))
    }

    @Test
    fun pause_keepsTheProblem_andAFailureInFlightChangesNothing() {
        val s = server()
        s.snapshot = { s.refuse(500) }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("offline") { l.link.condition == ReachState.Cut }
        onScreen = true
        s.snapshot = { gate.await(); s.refuse(500) }
        l.retry()
        pump("the attempt to ask") { s.count("/api/overview") == 2 }
        l.pause()
        assertEquals(Reach(ReachState.Cut, Issue.HostFault), l.link)
        gate.countDown()
        settle(300)
        assertEquals(Reach(ReachState.Cut, Issue.HostFault), l.link)
        assertEquals(1, logTexts().count { it.startsWith("failed: ") })
    }

    @Test
    fun close_stopsEverything_forGood() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val serverSide = s.ws()
        l.close()
        pump("the socket closed on the server") { s.socketsClosed.get() == 1 }
        val total = s.total
        val lines = logTexts().size
        runCatching { serverSide.send("{\"v\":\"late\"}") }
        everyTrigger(l)
        l.foreground()
        l.start()
        settle(300)
        assertEquals(total, s.total)
        assertTrue(events.messages.isEmpty())
        assertEquals(1, net.stopped.get())
        assertEquals(1, screen.stopped.get())
        assertEquals(lines, logTexts().size)
    }

    @Test
    fun close_whileTheSnapshotIsInFlight_keepsNothingOfIt() {
        val s = server()
        s.snapshot = { gate.await(); LinkFakeServer.json(LinkFakeServer.snapshotJson()) }
        val l = link(pairing(s.base))
        l.start()
        pump("the snapshot asked for") { s.count("/api/overview") == 1 }
        l.close()
        gate.countDown()
        settle(400)
        assertTrue(events.snapshots.isEmpty())
        assertEquals(0, s.count("/api/live"))
        assertEquals(ReachState.Opening, l.link.condition)
    }
}

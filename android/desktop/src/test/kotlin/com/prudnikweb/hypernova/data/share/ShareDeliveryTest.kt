package com.prudnikweb.hypernova.data.share

import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ShareDeliveryTest {
    private class Recorder : ShareDeliveryHost<String> {
        val calls = mutableListOf<String>()
        override fun attach(sessionId: String?, items: List<String>) { calls += "attach($sessionId,$items)" }
        override fun warn(tooBig: Boolean) { calls += "warn($tooBig)" }
        override fun giveBack(sessionId: String, text: String) { calls += "giveBack($sessionId,$text)" }
        override fun openSession(sessionId: String) { calls += "openSession($sessionId)" }
        override fun openApp() { calls += "openApp" }
        override fun finish() { calls += "finish" }
    }

    private fun TestScope.run(
        target: ShareTarget,
        text: String?,
        staged: ShareStaged<String>?,
        handOff: NewSessionHandOff = NewSessionHandOff(),
    ): List<String> {
        val host = Recorder()
        assertTrue(ShareDelivery<String>(handOff).deliver(this, target, text, { staged }, host))
        runCurrent()
        return host.calls
    }

    private val copied = ShareStaged(listOf("a", "b"), 0, 0)
    private val partly = ShareStaged(listOf("a"), 1, 0)
    private val partlyTooBig = ShareStaged(listOf("a"), 1, 2)
    private val noneCopied = ShareStaged(emptyList<String>(), 2, 0)
    private val noneTooBig = ShareStaged(emptyList<String>(), 0, 1)

    @Test
    fun sessionWithFilesAndText() = runTest {
        assertEquals(
            listOf("attach(s1,[a, b])", "giveBack(s1,hi)", "openSession(s1)", "finish"),
            run(ShareTarget.Session("s1"), "hi", copied),
        )
    }

    @Test
    fun sessionTextOnly() = runTest {
        assertEquals(listOf("giveBack(s1,hi)", "openSession(s1)", "finish"), run(ShareTarget.Session("s1"), "hi", null))
    }

    @Test
    fun sessionPartlyFailed() = runTest {
        assertEquals(
            listOf("attach(s1,[a])", "warn(false)", "openSession(s1)", "finish"),
            run(ShareTarget.Session("s1"), null, partly),
        )
    }

    @Test
    fun sessionWarnFlagFollowsTooBig() = runTest {
        assertEquals(
            listOf("attach(s1,[a])", "warn(true)", "giveBack(s1,t)", "openSession(s1)", "finish"),
            run(ShareTarget.Session("s1"), "t", partlyTooBig),
        )
    }

    @Test
    fun sessionNothingCopied() = runTest {
        assertEquals(listOf("warn(false)", "openSession(s1)", "finish"), run(ShareTarget.Session("s1"), "  ", noneCopied))
        assertEquals(listOf("warn(true)", "openSession(s1)", "finish"), run(ShareTarget.Session("s1"), null, noneTooBig))
    }

    @Test
    fun sessionEmptyStaged() = runTest {
        assertEquals(listOf("openSession(s1)", "finish"), run(ShareTarget.Session("s1"), "", ShareStaged(emptyList(), 0, 0)))
    }

    @Test
    fun blankTextNotGivenBack() = runTest {
        assertEquals(listOf("openSession(s)", "finish"), run(ShareTarget.Session("s"), " \n\t", null))
    }

    @Test
    fun newSessionWithFilesAndText() = runTest {
        val handOff = NewSessionHandOff()
        assertEquals(
            listOf("attach(null,[a, b])", "openApp", "finish"),
            run(ShareTarget.NewSession("/p/app"), "look", copied, handOff),
        )
        assertEquals(NewSessionLaunch("/p/app", 1), handOff.newSession)
        assertEquals("look", handOff.takeText())
    }

    @Test
    fun newSessionSheetChooses() = runTest {
        val handOff = NewSessionHandOff()
        assertEquals(listOf("openApp", "finish"), run(ShareTarget.NewSession(null), "x", null, handOff))
        assertEquals(NewSessionLaunch(null, 1), handOff.newSession)
        assertEquals("x", handOff.takeText())
    }

    @Test
    fun newSessionWithFailures() = runTest {
        val handOff = NewSessionHandOff()
        assertEquals(listOf("attach(null,[a])", "warn(true)", "openApp", "finish"), run(ShareTarget.NewSession("/q"), null, partlyTooBig, handOff))
        assertNull(handOff.takeText())
        assertEquals(listOf("warn(false)", "openApp", "finish"), run(ShareTarget.NewSession("/q"), null, noneCopied))
    }

    @Test
    fun newSessionBlankTextForgetsOldText() = runTest {
        val handOff = NewSessionHandOff()
        handOff.openNewSession(null, "stale")
        run(ShareTarget.NewSession("/q"), "  ", null, handOff)
        assertNull(handOff.takeText())
        assertEquals(NewSessionLaunch("/q", 2), handOff.newSession)
    }

    @Test
    fun handOffReachedBeforeOpenApp() = runTest {
        val handOff = NewSessionHandOff()
        var seenAtOpen: NewSessionLaunch? = null
        val host = object : ShareDeliveryHost<String> {
            override fun attach(sessionId: String?, items: List<String>) {}
            override fun warn(tooBig: Boolean) {}
            override fun giveBack(sessionId: String, text: String) {}
            override fun openSession(sessionId: String) {}
            override fun openApp() { seenAtOpen = handOff.newSession }
            override fun finish() {}
        }
        ShareDelivery<String>(handOff).deliver(this, ShareTarget.NewSession("/z"), null, { null }, host)
        runCurrent()
        assertEquals(NewSessionLaunch("/z", 1), seenAtOpen)
    }

    @Test
    fun deliveringSetBeforeReturningAndSecondRefused() = runTest {
        val delivery = ShareDelivery<String>(NewSessionHandOff())
        val gate = CompletableDeferred<ShareStaged<String>?>()
        val host = Recorder()
        assertFalse(delivery.delivering)
        assertTrue(delivery.deliver(this, ShareTarget.Session("s"), null, { gate.await() }, host))
        assertTrue(delivery.delivering)
        assertFalse(delivery.deliver(this, ShareTarget.Session("other"), "x", { null }, host))
        runCurrent()
        assertEquals(emptyList(), host.calls) // still waiting for the copies
        gate.complete(null)
        runCurrent()
        assertEquals(listOf("openSession(s)", "finish"), host.calls)
        assertTrue(delivery.delivering)
        assertFalse(delivery.deliver(this, ShareTarget.NewSession(null), null, { null }, host))
    }

    @Test
    fun deliveringIsComposeState() = runTest {
        val delivery = ShareDelivery<String>(NewSessionHandOff())
        val reads = mutableSetOf<Any>()
        val snapshot = Snapshot.takeSnapshot(readObserver = { reads += it })
        snapshot.enter { delivery.delivering }
        snapshot.dispose()
        assertTrue(reads.isNotEmpty())
    }

    @Test
    fun finishAfterStagedThrows() = runTest {
        val handOff = NewSessionHandOff()
        val host = Recorder()
        val delivery = ShareDelivery<String>(handOff)
        delivery.deliver(this, ShareTarget.NewSession("/p"), "text", { throw IllegalStateException("copy broke") }, host)
        runCurrent()
        assertEquals(listOf("finish"), host.calls)
        assertNull(handOff.newSession)

        val host2 = Recorder()
        ShareDelivery<String>(handOff).deliver(this, ShareTarget.Session("s"), "t", { throw java.io.IOException() }, host2)
        runCurrent()
        assertEquals(listOf("finish"), host2.calls)
    }
}

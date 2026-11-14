package com.prudnikweb.hypernova.data.selfupdate

import com.prudnikweb.hypernova.data.UpdateFailure
import com.prudnikweb.hypernova.data.UpdateFlow
import com.prudnikweb.hypernova.data.UpdatePolicy
import com.prudnikweb.hypernova.data.UpdateState
import com.prudnikweb.hypernova.data.selfupdate.SelfUpdateRigTest.Companion.apkBytes
import com.prudnikweb.hypernova.data.selfupdate.SelfUpdateRigTest.Companion.bodyOf
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The tables of start, resumed, dismiss and cleanUp, and deletions never racing a download. */
class SelfUpdateStepsTest {
    private val rig = SelfUpdateRigTest()

    @After
    fun tearDown() = rig.close()

    private fun slowServer(): okhttp3.mockwebserver.MockWebServer {
        val a = rig.server()
        a.enqueue(MockResponse().setBody(bodyOf(apkBytes(2_000_000))).throttleBody(16 * 1024, 50, TimeUnit.MILLISECONDS))
        rig.servers = listOf(rig.pair("a", a))
        return a
    }

    // ---- start ----

    @Test
    fun start_confirmingForTheSameVersionShowsTheHeldConfirmationAgainWithNoDownload() {
        val server = rig.downloadToConfirming()
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        assertEquals(1, c.starts)

        rig.onMain { start(rig.offer()) }
        rig.settle()
        assertEquals(2, c.starts)
        assertEquals(1, server.requestCount)
        assertEquals(1, rig.installer.specs.size)
        assertEquals(UpdateState.Confirming(101, shown = true), rig.state)
    }

    @Test
    fun start_confirmingForTheSameVersionWithNothingHeldMakesAFreshSessionFromTheFile() {
        val bytes = apkBytes(4321)
        val server = rig.downloadToConfirming(bytes = bytes)
        rig.onMain { start(rig.offer()) }
        rig.settle()
        assertEquals(1, server.requestCount)
        assertEquals(2, rig.installer.specs.size)
        assertArrayEquals(bytes, rig.installer.written[2])
        assertEquals(setOf(2), rig.installer.open)
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
    }

    @Test
    fun start_whileBusyDoesNothing() {
        val a = slowServer()
        rig.onMain { start(rig.offer(101)) }
        rig.awaitState { it is UpdateState.Downloading && it.read > 0 }
        rig.onMain { start(rig.offer(102)) }
        val s = rig.state
        assertTrue(s is UpdateState.Downloading && s.versionCode == 101)
        assertEquals(101, rig.target!!.versionCode)
        Thread.sleep(100)
        assertEquals(1, a.requestCount)
        assertEquals(1, rig.events.count { it is UpdateFlow.Event.Start })
    }

    @Test
    fun start_confirmingForAnotherVersionPutsThatOneAwayFirst() {
        rig.visible = false
        val a = rig.downloadToConfirming(rig.offer(101))
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        val newer = apkBytes(6000)
        rig.serve(a, newer)
        rig.archive = ArchiveFacts(SelfUpdateRigTest.PKG, 102)

        rig.onMain { start(rig.offer(102)) }
        rig.settle()

        val kinds = rig.events.filter { it !is UpdateFlow.Event.Progress }.map { it.toString() }
        val dismissAt = kinds.indexOf("Dismiss")
        assertTrue(dismissAt >= 0 && dismissAt < kinds.indexOf(UpdateFlow.Event.Start(102, true).toString()))
        assertEquals(UpdateState.Confirming(102, shown = false), rig.state)
        assertEquals(102, rig.target!!.versionCode)
        assertEquals(2, a.requestCount)
        assertArrayEquals(newer, rig.apk.readBytes())
        assertTrue(rig.log.indexOf("abandon 1") in 0 until rig.log.indexOf("create 2"))
        assertEquals(setOf(2), rig.installer.open)
        rig.visible = true
        rig.onMain { resumed() }
        assertEquals("the old confirmation was dropped", 0, c.starts)
    }

    @Test
    fun start_fromIdleWithoutInstallsAllowedNeedsPermissionAndFetchesNothing() {
        val a = rig.server()
        rig.servers = listOf(rig.pair("a", a))
        rig.canInstall = false
        val u = rig.offer()
        rig.onMain { start(u) }
        rig.settle()
        assertEquals(UpdateState.NeedsPermission(101), rig.state)
        assertEquals(u, rig.target)
        assertEquals(0, a.requestCount)
        assertTrue(rig.routesAsked.isEmpty())
    }

    @Test
    fun start_fromFailedTriesAgain() {
        val a = rig.server()
        a.enqueue(MockResponse().setResponseCode(500))
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        assertEquals(UpdateFailure.Network, (rig.state as UpdateState.Failed).failure)

        rig.onMain { start(rig.offer()) }
        rig.settle()
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        assertEquals(2, a.requestCount)
    }

    @Test
    fun start_setsTheTargetBeforeTheStartEvent() {
        rig.canInstall = false
        val seen = mutableListOf<Any?>()
        val u = rig.offer()
        rig.onMain {
            start(u)
            seen += target
        }
        assertEquals(listOf<Any?>(u), seen)
    }

    // ---- resumed ----

    @Test
    fun resumed_needsPermissionAndNowAllowedDownloads() {
        val a = rig.server()
        rig.serve(a)
        rig.servers = listOf(rig.pair("a", a))
        rig.canInstall = false
        rig.onMain { start(rig.offer(server = "a")) }
        rig.canInstall = true
        rig.onMain { resumed() }
        rig.settle()
        assertTrue(rig.events.contains(UpdateFlow.Event.Allowed))
        assertEquals(1, a.requestCount)
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
    }

    @Test
    fun resumed_needsPermissionStillNotAllowedDoesNothing() {
        val a = rig.server()
        rig.servers = listOf(rig.pair("a", a))
        rig.canInstall = false
        rig.onMain { start(rig.offer()) }
        rig.onMain { resumed() }
        rig.settle()
        assertEquals(UpdateState.NeedsPermission(101), rig.state)
        assertEquals(0, a.requestCount)
    }

    @Test
    fun resumed_confirmingAlreadyShownDoesNothing() {
        rig.downloadToConfirming()
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        rig.onMain { resumed() }
        assertEquals(1, c.starts)
    }

    @Test
    fun resumed_confirmingWithNothingHeldDoesNothing() {
        rig.downloadToConfirming()
        val before = rig.events.size
        rig.onMain { resumed() }
        rig.settle()
        assertEquals(before, rig.events.size)
        assertEquals(1, rig.installer.specs.size)
    }

    @Test
    fun resumed_idleDoesNothing() {
        rig.onMain { resumed() }
        assertEquals(UpdateState.Idle, rig.state)
        assertTrue(rig.events.isEmpty())
    }

    // ---- dismiss ----

    @Test
    fun dismiss_whileBusyDoesNothing() {
        slowServer()
        rig.onMain { start(rig.offer()) }
        rig.awaitState { it is UpdateState.Downloading && it.read > 0 }
        rig.onMain { dismiss() }
        assertTrue(rig.state is UpdateState.Downloading)
        assertTrue(rig.target != null)
        assertFalse(rig.events.contains(UpdateFlow.Event.Dismiss))
        assertTrue(rig.calls.none { it.isCanceled() })
    }

    @Test
    fun dismiss_failedGoesIdleAndPutsEverythingAway() {
        val a = rig.server()
        a.enqueue(MockResponse().setResponseCode(404))
        rig.servers = listOf(rig.pair("a", a))
        rig.onMain { start(rig.offer()) }
        rig.settle()
        File(rig.updateDir, "leftover").apply { parentFile.mkdirs(); writeText("x") }
        rig.installer.open += 9
        rig.onMain { dismiss() }
        rig.settle()
        assertEquals(UpdateState.Idle, rig.state)
        assertNull(rig.target)
        assertFalse(rig.updateDir.exists())
        assertTrue(rig.installer.open.isEmpty())
    }

    @Test
    fun dismiss_confirmingGoesIdleDropsTheConfirmationTheFileAndTheSessions() {
        rig.downloadToConfirming()
        rig.visible = false
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        rig.onMain { dismiss() }
        rig.settle()
        assertEquals(UpdateState.Idle, rig.state)
        assertNull(rig.target)
        assertFalse(rig.updateDir.exists())
        assertTrue(rig.installer.open.isEmpty())
        rig.visible = true
        rig.onMain { resumed() }
        assertEquals(0, c.starts)
    }

    @Test
    fun dismiss_needsPermissionGoesIdle() {
        rig.canInstall = false
        rig.onMain { start(rig.offer()) }
        rig.onMain { dismiss() }
        rig.settle()
        assertEquals(UpdateState.Idle, rig.state)
        assertNull(rig.target)
    }

    // ---- cleanUp ----

    @Test
    fun cleanUp_whileConfirmingPutsEverythingAwayAndDismisses() {
        rig.downloadToConfirming()
        rig.visible = false
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        rig.installer.open += 5
        val before = rig.events.size
        rig.onMain { cleanUp() }
        rig.settle()
        assertEquals(UpdateState.Idle, rig.state)
        assertEquals(listOf(UpdateFlow.Event.Dismiss), rig.events.drop(before))
        assertNull(rig.target)
        assertFalse(rig.updateDir.exists())
        assertTrue(rig.installer.open.isEmpty())
        rig.visible = true
        rig.onMain { resumed() }
        assertEquals("the held confirmation was dropped", 0, c.starts)
    }

    @Test
    fun cleanUp_whenIdleDeletesLeftoversAndSessions() {
        File(rig.updateDir, "Hypernova.apk").apply { parentFile.mkdirs(); writeText("old") }
        File(rig.updateDir, "Hypernova-123.part").writeText("half")
        rig.installer.open += listOf(3, 4)
        rig.onMain { cleanUp() }
        rig.settle()
        assertEquals(UpdateState.Idle, rig.state)
        assertFalse(rig.updateDir.exists())
        assertTrue(rig.installer.open.isEmpty())
    }

    @Test
    fun cleanUp_midDownloadIsIdleAtOnceAndNothingLaterChangesIt() {
        slowServer()
        rig.onMain { start(rig.offer()) }
        rig.awaitState { it is UpdateState.Downloading && it.read > 0 }
        val (stateAfter, before) = rig.onMain {
            cleanUp()
            state to rig.events.size
        }
        assertEquals("Idle before cleanUp returned", UpdateState.Idle, stateAfter)
        assertEquals(
            listOf(UpdateFlow.Event.Failed(UpdateFailure.Network), UpdateFlow.Event.Dismiss),
            rig.events.subList(before - 2, before).toList(),
        )
        assertTrue(rig.eventThreads.all { it.startsWith(SelfUpdateRigTest.MAIN_THREAD) })
        assertNull(rig.target)
        rig.settle()
        Thread.sleep(300)
        assertEquals("no event after cleanUp", before, rig.events.size)
        assertEquals(UpdateState.Idle, rig.state)
        assertTrue(rig.calls.single().isCanceled())
        assertFalse(rig.updateDir.exists())
    }

    @Test
    fun cleanUp_whileCheckingIsIdleAndTheCheckChangesNothing() {
        val a = rig.server()
        rig.serve(a, apkBytes(3000))
        rig.servers = listOf(rig.pair("a", a))
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        rig.whileReading = {
            reading.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        rig.onMain { start(rig.offer()) }
        assertTrue(reading.await(10, TimeUnit.SECONDS))
        assertEquals(UpdateState.Checking(101), rig.state)
        val before = rig.onMain {
            cleanUp()
            assertEquals(UpdateState.Idle, state)
            rig.events.size
        }
        assertEquals(
            listOf(UpdateFlow.Event.Failed(UpdateFailure.Network), UpdateFlow.Event.Dismiss),
            rig.events.subList(before - 2, before).toList(),
        )
        release.countDown()
        rig.settle()
        Thread.sleep(200)
        assertEquals("the check's verdict changed nothing", before, rig.events.size)
        assertEquals(UpdateState.Idle, rig.state)
        assertFalse(rig.updateDir.exists())
        assertTrue("no session after the cancelled check", rig.installer.specs.isEmpty())
        assertNull(rig.target)
    }

    @Test
    fun cleanUp_midDownloadThenStartDownloadsAgain() {
        val a = slowServer()
        val bytes = apkBytes(5000)
        rig.serve(a, bytes)
        rig.onMain { start(rig.offer()) }
        rig.awaitState { it is UpdateState.Downloading && it.read > 0 }
        rig.onMain {
            cleanUp()
            start(rig.offer())
        }
        assertTrue(rig.state.let { it is UpdateState.Downloading || it is UpdateState.Checking || it is UpdateState.Confirming })
        rig.settle()
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        assertEquals(2, a.requestCount)
        assertArrayEquals(bytes, rig.apk.readBytes())
        assertEquals(rig.offer(), rig.target)
    }

    @Test
    fun cleanUp_whenFailedOrNeedingPermissionDismisses() {
        rig.canInstall = false
        rig.onMain { start(rig.offer()) }
        assertEquals(UpdateState.NeedsPermission(101), rig.state)
        rig.onMain { cleanUp() }
        assertEquals(UpdateState.Idle, rig.state)
        assertEquals(UpdateFlow.Event.Dismiss, rig.events.last())

        rig.canInstall = true
        rig.servers = emptyList()
        rig.onMain { start(rig.offer()) }
        assertTrue(rig.state is UpdateState.Failed)
        rig.onMain { cleanUp() }
        rig.settle()
        assertEquals(UpdateState.Idle, rig.state)
    }

    // ---- Deleting never races a download ----

    @Test
    fun deletingNeverRacesADownload_aSlowDeletionAskedForJustBeforeNeverRemovesTheNewFile() {
        val a = rig.server()
        val bytes = apkBytes(3000)
        rig.serve(a, bytes)
        rig.servers = listOf(rig.pair("a", a))
        File(rig.updateDir, "Hypernova.apk").apply { parentFile.mkdirs(); writeText("stale") }
        rig.installer.open += 1
        rig.installer.nextId = 10
        rig.installer.mineDelayMs = 400 // the deletion's first step is slow

        rig.onMain {
            cleanUp()
            start(rig.offer())
        }
        rig.settle()

        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        assertArrayEquals(bytes, rig.apk.readBytes())
        assertEquals(setOf(10), rig.installer.open)
    }

    @Test
    fun deletionsRunOffTheMainThreadOneAfterAnother() {
        rig.installer.mineDelayMs = 150
        rig.installer.open += 1
        val t0 = System.nanoTime()
        rig.onMain {
            cleanUp()
            cleanUp()
            cleanUp()
        }
        val onMainMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
        assertTrue("cleanUp returned at once ($onMainMs ms)", onMainMs < 140)
        rig.settle()
        val total = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
        assertTrue("one after another ($total ms)", total >= 440)
    }
}

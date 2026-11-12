package com.prudnikweb.hypernova.data.share

import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.take
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShareHandOffTest {
    @Test
    fun startsEmpty() {
        val handOff = NewSessionHandOff()
        assertNull(handOff.newSession)
        assertNull(handOff.takeText())
    }

    @Test
    fun idsGrowFromOne() {
        val handOff = NewSessionHandOff()
        handOff.openNewSession("/p/app")
        assertEquals(NewSessionLaunch("/p/app", 1), handOff.newSession)
        handOff.openNewSession("/p/app")
        assertEquals(NewSessionLaunch("/p/app", 2), handOff.newSession)
        handOff.newSession = null
        handOff.openNewSession(null)
        assertEquals(NewSessionLaunch(null, 3), handOff.newSession)
    }

    @Test
    fun separateHandOffsCountSeparately() {
        val a = NewSessionHandOff()
        val b = NewSessionHandOff()
        a.openNewSession("x"); a.openNewSession("y")
        b.openNewSession("z")
        assertEquals(1, b.newSession!!.id)
        assertEquals(2, a.newSession!!.id)
    }

    @Test
    fun textKeptAndTakenOnce() {
        val handOff = NewSessionHandOff()
        handOff.openNewSession("/p", "hello")
        assertEquals("hello", handOff.takeText())
        assertNull(handOff.takeText())
    }

    @Test
    fun blankOrNullTextForgetsTheOldOne() {
        val handOff = NewSessionHandOff()
        handOff.openNewSession("/p", "first")
        handOff.openNewSession("/p", "   ")
        assertNull(handOff.takeText())
        handOff.openNewSession("/p", "second")
        handOff.openNewSession("/q")
        assertNull(handOff.takeText())
        handOff.openNewSession("/p", "")
        assertNull(handOff.takeText())
    }

    @Test
    fun newerTextReplacesOlder() {
        val handOff = NewSessionHandOff()
        handOff.openNewSession(null, "one")
        handOff.openNewSession(null, "two")
        assertEquals("two", handOff.takeText())
    }

    @Test
    fun newSessionIsSettable() {
        val handOff = NewSessionHandOff()
        handOff.newSession = NewSessionLaunch("/x", 42)
        assertEquals(NewSessionLaunch("/x", 42), handOff.newSession)
        handOff.newSession = null
        assertNull(handOff.newSession)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun newSessionIsObservableComposeState() = runTest(UnconfinedTestDispatcher()) {
        val handOff = NewSessionHandOff()
        val seen = mutableListOf<NewSessionLaunch?>()
        val job = launch { snapshotFlow { handOff.newSession }.take(3).toList(seen) }
        assertEquals(listOf<NewSessionLaunch?>(null), seen)
        handOff.openNewSession("/a")
        Snapshot.sendApplyNotifications()
        handOff.newSession = null
        Snapshot.sendApplyNotifications()
        job.join()
        assertEquals(listOf(null, NewSessionLaunch("/a", 1), null), seen)
    }

    @Test
    fun readInsideASnapshotIsTracked() {
        val handOff = NewSessionHandOff()
        val reads = mutableSetOf<Any>()
        val snapshot = Snapshot.takeSnapshot(readObserver = { reads += it })
        snapshot.enter { handOff.newSession }
        snapshot.dispose()
        assertTrue(reads.isNotEmpty())
    }

    @Test
    fun firstOfFlowIsCurrentValue() = runTest {
        val handOff = NewSessionHandOff()
        handOff.openNewSession("/b")
        assertEquals(NewSessionLaunch("/b", 1), snapshotFlow { handOff.newSession }.first())
    }
}

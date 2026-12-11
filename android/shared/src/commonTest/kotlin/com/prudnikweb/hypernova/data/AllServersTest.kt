package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "All servers" on Home (data/Servers.kt): the choice kept on the phone, when it shows, and the "All" chip's link. */
class AllServersTest {
    private class Mem : KeyValue {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class Old(var p: Enrolment?) : LegacyPairing {
        override fun load() = p
        override fun save(p: Enrolment) { this.p = p }
        override fun clear() { p = null }
    }

    private val vega = Enrolment(address = "http://10.0.2.2:47321", secret = "tok-vega", computerName = "vega", computerId = "m-vega", phoneId = "d1")
    private val atlas = Enrolment(address = "http://10.0.2.3:47321", secret = "tok-atlas", computerName = "atlas", computerId = "m-atlas", phoneId = "d2")

    @Test fun offUntilChosen() {
        assertFalse(ServerBook(Mem(), Old(null)).all)
    }

    @Test fun theChoiceSurvivesARestart() {
        val kv = Mem()
        ServerBook(kv, Old(null)).all = true
        // A new process reads the same preferences.
        assertTrue(ServerBook(kv, Old(null)).all)
        ServerBook(kv, Old(null)).all = false
        assertFalse(ServerBook(kv, Old(null)).all)
        // Off leaves nothing behind.
        assertFalse(kv.map.containsKey(ServerBook.ALL))
    }

    @Test fun theChoiceLeavesTheListAndThePickAlone() {
        val kv = Mem()
        val book = ServerBook(kv, Old(null))
        book.save(listOf(Server("0", vega), Server("b", atlas)), "b")
        book.all = true
        val (list, active) = ServerBook(kv, Old(null)).load()
        assertEquals(listOf("0", "b"), list.map { it.id })
        // The one picked last is what the other tabs show in All mode.
        assertEquals("b", active)
        assertTrue(ServerBook(kv, Old(null)).all)
    }

    @Test fun showsOnlyWithTwoOrMorePaired() {
        assertFalse(Servers.allShown(chosen = true, paired = 0))
        assertFalse(Servers.allShown(chosen = true, paired = 1))
        assertTrue(Servers.allShown(chosen = true, paired = 2))
        assertFalse(Servers.allShown(chosen = false, paired = 3))
    }

    @Test fun theChipIsTheWorstLink() {
        assertEquals(ReachState.Open, Servers.worst(listOf(ReachState.Open, ReachState.Open)))
        assertEquals(ReachState.Reopening, Servers.worst(listOf(ReachState.Open, ReachState.Reopening)))
        assertEquals(ReachState.Cut, Servers.worst(listOf(ReachState.Reopening, ReachState.Cut, ReachState.Open)))
        assertEquals(ReachState.Unenrolled, Servers.worst(listOf(ReachState.Cut, ReachState.Unenrolled)))
        assertEquals(ReachState.Opening, Servers.worst(listOf(ReachState.Open, ReachState.Opening)))
        assertEquals(ReachState.Opening, Servers.worst(emptyList()))
    }

    @Test fun countsTheOnesNotLinked() {
        assertEquals(0, Servers.notLinked(listOf(ReachState.Open, ReachState.Open)))
        assertEquals(2, Servers.notLinked(listOf(ReachState.Open, ReachState.Cut, ReachState.Opening)))
    }

    @Test fun aListIsCurrentWhileLinkedOrReconnecting() {
        assertTrue(Servers.fresh(ReachState.Open))
        assertTrue(Servers.fresh(ReachState.Reopening))
        assertFalse(Servers.fresh(ReachState.Opening))
        assertFalse(Servers.fresh(ReachState.Cut))
        assertFalse(Servers.fresh(ReachState.Unenrolled))
    }
}

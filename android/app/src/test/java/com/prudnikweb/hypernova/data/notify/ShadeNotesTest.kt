package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.Alert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeNotesTest {
    @Test fun storage() {
        assertEquals("hypernova", NoteMemory.FILE)
        assertEquals("notesShown", NoteMemory.KEY)
        assertEquals(50, NoteMemory.KEEP)
    }

    @Test fun noneNewChangesNothing() {
        assertNull(NoteMemory.add("a,b,c", listOf("b", "a")))
        assertNull(NoteMemory.add("a,b", emptyList()))
        assertNull(NoteMemory.add(null, emptyList()))
    }

    @Test fun someNewAreAddedAtTheEnd() {
        assertEquals("a,b,c,d", NoteMemory.add("a,b", listOf("b", "c", "d")))
        assertEquals("x", NoteMemory.add(null, listOf("x")))
        assertEquals("x", NoteMemory.add("", listOf("x", "x")))
    }

    @Test fun emptyPartsIgnored() {
        assertEquals("a,b,c", NoteMemory.add(",a,,b,", listOf("c")))
        assertNull(NoteMemory.add(",a,,b,", listOf("a", "")))
    }

    @Test fun theLastFiftyKept() {
        val old = (1..50).joinToString(",") { "n$it" }
        val saved = NoteMemory.add(old, listOf("new1", "new2"))!!.split(",")
        assertEquals(50, saved.size)
        assertEquals("n3", saved.first())
        assertEquals(listOf("n50", "new1", "new2"), saved.takeLast(3))
        val many = NoteMemory.add(null, (1..60).map { "m$it" })!!.split(",")
        assertEquals((11..60).map { "m$it" }, many)
    }

    @Test fun postedNote() {
        val c = (NoteCards.move(Gate(true) { true }, "b7", "k1", "Build done", "All green") as Move.Show).card
        assertEquals(Ids.note("b7", "k1"), c.id)
        assertEquals(Lane.Notes, c.lane)
        assertEquals(Tint.Live, c.hue)
        assertEquals("Build done", c.title.read())
        assertEquals("All green", c.text.read())
        assertEquals("All green", c.big.read())
        assertEquals(Sort.Status, c.sort)
        assertTrue(c.autoCancel)
        assertEquals(Alert.Sort.Later, c.kind)
        assertEquals(Opening(Door.App, null, "b7"), c.tap)
        assertTrue(c.acts.isEmpty())
        assertEquals(Opening(Door.App, null, null), (NoteCards.move(Gate(true) { true }, null, "k1", "t", "x") as Move.Show).card.tap)
    }

    @Test fun notesKeysDiffer() {
        fun card(server: String?, key: String) = (NoteCards.move(Gate(true) { true }, server, key, "t", "x") as Move.Show).card
        val a = card("b7", "k1")
        val b = card("b7", "k2")
        val c = card("c9", "k1")
        val d = card(null, "k1")
        assertEquals(4, setOf(a.id, b.id, c.id, d.id).size)
        assertEquals(4, setOf(a.tapCode, b.tapCode, c.tapCode, d.tapCode).size)
    }

    @Test fun noteSwitchAndPermission() {
        assertEquals(Move.Skip, NoteCards.move(Gate(true) { it != Alert.Sort.Later }, "b7", "k", "t", "x"))
        assertEquals(Move.Skip, NoteCards.move(Gate(false) { true }, "b7", "k", "t", "x"))
    }
}

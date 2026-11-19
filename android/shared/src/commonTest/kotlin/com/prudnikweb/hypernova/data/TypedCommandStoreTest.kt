package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** noteCommands and knownCommands. Every test uses folders of its own: the store is shared. */
class TypedCommandStoreTest {
    private fun cmd(name: String) = SlashCommand(name, "", "", emptyList(), false)

    @Test fun neverNotedIsNull() {
        assertNull(knownCommands("/srv/typed-store/never"))
    }

    @Test fun notedListIsKept() {
        val list = listOf(cmd("deploy"))
        noteCommands("/srv/typed-store/kept", list)
        assertEquals(list, knownCommands("/srv/typed-store/kept"))
        assertNull(knownCommands("/srv/typed-store/kept/"))
    }

    @Test fun replacement() {
        noteCommands("/srv/typed-store/replace", listOf(cmd("a")))
        noteCommands("/srv/typed-store/replace", listOf(cmd("b"), cmd("c")))
        assertEquals(listOf(cmd("b"), cmd("c")), knownCommands("/srv/typed-store/replace"))
        noteCommands("/srv/typed-store/replace", emptyList())
        assertEquals(emptyList<SlashCommand>(), knownCommands("/srv/typed-store/replace"))
    }

    // Notes before every read of the null / "" folder, so it doesn't depend on test order.
    @Test fun nullAndEmptyFolderAreOne() {
        noteCommands(null, listOf(cmd("first")))
        assertEquals(listOf(cmd("first")), knownCommands(""))
        assertEquals(listOf(cmd("first")), knownCommands(null))
        noteCommands("", listOf(cmd("second")))
        assertEquals(listOf(cmd("second")), knownCommands(null))
    }

    @Test fun theGivenListItselfIsKept() {
        val list = mutableListOf(cmd("a"))
        noteCommands("/srv/typed-store/same", list)
        assertSame(list, knownCommands("/srv/typed-store/same"))
        list.add(cmd("b"))
        assertSame(list, knownCommands("/srv/typed-store/same"))
    }

    @Test fun namedFolderReturnsTheVeryListNoted() {
        val list = listOf(cmd("deploy"), cmd("report"))
        noteCommands("/srv/typed-store/identity", list)
        assertSame(list, knownCommands("/srv/typed-store/identity"))
        val other = listOf(cmd("deploy"), cmd("report"))
        noteCommands("/srv/typed-store/identity", other)
        assertSame(other, knownCommands("/srv/typed-store/identity"))
    }

    // Uses the null / "" folder too, but notes before every read, so test order doesn't matter.
    @Test fun nullAndEmptyFolderReturnTheVeryListNoted() {
        val first = listOf(cmd("first"))
        noteCommands(null, first)
        assertSame(first, knownCommands(null))
        assertSame(first, knownCommands(""))
        val second = listOf(cmd("second"))
        noteCommands("", second)
        assertSame(second, knownCommands(null))
        assertSame(second, knownCommands(""))
    }

    @Test fun readInsideSnapshotReachesObserver() {
        val reads = mutableListOf<Any>()
        val result = Snapshot.observe(readObserver = { reads.add(it) }) {
            knownCommands("/srv/typed-store/observed")
        }
        assertNull(result)
        assertTrue("knownCommands was not observed", reads.isNotEmpty())

        // And a later note for that folder is reported as a change to what was read.
        val changed = mutableListOf<Any>()
        val handle = Snapshot.registerApplyObserver { set, _ -> changed.addAll(set) }
        try {
            noteCommands("/srv/typed-store/observed", listOf(cmd("x")))
            Snapshot.sendApplyNotifications()
            assertTrue("the note didn't change what was read", changed.any { it in reads })
        } finally {
            handle.dispose()
        }
        assertEquals(listOf(cmd("x")), knownCommands("/srv/typed-store/observed"))
    }

    @Test fun readOfNotedFolderReachesObserver() {
        noteCommands("/srv/typed-store/observed-2", listOf(cmd("y")))
        val reads = mutableListOf<Any>()
        val result = Snapshot.observe(readObserver = { reads.add(it) }) {
            knownCommands("/srv/typed-store/observed-2")
        }
        assertEquals(listOf(cmd("y")), result)
        assertTrue(reads.isNotEmpty())
    }
}

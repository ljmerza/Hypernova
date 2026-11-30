package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** alertShortcuts and knownShortcuts. Every test uses folders of its own: the store is shared. */
class TypedCommandStoreTest {
    private fun cmd(name: String) = Shortcut(name, "", "", emptyList(), false)

    @Test fun neverNotedIsNull() {
        assertNull(knownShortcuts("/srv/typed-store/never"))
    }

    @Test fun notedListIsKept() {
        val list = listOf(cmd("deploy"))
        alertShortcuts("/srv/typed-store/kept", list)
        assertEquals(list, knownShortcuts("/srv/typed-store/kept"))
        assertNull(knownShortcuts("/srv/typed-store/kept/"))
    }

    @Test fun replacement() {
        alertShortcuts("/srv/typed-store/replace", listOf(cmd("a")))
        alertShortcuts("/srv/typed-store/replace", listOf(cmd("b"), cmd("c")))
        assertEquals(listOf(cmd("b"), cmd("c")), knownShortcuts("/srv/typed-store/replace"))
        alertShortcuts("/srv/typed-store/replace", emptyList())
        assertEquals(emptyList<Shortcut>(), knownShortcuts("/srv/typed-store/replace"))
    }

    // Notes before every read of the null / "" folder, so it doesn't depend on test order.
    @Test fun nullAndEmptyFolderAreOne() {
        alertShortcuts(null, listOf(cmd("first")))
        assertEquals(listOf(cmd("first")), knownShortcuts(""))
        assertEquals(listOf(cmd("first")), knownShortcuts(null))
        alertShortcuts("", listOf(cmd("second")))
        assertEquals(listOf(cmd("second")), knownShortcuts(null))
    }

    @Test fun theGivenListItselfIsKept() {
        val list = mutableListOf(cmd("a"))
        alertShortcuts("/srv/typed-store/same", list)
        assertSame(list, knownShortcuts("/srv/typed-store/same"))
        list.add(cmd("b"))
        assertSame(list, knownShortcuts("/srv/typed-store/same"))
    }

    @Test fun namedFolderReturnsTheVeryListNoted() {
        val list = listOf(cmd("deploy"), cmd("report"))
        alertShortcuts("/srv/typed-store/identity", list)
        assertSame(list, knownShortcuts("/srv/typed-store/identity"))
        val other = listOf(cmd("deploy"), cmd("report"))
        alertShortcuts("/srv/typed-store/identity", other)
        assertSame(other, knownShortcuts("/srv/typed-store/identity"))
    }

    // Uses the null / "" folder too, but notes before every read, so test order doesn't matter.
    @Test fun nullAndEmptyFolderReturnTheVeryListNoted() {
        val first = listOf(cmd("first"))
        alertShortcuts(null, first)
        assertSame(first, knownShortcuts(null))
        assertSame(first, knownShortcuts(""))
        val second = listOf(cmd("second"))
        alertShortcuts("", second)
        assertSame(second, knownShortcuts(null))
        assertSame(second, knownShortcuts(""))
    }

    @Test fun readInsideSnapshotReachesObserver() {
        val reads = mutableListOf<Any>()
        val result = Snapshot.observe(readObserver = { reads.add(it) }) {
            knownShortcuts("/srv/typed-store/observed")
        }
        assertNull(result)
        assertTrue("knownCommands was not observed", reads.isNotEmpty())

        // And a later note for that folder is reported as a change to what was read.
        val changed = mutableListOf<Any>()
        val handle = Snapshot.registerApplyObserver { set, _ -> changed.addAll(set) }
        try {
            alertShortcuts("/srv/typed-store/observed", listOf(cmd("x")))
            Snapshot.sendApplyNotifications()
            assertTrue("the note didn't change what was read", changed.any { it in reads })
        } finally {
            handle.dispose()
        }
        assertEquals(listOf(cmd("x")), knownShortcuts("/srv/typed-store/observed"))
    }

    @Test fun readOfNotedFolderReachesObserver() {
        alertShortcuts("/srv/typed-store/observed-2", listOf(cmd("y")))
        val reads = mutableListOf<Any>()
        val result = Snapshot.observe(readObserver = { reads.add(it) }) {
            knownShortcuts("/srv/typed-store/observed-2")
        }
        assertEquals(listOf(cmd("y")), result)
        assertTrue(reads.isNotEmpty())
    }
}

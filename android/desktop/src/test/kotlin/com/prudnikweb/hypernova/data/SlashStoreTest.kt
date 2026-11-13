package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SlashStoreTest {
    private fun one(name: String) = listOf(SlashCommand(name, "", "", emptyList(), false))

    @Test fun nullAndEmptyAreSame() {
        // Only this test uses the null/"" folder.
        val a = one("a")
        noteCommands(null, a)
        assertSame(a, knownCommands(""))
        assertSame(a, knownCommands(null))
        val b = one("b")
        noteCommands("", b)
        assertSame(b, knownCommands(null))
    }

    @Test fun replace() {
        val first = one("first")
        val second = one("second")
        noteCommands("/slash-store/replace", first)
        assertSame(first, knownCommands("/slash-store/replace"))
        noteCommands("/slash-store/replace", second)
        assertSame(second, knownCommands("/slash-store/replace"))
        noteCommands("/slash-store/replace", emptyList())
        assertEquals(emptyList(), knownCommands("/slash-store/replace"))
    }

    @Test fun separateFolders() {
        val a = one("x")
        val b = one("y")
        noteCommands("/slash-store/sep-a", a)
        noteCommands("/slash-store/sep-b", b)
        assertSame(a, knownCommands("/slash-store/sep-a"))
        assertSame(b, knownCommands("/slash-store/sep-b"))
    }

    @Test fun neverNoted() {
        assertNull(knownCommands("/slash-store/never"))
    }

    @Test fun readIsObserved() {
        val seen = mutableListOf<Any>()
        Snapshot.observe(readObserver = { seen.add(it) }) {
            knownCommands("/slash-store/observed")
        }
        assertTrue(seen.isNotEmpty(), "read of the store was not observed")
    }

    @Test fun writeNotifiesObserverOfRead() {
        val folder = "/slash-store/notify"
        val read = mutableSetOf<Any>()
        Snapshot.observe(readObserver = { read.add(it) }) { knownCommands(folder) }
        var changed = false
        val handle = Snapshot.registerApplyObserver { changes, _ -> if (changes.any { it in read }) changed = true }
        try {
            noteCommands(folder, one("z"))
            Snapshot.sendApplyNotifications()
        } finally {
            handle.dispose()
        }
        assertTrue(changed, "noting a list did not notify a reader")
    }
}

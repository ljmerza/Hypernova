package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SlashStoreTest {
    private fun one(name: String) = listOf(Shortcut(name, "", "", emptyList(), false))

    @Test fun nullAndEmptyAreSame() {
        // Only this test uses the null/"" folder.
        val a = one("a")
        alertShortcuts(null, a)
        assertSame(a, knownShortcuts(""))
        assertSame(a, knownShortcuts(null))
        val b = one("b")
        alertShortcuts("", b)
        assertSame(b, knownShortcuts(null))
    }

    @Test fun replace() {
        val first = one("first")
        val second = one("second")
        alertShortcuts("/slash-store/replace", first)
        assertSame(first, knownShortcuts("/slash-store/replace"))
        alertShortcuts("/slash-store/replace", second)
        assertSame(second, knownShortcuts("/slash-store/replace"))
        alertShortcuts("/slash-store/replace", emptyList())
        assertEquals(emptyList(), knownShortcuts("/slash-store/replace"))
    }

    @Test fun separateFolders() {
        val a = one("x")
        val b = one("y")
        alertShortcuts("/slash-store/sep-a", a)
        alertShortcuts("/slash-store/sep-b", b)
        assertSame(a, knownShortcuts("/slash-store/sep-a"))
        assertSame(b, knownShortcuts("/slash-store/sep-b"))
    }

    @Test fun neverNoted() {
        assertNull(knownShortcuts("/slash-store/never"))
    }

    @Test fun readIsObserved() {
        val seen = mutableListOf<Any>()
        Snapshot.observe(readObserver = { seen.add(it) }) {
            knownShortcuts("/slash-store/observed")
        }
        assertTrue(seen.isNotEmpty(), "read of the store was not observed")
    }

    @Test fun writeNotifiesObserverOfRead() {
        val folder = "/slash-store/notify"
        val read = mutableSetOf<Any>()
        Snapshot.observe(readObserver = { read.add(it) }) { knownShortcuts(folder) }
        var changed = false
        val handle = Snapshot.registerApplyObserver { changes, _ -> if (changes.any { it in read }) changed = true }
        try {
            alertShortcuts(folder, one("z"))
            Snapshot.sendApplyNotifications()
        } finally {
            handle.dispose()
        }
        assertTrue(changed, "noting a list did not notify a reader")
    }
}

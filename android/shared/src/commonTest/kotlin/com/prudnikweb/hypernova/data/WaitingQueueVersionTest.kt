package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** version grows on every change and is read by of/count/orphans. */
class WaitingQueueVersionTest : WaitingQueueBaseTest() {

    private fun grows(q: Outbox, what: String, block: () -> Unit) {
        val v = q.layoutNo
        block()
        assertTrue("$what: version should grow", q.layoutNo > v)
    }

    @Test fun growsOnEveryChange() {
        val q = queue()
        assertEquals(0, q.layoutNo)
        grows(q, "add") { q.putTicked("s1", "a", listOf(file()), id = "a") }
        q.putTicked("s1", "b", id = "b")
        grows(q, "edit") { q.reword("a", "z") }
        grows(q, "startEditing") { q.startEditing("a") }
        grows(q, "stopEditing") { q.stopEditing("a") }
        grows(q, "dropFiles") { q.dropDocuments("a") }
        grows(q, "markEnded") { q.markOver("b") }
        grows(q, "moved") { q.moved("s1", "s2") }
        grows(q, "sending") { q.delivering("a") }
        grows(q, "failed") { q.broke("a") }
        q.delivering("a")
        grows(q, "sent") { q.delivered("a") }
        grows(q, "remove") { q.drop("b") }
    }

    @Test fun sendingAndFailedAreNotWritten() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        val w = store.writes
        q.delivering("a"); q.broke("a")
        assertEquals(w, store.writes)
    }

    /** Collects the state objects [block] reads. */
    private fun reads(block: () -> Unit): Set<Any> {
        val seen = HashSet<Any>()
        Snapshot.observe(readObserver = { seen.add(it) }) { block() }
        return seen
    }

    /** Whether a change made by [block] is reported to an apply observer for any of [watched]. */
    private fun notifies(watched: Set<Any>, block: () -> Unit): Boolean {
        var hit = false
        Snapshot.sendApplyNotifications()
        val handle = Snapshot.registerApplyObserver { changed, _ -> if (changed.any { it in watched }) hit = true }
        try {
            block()
            Snapshot.sendApplyNotifications()
        } finally {
            handle.dispose()
        }
        return hit
    }

    @Test fun ofCountOrphansAreObserved() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        val ofReads = reads { q.forChat("s1") }
        val countReads = reads { q.sizeFor("s1") }
        val orphanReads = reads { q.strays() }
        assertFalse(ofReads.isEmpty())
        assertEquals(ofReads, countReads)
        assertEquals(ofReads, orphanReads)
        assertTrue("add redraws", notifies(ofReads) { q.putTicked("s1", "b", id = "b") })
        assertTrue("sending redraws", notifies(ofReads) { q.delivering("a") })
        assertTrue("failed redraws", notifies(ofReads) { q.broke("a") })
        assertTrue("markEnded redraws", notifies(orphanReads) { q.markOver("a") })
        assertFalse("no change, no redraw", notifies(ofReads) { q.moved("nope", "x") })
    }

    @Test fun observerSeesNewValueInsideSnapshot() {
        val q = queue()
        val snap = Snapshot.takeSnapshot()
        try {
            q.putTicked("s1", "a", id = "a")
            snap.enter { assertEquals(0, q.layoutNo) }
            assertEquals(1, q.layoutNo)
        } finally {
            snap.dispose()
        }
    }
}

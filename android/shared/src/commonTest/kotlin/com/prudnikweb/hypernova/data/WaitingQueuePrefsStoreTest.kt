package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** PrefsOutboxStore keeps the list in Prefs under its key. */
class WaitingQueuePrefsStoreTest : WaitingQueueBaseTest() {

    @Test fun defaultKeyIsOfflineQueue() {
        val prefs = MemPrefs()
        val s = PrefsOutboxStore(prefs)
        assertNull(s.load())
        s.store("[1]")
        assertEquals(mapOf("offlineQueue" to "[1]"), prefs.all)
        assertEquals(1, prefs.applies)
        assertEquals("[1]", s.load())
    }

    @Test fun ownKey() {
        val prefs = MemPrefs()
        prefs.map["offlineQueue"] = "other"
        val s = PrefsOutboxStore(prefs, "offlineQueue:server2")
        assertNull(s.load())
        s.store("[]")
        assertEquals("[]", prefs.getString("offlineQueue:server2", null))
        assertEquals("other", prefs.getString("offlineQueue", null))
        assertEquals("[]", s.load())
    }

    @Test fun queueOverPrefsSurvivesRestart() {
        val prefs = MemPrefs()
        val q = Outbox(PrefsOutboxStore(prefs, "k"), clock)
        q.put("s1", "a", listOf(file()), id = "a")
        q.put("s2", "b", emptyList(), mode = "plan", id = "b")
        assertEquals(q.everything, Outbox(PrefsOutboxStore(prefs, "k"), clock).everything)
        assertEquals(Outbox.pack(q.everything), prefs.getString("k", null))
    }
}

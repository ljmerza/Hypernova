package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** PrefsQueueStore keeps the list in Prefs under its key. */
class WaitingQueuePrefsStoreTest : WaitingQueueBaseTest() {

    @Test fun defaultKeyIsOfflineQueue() {
        val prefs = MemPrefs()
        val s = PrefsQueueStore(prefs)
        assertNull(s.read())
        s.write("[1]")
        assertEquals(mapOf("offlineQueue" to "[1]"), prefs.all)
        assertEquals(1, prefs.applies)
        assertEquals("[1]", s.read())
    }

    @Test fun ownKey() {
        val prefs = MemPrefs()
        prefs.map["offlineQueue"] = "other"
        val s = PrefsQueueStore(prefs, "offlineQueue:server2")
        assertNull(s.read())
        s.write("[]")
        assertEquals("[]", prefs.getString("offlineQueue:server2", null))
        assertEquals("other", prefs.getString("offlineQueue", null))
        assertEquals("[]", s.read())
    }

    @Test fun queueOverPrefsSurvivesRestart() {
        val prefs = MemPrefs()
        val q = OfflineQueue(PrefsQueueStore(prefs, "k"), clock)
        q.add("s1", "a", listOf(file()), id = "a")
        q.add("s2", "b", emptyList(), mode = "plan", id = "b")
        assertEquals(q.all, OfflineQueue(PrefsQueueStore(prefs, "k"), clock).all)
        assertEquals(OfflineQueue.json(q.all), prefs.getString("k", null))
    }
}

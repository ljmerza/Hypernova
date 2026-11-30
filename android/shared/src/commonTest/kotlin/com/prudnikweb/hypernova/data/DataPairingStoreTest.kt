package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.DataPairingFakes.MemStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** EnrolmentStore: the keys devices already have on disk. */
class DataPairingStoreTest {
    private val fp = "ab".repeat(32)
    private val full = Enrolment("https://mac.example.com", "hn_tok_store0001", "Studio", "mac-1", "dev-1", fp, listOf("10.0.0.5", "fd00::5"), 5000)

    @Test
    fun saveWritesTheExactKeysInOneEdit() {
        val storage = MemStorage()
        val store = EnrolmentStore(storage)
        val prefs = storage.mem("hypernova")
        prefs.applies.clear()
        store.save(full.copy(pinnedAt = "https://10.0.0.5:5000"))
        assertEquals(1, prefs.applies.size)
        assertEquals(
            mapOf(
                "baseUrl" to "https://mac.example.com", "token" to "hn_tok_store0001", "macName" to "Studio",
                "macId" to "mac-1", "deviceId" to "dev-1", "fingerprint" to fp, "lan" to "10.0.0.5,fd00::5", "lanPort" to 5000,
            ),
            prefs.all,
        )
    }

    @Test
    fun saveRemovesKeysOfNullFields() {
        val storage = MemStorage()
        val store = EnrolmentStore(storage)
        store.save(full)
        store.save(Enrolment("https://b.example.com", "hn_tok_store0002", "B", null, null))
        val all = storage.mem("hypernova").all
        assertFalse(all.containsKey("macId"))
        assertFalse(all.containsKey("deviceId"))
        assertFalse(all.containsKey("fingerprint"))
        assertEquals("", all["lan"])
        assertEquals(LocalNetFacts.USUAL_PORT, all["lanPort"])
    }

    @Test
    fun loadReadsWhatAnEarlierVersionWrote() {
        val storage = MemStorage()
        storage.mem("hypernova").edit()
            .putString("baseUrl", "https://old.example.com").putString("token", "hn_tok_store0003")
            .putString("macName", "Old").putString("macId", "m").putString("deviceId", "d").putString("fingerprint", fp)
            .putString("lan", "10.0.0.5,,10.0.0.6,").putInt("lanPort", 4000).apply()
        assertEquals(
            Enrolment("https://old.example.com", "hn_tok_store0003", "Old", "m", "d", fp, listOf("10.0.0.5", "10.0.0.6"), 4000, null),
            EnrolmentStore(storage).load(),
        )
    }

    @Test
    fun loadDefaults() {
        val storage = MemStorage()
        storage.mem("hypernova").edit().putString("baseUrl", "https://old.example.com").putString("token", "hn_tok_store0004").apply()
        val p = EnrolmentStore(storage).load()!!
        assertEquals("Mac", p.computerName)
        assertNull(p.computerId)
        assertNull(p.phoneId)
        assertNull(p.certHash)
        assertEquals(emptyList<String>(), p.localnetAddresses)
        assertEquals(LocalNetFacts.USUAL_PORT, p.localnetPort)
        assertNull(p.pinnedAt)
    }

    @Test
    fun loadNeedsBothBaseUrlAndToken() {
        val storage = MemStorage()
        val store = EnrolmentStore(storage)
        assertNull(store.load())
        storage.mem("hypernova").edit().putString("baseUrl", "https://x.example.com").apply()
        assertNull(store.load())
        storage.mem("hypernova").edit().remove("baseUrl").putString("token", "hn_tok_store0005").apply()
        assertNull(store.load())
    }

    @Test
    fun roundTrip() {
        val store = EnrolmentStore(MemStorage())
        store.save(full)
        assertEquals(full, store.load())
    }

    @Test
    fun clearRemovesThePairingAndTheLegacyVpnKeysOnly() {
        val storage = MemStorage()
        val store = EnrolmentStore(storage)
        store.save(full)
        val prefs = storage.mem("hypernova")
        val e = prefs.edit()
        for (k in listOf("tailnetName", "tailnetIp", "tailnetUrl", "tailnetAccount", "controlUrl")) e.putString(k, "x")
        e.putBoolean("controlConfirmed", true)
        e.putString("installId", "install-0001").putString("servers", "[]").putString("activeServer", "0")
        e.apply()
        store.detached = false
        store.askedForAlerts = true
        store.clear()
        assertNull(store.load())
        assertEquals(setOf("installId", "servers", "activeServer", "background", "askedNotifications"), prefs.all.keys)
        assertFalse(store.detached)
        assertTrue(store.askedForAlerts)
    }

    @Test
    fun demoRemovedOnConstructionAndNothingWrittenOtherwise() {
        val storage = MemStorage()
        val prefs = storage.mem("hypernova")
        prefs.edit().putBoolean("demo", true).putString("other", "kept").apply()
        prefs.applies.clear()
        EnrolmentStore(storage)
        assertFalse(prefs.contains("demo"))
        assertTrue(prefs.contains("other"))
        assertEquals(1, prefs.applies.size)
        prefs.applies.clear()
        EnrolmentStore(storage)
        assertEquals("nothing written without demo", 0, prefs.applies.size)
    }

    @Test
    fun theTwoPreferences() {
        val storage = MemStorage()
        val store = EnrolmentStore(storage)
        assertTrue(store.detached)
        assertFalse(store.askedForAlerts)
        store.detached = false
        store.askedForAlerts = true
        assertEquals(false, storage.mem("hypernova").all["background"])
        assertEquals(true, storage.mem("hypernova").all["askedNotifications"])
        // Read at each use.
        storage.mem("hypernova").edit().putBoolean("background", true).apply()
        assertTrue(store.detached)
        assertTrue(EnrolmentStore(storage).askedForAlerts)
    }

    @Test
    fun serversShareTheSamePrefs() {
        val storage = MemStorage()
        val store = EnrolmentStore(storage)
        store.save(full)
        val (list, active) = store.servers.load()
        assertEquals(listOf(Server(Servers.LEGACY_ID, full)), list)
        assertEquals(Servers.LEGACY_ID, active)
        assertTrue(storage.mem("hypernova").contains(ServerBook.SERVERS))
        val other = Enrolment("https://b.example.com", "hn_tok_store0006", "B", "mb", "db")
        store.servers.save(listOf(Server(Servers.LEGACY_ID, other)), Servers.LEGACY_ID)
        assertEquals(other, store.load()) // the legacy keys follow the list
        store.servers.save(emptyList(), null)
        assertNull(store.load())
    }
}

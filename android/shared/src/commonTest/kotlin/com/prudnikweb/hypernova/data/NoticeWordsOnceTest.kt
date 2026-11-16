package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** Texts that show which string was used and what filled it. */
private class OnceStrings : Strings {
    override fun text(key: Str): String = when (key) {
        Str.su_failed_why -> "su_failed_why(%1\$s|%2\$s)"
        Str.su_failed, Str.update_body -> "${key.name}(%1\$s)"
        else -> key.name
    }
    override fun quantityText(key: Plural, quantity: Int): String = key.name
    override val locale: Locale get() = Locale.US
    override fun timePattern(withDay: Boolean): String = if (withDay) "EEE HH:mm" else "HH:mm"
}

/** In-memory settings with SharedPreferences' rules, counting [apply] calls. */
private class MemoryStorage : Storage {
    val files = HashMap<String, MemoryPrefs>()
    val applies: Int get() = files.values.sumOf { it.applies }
    override fun prefs(name: String): Prefs = files.getOrPut(name) { MemoryPrefs() }
    override val filesDir: File get() = File("/nonexistent")
}

private class MemoryPrefs : Prefs {
    val map = HashMap<String, Any?>()
    var applies = 0
    override fun getString(key: String, default: String?): String? = if (map.containsKey(key)) map[key] as String? else default
    override fun getInt(key: String, default: Int): Int = (map[key] as Int?) ?: default
    override fun getLong(key: String, default: Long): Long = (map[key] as Long?) ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = (map[key] as Boolean?) ?: default
    override fun contains(key: String): Boolean = map.containsKey(key)
    override val all: Map<String, *> get() = HashMap(map)
    override fun edit(): PrefsEditor = object : PrefsEditor {
        private val changes = LinkedHashMap<String, Any?>()
        private val removed = HashSet<String>()
        private var clearAll = false
        override fun putString(key: String, value: String?) = apply { if (value == null) removed += key else changes[key] = value }
        override fun putInt(key: String, value: Int) = apply { changes[key] = value }
        override fun putLong(key: String, value: Long) = apply { changes[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
        override fun remove(key: String) = apply { removed += key }
        override fun clear() = apply { clearAll = true }
        override fun apply() {
            applies++
            if (clearAll) map.clear()
            removed.forEach { map.remove(it) }
            map.putAll(changes)
        }
    }
}

class NoticeWordsPutAwayTest {
    private fun n(session: String?, kind: Notice.Kind = Notice.Kind.Approval) =
        Notice(id = "x", kind = kind, sessionId = session, title = "t", text = "b")

    @Test fun quietWithin() {
        val p = PutAway()
        p.put(n("s1"), 1_000)
        assertTrue(p.quiet(n("s1"), 1_000))
        assertTrue(p.quiet(n("s1"), 1_000 + PutAway.QUIET_MS - 1))
    }
    @Test fun notQuietAtExactly() {
        val p = PutAway()
        p.put(n("s1"), 1_000)
        assertFalse(p.quiet(n("s1"), 1_000 + PutAway.QUIET_MS))
    }
    @Test fun otherIdSameKindAndSessionIsQuiet() {
        val p = PutAway()
        p.put(n("s1"), 1_000)
        assertTrue(p.quiet(n("s1").copy(id = "y", text = "other"), 2_000))
    }
    @Test fun anotherKind() {
        val p = PutAway()
        p.put(n("s1", Notice.Kind.Approval), 1_000)
        assertFalse(p.quiet(n("s1", Notice.Kind.Question), 2_000))
    }
    @Test fun anotherSession() {
        val p = PutAway()
        p.put(n("s1"), 1_000)
        assertFalse(p.quiet(n("s2"), 2_000))
    }
    @Test fun noSessionNeverQuiet() {
        val p = PutAway()
        p.put(n(null), 1_000)
        assertFalse(p.quiet(n(null), 1_000))
        assertFalse(p.quiet(n("s1"), 1_000))
    }
    @Test fun neverPut() = assertFalse(PutAway().quiet(n("s1"), 0))
    @Test fun secondDismissalRestarts() {
        val p = PutAway()
        p.put(n("s1"), 1_000)
        p.put(n("s1"), 20_000)
        assertTrue(p.quiet(n("s1"), 1_000 + PutAway.QUIET_MS))
        assertTrue(p.quiet(n("s1"), 20_000 + PutAway.QUIET_MS - 1))
        assertFalse(p.quiet(n("s1"), 20_000 + PutAway.QUIET_MS))
    }
    @Test fun oldEntriesForgottenWithoutHarm() {
        val p = PutAway()
        p.put(n("s1"), 0)
        p.put(n("s2"), 100_000)
        assertFalse(p.quiet(n("s1"), 100_000))
        assertTrue(p.quiet(n("s2"), 100_000))
    }
}

class NoticeWordsOnceTest {
    private val s = MemoryStorage()
    private fun hyper() = s.files.getValue("hypernova")

    @Test fun updateFirstTime() {
        assertTrue(updateNoticed(s, 10))
        assertEquals(10, hyper().map["updateNoticed"])
        assertEquals(1, s.applies)
    }
    @Test fun updateSameAgain() {
        updateNoticed(s, 10)
        assertFalse(updateNoticed(s, 10))
        assertEquals(1, s.applies)
    }
    @Test fun updateHigher() {
        updateNoticed(s, 10)
        assertTrue(updateNoticed(s, 11))
        assertEquals(11, hyper().map["updateNoticed"])
        assertEquals(2, s.applies)
    }
    @Test fun updateLower() {
        updateNoticed(s, 10)
        assertFalse(updateNoticed(s, 9))
        assertEquals(10, hyper().map["updateNoticed"])
        assertEquals(1, s.applies)
    }
    @Test fun updateReadsStoredValue() {
        hyper0().map["updateNoticed"] = 50
        assertFalse(updateNoticed(s, 50))
        assertTrue(updateNoticed(s, 51))
    }
    @Test fun updateZeroWhenMissing() {
        assertFalse(updateNoticed(s, 0))
        assertEquals(0, s.applies)
    }

    private fun hyper0() = s.prefs("hypernova") as MemoryPrefs

    @Test fun accountFirstTime() {
        assertTrue(accountNoticed(s, "limited:1"))
        assertEquals("limited:1", hyper().map["accountNoticed"])
        assertEquals(1, s.applies)
    }
    @Test fun accountSameAgain() {
        accountNoticed(s, "limited:1")
        assertFalse(accountNoticed(s, "limited:1"))
        assertEquals(1, s.applies)
    }
    @Test fun accountNew() {
        accountNoticed(s, "limited:1")
        assertTrue(accountNoticed(s, "logged_out:2"))
        assertEquals("logged_out:2", hyper().map["accountNoticed"])
        assertTrue(accountNoticed(s, "limited:1"))
        assertEquals(3, s.applies)
    }

    private fun fail(tag: String, next: Long?) = ServerUpdate.Failure(tag, "boom", 5L, next)

    @Test fun serverFirstTimeLegacy() {
        assertTrue(serverUpdateFailNoticed(s, Servers.LEGACY_ID, fail("v2.0.1", 99L)))
        assertEquals("v2.0.1:false", hyper().map["serverUpdateFailNoticed"])
        assertEquals(1, s.applies)
    }
    @Test fun serverOtherIdOwnKey() {
        assertTrue(serverUpdateFailNoticed(s, "7", fail("v2.0.1", null)))
        assertEquals("v2.0.1:true", hyper().map["serverUpdateFailNoticed.7"])
        assertFalse(hyper().map.containsKey("serverUpdateFailNoticed"))
        assertTrue(serverUpdateFailNoticed(s, Servers.LEGACY_ID, fail("v2.0.1", null)))
        assertTrue(serverUpdateFailNoticed(s, "8", fail("v2.0.1", null)))
        assertFalse(serverUpdateFailNoticed(s, "7", fail("v2.0.1", null)))
        assertEquals(3, s.applies)
    }
    @Test fun serverSameAgain() {
        serverUpdateFailNoticed(s, "a", fail("v2.0.1", 99L))
        assertFalse(serverUpdateFailNoticed(s, "a", fail("v2.0.1", 123L)))
        assertEquals(1, s.applies)
    }
    @Test fun serverGivesUpToldOnceMore() {
        serverUpdateFailNoticed(s, "a", fail("v2.0.1", 99L))
        assertTrue(serverUpdateFailNoticed(s, "a", fail("v2.0.1", null)))
        assertEquals("v2.0.1:true", hyper().map["serverUpdateFailNoticed.a"])
        assertFalse(serverUpdateFailNoticed(s, "a", fail("v2.0.1", null)))
        assertEquals(2, s.applies)
    }
    @Test fun serverNewRelease() {
        serverUpdateFailNoticed(s, "a", fail("v2.0.1", null))
        assertTrue(serverUpdateFailNoticed(s, "a", fail("v2.0.2", 1L)))
        assertEquals("v2.0.2:false", hyper().map["serverUpdateFailNoticed.a"])
    }
}

class NoticeWordsUpdateTest {
    private val res = OnceStrings()

    @Test fun appUpdate() = assertEquals(
        Notice(id = "update:4321", kind = Notice.Kind.Update, sessionId = null, title = "update_title", text = "update_body(1.4.2)"),
        updateNotice(res, AppUpdate("1.4.2", 4321, "https://x/app.apk", "srv")),
    )
    @Test fun noticeKindsAreTwelve() = assertEquals(12, Notice.Kind.values().size)
    @Test fun defaultMenuIsNull() = assertNull(updateNotice(res, AppUpdate("1", 1, "u")).menu)

    @Test fun failedWithWhyAgain() = assertEquals("su_failed_why(2.0.1|disk full) su_failed_again",
        serverUpdateFailedText(res, ServerUpdate.Failure("v2.0.1", "disk full", null, 9L)))
    @Test fun failedWhyEndsInDot() = assertEquals("su_failed_why(2.0.1|disk full) su_failed_final",
        serverUpdateFailedText(res, ServerUpdate.Failure("v2.0.1", "disk full.", null, null)))
    @Test fun failedWhyEndsInDots() = assertEquals("su_failed_why(2.0.1|e.g. disk full) su_failed_final",
        serverUpdateFailedText(res, ServerUpdate.Failure("v2.0.1", "e.g. disk full..", null, null)))
    @Test fun failedWithoutWhyFinal() = assertEquals("su_failed(2.0.1) su_failed_final",
        serverUpdateFailedText(res, ServerUpdate.Failure("v2.0.1", null, null, null)))
    @Test fun failedWithoutWhyAgain() = assertEquals("su_failed(3.0) su_failed_again",
        serverUpdateFailedText(res, ServerUpdate.Failure("3.0", null, 1L, 2L)))
    @Test fun failedBlankWhy() = assertEquals("su_failed(2.0.1) su_failed_again",
        serverUpdateFailedText(res, ServerUpdate.Failure("v2.0.1", " ... ", null, 2L)))

    @Test fun failedNotice() {
        val f = ServerUpdate.Failure("v2.0.1", "no space.", null, null)
        assertEquals(
            Notice(id = "server-update-failed", kind = Notice.Kind.ServerUpdateFailed, sessionId = null, title = "Studio", text = serverUpdateFailedText(res, f)),
            serverUpdateFailedNotice(res, "Studio", f),
        )
        assertEquals("su_failed_why(2.0.1|no space) su_failed_final", serverUpdateFailedNotice(res, "Studio", f).text)
        assertEquals("server-update-failed", SERVER_UPDATE_NOTICE)
    }
    @Test fun accountConstants() {
        assertEquals("account", AccountWords.NOTICE_ID)
        assertEquals("https://claude.ai/settings/usage", AccountWords.USAGE_URL)
        assertEquals("https://claude.ai/upgrade", AccountWords.RENEW_URL)
        assertEquals("https://console.anthropic.com/settings/billing", AccountWords.API_BILLING_URL)
        assertEquals("https://claude.ai/restricted", AccountWords.HOLD_URL)
        assertEquals(30_000L, PutAway.QUIET_MS)
    }
}

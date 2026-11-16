package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** In-memory settings: one map per file name, counting apply() calls. */
private class WordsForServerStorage : Storage {
    val files = HashMap<String, HashMap<String, Any?>>()
    var applies = 0
    val names = ArrayList<String>()

    override fun prefs(name: String): Prefs {
        names.add(name)
        val map = files.getOrPut(name) { HashMap() }
        return object : Prefs {
            override fun getString(key: String, default: String?): String? =
                if (map.containsKey(key)) map[key] as String? else default
            override fun getInt(key: String, default: Int): Int = (map[key] as Int?) ?: default
            override fun getLong(key: String, default: Long): Long = (map[key] as Long?) ?: default
            override fun getBoolean(key: String, default: Boolean): Boolean = (map[key] as Boolean?) ?: default
            override fun contains(key: String): Boolean = map.containsKey(key)
            override val all: Map<String, *> get() = HashMap(map)
            override fun edit(): PrefsEditor = object : PrefsEditor {
                val pending = HashMap<String, Any?>()
                val removed = HashSet<String>()
                var clearAll = false
                override fun putString(key: String, value: String?) = apply { pending[key] = value }
                override fun putInt(key: String, value: Int) = apply { pending[key] = value }
                override fun putLong(key: String, value: Long) = apply { pending[key] = value }
                override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
                override fun remove(key: String) = apply { removed.add(key) }
                override fun clear() = apply { clearAll = true }
                override fun apply() {
                    applies++
                    if (clearAll) map.clear()
                    removed.forEach { map.remove(it) }
                    pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                }
            }
        }
    }

    override val filesDir: File get() = File("unused")
}

/** Strings from a map; a key without an entry reads as its own name. Records the plurals asked for. */
private class WordsForServerStrings(
    private val texts: Map<Str, String>,
    override val locale: Locale = Locale.US,
    private val plainOf: Strings? = null,
) : Strings {
    override fun text(key: Str): String = texts[key] ?: key.name
    override fun quantityText(key: Plural, quantity: Int): String =
        if (quantity == 1) "one Mac for %1\$s" else "$quantity Macs for %1\$s"
    override val plain: Strings get() = plainOf ?: this
    override fun timePattern(withDay: Boolean): String = if (withDay) "EEE H:mm" else "H:mm"
}

class WordsForServerTest {
    private val storage = WordsForServerStorage()

    @After
    fun backToMac() {
        ComputerWords.clear(WordsForServerStorage())
        assertEquals(Mac.DARWIN, ComputerWords.platform)
    }

    private fun r(text: String, word: String = ComputerWords.WORD) = ComputerWords.reword(text, word)

    // ── reword: the table ──

    @Test fun tableRows() {
        assertEquals("Restart your server to finish", r("Restart your Mac to finish"))
        assertEquals("This server is asleep", r("This Mac is asleep"))
        assertEquals("Copy it to the server", r("Copy it to the  Mac"))
        assertEquals("Pair a server first", r("Pair a Mac first"))
        assertEquals("Pair an appliance first", r("Pair a Mac first", "appliance"))
        assertEquals("An edge box answered", r("A Mac answered", "edge box"))
        assertEquals("Server offline", r("Mac offline"))
        assertEquals("Waiting. Server says hello", r("Waiting. Mac says hello"))
        assertEquals("Files (Server only)", r("Files (Mac only)"))
        assertEquals("Open on server today", r("Open on Mac today"))
        assertEquals("Server's fan", r("Mac's fan"))
    }

    @Test fun notWholeOrOtherCaseUnchanged() {
        for (t in listOf("MacBook Pro charging", "Macintosh HD", "macOS 15", "MAC address", "iMac", "Mac2", "Mac_mini")) {
            assertEquals(t, r(t))
        }
        assertEquals("", r(""))
        assertEquals("no mac here", r("no mac here"))
    }

    @Test fun noMacReturnsSameInstance() {
        val t = "Nothing to see"
        assertSame(t, r(t))
    }

    // ── articles ──

    @Test fun eachArticleBothCases() {
        assertEquals("Open your server", r("Open your Mac"))
        assertEquals("Your server is on", r("Your Mac is on"))
        assertEquals("Wake the server", r("Wake the Mac"))
        assertEquals("The server is on", r("The Mac is on"))
        assertEquals("Use this server", r("Use this Mac"))
        assertEquals("This server", r("This Mac"))
        assertEquals("Add a server", r("Add a Mac"))
        assertEquals("A server is on", r("A Mac is on"))
    }

    @Test fun articleKeepsWordLowerCaseEvenAfterFullStop() {
        assertEquals("Done. The server is on", r("Done. The Mac is on"))
        assertEquals("Done. A server is on", r("Done. A Mac is on"))
    }

    @Test fun aOrAnWithVowelAndConsonant() {
        assertEquals("Add an engine", r("Add a Mac", "engine"))
        assertEquals("An engine is on", r("A Mac is on", "engine"))
        assertEquals("Add a box", r("Add a Mac", "box"))
        assertEquals("A box is on", r("A Mac is on", "box"))
        assertEquals("Add an Ubuntu box", r("Add a Mac", "Ubuntu box"))
        assertEquals("An Ubuntu box", r("A Mac", "Ubuntu box"))
        for (v in listOf("apple", "egg", "igloo", "orb", "unit", "Apple", "Egg", "Igloo", "Orb", "Unit")) {
            assertEquals("an $v", r("a Mac", v))
        }
        // Only a/A change to an: other articles stay as they are.
        assertEquals("the engine", r("the Mac", "engine"))
        assertEquals("your engine", r("your Mac", "engine"))
    }

    @Test fun articleInsideLongerWordIsNotAnArticle() {
        assertEquals("go via server", r("go via Mac"))
        assertEquals("tea server", r("tea Mac"))
        assertEquals("bathe server", r("bathe Mac"))
        assertEquals("Spa server", r("Spa Mac"))
        assertEquals("x_the server", r("x_the Mac"))
        assertEquals("2a server", r("2a Mac"))
        assertEquals("theMac", r("theMac"))
    }

    @Test fun otherWhitespaceAfterArticle() {
        assertEquals("Open your server", r("Open your\tMac"))
        assertEquals("Open the server", r("Open the\nMac"))
        assertEquals("Add an engine", r("Add a \t\n Mac", "engine"))
        assertEquals("Open this server", r("Open this Mac".replace(' ', ' ')))
    }

    @Test fun articleNeedsWhitespace() {
        // Punctuation between article and Mac: not an article phrase, so rule 3.
        assertEquals("the-server", r("the-Mac"))
        assertEquals("a: Server", r("a: Mac"))
    }

    // ── anywhere else ──

    @Test fun afterLineBreak() {
        assertEquals("Ready\nserver waits", r("Ready\nMac waits"))
        assertEquals("Ready.\nServer waits", r("Ready.\nMac waits"))
    }

    @Test fun afterEachOpeningMark() {
        assertEquals("Hi. Server", r("Hi. Mac"))
        assertEquals("Hi! Server", r("Hi! Mac"))
        assertEquals("Hi? Server", r("Hi? Mac"))
        assertEquals("Hi: Server", r("Hi: Mac"))
        assertEquals("Hi (Server)", r("Hi (Mac)"))
        assertEquals("Hi.Server", r("Hi.Mac"))
        assertEquals("Hi.  \n Server", r("Hi.  \n Mac"))
        assertEquals("Hi, server", r("Hi, Mac"))
        assertEquals("Hi; server", r("Hi; Mac"))
        assertEquals("  Server", r("  Mac"))
    }

    @Test fun twoMacs() {
        assertEquals("Server to server", r("Mac to Mac"))
        assertEquals("Move from your server to a server", r("Move from your Mac to a Mac"))
        assertEquals("An engine or an engine", r("A Mac or a Mac", "engine"))
        assertEquals("MacBook and server", r("MacBook and Mac"))
        assertEquals("iMac. Server", r("iMac. Mac"))
    }

    @Test fun otherPunctuationAround() {
        assertEquals("\"server\"", r("\"Mac\""))
        assertEquals("Server-only", r("Mac-only"))
        assertEquals("a server-only file", r("a Mac-only file"))
        assertEquals("on server.", r("on Mac."))
    }

    // ── wordedFor ──

    private val base = WordsForServerStrings(
        mapOf(
            Str.problem_not_running to "Is your Mac on?",
            Str.problem_not_running_linux to "Is the Mac service on? Mac",
            Str.problem_tls to "TLS Mac",
            Str.problem_tls_linux to "TLS on Mac",
            Str.unpaired_body to "Pair your Mac",
            Str.unpaired_body_linux to "Pair a Mac running Linux",
            Str.problem_unpaired to "Unpaired Mac",
            Str.problem_unpaired_linux to "Unpaired: Mac",
            Str.problem_code_expired to "Code expired, Mac",
            Str.problem_code_expired_linux to "Code expired on the Mac",
            Str.link_offline to "Your Mac is offline (%1\$s)",
            Str.activity_signed_out to "Signed out",
        ),
        Locale.GERMANY,
    )

    @Test fun insteadIsExactlyTheFivePairs() {
        assertEquals(
            mapOf(
                Str.problem_not_running to Str.problem_not_running_linux,
                Str.problem_tls to Str.problem_tls_linux,
                Str.unpaired_body to Str.unpaired_body_linux,
                Str.problem_unpaired to Str.problem_unpaired_linux,
                Str.problem_code_expired to Str.problem_code_expired_linux,
            ),
            ComputerWords.INSTEAD,
        )
    }

    @Test fun linuxTakesInsteadWholeNotReworded() {
        val s = ComputerWords.wordedFor(base, Mac.LINUX)
        for ((k, v) in ComputerWords.INSTEAD) {
            assertEquals(base.text(v), s.text(k))
            assertEquals(base.text(v), s.getString(k))
        }
        // The replacements themselves, asked for directly, are reworded like any other string.
        assertEquals("TLS on server", s.text(Str.problem_tls_linux))
    }

    @Test fun linuxRewordsOthers() {
        val s = ComputerWords.wordedFor(base, Mac.LINUX)
        assertEquals("Your server is offline (%1\$s)", s.text(Str.link_offline))
        assertEquals("Signed out", s.text(Str.activity_signed_out))
        assertEquals("one server for %1\$s", s.quantityText(Plural.lines, 1))
        assertEquals("3 Macs for %1\$s", s.quantityText(Plural.lines, 3)) // "Macs" isn't the word Mac.
    }

    @Test fun placeholderValueNotReworded() {
        val s = ComputerWords.wordedFor(base, Mac.LINUX)
        assertEquals("Your server is offline (Mac mini)", s.getString(Str.link_offline, "Mac mini"))
        assertEquals("one server for Mac", s.getQuantityString(Plural.lines, 1, "Mac"))
    }

    @Test fun linuxPassesThroughPlainLocaleTimePattern() {
        val s = ComputerWords.wordedFor(base, Mac.LINUX)
        assertSame(base, s.plain)
        assertEquals(Locale.GERMANY, s.locale)
        assertEquals("EEE H:mm", s.timePattern(true))
        assertEquals("H:mm", s.timePattern(false))
    }

    @Test fun notLinuxIsPlainItself() {
        assertSame(base, ComputerWords.wordedFor(base, Mac.DARWIN))
        assertSame(base, ComputerWords.wordedFor(base, "freebsd"))
        assertSame(base, ComputerWords.wordedFor(base, ""))
        val reworded = ComputerWords.wordedFor(base, Mac.LINUX)
        assertSame(base, ComputerWords.wordedFor(reworded, Mac.DARWIN))
    }

    @Test fun rewordedBaseUsesItsPlain() {
        val once = ComputerWords.wordedFor(base, Mac.LINUX)
        val twice = ComputerWords.wordedFor(once, Mac.LINUX)
        assertSame(base, twice.plain)
        assertEquals("Your server is offline (%1\$s)", twice.text(Str.link_offline))
        assertEquals(base.text(Str.unpaired_body_linux), twice.text(Str.unpaired_body))
    }

    @Test fun baseWithSeparatePlainIsReadFromPlain() {
        val plain = WordsForServerStrings(mapOf(Str.link_offline to "A Mac"), Locale.FRANCE)
        val shown = WordsForServerStrings(mapOf(Str.link_offline to "Something else"), Locale.US, plain)
        val s = ComputerWords.wordedFor(shown, Mac.LINUX)
        assertEquals("A server", s.text(Str.link_offline))
        assertEquals(Locale.FRANCE, s.locale)
        assertSame(plain, ComputerWords.wordedFor(shown, Mac.DARWIN))
    }

    // ── load, set, clear ──

    @Test fun startsAndLoadsAsMacWhenNothingKept() {
        assertEquals(Mac.DARWIN, ComputerWords.platform)
        ComputerWords.load(storage)
        assertEquals(Mac.DARWIN, ComputerWords.platform)
        assertEquals(0, storage.applies)
        assertTrue(storage.names.all { it == "hypernova" })
    }

    @Test fun loadsKeptValueAsItIs() {
        storage.files.getOrPut("hypernova") { HashMap() }["computerPlatform"] = Mac.LINUX
        ComputerWords.load(storage)
        assertEquals(Mac.LINUX, ComputerWords.platform)
        storage.files["hypernova"]!!["computerPlatform"] = "freebsd"
        ComputerWords.load(storage)
        assertEquals("freebsd", ComputerWords.platform)
        storage.files["hypernova"]!!.remove("computerPlatform")
        ComputerWords.load(storage)
        assertEquals(Mac.DARWIN, ComputerWords.platform)
        assertEquals(0, storage.applies)
    }

    @Test fun loadIgnoresOtherFiles() {
        storage.files.getOrPut("other") { HashMap() }["computerPlatform"] = Mac.LINUX
        ComputerWords.load(storage)
        assertEquals(Mac.DARWIN, ComputerWords.platform)
    }

    @Test fun setToLinuxAndBack() {
        assertTrue(ComputerWords.set(storage, Mac.LINUX))
        assertEquals(Mac.LINUX, ComputerWords.platform)
        assertEquals(1, storage.applies)
        assertEquals(Mac.LINUX, storage.files["hypernova"]!!["computerPlatform"])

        val other = WordsForServerStorage()
        ComputerWords.clear(other) // From another storage too: what's kept there follows.
        ComputerWords.set(storage, Mac.LINUX)

        assertTrue(ComputerWords.set(storage, Mac.DARWIN))
        assertEquals(Mac.DARWIN, ComputerWords.platform)
        assertEquals(Mac.DARWIN, storage.files["hypernova"]!!["computerPlatform"])
        assertEquals(3, storage.applies)
        assertEquals(1, other.applies)
    }

    @Test fun setSameIsFalseAndWritesNothing() {
        assertFalse(ComputerWords.set(storage, Mac.DARWIN))
        assertEquals(0, storage.applies)
        assertNull(storage.files["hypernova"]?.get("computerPlatform"))
        assertTrue(ComputerWords.set(storage, Mac.LINUX))
        assertFalse(ComputerWords.set(storage, Mac.LINUX))
        assertEquals(1, storage.applies)
    }

    @Test fun unknownCountsAsMac() {
        assertFalse(ComputerWords.set(storage, "freebsd"))
        assertFalse(ComputerWords.set(storage, ""))
        assertFalse(ComputerWords.set(storage, "LINUX"))
        assertEquals(0, storage.applies)
        ComputerWords.set(storage, Mac.LINUX)
        assertTrue(ComputerWords.set(storage, "windows"))
        assertEquals(Mac.DARWIN, ComputerWords.platform)
        assertEquals(Mac.DARWIN, storage.files["hypernova"]!!["computerPlatform"])
        assertEquals(2, storage.applies)
    }

    @Test fun setAfterLoadingUnknownValueNormalises() {
        storage.files.getOrPut("hypernova") { HashMap() }["computerPlatform"] = "freebsd"
        ComputerWords.load(storage)
        assertTrue(ComputerWords.set(storage, "freebsd"))
        assertEquals(Mac.DARWIN, ComputerWords.platform)
        assertEquals(1, storage.applies)
    }

    @Test fun clearAnswers() {
        assertFalse(ComputerWords.clear(storage))
        assertEquals(0, storage.applies)
        ComputerWords.set(storage, Mac.LINUX)
        assertTrue(ComputerWords.clear(storage))
        assertEquals(Mac.DARWIN, ComputerWords.platform)
        assertEquals(2, storage.applies)
        assertEquals(Mac.DARWIN, storage.files["hypernova"]!!["computerPlatform"])
    }
}

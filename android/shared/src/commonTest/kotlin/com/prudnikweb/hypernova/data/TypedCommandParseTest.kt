package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Command names, ShortcutCall.fromText and ShortcutCall.nameRange. */
class TypedCommandParseTest {
    private val ownCommands = listOf(
        "add-dir", "advisor", "agents", "allowed-tools", "autocompact", "btw", "bug", "clear", "color",
        "compact", "config", "context", "cost", "doctor", "effort", "exit", "export", "fast", "feedback",
        "focus", "help", "hooks", "ide", "login", "logout", "loops", "mcp", "memory", "model", "new",
        "output-style", "permissions", "plugin", "privacy-settings", "quit", "rate-limit-options",
        "reload-plugins", "reload-skills", "rename", "reset", "resume", "rewind", "settings", "skills",
        "stats", "status", "stop", "tasks", "theme", "todos", "upgrade", "usage", "usage-credits",
        "version", "workflows",
    )

    private val asciiSpaces = listOf(' ', '\t', '\n', '\r', '\u000C', '\u000B')

    private fun assertRun(expected: ShortcutCall, text: String) {
        val run = ShortcutCall.fromText(text)
        assertNotNull("typed(\"$text\")", run)
        assertEquals(expected.name, run!!.name)
        assertEquals(expected.arguments, run.arguments)
        assertEquals(expected.category, run.category)
        assertEquals(expected.assumed, run.assumed)
        assertEquals(expected, run)
    }

    /** Whether [text] is a command name, seen through both typed and lead. */
    private fun assertName(yes: Boolean, text: String) {
        if (yes) {
            assertEquals(text, ShortcutCall.fromText(text)?.name)
            assertEquals(0 until text.length, ShortcutCall.nameRange(text))
        } else {
            assertNull(text, ShortcutCall.fromText(text))
            if (text != "/") assertNull(text, ShortcutCall.nameRange(text))
        }
    }

    // ---- command names ----

    @Test fun commandNamesAccepted() {
        for (t in listOf("/deploy", "/a", "/9lives", "/team:notes", "/fix-it", "/v3.2_beta")) assertName(true, t)
    }

    @Test fun commandNamesNeedLetterOrDigitFirst() {
        for (t in listOf("/", "/_x", "/.x", "/:x", "/-x")) assertName(false, t)
    }

    @Test fun slashAloneIsNotACommandForTyped() {
        assertNull(ShortcutCall.fromText("/"))
    }

    @Test fun pathIsNotACommandName() {
        assertName(false, "/home/me/pic.jpg")
    }

    @Test fun otherCharactersRejected() {
        for (t in listOf("/ñandu", "/deploy!", "/añb", "/x/", "/x@y", "/x+y", "/É")) assertName(false, t)
        assertNull(ShortcutCall.fromText("/a b")?.takeIf { it.name == "/a b" })
        assertEquals("/a", ShortcutCall.fromText("/a b")?.name)
    }

    @Test fun eachPunctuationMarkLater() {
        for (p in listOf('_', '.', ':', '-')) {
            assertName(true, "/a$p")
            assertName(true, "/a${p}b")
            assertName(true, "/1$p$p")
        }
    }

    @Test fun upperCaseLettersAndDigitsAllowed() {
        assertName(true, "/Z")
        assertName(true, "/ABC09xyz")
    }

    // ---- typed ----

    @Test fun typedTableExamples() {
        assertRun(ShortcutCall("/Compact", "", "local", true), "/Compact")
        assertRun(ShortcutCall("/effort", "max", "local", true), "\t/effort   max  ")
        assertRun(ShortcutCall("/deploy", "staging\nthen tell me", "words_sent", true), "/deploy staging\nthen tell me")
        assertRun(ShortcutCall("/models", "", "words_sent", true), "/models")
        assertRun(ShortcutCall("!", "pwd", "shell_command", true), "!pwd")
        assertRun(ShortcutCall("!", "ls -la", "shell_command", true), " !   ls -la ")
    }

    @Test fun typedNullExamples() {
        for (t in listOf("!  ", "what now", "/", "/home/me/pic.jpg is broken", "")) assertNull(t, ShortcutCall.fromText(t))
    }

    @Test fun typedBangAloneAndBangWithWhitespaceAreNull() {
        assertNull(ShortcutCall.fromText("!"))
        assertNull(ShortcutCall.fromText("  !\n\t "))
        assertNull(ShortcutCall.fromText("   "))
    }

    @Test fun typedEachAsciiSpaceEndsTheFirstWord() {
        for (s in asciiSpaces) {
            val run = ShortcutCall.fromText("/deploy${s}now")
            assertNotNull("space ${s.code}", run)
            assertEquals("/deploy", run!!.name)
            assertEquals("now", run.arguments)
            assertEquals("words_sent", run.category)
        }
    }

    @Test fun typedFirstWordEndsOnlyAtAsciiSpace() {
        // A no-break space is not ASCII whitespace, so it is part of the first word, which then isn't a name.
        assertNull(ShortcutCall.fromText("/deploy\u00A0now"))
    }

    @Test fun typedOwnCommandsAreLocal() {
        assertEquals(55, ownCommands.size)
        for (c in ownCommands) {
            assertEquals(c, "local", ShortcutCall.fromText("/$c")?.category)
            assertEquals(c, "local", ShortcutCall.fromText("/${c.uppercase()}")?.category)
            assertEquals(c, "local", ShortcutCall.fromText("/$c some args")?.category)
        }
    }

    @Test fun typedNeighboursOfOwnCommandsArePrompt() {
        for (t in listOf("/models", "/mode", "/compacts", "/clea", "/add_dir", "/usage-credit")) {
            assertEquals(t, "words_sent", ShortcutCall.fromText(t)?.category)
        }
    }

    @Test fun typedIsGuessed() {
        assertTrue(ShortcutCall.fromText("/deploy")!!.assumed)
        assertTrue(ShortcutCall.fromText("/compact")!!.assumed)
        assertTrue(ShortcutCall.fromText("!ls")!!.assumed)
    }

    @Test fun typedKeepsNameAsTyped() {
        assertEquals("/HeLp", ShortcutCall.fromText("/HeLp me")!!.name)
    }

    @Test fun typedBangArgsAreTrimmedInside() {
        assertRun(ShortcutCall("!", "echo  a\nb", "shell_command", true), "!\techo  a\nb\n")
    }

    @Test fun typedPlainWordsAreNull() {
        assertNull(ShortcutCall.fromText("hello /deploy"))
        assertNull(ShortcutCall.fromText("x!ls"))
    }

    // ---- lead ----

    @Test fun leadTableExamples() {
        assertEquals(0..6, ShortcutCall.nameRange("/deploy now"))
        assertEquals(3..9, ShortcutCall.nameRange("   /fix-it"))
        assertEquals(1..1, ShortcutCall.nameRange(" /"))
        assertNull(ShortcutCall.nameRange("/ "))
        assertNull(ShortcutCall.nameRange("/\n"))
        assertEquals(0..0, ShortcutCall.nameRange("!echo hi"))
        assertEquals(2..2, ShortcutCall.nameRange("\n\n!x"))
        assertNull(ShortcutCall.nameRange("/home/me/pic.jpg"))
        assertNull(ShortcutCall.nameRange("hello /deploy"))
        assertNull(ShortcutCall.nameRange(""))
        assertNull(ShortcutCall.nameRange("  "))
        assertEquals(0..6, ShortcutCall.nameRange("/deploy\tnow"))
    }

    @Test fun leadSlashAloneAtEnd() {
        assertEquals(0..0, ShortcutCall.nameRange("/"))
    }

    @Test fun leadBangAlone() {
        assertEquals(0..0, ShortcutCall.nameRange("!"))
        assertEquals(1..1, ShortcutCall.nameRange(" ! "))
    }

    @Test fun leadWordEndsAtAnyKotlinWhitespace() {
        assertEquals(0..6, ShortcutCall.nameRange("/deploy\u00A0now"))
        assertEquals(1..7, ShortcutCall.nameRange("\u2003/deploy\u2003now"))
    }

    @Test fun leadBadWordIsNull() {
        assertNull(ShortcutCall.nameRange("/_x now"))
        assertNull(ShortcutCall.nameRange("x"))
    }
}

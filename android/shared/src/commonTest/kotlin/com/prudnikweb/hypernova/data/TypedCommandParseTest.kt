package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Command names, CommandRun.typed and CommandRun.lead. */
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

    private fun assertRun(expected: CommandRun, text: String) {
        val run = CommandRun.typed(text)
        assertNotNull("typed(\"$text\")", run)
        assertEquals(expected.name, run!!.name)
        assertEquals(expected.args, run.args)
        assertEquals(expected.kind, run.kind)
        assertEquals(expected.guessed, run.guessed)
        assertEquals(expected, run)
    }

    /** Whether [text] is a command name, seen through both typed and lead. */
    private fun assertName(yes: Boolean, text: String) {
        if (yes) {
            assertEquals(text, CommandRun.typed(text)?.name)
            assertEquals(0 until text.length, CommandRun.lead(text))
        } else {
            assertNull(text, CommandRun.typed(text))
            if (text != "/") assertNull(text, CommandRun.lead(text))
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
        assertNull(CommandRun.typed("/"))
    }

    @Test fun pathIsNotACommandName() {
        assertName(false, "/home/me/pic.jpg")
    }

    @Test fun otherCharactersRejected() {
        for (t in listOf("/ñandu", "/deploy!", "/añb", "/x/", "/x@y", "/x+y", "/É")) assertName(false, t)
        assertNull(CommandRun.typed("/a b")?.takeIf { it.name == "/a b" })
        assertEquals("/a", CommandRun.typed("/a b")?.name)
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
        assertRun(CommandRun("/Compact", "", "local", true), "/Compact")
        assertRun(CommandRun("/effort", "max", "local", true), "\t/effort   max  ")
        assertRun(CommandRun("/deploy", "staging\nthen tell me", "words_sent", true), "/deploy staging\nthen tell me")
        assertRun(CommandRun("/models", "", "words_sent", true), "/models")
        assertRun(CommandRun("!", "pwd", "shell_command", true), "!pwd")
        assertRun(CommandRun("!", "ls -la", "shell_command", true), " !   ls -la ")
    }

    @Test fun typedNullExamples() {
        for (t in listOf("!  ", "what now", "/", "/home/me/pic.jpg is broken", "")) assertNull(t, CommandRun.typed(t))
    }

    @Test fun typedBangAloneAndBangWithWhitespaceAreNull() {
        assertNull(CommandRun.typed("!"))
        assertNull(CommandRun.typed("  !\n\t "))
        assertNull(CommandRun.typed("   "))
    }

    @Test fun typedEachAsciiSpaceEndsTheFirstWord() {
        for (s in asciiSpaces) {
            val run = CommandRun.typed("/deploy${s}now")
            assertNotNull("space ${s.code}", run)
            assertEquals("/deploy", run!!.name)
            assertEquals("now", run.args)
            assertEquals("words_sent", run.kind)
        }
    }

    @Test fun typedFirstWordEndsOnlyAtAsciiSpace() {
        // A no-break space is not ASCII whitespace, so it is part of the first word, which then isn't a name.
        assertNull(CommandRun.typed("/deploy\u00A0now"))
    }

    @Test fun typedOwnCommandsAreLocal() {
        assertEquals(55, ownCommands.size)
        for (c in ownCommands) {
            assertEquals(c, "local", CommandRun.typed("/$c")?.kind)
            assertEquals(c, "local", CommandRun.typed("/${c.uppercase()}")?.kind)
            assertEquals(c, "local", CommandRun.typed("/$c some args")?.kind)
        }
    }

    @Test fun typedNeighboursOfOwnCommandsArePrompt() {
        for (t in listOf("/models", "/mode", "/compacts", "/clea", "/add_dir", "/usage-credit")) {
            assertEquals(t, "words_sent", CommandRun.typed(t)?.kind)
        }
    }

    @Test fun typedIsGuessed() {
        assertTrue(CommandRun.typed("/deploy")!!.guessed)
        assertTrue(CommandRun.typed("/compact")!!.guessed)
        assertTrue(CommandRun.typed("!ls")!!.guessed)
    }

    @Test fun typedKeepsNameAsTyped() {
        assertEquals("/HeLp", CommandRun.typed("/HeLp me")!!.name)
    }

    @Test fun typedBangArgsAreTrimmedInside() {
        assertRun(CommandRun("!", "echo  a\nb", "shell_command", true), "!\techo  a\nb\n")
    }

    @Test fun typedPlainWordsAreNull() {
        assertNull(CommandRun.typed("hello /deploy"))
        assertNull(CommandRun.typed("x!ls"))
    }

    // ---- lead ----

    @Test fun leadTableExamples() {
        assertEquals(0..6, CommandRun.lead("/deploy now"))
        assertEquals(3..9, CommandRun.lead("   /fix-it"))
        assertEquals(1..1, CommandRun.lead(" /"))
        assertNull(CommandRun.lead("/ "))
        assertNull(CommandRun.lead("/\n"))
        assertEquals(0..0, CommandRun.lead("!echo hi"))
        assertEquals(2..2, CommandRun.lead("\n\n!x"))
        assertNull(CommandRun.lead("/home/me/pic.jpg"))
        assertNull(CommandRun.lead("hello /deploy"))
        assertNull(CommandRun.lead(""))
        assertNull(CommandRun.lead("  "))
        assertEquals(0..6, CommandRun.lead("/deploy\tnow"))
    }

    @Test fun leadSlashAloneAtEnd() {
        assertEquals(0..0, CommandRun.lead("/"))
    }

    @Test fun leadBangAlone() {
        assertEquals(0..0, CommandRun.lead("!"))
        assertEquals(1..1, CommandRun.lead(" ! "))
    }

    @Test fun leadWordEndsAtAnyKotlinWhitespace() {
        assertEquals(0..6, CommandRun.lead("/deploy\u00A0now"))
        assertEquals(1..7, CommandRun.lead("\u2003/deploy\u2003now"))
    }

    @Test fun leadBadWordIsNull() {
        assertNull(CommandRun.lead("/_x now"))
        assertNull(CommandRun.lead("x"))
    }
}

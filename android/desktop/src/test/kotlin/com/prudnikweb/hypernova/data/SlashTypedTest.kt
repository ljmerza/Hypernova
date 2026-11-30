package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlashTypedTest {
    @Test fun specExamples() {
        assertEquals(ShortcutCall("/model", "opus", "local", true), ShortcutCall.fromText("  /model opus "))
        val m = ShortcutCall.fromText("/Model")!!
        assertEquals("/Model", m.name)
        assertEquals("local", m.category)
        assertEquals("", m.arguments)
        assertTrue(m.assumed)
        assertEquals("all of it", ShortcutCall.fromText("/code-review\nall of it")!!.arguments)
        assertEquals(ShortcutCall("/code-review", "all of it", "words_sent", true), ShortcutCall.fromText("/code-review\nall of it"))
        assertEquals("words_sent", ShortcutCall.fromText("/hyper-cosmos make it glow")!!.category)
        assertEquals(ShortcutCall("/hyper-cosmos", "make it glow", "words_sent", true), ShortcutCall.fromText("/hyper-cosmos make it glow"))
        assertEquals(ShortcutCall("!", "git status", "shell_command", true), ShortcutCall.fromText("!  git status"))
        for (n in listOf("!", "! ", "hello", "/", "/Users/me/a.png look")) assertNull(ShortcutCall.fromText(n), n)
    }

    @Test fun bashLines() {
        assertEquals(ShortcutCall("!", "ls -la", "shell_command", true), ShortcutCall.fromText("  !ls -la  "))
        assertEquals(ShortcutCall("!", "echo !", "shell_command", true), ShortcutCall.fromText("!echo !"))
        assertNull(ShortcutCall.fromText(" !\t\n "))
    }

    @Test fun plainText() {
        assertNull(ShortcutCall.fromText(""))
        assertNull(ShortcutCall.fromText("   "))
        assertNull(ShortcutCall.fromText("hi /model"))
        assertNull(ShortcutCall.fromText("model"))
    }

    @Test fun eachWhitespaceSeparator() {
        for (ws in listOf(" ", "\t", "\n", "\r", "\u000C", "\u000B")) {
            val r = ShortcutCall.fromText("/effort${ws}high")
            assertEquals(ShortcutCall("/effort", "high", "local", true), r, "separator ${ws[0].code}")
        }
    }

    @Test fun restTrimmed() {
        assertEquals("high", ShortcutCall.fromText("/effort    high   ")!!.arguments)
        assertEquals("a  b", ShortcutCall.fromText("/x \t a  b \n")!!.arguments)
        assertEquals("", ShortcutCall.fromText("/x   ")!!.arguments)
        assertEquals("line one\nline two", ShortcutCall.fromText("/x\n line one\nline two\n")!!.arguments)
    }

    @Test fun mixedCaseOwnCommand() {
        assertEquals("local", ShortcutCall.fromText("/CoMpAcT keep the plan")!!.category)
        assertEquals("/CoMpAcT", ShortcutCall.fromText("/CoMpAcT keep the plan")!!.name)
        assertEquals("local", ShortcutCall.fromText("/ADD-DIR ../x")!!.category)
    }

    @Test fun everyOwnCommandIsLocal() {
        assertEquals(55, SlashOwnCommands.size)
        assertEquals(55, SlashOwnCommands.toSet().size)
        for (w in SlashOwnCommands) {
            val r = ShortcutCall.fromText("/$w some args")
            assertEquals(ShortcutCall("/$w", "some args", "local", true), r, w)
            assertEquals("local", ShortcutCall.fromText("/$w")!!.category, w)
        }
    }

    @Test fun justOutsideListIsPrompt() {
        for (w in listOf("/models", "/mode", "/init", "/review", "/clear2", "/add_dir")) {
            assertEquals("words_sent", ShortcutCall.fromText(w)!!.category, w)
        }
    }

    @Test fun nonAsciiWhitespaceDoesNotSplit() {
        // U+00A0 is not ASCII whitespace, so it stays in the first word, which then isn't a name.
        assertNull(ShortcutCall.fromText("/model\u00A0opus"))
    }
}

val SlashOwnCommands = listOf(
    "effort", "model", "compact", "clear", "reset", "new", "context", "usage", "cost", "stats",
    "config", "settings", "fast", "rename", "color", "theme", "login", "logout", "resume", "export",
    "rewind", "help", "status", "permissions", "allowed-tools", "memory", "mcp", "agents", "hooks", "doctor",
    "add-dir", "exit", "quit", "plugin", "todos", "ide", "upgrade", "output-style", "privacy-settings",
    "reload-plugins", "reload-skills", "skills", "autocompact", "rate-limit-options", "usage-credits",
    "advisor", "btw", "version", "stop", "tasks", "workflows", "loops", "focus", "bug", "feedback",
)

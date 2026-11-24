package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlashTypedTest {
    @Test fun specExamples() {
        assertEquals(CommandRun("/model", "opus", "local", true), CommandRun.typed("  /model opus "))
        val m = CommandRun.typed("/Model")!!
        assertEquals("/Model", m.name)
        assertEquals("local", m.kind)
        assertEquals("", m.args)
        assertTrue(m.guessed)
        assertEquals("all of it", CommandRun.typed("/code-review\nall of it")!!.args)
        assertEquals(CommandRun("/code-review", "all of it", "words_sent", true), CommandRun.typed("/code-review\nall of it"))
        assertEquals("words_sent", CommandRun.typed("/hyper-cosmos make it glow")!!.kind)
        assertEquals(CommandRun("/hyper-cosmos", "make it glow", "words_sent", true), CommandRun.typed("/hyper-cosmos make it glow"))
        assertEquals(CommandRun("!", "git status", "shell_command", true), CommandRun.typed("!  git status"))
        for (n in listOf("!", "! ", "hello", "/", "/Users/me/a.png look")) assertNull(CommandRun.typed(n), n)
    }

    @Test fun bashLines() {
        assertEquals(CommandRun("!", "ls -la", "shell_command", true), CommandRun.typed("  !ls -la  "))
        assertEquals(CommandRun("!", "echo !", "shell_command", true), CommandRun.typed("!echo !"))
        assertNull(CommandRun.typed(" !\t\n "))
    }

    @Test fun plainText() {
        assertNull(CommandRun.typed(""))
        assertNull(CommandRun.typed("   "))
        assertNull(CommandRun.typed("hi /model"))
        assertNull(CommandRun.typed("model"))
    }

    @Test fun eachWhitespaceSeparator() {
        for (ws in listOf(" ", "\t", "\n", "\r", "\u000C", "\u000B")) {
            val r = CommandRun.typed("/effort${ws}high")
            assertEquals(CommandRun("/effort", "high", "local", true), r, "separator ${ws[0].code}")
        }
    }

    @Test fun restTrimmed() {
        assertEquals("high", CommandRun.typed("/effort    high   ")!!.args)
        assertEquals("a  b", CommandRun.typed("/x \t a  b \n")!!.args)
        assertEquals("", CommandRun.typed("/x   ")!!.args)
        assertEquals("line one\nline two", CommandRun.typed("/x\n line one\nline two\n")!!.args)
    }

    @Test fun mixedCaseOwnCommand() {
        assertEquals("local", CommandRun.typed("/CoMpAcT keep the plan")!!.kind)
        assertEquals("/CoMpAcT", CommandRun.typed("/CoMpAcT keep the plan")!!.name)
        assertEquals("local", CommandRun.typed("/ADD-DIR ../x")!!.kind)
    }

    @Test fun everyOwnCommandIsLocal() {
        assertEquals(55, SlashOwnCommands.size)
        assertEquals(55, SlashOwnCommands.toSet().size)
        for (w in SlashOwnCommands) {
            val r = CommandRun.typed("/$w some args")
            assertEquals(CommandRun("/$w", "some args", "local", true), r, w)
            assertEquals("local", CommandRun.typed("/$w")!!.kind, w)
        }
    }

    @Test fun justOutsideListIsPrompt() {
        for (w in listOf("/models", "/mode", "/init", "/review", "/clear2", "/add_dir")) {
            assertEquals("words_sent", CommandRun.typed(w)!!.kind, w)
        }
    }

    @Test fun nonAsciiWhitespaceDoesNotSplit() {
        // U+00A0 is not ASCII whitespace, so it stays in the first word, which then isn't a name.
        assertNull(CommandRun.typed("/model\u00A0opus"))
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

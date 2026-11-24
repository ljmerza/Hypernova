package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SlashRefinedTest {
    private fun cmd(name: String, builtin: Boolean, vararg aliases: String) =
        SlashCommand(name, "", "", aliases.toList(), builtin)

    private val list = listOf(
        cmd("model", true),
        cmd("usage", true, "cost", "stats-old"),
        cmd("init", true),
        cmd("review", true),
        cmd("tally", true, "config"),
        cmd("deploy", false),
        cmd("effort", false),
        cmd("ship", false, "s"),
        cmd("hyper-cosmos", false),
    )

    @Test fun notGuessedUnchanged() {
        val r = CommandRun("/init", "", "local", guessed = false)
        assertSame(r, r.refined(list))
    }

    @Test fun bashUnchanged() {
        val r = CommandRun("!", "ls", "shell_command", guessed = true)
        assertSame(r, r.refined(list))
        val r2 = CommandRun("/init", "", "shell_command", guessed = true)
        assertSame(r2, r2.refined(list))
    }

    @Test fun nullListUnchanged() {
        val r = CommandRun.typed("/init")!!
        assertSame(r, r.refined(null))
    }

    @Test fun notInListUnchanged() {
        val r = CommandRun.typed("/nowhere x")!!
        assertSame(r, r.refined(list))
        val l = CommandRun.typed("/compact")!!
        assertSame(l, l.refined(list))
        assertSame(l, l.refined(emptyList()))
    }

    @Test fun foundByAlias() {
        val r = CommandRun("/cost", "", "words_sent", guessed = true)
        val out = r.refined(list)
        assertEquals(CommandRun("/cost", "", "local", true), out)
        val s = CommandRun("/s", "now", "local", guessed = true)
        assertEquals(CommandRun("/s", "now", "words_sent", true), s.refined(list))
    }

    @Test fun builtinOwnCommandStaysLocal() {
        val r = CommandRun.typed("/model opus")!!
        assertEquals("local", r.kind)
        assertSame(r, r.refined(list))
    }

    @Test fun builtinOwnCommandBecomesLocal() {
        val r = CommandRun("/model", "opus", "ability", guessed = true)
        assertEquals("local", r.refined(list).kind)
    }

    @Test fun builtinNotOwnBecomesPrompt() {
        val r = CommandRun("/init", "x", "local", guessed = true)
        val out = r.refined(list)
        assertEquals(CommandRun("/init", "x", "words_sent", true), out)
        val typed = CommandRun.typed("/init")!!
        assertEquals("words_sent", typed.kind)
        assertSame(typed, typed.refined(list))
    }

    @Test fun ownNameOnlyAsAlias() {
        // "tally" isn't own, but its alias "config" is, and it's built-in.
        val r = CommandRun.typed("/tally")!!
        assertEquals("words_sent", r.kind)
        val out = r.refined(list)
        assertEquals(CommandRun("/tally", "", "local", true), out)
    }

    @Test fun notBuiltinIsPrompt() {
        // "effort" is an own name, but this list's "effort" is the person's own command.
        val r = CommandRun.typed("/effort high")!!
        assertEquals("local", r.kind)
        assertEquals(CommandRun("/effort", "high", "words_sent", true), r.refined(list))
    }

    @Test fun copyKeepsFields() {
        val r = CommandRun("/Init", "a b", "local", guessed = true)
        // "/Init" isn't found: find compares names exactly.
        assertSame(r, r.refined(list))
        val r2 = CommandRun("/review", "the diff", "local", guessed = true)
        val out = r2.refined(list)
        assertNotSame(r2, out)
        assertTrue(out.guessed)
        assertEquals("/review", out.name)
        assertEquals("the diff", out.args)
        assertEquals("words_sent", out.kind)
    }

    @Test fun unknownKindRefined() {
        val r = CommandRun("/deploy", "", "weird", guessed = true)
        assertEquals("words_sent", r.refined(list).kind)
        val p = CommandRun("/deploy", "", "words_sent", guessed = true)
        assertSame(p, p.refined(list))
    }
}

package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SlashRefinedTest {
    private fun cmd(name: String, builtin: Boolean, vararg aliases: String) =
        Shortcut(name, "", "", aliases.toList(), builtin)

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
        val r = ShortcutCall("/init", "", "local", assumed = false)
        assertSame(r, r.checked(list))
    }

    @Test fun bashUnchanged() {
        val r = ShortcutCall("!", "ls", "shell_command", assumed = true)
        assertSame(r, r.checked(list))
        val r2 = ShortcutCall("/init", "", "shell_command", assumed = true)
        assertSame(r2, r2.checked(list))
    }

    @Test fun nullListUnchanged() {
        val r = ShortcutCall.fromText("/init")!!
        assertSame(r, r.checked(null))
    }

    @Test fun notInListUnchanged() {
        val r = ShortcutCall.fromText("/nowhere x")!!
        assertSame(r, r.checked(list))
        val l = ShortcutCall.fromText("/compact")!!
        assertSame(l, l.checked(list))
        assertSame(l, l.checked(emptyList()))
    }

    @Test fun foundByAlias() {
        val r = ShortcutCall("/cost", "", "words_sent", assumed = true)
        val out = r.checked(list)
        assertEquals(ShortcutCall("/cost", "", "local", true), out)
        val s = ShortcutCall("/s", "now", "local", assumed = true)
        assertEquals(ShortcutCall("/s", "now", "words_sent", true), s.checked(list))
    }

    @Test fun builtinOwnCommandStaysLocal() {
        val r = ShortcutCall.fromText("/model opus")!!
        assertEquals("local", r.category)
        assertSame(r, r.checked(list))
    }

    @Test fun builtinOwnCommandBecomesLocal() {
        val r = ShortcutCall("/model", "opus", "ability", assumed = true)
        assertEquals("local", r.checked(list).category)
    }

    @Test fun builtinNotOwnBecomesPrompt() {
        val r = ShortcutCall("/init", "x", "local", assumed = true)
        val out = r.checked(list)
        assertEquals(ShortcutCall("/init", "x", "words_sent", true), out)
        val typed = ShortcutCall.fromText("/init")!!
        assertEquals("words_sent", typed.category)
        assertSame(typed, typed.checked(list))
    }

    @Test fun ownNameOnlyAsAlias() {
        // "tally" isn't own, but its alias "config" is, and it's built-in.
        val r = ShortcutCall.fromText("/tally")!!
        assertEquals("words_sent", r.category)
        val out = r.checked(list)
        assertEquals(ShortcutCall("/tally", "", "local", true), out)
    }

    @Test fun notBuiltinIsPrompt() {
        // "effort" is an own name, but this list's "effort" is the person's own command.
        val r = ShortcutCall.fromText("/effort high")!!
        assertEquals("local", r.category)
        assertEquals(ShortcutCall("/effort", "high", "words_sent", true), r.checked(list))
    }

    @Test fun copyKeepsFields() {
        val r = ShortcutCall("/Init", "a b", "local", assumed = true)
        // "/Init" isn't found: named compares names exactly.
        assertSame(r, r.checked(list))
        val r2 = ShortcutCall("/review", "the diff", "local", assumed = true)
        val out = r2.checked(list)
        assertNotSame(r2, out)
        assertTrue(out.assumed)
        assertEquals("/review", out.name)
        assertEquals("the diff", out.arguments)
        assertEquals("words_sent", out.category)
    }

    @Test fun unknownKindRefined() {
        val r = ShortcutCall("/deploy", "", "weird", assumed = true)
        assertEquals("words_sent", r.checked(list).category)
        val p = ShortcutCall("/deploy", "", "words_sent", assumed = true)
        assertSame(p, p.checked(list))
    }
}

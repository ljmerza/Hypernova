package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** checked, named and sameShortcut. */
class TypedCommandListTest {
    private fun cmd(name: String, aliases: List<String> = emptyList(), builtin: Boolean = false) =
        Shortcut(name, "does $name", "", aliases, builtin)

    private val compact = cmd("compact", builtin = true)
    private val quitByAlias = cmd("leave", listOf("exit"), builtin = true)
    private val bundled = cmd("review", builtin = true)
    private val deploy = cmd("deploy")
    private val notBuiltinOwn = cmd("status")
    private val list = listOf(compact, quitByAlias, bundled, deploy, notBuiltinOwn)

    // ---- refined ----

    @Test fun refinedSameWhenNotGuessed() {
        val run = ShortcutCall("/compact", "", "words_sent", assumed = false)
        assertSame(run, run.checked(list))
    }

    @Test fun refinedSameWhenBash() {
        val run = ShortcutCall("!", "ls", "shell_command", assumed = true)
        assertSame(run, run.checked(list))
        val bangOtherKind = ShortcutCall("!", "ls", "words_sent", assumed = true)
        assertSame(bangOtherKind, bangOtherKind.checked(listOf(cmd("!", builtin = true))))
        val bashKind = ShortcutCall("/compact", "", "shell_command", assumed = true)
        assertSame(bashKind, bashKind.checked(list))
    }

    @Test fun refinedSameWhenListUnknown() {
        val run = ShortcutCall("/compact", "", "words_sent", assumed = true)
        assertSame(run, run.checked(null))
    }

    @Test fun refinedSameWhenNotFound() {
        val run = ShortcutCall("/nowhere", "", "local", assumed = true)
        assertSame(run, run.checked(list))
        assertSame(run, run.checked(emptyList()))
    }

    @Test fun refinedSameWhenKindAlreadyRight() {
        val local = ShortcutCall("/compact", "", "local", assumed = true)
        assertSame(local, local.checked(list))
        val prompt = ShortcutCall("/deploy", "", "words_sent", assumed = true)
        assertSame(prompt, prompt.checked(list))
    }

    @Test fun refinedBuiltinOwnCommandBecomesLocal() {
        val run = ShortcutCall("/compact", "now", "words_sent", assumed = true)
        val out = run.checked(list)
        assertNotSame(run, out)
        assertEquals(ShortcutCall("/compact", "now", "local", true), out)
    }

    @Test fun refinedFoundThroughAlias() {
        val list2 = listOf(cmd("compact", listOf("squash"), builtin = true))
        val out = ShortcutCall("/squash", "", "words_sent", assumed = true).checked(list2)
        assertEquals("local", out.category)
        assertEquals("/squash", out.name)
    }

    @Test fun refinedBuiltinNotOwnBecomesPrompt() {
        val out = ShortcutCall("/review", "", "local", assumed = true).checked(list)
        assertEquals("words_sent", out.category)
    }

    @Test fun refinedOwnNameOnlyAmongAliases() {
        val out = ShortcutCall("/leave", "", "words_sent", assumed = true).checked(list)
        assertEquals("local", out.category)
    }

    @Test fun refinedNotBuiltinIsPromptEvenWithOwnName() {
        val run = ShortcutCall("/status", "", "local", assumed = true)
        assertEquals("words_sent", run.checked(list).category)
        val deployRun = ShortcutCall("/deploy", "", "ability", assumed = true)
        assertEquals("words_sent", deployRun.checked(list).category)
    }

    @Test fun refinedUnknownKindIsCorrected() {
        val out = ShortcutCall("/compact", "", "mystery", assumed = true).checked(list)
        assertEquals("local", out.category)
    }

    @Test fun refinedOldWireKindNoLongerMatches() {
        // Protocol 1's "prompt" isn't the kind a non-own entry gets any more, so the guess is corrected.
        val run = ShortcutCall("/deploy", "", "prompt", assumed = true)
        val out = run.checked(list)
        assertNotSame(run, out)
        assertEquals("words_sent", out.category)
    }

    @Test fun refinedKeepsNameArgsAndGuessed() {
        val out = ShortcutCall("/Review", "a b\nc", "local", assumed = true)
            .checked(listOf(cmd("Review", builtin = true)))
        assertEquals("/Review", out.name)
        assertEquals("a b\nc", out.arguments)
        assertTrue(out.assumed)
        assertEquals("words_sent", out.category)
    }

    @Test fun refinedComparesOwnNamesExactly() {
        val out = ShortcutCall("/Compact", "", "local", assumed = true)
            .checked(listOf(cmd("Compact", builtin = true)))
        assertEquals("words_sent", out.category)
    }

    // ---- find ----

    @Test fun findByNameWithAndWithoutSlash() {
        assertSame(deploy, list.named("/deploy"))
        assertSame(deploy, list.named("deploy"))
    }

    @Test fun findByAlias() {
        assertSame(quitByAlias, list.named("/exit"))
        assertSame(quitByAlias, list.named("exit"))
    }

    @Test fun findNameBeatsEarlierAlias() {
        val byAlias = cmd("first", listOf("target"))
        val byName = cmd("target")
        assertSame(byName, listOf(byAlias, byName).named("/target"))
    }

    @Test fun findFirstOfEqualNames() {
        val a = cmd("dup", builtin = true)
        val b = cmd("dup")
        assertSame(a, listOf(a, b).named("dup"))
        val c = cmd("x", listOf("al"))
        val d = cmd("y", listOf("al"))
        assertSame(c, listOf(c, d).named("/al"))
    }

    @Test fun findNotFound() {
        assertNull(list.named("/nowhere"))
        assertNull(list.named("//deploy"))
        assertNull(list.named("/Deploy"))
        assertNull(emptyList<Shortcut>().named("deploy"))
    }

    // ---- sameShortcut ----

    private val report = cmd("report", listOf("stats-now"))
    private val tableList = listOf(report, cmd("deploy"))

    @Test fun sameCommandTable() {
        assertTrue(sameShortcut("/stats-now", "/report", tableList))
        assertTrue(sameShortcut("stats-now", "/report", tableList))
        assertFalse(sameShortcut("/stats-now", "/report", null))
        assertFalse(sameShortcut("/deploy", "/report", tableList))
        assertTrue(sameShortcut("/zzz", "/zzz", null))
        assertFalse(sameShortcut("/zzz", "/report", tableList))
    }

    @Test fun sameCommandEqualStringsWithList() {
        assertTrue(sameShortcut("/zzz", "/zzz", tableList))
    }

    @Test fun sameCommandSecondNotFound() {
        assertFalse(sameShortcut("/report", "/zzz", tableList))
    }
}

package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** refined, find and sameCommand. */
class TypedCommandListTest {
    private fun cmd(name: String, aliases: List<String> = emptyList(), builtin: Boolean = false) =
        SlashCommand(name, "does $name", "", aliases, builtin)

    private val compact = cmd("compact", builtin = true)
    private val quitByAlias = cmd("leave", listOf("exit"), builtin = true)
    private val bundled = cmd("review", builtin = true)
    private val deploy = cmd("deploy")
    private val notBuiltinOwn = cmd("status")
    private val list = listOf(compact, quitByAlias, bundled, deploy, notBuiltinOwn)

    // ---- refined ----

    @Test fun refinedSameWhenNotGuessed() {
        val run = CommandRun("/compact", "", "words_sent", guessed = false)
        assertSame(run, run.refined(list))
    }

    @Test fun refinedSameWhenBash() {
        val run = CommandRun("!", "ls", "shell_command", guessed = true)
        assertSame(run, run.refined(list))
        val bangOtherKind = CommandRun("!", "ls", "words_sent", guessed = true)
        assertSame(bangOtherKind, bangOtherKind.refined(listOf(cmd("!", builtin = true))))
        val bashKind = CommandRun("/compact", "", "shell_command", guessed = true)
        assertSame(bashKind, bashKind.refined(list))
    }

    @Test fun refinedSameWhenListUnknown() {
        val run = CommandRun("/compact", "", "words_sent", guessed = true)
        assertSame(run, run.refined(null))
    }

    @Test fun refinedSameWhenNotFound() {
        val run = CommandRun("/nowhere", "", "local", guessed = true)
        assertSame(run, run.refined(list))
        assertSame(run, run.refined(emptyList()))
    }

    @Test fun refinedSameWhenKindAlreadyRight() {
        val local = CommandRun("/compact", "", "local", guessed = true)
        assertSame(local, local.refined(list))
        val prompt = CommandRun("/deploy", "", "words_sent", guessed = true)
        assertSame(prompt, prompt.refined(list))
    }

    @Test fun refinedBuiltinOwnCommandBecomesLocal() {
        val run = CommandRun("/compact", "now", "words_sent", guessed = true)
        val out = run.refined(list)
        assertNotSame(run, out)
        assertEquals(CommandRun("/compact", "now", "local", true), out)
    }

    @Test fun refinedFoundThroughAlias() {
        val list2 = listOf(cmd("compact", listOf("squash"), builtin = true))
        val out = CommandRun("/squash", "", "words_sent", guessed = true).refined(list2)
        assertEquals("local", out.kind)
        assertEquals("/squash", out.name)
    }

    @Test fun refinedBuiltinNotOwnBecomesPrompt() {
        val out = CommandRun("/review", "", "local", guessed = true).refined(list)
        assertEquals("words_sent", out.kind)
    }

    @Test fun refinedOwnNameOnlyAmongAliases() {
        val out = CommandRun("/leave", "", "words_sent", guessed = true).refined(list)
        assertEquals("local", out.kind)
    }

    @Test fun refinedNotBuiltinIsPromptEvenWithOwnName() {
        val run = CommandRun("/status", "", "local", guessed = true)
        assertEquals("words_sent", run.refined(list).kind)
        val deployRun = CommandRun("/deploy", "", "ability", guessed = true)
        assertEquals("words_sent", deployRun.refined(list).kind)
    }

    @Test fun refinedUnknownKindIsCorrected() {
        val out = CommandRun("/compact", "", "mystery", guessed = true).refined(list)
        assertEquals("local", out.kind)
    }

    @Test fun refinedOldWireKindNoLongerMatches() {
        // Protocol 1's "prompt" isn't the kind a non-own entry gets any more, so the guess is corrected.
        val run = CommandRun("/deploy", "", "prompt", guessed = true)
        val out = run.refined(list)
        assertNotSame(run, out)
        assertEquals("words_sent", out.kind)
    }

    @Test fun refinedKeepsNameArgsAndGuessed() {
        val out = CommandRun("/Review", "a b\nc", "local", guessed = true)
            .refined(listOf(cmd("Review", builtin = true)))
        assertEquals("/Review", out.name)
        assertEquals("a b\nc", out.args)
        assertTrue(out.guessed)
        assertEquals("words_sent", out.kind)
    }

    @Test fun refinedComparesOwnNamesExactly() {
        val out = CommandRun("/Compact", "", "local", guessed = true)
            .refined(listOf(cmd("Compact", builtin = true)))
        assertEquals("words_sent", out.kind)
    }

    // ---- find ----

    @Test fun findByNameWithAndWithoutSlash() {
        assertSame(deploy, list.find("/deploy"))
        assertSame(deploy, list.find("deploy"))
    }

    @Test fun findByAlias() {
        assertSame(quitByAlias, list.find("/exit"))
        assertSame(quitByAlias, list.find("exit"))
    }

    @Test fun findNameBeatsEarlierAlias() {
        val byAlias = cmd("first", listOf("target"))
        val byName = cmd("target")
        assertSame(byName, listOf(byAlias, byName).find("/target"))
    }

    @Test fun findFirstOfEqualNames() {
        val a = cmd("dup", builtin = true)
        val b = cmd("dup")
        assertSame(a, listOf(a, b).find("dup"))
        val c = cmd("x", listOf("al"))
        val d = cmd("y", listOf("al"))
        assertSame(c, listOf(c, d).find("/al"))
    }

    @Test fun findNotFound() {
        assertNull(list.find("/nowhere"))
        assertNull(list.find("//deploy"))
        assertNull(list.find("/Deploy"))
        assertNull(emptyList<SlashCommand>().find("deploy"))
    }

    // ---- sameCommand ----

    private val report = cmd("report", listOf("stats-now"))
    private val tableList = listOf(report, cmd("deploy"))

    @Test fun sameCommandTable() {
        assertTrue(sameCommand("/stats-now", "/report", tableList))
        assertTrue(sameCommand("stats-now", "/report", tableList))
        assertFalse(sameCommand("/stats-now", "/report", null))
        assertFalse(sameCommand("/deploy", "/report", tableList))
        assertTrue(sameCommand("/zzz", "/zzz", null))
        assertFalse(sameCommand("/zzz", "/report", tableList))
    }

    @Test fun sameCommandEqualStringsWithList() {
        assertTrue(sameCommand("/zzz", "/zzz", tableList))
    }

    @Test fun sameCommandSecondNotFound() {
        assertFalse(sameCommand("/report", "/zzz", tableList))
    }
}

package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Change 1: the server's old kind words are now kinds this app doesn't know. */
class SlashOldWordsTest {
    private fun cmd(name: String, builtin: Boolean, vararg aliases: String) =
        Shortcut(name, "", "", aliases.toList(), builtin)

    private val list = listOf(
        cmd("model", true),
        cmd("lint-all", false),
        cmd("init", true),
    )

    @Test fun oldBashWordIsNotBash() {
        val r = ShortcutCall("/x", "", "bash")
        assertFalse(r.shell)
        assertEquals(ShortcutKind.WordsSent, r.variety)
        // drawn exactly like any unknown kind
        assertEquals(ShortcutCall("/x", "", "zzz-unknown").variety, r.variety)
    }

    @Test fun oldBashWordWithBangNameIsStillBash() {
        // "!" alone still makes a shell line, whatever the kind says
        val r = ShortcutCall("!", "ls", "bash")
        assertTrue(r.shell)
        assertEquals(ShortcutKind.ShellCommand, r.variety)
    }

    @Test fun oldSkillWordIsPrompt() {
        val r = ShortcutCall("/tidy", "", "skill")
        assertFalse(r.shell)
        assertEquals(ShortcutKind.WordsSent, r.variety)
        assertEquals(ShortcutKind.Ability, ShortcutCall("/tidy", "", "ability").variety)
    }

    @Test fun oldPromptWordIsPromptAsUnknown() {
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/tidy", "", "prompt").variety)
        assertFalse(ShortcutCall("/tidy", "", "prompt").shell)
    }

    @Test fun newBashWordIsBash() {
        val r = ShortcutCall("/x", "", "shell_command")
        assertTrue(r.shell)
        assertEquals(ShortcutKind.ShellCommand, r.variety)
    }

    @Test fun typedUsesNewWordsOnly() {
        val shell = ShortcutCall.fromText("!make test")!!
        assertEquals("shell_command", shell.category)
        assertNotEquals("bash", shell.category)
        assertTrue(shell.shell)
        val prompt = ShortcutCall.fromText("/lint-all now")!!
        assertEquals("words_sent", prompt.category)
        assertNotEquals("prompt", prompt.category)
        assertEquals("local", ShortcutCall.fromText("/model sonnet")!!.category)
    }

    @Test fun refinedTreatsOldBashWordAsNotBash() {
        // Before, kind "bash" made checked return the same object; now it's an unknown kind and is checked.
        val r = ShortcutCall("/lint-all", "", "bash", assumed = true)
        assertEquals(ShortcutCall("/lint-all", "", "words_sent", true), r.checked(list))
        val m = ShortcutCall("/model", "", "bash", assumed = true)
        assertEquals(ShortcutCall("/model", "", "local", true), m.checked(list))
        // The new word still stops refinement.
        val s = ShortcutCall("/model", "", "shell_command", assumed = true)
        assertSame(s, s.checked(list))
    }

    @Test fun refinedReplacesOldPromptWord() {
        // Before, "prompt" was already the right kind and the same object came back.
        val r = ShortcutCall("/init", "go", "prompt", assumed = true)
        assertEquals(ShortcutCall("/init", "go", "words_sent", true), r.checked(list))
        val ok = ShortcutCall("/init", "go", "words_sent", assumed = true)
        assertSame(ok, ok.checked(list))
    }

    @Test fun refinedReplacesOldSkillWord() {
        val r = ShortcutCall("/lint-all", "", "skill", assumed = true)
        assertEquals("words_sent", r.checked(list).category)
    }
}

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
        SlashCommand(name, "", "", aliases.toList(), builtin)

    private val list = listOf(
        cmd("model", true),
        cmd("lint-all", false),
        cmd("init", true),
    )

    @Test fun oldBashWordIsNotBash() {
        val r = CommandRun("/x", "", "bash")
        assertFalse(r.bash)
        assertEquals(CommandKind.Prompt, r.type)
        // drawn exactly like any unknown kind
        assertEquals(CommandRun("/x", "", "zzz-unknown").type, r.type)
    }

    @Test fun oldBashWordWithBangNameIsStillBash() {
        // "!" alone still makes a shell line, whatever the kind says
        val r = CommandRun("!", "ls", "bash")
        assertTrue(r.bash)
        assertEquals(CommandKind.Bash, r.type)
    }

    @Test fun oldSkillWordIsPrompt() {
        val r = CommandRun("/tidy", "", "skill")
        assertFalse(r.bash)
        assertEquals(CommandKind.Prompt, r.type)
        assertEquals(CommandKind.Skill, CommandRun("/tidy", "", "ability").type)
    }

    @Test fun oldPromptWordIsPromptAsUnknown() {
        assertEquals(CommandKind.Prompt, CommandRun("/tidy", "", "prompt").type)
        assertFalse(CommandRun("/tidy", "", "prompt").bash)
    }

    @Test fun newBashWordIsBash() {
        val r = CommandRun("/x", "", "shell_command")
        assertTrue(r.bash)
        assertEquals(CommandKind.Bash, r.type)
    }

    @Test fun typedUsesNewWordsOnly() {
        val shell = CommandRun.typed("!make test")!!
        assertEquals("shell_command", shell.kind)
        assertNotEquals("bash", shell.kind)
        assertTrue(shell.bash)
        val prompt = CommandRun.typed("/lint-all now")!!
        assertEquals("words_sent", prompt.kind)
        assertNotEquals("prompt", prompt.kind)
        assertEquals("local", CommandRun.typed("/model sonnet")!!.kind)
    }

    @Test fun refinedTreatsOldBashWordAsNotBash() {
        // Before, kind "bash" made refined return the same object; now it's an unknown kind and is refined.
        val r = CommandRun("/lint-all", "", "bash", guessed = true)
        assertEquals(CommandRun("/lint-all", "", "words_sent", true), r.refined(list))
        val m = CommandRun("/model", "", "bash", guessed = true)
        assertEquals(CommandRun("/model", "", "local", true), m.refined(list))
        // The new word still stops refinement.
        val s = CommandRun("/model", "", "shell_command", guessed = true)
        assertSame(s, s.refined(list))
    }

    @Test fun refinedReplacesOldPromptWord() {
        // Before, "prompt" was already the right kind and the same object came back.
        val r = CommandRun("/init", "go", "prompt", guessed = true)
        assertEquals(CommandRun("/init", "go", "words_sent", true), r.refined(list))
        val ok = CommandRun("/init", "go", "words_sent", guessed = true)
        assertSame(ok, ok.refined(list))
    }

    @Test fun refinedReplacesOldSkillWord() {
        val r = CommandRun("/lint-all", "", "skill", guessed = true)
        assertEquals("words_sent", r.refined(list).kind)
    }
}

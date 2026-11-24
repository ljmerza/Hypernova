package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlashRunTest {
    @Test fun bashByKind() {
        val r = CommandRun("/x", "", "shell_command")
        assertTrue(r.bash)
        assertEquals(CommandKind.Bash, r.type)
    }

    @Test fun bashByBangNameWithOtherKind() {
        val r = CommandRun("!", "ls", "words_sent")
        assertTrue(r.bash)
        assertEquals(CommandKind.Bash, r.type)
        val l = CommandRun("!", "ls", "local")
        assertEquals(CommandKind.Bash, l.type)
    }

    @Test fun typeLocal() {
        val r = CommandRun("/model", "opus", "local")
        assertFalse(r.bash)
        assertEquals(CommandKind.Local, r.type)
    }

    @Test fun typeSkill() {
        assertEquals(CommandKind.Skill, CommandRun("/s", "", "ability").type)
        assertFalse(CommandRun("/s", "", "ability").bash)
    }

    @Test fun typePrompt() {
        assertEquals(CommandKind.Prompt, CommandRun("/p", "", "words_sent").type)
    }

    @Test fun typeUnknownKindIsPrompt() {
        val r = CommandRun("/p", "", "mystery")
        assertFalse(r.bash)
        assertEquals(CommandKind.Prompt, r.type)
        assertEquals(CommandKind.Prompt, CommandRun("/p", "", "").type)
        assertEquals(CommandKind.Prompt, CommandRun("/p", "", "Local").type)
    }

    @Test fun bare() {
        assertEquals("telegram:access", CommandRun("/telegram:access", "", "words_sent").bare)
        assertEquals("!", CommandRun("!", "ls", "shell_command").bare)
        assertEquals("model", CommandRun("model", "", "local").bare)
        assertEquals("/x", CommandRun("//x", "", "local").bare)
    }

    @Test fun computedPropertiesAreNotFields() {
        assertEquals(CommandRun("/a", "b", "local"), CommandRun("/a", "b", "local", false))
        assertFalse(CommandRun("/a", "b", "local").guessed)
    }
}

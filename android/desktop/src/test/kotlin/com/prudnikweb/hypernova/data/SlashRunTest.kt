package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlashRunTest {
    @Test fun bashByKind() {
        val r = ShortcutCall("/x", "", "shell_command")
        assertTrue(r.shell)
        assertEquals(ShortcutKind.ShellCommand, r.variety)
    }

    @Test fun bashByBangNameWithOtherKind() {
        val r = ShortcutCall("!", "ls", "words_sent")
        assertTrue(r.shell)
        assertEquals(ShortcutKind.ShellCommand, r.variety)
        val l = ShortcutCall("!", "ls", "local")
        assertEquals(ShortcutKind.ShellCommand, l.variety)
    }

    @Test fun typeLocal() {
        val r = ShortcutCall("/model", "opus", "local")
        assertFalse(r.shell)
        assertEquals(ShortcutKind.Native, r.variety)
    }

    @Test fun typeSkill() {
        assertEquals(ShortcutKind.Ability, ShortcutCall("/s", "", "ability").variety)
        assertFalse(ShortcutCall("/s", "", "ability").shell)
    }

    @Test fun typePrompt() {
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/p", "", "words_sent").variety)
    }

    @Test fun typeUnknownKindIsPrompt() {
        val r = ShortcutCall("/p", "", "mystery")
        assertFalse(r.shell)
        assertEquals(ShortcutKind.WordsSent, r.variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/p", "", "").variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/p", "", "Local").variety)
    }

    @Test fun bare() {
        assertEquals("telegram:access", ShortcutCall("/telegram:access", "", "words_sent").plainName)
        assertEquals("!", ShortcutCall("!", "ls", "shell_command").plainName)
        assertEquals("model", ShortcutCall("model", "", "local").plainName)
        assertEquals("/x", ShortcutCall("//x", "", "local").plainName)
    }

    @Test fun computedPropertiesAreNotFields() {
        assertEquals(ShortcutCall("/a", "b", "local"), ShortcutCall("/a", "b", "local", false))
        assertFalse(ShortcutCall("/a", "b", "local").assumed)
    }
}

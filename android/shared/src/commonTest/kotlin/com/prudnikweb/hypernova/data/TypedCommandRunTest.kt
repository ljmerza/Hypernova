package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The computed properties of ShortcutCall: shell, variety, plainName. */
class TypedCommandRunTest {
    @Test fun bashIsTrueForKindBash() {
        assertTrue(ShortcutCall("!", "ls", "shell_command").shell)
        assertTrue(ShortcutCall("/x", "", "shell_command").shell)
    }

    @Test fun bashIsTrueForBangWhateverTheKind() {
        assertTrue(ShortcutCall("!", "ls", "words_sent").shell)
        assertTrue(ShortcutCall("!", "ls", "local").shell)
        assertTrue(ShortcutCall("!", "ls", "mystery").shell)
    }

    @Test fun bashIsFalseOtherwise() {
        assertFalse(ShortcutCall("/deploy", "", "words_sent").shell)
        assertFalse(ShortcutCall("/compact", "", "local").shell)
        assertFalse(ShortcutCall("/x", "", "ability").shell)
        assertFalse(ShortcutCall("/x", "", "SHELL_COMMAND").shell)
    }

    @Test fun typeForEveryKind() {
        assertEquals(ShortcutKind.ShellCommand, ShortcutCall("!", "ls", "shell_command").variety)
        assertEquals(ShortcutKind.ShellCommand, ShortcutCall("/x", "", "shell_command").variety)
        assertEquals(ShortcutKind.Native, ShortcutCall("/compact", "", "local").variety)
        assertEquals(ShortcutKind.Ability, ShortcutCall("/x", "", "ability").variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/x", "", "words_sent").variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/x", "", "mystery").variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/x", "", "").variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/x", "", "Local").variety)
    }

    @Test fun typeIsBashForBangWithAnotherKind() {
        assertEquals(ShortcutKind.ShellCommand, ShortcutCall("!", "ls", "local").variety)
        assertEquals(ShortcutKind.ShellCommand, ShortcutCall("!", "ls", "ability").variety)
        assertEquals(ShortcutKind.ShellCommand, ShortcutCall("!", "ls", "words_sent").variety)
        assertEquals(ShortcutKind.ShellCommand, ShortcutCall("!", "ls", "mystery").variety)
    }

    @Test fun bareTakesOffOneSlash() {
        assertEquals("deploy", ShortcutCall("/deploy", "", "words_sent").plainName)
        assertEquals("team:notes", ShortcutCall("/team:notes", "", "words_sent").plainName)
    }

    @Test fun bareWithoutSlashIsTheName() {
        assertEquals("deploy", ShortcutCall("deploy", "", "words_sent").plainName)
        assertEquals("!", ShortcutCall("!", "ls", "shell_command").plainName)
        assertEquals("", ShortcutCall("", "", "words_sent").plainName)
    }

    @Test fun bareWithTwoSlashesKeepsOne() {
        assertEquals("/deploy", ShortcutCall("//deploy", "", "words_sent").plainName)
    }

    @Test fun oldWireKindWordsAreNoLongerRead() {
        // Protocol 1's kind words now count as unknown kinds: no shell line, drawn as a prompt.
        assertFalse(ShortcutCall("/x", "", "bash").shell)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/x", "", "bash").variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/x", "", "skill").variety)
        assertEquals(ShortcutKind.WordsSent, ShortcutCall("/x", "", "prompt").variety)
        assertEquals(ShortcutKind.Native, ShortcutCall("/x", "", "local").variety)
    }

    @Test fun guessedDefaultsToFalse() {
        assertFalse(ShortcutCall("/x", "", "words_sent").assumed)
    }
}

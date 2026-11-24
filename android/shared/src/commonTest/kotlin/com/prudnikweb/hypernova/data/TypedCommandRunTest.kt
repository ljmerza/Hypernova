package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The computed properties of CommandRun: bash, type, bare. */
class TypedCommandRunTest {
    @Test fun bashIsTrueForKindBash() {
        assertTrue(CommandRun("!", "ls", "shell_command").bash)
        assertTrue(CommandRun("/x", "", "shell_command").bash)
    }

    @Test fun bashIsTrueForBangWhateverTheKind() {
        assertTrue(CommandRun("!", "ls", "words_sent").bash)
        assertTrue(CommandRun("!", "ls", "local").bash)
        assertTrue(CommandRun("!", "ls", "mystery").bash)
    }

    @Test fun bashIsFalseOtherwise() {
        assertFalse(CommandRun("/deploy", "", "words_sent").bash)
        assertFalse(CommandRun("/compact", "", "local").bash)
        assertFalse(CommandRun("/x", "", "ability").bash)
        assertFalse(CommandRun("/x", "", "SHELL_COMMAND").bash)
    }

    @Test fun typeForEveryKind() {
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "shell_command").type)
        assertEquals(CommandKind.Bash, CommandRun("/x", "", "shell_command").type)
        assertEquals(CommandKind.Local, CommandRun("/compact", "", "local").type)
        assertEquals(CommandKind.Skill, CommandRun("/x", "", "ability").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "words_sent").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "mystery").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "Local").type)
    }

    @Test fun typeIsBashForBangWithAnotherKind() {
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "local").type)
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "ability").type)
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "words_sent").type)
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "mystery").type)
    }

    @Test fun bareTakesOffOneSlash() {
        assertEquals("deploy", CommandRun("/deploy", "", "words_sent").bare)
        assertEquals("team:notes", CommandRun("/team:notes", "", "words_sent").bare)
    }

    @Test fun bareWithoutSlashIsTheName() {
        assertEquals("deploy", CommandRun("deploy", "", "words_sent").bare)
        assertEquals("!", CommandRun("!", "ls", "shell_command").bare)
        assertEquals("", CommandRun("", "", "words_sent").bare)
    }

    @Test fun bareWithTwoSlashesKeepsOne() {
        assertEquals("/deploy", CommandRun("//deploy", "", "words_sent").bare)
    }

    @Test fun oldWireKindWordsAreNoLongerRead() {
        // Protocol 1's kind words now count as unknown kinds: no shell line, drawn as a prompt.
        assertFalse(CommandRun("/x", "", "bash").bash)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "bash").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "skill").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "prompt").type)
        assertEquals(CommandKind.Local, CommandRun("/x", "", "local").type)
    }

    @Test fun guessedDefaultsToFalse() {
        assertFalse(CommandRun("/x", "", "words_sent").guessed)
    }
}

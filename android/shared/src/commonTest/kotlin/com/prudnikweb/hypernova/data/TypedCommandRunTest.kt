package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The computed properties of CommandRun: bash, type, bare. */
class TypedCommandRunTest {
    @Test fun bashIsTrueForKindBash() {
        assertTrue(CommandRun("!", "ls", "bash").bash)
        assertTrue(CommandRun("/x", "", "bash").bash)
    }

    @Test fun bashIsTrueForBangWhateverTheKind() {
        assertTrue(CommandRun("!", "ls", "prompt").bash)
        assertTrue(CommandRun("!", "ls", "local").bash)
        assertTrue(CommandRun("!", "ls", "mystery").bash)
    }

    @Test fun bashIsFalseOtherwise() {
        assertFalse(CommandRun("/deploy", "", "prompt").bash)
        assertFalse(CommandRun("/compact", "", "local").bash)
        assertFalse(CommandRun("/x", "", "skill").bash)
        assertFalse(CommandRun("/x", "", "BASH").bash)
    }

    @Test fun typeForEveryKind() {
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "bash").type)
        assertEquals(CommandKind.Bash, CommandRun("/x", "", "bash").type)
        assertEquals(CommandKind.Local, CommandRun("/compact", "", "local").type)
        assertEquals(CommandKind.Skill, CommandRun("/x", "", "skill").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "prompt").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "mystery").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "").type)
        assertEquals(CommandKind.Prompt, CommandRun("/x", "", "Local").type)
    }

    @Test fun typeIsBashForBangWithAnotherKind() {
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "local").type)
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "skill").type)
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "prompt").type)
        assertEquals(CommandKind.Bash, CommandRun("!", "ls", "mystery").type)
    }

    @Test fun bareTakesOffOneSlash() {
        assertEquals("deploy", CommandRun("/deploy", "", "prompt").bare)
        assertEquals("team:notes", CommandRun("/team:notes", "", "prompt").bare)
    }

    @Test fun bareWithoutSlashIsTheName() {
        assertEquals("deploy", CommandRun("deploy", "", "prompt").bare)
        assertEquals("!", CommandRun("!", "ls", "bash").bare)
        assertEquals("", CommandRun("", "", "prompt").bare)
    }

    @Test fun bareWithTwoSlashesKeepsOne() {
        assertEquals("/deploy", CommandRun("//deploy", "", "prompt").bare)
    }

    @Test fun guessedDefaultsToFalse() {
        assertFalse(CommandRun("/x", "", "prompt").guessed)
    }
}

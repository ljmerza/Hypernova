package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelWordsSameTest {
    @Test fun familyTable() {
        assertEquals("Sonnet", LlmNames.line("Sonnet 4.6 1M"))
        assertEquals("Haiku", LlmNames.line("claude-haiku-4-5-20251001"))
        assertEquals("Opus", LlmNames.line("vendor/claude-opus-4.1"))
        assertEquals("devstral", LlmNames.line("mistral/devstral-2"))
        assertNull(LlmNames.line("haiku"))
        assertNull(LlmNames.line("qwen3-coder"))
    }

    @Test fun familyMore() {
        assertEquals("haiku", LlmNames.line("haiku[1m]"))
        assertEquals("Fable", LlmNames.line("claude-3-fable"))
        assertEquals("llama", LlmNames.line("org/team/llama-4:latest"))
        assertEquals("gpt", LlmNames.line("gpt-5-codex"))
        assertNull(LlmNames.line("-4"))
        assertNull(LlmNames.line(""))
        assertNull(LlmNames.line("   "))
        assertNull(LlmNames.line("claude-"))
        assertEquals("My", LlmNames.line("My model-2"))
    }

    @Test fun keyTable() {
        assertEquals("opus-4-1", LlmNames.rank("vendor/claude-opus-4.1"))
        assertEquals("opus-4-1", LlmNames.rank("claude-opus-4-1-20250805[1m]"))
        assertEquals("haiku", LlmNames.rank("Haiku"))
        assertEquals("2-1-haiku", LlmNames.rank("claude-2-1-haiku-20240101"))
        assertEquals("", LlmNames.rank("claude-"))
    }

    @Test fun keyMore() {
        assertEquals("sonnet-4-6", LlmNames.rank("  A/B/CLAUDE-SONNET-4.6[1M]  "))
        assertEquals("haiku-4-5-2025100", LlmNames.rank("claude-haiku-4-5-2025100"))
        assertEquals("", LlmNames.rank("team/"))
        assertEquals("haiku 4-5", LlmNames.rank("Haiku 4.5"))
    }

    @Test fun sameTable() {
        assertTrue(LlmNames.alike("vendor/claude-opus-4.1", "claude-opus-4-1-20250805"))
        assertTrue(LlmNames.alike("haiku", "claude-haiku-4-5[1m]"))
        assertTrue(LlmNames.alike("claude-haiku-4-5", "HAIKU"))
        assertFalse(LlmNames.alike("haiku", "claude-opus-4-1"))
        assertFalse(LlmNames.alike("claude-haiku-4-5", "claude-haiku-3-5"))
        assertFalse(LlmNames.alike("haiku", "haikus-1"))
        assertFalse(LlmNames.alike("opus", null))
        assertFalse(LlmNames.alike(" ", " "))
    }

    @Test fun sameIsSymmetric() {
        val ids = listOf(
            "vendor/claude-opus-4.1", "claude-opus-4-1-20250805", "haiku", "claude-haiku-4-5[1m]", "HAIKU",
            "claude-opus-4-1", "claude-haiku-3-5", "haikus-1", "opus", " ", "", "claude-", "sonnet", "claude-3-5-sonnet",
        )
        for (a in ids) for (b in ids) {
            assertEquals("$a / $b", LlmNames.alike(a, b), LlmNames.alike(b, a))
        }
        assertEquals(LlmNames.alike(null, "opus"), LlmNames.alike("opus", null))
        assertFalse(LlmNames.alike(null, null))
    }

    @Test fun anIdAgainstItself() {
        for (id in listOf("haiku", "claude-haiku-4-5", "vendor/claude-opus-4.1", "Haiku 4.5", "mistral/devstral-2")) {
            assertTrue(id, LlmNames.alike(id, id))
        }
        assertFalse(LlmNames.alike("claude-", "claude-"))
        assertFalse(LlmNames.alike("", ""))
    }

    @Test fun aliasRules() {
        assertTrue(LlmNames.alike("opus", "opus-4"))
        assertFalse(LlmNames.alike("opus4", "opus4-1"))
        assertFalse(LlmNames.alike("haiku", "claude-3-haiku"))
        assertFalse(LlmNames.alike("haiku", "haikux"))
        assertTrue(LlmNames.alike("Sonnet[1m]", "claude-sonnet-4-6"))
    }
}

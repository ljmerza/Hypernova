package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelWordsSameTest {
    @Test fun familyTable() {
        assertEquals("Sonnet", ModelNames.family("Sonnet 4.6 1M"))
        assertEquals("Haiku", ModelNames.family("claude-haiku-4-5-20251001"))
        assertEquals("Opus", ModelNames.family("vendor/claude-opus-4.1"))
        assertEquals("devstral", ModelNames.family("mistral/devstral-2"))
        assertNull(ModelNames.family("haiku"))
        assertNull(ModelNames.family("qwen3-coder"))
    }

    @Test fun familyMore() {
        assertEquals("haiku", ModelNames.family("haiku[1m]"))
        assertEquals("Fable", ModelNames.family("claude-3-fable"))
        assertEquals("llama", ModelNames.family("org/team/llama-4:latest"))
        assertEquals("gpt", ModelNames.family("gpt-5-codex"))
        assertNull(ModelNames.family("-4"))
        assertNull(ModelNames.family(""))
        assertNull(ModelNames.family("   "))
        assertNull(ModelNames.family("claude-"))
        assertEquals("My", ModelNames.family("My model-2"))
    }

    @Test fun keyTable() {
        assertEquals("opus-4-1", ModelNames.key("vendor/claude-opus-4.1"))
        assertEquals("opus-4-1", ModelNames.key("claude-opus-4-1-20250805[1m]"))
        assertEquals("haiku", ModelNames.key("Haiku"))
        assertEquals("2-1-haiku", ModelNames.key("claude-2-1-haiku-20240101"))
        assertEquals("", ModelNames.key("claude-"))
    }

    @Test fun keyMore() {
        assertEquals("sonnet-4-6", ModelNames.key("  A/B/CLAUDE-SONNET-4.6[1M]  "))
        assertEquals("haiku-4-5-2025100", ModelNames.key("claude-haiku-4-5-2025100"))
        assertEquals("", ModelNames.key("team/"))
        assertEquals("haiku 4-5", ModelNames.key("Haiku 4.5"))
    }

    @Test fun sameTable() {
        assertTrue(ModelNames.same("vendor/claude-opus-4.1", "claude-opus-4-1-20250805"))
        assertTrue(ModelNames.same("haiku", "claude-haiku-4-5[1m]"))
        assertTrue(ModelNames.same("claude-haiku-4-5", "HAIKU"))
        assertFalse(ModelNames.same("haiku", "claude-opus-4-1"))
        assertFalse(ModelNames.same("claude-haiku-4-5", "claude-haiku-3-5"))
        assertFalse(ModelNames.same("haiku", "haikus-1"))
        assertFalse(ModelNames.same("opus", null))
        assertFalse(ModelNames.same(" ", " "))
    }

    @Test fun sameIsSymmetric() {
        val ids = listOf(
            "vendor/claude-opus-4.1", "claude-opus-4-1-20250805", "haiku", "claude-haiku-4-5[1m]", "HAIKU",
            "claude-opus-4-1", "claude-haiku-3-5", "haikus-1", "opus", " ", "", "claude-", "sonnet", "claude-3-5-sonnet",
        )
        for (a in ids) for (b in ids) {
            assertEquals("$a / $b", ModelNames.same(a, b), ModelNames.same(b, a))
        }
        assertEquals(ModelNames.same(null, "opus"), ModelNames.same("opus", null))
        assertFalse(ModelNames.same(null, null))
    }

    @Test fun anIdAgainstItself() {
        for (id in listOf("haiku", "claude-haiku-4-5", "vendor/claude-opus-4.1", "Haiku 4.5", "mistral/devstral-2")) {
            assertTrue(id, ModelNames.same(id, id))
        }
        assertFalse(ModelNames.same("claude-", "claude-"))
        assertFalse(ModelNames.same("", ""))
    }

    @Test fun aliasRules() {
        assertTrue(ModelNames.same("opus", "opus-4"))
        assertFalse(ModelNames.same("opus4", "opus4-1"))
        assertFalse(ModelNames.same("haiku", "claude-3-haiku"))
        assertFalse(ModelNames.same("haiku", "haikux"))
        assertTrue(ModelNames.same("Sonnet[1m]", "claude-sonnet-4-6"))
    }
}

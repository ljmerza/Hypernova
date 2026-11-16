package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelWordsChipTest {
    private fun chip(model: String, expected: String) = assertEquals("chip(\"$model\")", expected, ModelNames.chip(model))

    @Test fun specTable() {
        chip("haiku", "haiku")
        chip("Haiku 4.5", "Haiku 4.5")
        chip("claude-haiku-4-5-20251001", "Haiku 4.5")
        chip("vendor/claude-opus-4.1", "Opus 4.1")
        chip("CLAUDE-SONNET-4-6[1M]", "Sonnet 4.6 1M")
        chip("claude-2-1-haiku-20240101", "Haiku 2.1")
        chip("claude-3-fable", "Fable 3")
        chip("mistral/devstral-2", "devstral-2")
        chip("org/team/llama-4:latest", "llama-4:latest")
        chip(" haiku[1M]", "haiku 1M")
        chip("claude-opus-4-123", "opus-4-123")
        chip("claude-", "claude-")
        chip("team/", "team/")
        chip("   ", "")
    }

    @Test fun onlyTheLastSlashCounts() {
        chip("a/b/c/claude-haiku-4-5", "Haiku 4.5")
        chip("a//b/qwen3-coder", "qwen3-coder")
        chip("bedrock/us/claude-sonnet-4-5-20250929[1m]", "Sonnet 4.5 1M")
        chip("a/b/", "a/b/")
    }

    @Test fun millionMarkInEachCaseOnlyAtTheEnd() {
        chip("claude-opus-4-1[1m]", "Opus 4.1 1M")
        chip("claude-opus-4-1[1M]", "Opus 4.1 1M")
        chip("opus[1m]", "opus 1M")
        chip("claude-opus-4-1[1m]-x", "opus-4-1[1m]-x")
        chip("[1m]claude-opus-4-1", "[1m]claude-opus-4-1")
        chip("  claude-haiku-4-5[1m]  ", "Haiku 4.5 1M")
    }

    @Test fun claudePrefixInAnyCase() {
        chip("Claude-haiku-4", "Haiku 4")
        chip("CLAUDE-haiku-4", "Haiku 4")
        chip("claude-custom", "custom")
        chip("claudeopus-4", "claudeopus-4")
        chip("CLAUDE-", "CLAUDE-")
    }

    @Test fun releaseDateIsExactlyEightDigits() {
        chip("claude-haiku-4-5-20251001", "Haiku 4.5")
        chip("claude-haiku-4-5-2025100", "haiku-4-5-2025100")
        chip("claude-haiku-4-5-202510011", "haiku-4-5-202510011")
        chip("my-model-20250101", "my-model")
        chip("model20250101", "model20250101")
    }

    @Test fun familyFirstForms() {
        chip("claude-opus-4", "Opus 4")
        chip("claude-opus-4-1", "Opus 4.1")
        chip("claude-opus-4.1", "Opus 4.1")
        chip("opus-4", "Opus 4")
        chip("sonnet-4-5", "Sonnet 4.5")
        chip("claude-sonnet-10-12", "Sonnet 10.12")
        chip("claude-opus-4..1", "opus-4..1")
        chip("claude-opus-4-1-2", "opus-4-1-2")
        chip("claude-opus4", "opus4")
    }

    @Test fun versionFirstForms() {
        chip("claude-3-haiku", "Haiku 3")
        chip("claude-3-5-sonnet", "Sonnet 3.5")
        chip("claude-3.5-sonnet-20240620", "Sonnet 3.5")
        chip("claude-3-123-sonnet", "3-123-sonnet")
        chip("12-34-opus", "Opus 12.34")
    }

    @Test fun eachFamilyAndCapitals() {
        chip("claude-opus-5", "Opus 5")
        chip("claude-sonnet-5", "Sonnet 5")
        chip("claude-haiku-5", "Haiku 5")
        chip("claude-fable-5-2", "Fable 5.2")
        chip("claude-HAIKU-4-5", "Haiku 4.5")
        chip("claude-hAiKu-4-5", "Haiku 4.5")
        chip("claude-3-OPUS", "Opus 3")
        chip("claude-poet-4-5", "poet-4-5")
    }

    @Test fun oneAndTwoDigitMinor() {
        chip("claude-haiku-4-5", "Haiku 4.5")
        chip("claude-haiku-4-55", "Haiku 4.55")
        chip("claude-haiku-4-555", "haiku-4-555")
    }

    @Test fun nothingLeftGivesTheTrimmedInput() {
        chip("", "")
        chip("  team/  ", "team/")
        chip("x/[1m]", "x/[1m]")
        chip("-20250101", "-20250101")
    }
}

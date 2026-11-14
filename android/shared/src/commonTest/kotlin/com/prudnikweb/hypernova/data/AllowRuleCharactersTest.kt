package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Security rules 2 and 3: exactly as it will run, characters judged whole (by code point).
 * Each refused character sits between ordinary letters, so only the character itself can refuse it.
 */
class AllowRuleCharactersTest {
    private fun around(cp: Int) = "ls a" + String(Character.toChars(cp)) + "b"
    private fun refused(cp: Int) = assertNull(AllowRule.exactText(around(cp)))
    private fun allowed(cp: Int) = around(cp).let { assertEquals(it, AllowRule.exactText(it)) }

    // ---- refused ----

    @Test fun securityRule2RefusesTab() = refused(0x09)
    @Test fun securityRule2RefusesCarriageReturn() = refused(0x0D)
    @Test fun securityRule2RefusesEscape() = refused(0x1B)
    @Test fun securityRule2RefusesNul() = refused(0x00)
    @Test fun securityRule2RefusesDelete() = refused(0x7F)
    @Test fun securityRule2RefusesNextLineC1Control() = refused(0x85)
    @Test fun securityRule2RefusesZeroWidthSpace() = refused(0x200B)
    @Test fun securityRule2RefusesZeroWidthJoiner() = refused(0x200D)
    @Test fun securityRule2RefusesRightToLeftOverride() = refused(0x202E)
    @Test fun securityRule2RefusesLeftToRightEmbedding() = refused(0x202A)
    @Test fun securityRule2RefusesLeftToRightIsolate() = refused(0x2066)
    @Test fun securityRule2RefusesPopDirectionalIsolate() = refused(0x2069)
    @Test fun securityRule2RefusesSoftHyphen() = refused(0x00AD)
    @Test fun securityRule2RefusesByteOrderMark() = refused(0xFEFF)
    @Test fun securityRule3RefusesTagCharacterBeyondBmp() = refused(0xE0041)
    @Test fun securityRule2RefusesLineSeparator() = refused(0x2028)
    @Test fun securityRule2RefusesParagraphSeparator() = refused(0x2029)
    @Test fun securityRule2RefusesCombiningAcute() = refused(0x0301)
    @Test fun securityRule2RefusesVariationSelector16() = refused(0xFE0F)
    @Test fun securityRule2RefusesEnclosingCircleBackslash() = refused(0x20E0)
    @Test fun securityRule2RefusesEnclosingKeycap() = refused(0x20DD)
    @Test fun securityRule2RefusesPrivateUse() = refused(0xE000)
    @Test fun securityRule3RefusesSupplementaryPrivateUse() = refused(0xF0000)
    @Test fun securityRule2RefusesUnassignedCodePoint() = refused(0x0378)
    @Test fun securityRule3RefusesUnassignedSupplementaryCodePoint() = refused(0x2FFFE)
    @Test fun securityRule2RefusesHebrewLetter() = refused(0x05D0)
    @Test fun securityRule2RefusesArabicLetter() = refused(0x0627)
    @Test fun securityRule3RefusesRightToLeftLetterBeyondBmp() = refused(0x10800)
    @Test fun securityRule2RefusesHangulChoseongFiller() = refused(0x115F)
    @Test fun securityRule2RefusesHangulJungseongFiller() = refused(0x1160)
    @Test fun securityRule2RefusesHangulFiller() = refused(0x3164)
    @Test fun securityRule2RefusesHalfwidthHangulFiller() = refused(0xFFA0)

    @Test
    fun securityRule3RefusesLoneHighSurrogate() {
        assertNull(AllowRule.exactText("ls a\uD83Db"))
        assertNull(AllowRule.exactText("ls a\uD83D"))
    }

    @Test
    fun securityRule3RefusesLoneLowSurrogate() {
        assertNull(AllowRule.exactText("ls a\uDE42b"))
        assertNull(AllowRule.exactText("\uDE42ls"))
    }

    @Test
    fun securityRule3SurrogatesReversedAreRefused() {
        // Low then high: two lone surrogates, not a pair.
        assertNull(AllowRule.exactText("ls \uDE42\uD83D"))
    }

    @Test
    fun securityRule3TagCharacterIsJudgedAsItselfNotItsHalves() {
        // U+E0041 is a high and a low surrogate in UTF-16; neither half is "unassigned" on its own terms,
        // but the code point is a format character.
        val tag = String(Character.toChars(0xE0041))
        assertEquals(2, tag.length)
        assertNull(AllowRule.exactText("git push$tag"))
    }

    // ---- allowed ----

    @Test fun securityRule2AllowsLineBreak() = allowed(0x0A)
    @Test fun securityRule3AllowsEmojiBeyondBmp() = allowed(0x1F642)
    @Test fun securityRule2AllowsNoBreakSpace() = allowed(0x00A0)
    @Test fun securityRule2AllowsPrecomposedEAcute() = allowed(0x00E9)
    @Test fun securityRule2AllowsCjk() = allowed(0x4E2D)
    @Test fun securityRule3AllowsCjkBeyondBmp() = allowed(0x20000)
    @Test fun securityRule2AllowsSpacingCombiningMark() = allowed(0x0903)
    @Test fun securityRule2AllowsSymbols() = allowed(0x2192)

    @Test
    fun securityRule2AllowsOrdinaryCommandText() {
        val text = "grep -rn \"café 中文 🙂\" src/ | sort -u > out.txt && echo 'done!'\n# ok ~ ^ % @ [x] {y}"
        assertEquals(text, AllowRule.exactText(text))
    }

    @Test
    fun securityRule2ExactTextReturnsTheTextUntrimmed() {
        assertEquals("  ls  ", AllowRule.exactText("  ls  "))
        assertEquals("\nls\n", AllowRule.exactText("\nls\n"))
    }

    @Test
    fun securityRule2RefusesTextMaskingWouldChange() {
        assertNull(AllowRule.exactText("curl -u admin:hunter2 https://x.com"))
        assertNull(AllowRule.exactText("echo sk-abcdefghijklmnopqrstuvwxyz"))
        assertNull(AllowRule.exactText("export DB_PASSWORD=x"))
        assertNull(AllowRule.exactText("git checkout 3f2a9c0d1e4b5a6978c0d1e2f3a4b5c6d7e8f9a0"))
        assertEquals("export DB_PASSWORD=\$PGPASS", AllowRule.exactText("export DB_PASSWORD=\$PGPASS"))
    }
}

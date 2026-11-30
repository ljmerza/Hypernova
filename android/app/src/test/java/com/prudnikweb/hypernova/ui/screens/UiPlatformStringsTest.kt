package com.prudnikweb.hypernova.ui.screens

import com.prudnikweb.hypernova.ui.AndroidUiPlatform

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.prudnikweb.hypernova.data.IdentityText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The shared screens' words on the phone can tell a time (owner's crash, 2026-11-14: opening a session a usage limit
 * had stopped). The prompt box's hint says when the limit resets ("Paused until 3:00"); the strings the shared screens
 * got were built from Resources alone, and a clock's words need the Context's 12/24-hour choice, so it threw.
 */
@RunWith(RobolectricTestRunner::class)
class UiPlatformStringsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theSharedScreensStringsCanTellATime() {
        var soon: String? = null
        var later: String? = null
        rule.setContent {
            val words = AndroidUiPlatform.words.strings()
            val now = System.currentTimeMillis()
            soon = IdentityText.timeText(words, now + 2 * 3_600_000L, now)
            later = IdentityText.timeText(words, now + 3 * 86_400_000L, now)
        }
        rule.waitForIdle()
        assertTrue("a time within the day", !soon.isNullOrBlank())
        assertTrue("a day and a time", !later.isNullOrBlank())
    }
}

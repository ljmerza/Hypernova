package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import io.github.ljmerza.nebrio.data.QueuedStart
import io.github.ljmerza.nebrio.ui.screens.AppSpy
import io.github.ljmerza.nebrio.ui.screens.Harness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The starts that wait in the server's queue (owner, 2026-12-20; docs/PROTOCOL.md, "The queue"), as rows on the phone's own target:
 * the part is one for both apps (`ui/home/QueuedStarts.kt`), so this holds that the phone draws it with its own words: each says "queued,
 * 2nd, in <folder>" and has Remove. The phone's Sessions list doesn't draw them yet (docs/PLATFORMS.md); the desktop's does, through its
 * real screen (`QueuedStartsTest` in `:desktop`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueuedStartsPhoneTest {
    @get:Rule val rule = createComposeRule()

    private val starts = listOf(
        QueuedStart("q-first1", "/home/me/Projects/parser", "Tidy the parser", 1_800_000_000_000L, 1),
        QueuedStart("q-second", "/home/me/Projects/docs", "Write the install guide", 1_800_000_000_000L, 2),
    )

    @Test fun eachRowSaysItsPlaceAndRemoveTakesThatOneOut() {
        val removed = mutableListOf<String>()
        rule.setContent {
            Harness(AppSpy()) { LazyColumn { queuedStartItems(starts, { removed += it.id }) } }
        }
        rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasText("queued, 1st, in parser", substring = true)).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodes(hasText("queued, 2nd, in docs", substring = true)).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodes(hasText("Tidy the parser", substring = true)).fetchSemanticsNodes().isNotEmpty())
        val remove = rule.onAllNodes(hasText("Remove") and hasClickAction())
        assertEquals(2, remove.fetchSemanticsNodes().size)
        remove[1].performClick()
        assertEquals(listOf("q-second"), removed)
    }
}

package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Attention
import com.prudnikweb.hypernova.ui.components.AttentionStore
import com.prudnikweb.hypernova.ui.session.SessionScreen
import com.prudnikweb.hypernova.ui.home.TIPS_CARD
import com.prudnikweb.hypernova.ui.tips.Tips
import com.prudnikweb.hypernova.ui.home.TipsNoteCard
import com.prudnikweb.hypernova.ui.tips.TipsScreen
import com.prudnikweb.hypernova.ui.tips.TipsSeen
import com.prudnikweb.hypernova.ui.home.tipsNoteShown
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings › Hidden gestures and Home's note about it (owner, 2026-11-16; docs/DECISIONS.md, "Hidden gestures, a tips
 * page"), at the owner's width (378dp) and small text size (0.85). The pictures' freshness is TipPicturesTest's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h840dp")
class TipsScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private var backs = 0

    private companion object {
        const val SMALL = 0.85f
    }

    @Before fun setUp() {
        resetPrefs()
        AttentionStore.undo(TIPS_CARD)
    }

    @After fun tearDown() {
        AttentionStore.undo(TIPS_CARD)
        TipsSeen.set(context, Tips.ids)
    }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) { content() }
            }
        }
        rule.waitForIdle()
    }

    /** Home's list as far as the note goes: the item only while [tipsNoteShown], as HomeScreen is to place it. */
    @Composable
    private fun HomeLike() {
        val shown = tipsNoteShown()
        LazyColumn {
            if (shown) item(key = TIPS_CARD) { TipsNoteCard() }
            item(key = "sessions") { com.prudnikweb.hypernova.ui.theme.HText("Sessions") }
        }
    }

    private val noteTitle get() = str(R.string.tips_note_title)

    // ─── The page ───

    @Test fun thePageDrawsEveryTipWithItsWordsAndItsPictureForTalkBack() {
        show { TipsScreen(onBack = { backs++ }) }
        val list = rule.onNode(hasScrollAction())
        for (tip in Tips.all) {
            val words = str(tip.words)
            val said = str(tip.picture.said)
            // One node for TalkBack: the words, then what the picture shows.
            val node = hasText(words) and hasContentDescription(said)
            list.performScrollToNode(node)
            rule.onNode(node).assertIsDisplayed()
        }
        for (group in Tips.all.map { it.group }.distinct()) {
            list.performScrollToNode(hasText(str(group.title)))
        }
    }

    @Test fun openingThePageCountsEveryTipAsSeen() {
        TipsSeen.set(context, emptySet())
        show { TipsScreen(onBack = { backs++ }) }
        rule.waitForIdle()
        assertTrue(TipsSeen.unseen(context).isEmpty())
    }

    @Test fun backLeavesThePage() {
        show { TipsScreen(onBack = { backs++ }) }
        rule.onNode(hasContentDescription(str(R.string.back))).performClick()
        assertEquals(1, backs)
    }

    // ─── Home's note ───

    @Test fun theNoteShowsWhileTipsAreUnseenAndOpensThePage() {
        TipsSeen.set(context, emptySet())
        show { HomeLike() }
        rule.onNodeWithText(noteTitle).assertIsDisplayed()
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.tips_note_line, Tips.all.size, Tips.all.size)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.tips_note_open)).performClick()
        assertEquals(listOf("tips"), spy.opened)
    }

    @Test fun noNoteOnceEveryTipIsSeen() {
        show { HomeLike() }
        assertEquals(0, count(noteTitle))
    }

    @Test fun aSwipedNoteIsGoneForGoodAndComesBackOnlyForANewTip() {
        TipsSeen.set(context, emptySet())
        show { HomeLike() }
        rule.onNodeWithText(noteTitle).performTouchInput { swipeRight() }
        rule.waitForIdle()
        // Its Undo first, then gone: the tips it named are seen for good.
        rule.mainClock.advanceTimeBy(Attention.UNDO_MS + 1_000)
        rule.waitUntil(5_000) { TipsSeen.unseen(context).isEmpty() }
        assertEquals(0, count(noteTitle))

        // A restart: what's in memory goes, what's stored stays.
        TipsSeen.forgetKept()
        AttentionStore.undo(TIPS_CARD)
        assertTrue(TipsSeen.unseen(context).isEmpty())

        // An update that adds a tip: the note is back, for that one.
        val added = Tips.all.last().id
        TipsSeen.set(context, Tips.ids - added)
        rule.waitForIdle()
        rule.onNodeWithText(noteTitle).assertIsDisplayed()
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.tips_note_line, 1, 1)).assertIsDisplayed()
    }

    @Test fun whatsSeenIsASetOfTipsNotOneFlag() {
        assertEquals(listOf("b"), TipsSeen.unseen(listOf("a", "b"), setOf("a", "gone")))
        assertEquals(emptyList<String>(), TipsSeen.unseen(listOf("a"), setOf("a")))
        TipsSeen.set(context, setOf("home-menu"))
        TipsSeen.forgetKept()
        assertFalse("home-menu" in TipsSeen.unseen(context))
        assertEquals(Tips.all.size - 1, TipsSeen.unseen(context).size)
    }

    @Test fun homeShowsTheNoteAmongItsNoticesWhileTipsAreUnseen() {
        TipsSeen.set(context, emptySet())
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    com.prudnikweb.hypernova.ui.home.HomeScreen(FakeHub(), project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(noteTitle).assertIsDisplayed()
        // Above the sessions.
        assertTrue(rule.topOf(noteTitle) < rule.topOf("Fix the build"))
        rule.snap("tips_home_note")
        rule.onNodeWithText(str(R.string.tips_note_open)).performClick()
        assertEquals(listOf("tips"), spy.opened)
    }

    // ─── A screenshot for tips that had none: words typed (Send) and a session with a terminal (its key) ───

    @Test fun aChatWithWordsTypedAndATerminal() {
        show { SessionScreen(FakeHub(), Samples.DEPLOY, onBack = { backs++ }) }
        rule.onNode(hasSetTextAction()).performTextInput("Ship it")
        rule.waitForIdle()
        rule.snap("tips_chat_typed")
    }

    private fun count(text: String): Int = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().size
}

/** The whole page at once, at the owner's width and small text size: every tip's words, picture and outline. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h6600dp")
class TipsPageShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = resetPrefs()

    @Test fun thePageAtTheOwnersSize() {
        rule.setContent {
            Harness(AppSpy()) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 0.85f)) { TipsScreen(onBack = {}) }
            }
        }
        rule.snap("tips_page")
    }
}

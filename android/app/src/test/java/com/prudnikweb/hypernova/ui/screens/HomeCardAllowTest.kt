package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.WApproval
import com.prudnikweb.hypernova.ui.home.CardAsk
import com.prudnikweb.hypernova.ui.home.SessionCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's cards follow the alerts' rule (owner, 2026-11-18: "no for the all the alerts always show the allow don't do the
 * open thing"; docs/DECISIONS.md, "Alerts always offer Allow"): Deny and Allow for every tool's ask, whether its command
 * shows whole, cut to two lines or masked; Allow answers the ask itself. The card's look and height are the same either
 * way. At the owner's width (about 378dp) and small text size (0.85), through the real card and the real [CardAsk.of].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h480dp")
class HomeCardAllowTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val opened = mutableListOf<String>()
    private val answered = mutableListOf<Pair<String, Answer>>()

    private companion object {
        const val SMALL = 0.85f
        const val SID = "s-nebrio"
        const val SHORT = "npm test --prefix daemon"
        val LONG = listOf(
            "cd /home/owner/projects/app && git merge --no-edit feature-branch 2>&1 | tail -1",
            "./gradlew --no-daemon -q :app:assembleDebug :app:testDebugUnitTest --continue",
        ).joinToString("\n") + " && echo done"
        const val MASKED = "DB_PASSWORD=Zq9xLm2Pw8Kd ./migrate.sh --up"
    }

    @Before fun setUp() {
        resetPrefs()
    }

    private fun session(activity: String) = Samples.session(SID, "Nebrio", SessionState.NeedsYou, 1, activity = activity).copy(effort = "high")

    private fun card(a: WApproval, activity: String) {
        val s = session(activity)
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    Box(Modifier.padding(12.dp)) {
                        SessionCard(
                            s, Samples.NOW, scramble = false, onClick = { opened += s.id }, place = "z2", stateTag = false,
                            ask = CardAsk.of(a, s), onAnswer = { id, answer -> answered += id to answer; true },
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun button(word: Int) = rule.onNode(hasText(str(word)) and hasClickAction())
    private fun noButton(word: Int) = rule.onAllNodes(hasText(str(word)) and hasClickAction()).assertCountEquals(0)

    @Test fun aShortWholeCommandHasDenyAndAllow() {
        card(Samples.bashAsk("ap-short", SID, SHORT), "Bash: $SHORT")
        button(R.string.deny).assertExists()
        button(R.string.allow).assertExists()
        noButton(R.string.notif_open)
        rule.snap("home_card_allow_short")
        button(R.string.allow).performClick()
        rule.waitForIdle()
        assertEquals(listOf("ap-short" to Answer.Allow), answered)
    }

    @Test fun aLongCutCommandHasDenyAndAllowAndAllowAnswersIt() {
        card(Samples.bashAsk("ap-long", SID, LONG), "Bash: ${LONG.lineSequence().first()}")
        button(R.string.deny).assertExists()
        button(R.string.allow).assertExists()
        noButton(R.string.notif_open)
        rule.snap("home_card_allow_long")
        button(R.string.allow).performClick()
        rule.waitForIdle()
        assertEquals(listOf("ap-long" to Answer.Allow), answered)
        assertTrue("Allow opens nothing", opened.isEmpty())
    }

    @Test fun aMaskedCommandHasDenyAndAllowAndNoSecretAndAllowSendsTheRealAllow() {
        card(Samples.bashAsk("ap-secret", SID, MASKED), "Bash: DB_PASSWORD=••• ./migrate.sh --up")
        button(R.string.deny).assertExists()
        button(R.string.allow).assertExists()
        noButton(R.string.notif_open)
        rule.onAllNodes(hasText("Zq9xLm2Pw8Kd", substring = true), useUnmergedTree = true).assertCountEquals(0)
        rule.snap("home_card_allow_masked")
        // Allow answers the ask by its id: the real Allow, not the masked words.
        button(R.string.allow).performClick()
        rule.waitForIdle()
        assertEquals(listOf("ap-secret" to Answer.Allow), answered)
    }

    @Test fun cutAndWholeCommandsKeepTheCardsHeight() {
        val short = Samples.session("s-a", "Short one", SessionState.NeedsYou, 1, activity = "Bash: $SHORT")
        val long = Samples.session("s-b", "Long one", SessionState.NeedsYou, 1, activity = "Bash: ${LONG.lineSequence().first()}")
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    Column(Modifier.padding(12.dp)) {
                        for ((s, a) in listOf(short to Samples.bashAsk("ap-a", "s-a", SHORT), long to Samples.bashAsk("ap-b", "s-b", LONG))) {
                            SessionCard(s, Samples.NOW, scramble = false, onClick = {}, place = "z2", stateTag = false, ask = CardAsk.of(a, s))
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        fun height(name: String) = rule.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode().boundsInRoot.height
        assertEquals(height("Short one"), height("Long one"), 0.5f)
    }
}

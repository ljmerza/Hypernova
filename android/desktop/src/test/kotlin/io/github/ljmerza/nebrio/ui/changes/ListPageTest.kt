package io.github.ljmerza.nebrio.ui.changes

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.ljmerza.nebrio.data.changes.Answer
import io.github.ljmerza.nebrio.data.changes.ChangesWords
import io.github.ljmerza.nebrio.data.changes.FileState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ListPageTest {
    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val three = changeList(
        path("src/app/Main.kt", FileState.Edited, 1200, 3),
        path("README.md", FileState.New, add = null, del = 4),
        path("assets/logo.png", FileState.Deleted, binary = true, add = null, del = null),
        added = 2040, removed = 7,
    )

    @Test fun loadingRowBeforeAnyList() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        onNodeWithText(ChangesWords.loading).assertExists()
        assertEquals(listOf(false), host.listAsks.map { it.first })
        assertEquals("Changes", inputs.state.title)
        assertEquals("proj", inputs.state.subtitle)
        assertEquals(null, inputs.state.openPath)
    }

    @Test fun aFirstFailureWithTheServersMessageAndRetry() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        host.failList("The server is asleep.")
        waitForIdle()
        onNodeWithText("The server is asleep.").assertExists()
        onNodeWithText(ChangesWords.loading).assertDoesNotExist()
        onNode(hasText(ChangesWords.retry) and isButton).performClick()
        waitForIdle()
        onNodeWithText("The server is asleep.").assertDoesNotExist()
        onNodeWithText(ChangesWords.loading).assertExists()
        assertEquals(2, host.listAsks.size)
        host.answerList(three)
        waitForIdle()
        onNodeWithText("Main.kt").assertExists()
    }

    @Test fun aFirstFailureWithoutAMessage() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        host.failList(null)
        waitForIdle()
        onNodeWithText(ChangesWords.couldNotLoad).assertExists()
        onNodeWithText(ChangesWords.retry).assertExists()
    }

    @Test fun notARepository() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(changeList(git = false, branch = null))
        waitForIdle()
        onNodeWithText(ChangesWords.notARepository).assertExists()
        onNodeWithTag(ChangesTags.foot).assertDoesNotExist()
        assertEquals("proj", inputs.state.subtitle)
    }

    @Test fun allClean() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        host.answerList(changeList())
        waitForIdle()
        onNodeWithText(ChangesWords.allClean).assertExists()
        onNodeWithTag(ChangesTags.foot).assertDoesNotExist()
        onNodeWithText(ChangesWords.askToCommit("Claude")).assertDoesNotExist()
    }

    @Test fun aFullListWithSummaryRowsInOrderAndDividers() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(three)
        waitForIdle()
        assertEquals("main in proj", inputs.state.subtitle)
        onNodeWithText("3 files changed").assertExists()
        onNodeWithText("+2,040").assertExists()
        onNodeWithText("−7").assertExists()

        val main = onNode(hasText("Main.kt") and isButton)
        val readme = onNode(hasText("README.md") and isButton)
        val logo = onNode(hasText("logo.png") and isButton)
        assertEquals(listOf("Main.kt", "Edited", "+1,200", "−3", "src/app"), main.texts())
        assertEquals(listOf("README.md", "New"), readme.texts())
        assertEquals(listOf("logo.png", "Deleted", "Binary", "assets"), logo.texts())
        val tops = listOf(main, readme, logo).map { it.fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        val summaryTop = onNodeWithText("3 files changed").fetchSemanticsNode().boundsInRoot.top
        assertTrue(summaryTop < tops[0])

        val dividers = onAllNodes(hasTestTag(ChangesTags.divider) and hasAnyAncestor(hasTestTag(ChangesTags.list)), useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals(2, dividers.size)
        // No divider above the first file; each one sits between two rows.
        val dividerTops = dividers.map { it.boundsInRoot.top }.sorted()
        assertTrue(dividerTops[0] > tops[0] && dividerTops[0] <= tops[1])
        assertTrue(dividerTops[1] > tops[1] && dividerTops[1] <= tops[2])
    }

    @Test fun oneFileChanged() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        host.answerList(changeList(path("a.kt")))
        waitForIdle()
        onNodeWithText("1 file changed").assertExists()
    }

    @Test fun cutShortOthersAndSecrets() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(changeList(path("a.kt"), others = 1, hidden = 1200, more = true))
        waitForIdle()
        onNodeWithText(ChangesWords.cutShort).assertExists()
        onNodeWithText("1,200 changed files with secrets in them aren't listed.").assertExists()
        val others = onNode(hasText(ChangesWords.elsewhere(1)) and isButton)
        assertEquals(listOf(ChangesWords.elsewhere(1), ChangesWords.showEveryChange), others.texts())
        onNodeWithText(ChangesWords.justThisSession).assertDoesNotExist()

        others.performClick()
        waitForIdle()
        assertEquals(listOf(false, true), host.listAsks.map { it.first })
        // The old list stays while the new ask is under way.
        onNodeWithText("a.kt").assertExists()
        onNodeWithText(ChangesWords.loading).assertDoesNotExist()

        host.answerList(changeList(path("a.kt"), path("b.kt"), session = false))
        waitForIdle()
        onNodeWithText("b.kt").assertExists()
        onNodeWithText(ChangesWords.showEveryChange).assertDoesNotExist()
        onNode(hasText(ChangesWords.justThisSession) and isButton).performClick()
        waitForIdle()
        assertEquals(listOf(false, true, false), host.listAsks.map { it.first })
        assertFalse(inputs.state.everything)
    }

    @Test fun neitherRowWhenNotJustThisSessionAndNotAskedForEverything() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        host.answerList(changeList(path("a.kt"), session = false, others = 3))
        waitForIdle()
        onNodeWithText(ChangesWords.justThisSession).assertDoesNotExist()
        onNodeWithText(ChangesWords.showEveryChange).assertDoesNotExist()
        onNodeWithText(ChangesWords.elsewhere(3)).assertDoesNotExist()
    }

    @Test fun noOthersRowWhenThereAreNone() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        host.answerList(changeList(path("a.kt"), others = 0, hidden = 0))
        waitForIdle()
        onNodeWithText(ChangesWords.showEveryChange).assertDoesNotExist()
        onNodeWithText(ChangesWords.secretsHidden(1)).assertDoesNotExist()
        onNodeWithText(ChangesWords.cutShort).assertDoesNotExist()
    }

    @Test fun asksAgainWhenTheAgentStartsOrStops() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(changeList(path("a.kt")))
        waitForIdle()
        inputs.agentAtWork = true
        waitForIdle()
        assertEquals(2, host.listAsks.size)
        inputs.agentAtWork = false
        waitForIdle()
        assertEquals(3, host.listAsks.size)
    }

    @Test fun aFailureAfterAListChangesNothing() = runComposeUiTest {
        val host = FakeHost()
        show(host).also { inputs ->
            host.answerList(changeList(path("a.kt")))
            waitForIdle()
            inputs.agentAtWork = true
            waitForIdle()
        }
        host.failList("Gone away.")
        waitForIdle()
        onNodeWithText("a.kt").assertExists()
        onNodeWithText("Gone away.").assertDoesNotExist()
        onNodeWithText(ChangesWords.couldNotLoad).assertDoesNotExist()
        onNodeWithText(ChangesWords.retry).assertDoesNotExist()
    }

    @Test fun onlyTheNewestAskCounts() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        inputs.agentAtWork = true
        waitForIdle()
        assertEquals(2, host.listAsks.size)
        host.listAsks[1].second.complete(Answer.Got(changeList(path("new.kt"))))
        host.listAsks[0].second.complete(Answer.Got(changeList(path("old.kt"))))
        waitForIdle()
        onNodeWithText("new.kt").assertExists()
        onNodeWithText("old.kt").assertDoesNotExist()
    }

    @Test fun anOlderAnswerArrivingFirstIsIgnored() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        inputs.agentAtWork = true
        waitForIdle()
        host.listAsks[0].second.complete(Answer.Got(changeList(path("old.kt"))))
        waitForIdle()
        onNodeWithText("old.kt").assertDoesNotExist()
        onNodeWithText(ChangesWords.loading).assertExists()
        host.listAsks[1].second.complete(Answer.Got(changeList(path("new.kt"))))
        waitForIdle()
        onNodeWithText("new.kt").assertExists()
    }

    @Test fun aNewKeyIsANewWindowsWorth() = runComposeUiTest {
        val host = FakeHost()
        val inputs = show(host)
        host.answerList(changeList(path("a.kt")))
        waitForIdle()
        inputs.key = "session-2"
        waitForIdle()
        assertEquals(2, host.listAsks.size)
        onNodeWithText(ChangesWords.loading).assertExists()
    }

    // ---- the foot

    @Test fun theFootNoteAndATap() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        val list = changeList(path("src/a.kt"), path("b.kt"))
        host.answerList(list)
        waitForIdle()
        onNodeWithTag(ChangesTags.foot).assertExists()
        onNodeWithText("Claude commits in this repo's style and doesn't push.").assertExists()
        val button = onNode(hasText("Ask Claude to commit") and isButton)
        button.assertIsEnabled()
        button.performClick()
        waitForIdle()
        assertEquals(listOf("send", "close"), host.events)
        assertEquals(listOf(ChangesWords.commitRequest(list)), host.sent)
        assertTrue(host.sent.single().contains("in these files only: src/a.kt, b.kt."))
    }

    @Test fun theFootWaitsWhileTheAgentWorks() = runComposeUiTest {
        val host = FakeHost()
        val inputs = Inputs().apply { agentAtWork = true }
        show(host, inputs)
        host.answerList(changeList(path("a.kt")))
        waitForIdle()
        onNodeWithText("Claude is still working, so committing has to wait.").assertExists()
        onNodeWithText("Claude commits in this repo's style and doesn't push.").assertDoesNotExist()
        val button = onNode(hasText("Ask Claude to commit") and hasClickAction())
        button.assertIsNotEnabled()
        button.performClick()
        waitForIdle()
        assertEquals(emptyList(), host.events)
    }

    @Test fun theFootStaysInViewBelowTheList() = runComposeUiTest {
        val host = FakeHost()
        show(host)
        host.answerList(changeList(*(1..60).map { path("f$it.kt") }.toTypedArray()))
        waitForIdle()
        val foot = onNodeWithTag(ChangesTags.foot).fetchSemanticsNode().boundsInRoot
        val list = onNodeWithTag(ChangesTags.list).fetchSemanticsNode().boundsInRoot
        assertTrue(foot.top >= list.bottom - 0.5f)
        onNodeWithText("Ask Claude to commit").assertExists()
    }
}

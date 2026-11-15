package com.prudnikweb.hypernova.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.data.ApprovalKind
import com.prudnikweb.hypernova.data.DiffLine
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.Question
import com.prudnikweb.hypernova.data.Resolution
import com.prudnikweb.hypernova.data.Str
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ApprovalCardTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = testSetUp()

    private val answers = mutableListOf<Answer>()

    private fun tool(
        detail: String = "npm test",
        tool: String = "Bash",
        key: String = "a1",
        reason: String = "",
        canAlways: Boolean = true,
        canSession: Boolean = false,
        partial: Boolean = false,
        change: List<DiffLine>? = null,
        agent: String? = null,
        autoDeny: Boolean = false,
        expiresAt: Long? = null,
    ) = Item.Approval(
        key = key, tool = tool, detail = detail, reason = reason, canAlways = canAlways, canSession = canSession,
        partial = partial, change = change, agent = agent, autoDeny = autoDeny, expiresAt = expiresAt,
    )

    private fun show(item: Item.Approval) {
        rule.setContent { ApprovalBlock(item, { answers += it }) }
    }

    private fun text(t: String, substring: Boolean = false) = rule.onNodeWithText(t, substring = substring, useUnmergedTree = true)

    /**
     * Words this card handed to a host piece, found among a node's semantics (its text or what it's heard as) in the
     * unmerged tree, as a substring, in the case the card gave. It doesn't depend on how the piece lays its words out.
     * [anyCase] only for a piece whose letter case is its own (the Seam's label: the host draws it upper-cased).
     */
    private fun handed(words: String, anyCase: Boolean = false): SemanticsNodeInteraction =
        rule.onNode(
            hasText(words, substring = true, ignoreCase = anyCase) or hasContentDescription(words, substring = true, ignoreCase = anyCase),
            useUnmergedTree = true,
        )

    // ─── The band ───

    @Test fun bandForATool() {
        show(tool())
        text("Needs you · Bash", substring = true).assertExists()
    }

    @Test fun bandForAnMcpTool() {
        show(tool(tool = "mcp__github__create_issue"))
        text("Needs you · create issue", substring = true).assertExists()
    }

    @Test fun bandForABlankTail() {
        show(tool(tool = "weird__"))
        text("Needs you · weird__", substring = true).assertExists()
    }

    @Test fun bandForAQuestion() {
        show(Item.Approval("q", "AskUserQuestion", "", "", kind = ApprovalKind.Question))
        text("Needs you · Question", substring = true).assertExists()
    }

    @Test fun bandForAPlan() {
        show(Item.Approval("p", "ExitPlanMode", "", "", kind = ApprovalKind.Plan, plan = "1. Do it"))
        text("Needs you · Plan", substring = true).assertExists()
    }



    @Test fun bandHandsOverTheAskingAgentsName() {
        show(tool(agent = "researcher"))
        handed("Needs you · Bash").assertExists()
        handed("researcher").assertExists()
    }

    @Test fun bandHandsOverAgentForAnUnnamedOne() {
        show(tool(agent = " "))
        handed("Needs you · Bash").assertExists()
        handed("Agent").assertExists()
    }

    @Test fun bandHasNoAgentWordsWithoutAnAgent() {
        show(tool())
        handed("Agent").assertDoesNotExist()
    }

    @Test fun countdownOnlyWithAutoDenyAndTimeLeft() {
        show(tool(autoDeny = true, expiresAt = System.currentTimeMillis() + 60_000, agent = "x"))
        text("auto-deny in ", substring = true).assertExists()
        text(" · x", substring = true).assertExists()
    }

    @Test fun noCountdownWithoutAutoDeny() {
        show(tool(autoDeny = false, expiresAt = System.currentTimeMillis() + 60_000))
        text("auto-deny", substring = true).assertDoesNotExist()
    }

    @Test fun noCountdownOncePast() {
        show(tool(autoDeny = true, expiresAt = System.currentTimeMillis() - 1000))
        text("auto-deny", substring = true).assertDoesNotExist()
    }

    // ─── A tool ───

    @Test fun reasonShown() {
        show(tool(reason = "It runs the tests", partial = true))
        text("It runs the tests").assertExists()
        text("Details are on their way. You can still answer.").assertDoesNotExist()
    }

    @Test fun loadingWordsWhilePartial() {
        show(tool(partial = true))
        text("Details are on their way. You can still answer.").assertExists()
    }

    @Test fun loadingWordsAreTheHostsWords() {
        show(tool(partial = true))
        text(testWords().getString(Str.approval_loading)).assertExists()
    }

    @Test fun noLoadingWordsWhenWhole() {
        show(tool())
        text("Details are on their way. You can still answer.").assertDoesNotExist()
    }

    @Test fun bashCommandHasDollar() {
        show(tool())
        text("$ npm test").assertExists()
    }

    @Test fun otherToolHasChevron() {
        show(tool(tool = "Read", detail = "src/a.kt"))
        text("› src/a.kt").assertExists()
    }

    @Test fun shortCommandHasNoShowAll() {
        show(tool())
        text("Show all", substring = true).assertDoesNotExist()
    }

    @Test fun manyLinesOfferShowAllAndOpenWhole() {
        val detail = (1..20).joinToString("\n") { "echo $it" }
        show(tool(detail = detail))
        text("Show all (20 lines)").assertExists().performClick()
        rule.waitForIdle()
        text("Show less").assertExists()
        text("$ $detail").assertExists()
        text("Show less").performClick()
        text("Show all (20 lines)").assertExists()
    }

    @Test fun aCutLongLineOffersShowAll() {
        show(tool(detail = "x".repeat(6000)))
        text("Show all (1 line)").assertExists()
    }

    @Test fun showAllIsKeptPerKey() {
        val detail = (1..20).joinToString("\n") { "echo $it" }
        var item by mutableStateOf(tool(detail = detail, key = "k1"))
        rule.setContent { ApprovalBlock(item, { answers += it }) }
        text("Show all (20 lines)").performClick()
        text("Show less").assertExists()
        item = tool(detail = "$detail\necho more", key = "k1")
        rule.waitForIdle()
        text("Show less").assertExists()
        item = tool(detail = detail, key = "k2")
        rule.waitForIdle()
        text("Show all (20 lines)").assertExists()
    }

    @Test fun changeShowsItsPath() {
        show(tool(tool = "Edit", detail = "src/parser.ts", change = listOf(DiffLine('-', "a"), DiffLine('+', "b"))))
        text("› src/parser.ts").assertExists()
        text("Show all", substring = true).assertDoesNotExist()
    }

    @Test fun longChangeOffersShowAll() {
        val lines = (1..15).map { DiffLine('+', "line $it") }
        show(tool(tool = "Edit", detail = "f.kt", change = lines))
        text("line 13").assertDoesNotExist()
        text("Show all (15 lines)").performClick()
        text("line 15").assertExists()
        text("Show less").assertExists()
    }

    @Test fun changeWithAWideLineOffersShowAll() {
        show(tool(tool = "Edit", detail = "f.kt", change = listOf(DiffLine('+', "y".repeat(121)))))
        text("Show all (1 line)").assertExists()
    }

    @Test fun changeWithA120CharLineDoesNot() {
        show(tool(tool = "Edit", detail = "f.kt", change = listOf(DiffLine('+', "y".repeat(120)))))
        text("Show all", substring = true).assertDoesNotExist()
    }

    @Test fun denyAlwaysAllowAnswer() {
        show(tool())
        rule.onNodeWithText("Deny").performClick()
        rule.onNodeWithText("Always").performClick()
        rule.onNodeWithText("Allow").performClick()
        assertEquals(listOf(Answer.Deny, Answer.Always, Answer.Allow), answers)
    }

    @Test fun noAlwaysWithoutCanAlways() {
        show(tool(canAlways = false))
        rule.onNodeWithText("Always").assertDoesNotExist()
        rule.onNodeWithText("Allow").performClick()
        rule.onNodeWithText("Deny").performClick()
        assertEquals(listOf(Answer.Allow, Answer.Deny), answers)
    }

    @Test fun sessionButtonForReads() {
        show(tool(tool = "Read", canSession = true))
        rule.onNodeWithText("Allow all file reads this session").performClick()
        assertEquals(listOf<Answer>(Answer.Session), answers)
    }

    @Test fun sessionButtonForFetch() {
        show(tool(tool = "WebFetch", canSession = true))
        rule.onNodeWithText("Allow all web pages this session").assertExists()
    }

    @Test fun sessionButtonForSearch() {
        show(tool(tool = "WebSearch", canSession = true))
        rule.onNodeWithText("Allow all web searches this session").assertExists()
    }

    @Test fun noSessionButtonWithoutCanSession() {
        show(tool(tool = "Read"))
        rule.onNodeWithText("this session", substring = true).assertDoesNotExist()
    }

    // ─── A question ───

    private val version = Question(
        "Which version comes first?", "Version", false,
        listOf(Question.Option("1.0", "The stable one"), Question.Option("2.0", "The new parser")),
    )
    private val color = Question("Which colour?", "", false, listOf(Question.Option("Red", null), Question.Option("Blue", null)))
    private val langs = Question("Which languages?", "Langs", true, listOf(Question.Option("Kotlin", null), Question.Option("Rust", null), Question.Option("Go", null)))

    private fun ask(vararg qs: Question, detail: String = "") =
        Item.Approval("q1", "AskUserQuestion", detail, "", kind = ApprovalKind.Question, questions = qs.toList())


    @Test fun oneQuestionHandsOverItsHeading() {
        val release = version.copy(header = "Release")
        show(ask(release))
        handed("Release", anyCase = true).assertExists()
        handed("1 of 1", anyCase = true).assertDoesNotExist()
        handed("Pick one").assertExists()
        text("Which version comes first?").assertExists()
    }

    @Test fun oneQuestionAnswers() {
        show(ask(version))
        rule.onNodeWithText("Back").assertDoesNotExist()
        rule.onNodeWithText("Next").assertDoesNotExist()
        rule.onNodeWithText("Send answer").assertIsNotEnabled()
        rule.onNodeWithText("2.0", substring = true).performClick()
        rule.onNodeWithText("2.0", substring = true).assertIsSelected()
        rule.onNodeWithText("1.0", substring = true).assertIsNotSelected()
        rule.onNodeWithText("Send answer").assertIsEnabled().performClick()
        assertEquals(listOf<Answer>(Answer.Answers(mapOf("Which version comes first?" to "2.0"))), answers)
    }

    @Test fun skipDenies() {
        show(ask(version))
        rule.onNodeWithText("Skip").performClick()
        assertEquals(listOf<Answer>(Answer.Deny), answers)
    }

    @Test fun noQuestionsShowsDetailOrLoading() {
        show(ask(detail = "What now?"))
        text("What now?").assertExists()
        rule.onNodeWithText("Send answer").assertIsNotEnabled()
    }

    @Test fun noQuestionsNoDetailShowsLoading() {
        show(ask())
        text("Details are on their way. You can still answer.").assertExists()
    }


    @Test fun severalQuestionsStepWithHostProofHeadings() {
        show(ask(version, color))
        handed("1 of 2 · Version", anyCase = true).assertExists()
        rule.onNodeWithText("Back").assertIsNotEnabled()
        rule.onNodeWithText("Send answers").assertDoesNotExist()
        rule.onNode(hasContentDescription("Question 1 of 2, Version, not answered")).assertIsSelected()
        rule.onNode(hasContentDescription("Question 2 of 2, Question 2, not answered")).assertIsNotSelected()
        rule.onNodeWithText("1.0", substring = true).performClick()
        rule.onNode(hasContentDescription("Question 1 of 2, Version, answered")).assertExists()
        rule.onNodeWithText("Next").performClick()
        handed("2 of 2 · Question", anyCase = true).assertExists()
        text("Which colour?").assertExists()
        rule.onNodeWithText("Send answers").assertIsNotEnabled()
        rule.onNodeWithText("Back").assertIsEnabled().performClick()
        text("Which version comes first?").assertExists()
        rule.onNodeWithText("1.0", substring = true).assertIsSelected()
        rule.onNode(hasContentDescription("Question 2 of 2, Question 2, not answered")).performClick()
        text("Which colour?").assertExists()
        rule.onNodeWithText("Blue").performClick()
        rule.onNodeWithText("Send answers").assertIsEnabled().performClick()
        assertEquals(
            listOf<Answer>(Answer.Answers(mapOf("Which version comes first?" to "1.0", "Which colour?" to "Blue"))),
            answers,
        )
    }

    @Test fun stillOpenGoesToTheUnanswered() {
        show(ask(color, version))
        rule.onNode(hasContentDescription("Question 2 of 2, Version, not answered")).performClick()
        rule.onNodeWithText("2.0", substring = true).performClick()
        rule.onNodeWithText("Question 1 has no answer yet").performClick()
        text("Which colour?").assertExists()
        rule.onNodeWithText("Red").performClick()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("has no answer yet", substring = true).assertDoesNotExist()
    }

    @Test fun stillOpenUsesTheHeader() {
        show(ask(version, color))
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Version has no answer yet").assertExists()
    }

    @Test fun severalAnswersTickSeveralRows() {
        show(ask(langs))
        text("Pick any").assertExists()
        rule.onNodeWithText("Kotlin").performClick()
        rule.onNodeWithText("Go").performClick()
        rule.onNodeWithText("Kotlin").assertIsOn()
        rule.onNodeWithText("Go").assertIsOn()
        rule.onNodeWithText("Rust").assertIsOff()
        rule.onNodeWithText("Send answer").performClick()
        assertEquals(listOf<Answer>(Answer.Answers(mapOf("Which languages?" to "Kotlin, Go"))), answers)
    }

    @Test fun otherTakesTypedWords() {
        show(ask(version))
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithText("Other…").performClick()
        rule.onNodeWithText("Other…").assertIsSelected()
        rule.onNodeWithText("Send answer").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput("3.0")
        rule.onNodeWithText("Send answer").assertIsEnabled().performClick()
        assertEquals(listOf<Answer>(Answer.Answers(mapOf("Which version comes first?" to "3.0"))), answers)
    }

    // ─── Change 4: ticking Other shows its box ───

    /** A question with options as tall as a coding agent writes them: enough to fill the options column. */
    private fun tall(n: Int) = Question(
        "Question $n: which way should the parser go?", "Step $n", false,
        (1..8).map { k ->
            Question.Option(
                "Way $n.$k",
                "A long description of way $n.$k, as a coding agent writes it: it explains the trade-offs, " +
                    "what changes in the lexer and the parser, what stays, what the tests will need, and why this " +
                    "might or might not be the best choice for the release that is coming up next month.",
            )
        },
    )

    /** The options column: the nearest vertically scrolling node holding the question's words. */
    private fun column(question: String): SemanticsNode {
        var node: SemanticsNode? = rule.onNodeWithText(question, useUnmergedTree = true).fetchSemanticsNode()
        while (node != null && SemanticsProperties.VerticalScrollAxisRange !in node.config) node = node.parent
        return requireNotNull(node) { "no scrolling column around \"$question\"" }
    }

    private fun scrollOf(node: SemanticsNode): Float = node.config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** The Other box's whole bounds in the root, not clipped. */
    private fun otherBox(): Rect {
        val box = rule.onNode(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNode()
        return Rect(box.positionInRoot, androidx.compose.ui.geometry.Size(box.size.width.toFloat(), box.size.height.toFloat()))
    }

    private fun assertOtherBoxShown(question: String) {
        rule.waitForIdle()
        val box = otherBox()
        val seen = column(question).boundsInRoot
        val inside = box.left >= seen.left - 0.5f && box.right <= seen.right + 0.5f &&
            box.top >= seen.top - 0.5f && box.bottom <= seen.bottom + 0.5f
        assert(inside) { "Other box $box isn't wholly inside the column's visible $seen" }
    }

    /** Taps the Other row of the question shown, scrolled to it first as the user does. */
    private fun tickOther() {
        rule.onNodeWithText("Other…").performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithText("Other…").performClick()
    }

    @Test fun tickingOtherBringsItsBoxIntoViewOnALaterStep() {
        val a = tall(1); val b = tall(2); val c = tall(3)
        show(ask(a, b, c))
        rule.onNodeWithText("Next").performClick()
        rule.waitForIdle()
        assertEquals(0f, scrollOf(column(b.question)))
        tickOther()
        rule.onNodeWithText("Other…").assertIsSelected()
        assertOtherBoxShown(b.question)
    }

    @Test fun tickingOtherBringsItsBoxIntoViewForOneQuestion() {
        val a = tall(1)
        show(ask(a))
        tickOther()
        rule.onNodeWithText("Other…").assertIsSelected()
        assertOtherBoxShown(a.question)
    }

    @Test fun aStepShownAgainWithOtherOnDoesNotScroll() {
        val a = tall(1); val b = tall(2); val c = tall(3)
        show(ask(a, b, c))
        rule.onNodeWithText("Next").performClick()
        tickOther()
        rule.waitForIdle()
        rule.onNodeWithText("Next").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Back").performClick()
        rule.waitForIdle()
        text(b.question).assertExists()
        rule.onNodeWithText("Other…").assertIsSelected()
        assertEquals(0f, scrollOf(column(b.question)))
    }

    @Test fun theBoxStillTakesWordsAfterTheTap() {
        val a = tall(1)
        show(ask(a))
        tickOther()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("Keep the old parser")
        rule.onNodeWithText("Send answer").assertIsEnabled().performClick()
        assertEquals(listOf<Answer>(Answer.Answers(mapOf(a.question to "Keep the old parser"))), answers)
    }

    // ─── A plan ───


    @Test fun planHandedOverAndAnswers() {
        show(Item.Approval("p", "ExitPlanMode", "the plan detail", "", kind = ApprovalKind.Plan, plan = "Split the lexer out"))
        handed("Split the lexer out").assertExists()
        text("the plan detail").assertDoesNotExist()
        text("Details are on their way. You can still answer.").assertDoesNotExist()
        rule.onNodeWithText("Keep planning").performClick()
        rule.onNodeWithText("Approve plan").performClick()
        assertEquals(listOf(Answer.KeepPlanning, Answer.ApprovePlan), answers)
    }

    @Test fun planLoadingWords() {
        show(Item.Approval("p", "ExitPlanMode", "", "", kind = ApprovalKind.Plan, plan = " "))
        text("Details are on their way. You can still answer.").assertExists()
    }

    @Test fun planDetailWhenNoPlan() {
        show(Item.Approval("p", "ExitPlanMode", "Plan coming", "", kind = ApprovalKind.Plan))
        text("Plan coming").assertExists()
    }

    // ─── The folded line ───

    private fun folded(item: Item.Approval, words: String, detail: String) {
        rule.setContent { ApprovalBlock(item, { answers += it }) }
        text(words).assertExists()
        if (detail.isNotEmpty()) text(detail).assertExists()
        rule.onNodeWithText("Allow").assertDoesNotExist()
    }

    @Test fun foldedRows() {
        val cases = listOf(
            Resolution.Allowed to "Allowed",
            Resolution.AllowedSession to "All file reads allowed for this session",
            Resolution.AllowedAlways to "Always allowed for Bash(npm …)",
            Resolution.Denied to "Denied",
            Resolution.TimedOut to "Denied after 10 minutes",
            Resolution.Answered to "Answered",
            Resolution.PlanApproved to "Plan approved",
            Resolution.KeptPlanning to "Kept planning",
            Resolution.AnsweredOnMac to "Answered on the Mac",
            Resolution.AnsweredElsewhere to "Answered elsewhere",
            Resolution.Closed to "No longer waiting",
        )
        var item by mutableStateOf(tool(detail = "npm test --watch").copy(resolved = Resolution.Allowed))
        rule.setContent { ApprovalBlock(item, { answers += it }) }
        for ((r, words) in cases) {
            item = tool(detail = "npm test --watch").copy(resolved = r)
            rule.waitForIdle()
            rule.onNode(hasText(words), useUnmergedTree = true).assertExists()
            text("npm test --watch").assertExists()
        }
    }

    @Test fun foldedByMacAndTerminal() {
        var item by mutableStateOf(tool().copy(resolved = Resolution.Denied, by = "mac"))
        rule.setContent { ApprovalBlock(item, { answers += it }) }
        text("Denied on your Mac").assertExists()
        item = tool().copy(resolved = Resolution.Allowed, by = "terminal")
        rule.waitForIdle()
        text("Allowed in the terminal").assertExists()
        item = tool().copy(resolved = Resolution.Allowed, by = "phone")
        rule.waitForIdle()
        text("Allowed").assertExists()
        item = tool().copy(resolved = Resolution.AnsweredOnMac, by = "mac")
        rule.waitForIdle()
        text("Answered on the Mac").assertExists()
        item = tool().copy(resolved = Resolution.Closed, by = "terminal")
        rule.waitForIdle()
        text("No longer waiting").assertExists()
    }

    @Test fun foldedAlwaysWithAnId() =
        folded(tool().copy(resolved = Resolution.AllowedAlways, approvalId = "r1"), "Always allowed", "npm test")

    @Test fun foldedSessionForFetch() =
        folded(tool(tool = "WebFetch", detail = "https://x").copy(resolved = Resolution.AllowedSession), "All web pages allowed for this session", "https://x")

    @Test fun foldedQuestionDetail() =
        folded(ask(version, color).copy(resolved = Resolution.Answered), "Answered", "Which version comes first?")

    @Test fun foldedQuestionWithoutQuestions() =
        folded(ask(detail = "Pick something").copy(resolved = Resolution.Answered), "Answered", "Pick something")

    @Test fun foldedPlanHasNoDetail() {
        folded(
            Item.Approval("p", "ExitPlanMode", "the plan detail", "", kind = ApprovalKind.Plan, plan = "x", resolved = Resolution.PlanApproved),
            "Plan approved", "",
        )
        text("the plan detail").assertDoesNotExist()
    }

    @Test fun cardFoldsOnceResolved() {
        var item by mutableStateOf(tool())
        rule.setContent { ApprovalBlock(item, { answers += it }) }
        rule.onNodeWithText("Allow").assertExists()
        item = tool().copy(resolved = Resolution.Allowed)
        rule.waitForIdle()
        rule.onNodeWithText("Allow").assertDoesNotExist()
        text("Allowed").assertExists()
    }
}

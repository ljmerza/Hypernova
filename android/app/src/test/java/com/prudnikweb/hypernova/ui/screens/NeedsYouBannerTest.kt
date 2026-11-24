package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.Question
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.WApproval
import com.prudnikweb.hypernova.ui.components.NoticeHost
import com.prudnikweb.hypernova.ui.needsYouAsk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The short "Needs you" banner for another session's ask (owner, 2026-11-17; docs/DECISIONS.md, "Short Needs-you
 * alerts"): "Needs you · <session> · <tool>" and one line of what it asks, held to two lines; Deny and Allow for every
 * tool's ask, whole, cut or masked (owner, 2026-11-18, "Alerts always offer Allow"); Open alone for a question or a plan. At the owner's width (about 378dp) and
 * small text size (0.85), through the real banner and the real summary, wired as App.kt wires them. The banner's words
 * are one sentence to TalkBack (its `said`), so what it says is read there; the pictures show what it draws.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h480dp")
class NeedsYouBannerTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val opened = mutableListOf<Notice>()
    private var notice by mutableStateOf<Notice?>(null)
    private var hubNow by mutableStateOf<FakeHub?>(null)

    private companion object {
        const val SMALL = 0.85f
        const val SID = "s-nebrio"
        const val BASH = "Needs you · Nebrio · Bash. "
        val LONG = listOf(
            "cd /home/owner/projects/hypernova/.claude/worktrees/agents-home && git merge --no-edit new-cc327-mcp 2>&1 | tail -1",
            "c=\$(git status --porcelain | grep -E '^(UU|AA|DU|UD)'); echo \"\$c\"",
            "if [ -n \"\$c\" ]; then echo \"\$c\" | grep -q DECISIONS && python3 -I /tmp/union.py docs/DECISIONS.md; fi",
            "cd daemon && node --test test/mcp-screen.test.ts test/mcp-session.test.ts 2>&1 | grep -E '^(pass|fail)'",
        ).joinToString("\n")
    }

    @Before fun setUp() {
        resetPrefs()
    }

    private fun hub(vararg asks: WApproval) = FakeHub(
        sessions = listOf(Samples.session(SID, "Nebrio", SessionState.NeedsYou, 1)),
        approvals = mapOf(SID to asks.toList()),
    )

    private fun question() = Samples.bashAsk("ap-q", SID, "x").copy(
        kind = "inquiry", toolName = "AskUserQuestion", summary = "AskUserQuestion: Which version scheme should the release use?",
        input = emptyMap(), alwaysRules = emptyList(),
        questions = listOf(Question("Which version scheme should the release use?", "Version", false, listOf(Question.Option("Semver", null), Question.Option("CalVer", null)))),
    )

    private fun plan() = Samples.bashAsk("ap-p", SID, "x").copy(
        kind = "proposal", toolName = "ExitPlanMode", summary = "ExitPlanMode", input = emptyMap(), alwaysRules = emptyList(),
        plan = "## Move the banner to two lines\n\n1. Build the summary.\n2. Draw it.",
    )

    /** The banner as App.kt places it: the notice, its ask from the hub, Open and put away as the root does. */
    private fun show(hub: FakeHub, n: Notice) {
        hubNow = hub
        notice = n
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    val shown = notice
                    NoticeHost(
                        shown,
                        onOpen = { opened += it; notice = null },
                        onDismiss = { notice = null },
                        ask = needsYouAsk(shown, hubNow, onAnswered = { notice = null }),
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun approvalNotice(a: WApproval) = Notice("a:${a.id}", Notice.Kind.Approval, SID, "Nebrio", a.summary)

    private fun button(word: String) = rule.onNode(hasText(word) and hasClickAction())
    private fun noButton(word: String) = rule.onAllNodes(hasText(word)).assertCountEquals(0)

    private fun said(prefix: String) = rule.onNode(SemanticsMatcher("said starts with '$prefix'") { n ->
        n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(prefix) }
    })

    private fun saidText(prefix: String): String = said(prefix).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first()

    private fun bannerHeight(prefix: String): Float = said(prefix).fetchSemanticsNode().boundsInRoot.height

    @Test fun aLongBashCommandShowsOnlyTheShortLineWithDenyAndAllow() {
        val a = Samples.bashAsk("ap-long", SID, LONG)
        val h = hub(a)
        show(h, approvalNotice(a))
        val sentence = saidText(BASH)
        assertTrue("one cut line of it: $sentence", sentence.endsWith("…"))
        assertTrue(sentence.length <= BASH.length + NeedsYouSummary.LINE_MAX)
        assertFalse("nothing past the first line's words", sentence.contains("porcelain"))
        assertFalse(sentence.contains("mcp-session"))
        button(str(R.string.deny)).assertExists()
        button(str(R.string.allow)).assertExists()
        noButton(str(R.string.notif_open))
        rule.snap("needs_you_banner_long")
        val long = bannerHeight(BASH)

        // The same banner for a one-line command is at most one line shorter: the long one keeps to two lines.
        val short = Samples.bashAsk("ap-short", SID, "npm test")
        hubNow = hub(short)
        notice = approvalNotice(short)
        rule.waitForIdle()
        val one = bannerHeight(BASH)
        val line = with(Density(rule.density.density, SMALL)) { 17.sp.toPx() }
        assertTrue("two lines at most: $long vs $one (a line is $line px)", long - one <= line * 1.6f)
        assertTrue("and taller than one line: $long vs $one", long > one)
    }

    @Test fun allowBesideACutCommandAnswersThatAsk() {
        val a = Samples.bashAsk("ap-long", SID, LONG)
        val h = hub(a)
        show(h, approvalNotice(a))
        assertTrue(saidText(BASH).endsWith("…"))
        button(str(R.string.allow)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerApproval(ap-long, Allow)"), h.calls.filter { it.startsWith("answerApproval") })
        assertNull("the root put it away once the computer had it", notice)
        assertTrue("not opened", opened.isEmpty())
    }

    @Test fun aShortCommandHasDenyAndAllowAndAllowAnswersIt() {
        val a = Samples.bashAsk("ap-test", SID, "npm test --prefix daemon")
        val h = hub(a)
        show(h, approvalNotice(a))
        assertEquals("${BASH}npm test --prefix daemon", saidText("Needs you"))
        button(str(R.string.deny)).assertExists()
        button(str(R.string.allow)).assertExists()
        noButton(str(R.string.notif_open))
        rule.snap("needs_you_banner_short")

        button(str(R.string.allow)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerApproval(ap-test, Allow)"), h.calls.filter { it.startsWith("answerApproval") })
        assertNull("the root put it away once the computer had it", notice)
        assertTrue("not opened", opened.isEmpty())
    }

    @Test fun anAnswerThatDidntGetThroughBringsTheButtonsBack() {
        val a = Samples.bashAsk("ap-test", SID, "npm test")
        val h = hub(a).apply { answerOk = false }
        show(h, approvalNotice(a))
        button(str(R.string.deny)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerApproval(ap-test, Deny)"), h.calls.filter { it.startsWith("answerApproval") })
        assertEquals("still shown", "a:ap-test", notice?.id)
        button(str(R.string.deny)).assertExists()
        button(str(R.string.allow)).assertExists()
    }

    @Test fun aSecretInTheCommandIsMaskedAndAllowSendsTheRealAllow() {
        val a = Samples.bashAsk("ap-secret", SID, "DB_PASSWORD=letmein ./migrate")
        val h = hub(a)
        show(h, approvalNotice(a))
        val sentence = saidText(BASH)
        assertFalse(sentence.contains("letmein"))
        assertTrue(sentence.contains("•••"))
        button(str(R.string.deny)).assertExists()
        button(str(R.string.allow)).assertExists()
        noButton(str(R.string.notif_open))
        rule.snap("needs_you_banner_secret")
        // Allow answers the ask itself by its id, not the masked words shown.
        button(str(R.string.allow)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerApproval(ap-secret, Allow)"), h.calls.filter { it.startsWith("answerApproval") })
        assertNull(notice)
    }

    @Test fun aQuestionSaysQuestionAndOnlyOpens() {
        val a = question()
        show(hub(a), Notice("a:ap-q", Notice.Kind.Question, SID, "Nebrio", a.summary))
        assertEquals("Needs you · Nebrio · Question. Which version scheme should the release use?", saidText("Needs you"))
        button(str(R.string.notif_open)).assertExists()
        noButton(str(R.string.allow))
        noButton(str(R.string.deny))
        rule.snap("needs_you_banner_question")
        button(str(R.string.notif_open)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("a:ap-q"), opened.map { it.id })
    }

    @Test fun aPlanSaysPlanAndOnlyOpens() {
        val a = plan()
        show(hub(a), Notice("a:ap-p", Notice.Kind.Plan, SID, "Nebrio", a.summary))
        assertEquals("Needs you · Nebrio · Plan. Move the banner to two lines", saidText("Needs you"))
        button(str(R.string.notif_open)).assertExists()
        noButton(str(R.string.allow))
        noButton(str(R.string.deny))
        rule.snap("needs_you_banner_plan")
    }

    @Test fun anAskAnsweredElsewhereKeepsOnlyOpenAndItsWordsMasked() {
        val n = Notice("a:ap-gone", Notice.Kind.Approval, SID, "Nebrio", "Bash: curl -u admin:hunter2 https://example.test/deploy")
        show(hub(), n)
        val sentence = saidText("Needs you · Nebrio. ")
        assertFalse(sentence.contains("hunter2"))
        button(str(R.string.notif_open)).assertExists()
        noButton(str(R.string.allow))
        noButton(str(R.string.deny))
    }

    @Test fun anotherKindOfNoticeIsTheBannerAsBefore() {
        show(hub(), Notice("Finished:$SID:1", Notice.Kind.Finished, SID, "Nebrio", "Done. Want me to commit?"))
        rule.onNode(hasText("Done. Want me to commit?")).assertExists()
        noButton(str(R.string.notif_open))
        rule.onAllNodes(hasContentDescription("Needs you", substring = true)).assertCountEquals(0)
    }

    @Test fun aCommandOfTheSummarysLengthIsWholeAndAllowed() {
        // The banner and the notification read one rule: a command of the limit's length on one line is whole.
        val fits = "echo" + " hi".repeat(25) + "x"
        assertEquals(NeedsYouSummary.LINE_MAX, fits.length)
        val a = Samples.bashAsk("ap-fits", SID, fits)
        show(hub(a), approvalNotice(a))
        assertEquals(BASH + fits, saidText(BASH))
        button(str(R.string.allow)).assertExists()
        rule.snap("needs_you_banner_whole")
    }
}

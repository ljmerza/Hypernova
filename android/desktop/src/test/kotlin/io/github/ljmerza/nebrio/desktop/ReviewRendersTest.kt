package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.ReviewCalls
import io.github.ljmerza.nebrio.data.ReviewPart
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.SidePane
import io.github.ljmerza.nebrio.ui.review.ReviewTags
import io.github.ljmerza.nebrio.ui.session.REVIEW_TAG
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Review changes in the side pane, drawn at three window sizes in desktop/build/renders (review-*.png), for someone to look at. The data is invented. */
@OptIn(ExperimentalTestApi::class)
class ReviewRendersTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val boxed = "Charge tax on every invoice"
    private val billing = "/home/dev/ledgerline"
    private val at = ReviewCalls.path("s1")

    private fun file(location: String, standing: String, plus: Int?, minus: Int?, isNew: Boolean = false) =
        JSONObject().put("location", location).put("standing", standing).put("newFile", isNew).put("plusLines", plus ?: JSONObject.NULL).put("minusLines", minus ?: JSONObject.NULL).put("nonText", plus == null)

    private val long = "src/billing/invoices/exports/stream/InvoiceExportStreamWriterWithBackpressure.kt"
    private val patch = """
        diff --git a/src/billing/Tax.kt b/src/billing/Tax.kt
        --- a/src/billing/Tax.kt
        +++ b/src/billing/Tax.kt
        @@ -12,7 +12,11 @@ class Tax(private val rates: RateTable) {
             fun on(invoice: Invoice): Money {
        -        return Money.ZERO
        +        val rate = rates.forCountry(invoice.country)
        +        // Rounded per line, as the accountants do, never on the total.
        +        return invoice.lines.fold(Money.ZERO) { sum, line -> sum + (line.net * rate).rounded() }
             }
        @@ -40,3 +44,3 @@ class Tax(private val rates: RateTable) {
             companion object {
        -        const val DEFAULT_RATE = 0.0
        +        const val DEFAULT_RATE = 0.2
             }
    """.trimIndent() + "\n"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        val isolation = JSONObject().put("network", "internet").put("directories", JSONArray().put(JSONObject().put("location", "$billing-copy").put("isWritable", true)))
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(session("s1", state = "resting", title = boxed) { put("workspaceName", "ledgerline-copy").put("workFolder", "$billing-copy").put("llm", "claude-opus").put("isolation", isolation) }),
        )
        d.ok("GET", "/api/chats/s1/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
        d.ok("GET", "/api/chats/s1/isolated-checks", JSONObject().put("checks", JSONArray()))
        val review = JSONObject()
            .put("isRepo", true).put("folder", "$billing-copy").put("branch", "tax-on-invoices").put("head", "23136b453a3d").put("since", "3e7c8dadb96a")
            .put("commits", JSONArray().put(JSONObject().put("id", "23136b453a3d").put("subject", "feat: tax on every invoice, per line").put("files", 1))
                .put(JSONObject().put("id", "9c2f01aa7d34").put("subject", "test: the rounding of a line").put("files", 1))
                .put(JSONObject().put("id", "5e8a113be902").put("subject", "chore: the rate table's countries")))
            .put("moreCommits", 0).put("hasMerges", false)
            .put("committed", JSONArray(listOf(file("src/billing/Tax.kt", "M", 38, 6), file(long, "A", 120, 0), file("migrations/0042_tax_column.sql", "A", 4, 0), file(".claude/settings.json", "M", 3, 1), file("assets/logo.png", "M", null, null))))
            .put("uncommitted", JSONArray(listOf(file("NOTES.md", "A", 9, 0, isNew = true), file("src/billing/Rates.kt", "M", 2, 2))))
            .put("flagged", JSONArray().put(JSONObject().put("location", "migrations/0042_tax_column.sql").put("why", "protected")).put(JSONObject().put("location", ".claude/settings.json").put("why", "runs")))
            .put("protectedGlobs", 2).put("notShown", 1).put("beyondShown", false).put("plusTotal", 176).put("minusTotal", 9).put("real", billing)
        d.on("GET", at) { json(200, review) }
        d.on("GET", "$at/diff") { json(200, JSONObject().put("location", "src/billing/Tax.kt").put("patch", patch).put("cutShort", false).put("nonText", false)) }
        d.on("POST", "$at/bring") { r ->
            if (r.json.optBoolean("sure")) json(200, JSONObject().put("how", "apply").put("folder", billing).put("branch", "main").put("head", "0123456789ab").put("count", 3))
            else FakeDaemon.refusal(403, "confirm_needed", "Applies the copy’s 3 commits onto main in $billing, as new commits there. Nothing is pushed.")
        }
        DesktopRig.main {
            shell.side.set(SideWidth.DEFAULT)
            SidePane.close()
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(boxed)
        waitForIdle()
        val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
        until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(said, substring = true)).performClick()
        waitForIdle()
        onNodeWithText(DesktopStrings.getString(Str.session_sheet_title)).performClick()
        waitForIdle()
        until("the entry") { onAllNodes(hasTestTag(REVIEW_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        render("review-0-entry")
        onNodeWithTag(REVIEW_TAG, useUnmergedTree = true).performScrollTo().performClick()
        waitForIdle()
        until("the review") { onAllNodes(hasText("migrations/0042_tax_column.sql")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.pick() {
        onNodeWithTag(ReviewTags.file(ReviewPart.Committed, "src/billing/Tax.kt"), useUnmergedTree = true).performScrollTo().performClick()
        until("its lines") { onAllNodes(hasText("rates.forCountry", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.ask() {
        onNodeWithTag(ReviewTags.apply, useUnmergedTree = true).performScrollTo().performClick()
        until("the ask") { onAllNodes(hasTestTag(ReviewTags.ask), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag(ReviewTags.ask, useUnmergedTree = true).performScrollTo()
        waitForIdle()
    }

    @Test fun wide() = runDesktopComposeUiTest(1600, 900) {
        up()
        assertTrue(render("review-wide-list").length() > 0)
        pick()
        render("review-wide-lines")
        // A wider pane: the list and the lines side by side.
        DesktopRig.main { shell.side.set(960.dp) }
        waitForIdle()
        render("review-wide-beside")
        ask()
        render("review-wide-ask")
    }

    @Test fun ordinary() = runDesktopComposeUiTest(1200, 800) {
        up()
        render("review-ordinary-list")
        pick()
        render("review-ordinary-lines")
    }

    @Test fun ordinaryAsk() = runDesktopComposeUiTest(1200, 800) {
        up()
        ask()
        render("review-ordinary-ask")
        onNodeWithText(Ui.desk_review_confirm_yes.text()).performScrollTo().performClick()
        until("the answer") { onAllNodes(hasTestTag(ReviewTags.notice), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        render("review-ordinary-done")
    }

    @Test fun narrow() = runDesktopComposeUiTest(600, 700) {
        up()
        render("review-narrow-list")
        pick()
        render("review-narrow-lines")
    }

    @Test fun narrowAsk() = runDesktopComposeUiTest(600, 700) {
        up()
        ask()
        render("review-narrow-ask")
    }
}

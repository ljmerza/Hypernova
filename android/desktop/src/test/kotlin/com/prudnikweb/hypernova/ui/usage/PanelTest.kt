package com.prudnikweb.hypernova.ui.usage

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PanelTest {
    @get:Rule val rule = createComposeRule()

    private val look = UsageLook(
        ink = Color(0xFF111111), muted = Color(0xFF777777), faint = Color(0xFFBBBBBB),
        bar = Color(0xFF2266FF), barTrack = Color(0xFFDDDDDD),
        warn = Color(0xFFFF9900), danger = Color(0xFFDD0000), rule = Color(0xFFCCCCCC),
        title = TextStyle(fontSize = 18.sp), body = TextStyle(fontSize = 15.sp),
        small = TextStyle(fontSize = 12.sp), figure = TextStyle(fontSize = 15.sp),
    )
    private val clock = UsageClock { at, _ -> if (at - now < DAY_MS) "8:40 PM" else "Sat 9:00 AM" }
    private val now = 2_000L * WEEK_MS
    // A week window on day 3: 2 days 4.8 hours elapsed = 31.43%
    private val weekReset = now - 2 * DAY_MS - 5 * HOUR_MS + WEEK_MS

    private fun section(id: String = "cc", title: String = "Claude Code", rows: List<UsageWindowRow>, note: String? = null,
                        place: String? = "devbox", plan: String? = "Max") =
        UsageSection(id, title, place, plan, note, rows)

    private fun show(vararg sections: UsageSection, clk: UsageClock = clock) {
        rule.setContent { UsagePanel(sections.toList(), now, clk, look) }
    }

    private fun color(c: Color) = SemanticsMatcher.expectValue(DrawnColor, c)
    private fun text(t: String) = rule.onNodeWithText(t, useUnmergedTree = true)

    @Test fun emptyState() {
        show()
        text("No usage to show yet.").assertIsDisplayed().assert(color(look.muted))
        rule.onAllNodesWithText("Resets", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun headingLine() {
        show(section(rows = emptyList(), note = "Waiting for numbers"))
        text("Claude Code").assert(color(look.ink))
        text("devbox").assert(color(look.muted))
        text("Max").assert(color(look.muted))
        text("Waiting for numbers").assert(color(look.warn))
        rule.onNode(isHeading() and hasText("Claude Code")).assertExists()
    }

    @Test fun headingWithoutPlaceOrPlan() {
        show(section(rows = emptyList(), place = null, plan = null))
        text("Claude Code").assertExists()
        rule.onAllNodesWithText("Max", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun barColours() {
        fun r(u: Float, limited: Boolean = false) = UsageWindowRow(WindowKind.Short, "5 hours", u, null, limited)
        show(section(rows = listOf(r(0.79f), r(0.80f), r(1.0f), r(0.2f, limited = true))))
        rule.onNodeWithTag(UsageTags.bar("cc", 0), useUnmergedTree = true).assert(color(look.bar))
        rule.onNodeWithTag(UsageTags.bar("cc", 1), useUnmergedTree = true).assert(color(look.warn))
        rule.onNodeWithTag(UsageTags.bar("cc", 2), useUnmergedTree = true).assert(color(look.danger))
        rule.onNodeWithTag(UsageTags.bar("cc", 3), useUnmergedTree = true).assert(color(look.danger))
        text("79%").assertExists(); text("80%").assertExists(); text("100%").assertExists()
    }

    @Test fun weekLinesOverPace() {
        // 36.5% used vs 31.55% elapsed -> 5 over
        show(section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.365f, weekReset))))
        rule.onAllNodesWithText("7 days", useUnmergedTree = true)[0].assert(color(look.ink))
        text("37%").assert(color(look.ink))
        text("Day 3 of 7").assert(color(look.muted))
        text("5% over pace").assert(color(look.warn))
        // 36.5% after 53 h reaches 100% at about 145 h, before the 168 h reset
        text("Runs out Sat at this pace").assert(color(look.warn))
    }

    @Test fun underAndOnPace() {
        show(section(rows = listOf(
            UsageWindowRow(WindowKind.Week, "7 days", 0.265f, weekReset),
            UsageWindowRow(WindowKind.ModelWeek, "Fable, 7 days", 0.31f, weekReset),
        )))
        text("5% under pace").assert(color(look.muted))
        text("On pace").assert(color(look.muted))
        rule.onAllNodesWithText("Runs out", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun runsOutWithDayName() {
        // 90% used on day 3 -> runs out well before reset, more than a day away
        show(section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.6f, weekReset))))
        text("Runs out Sat at this pace").assert(color(look.warn))
    }

    @Test fun runsOutEarlyWhenNoDayName() {
        show(section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.6f, weekReset))), clk = { _, _ -> "8:40 PM" })
        text("Runs out early at this pace").assert(color(look.warn))
    }

    @Test fun limitedLineAlone() {
        show(section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 1.0f, weekReset, limited = true))))
        text("At its limit").assert(color(look.danger))
        rule.onAllNodesWithText("pace", substring = true, useUnmergedTree = true).assertCountEquals(0)
        text("Day 3 of 7").assertExists()
        text("100%").assertExists()
    }

    @Test fun shortRowHasNoPaceOrDayLine() {
        show(section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.42f, now + 2 * HOUR_MS))))
        text("42%").assertExists()
        rule.onAllNodesWithText("Day ", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("pace", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun weekWithoutResetHasNoDayOrPace() {
        show(section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.42f, null))))
        text("42%").assertExists()
        rule.onAllNodesWithText("Day ", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("pace", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Resets", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun everyKindDrawnTheSame() {
        val kinds = WindowKind.entries
        show(section(rows = kinds.map { UsageWindowRow(it, "w ${it.name}", 0.5f, null) }))
        val structures = kinds.indices.map { i ->
            val node = rule.onNodeWithTag(UsageTags.row("cc", i), useUnmergedTree = true).fetchSemanticsNode()
            fun shape(n: androidx.compose.ui.semantics.SemanticsNode): String =
                (if (n.config.getOrNull(SemanticsProperties.Text) != null) "T" else "N") +
                    "[" + n.children.joinToString(",") { shape(it) } + "]"
            shape(node) to node.size
        }
        assertEquals(1, structures.map { it.first }.distinct().size, structures.toString())
        assertEquals(1, structures.map { it.second }.distinct().size, structures.toString())
    }

    @Test fun resetsOneSection() {
        show(section(rows = listOf(
            UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + 2 * HOUR_MS + 50 * MINUTE_MS),
            UsageWindowRow(WindowKind.Week, "7 days", 0.4f, null),
            UsageWindowRow(WindowKind.ModelWeek, "Fable, 7 days", 0.4f, now + 5 * DAY_MS + HOUR_MS),
        )))
        rule.onNode(isHeading() and hasText("Resets")).assertExists()
        val inResets = hasAnyAncestor(hasTestTag(UsageTags.Resets))
        rule.onNode(hasText("5 hours") and inResets, useUnmergedTree = true).assertExists()
        rule.onNode(hasText("in 2h 50m, 8:40 PM") and inResets, useUnmergedTree = true).assertExists()
        rule.onNode(hasText("Fable, 7 days") and inResets, useUnmergedTree = true).assertExists()
        rule.onNode(hasText("in 5d 1h, Sat 9:00 AM") and inResets, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithTag(UsageTags.reset("cc", 1), useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Claude Code 5 hours", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun resetsSeveralSectionsInOrderWithTitles() {
        show(
            section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + 12 * MINUTE_MS))),
            section(id = "cx", title = "Codex", place = null, plan = null,
                rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.1f, now + 30_000))),
        )
        text("Claude Code 5 hours").assertExists()
        text("in 12m, 8:40 PM").assertExists()
        text("Codex 5 hours").assertExists()
        text("in under a minute, 8:40 PM").assertExists()
        val a = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode().positionInRoot.y
        val b = rule.onNodeWithTag(UsageTags.reset("cx", 0)).fetchSemanticsNode().positionInRoot.y
        assertTrue(a < b)
        // two sections + resets -> two rules
        rule.onAllNodesWithTag(UsageTags.Rule, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test fun pastReset() {
        show(section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now - MINUTE_MS))))
        text("Resetting now").assertExists()
        rule.onAllNodesWithText("8:40 PM", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun rowSemantics() {
        show(section(rows = listOf(
            UsageWindowRow(WindowKind.Week, "7 days", 0.365f, weekReset),
            UsageWindowRow(WindowKind.Short, "5 hours", 0.24f, null),
            UsageWindowRow(WindowKind.Week, "7 days", 1f, weekReset, limited = true),
            UsageWindowRow(WindowKind.Week, "7 days", 0.6f, weekReset),
        )))
        fun desc(i: Int) = rule.onNodeWithTag(UsageTags.row("cc", i)).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].single()
        assertEquals("7 days, 37 percent used, day 3 of 7, 5 percent over pace, runs out Sat at this pace.", desc(0))
        assertEquals("5 hours, 24 percent used.", desc(1))
        assertEquals("7 days, 100 percent used, day 3 of 7, at its limit.", desc(2))
        assertEquals("7 days, 60 percent used, day 3 of 7, 28 percent over pace, runs out Sat at this pace.", desc(3))
        val reset = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].single()
        assertTrue(reset.startsWith("7 days resets in 4 days"), reset)
    }
}

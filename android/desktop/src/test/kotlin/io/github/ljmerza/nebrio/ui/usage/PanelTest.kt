package io.github.ljmerza.nebrio.ui.usage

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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class PanelTest {
    @get:Rule val rule = createComposeRule()

    private val look = UsageLook(
        ink = Color(0xFF111111), muted = Color(0xFF777777), faint = Color(0xFFBBBBBB),
        bar = Color(0xFF2266FF), barTrack = Color(0xFFDDDDDD),
        warn = Color(0xFFFF9900), danger = Color(0xFFDD0000), rule = Color(0xFFCCCCCC),
        band = Color(0xFFEEF0F4),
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
        rule.onAllNodesWithText("Runs out", substring = true, useUnmergedTree = true).assertCountEquals(0)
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

    @Test fun noRunOutEstimateFarOverPace() {
        // 60% used on day 3 would once have shown a run-out day; now only the pace words
        show(section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.6f, weekReset))))
        text("Day 3 of 7").assert(color(look.muted))
        text("28% over pace").assert(color(look.warn))
        rule.onAllNodesWithText("Runs out", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("at this pace", substring = true, useUnmergedTree = true).assertCountEquals(0)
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

    private fun inSectionResets(id: String = "cc") = hasAnyAncestor(hasTestTag(UsageTags.resets(id)))

    @Test fun resetsOneSection() {
        show(section(rows = listOf(
            UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + 2 * HOUR_MS + 50 * MINUTE_MS),
            UsageWindowRow(WindowKind.Week, "7 days", 0.4f, null),
            UsageWindowRow(WindowKind.ModelWeek, "Fable, 7 days", 0.4f, now + 5 * DAY_MS + HOUR_MS),
        )))
        val label = rule.onNode(hasText("Resets") and inSectionResets(), useUnmergedTree = true)
        label.assert(color(look.muted))
        rule.onAllNodesWithText("Resets", useUnmergedTree = true).assertCountEquals(1)
        val labelStyle = layoutOf(label.fetchSemanticsNode()).layoutInput.style
        assertEquals(look.small.fontSize, labelStyle.fontSize)
        val inResets = inSectionResets()
        rule.onNode(hasText("5 hours") and inResets, useUnmergedTree = true).assertExists()
        rule.onNode(hasText("in 2h 50m, 8:40 PM") and inResets, useUnmergedTree = true).assertExists()
        rule.onNode(hasText("Fable, 7 days") and inResets, useUnmergedTree = true).assertExists()
        rule.onNode(hasText("in 5d 1h, Sat 9:00 AM") and inResets, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithTag(UsageTags.reset("cc", 1), useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Claude Code 5 hours", useUnmergedTree = true).assertCountEquals(0)
        // in order, and after the section's last row, inside the section
        val lastRow = rule.onNodeWithTag(UsageTags.row("cc", 2)).fetchSemanticsNode()
        val labelNode = label.fetchSemanticsNode()
        val first = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode()
        val second = rule.onNodeWithTag(UsageTags.reset("cc", 2)).fetchSemanticsNode()
        assertTrue(labelNode.top >= lastRow.bottom)
        assertTrue(first.top >= labelNode.bottom && second.top >= first.bottom)
        val sec = rule.onNodeWithTag(UsageTags.section("cc")).fetchSemanticsNode()
        assertTrue(second.bottom <= sec.bottom)
        // no panel-wide Resets: only the one section, so only its own band
        rule.onAllNodesWithTag(UsageTags.band("cc"), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun resetsSeveralSectionsEachUnderItsOwnRows() {
        show(
            section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + 12 * MINUTE_MS))),
            section(id = "cx", title = "Codex", place = null, plan = null,
                rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.1f, now + 30_000))),
        )
        rule.onAllNodesWithText("Claude Code 5 hours", useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Codex 5 hours", useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Resets", useUnmergedTree = true).assertCountEquals(2)
        rule.onNode(hasText("5 hours") and inSectionResets("cc"), useUnmergedTree = true).assertExists()
        rule.onNode(hasText("in 12m, 8:40 PM") and inSectionResets("cc"), useUnmergedTree = true).assertExists()
        rule.onNode(hasText("5 hours") and inSectionResets("cx"), useUnmergedTree = true).assertExists()
        rule.onNode(hasText("in under a minute, 8:40 PM") and inSectionResets("cx"), useUnmergedTree = true).assertExists()
        // Claude Code's resets come before Codex's band and heading
        val ccReset = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode()
        val cxBand = rule.onNodeWithTag(UsageTags.band("cx"), useUnmergedTree = true).fetchSemanticsNode()
        val codex = textNode("Codex")
        val cxReset = rule.onNodeWithTag(UsageTags.reset("cx", 0)).fetchSemanticsNode()
        assertTrue(ccReset.bottom <= cxBand.top)
        assertTrue(cxBand.top <= codex.top && codex.bottom <= cxBand.bottom && cxBand.bottom <= cxReset.top)
        val spoken = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].single()
        assertEquals("5 hours resets in 12 minutes, 8:40 PM.", spoken)
        // two sections -> two bands, one each
        rule.onAllNodesWithTag(UsageTags.band("cc"), useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithTag(UsageTags.band("cx"), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun sectionWithoutKnownResetHasNoResetsLabel() {
        show(
            section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.4f, null))),
            section(id = "cx", title = "Codex", place = null, plan = null,
                rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.1f, now + HOUR_MS))),
        )
        rule.onAllNodesWithTag(UsageTags.resets("cc"), useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithTag(UsageTags.resets("cx"), useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("Resets", useUnmergedTree = true).assertCountEquals(1)
        text("in 1h 0m, 8:40 PM").assertExists()
    }

    @Test fun pastReset() {
        show(section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now - MINUTE_MS))))
        text("Resetting now").assertExists()
        rule.onNode(hasText("Resetting now") and hasAnyAncestor(hasTestTag(UsageTags.resets("cc"))), useUnmergedTree = true)
            .assertExists()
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
        assertEquals("7 days, 37 percent used, day 3 of 7, 5 percent over pace.", desc(0))
        assertEquals("5 hours, 24 percent used.", desc(1))
        assertEquals("7 days, 100 percent used, day 3 of 7, at its limit.", desc(2))
        assertEquals("7 days, 60 percent used, day 3 of 7, 28 percent over pace.", desc(3))
        val reset = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].single()
        assertTrue(reset.startsWith("7 days resets in 4 days"), reset)
    }

    // ---- Change 2: nothing is cut off; what doesn't fit moves to its own line ----

    private fun showAt(widthDp: Int, vararg sections: UsageSection) {
        rule.setContent { Box(Modifier.width(widthDp.dp)) { UsagePanel(sections.toList(), now, clock, look) } }
    }

    private fun inResetsNode(t: String): SemanticsNode =
        rule.onNode(hasText(t) and hasAnyAncestor(hasTestTag(UsageTags.resets("cc"))), useUnmergedTree = true).fetchSemanticsNode()

    private fun textNode(t: String): SemanticsNode = text(t).fetchSemanticsNode()

    private fun layoutOf(n: SemanticsNode): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        n.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.single()
    }

    /** The text is drawn whole: not ellipsised, not clipped. */
    private fun assertWhole(n: SemanticsNode) {
        val l = layoutOf(n)
        val t = l.layoutInput.text
        for (i in 0 until l.lineCount) {
            assertFalse(l.isLineEllipsized(i), "ellipsis in $t")
            assertTrue(l.getLineRight(i) <= l.size.width + 0.5f, "line $i of $t wider than drawn: ${l.getLineRight(i)} > ${l.size.width}")
            assertTrue(l.getLineBottom(i) <= l.size.height + 0.5f, "line $i of $t below drawn height")
        }
        assertEquals(l.layoutInput.text.length, l.getLineEnd(l.lineCount - 1))
    }

    private val SemanticsNode.top get() = boundsInRoot.top
    private val SemanticsNode.bottom get() = boundsInRoot.bottom
    private val SemanticsNode.left get() = boundsInRoot.left
    private val SemanticsNode.right get() = boundsInRoot.right

    private val longName = "Fable and every other model together, 7 days"

    @Test fun resetLineFitsOnOneLineWhenWide() {
        showAt(600, section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + 2 * HOUR_MS + 50 * MINUTE_MS))))
        val name = inResetsNode("5 hours")
        val time = inResetsNode("in 2h 50m, 8:40 PM")
        assertWhole(name); assertWhole(time)
        assertTrue(time.top < name.bottom && name.top < time.bottom, "same line")
        assertTrue(time.left > name.right, "time at the right")
        val line = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode()
        assertEquals(line.boundsInRoot.right, time.right, 1f)
    }

    @Test fun narrowResetLineWrapsNameAndPutsTimeBelowLeftAligned() {
        showAt(160, section(rows = listOf(
            UsageWindowRow(WindowKind.ModelWeek, longName, 0.4f, now + 5 * DAY_MS + HOUR_MS),
            UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + 2 * HOUR_MS + 50 * MINUTE_MS),
        )))
        val name = inResetsNode(longName)
        val time = inResetsNode("in 5d 1h, Sat 9:00 AM")
        assertWhole(name); assertWhole(time)
        assertTrue(layoutOf(name).lineCount > 1, "long name wraps")
        assertTrue(time.top >= name.bottom, "time below the name")
        assertEquals(name.left, time.left, 0.5f)
        // the next reset line keeps its usual spacing, below the time
        val next = inResetsNode("5 hours")
        assertTrue(next.top >= time.bottom + 9f, "spacing kept: ${next.top} vs ${time.bottom}")
        // nothing spills past the panel
        val panel = rule.onNodeWithTag(UsageTags.resets("cc")).fetchSemanticsNode()
        assertTrue(name.right <= panel.boundsInRoot.right && time.right <= panel.boundsInRoot.right)
    }

    @Test fun narrowResetLineWithShortNameStacksTimeWhole() {
        showAt(150, section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + 5 * DAY_MS + HOUR_MS))))
        val name = inResetsNode("5 hours")
        val time = inResetsNode("in 5d 1h, Sat 9:00 AM")
        assertWhole(name); assertWhole(time)
        assertEquals(1, layoutOf(name).lineCount)
        assertTrue(time.top >= name.bottom)
        assertEquals(name.left, time.left, 0.5f)
    }

    @Test fun narrowHeadingWrapsInsteadOfCutting() {
        showAt(160, section(rows = emptyList(), place = "a-very-long-server-name.example", plan = "Max"))
        val title = textNode("Claude Code")
        val place = textNode("a-very-long-server-name.example")
        val plan = textNode("Max")
        listOf(title, place, plan).forEach { assertWhole(it) }
        assertTrue(place.top >= title.bottom, "place on its own line")
        assertTrue(plan.top >= place.bottom, "plan on its own line")
        assertEquals(title.left, place.left, 0.5f)
        assertEquals(title.left, plan.left, 0.5f)
        rule.onNode(isHeading() and hasText("Claude Code")).assertExists()
    }

    @Test fun wideHeadingStaysOnOneLine() {
        showAt(600, section(rows = emptyList()))
        val title = textNode("Claude Code"); val place = textNode("devbox"); val plan = textNode("Max")
        assertTrue(place.left > title.right && plan.left > place.right)
        assertTrue(place.top < title.bottom && plan.top < title.bottom)
    }

    @Test fun narrowRowWrapsNameAndMovesDayAndPercentBelow() {
        showAt(160, section(rows = listOf(UsageWindowRow(WindowKind.ModelWeek, longName, 0.365f, weekReset))))
        val inRow = hasAnyAncestor(hasTestTag(UsageTags.row("cc", 0)))
        val name = rule.onNode(hasText(longName) and inRow, useUnmergedTree = true).fetchSemanticsNode()
        val day = textNode("Day 3 of 7")
        val pct = textNode("37%")
        listOf(name, day, pct).forEach { assertWhole(it) }
        assertTrue(layoutOf(name).lineCount > 1)
        assertTrue(day.top >= name.bottom && pct.top >= name.bottom)
        assertEquals(name.left, day.left, 0.5f)
        // the bar still comes after the whole first line
        val bar = rule.onNodeWithTag(UsageTags.bar("cc", 0), useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(bar.top >= maxOf(day.bottom, pct.bottom))
    }

    @Test fun wideRowKeepsDayAndPercentAtTheRight() {
        showAt(600, section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.365f, weekReset))))
        val inRow = hasAnyAncestor(hasTestTag(UsageTags.row("cc", 0)))
        val name = rule.onNode(hasText("7 days") and inRow, useUnmergedTree = true).fetchSemanticsNode()
        val day = textNode("Day 3 of 7"); val pct = textNode("37%")
        assertTrue(day.left > name.right && pct.left > day.right)
        val row = rule.onNodeWithTag(UsageTags.row("cc", 0)).fetchSemanticsNode()
        assertEquals(row.boundsInRoot.right, pct.right, 1f)
        assertTrue(day.top < name.bottom && pct.top < name.bottom)
    }

    // ---- Change 4: each heading sits on a header band ----

    private fun bandNode(id: String = "cc") =
        rule.onNodeWithTag(UsageTags.band(id), useUnmergedTree = true).fetchSemanticsNode()
    private fun px(dp: Int) = with(rule.density) { dp.dp.toPx() }

    @Test fun bandHoldsTheHeadingLine() {
        showAt(400, section(rows = listOf(UsageWindowRow(WindowKind.Week, "7 days", 0.365f, weekReset))))
        val band = bandNode()
        rule.onNodeWithTag(UsageTags.band("cc"), useUnmergedTree = true).assert(color(look.band))
        val panel = rule.onNodeWithTag(UsageTags.Panel).fetchSemanticsNode()
        // full width, at least 44 dp tall, first band has nothing above it
        assertEquals(panel.left, band.left, 0.5f)
        assertEquals(panel.right, band.right, 0.5f)
        assertTrue(band.boundsInRoot.height >= px(44) - 0.5f, "band height ${band.boundsInRoot.height}")
        assertEquals(panel.top, band.top, 0.5f)
        // title, place and plan inside, 12 dp from the band's edges
        val title = textNode("Claude Code"); val place = textNode("devbox"); val plan = textNode("Max")
        listOf(title, place, plan).forEach {
            assertTrue(it.left >= band.left + px(12) - 0.5f && it.right <= band.right - px(12) + 0.5f)
            assertTrue(it.top >= band.top + px(12) - 0.5f && it.bottom <= band.bottom - px(12) + 0.5f)
        }
        assertEquals(band.left + px(12), title.left, 0.5f)
        assertEquals(band.right - px(12), plan.right, 1f)
        assertEquals(look.title.fontSize, layoutOf(title).layoutInput.style.fontSize)
        rule.onNode(isHeading() and hasText("Claude Code")).assertExists()
        // the content below stays where it was: inset 20 dp, below the band
        val rowNode = rule.onNodeWithTag(UsageTags.row("cc", 0)).fetchSemanticsNode()
        assertTrue(rowNode.top >= band.bottom)
        assertEquals(panel.left + px(20), rowNode.left, 0.5f)
        assertEquals(panel.right - px(20), rowNode.right, 0.5f)
    }

    @Test fun bandIsRounded() {
        showAt(300, section(rows = emptyList()))
        val img = rule.onNodeWithTag(UsageTags.band("cc"), useUnmergedTree = true).captureToImage().toPixelMap()
        // corner pixel is outside the 10 dp rounding; the middle of the left edge is filled
        assertTrue(img[0, 0] != look.band, "corner should be rounded")
        assertEquals(look.band, img[1, img.height / 2])
        assertEquals(look.band, img[img.width / 2, 1])
    }

    @Test fun noLineBetweenSectionsAndSpaceBeforeNextBand() {
        show(
            section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, now + HOUR_MS))),
            section(id = "cx", title = "Codex", place = null, plan = null,
                rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.1f, null))),
        )
        val cc = rule.onNodeWithTag(UsageTags.section("cc")).fetchSemanticsNode()
        val ccLast = rule.onNodeWithTag(UsageTags.reset("cc", 0)).fetchSemanticsNode()
        val cxBand = bandNode("cx")
        assertTrue(cxBand.top - ccLast.bottom >= px(28) - 0.5f, "gap ${cxBand.top - ccLast.bottom}")
        assertTrue(cxBand.top - cc.bottom >= px(28) - 0.5f)
        // and nothing drawn in that gap
        val panel = rule.onNodeWithTag(UsageTags.Panel).fetchSemanticsNode()
        fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap { all(it) }
        val between = all(rule.onNodeWithTag(UsageTags.Panel, useUnmergedTree = true).fetchSemanticsNode())
            .filter { it.id != panel.id && it.top >= cc.bottom - 0.5f && it.bottom <= cxBand.top + 0.5f && it.boundsInRoot.height > 0f }
        assertTrue(between.isEmpty(), "something between sections: $between")
    }

    @Test fun noteStaysUnderTheBand() {
        show(section(rows = listOf(UsageWindowRow(WindowKind.Short, "5 hours", 0.4f, null)), note = "These are from 14:05"))
        val band = bandNode()
        val note = textNode("These are from 14:05")
        assertTrue(note.top >= band.bottom, "note below the band")
        rule.onNodeWithText("These are from 14:05", useUnmergedTree = true).assert(color(look.warn))
        val rowNode = rule.onNodeWithTag(UsageTags.row("cc", 0)).fetchSemanticsNode()
        assertTrue(rowNode.top >= note.bottom)
    }

    @Test fun narrowBandGrowsWithItsHeading() {
        showAt(160, section(rows = emptyList(), place = "a-very-long-server-name.example", plan = "Max"))
        val band = bandNode()
        val title = textNode("Claude Code")
        val place = textNode("a-very-long-server-name.example")
        val plan = textNode("Max")
        listOf(title, place, plan).forEach {
            assertWhole(it)
            assertTrue(it.top >= band.top && it.bottom <= band.bottom - px(12) + 0.5f, "inside the band")
            assertTrue(it.right <= band.right - px(12) + 0.5f)
        }
        assertTrue(band.boundsInRoot.height > px(44), "band grew: ${band.boundsInRoot.height}")
        assertTrue(plan.top >= place.bottom && place.top >= title.bottom)
    }
}

package io.github.ljmerza.nebrio.ui.usage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How full the fullest window is, as the panel says it (FullestUsage.kt). */
class FullestUsageTest {
    private fun row(kind: WindowKind, used: Float, limited: Boolean = false) = UsageWindowRow(kind, "w", used, null, limited)
    private fun section(vararg rows: UsageWindowRow) = UsageSection("s", "Claude Code", null, null, null, rows.toList())

    @Test fun noWindowIsNoFigure() {
        assertNull(fullestUsage(emptyList()))
        assertNull(fullestUsage(listOf(section())))
    }

    @Test fun theFullestOfEveryWindowOfEverySection() {
        val got = fullestUsage(listOf(section(row(WindowKind.Short, 0.31f), row(WindowKind.Week, 0.62f)), section(row(WindowKind.ModelWeek, 0.4f))))
        assertEquals(FullestUsage(62, UsageTone.Quiet), got)
    }

    @Test fun theFigureIsTheOneThePanelShowsOnItsRow() {
        assertEquals(63, fullestUsage(listOf(section(row(WindowKind.Week, 0.625f))))!!.percent)
        assertEquals(0, fullestUsage(listOf(section(row(WindowKind.Week, 0f))))!!.percent)
    }

    @Test fun theColourIsTheBarsOwn() {
        assertEquals(UsageTone.Quiet, fullestUsage(listOf(section(row(WindowKind.Week, 0.79f))))!!.tone)
        assertEquals(UsageTone.Warn, fullestUsage(listOf(section(row(WindowKind.Week, 0.8f))))!!.tone)
        assertEquals(UsageTone.Danger, fullestUsage(listOf(section(row(WindowKind.Week, 1f))))!!.tone)
        assertEquals(UsageTone.Danger, fullestUsage(listOf(section(row(WindowKind.Short, 0.3f, limited = true), row(WindowKind.Week, 0.9f))))!!.tone)
    }
}

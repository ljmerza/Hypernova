package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ChartForm
import com.prudnikweb.hypernova.data.ChartWords
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.WChart
import com.prudnikweb.hypernova.ui.chat.ToolRow
import com.prudnikweb.hypernova.ui.platform.wordsNow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Claude Code's charts drawn under the call's tool row (ui/chat/ToolChart.kt; docs/DECISIONS.md, "Claude Code's charts, drawn
 * in the chat"): each of the five forms at the owner's size (378 dp, text at 0.85), what a screen reader hears, the tap that
 * shows the numbers, and the plain row when there's no chart or one this app can't read. Made-up numbers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h900dp")
class ToolChartTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val spy = AppSpy()
    private var words: Strings? = null

    private fun chart(json: String): WChart = WChart.read(JSONObject(json))!!

    private val bars = chart(
        """{"shape":"bars","heading":"Fruit in the bowl","measure":null,"across":"fruit","captions":["pear","apple","a quince from the tree behind the shed","plum"],
        "timestamps":null,"series":[{"handle":"count","readings":[5,3,2,1]}],"stacked":false,"ratioScale":false,"highlights":[],"remainder":null,"leftOut":2}""",
    )
    private val line = chart(
        """{"shape":"line","heading":"Build time","measure":"ms","across":"day","captions":["2026-11-17","2026-11-18","2026-11-19","2026-11-20","2026-11-21"],
        "timestamps":[1795046400000,1795132800000,1795219200000,1795305600000,1795392000000],
        "series":[{"handle":"p95","readings":[412,1200,390,455,401]},{"handle":"p50","readings":[201,240,198,230,205]}],
        "stacked":false,"ratioScale":false,"highlights":[{"moment":1,"caption":"cache off"}],"remainder":null,"leftOut":0}""",
    )
    private val columns = chart(
        """{"shape":"columns","heading":"Orders a week","measure":null,"across":"week","captions":["2026-W44","2026-W45","2026-W46"],
        "timestamps":[1793664000000,1794268800000,1794873600000],
        "series":[{"handle":"north","readings":[12,15,9]},{"handle":"south","readings":[7,9,11]}],"stacked":true,"ratioScale":false,"highlights":[],"remainder":null,"leftOut":0}""",
    )
    private val sparks = chart(
        """{"shape":"sparks","heading":"CPU by host","measure":"%","across":"time","captions":["09:00","09:05","09:10","09:15"],"timestamps":[0,300000,600000,900000],
        "series":[{"handle":"atlas","readings":[31,35,40,38]},{"handle":"vega","readings":[12,10,14,11]},{"handle":"lyra, the build box","readings":[55,61,58,60]}],
        "stacked":false,"ratioScale":false,"highlights":[],"remainder":null,"leftOut":0}""",
    )
    private val share = chart(
        """{"shape":"share","heading":"Lines of code","measure":null,"across":"language","captions":["Kotlin","TypeScript","Shell"],"timestamps":null,
        "series":[{"handle":"lines","readings":[52400,31900,2100]}],"stacked":false,"ratioScale":false,"highlights":[],"remainder":900,"leftOut":1}""",
    )

    private fun show(chart: WChart?, name: String = "chart", server: String? = "easel", failed: Boolean = false) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                    words = wordsNow()
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 16.dp)) {
                        ToolRow(Post.Call("t", name, chart?.title ?: "", server = server, broke = failed, trouble = if (failed) "boom" else null, chart = chart))
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun said(): String? =
        rule.onNodeWithTag("toolChart").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    private fun drawsAndSays(chart: WChart, picture: String) {
        show(chart)
        rule.onNodeWithTag("toolChart").assertExists().assertHasClickAction()
        assertEquals(ChartWords.said(chart, words!!), said())
        rule.snap(picture)
    }

    @Test fun bars() {
        drawsAndSays(bars, "tool_chart_bars")
        // Every label whole, the long one wrapped onto a second line, and what was left out said.
        rule.onNodeWithText("a quince from the tree behind the shed", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.chart_left_out, 2, 2), useUnmergedTree = true).assertExists()
        assertEquals("Bar chart: Fruit in the bowl. count: pear 5, apple 3, a quince from the tree behind the shed 2, plum 1. 2 more left out.", said())
    }

    @Test fun line() {
        drawsAndSays(line, "tool_chart_line")
        rule.onNodeWithText("| cache off · 2026-11-18", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("p95", useUnmergedTree = true).assertExists()
        assertEquals("Line chart: Build time. day from 2026-11-17 to 2026-11-21. p95: 412 ms, 1200 ms, 390 ms, 455 ms, 401 ms. p50: 201 ms, 240 ms, 198 ms, 230 ms, 205 ms.", said())
    }

    @Test fun columns() = drawsAndSays(columns, "tool_chart_columns")

    @Test fun sparks() {
        drawsAndSays(sparks, "tool_chart_sparks")
        rule.onNodeWithText("lyra, the build box", useUnmergedTree = true).assertExists()
    }

    @Test fun share() {
        drawsAndSays(share, "tool_chart_share")
        rule.onNodeWithText(str(R.string.chart_rest), useUnmergedTree = true).assertExists()
        assertTrue(said()!!.contains("rest 900"))
    }

    @Test fun aTapShowsTheNumbersAsATable() {
        show(bars)
        val tap = rule.onNodeWithTag("toolChart").fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)
        assertEquals(str(R.string.chart_open_numbers), tap?.label)
        val titles = { rule.onAllNodesWithText("Fruit in the bowl", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size }
        val before = titles()
        assertEquals(0, rule.onAllNodesWithText("plum", useUnmergedTree = true).fetchSemanticsNodes().size - 1)
        rule.onNodeWithTag("toolChart").performClick()
        rule.waitForIdle()
        assertEquals("the sheet's heading names the chart", before + 1, titles())
        // The table's cells: each name and its number, the column names first.
        for (cell in listOf("fruit", "count", "pear", "5", "plum", "1")) {
            assertTrue(cell, rule.onAllNodesWithText(cell, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        assertEquals(2, rule.onAllNodesWithText("plum", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.snap("tool_chart_numbers")
    }

    @Test fun aFailedCallKeepsItsErrorWithItsChart() {
        show(bars, failed = true)
        rule.onNodeWithText("boom", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("toolChart").assertExists()
    }

    @Test fun noChartIsThePlainToolRow() {
        show(null)
        assertEquals(0, rule.onAllNodesWithTag("toolChart").fetchSemanticsNodes().size)
    }

    @Test fun aChartThisAppCanNotReadIsThePlainRow() {
        assertNull(WChart.read(JSONObject("""{"shape":"radar","captions":["a"],"series":[{"handle":"n","readings":[1]}]}""")))
        assertNull(WChart.read(JSONObject("""{"shape":"bars","captions":["a","b"],"series":[{"handle":"n","readings":[1]}]}""")))
        assertEquals(ChartForm.Bars, bars.form)
    }
}

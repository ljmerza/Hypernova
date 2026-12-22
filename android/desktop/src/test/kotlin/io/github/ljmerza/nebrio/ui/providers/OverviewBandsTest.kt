package io.github.ljmerza.nebrio.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.providers.OverviewFacts
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Change 3: each block on the overview starts with a header band. */
class OverviewBandsTest {
    @get:Rule
    val rule = createComposeRule()

    private val paper = Color.White
    private val names = listOf("Claude Code", "Codex", "Providers for Claude Code")

    private fun show(f: OverviewFacts, width: Dp = 400.dp) {
        rule.setContent {
            Box(Modifier.background(paper)) {
                AgentsAndBackendsPage(f, TestLook, OverviewRecorder().host(), 1_000_000L, Modifier.requiredWidth(width).then(Tall))
            }
        }
        rule.waitForIdle()
    }

    private fun px(d: Dp): Int = with(rule.density) { d.roundToPx() }

    private fun headingNode(name: String): SemanticsNode =
        rule.allNodes().firstOrNull { n ->
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name } &&
                n.config.contains(SemanticsProperties.Heading)
        } ?: fail("No heading \"$name\" among ${rule.texts()}")

    /** The band's rectangle, found by walking out from the middle of its name while the pixels are `band`. */
    private fun bandAround(text: Rect, map: PixelMap): Rect {
        val x = text.left.roundToInt() - 2
        val y = text.center.y.roundToInt()
        assertEquals(TestLook.band, map[x, y], "no band behind its name")
        var top = y
        while (top > 0 && map[x, top - 1] == TestLook.band) top--
        var bottom = y
        while (bottom < map.height - 1 && map[x, bottom + 1] == TestLook.band) bottom++
        // Across, just above the name: inside the top padding, below the rounded corners.
        val across = (text.top.roundToInt() - 1).coerceAtLeast(top)
        var left = x
        while (left > 0 && map[left - 1, across] == TestLook.band) left--
        var right = x
        while (right < map.width - 1 && map[right + 1, across] == TestLook.band) right++
        return Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
    }

    private fun rowHas(map: PixelMap, y: Int, colour: Color): Boolean = (0 until map.width).any { map[it, y] == colour }

    @Test
    fun eachBlockStartsWithARoundedBandBetweenTheSideMargins() {
        show(facts(claude = claude(background = true), backends = listOf(included, openRouter())))
        val map = rule.onRoot().captureToImage().toPixelMap()
        val width = px(400.dp)
        val bands = names.map { name ->
            val text = headingNode(name).boundsInRoot
            val band = bandAround(text, map)
            // Change 5: the band spans the width between the host's side margins.
            val side = px(TestLook.side)
            assertEquals(side.toFloat(), band.left, "$name: band starts at the side margin")
            assertEquals((width - side - 1).toFloat(), band.right, "$name: band ends at the side margin")
            assertTrue(band.height + 1 >= px(44.dp), "$name: band at least 44 dp tall, was ${band.height + 1}")
            assertTrue(text.left - band.left >= px(12.dp) - 1, "$name: 12 dp inside at the start")
            assertTrue(text.top - band.top >= px(12.dp) - 1, "$name: 12 dp inside at the top")
            assertTrue(band.bottom - text.bottom >= px(12.dp) - 2, "$name: 12 dp inside at the bottom")
            // Rounded: the very corner is not filled, a little way along the top edge is.
            assertNotEquals(TestLook.band, map[band.left.toInt(), band.top.toInt()], "$name: corner rounded")
            assertEquals(TestLook.band, map[band.left.toInt() + px(12.dp), band.top.toInt() + 1], "$name: top edge filled")
            name to band
        }
        // In order, top to bottom.
        assertTrue(bands.zipWithNext().all { (a, b) -> a.second.bottom < b.second.top })
        // The overall heading is gone.
        assertFalse("Coding agents" in rule.texts())

        bands.forEachIndexed { i, (name, band) ->
            val top = band.top.toInt()
            val bottom = band.bottom.toInt()
            if (i > 0) {
                // At least 28 dp of nothing between the end of the block above and this band.
                for (y in (top - px(28.dp)) until top) {
                    assertTrue((0 until map.width).all { map[it, y] == paper }, "$name: something within 28 dp above the band at y=$y")
                }
            }
            // No divider directly above or below a band.
            for (y in (top - px(6.dp)).coerceAtLeast(0) until top) assertFalse(rowHas(map, y, TestLook.rule), "$name: divider above")
            for (y in (bottom + 1)..(bottom + px(6.dp))) assertFalse(rowHas(map, y, TestLook.rule), "$name: divider below")
        }
        // Dividers between rows inside a block are still there.
        val claudeBand = bands[0].second
        val codexBand = bands[1].second
        assertTrue(
            ((claudeBand.bottom.toInt() + 1) until codexBand.top.toInt()).count { rowHas(map, it, TestLook.rule) } >= 3,
            "dividers between Claude Code's rows",
        )
        rule.assertPlainText()
    }

    @Test
    fun bandNamesUseHeadingAndKeepTheirColours() {
        show(facts(claude = claude(installed = false), codex = null))
        names.forEach { name ->
            val node = headingNode(name)
            assertEquals(TestLook.heading.fontSize, node.layout()!!.layoutInput.style.fontSize, "$name in heading")
        }
        assertEquals("muted", rule.colourOf("Claude Code"))
        assertEquals("muted", rule.colourOf("Codex"))
        assertEquals("ink", rule.colourOf("Providers for Claude Code"))
        // Still the band behind each, and nothing after the providers band but the line saying why.
        val map = rule.onRoot().captureToImage().toPixelMap()
        names.forEach { bandAround(headingNode(it).boundsInRoot, map) }
        rule.assertPlainText()
    }

    @Test
    fun aNarrowPageWrapsTheNameAndTheBandGrows() {
        show(facts(claude = claude(installed = false), codex = null), width = 110.dp)
        val node = headingNode("Providers for Claude Code")
        val layout = node.layout()!!
        assertTrue(layout.lineCount > 1, "the name wraps")
        assertFalse(layout.hasVisualOverflow, "nothing cut off")
        val map = rule.onRoot().captureToImage().toPixelMap()
        val band = bandAround(node.boundsInRoot, map)
        assertTrue(band.height + 1 > px(44.dp), "the band grows taller")
        assertTrue(band.bottom >= node.boundsInRoot.bottom, "the band holds the whole name")
        rule.assertPlainText()
    }
}

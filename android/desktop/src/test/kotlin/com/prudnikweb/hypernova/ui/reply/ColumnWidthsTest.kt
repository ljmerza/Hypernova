package com.prudnikweb.hypernova.ui.reply

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ColumnWidthsTest {
    @Test
    fun `when every column fits on one line the room left goes to the text columns`() {
        val fit = fitColumns(listOf(30f, 20f), listOf(100f, 40f), listOf(true, false), visible = 300f, dp = 1f, fontScale = 1f)
        assertFalse(fit.scrolls)
        assertEquals(listOf(260, 40), fit.widths)
    }

    @Test
    fun `the room left is shared by text columns in proportion to their widest cells`() {
        val fit = fitColumns(listOf(10f, 10f, 10f), listOf(100f, 50f, 30f), listOf(true, true, false), 330f, 1f, 1f)
        assertEquals(listOf(200, 100, 30), fit.widths)
    }

    @Test
    fun `with no text column every column shares the room left`() {
        val fit = fitColumns(listOf(10f, 10f), listOf(100f, 50f), listOf(false, false), 300f, 1f, 1f)
        assertEquals(listOf(200, 100), fit.widths)
        assertFalse(fit.scrolls)
    }

    @Test
    fun `when the columns fit once wrapped each gets its floor and a share of what it still wants`() {
        val fit = fitColumns(listOf(40f, 50f, 30f), listOf(500f, 400f, 60f), listOf(true, true, false), 400f, 1f, 1f)
        assertFalse(fit.scrolls)
        assertEquals(400, fit.total)
        // floors 96, 96, 30; the rest goes in proportion to 404, 304 and 30.
        assertEquals(listOf(193, 170, 37), fit.widths)
        assertTrue(fit.widths[0] > fit.widths[1])
    }

    @Test
    fun `a text column's floor is held between 96 dp, its widest cell and 208 dp`() {
        // A column whose widest cell is narrower than 96 dp keeps that width as its floor.
        val narrow = fitColumns(listOf(20f, 300f), listOf(50f, 900f), listOf(true, true), 258f, 1f, 1f)
        assertEquals(listOf(50, 208), narrow.widths)
        assertFalse(narrow.scrolls)
    }

    @Test
    fun `a table too wide even wrapped scrolls with its columns at 208 dp or their widest cell`() {
        val fit = fitColumns(List(5) { 40f }, listOf(500f, 500f, 500f, 500f, 100f), List(5) { true }, 300f, 1f, 1f)
        assertTrue(fit.scrolls)
        assertEquals(listOf(208, 208, 208, 208, 100), fit.widths)
    }

    @Test
    fun `the 96 and 208 dp limits grow with the font scale and the density`() {
        val small = fitColumns(listOf(40f, 40f), listOf(500f, 500f), listOf(true, true), 300f, 1f, 1f)
        assertFalse(small.scrolls)
        val large = fitColumns(listOf(40f, 40f), listOf(500f, 500f), listOf(true, true), 300f, 1f, 2f)
        assertTrue(large.scrolls)
        assertEquals(listOf(416, 416), large.widths)
        val dense = fitColumns(listOf(40f, 40f), listOf(500f, 500f), listOf(true, true), 300f, 2f, 1f)
        assertEquals(listOf(416, 416), dense.widths)
    }

    @Test
    fun `a numeric column's floor is its least width`() {
        val fit = fitColumns(listOf(40f, 70f), listOf(500f, 70f), listOf(true, false), 200f, 1f, 1f)
        assertEquals(listOf(130, 70), fit.widths)
    }

    @Test
    fun `widths are whole pixels that add up`() {
        assertEquals(listOf(10, 11, 10), roundRunning(listOf(10.4f, 10.4f, 10.4f)))
        val fit = fitColumns(listOf(1f, 1f, 1f), listOf(10f, 10f, 10f), listOf(true, true, true), 100f, 1f, 1f)
        assertEquals(100, fit.total)
    }
}

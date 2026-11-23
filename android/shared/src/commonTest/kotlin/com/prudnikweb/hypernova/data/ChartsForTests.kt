package com.prudnikweb.hypernova.data

/**
 * A chart for tests, told apart by [name]: equal names give equal charts. The sealed parts' tests (data-models, chat-rows-v2)
 * take their charts from here, as their jobs' stand-in of the same name gives them one. Hand-written for Hypernova.
 */
fun chartForTests(name: String): WChart =
    WChart(ChartForm.Bars, name, null, "x", listOf("a", "b"), null, listOf(WChart.Series("n", listOf(1.0, 2.0))))

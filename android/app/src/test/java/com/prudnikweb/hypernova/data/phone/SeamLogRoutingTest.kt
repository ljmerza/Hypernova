package com.prudnikweb.hypernova.data.phone

import com.prudnikweb.hypernova.data.DialLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SeamLogRoutingTest {
    private data class Line(val level: LogLevel, val tag: String, val message: String, val t: Throwable?)

    private val system = mutableListOf<Line>()
    private val debug = mutableListOf<Line>()
    private var built = 0

    private val systemOutlet = LogOutlet { level, tag, message, t -> system += Line(level, tag, message, t) }
    private fun debugOutlet(asks: Boolean) = DebugOutlet { level, tag, t, message ->
        if (asks) { built++; debug += Line(level, tag, message(), t) }
    }

    private fun routing(debugBuild: Boolean, asks: Boolean = true) = LogRouting(debugBuild, systemOutlet, debugOutlet(asks))

    @Test fun everyLevelReachesTheDebugLogInLowerCase() {
        val r = routing(false)
        r.route(LogLevel.D, "Hub", "d")
        r.route(LogLevel.I, "Hub", "i")
        r.route(LogLevel.W, "Hub", "w")
        r.route(LogLevel.E, "Hub", "e")
        assertEquals(
            listOf(
                Line(LogLevel.D, "hub", "d", null), Line(LogLevel.I, "hub", "i", null),
                Line(LogLevel.W, "hub", "w", null), Line(LogLevel.E, "hub", "e", null),
            ),
            debug,
        )
    }

    @Test fun connectionLogDebugLineSkipped() {
        val r = routing(false)
        r.route(LogLevel.D, DialLog.TAG, "kept by the connection log")
        assertTrue(debug.isEmpty())
    }

    @Test fun connectionLogWarningKept() {
        val r = routing(false)
        r.route(LogLevel.W, DialLog.TAG, "warn")
        assertEquals(listOf(Line(LogLevel.W, DialLog.TAG.lowercase(), "warn", null)), debug)
    }

    @Test fun onlyTheExactTagIsSkipped() {
        val r = routing(false)
        r.route(LogLevel.D, DialLog.TAG.lowercase(), "x")
        assertEquals(1, debug.size)
    }

    @Test fun errorHandsOnItsThrowable() {
        val boom = RuntimeException("boom")
        routing(false).route(LogLevel.E, "Hub", "failed", boom)
        assertSame(boom, debug.single().t)
    }

    @Test fun systemLogOnlyInDebugBuild() {
        routing(false).route(LogLevel.I, "Hub", "x")
        assertTrue(system.isEmpty())
        val boom = RuntimeException()
        val r = routing(true)
        r.route(LogLevel.I, "Hub", "x")
        r.route(LogLevel.D, DialLog.TAG, "y")
        r.route(LogLevel.E, "Hub", "z", boom)
        assertEquals(
            listOf(
                Line(LogLevel.I, "Hub", "x", null), Line(LogLevel.D, DialLog.TAG, "y", null), Line(LogLevel.E, "Hub", "z", boom),
            ),
            system,
        )
    }

    @Test fun messageBuiltOnlyWhenAsked() {
        routing(false, asks = false).route(LogLevel.D, "Hub", "x")
        assertEquals(0, built)
        routing(false, asks = true).route(LogLevel.D, "Hub", "x")
        assertEquals(1, built)
    }
}

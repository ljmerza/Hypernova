package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexFacts
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.platform.ClockStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sections in Home's usage pop-up (AllowanceCards.kt, AllUsage): one computer's, or every computer's with "All servers"; and how a reset is said. */
class AllUsageTest {
    /** A computer's agents: what its hub would say. */
    private class FakeHub(val name: String, val claude: ClaudeFacts?, val codex: CodexFacts?)

    private val claude = ClaudeFacts(true, "2.1.0")
    private val noClaude = ClaudeFacts(false, null)
    private val codexOn = CodexFacts(present = true, isOn = true, linked = true)

    private fun part(id: String, hub: FakeHub, state: ReachState = ReachState.Open) =
        ServerPart(id, hub.name, state, hub, sessions = emptyList())

    private fun all(vararg parts: ServerPart<FakeHub>) = AllUsage.all(parts.toList(), { it.claude }, { it.codex })

    private fun shape(slots: List<UsageSlot<FakeHub>>) = slots.map { "${it.name}:${it.agent}" }

    @Test fun oneComputerIsAsBefore() {
        val hub = FakeHub("vega", claude, codexOn)
        val slots = AllUsage.of(hub, hub.claude, hub.codex)
        assertEquals(listOf(UsageAgent.Claude, UsageAgent.Codex), slots.map { it.agent })
        // The same keys as before, no name in the seam, never offline.
        assertEquals(listOf("usage", "codex-usage"), slots.map { it.key })
        assertTrue(slots.all { it.name == null && !it.offline })
        // Claude Code alone: one section.
        val alone = AllUsage.of(hub, claude, null).single()
        assertEquals(UsageAgent.Claude, alone.agent)
    }

    @Test fun everyComputersCardsInTheOrderPairedEachByItsOwnRule() {
        val slots = all(
            part("0", FakeHub("vega", claude, codexOn)),
            part("b", FakeHub("atlas", claude, null)),
            part("c", FakeHub("pico", noClaude, codexOn)),
        )
        assertEquals(listOf("vega:Claude", "vega:Codex", "atlas:Claude", "pico:Codex"), shape(slots))
        // Each card's hub is its own computer's.
        assertEquals(listOf("vega", "vega", "atlas", "pico"), slots.map { it.hub.name })
        assertEquals(listOf("0", "0", "b", "c"), slots.map { it.server })
    }

    @Test fun eachSectionKnowsItsComputer() {
        val slots = all(part("0", FakeHub("vega", claude, codexOn)), part("b", FakeHub("atlas", claude, null)))
        assertEquals(listOf("vega", "vega", "atlas"), slots.map { it.name })
        assertEquals(listOf(UsageAgent.Claude, UsageAgent.Codex, UsageAgent.Claude), slots.map { it.agent })
    }

    // ─── The reset's words (usageClock) ───

    private val at = java.time.ZonedDateTime.of(2026, 11, 10, 9, 5, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    private val sameDay = at - 3_600_000L
    private val otherDay = at - 25 * 3_600_000L

    @Test fun aResetTodayIsJustATimeInTwelveOrTwentyFourHours() {
        val zone = java.time.ZoneOffset.UTC
        assertEquals("9:05 AM", usageClock(ClockStyle(Locale.US, is24Hour = false), zone).resetWords(at, sameDay))
        assertEquals("09:05", usageClock(ClockStyle(Locale.US, is24Hour = true), zone).resetWords(at, sameDay))
    }

    @Test fun aResetAnotherDayIsWeekdayAndTimeInTwelveOrTwentyFourHours() {
        val zone = java.time.ZoneOffset.UTC
        assertEquals("Tue 9:05 AM", usageClock(ClockStyle(Locale.US, is24Hour = false), zone).resetWords(at, otherDay))
        assertEquals("Tue 09:05", usageClock(ClockStyle(Locale.US, is24Hour = true), zone).resetWords(at, otherDay))
    }

    @Test fun twoComputersOnTheSameAccountEachKeepTheirCard() {
        // Nothing tells two instances on one account apart from two accounts: one card per instance.
        val slots = all(part("0", FakeHub("vega", claude, null)), part("b", FakeHub("atlas", claude, null)))
        assertEquals(listOf("vega:Claude", "atlas:Claude"), shape(slots))
        assertEquals(2, slots.map { it.key }.toSet().size)
    }

    @Test fun keysAreUniqueAcrossComputers() {
        val slots = all(part("0", FakeHub("vega", claude, codexOn)), part("b", FakeHub("atlas", claude, codexOn)))
        assertEquals(listOf("usage:0", "codex-usage:0", "usage:b", "codex-usage:b"), slots.map { it.key })
    }

    @Test fun anOfflineComputersCardsStayAndSaySo() {
        val slots = all(
            part("0", FakeHub("vega", claude, null)),
            part("b", FakeHub("atlas", claude, codexOn), ReachState.Cut),
            part("c", FakeHub("pico", claude, null), ReachState.Reopening),
            part("d", FakeHub("mini", claude, null), ReachState.Opening),
        )
        assertEquals(listOf("vega:Claude", "atlas:Claude", "atlas:Codex", "pico:Claude", "mini:Claude"), shape(slots))
        // As the sessions' cards: reconnecting is still current, connecting (nothing heard yet) isn't.
        assertEquals(listOf(false, true, true, false, true), slots.map { it.offline })
    }

    @Test fun codexsCardNeedsItsState() {
        // Codex in use but its state gone: no Codex card (it would have nothing to draw).
        val hub = FakeHub("vega", claude, codexOn)
        assertEquals(listOf(UsageAgent.Claude), AllUsage.of(hub, hub.claude, null).map { it.agent })
    }

    @Test fun oneComputersCardsNameNoServerAndAreNeverOffline() {
        val one = AllUsage.of(FakeHub("vega", claude, codexOn), claude, codexOn)
        assertNull(one[1].server)
        assertFalse(one[1].offline)
    }
}

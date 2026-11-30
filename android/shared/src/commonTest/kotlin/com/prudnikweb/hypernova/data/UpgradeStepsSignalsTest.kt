package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.UpgradeSteps.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class UpgradeStepsSignalsTest {
    private val quiet: UpgradeState = UpgradeState.Quiet
    private val waiting: UpgradeState = UpgradeState.AwaitingLeave(7)
    private val fetching: UpgradeState = UpgradeState.Fetching(7, 10, 100)
    private val verifying: UpgradeState = UpgradeState.Verifying(7)
    private val asking: UpgradeState = UpgradeState.AskingOwner(7, true)
    private val broke: UpgradeState = UpgradeState.Broke(7, UpgradeTrouble.Offline, "gone")
    private val all = listOf(quiet, waiting, fetching, verifying, asking, broke)

    private fun same(s: UpgradeState, e: Signal) {
        assertSame("$e in $s", s, UpgradeSteps.next(s, e))
    }

    private fun gives(s: UpgradeState, e: Signal, expected: UpgradeState) {
        val got = UpgradeSteps.next(s, e)
        assertEquals("$e in $s", expected, got)
        if (expected === UpgradeState.Quiet) assertSame("$e in $s", UpgradeState.Quiet, got)
        else if (s != expected) assertNotSame(s, got)
    }

    // ---- working

    @Test
    fun workingOnlyWhileFetchingOrVerifying() {
        assertFalse(UpgradeSteps.working(quiet))
        assertFalse(UpgradeSteps.working(waiting))
        assertTrue(UpgradeSteps.working(fetching))
        assertTrue(UpgradeSteps.working(verifying))
        assertFalse(UpgradeSteps.working(asking))
        assertFalse(UpgradeSteps.working(broke))
    }

    // ---- the table, one signal per test

    @Test
    fun begin() {
        val go = Signal.Begin(9, true)
        val ask = Signal.Begin(9, false)
        gives(quiet, go, UpgradeState.Fetching(9, 0, -1))
        gives(quiet, ask, UpgradeState.AwaitingLeave(9))
        gives(waiting, go, UpgradeState.Fetching(9, 0, -1))
        gives(waiting, ask, UpgradeState.AwaitingLeave(9))
        same(fetching, go)
        same(fetching, ask)
        same(verifying, go)
        same(verifying, ask)
        same(asking, go)
        same(asking, ask)
        gives(broke, go, UpgradeState.Fetching(9, 0, -1))
        gives(broke, ask, UpgradeState.AwaitingLeave(9))
    }

    @Test
    fun beginTwiceForTheSameBuildMakesAnEqualButNewState() {
        val again = UpgradeSteps.next(waiting, Signal.Begin(7, false))
        assertEquals(waiting, again)
        val askingFour = UpgradeState.AskingOwner(4, true)
        assertSame(askingFour, UpgradeSteps.next(askingFour, Signal.Begin(4, true)))
    }

    @Test
    fun permitted() {
        same(quiet, Signal.Permitted)
        gives(waiting, Signal.Permitted, UpgradeState.Fetching(7, 0, -1))
        same(fetching, Signal.Permitted)
        same(verifying, Signal.Permitted)
        same(asking, Signal.Permitted)
        same(broke, Signal.Permitted)
    }

    @Test
    fun advance() {
        val e = Signal.Advance(55, 100)
        same(quiet, e)
        same(waiting, e)
        gives(fetching, e, UpgradeState.Fetching(7, 55, 100))
        same(verifying, e)
        same(asking, e)
        same(broke, e)
        // even an equal advance yields a state equal to the old one
        assertEquals(fetching, UpgradeSteps.next(fetching, Signal.Advance(10, 100)))
    }

    @Test
    fun fetched() {
        same(quiet, Signal.Fetched)
        same(waiting, Signal.Fetched)
        gives(fetching, Signal.Fetched, UpgradeState.Verifying(7))
        same(verifying, Signal.Fetched)
        same(asking, Signal.Fetched)
        same(broke, Signal.Fetched)
    }

    @Test
    fun vetted() {
        for (finding in PackageCheck.entries) {
            val e = Signal.Vetted(finding)
            same(quiet, e)
            same(waiting, e)
            same(fetching, e)
            same(asking, e)
            same(broke, e)
        }
        gives(verifying, Signal.Vetted(PackageCheck.Fine), UpgradeState.AskingOwner(7, false))
        gives(verifying, Signal.Vetted(PackageCheck.Garbled), UpgradeState.Broke(7, UpgradeTrouble.Corrupt))
        gives(verifying, Signal.Vetted(PackageCheck.ForeignApp), UpgradeState.Broke(7, UpgradeTrouble.ForeignApp))
        gives(verifying, Signal.Vetted(PackageCheck.NotLater), UpgradeState.Broke(7, UpgradeTrouble.NotLater))
    }

    @Test
    fun askShown() {
        same(quiet, Signal.AskShown)
        same(waiting, Signal.AskShown)
        same(fetching, Signal.AskShown)
        same(verifying, Signal.AskShown)
        gives(asking, Signal.AskShown, UpgradeState.AskingOwner(7, true))
        gives(UpgradeState.AskingOwner(7, false), Signal.AskShown, UpgradeState.AskingOwner(7, true))
        same(broke, Signal.AskShown)
    }

    @Test
    fun askPending() {
        same(quiet, Signal.AskPending)
        same(waiting, Signal.AskPending)
        same(fetching, Signal.AskPending)
        same(verifying, Signal.AskPending)
        gives(asking, Signal.AskPending, UpgradeState.AskingOwner(7, false))
        same(broke, Signal.AskPending)
    }

    @Test
    fun refused() {
        same(quiet, Signal.Refused)
        same(waiting, Signal.Refused)
        same(fetching, Signal.Refused)
        same(verifying, Signal.Refused)
        gives(asking, Signal.Refused, UpgradeState.AskingOwner(7, false))
        same(broke, Signal.Refused)
    }

    @Test
    fun setupBroke() {
        val e = Signal.SetupBroke(6, "INSTALL_FAILED_INSUFFICIENT_STORAGE")
        same(quiet, e)
        same(waiting, e)
        same(fetching, e)
        same(verifying, e)
        gives(asking, e, UpgradeState.Broke(7, UpgradeTrouble.NoRoom, "INSTALL_FAILED_INSUFFICIENT_STORAGE"))
        same(broke, e)
        gives(asking, Signal.SetupBroke(2, "Signature mismatch"),
            UpgradeState.Broke(7, UpgradeTrouble.ForeignKey, "Signature mismatch"))
        gives(asking, Signal.SetupBroke(1, null), UpgradeState.Broke(7, UpgradeTrouble.SetupBroke, null))
    }

    @Test
    fun setUp() {
        for (s in all) gives(s, Signal.SetUp, UpgradeState.Quiet)
    }

    @Test
    fun brokeSignal() {
        val e = Signal.Broke(UpgradeTrouble.Absent, "404")
        same(quiet, e)
        gives(waiting, e, UpgradeState.Broke(7, UpgradeTrouble.Absent, "404"))
        gives(fetching, e, UpgradeState.Broke(7, UpgradeTrouble.Absent, "404"))
        gives(verifying, e, UpgradeState.Broke(7, UpgradeTrouble.Absent, "404"))
        gives(asking, e, UpgradeState.Broke(7, UpgradeTrouble.Absent, "404"))
        same(broke, e)
        gives(fetching, Signal.Broke(UpgradeTrouble.Offline), UpgradeState.Broke(7, UpgradeTrouble.Offline, null))
    }

    @Test
    fun wave() {
        gives(quiet, Signal.Wave, UpgradeState.Quiet)
        gives(waiting, Signal.Wave, UpgradeState.Quiet)
        same(fetching, Signal.Wave)
        same(verifying, Signal.Wave)
        gives(asking, Signal.Wave, UpgradeState.Quiet)
        gives(broke, Signal.Wave, UpgradeState.Quiet)
    }

    @Test
    fun everyQuietResultIsTheSingleObject() {
        val signals = listOf(
            Signal.Begin(1, true), Signal.Begin(1, false), Signal.Permitted, Signal.Advance(1, 2), Signal.Fetched,
            Signal.Vetted(PackageCheck.Fine), Signal.AskShown, Signal.AskPending, Signal.Refused,
            Signal.SetupBroke(1, "x"), Signal.SetUp, Signal.Broke(UpgradeTrouble.Offline), Signal.Wave,
        )
        for (s in all) for (e in signals) {
            val r = UpgradeSteps.next(s, e)
            if (r is UpgradeState.Quiet) assertSame(UpgradeState.Quiet, r)
        }
    }

    // ---- whole journeys

    private class Journey(var state: UpgradeState = UpgradeState.Quiet) {
        fun send(e: Signal, expected: UpgradeState): Journey {
            state = UpgradeSteps.next(state, e)
            assertEquals("after $e", expected, state)
            if (expected === UpgradeState.Quiet) assertSame(UpgradeState.Quiet, state)
            return this
        }
    }

    @Test
    fun cleanJourney() {
        Journey()
            .send(Signal.Begin(12, true), UpgradeState.Fetching(12, 0, -1))
            .send(Signal.Advance(100, 400), UpgradeState.Fetching(12, 100, 400))
            .send(Signal.Advance(400, 400), UpgradeState.Fetching(12, 400, 400))
            .send(Signal.Fetched, UpgradeState.Verifying(12))
            .send(Signal.Vetted(PackageCheck.Fine), UpgradeState.AskingOwner(12, false))
            .send(Signal.AskShown, UpgradeState.AskingOwner(12, true))
            .send(Signal.SetUp, UpgradeState.Quiet)
    }

    @Test
    fun journeyThroughPermission() {
        val j = Journey()
            .send(Signal.Begin(13, false), UpgradeState.AwaitingLeave(13))
        // stray progress while waiting is ignored; a second Begin or a Wave while fetching changes nothing
        j.send(Signal.Advance(5, 10), UpgradeState.AwaitingLeave(13))
            .send(Signal.Permitted, UpgradeState.Fetching(13, 0, -1))
            .send(Signal.Wave, UpgradeState.Fetching(13, 0, -1))
            .send(Signal.Begin(99, true), UpgradeState.Fetching(13, 0, -1))
            .send(Signal.Advance(1_000, -1), UpgradeState.Fetching(13, 1_000, -1))
            .send(Signal.Fetched, UpgradeState.Verifying(13))
            .send(Signal.Vetted(PackageCheck.Fine), UpgradeState.AskingOwner(13, false))
            .send(Signal.AskPending, UpgradeState.AskingOwner(13, false))
            .send(Signal.AskShown, UpgradeState.AskingOwner(13, true))
            .send(Signal.SetUp, UpgradeState.Quiet)
    }

    @Test
    fun journeyRefusedThenFailedThenBegunAgain() {
        Journey()
            .send(Signal.Begin(14, true), UpgradeState.Fetching(14, 0, -1))
            .send(Signal.Advance(50, 100), UpgradeState.Fetching(14, 50, 100))
            .send(Signal.Fetched, UpgradeState.Verifying(14))
            .send(Signal.Vetted(PackageCheck.Fine), UpgradeState.AskingOwner(14, false))
            .send(Signal.AskShown, UpgradeState.AskingOwner(14, true))
            .send(Signal.Refused, UpgradeState.AskingOwner(14, false))
            .send(Signal.AskShown, UpgradeState.AskingOwner(14, true))
            .send(
                Signal.SetupBroke(7, "INSTALL_FAILED_VERSION_DOWNGRADE"),
                UpgradeState.Broke(14, UpgradeTrouble.NotLater, "INSTALL_FAILED_VERSION_DOWNGRADE"),
            )
            .send(Signal.AskShown, UpgradeState.Broke(14, UpgradeTrouble.NotLater, "INSTALL_FAILED_VERSION_DOWNGRADE"))
            .send(Signal.Begin(15, true), UpgradeState.Fetching(15, 0, -1))
            .send(Signal.Advance(100, 100), UpgradeState.Fetching(15, 100, 100))
            .send(Signal.Fetched, UpgradeState.Verifying(15))
            .send(Signal.Vetted(PackageCheck.Fine), UpgradeState.AskingOwner(15, false))
            .send(Signal.AskShown, UpgradeState.AskingOwner(15, true))
            .send(Signal.SetUp, UpgradeState.Quiet)
    }

    @Test
    fun journeyWithBadFileThenWave() {
        Journey()
            .send(Signal.Begin(16, true), UpgradeState.Fetching(16, 0, -1))
            .send(Signal.Fetched, UpgradeState.Verifying(16))
            .send(Signal.Wave, UpgradeState.Verifying(16))
            .send(Signal.Vetted(PackageCheck.Garbled), UpgradeState.Broke(16, UpgradeTrouble.Corrupt))
            .send(Signal.Wave, UpgradeState.Quiet)
    }
}

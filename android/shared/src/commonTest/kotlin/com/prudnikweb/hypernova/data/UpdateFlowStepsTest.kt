package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.UpgradeSteps.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFlowStepsTest {
    private val idle: UpgradeState = UpgradeState.Quiet
    private val needs = UpgradeState.AwaitingLeave(7)
    private val downloading = UpgradeState.Fetching(7, 100, 1000)
    private val checking = UpgradeState.Verifying(7)
    private val confirmingShown = UpgradeState.AskingOwner(7, true)
    private val confirmingWaiting = UpgradeState.AskingOwner(7, false)
    private val failed = UpgradeState.Broke(7, UpgradeTrouble.Offline, "x")

    private val all: List<UpgradeState> = listOf(idle, needs, downloading, checking, confirmingShown, confirmingWaiting, failed)

    private fun next(s: UpgradeState, e: Signal) = UpgradeSteps.next(s, e)

    private fun assertNoChange(states: List<UpgradeState>, e: Signal) {
        for (s in states) assertSame("$e in $s", s, next(s, e))
    }

    // --- working ---

    @Test fun busyOnlyWhileDownloadingOrChecking() {
        assertTrue(UpgradeSteps.working(downloading))
        assertTrue(UpgradeSteps.working(checking))
        for (s in listOf(idle, needs, confirmingShown, confirmingWaiting, failed)) assertFalse("$s", UpgradeSteps.working(s))
    }

    // --- Begin ---

    @Test fun startWhileRunningChangesNothing() {
        assertNoChange(listOf(downloading, checking, confirmingShown, confirmingWaiting), Signal.Begin(8, true))
        assertNoChange(listOf(downloading, checking, confirmingShown, confirmingWaiting), Signal.Begin(8, false))
    }

    @Test fun startWithoutPermissionAsks() {
        for (s in listOf(idle, needs, failed)) assertEquals("$s", UpgradeState.AwaitingLeave(8), next(s, Signal.Begin(8, false)))
    }

    @Test fun startWithPermissionDownloadsAfresh() {
        for (s in listOf(idle, needs, failed)) assertEquals("$s", UpgradeState.Fetching(8, 0, -1), next(s, Signal.Begin(8, true)))
    }

    // --- Permitted ---

    @Test fun allowedDownloads() {
        assertEquals(UpgradeState.Fetching(7, 0, -1), next(needs, Signal.Permitted))
    }

    @Test fun allowedElsewhereChangesNothing() {
        assertNoChange(all - needs, Signal.Permitted)
    }

    // --- Advance ---

    @Test fun progressUpdatesTheDownload() {
        assertEquals(UpgradeState.Fetching(7, 500, 1000), next(downloading, Signal.Advance(500, 1000)))
        assertEquals(UpgradeState.Fetching(7, 500, -1), next(downloading, Signal.Advance(500, -1)))
    }

    @Test fun progressElsewhereChangesNothing() {
        assertNoChange(all - downloading, Signal.Advance(500, 1000))
    }

    // --- Fetched ---

    @Test fun downloadedChecks() {
        assertEquals(UpgradeState.Verifying(7), next(downloading, Signal.Fetched))
    }

    @Test fun downloadedElsewhereChangesNothing() {
        assertNoChange(all - downloading, Signal.Fetched)
    }

    // --- Vetted ---

    @Test fun checkedVerdicts() {
        assertEquals(UpgradeState.AskingOwner(7, onScreen = false), next(checking, Signal.Vetted(PackageCheck.Fine)))
        assertEquals(UpgradeState.Broke(7, UpgradeTrouble.Corrupt, null), next(checking, Signal.Vetted(PackageCheck.Garbled)))
        assertEquals(UpgradeState.Broke(7, UpgradeTrouble.ForeignApp, null), next(checking, Signal.Vetted(PackageCheck.ForeignApp)))
        assertEquals(UpgradeState.Broke(7, UpgradeTrouble.NotLater, null), next(checking, Signal.Vetted(PackageCheck.NotLater)))
    }

    @Test fun checkedElsewhereChangesNothing() {
        for (v in PackageCheck.values()) assertNoChange(all - checking, Signal.Vetted(v))
    }

    // --- AskShown, AskPending, Refused ---

    @Test fun confirmShown() {
        assertEquals(UpgradeState.AskingOwner(7, true), next(confirmingWaiting, Signal.AskShown))
        assertEquals(UpgradeState.AskingOwner(7, true), next(confirmingShown, Signal.AskShown))
    }

    @Test fun confirmShownElsewhereChangesNothing() {
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Signal.AskShown)
    }

    @Test fun confirmWaitingAndDeclined() {
        for (e in listOf(Signal.AskPending, Signal.Refused)) {
            assertEquals(UpgradeState.AskingOwner(7, false), next(confirmingShown, e))
            assertEquals(UpgradeState.AskingOwner(7, false), next(confirmingWaiting, e))
        }
    }

    @Test fun confirmWaitingAndDeclinedElsewhereChangeNothing() {
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Signal.AskPending)
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Signal.Refused)
    }

    // --- SetupBroke ---

    @Test fun installFailedWhileConfirming() {
        val msg = "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match"
        assertEquals(UpgradeState.Broke(7, UpgradeTrouble.ForeignKey, msg), next(confirmingShown, Signal.SetupBroke(5, msg)))
        assertEquals(UpgradeState.Broke(7, UpgradeTrouble.NoRoom, null), next(confirmingWaiting, Signal.SetupBroke(6, null)))
        assertEquals(UpgradeState.Broke(7, UpgradeTrouble.Forbidden, "policy"), next(confirmingShown, Signal.SetupBroke(2, "policy")))
    }

    @Test fun installFailedElsewhereChangesNothing() {
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Signal.SetupBroke(5, "x"))
    }

    // --- SetUp ---

    @Test fun installedAlwaysIdles() {
        for (s in all) assertSame("$s", UpgradeState.Quiet, next(s, Signal.SetUp))
    }

    // --- Broke ---

    @Test fun failedStopsARunningUpdate() {
        val e = Signal.Broke(UpgradeTrouble.Offline, "reset")
        for (s in listOf(needs, downloading, checking, confirmingShown, confirmingWaiting)) {
            assertEquals("$s", UpgradeState.Broke(7, UpgradeTrouble.Offline, "reset"), next(s, e))
        }
        assertEquals(UpgradeState.Broke(7, UpgradeTrouble.Absent, null), next(downloading, Signal.Broke(UpgradeTrouble.Absent)))
    }

    @Test fun failedWhenIdleOrFailedChangesNothing() {
        assertNoChange(listOf(idle, failed), Signal.Broke(UpgradeTrouble.NoRoom, "y"))
    }

    // --- Wave ---

    @Test fun dismissWhileBusyChangesNothing() {
        assertNoChange(listOf(downloading, checking), Signal.Wave)
    }

    @Test fun dismissElsewhereIdles() {
        for (s in listOf(idle, needs, confirmingShown, confirmingWaiting, failed)) assertSame("$s", UpgradeState.Quiet, next(s, Signal.Wave))
    }

    // --- whole paths ---

    @Test fun happyPathFromIdleToIdle() {
        var s: UpgradeState = UpgradeState.Quiet
        s = next(s, Signal.Begin(9, maySetUp = true)); assertEquals(UpgradeState.Fetching(9, 0, -1), s)
        s = next(s, Signal.Advance(10, 40)); assertEquals(UpgradeState.Fetching(9, 10, 40), s)
        assertEquals(0.25f, (s as UpgradeState.Fetching).share!!, 0f)
        s = next(s, Signal.Advance(40, 40)); assertEquals(UpgradeState.Fetching(9, 40, 40), s)
        s = next(s, Signal.Fetched); assertEquals(UpgradeState.Verifying(9), s)
        s = next(s, Signal.Vetted(PackageCheck.Fine)); assertEquals(UpgradeState.AskingOwner(9, false), s)
        s = next(s, Signal.AskShown); assertEquals(UpgradeState.AskingOwner(9, true), s)
        s = next(s, Signal.SetUp); assertSame(UpgradeState.Quiet, s)
    }

    @Test fun permissionPath() {
        var s: UpgradeState = UpgradeState.Quiet
        s = next(s, Signal.Begin(9, maySetUp = false)); assertEquals(UpgradeState.AwaitingLeave(9), s)
        s = next(s, Signal.Permitted); assertEquals(UpgradeState.Fetching(9, 0, -1), s)
        s = next(s, Signal.Fetched); assertEquals(UpgradeState.Verifying(9), s)
        s = next(s, Signal.Vetted(PackageCheck.Fine)); assertEquals(UpgradeState.AskingOwner(9, false), s)
        s = next(s, Signal.SetUp); assertSame(UpgradeState.Quiet, s)
    }

    @Test fun declinedThenFailedThenTryAgain() {
        var s: UpgradeState = UpgradeState.AskingOwner(9, true)
        s = next(s, Signal.Refused); assertEquals(UpgradeState.AskingOwner(9, false), s)
        // Install while confirming: no change; the host re-shows Android's dialog.
        val before = s
        s = next(s, Signal.Begin(9, maySetUp = true)); assertSame(before, s)
        s = next(s, Signal.AskShown); assertEquals(UpgradeState.AskingOwner(9, true), s)
        s = next(s, Signal.SetupBroke(6, "no space")); assertEquals(UpgradeState.Broke(9, UpgradeTrouble.NoRoom, "no space"), s)
        s = next(s, Signal.Begin(9, maySetUp = true)); assertEquals(UpgradeState.Fetching(9, 0, -1), s)
    }

    @Test fun badArchiveNeverReachesAndroid() {
        var s: UpgradeState = UpgradeState.Fetching(9, 0, -1)
        s = next(s, Signal.Fetched)
        s = next(s, Signal.Vetted(PackageCheck.NotLater)); assertEquals(UpgradeState.Broke(9, UpgradeTrouble.NotLater), s)
        val failedState = s
        assertSame(failedState, next(s, Signal.AskShown))
        assertSame(failedState, next(s, Signal.SetupBroke(7, "DOWNGRADE")))
        assertSame(UpgradeState.Quiet, next(s, Signal.Wave))
    }
}

package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.UpdateFlow.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFlowStepsTest {
    private val idle: UpdateState = UpdateState.Idle
    private val needs = UpdateState.NeedsPermission(7)
    private val downloading = UpdateState.Downloading(7, 100, 1000)
    private val checking = UpdateState.Checking(7)
    private val confirmingShown = UpdateState.Confirming(7, true)
    private val confirmingWaiting = UpdateState.Confirming(7, false)
    private val failed = UpdateState.Failed(7, UpdateFailure.Network, "x")

    private val all: List<UpdateState> = listOf(idle, needs, downloading, checking, confirmingShown, confirmingWaiting, failed)

    private fun next(s: UpdateState, e: Event) = UpdateFlow.next(s, e)

    private fun assertNoChange(states: List<UpdateState>, e: Event) {
        for (s in states) assertSame("$e in $s", s, next(s, e))
    }

    // --- busy ---

    @Test fun busyOnlyWhileDownloadingOrChecking() {
        assertTrue(UpdateFlow.busy(downloading))
        assertTrue(UpdateFlow.busy(checking))
        for (s in listOf(idle, needs, confirmingShown, confirmingWaiting, failed)) assertFalse("$s", UpdateFlow.busy(s))
    }

    // --- Start ---

    @Test fun startWhileRunningChangesNothing() {
        assertNoChange(listOf(downloading, checking, confirmingShown, confirmingWaiting), Event.Start(8, true))
        assertNoChange(listOf(downloading, checking, confirmingShown, confirmingWaiting), Event.Start(8, false))
    }

    @Test fun startWithoutPermissionAsks() {
        for (s in listOf(idle, needs, failed)) assertEquals("$s", UpdateState.NeedsPermission(8), next(s, Event.Start(8, false)))
    }

    @Test fun startWithPermissionDownloadsAfresh() {
        for (s in listOf(idle, needs, failed)) assertEquals("$s", UpdateState.Downloading(8, 0, -1), next(s, Event.Start(8, true)))
    }

    // --- Allowed ---

    @Test fun allowedDownloads() {
        assertEquals(UpdateState.Downloading(7, 0, -1), next(needs, Event.Allowed))
    }

    @Test fun allowedElsewhereChangesNothing() {
        assertNoChange(all - needs, Event.Allowed)
    }

    // --- Progress ---

    @Test fun progressUpdatesTheDownload() {
        assertEquals(UpdateState.Downloading(7, 500, 1000), next(downloading, Event.Progress(500, 1000)))
        assertEquals(UpdateState.Downloading(7, 500, -1), next(downloading, Event.Progress(500, -1)))
    }

    @Test fun progressElsewhereChangesNothing() {
        assertNoChange(all - downloading, Event.Progress(500, 1000))
    }

    // --- Downloaded ---

    @Test fun downloadedChecks() {
        assertEquals(UpdateState.Checking(7), next(downloading, Event.Downloaded))
    }

    @Test fun downloadedElsewhereChangesNothing() {
        assertNoChange(all - downloading, Event.Downloaded)
    }

    // --- Checked ---

    @Test fun checkedVerdicts() {
        assertEquals(UpdateState.Confirming(7, shown = false), next(checking, Event.Checked(ArchiveVerdict.Ok)))
        assertEquals(UpdateState.Failed(7, UpdateFailure.Damaged, null), next(checking, Event.Checked(ArchiveVerdict.Unreadable)))
        assertEquals(UpdateState.Failed(7, UpdateFailure.OtherApp, null), next(checking, Event.Checked(ArchiveVerdict.OtherApp)))
        assertEquals(UpdateState.Failed(7, UpdateFailure.NotNewer, null), next(checking, Event.Checked(ArchiveVerdict.NotNewer)))
    }

    @Test fun checkedElsewhereChangesNothing() {
        for (v in ArchiveVerdict.values()) assertNoChange(all - checking, Event.Checked(v))
    }

    // --- ConfirmShown, ConfirmWaiting, Declined ---

    @Test fun confirmShown() {
        assertEquals(UpdateState.Confirming(7, true), next(confirmingWaiting, Event.ConfirmShown))
        assertEquals(UpdateState.Confirming(7, true), next(confirmingShown, Event.ConfirmShown))
    }

    @Test fun confirmShownElsewhereChangesNothing() {
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Event.ConfirmShown)
    }

    @Test fun confirmWaitingAndDeclined() {
        for (e in listOf(Event.ConfirmWaiting, Event.Declined)) {
            assertEquals(UpdateState.Confirming(7, false), next(confirmingShown, e))
            assertEquals(UpdateState.Confirming(7, false), next(confirmingWaiting, e))
        }
    }

    @Test fun confirmWaitingAndDeclinedElsewhereChangeNothing() {
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Event.ConfirmWaiting)
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Event.Declined)
    }

    // --- InstallFailed ---

    @Test fun installFailedWhileConfirming() {
        val msg = "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match"
        assertEquals(UpdateState.Failed(7, UpdateFailure.OtherKey, msg), next(confirmingShown, Event.InstallFailed(5, msg)))
        assertEquals(UpdateState.Failed(7, UpdateFailure.Storage, null), next(confirmingWaiting, Event.InstallFailed(6, null)))
        assertEquals(UpdateState.Failed(7, UpdateFailure.Blocked, "policy"), next(confirmingShown, Event.InstallFailed(2, "policy")))
    }

    @Test fun installFailedElsewhereChangesNothing() {
        assertNoChange(listOf(idle, needs, downloading, checking, failed), Event.InstallFailed(5, "x"))
    }

    // --- Installed ---

    @Test fun installedAlwaysIdles() {
        for (s in all) assertSame("$s", UpdateState.Idle, next(s, Event.Installed))
    }

    // --- Failed ---

    @Test fun failedStopsARunningUpdate() {
        val e = Event.Failed(UpdateFailure.Network, "reset")
        for (s in listOf(needs, downloading, checking, confirmingShown, confirmingWaiting)) {
            assertEquals("$s", UpdateState.Failed(7, UpdateFailure.Network, "reset"), next(s, e))
        }
        assertEquals(UpdateState.Failed(7, UpdateFailure.Missing, null), next(downloading, Event.Failed(UpdateFailure.Missing)))
    }

    @Test fun failedWhenIdleOrFailedChangesNothing() {
        assertNoChange(listOf(idle, failed), Event.Failed(UpdateFailure.Storage, "y"))
    }

    // --- Dismiss ---

    @Test fun dismissWhileBusyChangesNothing() {
        assertNoChange(listOf(downloading, checking), Event.Dismiss)
    }

    @Test fun dismissElsewhereIdles() {
        for (s in listOf(idle, needs, confirmingShown, confirmingWaiting, failed)) assertSame("$s", UpdateState.Idle, next(s, Event.Dismiss))
    }

    // --- whole paths ---

    @Test fun happyPathFromIdleToIdle() {
        var s: UpdateState = UpdateState.Idle
        s = next(s, Event.Start(9, canInstall = true)); assertEquals(UpdateState.Downloading(9, 0, -1), s)
        s = next(s, Event.Progress(10, 40)); assertEquals(UpdateState.Downloading(9, 10, 40), s)
        assertEquals(0.25f, (s as UpdateState.Downloading).fraction!!, 0f)
        s = next(s, Event.Progress(40, 40)); assertEquals(UpdateState.Downloading(9, 40, 40), s)
        s = next(s, Event.Downloaded); assertEquals(UpdateState.Checking(9), s)
        s = next(s, Event.Checked(ArchiveVerdict.Ok)); assertEquals(UpdateState.Confirming(9, false), s)
        s = next(s, Event.ConfirmShown); assertEquals(UpdateState.Confirming(9, true), s)
        s = next(s, Event.Installed); assertSame(UpdateState.Idle, s)
    }

    @Test fun permissionPath() {
        var s: UpdateState = UpdateState.Idle
        s = next(s, Event.Start(9, canInstall = false)); assertEquals(UpdateState.NeedsPermission(9), s)
        s = next(s, Event.Allowed); assertEquals(UpdateState.Downloading(9, 0, -1), s)
        s = next(s, Event.Downloaded); assertEquals(UpdateState.Checking(9), s)
        s = next(s, Event.Checked(ArchiveVerdict.Ok)); assertEquals(UpdateState.Confirming(9, false), s)
        s = next(s, Event.Installed); assertSame(UpdateState.Idle, s)
    }

    @Test fun declinedThenFailedThenTryAgain() {
        var s: UpdateState = UpdateState.Confirming(9, true)
        s = next(s, Event.Declined); assertEquals(UpdateState.Confirming(9, false), s)
        // Install while confirming: no change; the host re-shows Android's dialog.
        val before = s
        s = next(s, Event.Start(9, canInstall = true)); assertSame(before, s)
        s = next(s, Event.ConfirmShown); assertEquals(UpdateState.Confirming(9, true), s)
        s = next(s, Event.InstallFailed(6, "no space")); assertEquals(UpdateState.Failed(9, UpdateFailure.Storage, "no space"), s)
        s = next(s, Event.Start(9, canInstall = true)); assertEquals(UpdateState.Downloading(9, 0, -1), s)
    }

    @Test fun badArchiveNeverReachesAndroid() {
        var s: UpdateState = UpdateState.Downloading(9, 0, -1)
        s = next(s, Event.Downloaded)
        s = next(s, Event.Checked(ArchiveVerdict.NotNewer)); assertEquals(UpdateState.Failed(9, UpdateFailure.NotNewer), s)
        val failedState = s
        assertSame(failedState, next(s, Event.ConfirmShown))
        assertSame(failedState, next(s, Event.InstallFailed(7, "DOWNGRADE")))
        assertSame(UpdateState.Idle, next(s, Event.Dismiss))
    }
}

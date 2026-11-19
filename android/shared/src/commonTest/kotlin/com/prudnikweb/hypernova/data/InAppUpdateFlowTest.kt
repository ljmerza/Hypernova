package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.UpdateFlow.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppUpdateFlowTest {
    private val idle = UpdateState.Idle
    private val needs = UpdateState.NeedsPermission(7)
    private val downloading = UpdateState.Downloading(7, 100, 1000)
    private val checking = UpdateState.Checking(7)
    private val confirmingShown = UpdateState.Confirming(7, true)
    private val confirmingHidden = UpdateState.Confirming(7, false)
    private val failed = UpdateState.Failed(7, UpdateFailure.Network, "reset")

    private val all: List<UpdateState> = listOf(idle, needs, downloading, checking, confirmingShown, confirmingHidden, failed)

    private fun sameIn(e: Event, vararg states: UpdateState) {
        for (s in states) assertSame("$e in $s", s, UpdateFlow.next(s, e))
    }

    @Test fun busy() {
        assertTrue(UpdateFlow.busy(downloading))
        assertTrue(UpdateFlow.busy(checking))
        for (s in listOf(idle, needs, confirmingShown, confirmingHidden, failed)) assertFalse("$s", UpdateFlow.busy(s))
    }

    // Start

    @Test fun startIgnoredWhileUnderway() {
        sameIn(Event.Start(9, true), downloading, checking, confirmingShown, confirmingHidden)
        sameIn(Event.Start(9, false), downloading, checking, confirmingShown, confirmingHidden)
    }

    @Test fun startFromRestingStates() {
        for (s in listOf(idle, needs, failed)) {
            assertEquals(UpdateState.Downloading(9, 0, -1), UpdateFlow.next(s, Event.Start(9, true)))
            assertEquals(UpdateState.NeedsPermission(9), UpdateFlow.next(s, Event.Start(9, false)))
        }
    }

    // Allowed

    @Test fun allowed() {
        assertEquals(UpdateState.Downloading(7, 0, -1), UpdateFlow.next(needs, Event.Allowed))
        sameIn(Event.Allowed, idle, downloading, checking, confirmingShown, confirmingHidden, failed)
    }

    // Progress

    @Test fun progress() {
        assertEquals(UpdateState.Downloading(7, 500, 1000), UpdateFlow.next(downloading, Event.Progress(500, 1000)))
        assertEquals(UpdateState.Downloading(7, 500, -1), UpdateFlow.next(downloading, Event.Progress(500, -1)))
        sameIn(Event.Progress(500, 1000), idle, needs, checking, confirmingShown, confirmingHidden, failed)
    }

    // Downloaded

    @Test fun downloaded() {
        assertEquals(UpdateState.Checking(7), UpdateFlow.next(downloading, Event.Downloaded))
        sameIn(Event.Downloaded, idle, needs, checking, confirmingShown, confirmingHidden, failed)
    }

    // Checked

    @Test fun checkedInChecking() {
        assertEquals(UpdateState.Confirming(7, false), UpdateFlow.next(checking, Event.Checked(ArchiveVerdict.Ok)))
        assertEquals(
            UpdateState.Failed(7, UpdateFailure.Damaged, null),
            UpdateFlow.next(checking, Event.Checked(ArchiveVerdict.Unreadable)),
        )
        assertEquals(
            UpdateState.Failed(7, UpdateFailure.OtherApp, null),
            UpdateFlow.next(checking, Event.Checked(ArchiveVerdict.OtherApp)),
        )
        assertEquals(
            UpdateState.Failed(7, UpdateFailure.NotNewer, null),
            UpdateFlow.next(checking, Event.Checked(ArchiveVerdict.NotNewer)),
        )
    }

    @Test fun checkedElsewhere() {
        for (v in ArchiveVerdict.entries) {
            sameIn(Event.Checked(v), idle, needs, downloading, confirmingShown, confirmingHidden, failed)
        }
    }

    // ConfirmShown / ConfirmWaiting / Declined

    @Test fun confirmShown() {
        assertEquals(UpdateState.Confirming(7, true), UpdateFlow.next(confirmingHidden, Event.ConfirmShown))
        assertEquals(UpdateState.Confirming(7, true), UpdateFlow.next(confirmingShown, Event.ConfirmShown))
        sameIn(Event.ConfirmShown, idle, needs, downloading, checking, failed)
    }

    @Test fun confirmWaitingAndDeclined() {
        for (e in listOf(Event.ConfirmWaiting, Event.Declined)) {
            assertEquals(UpdateState.Confirming(7, false), UpdateFlow.next(confirmingShown, e))
            assertEquals(UpdateState.Confirming(7, false), UpdateFlow.next(confirmingHidden, e))
            sameIn(e, idle, needs, downloading, checking, failed)
        }
    }

    // InstallFailed

    @Test fun installFailed() {
        assertEquals(
            UpdateState.Failed(7, UpdateFailure.Storage, "no room"),
            UpdateFlow.next(confirmingShown, Event.InstallFailed(6, "no room")),
        )
        assertEquals(
            UpdateState.Failed(7, UpdateFailure.Damaged, null),
            UpdateFlow.next(confirmingHidden, Event.InstallFailed(4, null)),
        )
        assertEquals(
            UpdateState.Failed(7, UpdateFailure.OtherKey, "SIGNATURE differs"),
            UpdateFlow.next(confirmingShown, Event.InstallFailed(5, "SIGNATURE differs")),
        )
        sameIn(Event.InstallFailed(6, "no room"), idle, needs, downloading, checking, failed)
    }

    // Installed

    @Test fun installedAlwaysIdle() {
        for (s in all) assertSame(UpdateState.Idle, UpdateFlow.next(s, Event.Installed))
    }

    // Failed

    @Test fun failedEvent() {
        for (s in listOf(needs, downloading, checking, confirmingShown, confirmingHidden)) {
            assertEquals(UpdateState.Failed(7, UpdateFailure.Missing, "404"), UpdateFlow.next(s, Event.Failed(UpdateFailure.Missing, "404")))
            assertEquals(UpdateState.Failed(7, UpdateFailure.Network, null), UpdateFlow.next(s, Event.Failed(UpdateFailure.Network)))
        }
        sameIn(Event.Failed(UpdateFailure.Missing, "404"), idle, failed)
    }

    // Dismiss

    @Test fun dismiss() {
        sameIn(Event.Dismiss, downloading, checking)
        for (s in listOf(idle, needs, confirmingShown, confirmingHidden, failed)) {
            assertSame(UpdateState.Idle, UpdateFlow.next(s, Event.Dismiss))
        }
    }

    @Test fun identityEvenWhenEqualCouldBeBuilt() {
        sameIn(Event.ConfirmShown, idle)
        val c = UpdateState.Confirming(7, true)
        assertSame(c, UpdateFlow.next(c, Event.Start(7, true)))
    }

    // Journeys

    private fun run(start: UpdateState, vararg events: Event): UpdateState =
        events.fold(start) { s, e -> UpdateFlow.next(s, e) }

    @Test fun cleanJourney() {
        var s: UpdateState = UpdateState.Idle
        s = UpdateFlow.next(s, Event.Start(21, true))
        assertEquals(UpdateState.Downloading(21, 0, -1), s)
        s = UpdateFlow.next(s, Event.Progress(400, 1600))
        assertEquals(0.25f, (s as UpdateState.Downloading).fraction!!, 0f)
        s = UpdateFlow.next(s, Event.Progress(1600, 1600))
        s = UpdateFlow.next(s, Event.Downloaded)
        assertEquals(UpdateState.Checking(21), s)
        s = UpdateFlow.next(s, Event.Checked(ArchiveVerdict.Ok))
        assertEquals(UpdateState.Confirming(21, false), s)
        s = UpdateFlow.next(s, Event.ConfirmShown)
        assertEquals(UpdateState.Confirming(21, true), s)
        s = UpdateFlow.next(s, Event.Installed)
        assertSame(UpdateState.Idle, s)
    }

    @Test fun journeyThroughPermission() {
        var s: UpdateState = UpdateState.Idle
        s = UpdateFlow.next(s, Event.Start(21, false))
        assertEquals(UpdateState.NeedsPermission(21), s)
        // A second tap before the person came back from settings asks again.
        s = UpdateFlow.next(s, Event.Start(21, false))
        assertEquals(UpdateState.NeedsPermission(21), s)
        s = UpdateFlow.next(s, Event.Allowed)
        assertEquals(UpdateState.Downloading(21, 0, -1), s)
        s = run(s, Event.Progress(10, -1), Event.Downloaded, Event.Checked(ArchiveVerdict.Ok), Event.ConfirmWaiting)
        assertEquals(UpdateState.Confirming(21, false), s)
        s = run(s, Event.ConfirmShown, Event.Installed)
        assertSame(UpdateState.Idle, s)
    }

    @Test fun declinedThenFailedThenRetriedJourney() {
        var s = run(UpdateState.Idle, Event.Start(21, true), Event.Progress(1, 2), Event.Downloaded, Event.Checked(ArchiveVerdict.Ok), Event.ConfirmShown)
        assertEquals(UpdateState.Confirming(21, true), s)
        s = UpdateFlow.next(s, Event.Declined)
        assertEquals(UpdateState.Confirming(21, false), s)
        assertEquals(AboutUpdate.Action.Install, AboutUpdate.of(AppUpdate("", 21, "u"), s, AppUpdate("", 21, "u"))!!.action)
        s = run(s, Event.ConfirmShown, Event.InstallFailed(6, "no room"))
        assertEquals(UpdateState.Failed(21, UpdateFailure.Storage, "no room"), s)
        // Late events from the dead install don't move it.
        assertSame(s, UpdateFlow.next(s, Event.Progress(5, 10)))
        s = UpdateFlow.next(s, Event.Start(21, true))
        assertEquals(UpdateState.Downloading(21, 0, -1), s)
        s = run(s, Event.Progress(2, 2), Event.Downloaded, Event.Checked(ArchiveVerdict.Ok), Event.ConfirmShown, Event.Installed)
        assertSame(UpdateState.Idle, s)
    }

    @Test fun failedCanBeDismissed() {
        val s = run(UpdateState.Idle, Event.Start(3, true), Event.Failed(UpdateFailure.Network, "timeout"))
        assertEquals(UpdateState.Failed(3, UpdateFailure.Network, "timeout"), s)
        assertSame(UpdateState.Idle, UpdateFlow.next(s, Event.Dismiss))
    }
}

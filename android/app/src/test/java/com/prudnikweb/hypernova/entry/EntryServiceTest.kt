package com.prudnikweb.hypernova.entry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EntryServiceTest {
    // onStartCommand

    @Test
    fun disconnectDisconnectsStopsAndIsNotSticky() {
        var asked = false
        val r = ServiceLife.onStartCommand(EntryNames.ACTION_DISCONNECT) { asked = true; true }
        assertEquals(StartReply(disconnect = true, stop = true, restart = Restart.NotSticky), r)
        assertFalse("wantsService isn't needed for Disconnect", asked)
    }

    @Test
    fun anyOtherStartIsStickyAndStopsWhenNotWanted() {
        assertEquals(StartReply(false, stop = true, restart = Restart.Sticky), ServiceLife.onStartCommand(null) { false })
        assertEquals(StartReply(false, stop = false, restart = Restart.Sticky), ServiceLife.onStartCommand(null) { true })
        assertEquals(StartReply(false, stop = true, restart = Restart.Sticky), ServiceLife.onStartCommand("other") { false })
        assertEquals(StartReply(false, stop = false, restart = Restart.Sticky), ServiceLife.onStartCommand("other") { true })
    }

    // Following the summary

    private val first = Summary("Hypernova", "Connecting…")

    @Test
    fun noSummaryStops() {
        val f = SummaryFollower(first)
        assertEquals(FollowStep.Stop, f.next(null, wanted = true))
    }

    @Test
    fun notWantedStops() {
        val f = SummaryFollower(first)
        assertEquals(FollowStep.Stop, f.next(Summary("z2", "All quiet"), wanted = false))
    }

    @Test
    fun aNewSummaryIsPosted() {
        val f = SummaryFollower(first)
        val s = Summary("z2", "All quiet")
        assertEquals(FollowStep.Post(s), f.next(s, wanted = true))
    }

    @Test
    fun aSummaryEqualToTheLastPostsNothing() {
        val f = SummaryFollower(first)
        val s = Summary("z2", "All quiet")
        f.next(s, true)
        assertEquals(FollowStep.Nothing, f.next(Summary("z2", "All quiet"), true))
        val t = Summary("z2", "1 working")
        assertEquals(FollowStep.Post(t), f.next(t, true))
        assertEquals(FollowStep.Post(s), f.next(s, true))
    }

    @Test
    fun theFirstNotificationCountsAsTheLast() {
        val f = SummaryFollower(first)
        assertEquals(FollowStep.Nothing, f.next(first.copy(), true))
    }

    @Test
    fun aStopDoesNotForgetWhatWasPosted() {
        val f = SummaryFollower(first)
        val s = Summary("z2", "All quiet")
        f.next(s, true)
        assertEquals(FollowStep.Stop, f.next(null, true))
        assertEquals(FollowStep.Nothing, f.next(s, true))
    }
}

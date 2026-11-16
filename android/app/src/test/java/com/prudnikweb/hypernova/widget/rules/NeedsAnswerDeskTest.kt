package com.prudnikweb.hypernova.widget.rules

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NeedsAnswerDeskTest {
    private class Book : NoteBook {
        override var notes: Map<String, AnswerNote> = emptyMap()
        override var done: Set<String> = emptySet()
    }

    /** A desk whose pictures take 100 ms; [shown] records the notes and done ids of each picture asked. */
    private class Rig(val ts: TestScope) {
        val book = Book()
        val shown = mutableListOf<Pair<Map<String, AnswerNote>, Set<String>>>()
        val desk = AnswerDesk(ts.backgroundScope, book, { onShown ->
            shown += book.notes to book.done
            ts.backgroundScope.launch {
                delay(100)
                onShown?.invoke()
            }
        })
        val results = mutableListOf<Boolean>()
        var finished = 0
    }

    private fun TestScope.until(t: Long) {
        advanceTimeBy(t - testScheduler.currentTime)
        runCurrent()
    }

    @Test fun sentTakenAndDrawnEachTime() = runTest {
        val r = Rig(this)
        val reply = CompletableDeferred<Boolean>()
        r.desk.approval("a1", allow = true, send = { reply.await() }, onResult = { r.results += it }, finished = { r.finished++ })
        runCurrent()
        assertEquals(mapOf("a1" to AnswerNote.Allowing), r.book.notes)
        assertEquals(1, r.shown.size)
        assertEquals(0, r.finished)
        until(1000)
        reply.complete(true)
        runCurrent()
        assertEquals(listOf(true), r.results)
        assertEquals(setOf("a1"), r.book.done)
        assertEquals(emptyMap<String, AnswerNote>(), r.book.notes)
        assertEquals(2, r.shown.size)
        assertEquals(emptyMap<String, AnswerNote>() to setOf("a1"), r.shown[1])
        // finished when the outcome is on the widget
        assertEquals(0, r.finished)
        until(1100)
        assertEquals(1, r.finished)
        until(20_000)
        assertEquals(1, r.finished)
    }

    @Test fun denyingSaysDenying() = runTest {
        val r = Rig(this)
        r.desk.approval("a1", allow = false, send = { CompletableDeferred<Boolean>().await() }, onResult = {}, finished = {})
        runCurrent()
        assertEquals(mapOf("a1" to AnswerNote.Denying), r.book.notes)
    }

    @Test fun notTakenSaysFailedAndTheNoteGoesAfterEightSeconds() = runTest {
        val r = Rig(this)
        r.desk.approval("a1", allow = true, send = { delay(500); false }, onResult = { r.results += it }, finished = { r.finished++ })
        until(500)
        assertEquals(listOf(false), r.results)
        assertEquals(mapOf("a1" to AnswerNote.Failed), r.book.notes)
        assertEquals(emptySet<String>(), r.book.done)
        assertEquals(2, r.shown.size)
        until(600)
        assertEquals(1, r.finished)
        until(8499)
        assertEquals(AnswerNote.Failed, r.book.notes["a1"])
        until(8500)
        assertNull(r.book.notes["a1"])
        // The note going redraws as any other change: no picture asked at once.
        assertEquals(2, r.shown.size)
        assertEquals(1, r.finished)
    }

    @Test fun aFailureThrownCountsAsNotTaken() = runTest {
        val r = Rig(this)
        r.desk.approval("a1", allow = true, send = { error("boom") }, onResult = { r.results += it }, finished = { r.finished++ })
        until(200)
        assertEquals(listOf(false), r.results)
        assertEquals(AnswerNote.Failed, r.book.notes["a1"])
        assertEquals(1, r.finished)
    }

    @Test fun theFailedNoteStaysWhenANewAnswerIsOnItsWay() = runTest {
        val r = Rig(this)
        r.desk.approval("a1", allow = true, send = { false }, onResult = {}, finished = {})
        until(3000)
        assertEquals(AnswerNote.Failed, r.book.notes["a1"])
        val again = CompletableDeferred<Boolean>()
        r.desk.approval("a1", allow = false, send = { again.await() }, onResult = {}, finished = {})
        until(9000)
        assertEquals(AnswerNote.Denying, r.book.notes["a1"])
        // And a second failure keeps its own eight seconds.
        again.complete(false)
        until(10_000)
        assertEquals(AnswerNote.Failed, r.book.notes["a1"])
        until(16_999)
        assertEquals(AnswerNote.Failed, r.book.notes["a1"])
        until(17_000)
        assertNull(r.book.notes["a1"])
    }

    @Test fun finishedRunsOnceAtEightSecondsWithoutAnOutcome() = runTest {
        val r = Rig(this)
        val reply = CompletableDeferred<Boolean>()
        r.desk.approval("a1", allow = true, send = { reply.await() }, onResult = { r.results += it }, finished = { r.finished++ })
        until(7999)
        assertEquals(0, r.finished)
        until(8000)
        assertEquals(1, r.finished)
        // Not given up: the row keeps saying Allowing… until it settles.
        assertEquals(AnswerNote.Allowing, r.book.notes["a1"])
        reply.complete(true)
        until(9000)
        assertEquals(listOf(true), r.results)
        assertEquals(setOf("a1"), r.book.done)
        assertEquals(1, r.finished)
    }

    @Test fun noHubAnswersFalseAndFinishesAtOnce() = runTest {
        val r = Rig(this)
        r.desk.approval("a1", allow = true, send = null, onResult = { r.results += it }, finished = { r.finished++ })
        runCurrent()
        assertEquals(listOf(false), r.results)
        assertEquals(1, r.finished)
        assertTrue(r.shown.isEmpty())
        assertTrue(r.book.notes.isEmpty())
    }

    @Test fun aMenuTakenIsDone() = runTest {
        val r = Rig(this)
        var pressed = 0
        r.desk.menu("m1", allow = true, choice = 0, send = { pressed++; true }, finished = { r.finished++ })
        until(1000)
        assertEquals(1, pressed)
        assertEquals(setOf("m1"), r.book.done)
        assertEquals(1, r.finished)
    }

    @Test fun aMenuChoiceBelowZeroOrNoHubOnlyFinishes() = runTest {
        val r = Rig(this)
        var pressed = 0
        r.desk.menu("m1", allow = false, choice = -1, send = { pressed++; true }, finished = { r.finished++ })
        r.desk.menu("m2", allow = false, choice = 2, send = null, finished = { r.finished++ })
        runCurrent()
        assertEquals(0, pressed)
        assertEquals(2, r.finished)
        assertTrue(r.shown.isEmpty())
        assertTrue(r.book.notes.isEmpty())
    }
}

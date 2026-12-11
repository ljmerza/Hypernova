package com.prudnikweb.hypernova.data.activity

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A server whose answers the test controls. */
class FakeServer(val name: String, var answer: suspend (Period) -> Fetched) {
    val asked = mutableListOf<Period>()
    val source = ActivitySource("id-$name", name) { p -> asked += p; answer(p) }

    companion object {
        fun reporting(name: String, json: () -> String = { Samples.full().toString() }) =
            FakeServer(name) { p -> Fetched.Report(json().replace("\"span\":\"last7\"", "\"span\":\"${ReportParser.wireName(p)}\"")) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class StateTest {
    private var clock = Samples.now

    private fun TestScope.state(vararg servers: FakeServer, combined: Boolean = servers.size > 1) =
        ActivityState.create(servers.map { it.source }, combined, this, { clock }, ZoneId.systemDefault())

    @Test fun opensOnThisWeekAndShowsLoadingFirst() = runTest {
        val gate = CompletableDeferred<Fetched>()
        val juniper = FakeServer("juniper") { gate.await() }
        val s = state(juniper)
        assertEquals(Period.Week, s.period)
        assertEquals(ActivityView.Loading, s.view)
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Loading, s.view)
        gate.complete(Fetched.Report(Samples.full().toString())); advanceUntilIdle()
        val v = assertIs<ActivityView.Ready>(s.view)
        assertTrue(v.warnings.isEmpty()); assertNull(v.stale); assertTrue(!v.refreshing)
        assertEquals(listOf(Period.Week), juniper.asked)
    }

    @Test fun reusesTheAnswerFor30SecondsThenRefreshesWhileShowingTheOld() = runTest {
        var hours = 1L
        val juniper = FakeServer("juniper") { Fetched.Report(Samples.full().put("timeUse", org.json.JSONObject().put("summedMs", hours * Samples.H).put("elapsedMs", 0).put("helperMs", 0)).toString()) }
        val s = state(juniper)
        s.show(); advanceUntilIdle()
        assertEquals(1, juniper.asked.size)
        clock += 29_999
        s.choose(Period.Week); s.show(); advanceUntilIdle()
        assertEquals(1, juniper.asked.size)

        clock += 1
        hours = 2
        val gate = CompletableDeferred<Unit>()
        val previous = juniper.answer
        juniper.answer = { p -> gate.await(); previous(p) }
        s.show(); advanceUntilIdle()
        assertEquals(2, juniper.asked.size)
        val during = assertIs<ActivityView.Ready>(s.view)
        assertTrue(during.refreshing)
        assertEquals(Samples.H, during.report.effort.summedMs)
        s.show(); s.retry(); advanceUntilIdle()
        assertEquals(2, juniper.asked.size) // not asked twice while an ask is under way
        gate.complete(Unit); advanceUntilIdle()
        val after = assertIs<ActivityView.Ready>(s.view)
        assertTrue(!after.refreshing)
        assertEquals(2 * Samples.H, after.report.effort.summedMs)
    }

    @Test fun eachPeriodHasItsOwnAnswer() = runTest {
        val gate = CompletableDeferred<Unit>()
        val juniper = FakeServer.reporting("juniper")
        val s = state(juniper)
        s.show(); advanceUntilIdle()
        val first = juniper.answer
        juniper.answer = { p -> if (p == Period.Year) gate.await(); first(p) }
        s.choose(Period.Year); advanceUntilIdle()
        assertEquals(ActivityView.Loading, s.view) // the week's answer is not shown for the year
        gate.complete(Unit); advanceUntilIdle()
        assertEquals(Period.Year, assertIs<ActivityView.Ready>(s.view).report.period)
        s.choose(Period.Week); advanceUntilIdle()
        assertEquals(Period.Week, assertIs<ActivityView.Ready>(s.view).report.period)
        assertEquals(listOf(Period.Week, Period.Year), juniper.asked) // the week was still fresh
        clock += 31_000
        s.choose(Period.Year); advanceUntilIdle()
        assertEquals(listOf(Period.Week, Period.Year, Period.Year), juniper.asked)
    }

    @Test fun failureWithNothingToShowThenTryAgain() = runTest {
        val juniper = FakeServer("juniper") { Fetched.Failed("Connection refused") }
        val s = state(juniper)
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Failed("Connection refused"), s.view)
        val gate = CompletableDeferred<Fetched>()
        juniper.answer = { gate.await() }
        s.retry(); advanceUntilIdle()
        assertEquals(ActivityView.Loading, s.view)
        gate.complete(Fetched.Report(Samples.full().toString())); advanceUntilIdle()
        assertIs<ActivityView.Ready>(s.view)
    }

    @Test fun thrownErrorsAndMalformedReportsAreFailures() = runTest {
        val juniper = FakeServer("juniper") { error("socket closed") }
        val s = state(juniper)
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Failed("socket closed"), s.view)
        juniper.answer = { Fetched.Report("{\"span\":\"last7\"}") }
        s.retry(); advanceUntilIdle()
        assertEquals(ActivityView.Failed(Words.unreadable), s.view)
    }

    @Test fun anAnswerWithAnOldPeriodWordOrOldNamesIsAFailure() = runTest {
        // A server still answering with the old period word: an unknown word, so not a report.
        val juniper = FakeServer("juniper") { Fetched.Report(Samples.full("week").toString()) }
        val s = state(juniper)
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Failed(Words.unreadable), s.view)
        // Old key names with the new word are not a report either.
        juniper.answer = { Fetched.Report(Samples.full().apply { put("effort", remove("timeUse")) }.toString()) }
        s.retry(); advanceUntilIdle()
        assertEquals(ActivityView.Failed(Words.unreadable), s.view)
        // The same answer under the new names is read.
        juniper.answer = { Fetched.Report(Samples.full().toString()) }
        s.retry(); advanceUntilIdle()
        assertIs<ActivityView.Ready>(s.view)
    }

    @Test fun eachPeriodIsAskedForUnderItsNewWord() = runTest {
        val juniper = FakeServer.reporting("juniper")
        val s = state(juniper)
        s.show(); advanceUntilIdle()
        for (p in Period.entries) { s.choose(p); advanceUntilIdle(); assertIs<ActivityView.Ready>(s.view, p.name) }
        assertEquals(listOf("last7", "today", "last30", "sinceJanuary", "lifetime"), juniper.asked.map(ReportParser::wireName))
    }

    @Test fun failureAfterAnAnswerKeepsShowingIt() = runTest {
        val juniper = FakeServer.reporting("juniper")
        val s = state(juniper)
        val firstAt = clock
        s.show(); advanceUntilIdle()
        clock += 60_000
        juniper.answer = { Fetched.Failed("timeout") }
        s.show(); advanceUntilIdle()
        val v = assertIs<ActivityView.Ready>(s.view)
        val time = Instant.ofEpochMilli(firstAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
        assertEquals("Couldn't update this. Showing the numbers from $time.", v.stale)
        // Still stale, so it asks again the next time it's shown, and a success clears the line.
        juniper.answer = { Fetched.Report(Samples.full().toString()) }
        s.show(); advanceUntilIdle()
        assertNull(assertIs<ActivityView.Ready>(s.view).stale)
    }

    @Test fun tooOldWithOneSource() = runTest {
        val juniper = FakeServer("juniper") { Fetched.TooOld }
        val s = state(juniper)
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Unavailable(listOf("juniper needs an update to show this.")), s.view)
    }

    @Test fun combinedAddsUpAndNamesFailures() = runTest {
        val juniper = FakeServer.reporting("juniper")
        val vega = FakeServer.reporting("vega")
        val m3 = FakeServer("m3") { Fetched.Failed("down") }
        val q4 = FakeServer("q4") { Fetched.Failed("down too") }
        val s = state(juniper, vega, m3, q4)
        s.show(); advanceUntilIdle()
        val v = assertIs<ActivityView.Ready>(s.view)
        assertEquals(listOf("m3 and q4 aren't responding, so they aren't counted."), v.warnings)
        assertEquals(6, v.report.newSessions)
        assertEquals("Counted from the history on all your servers.", v.story.notes.last().text)
        assertEquals(listOf(Period.Week), m3.asked)
    }

    @Test fun combinedWithOneFailureAndOneTooOld() = runTest {
        val s = state(FakeServer.reporting("juniper"), FakeServer("m3") { Fetched.Failed("down") }, FakeServer("old") { Fetched.TooOld })
        s.show(); advanceUntilIdle()
        val v = assertIs<ActivityView.Ready>(s.view)
        assertEquals(listOf("m3 isn't responding, so it isn't counted.", "old needs an update to show this."), v.warnings)
        assertEquals(3, v.report.newSessions)
    }

    @Test fun combinedWhereNoneCouldAnswer() = runTest {
        val s = state(FakeServer("a") { Fetched.TooOld }, FakeServer("b") { Fetched.TooOld })
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Unavailable(listOf("a and b need an update to show this.")), s.view)
        val s2 = state(FakeServer("a") { Fetched.TooOld }, FakeServer("b") { Fetched.Failed("x") })
        s2.show(); advanceUntilIdle()
        assertEquals(ActivityView.Unavailable(listOf("a needs an update to show this.", "b isn't responding, so it isn't counted.")), s2.view)
    }

    @Test fun combinedAllFailedShowsTheFirstWhy() = runTest {
        val s = state(FakeServer("a") { Fetched.Failed("first") }, FakeServer("b") { Fetched.Failed("second") })
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Failed("first"), s.view)
    }

    @Test fun noSources() = runTest {
        val s = ActivityState.create(emptyList(), true, this, { clock })
        s.show(); advanceUntilIdle()
        assertEquals(ActivityView.Failed(Words.noServers), s.view)
    }

    @Test fun singleSourceNamesItsServer() = runTest {
        val s = state(FakeServer.reporting("juniper"))
        s.show(); advanceUntilIdle()
        assertEquals("Counted from the history on juniper.", assertIs<ActivityView.Ready>(s.view).story.notes.last().text)
    }
}

package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceWordsTest {

    private fun rep(winner: LaneKind?, vararg tries: LaneTry) =
        LaneReport(moment = 1_700_000_000_000L, carrier = Carrier.Wireless, local = false, attempts = tries.toList(), pick = winner)

    private fun local(r: DialResult, why: String? = null) = LaneTry(LaneKind.Near, r, aim = "192.168.1.20:47323", timeSpent = 5, because = why)
    private fun remote(r: DialResult, why: String? = null) = LaneTry(LaneKind.Far, r, aim = "mac.example.com:47321", timeSpent = 50, because = why)

    @Test
    fun resultForEveryValue() {
        val expected = mapOf(
            DialResult.Fine to "answered", DialResult.Rejected to "refused", DialResult.TooSlow to "no answer",
            DialResult.NoRoute to "unreachable", DialResult.NoDns to "no such name",
            DialResult.AnchorWrong to "another certificate", DialResult.AnchorStale to "certificate out of date",
            DialResult.BadTls to "TLS failed", DialResult.BadHttp to "an error status", DialResult.Shut to "closed",
            DialResult.Broke to "failed", DialResult.Passed to "not tried", DialResult.Note to "noted",
        )
        assertEquals(DialResult.entries.toSet(), expected.keys)
        for ((r, w) in expected) assertEquals(w, LaneText.outcomeText(r))
    }

    @Test
    fun summaryExamples() {
        assertEquals(
            "the base URL answered as it is; Local refused",
            LaneText.gist(rep(LaneKind.Far, local(DialResult.Rejected), remote(DialResult.Fine)), upgrade = false),
        )
        assertEquals(
            "Local answered after all: moving to it; base URL answered",
            LaneText.gist(rep(LaneKind.Near, remote(DialResult.Fine), local(DialResult.Fine)), upgrade = true),
        )
        assertEquals(
            "nothing answered: Local not tried (no network), base URL no such name; the base URL is the fallback",
            LaneText.gist(rep(null, local(DialResult.Passed, why = "no network"), remote(DialResult.NoDns)), upgrade = false),
        )
    }

    @Test
    fun summaryShapes() {
        assertEquals("Local answered", LaneText.gist(rep(LaneKind.Near, local(DialResult.Fine)), upgrade = false))
        assertEquals("Local answered after all: moving to it", LaneText.gist(rep(LaneKind.Near, local(DialResult.Fine)), upgrade = true))
        assertEquals("Local answered; base URL no answer", LaneText.gist(rep(LaneKind.Near, local(DialResult.Fine), remote(DialResult.TooSlow)), upgrade = false))
        assertEquals("the base URL answered as it is", LaneText.gist(rep(LaneKind.Far, remote(DialResult.Fine)), upgrade = false))
        assertEquals("the base URL answered as it is", LaneText.gist(rep(LaneKind.Far, remote(DialResult.Fine)), upgrade = true))
        assertEquals(
            "the base URL answered as it is; Local not tried (nothing to try)",
            LaneText.gist(rep(LaneKind.Far, local(DialResult.Passed), remote(DialResult.Fine)), upgrade = false),
        )
        assertEquals("nothing answered; the base URL is the fallback", LaneText.gist(rep(null), upgrade = false))
        assertEquals(
            "nothing answered: base URL TLS failed; the base URL is the fallback",
            LaneText.gist(rep(null, remote(DialResult.BadTls)), upgrade = false),
        )
        // the last try of a route is the one told; Local always before the base URL
        assertEquals(
            "nothing answered: Local another certificate, base URL not tried (paired with the listener); the base URL is the fallback",
            LaneText.gist(
                rep(null, remote(DialResult.Passed, why = "paired with the listener"), local(DialResult.TooSlow), local(DialResult.AnchorWrong)),
                upgrade = false,
            ),
        )
    }

    @Test
    fun problemCases() {
        assertNull(LaneText.issue(null))
        assertNull(LaneText.issue(rep(LaneKind.Far, local(DialResult.AnchorWrong), remote(DialResult.Fine))))
        assertNull(LaneText.issue(rep(LaneKind.Near, local(DialResult.Fine))))
        assertNull(LaneText.issue(rep(null, remote(DialResult.TooSlow))))
        assertNull(LaneText.issue(rep(null, local(DialResult.Passed, why = "no network"), remote(DialResult.TooSlow))))
        assertNull(LaneText.issue(rep(null, local(DialResult.AnchorWrong), local(DialResult.Passed))))
        assertEquals(LaneIssue.WrongComputer, LaneText.issue(rep(null, local(DialResult.AnchorWrong), remote(DialResult.NoDns))))
        assertEquals(LaneIssue.WrongComputer, LaneText.issue(rep(null, local(DialResult.TooSlow), local(DialResult.AnchorWrong))))
        assertEquals(LaneIssue.NearOnly, LaneText.issue(rep(null, local(DialResult.TooSlow), remote(DialResult.NoDns))))
        assertEquals(LaneIssue.NearOnly, LaneText.issue(rep(null, local(DialResult.AnchorStale))))
        assertEquals(LaneIssue.NearOnly, LaneText.issue(rep(null, local(DialResult.AnchorWrong), local(DialResult.Rejected))))
    }

    @Test
    fun tryAndReport() {
        assertFalse(LaneTry(LaneKind.Near, DialResult.Passed).attempted)
        for (r in DialResult.entries.filter { it != DialResult.Passed }) assertTrue(LaneTry(LaneKind.Near, r).attempted)
        val t1 = local(DialResult.TooSlow)
        val t2 = local(DialResult.Fine)
        val r = rep(LaneKind.Near, t1, remote(DialResult.Rejected), t2)
        assertEquals(t2, r.forLane(LaneKind.Near))
        assertEquals(DialResult.Rejected, r.forLane(LaneKind.Far)!!.outcome)
        assertNull(rep(null).forLane(LaneKind.Near))
        val d = LaneTry(LaneKind.Far, DialResult.Fine)
        assertNull(d.aim); assertNull(d.timeSpent); assertNull(d.because)
    }

    @Test
    fun enumsInOrder() {
        assertEquals(listOf("Near", "Far"), LaneKind.entries.map { it.name })
        assertEquals(listOf("Offline", "Cellular", "Wireless"), Carrier.entries.map { it.name })
        assertEquals(listOf("NearOnly", "WrongComputer"), LaneIssue.entries.map { it.name })
    }
}

package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceWordsTest {

    private fun rep(winner: RouteKind?, vararg tries: RouteTry) =
        RouteReport(at = 1_700_000_000_000L, net = NetKind.Wifi, near = false, tries = tries.toList(), winner = winner)

    private fun local(r: ConnResult, why: String? = null) = RouteTry(RouteKind.Local, r, target = "192.168.1.20:47323", ms = 5, why = why)
    private fun remote(r: ConnResult, why: String? = null) = RouteTry(RouteKind.Remote, r, target = "mac.example.com:47321", ms = 50, why = why)

    @Test
    fun resultForEveryValue() {
        val expected = mapOf(
            ConnResult.Ok to "answered", ConnResult.Refused to "refused", ConnResult.Timeout to "no answer",
            ConnResult.Unreachable to "unreachable", ConnResult.NoName to "no such name",
            ConnResult.PinWrong to "another certificate", ConnResult.PinExpired to "certificate out of date",
            ConnResult.Tls to "TLS failed", ConnResult.Http to "an error status", ConnResult.Closed to "closed",
            ConnResult.Failed to "failed", ConnResult.Skipped to "not tried", ConnResult.Info to "noted",
        )
        assertEquals(ConnResult.entries.toSet(), expected.keys)
        for ((r, w) in expected) assertEquals(w, RouteWords.result(r))
    }

    @Test
    fun summaryExamples() {
        assertEquals(
            "the base URL answered as it is; Local refused",
            RouteWords.summary(rep(RouteKind.Remote, local(ConnResult.Refused), remote(ConnResult.Ok)), upgrade = false),
        )
        assertEquals(
            "Local answered after all: moving to it; base URL answered",
            RouteWords.summary(rep(RouteKind.Local, remote(ConnResult.Ok), local(ConnResult.Ok)), upgrade = true),
        )
        assertEquals(
            "nothing answered: Local not tried (no network), base URL no such name; the base URL is the fallback",
            RouteWords.summary(rep(null, local(ConnResult.Skipped, why = "no network"), remote(ConnResult.NoName)), upgrade = false),
        )
    }

    @Test
    fun summaryShapes() {
        assertEquals("Local answered", RouteWords.summary(rep(RouteKind.Local, local(ConnResult.Ok)), upgrade = false))
        assertEquals("Local answered after all: moving to it", RouteWords.summary(rep(RouteKind.Local, local(ConnResult.Ok)), upgrade = true))
        assertEquals("Local answered; base URL no answer", RouteWords.summary(rep(RouteKind.Local, local(ConnResult.Ok), remote(ConnResult.Timeout)), upgrade = false))
        assertEquals("the base URL answered as it is", RouteWords.summary(rep(RouteKind.Remote, remote(ConnResult.Ok)), upgrade = false))
        assertEquals("the base URL answered as it is", RouteWords.summary(rep(RouteKind.Remote, remote(ConnResult.Ok)), upgrade = true))
        assertEquals(
            "the base URL answered as it is; Local not tried (nothing to try)",
            RouteWords.summary(rep(RouteKind.Remote, local(ConnResult.Skipped), remote(ConnResult.Ok)), upgrade = false),
        )
        assertEquals("nothing answered; the base URL is the fallback", RouteWords.summary(rep(null), upgrade = false))
        assertEquals(
            "nothing answered: base URL TLS failed; the base URL is the fallback",
            RouteWords.summary(rep(null, remote(ConnResult.Tls)), upgrade = false),
        )
        // the last try of a route is the one told; Local always before the base URL
        assertEquals(
            "nothing answered: Local another certificate, base URL not tried (paired with the listener); the base URL is the fallback",
            RouteWords.summary(
                rep(null, remote(ConnResult.Skipped, why = "paired with the listener"), local(ConnResult.Timeout), local(ConnResult.PinWrong)),
                upgrade = false,
            ),
        )
    }

    @Test
    fun problemCases() {
        assertNull(RouteWords.problem(null))
        assertNull(RouteWords.problem(rep(RouteKind.Remote, local(ConnResult.PinWrong), remote(ConnResult.Ok))))
        assertNull(RouteWords.problem(rep(RouteKind.Local, local(ConnResult.Ok))))
        assertNull(RouteWords.problem(rep(null, remote(ConnResult.Timeout))))
        assertNull(RouteWords.problem(rep(null, local(ConnResult.Skipped, why = "no network"), remote(ConnResult.Timeout))))
        assertNull(RouteWords.problem(rep(null, local(ConnResult.PinWrong), local(ConnResult.Skipped))))
        assertEquals(RouteProblem.WrongMac, RouteWords.problem(rep(null, local(ConnResult.PinWrong), remote(ConnResult.NoName))))
        assertEquals(RouteProblem.WrongMac, RouteWords.problem(rep(null, local(ConnResult.Timeout), local(ConnResult.PinWrong))))
        assertEquals(RouteProblem.LocalOnly, RouteWords.problem(rep(null, local(ConnResult.Timeout), remote(ConnResult.NoName))))
        assertEquals(RouteProblem.LocalOnly, RouteWords.problem(rep(null, local(ConnResult.PinExpired))))
        assertEquals(RouteProblem.LocalOnly, RouteWords.problem(rep(null, local(ConnResult.PinWrong), local(ConnResult.Refused))))
    }

    @Test
    fun tryAndReport() {
        assertFalse(RouteTry(RouteKind.Local, ConnResult.Skipped).tried)
        for (r in ConnResult.entries.filter { it != ConnResult.Skipped }) assertTrue(RouteTry(RouteKind.Local, r).tried)
        val t1 = local(ConnResult.Timeout)
        val t2 = local(ConnResult.Ok)
        val r = rep(RouteKind.Local, t1, remote(ConnResult.Refused), t2)
        assertEquals(t2, r.of(RouteKind.Local))
        assertEquals(ConnResult.Refused, r.of(RouteKind.Remote)!!.result)
        assertNull(rep(null).of(RouteKind.Local))
        val d = RouteTry(RouteKind.Remote, ConnResult.Ok)
        assertNull(d.target); assertNull(d.ms); assertNull(d.why)
    }

    @Test
    fun enumsInOrder() {
        assertEquals(listOf("Local", "Remote"), RouteKind.entries.map { it.name })
        assertEquals(listOf("None", "Mobile", "Wifi"), NetKind.entries.map { it.name })
        assertEquals(listOf("LocalOnly", "WrongMac"), RouteProblem.entries.map { it.name })
    }
}

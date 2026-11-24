package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkWordsTest {
    private val res = LinkIdStrings()

    private val localOnly = RouteReport(0, NetKind.Wifi, true, listOf(RouteTry(RouteKind.Local, ConnResult.Timeout), RouteTry(RouteKind.Remote, ConnResult.Timeout)), null)
    private val wrongMac = RouteReport(0, NetKind.Wifi, true, listOf(RouteTry(RouteKind.Local, ConnResult.PinWrong)), null)
    private val answered = RouteReport(0, NetKind.Wifi, false, listOf(RouteTry(RouteKind.Remote, ConnResult.Ok)), RouteKind.Remote)
    private val localNotTried = RouteReport(0, NetKind.Wifi, false, listOf(RouteTry(RouteKind.Local, ConnResult.Skipped, why = "no pin")), null)

    @Test
    fun problemText_hasOneSentencePerProblem_andNullIsUnreachable() {
        val expected = mapOf(
            Problem.NoNetwork to Str.problem_no_network,
            Problem.NoName to Str.problem_no_name,
            Problem.Unreachable to Str.problem_unreachable,
            Problem.NotRunning to Str.problem_not_running,
            Problem.Tls to Str.problem_tls,
            Problem.Cleartext to Str.problem_cleartext,
            Problem.Unauthorized to Str.problem_unpaired,
            Problem.CodeExpired to Str.problem_code_expired,
            Problem.Server to Str.problem_server,
            Problem.AppOutdated to Str.problem_app_outdated,
            Problem.ServerOutdated to Str.problem_server_outdated,
        )
        assertEquals(Problem.entries.toSet(), expected.keys)
        for ((p, s) in expected) assertEquals(s.name, problemText(res, p))
        assertEquals(Str.problem_unreachable.name, problemText(res, null))
    }

    @Test
    fun linkProblemText_rule1_theLinksOwnProblemFirst_forNoNetworkUnpairedServerCleartextAndOutdated() {
        for (p in listOf(Problem.NoNetwork, Problem.Unauthorized, Problem.Server, Problem.Cleartext, Problem.AppOutdated, Problem.ServerOutdated)) {
            val link = Link(LinkState.Offline, p, tried = wrongMac, failedOver = RouteKind.Local)
            assertEquals(problemText(res, p), linkProblemText(res, link))
        }
    }

    @Test
    fun linkProblemText_rule2_theRoundsProblem() {
        assertEquals(Str.problem_route_local.name, linkProblemText(res, Link(LinkState.Offline, Problem.Unreachable, tried = localOnly)))
        assertEquals(Str.problem_route_wrong_mac.name, linkProblemText(res, Link(LinkState.Offline, Problem.Unreachable, tried = wrongMac, failedOver = RouteKind.Remote)))
        assertEquals(Str.problem_route_wrong_mac.name, linkProblemText(res, Link(LinkState.Offline, Problem.Tls, tried = wrongMac)))
    }

    @Test
    fun linkProblemText_rule3_failedOverLocal() {
        assertEquals(Str.problem_route_local.name, linkProblemText(res, Link(LinkState.Reconnecting, Problem.NotRunning, failedOver = RouteKind.Local)))
        assertEquals(Str.problem_route_local.name, linkProblemText(res, Link(LinkState.Offline, Problem.Unreachable, tried = answered, failedOver = RouteKind.Local)))
        assertEquals(Str.problem_route_local.name, linkProblemText(res, Link(LinkState.Offline, Problem.Unreachable, tried = localNotTried, failedOver = RouteKind.Local)))
    }

    @Test
    fun linkProblemText_rule4_theProblemsOwnSentence() {
        assertEquals(Str.problem_not_running.name, linkProblemText(res, Link(LinkState.Offline, Problem.NotRunning, failedOver = RouteKind.Remote)))
        assertEquals(Str.problem_tls.name, linkProblemText(res, Link(LinkState.Offline, Problem.Tls, tried = answered)))
        assertEquals(Str.problem_unreachable.name, linkProblemText(res, Link(LinkState.Connecting)))
        assertEquals(Str.problem_no_name.name, linkProblemText(res, Link(LinkState.Offline, Problem.NoName, tried = localNotTried)))
    }
}

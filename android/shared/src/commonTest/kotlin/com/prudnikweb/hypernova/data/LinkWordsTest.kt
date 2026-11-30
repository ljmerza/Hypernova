package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkWordsTest {
    private val res = LinkIdStrings()

    private val localOnly = LaneReport(0, Carrier.Wireless, true, listOf(LaneTry(LaneKind.Near, DialResult.TooSlow), LaneTry(LaneKind.Far, DialResult.TooSlow)), null)
    private val wrongMac = LaneReport(0, Carrier.Wireless, true, listOf(LaneTry(LaneKind.Near, DialResult.AnchorWrong)), null)
    private val answered = LaneReport(0, Carrier.Wireless, false, listOf(LaneTry(LaneKind.Far, DialResult.Fine)), LaneKind.Far)
    private val localNotTried = LaneReport(0, Carrier.Wireless, false, listOf(LaneTry(LaneKind.Near, DialResult.Passed, because = "no pin")), null)

    @Test
    fun problemText_hasOneSentencePerProblem_andNullIsUnreachable() {
        val expected = mapOf(
            Issue.Offline to Str.problem_no_network,
            Issue.NoName to Str.problem_no_name,
            Issue.NoRoute to Str.problem_unreachable,
            Issue.Stopped to Str.problem_not_running,
            Issue.BadTls to Str.problem_tls,
            Issue.Unencrypted to Str.problem_cleartext,
            Issue.Unenrolled to Str.problem_unpaired,
            Issue.CodeSpent to Str.problem_code_expired,
            Issue.HostFault to Str.problem_server,
            Issue.AppOutdated to Str.problem_app_outdated,
            Issue.ServerOutdated to Str.problem_server_outdated,
        )
        assertEquals(Issue.entries.toSet(), expected.keys)
        for ((p, s) in expected) assertEquals(s.name, issueText(res, p))
        assertEquals(Str.problem_unreachable.name, issueText(res, null))
    }

    @Test
    fun linkProblemText_rule1_theLinksOwnProblemFirst_forNoNetworkUnpairedServerCleartextAndOutdated() {
        for (p in listOf(Issue.Offline, Issue.Unenrolled, Issue.HostFault, Issue.Unencrypted, Issue.AppOutdated, Issue.ServerOutdated)) {
            val link = Reach(ReachState.Cut, p, attempts = wrongMac, fellBackTo = LaneKind.Near)
            assertEquals(issueText(res, p), reachIssueText(res, link))
        }
    }

    @Test
    fun linkProblemText_rule2_theRoundsProblem() {
        assertEquals(Str.problem_route_local.name, reachIssueText(res, Reach(ReachState.Cut, Issue.NoRoute, attempts = localOnly)))
        assertEquals(Str.problem_route_wrong_mac.name, reachIssueText(res, Reach(ReachState.Cut, Issue.NoRoute, attempts = wrongMac, fellBackTo = LaneKind.Far)))
        assertEquals(Str.problem_route_wrong_mac.name, reachIssueText(res, Reach(ReachState.Cut, Issue.BadTls, attempts = wrongMac)))
    }

    @Test
    fun linkProblemText_rule3_failedOverLocal() {
        assertEquals(Str.problem_route_local.name, reachIssueText(res, Reach(ReachState.Reopening, Issue.Stopped, fellBackTo = LaneKind.Near)))
        assertEquals(Str.problem_route_local.name, reachIssueText(res, Reach(ReachState.Cut, Issue.NoRoute, attempts = answered, fellBackTo = LaneKind.Near)))
        assertEquals(Str.problem_route_local.name, reachIssueText(res, Reach(ReachState.Cut, Issue.NoRoute, attempts = localNotTried, fellBackTo = LaneKind.Near)))
    }

    @Test
    fun linkProblemText_rule4_theProblemsOwnSentence() {
        assertEquals(Str.problem_not_running.name, reachIssueText(res, Reach(ReachState.Cut, Issue.Stopped, fellBackTo = LaneKind.Far)))
        assertEquals(Str.problem_tls.name, reachIssueText(res, Reach(ReachState.Cut, Issue.BadTls, attempts = answered)))
        assertEquals(Str.problem_unreachable.name, reachIssueText(res, Reach(ReachState.Opening)))
        assertEquals(Str.problem_no_name.name, reachIssueText(res, Reach(ReachState.Cut, Issue.NoName, attempts = localNotTried)))
    }
}

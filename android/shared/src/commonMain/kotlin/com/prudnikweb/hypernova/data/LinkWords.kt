package com.prudnikweb.hypernova.data


/** Why the link is down, in one sentence for the offline card: the most specific reason first. */
fun reachIssueText(res: Strings, link: Reach): String {
    when (link.issue) {
        Issue.Offline, Issue.Unenrolled, Issue.HostFault, Issue.Unencrypted, Issue.AppOutdated, Issue.ServerOutdated -> return issueText(res, link.issue)
        else -> Unit
    }
    when (LaneText.issue(link.attempts)) {
        LaneIssue.NearOnly -> return res.getString(Str.problem_route_local)
        LaneIssue.WrongComputer -> return res.getString(Str.problem_route_wrong_mac)
        null -> Unit
    }
    if (link.fellBackTo == LaneKind.Near) return res.getString(Str.problem_route_local)
    return issueText(res, link.issue)
}

/** One sentence per problem, with what to do about it; no problem reads as unreachable. */
fun issueText(res: Strings, p: Issue?): String = res.getString(
    when (p) {
        Issue.Offline -> Str.problem_no_network
        Issue.NoName -> Str.problem_no_name
        Issue.NoRoute, null -> Str.problem_unreachable
        Issue.Stopped -> Str.problem_not_running
        Issue.BadTls -> Str.problem_tls
        Issue.Unencrypted -> Str.problem_cleartext
        Issue.Unenrolled -> Str.problem_unpaired
        Issue.CodeSpent -> Str.problem_code_expired
        Issue.HostFault -> Str.problem_server
        Issue.AppOutdated -> Str.problem_app_outdated
        Issue.ServerOutdated -> Str.problem_server_outdated
    },
)

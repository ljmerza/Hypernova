package com.prudnikweb.hypernova.data


/** Why the link is down, in one sentence for the offline card: the most specific reason first. */
fun reachIssueText(res: Strings, link: Reach): String {
    when (link.issue) {
        Issue.Offline, Issue.Unenrolled, Issue.HostFault, Issue.Unencrypted, Issue.AppOutdated, Issue.ServerOutdated -> return issueText(res, link.issue)
        else -> Unit
    }
    when (LaneText.issue(link.attempts)) {
        LaneIssue.NearOnly -> return res.getString(Str.issue_lane_nearby)
        LaneIssue.WrongComputer -> return res.getString(Str.issue_lane_wrong_computer)
        null -> Unit
    }
    if (link.fellBackTo == LaneKind.Near) return res.getString(Str.issue_lane_nearby)
    return issueText(res, link.issue)
}

/** One sentence per problem, with what to do about it; no problem reads as unreachable. */
fun issueText(res: Strings, p: Issue?): String = res.getString(
    when (p) {
        Issue.Offline -> Str.issue_no_signal
        Issue.NoName -> Str.problem_no_name
        Issue.NoRoute, null -> Str.issue_silent
        Issue.Stopped -> Str.issue_not_live
        Issue.BadTls -> Str.issue_tls
        Issue.Unencrypted -> Str.issue_cleartext
        Issue.Unenrolled -> Str.issue_unenrolled
        Issue.CodeSpent -> Str.issue_passcode_lapsed
        Issue.HostFault -> Str.issue_server
        Issue.AppOutdated -> Str.problem_app_outdated
        Issue.ServerOutdated -> Str.problem_server_outdated
    },
)

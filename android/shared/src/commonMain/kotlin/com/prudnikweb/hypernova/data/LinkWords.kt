package com.prudnikweb.hypernova.data


/** Why the link is down, in one sentence for the offline card: the most specific reason first. */
fun linkProblemText(res: Strings, link: Link): String {
    when (link.problem) {
        Problem.NoNetwork, Problem.Unauthorized, Problem.Server, Problem.Cleartext,
        Problem.AppOutdated, Problem.ServerOutdated -> return problemText(res, link.problem)
        else -> Unit
    }
    when (RouteWords.problem(link.tried)) {
        RouteProblem.LocalOnly -> return res.getString(Str.problem_route_local)
        RouteProblem.WrongMac -> return res.getString(Str.problem_route_wrong_mac)
        null -> Unit
    }
    if (link.failedOver == RouteKind.Local) return res.getString(Str.problem_route_local)
    return problemText(res, link.problem)
}

/** One sentence per problem, with what to do about it; no problem reads as unreachable. */
fun problemText(res: Strings, p: Problem?): String = res.getString(
    when (p) {
        Problem.NoNetwork -> Str.problem_no_network
        Problem.NoName -> Str.problem_no_name
        Problem.Unreachable, null -> Str.problem_unreachable
        Problem.NotRunning -> Str.problem_not_running
        Problem.Tls -> Str.problem_tls
        Problem.Cleartext -> Str.problem_cleartext
        Problem.Unauthorized -> Str.problem_unpaired
        Problem.CodeExpired -> Str.problem_code_expired
        Problem.Server -> Str.problem_server
        Problem.AppOutdated -> Str.problem_app_outdated
        Problem.ServerOutdated -> Str.problem_server_outdated
    },
)

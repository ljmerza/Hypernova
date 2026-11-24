package com.prudnikweb.hypernova.data

import org.json.JSONObject

/**
 * Which protocol this app speaks, and how it finds out whether a server speaks the same one before it reads
 * anything else from it. Every request carries [HEADER]: [VERSION]. A server that speaks another protocol is
 * told apart from one that can't be reached, so the person is asked to update the right side.
 */
object WireCheck {
    /** The protocol this app speaks. It goes up only when the wire breaks. */
    const val VERSION = Api.PROTOCOL

    /** The request header carrying [VERSION] on every request and socket. */
    const val HEADER = Api.PROTOCOL_HEADER

    /** Refusal causes of a 426: the server is newer than the app, or older. */
    const val APP_TOO_OLD = "app_too_old"
    const val SERVER_TOO_OLD = "server_too_old"

    /** The open version check of a protocol 2 server, and the one every older server has. */
    const val HEALTH = "/api/health"
    const val OLD_HEALTH = "/v1/health"

    /**
     * What a server's version check said: the protocol it speaks ([version]), its name and the Android app it
     * offers (null when it doesn't say). [newer]: it speaks a newer protocol than this app, which must be updated.
     */
    data class Fit(val version: Int, val name: String?, val offerCode: Int?, val offerName: String?) {
        val newer: Boolean get() = version > VERSION

        /** The offer as an update for the app on this device, from the server at [base]; null when none. */
        fun offer(base: String, server: String? = null): AppUpdate? {
            val code = offerCode ?: return null
            return AppUpdate(offerName.orEmpty(), code, base.trimEnd('/') + UpdatePolicy.PAGE_PATH, server)
        }
    }

    /**
     * Asks [api]'s server which protocol it speaks. Returns its [Fit] when it speaks this app's or a newer one
     * ([Fit.newer]: the app must be updated, and the server may offer the update). Throws an [ApiException] otherwise:
     * - [Problem.ServerOutdated] for an older server: it doesn't know [HEALTH] (an older server answers an
     *   unknown path with 401 or 404) but answers [OLD_HEALTH];
     * - whatever the request failed with when the server can't be reached or isn't one at all. A refusal of
     *   this open check never reads as "unpaired".
     */
    suspend fun check(api: Api): Fit {
        val o: JSONObject = try {
            api.get(HEALTH)
        } catch (e: ApiException) {
            if (e.status != 401 && e.status != 404) throw e
            throw olderOrNot(api, e)
        }
        val version = o.int("wireVersion")
        if (version == null || version < VERSION) throw ApiException(Problem.ServerOutdated, 200, SERVER_TOO_OLD)
        val offer = o.obj("latestApk")
        val code = offer?.int("build")
        return Fit(version, o.str("handle"), code, if (code != null) offer.str("release") else null)
    }

    /** After [HEALTH] wasn't known: an older server when [OLD_HEALTH] answers, else why neither did. */
    private suspend fun olderOrNot(api: Api, first: ApiException): ApiException {
        try {
            api.get(OLD_HEALTH)
        } catch (e: ApiException) {
            return if (e.problem == Problem.Unauthorized) ApiException(Problem.Server, e.status, e.code, e.serverMessage, e) else e
        }
        return ApiException(Problem.ServerOutdated, first.status, SERVER_TOO_OLD)
    }
}

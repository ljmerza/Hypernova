package com.prudnikweb.hypernova.data

import org.json.JSONObject

/**
 * Which protocol this app speaks, and how it finds out whether a server speaks the same one before it reads
 * anything else from it. Every request carries [HEADER]: [VERSION]. A server that speaks another protocol is
 * told apart from one that can't be reached, so the person is asked to update the right side.
 */
object WireCheck {
    /** The protocol this app speaks. It goes up only when the wire breaks. */
    const val VERSION = Caller.PROTOCOL

    /** The request header carrying [VERSION] on every request and socket. */
    const val HEADER = Caller.PROTOCOL_HEADER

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
        fun offer(base: String, server: String? = null): AppOffer? {
            val code = offerCode ?: return null
            return AppOffer(offerName.orEmpty(), code, base.trimEnd('/') + UpgradeRules.DOWNLOAD_PAGE, server)
        }
    }

    /**
     * Asks [api]'s server which protocol it speaks. Returns its [Fit] when it speaks this app's or a newer one
     * ([Fit.newer]: the app must be updated, and the server may offer the update). Throws an [CallerException] otherwise:
     * - [Issue.ServerOutdated] for an older server: it doesn't know [HEALTH] (an older server answers an
     *   unknown path with 401 or 404) but answers [OLD_HEALTH];
     * - whatever the request failed with when the server can't be reached or isn't one at all. A refusal of
     *   this open check never reads as "unpaired".
     */
    suspend fun check(api: Caller): Fit {
        val o: JSONObject = try {
            api.get(HEALTH)
        } catch (e: CallerException) {
            if (e.httpCode != 401 && e.httpCode != 404) throw e
            throw olderOrNot(api, e)
        }
        val version = o.wholeNumber("wireVersion")
        if (version == null || version < VERSION) throw CallerException(Issue.ServerOutdated, 200, SERVER_TOO_OLD)
        val offer = o.child("latestApk")
        val code = offer?.wholeNumber("build")
        return Fit(version, o.text("handle"), code, if (code != null) offer.text("release") else null)
    }

    /** After [HEALTH] wasn't known: an older server when [OLD_HEALTH] answers, else why neither did. */
    private suspend fun olderOrNot(api: Caller, first: CallerException): CallerException {
        try {
            api.get(OLD_HEALTH)
        } catch (e: CallerException) {
            return if (e.issue == Issue.Unenrolled) CallerException(Issue.HostFault, e.httpCode, e.causeWord, e.sentence, e) else e
        }
        return CallerException(Issue.ServerOutdated, first.httpCode, SERVER_TOO_OLD)
    }
}

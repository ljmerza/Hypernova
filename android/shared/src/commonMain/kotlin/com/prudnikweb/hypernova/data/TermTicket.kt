// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import okhttp3.OkHttpClient

/**
 * Where a session's live terminal socket is: the WebSocket [link] to open, and the [http] that must open it
 * (the local route's own client), or null for the app's ordinary one.
 */
class TtyPass(val link: String, val http: OkHttpClient? = null) {
    companion object {
        /** The server's ticket [url] moved onto [route], with a WebSocket scheme and the route's client when local. */
        fun forLane(url: String, route: HttpLane): TtyPass {
            val moved = LaneRules.moveTo(url, route.root)
            val ws = if (moved.startsWith("http")) "ws" + moved.substring(4) else moved
            val client = when (route.category) {
                LaneKind.Near -> route.http
                LaneKind.Far -> null
            }
            return TtyPass(ws, client)
        }

        /** [url] with `width=<cols>&height=<rows>` added to its query (the terminal socket route's query parameters). */
        fun withCols(url: String, cols: Int, rows: Int): String {
            val sep = if (url.contains('?')) '&' else '?'
            return "$url${sep}width=$cols&height=$rows"
        }
    }
}

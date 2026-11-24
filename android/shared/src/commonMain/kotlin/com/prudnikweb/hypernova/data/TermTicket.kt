// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import okhttp3.OkHttpClient

/**
 * Where a session's live terminal socket is: the WebSocket [url] to open, and the [client] that must open it
 * (the local route's own client), or null for the app's ordinary one.
 */
class TermTicket(val url: String, val client: OkHttpClient? = null) {
    companion object {
        /** The server's ticket [url] moved onto [route], with a WebSocket scheme and the route's client when local. */
        fun of(url: String, route: NetRoute): TermTicket {
            val moved = RoutePolicy.rebase(url, route.base)
            val ws = if (moved.startsWith("http")) "ws" + moved.substring(4) else moved
            val client = when (route.kind) {
                RouteKind.Local -> route.client
                RouteKind.Remote -> null
            }
            return TermTicket(ws, client)
        }

        /** [url] with `width=<cols>&height=<rows>` added to its query (the terminal socket route's query parameters). */
        fun sized(url: String, cols: Int, rows: Int): String {
            val sep = if (url.contains('?')) '&' else '?'
            return "$url${sep}width=$cols&height=$rows"
        }
    }
}

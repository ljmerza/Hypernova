package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * An isolated session's time is nearly up (docs/PROTOCOL.md, "Time nearly up", `{topic:"isolated.ending"}`).
 * The server says it once per run, as it types its own warning into the session; only a run the server's
 * command started has a time limit. [endBy] is when its time ends and [at] when the server said it, both
 * in milliseconds. Nothing in the app reads it yet.
 */
@Immutable
data class IsolatedEnding(val sessionId: String, val endBy: Long, val at: Long) {
    companion object {
        fun parse(o: JSONObject): IsolatedEnding? {
            val sid = o.text("chatRef")?.takeIf { it.isNotBlank() } ?: return null
            val end = o.bigNumber("endBy") ?: return null
            return IsolatedEnding(sid, end, o.bigNumber("moment") ?: 0L)
        }
    }
}

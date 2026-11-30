package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * The server updating itself (docs/PROTOCOL.md, "The server's own update"; owner, 2026-10-31): the
 * overview's `computer.upgrade`, `{topic:"upgrade.changed"}` and `POST /api/computer/upgrade`'s answer. Settings shows it as
 * one switch in the server's section: **Update this server automatically**, off unless turned on.
 */
@Immutable
data class ServerUpdate(
    /** The setting (the server's settings.autoUpdate). */
    val auto: Boolean,
    /** This install can update itself; else [reason] says why not. */
    val available: Boolean,
    val reason: String? = null,
    /** [IDLE] or [INSTALLING], with the release's tag in [target]; [WAITING] from an older daemon only. */
    val state: String = IDLE,
    val target: String? = null,
    /** The last update the server installed by itself. */
    val last: Last? = null,
    /** The last try failed and the server still runs the older version; null otherwise, and from an older daemon. */
    val failure: Failure? = null,
) {
    @Immutable
    data class Last(val from: String, val to: String, val at: Long)

    /** [next]: when it tries that release again, null when it won't. */
    @Immutable
    data class Failure(val tag: String, val why: String?, val at: Long?, val next: Long?) {
        val version: String get() = tag.removePrefix("v")
    }

    companion object {
        const val IDLE = "resting"
        /** From a daemon before 2026-11-01 only: downloaded, waiting for a quiet moment. Today's installs at once. */
        const val WAITING = "queued_up"
        const val INSTALLING = "setting_up"

        /** Null for a server too old to update itself (Settings shows no switch then). */
        fun parse(o: JSONObject?): ServerUpdate? {
            if (o == null || !o.has("automatic")) return null
            val last = o.child("previous")?.let { l ->
                val from = l.text("startPoint")
                val to = l.text("toward")
                if (from.isNullOrBlank() || to.isNullOrBlank()) null else Last(from, to, l.bigNumber("moment") ?: 0L)
            }
            val state = when (val s = o.text("condition")) { WAITING, INSTALLING -> s; else -> IDLE }
            return ServerUpdate(
                auto = o.flag("automatic"),
                available = o.flag("present"),
                reason = o.text("cause")?.takeIf { it.isNotBlank() },
                state = state,
                target = if (state == IDLE) null else o.text("aim")?.takeIf { it.isNotBlank() },
                last = last,
                failure = o.child("failure")?.let { f ->
                    f.text("marker")?.takeIf { it.isNotBlank() }?.let { Failure(it, f.text("because")?.takeIf { w -> w.isNotBlank() }, f.bigNumber("moment"), f.bigNumber("remedy")) }
                },
            )
        }

        /**
         * The daemon's version changed between two snapshots: a line for the connection log ("the
         * server updated: 0.6.0 → 0.7.0"), null when it didn't or one side doesn't say.
         */
        fun versionChange(before: String?, after: String?): String? =
            if (before.isNullOrBlank() || after.isNullOrBlank() || before == after) null else "the server updated: $before → $after"
    }
}

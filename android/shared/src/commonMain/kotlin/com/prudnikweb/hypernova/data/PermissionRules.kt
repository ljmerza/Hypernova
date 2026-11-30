package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Claude Code permission rules in effect for a session (docs/PROTOCOL.md, "Rules in effect";
 * IDEAS SS5), read-only, highest precedence first: the managed policy, the session's own (from
 * Hypernova), the project's `settings.local.json` and `settings.json`, the user's. The Mac sends
 * only the permissions lists, never the files. [managedOnly]: the managed policy keeps rules to
 * itself, so the others don't apply.
 */
@Immutable
data class PermissionRules(val sources: List<RuleSource>, val managedOnly: Boolean)

/**
 * One source's rules. [state]: [OK], or why it has none: [MISSING], [UNREADABLE], [INVALID] (not
 * JSON), [TOO_BIG]. [clipped]: the Mac left some out, or cut them. [path]: null for the session's own.
 */
@Immutable
data class RuleSource(
    val source: String,
    val path: String?,
    val state: String,
    val allow: List<String>,
    val ask: List<String>,
    val deny: List<String>,
    val defaultMode: String?,
    val additionalDirectories: List<String>,
    val clipped: Boolean,
) {
    val ok: Boolean get() = state == OK
    val count: Int get() = allow.size + ask.size + deny.size

    companion object {
        const val MANAGED = "org_policy"
        const val SESSION = "chat"
        const val LOCAL = "local"
        const val PROJECT = "project"
        const val USER = "user"

        const val OK = "fine"
        const val MISSING = "absent"
        const val UNREADABLE = "cannot_read"
        const val INVALID = "unusable"
        const val TOO_BIG = "too_big"
    }
}

object PermissionRulesWire {
    /** `{permissions: {sources, managedOnly}}`; an unknown source is skipped. */
    fun of(o: JSONObject): PermissionRules {
        val p = o.child("rulesInForce") ?: return PermissionRules(emptyList(), false)
        val list = p.list("settingFiles")
        val sources = buildList {
            for (i in 0 until (list?.length() ?: 0)) list?.optJSONObject(i)?.let(::source)?.let(::add)
        }
        return PermissionRules(sources, p.flag("managedOnly"))
    }

    private val KNOWN = setOf(RuleSource.MANAGED, RuleSource.SESSION, RuleSource.LOCAL, RuleSource.PROJECT, RuleSource.USER)

    private fun source(o: JSONObject): RuleSource? {
        val source = o.text("layer")?.takeIf { it in KNOWN } ?: return null
        return RuleSource(
            source = source,
            path = o.text("settingsAt")?.takeIf { it.isNotBlank() },
            state = o.text("condition") ?: RuleSource.UNREADABLE,
            allow = strings(o.list("allow")),
            ask = strings(o.list("ask")),
            deny = strings(o.list("deny")),
            defaultMode = o.text("defaultMode")?.takeIf { it.isNotBlank() },
            additionalDirectories = strings(o.list("additionalDirectories")),
            clipped = o.flag("clipped"),
        )
    }

    private fun strings(a: JSONArray?): List<String> = buildList {
        for (i in 0 until (a?.length() ?: 0)) (a?.opt(i) as? String)?.takeIf { it.isNotBlank() }?.let(::add)
    }
}

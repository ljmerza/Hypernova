// Modified by Leonardo Merza, 2026. See NOTICE.
// The second agent, OpenAI's Codex: its state on the server, its models, switching a conversation between
// agents, and reading those messages (SPEC.md, section 4).
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/** The agents a session runs on, and Codex's two permission modes. */
object AgentKind {
    const val CLAUDE = "claude"
    const val CODEX = "codex"
    const val CODEX_PROVIDER = "codex"
    /** It reads, and asks before changing anything (the default). */
    const val READ_ONLY = "read-only"
    /** It edits and runs commands in its folder, and asks before going further. */
    const val CAN_EDIT = "workspace-write"
    val CODEX_MODES: List<String> = listOf(READ_ONLY, CAN_EDIT)

    fun codexMode(mode: String?): Boolean = mode == READ_ONLY || mode == CAN_EDIT
}

/** Codex on the server; a server without it sends `codex: null`. */
@Immutable
data class CodexState(
    val available: Boolean,
    val enabled: Boolean,
    val connected: Boolean,
    val version: String? = null,
    val problem: String? = null,
    val account: CodexAccount? = null,
    val usage: CodexUsage? = null,
    val min: String? = null,
    val path: String? = null,
    val startMode: String? = null,
    val update: AgentUpdateNotice? = null,
) {
    val canSwitchTo: Boolean get() = available && enabled
}

@Immutable
data class CodexAccount(val signedIn: Boolean, val type: String?, val planType: String?) {
    val paid: Boolean get() = type == "secretKey"
}

@Immutable data class CodexUsage(val fiveHour: Window?, val sevenDay: Window?, val limited: Boolean, val observedAt: Long?)

@Immutable
data class CodexModel(
    val value: String,
    val name: String,
    val description: String?,
    val efforts: List<String>,
    val defaultEffort: String?,
    val isDefault: Boolean,
)

/** What switching a conversation to the other agent would carry. */
@Immutable data class SwitchPreview(val text: String, val messages: Int, val bytes: Int, val maxBytes: Int)

/** The server turned a switch down, with its [code]. */
class SwitchRefused(message: String, val code: String?, val to: String? = null, val maxBytes: Int? = null) : HubException(message)

/** A prompt went to a conversation that has since gone on with the other agent, in session [to]. */
class SessionSwitched(message: String, val to: String) : HubException(message)

object CodexWire {
    const val SWITCH_MAX_BYTES = 96 * 1024

    fun state(o: JSONObject?): CodexState? {
        if (o == null) return null
        return try {
            CodexState(
                available = o.bool("present"),
                enabled = o.bool("isOn"),
                connected = o.bool("linked"),
                version = o.str("release"),
                problem = o.text("issue"),
                account = o.obj("identity")?.let { a -> CodexAccount(a.bool("loggedIn"), a.text("variety"), a.text("tier")) },
                usage = o.obj("allowance")?.let { u ->
                    CodexUsage(window(u.obj("shortWindow")), window(u.obj("weeklyWindow")), u.bool("capped"), u.long("seenTime"))
                },
                min = o.text("lower"),
                path = o.text("location"),
                startMode = o.str("startMode"),
                update = AgentUpdateNotice.wire(o.obj("upgrade")),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun models(o: JSONObject): List<CodexModel> = try {
        o.arr("llms").mapObjects { m ->
            val value = m.text("setTo") ?: return@mapObjects null
            CodexModel(
                value = value,
                name = m.text("handle") ?: value,
                description = m.text("about"),
                efforts = m.arr("thinkingLevels").strings().filter { it.isNotBlank() },
                defaultEffort = m.text("usualEffort"),
                isDefault = m.bool("isUsual"),
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun preview(o: JSONObject): SwitchPreview = SwitchPreview(
        text = o.str("content") ?: "",
        messages = o.int("turnCount") ?: 0,
        bytes = o.int("length") ?: 0,
        maxBytes = o.int("byteCap")?.takeIf { it > 0 } ?: SWITCH_MAX_BYTES,
    )

    private fun window(w: JSONObject?): Window? {
        val pct = w?.dbl("percentUsed") ?: return null
        return Window(pct, w.long("refillTime") ?: 0L)
    }

    private fun JSONObject.text(key: String): String? = str(key)?.takeIf { it.isNotBlank() }
}

/** For null, Codex's default (the first marked, else the first); for a value, the model with it. */
fun List<CodexModel>.pick(value: String?): CodexModel? =
    if (value == null) firstOrNull { it.isDefault } ?: firstOrNull() else firstOrNull { it.value == value }

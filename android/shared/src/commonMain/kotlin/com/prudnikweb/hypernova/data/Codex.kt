// Modified by Leonardo Merza, 2026. See NOTICE.
// The second agent, OpenAI's Codex: its state on the server, its models, switching a conversation between
// agents, and reading those messages (SPEC.md, section 4).
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/** The agents a session runs on, and Codex's two permission modes. */
object EngineKind {
    const val CLAUDE = "claude"
    const val CODEX = "codex"
    const val CODEX_BACKEND = "codex"
    /** It reads, and asks before changing anything (the default). */
    const val READ_ONLY = "read-only"
    /** It edits and runs commands in its folder, and asks before going further. */
    const val WORKSPACE_WRITE = "workspace-write"
    val CODEX_SANDBOXES: List<String> = listOf(READ_ONLY, WORKSPACE_WRITE)

    fun isCodexSandbox(mode: String?): Boolean = mode == READ_ONLY || mode == WORKSPACE_WRITE
}

/** Codex on the server; a server without it sends `codex: null`. */
@Immutable
data class CodexFacts(
    val present: Boolean,
    val isOn: Boolean,
    val linked: Boolean,
    val release: String? = null,
    val issue: String? = null,
    val identity: CodexIdentity? = null,
    val allowance: CodexAllowance? = null,
    val lower: String? = null,
    val location: String? = null,
    val startMode: String? = null,
    val update: AgentUpdateNotice? = null,
) {
    val canMoveTo: Boolean get() = present && isOn
}

@Immutable
data class CodexIdentity(val loggedIn: Boolean, val variety: String?, val tier: String?) {
    val onKey: Boolean get() = variety == "secretKey"
}

@Immutable data class CodexAllowance(val shortWindow: Bucket?, val weeklyWindow: Bucket?, val capped: Boolean, val seenTime: Long?)

@Immutable
data class CodexLlm(
    val setTo: String,
    val name: String,
    val about: String?,
    val thinkingLevels: List<String>,
    val usualEffort: String?,
    val isUsual: Boolean,
)

/** What switching a conversation to the other agent would carry. */
@Immutable data class MoveDryRun(val content: String, val turnCount: Int, val length: Int, val byteCap: Int)

/** The server turned a switch down, with its [causeWord]. */
class MoveRefused(message: String, val causeWord: String?, val toward: String? = null, val byteCap: Int? = null) : StationException(message)

/** A prompt went to a conversation that has since gone on with the other agent, in session [toward]. */
class ChatMoved(message: String, val toward: String) : StationException(message)

object CodexDecode {
    const val MOVE_MAX_BYTES = 96 * 1024

    fun facts(o: JSONObject?): CodexFacts? {
        if (o == null) return null
        return try {
            CodexFacts(
                present = o.flag("present"),
                isOn = o.flag("isOn"),
                linked = o.flag("linked"),
                release = o.text("release"),
                issue = o.filledText("issue"),
                identity = o.child("identity")?.let { a -> CodexIdentity(a.flag("loggedIn"), a.filledText("variety"), a.filledText("tier")) },
                allowance = o.child("allowance")?.let { u ->
                    CodexAllowance(window(u.child("shortWindow")), window(u.child("weeklyWindow")), u.flag("capped"), u.bigNumber("seenTime"))
                },
                lower = o.filledText("lower"),
                location = o.filledText("location"),
                startMode = o.text("startMode"),
                update = AgentUpdateNotice.wire(o.child("upgrade")),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun llms(o: JSONObject): List<CodexLlm> = try {
        o.list("llms").eachChild { m ->
            val value = m.filledText("setTo") ?: return@eachChild null
            CodexLlm(
                setTo = value,
                name = m.filledText("handle") ?: value,
                about = m.filledText("about"),
                thinkingLevels = m.list("thinkingLevels").texts().filter { it.isNotBlank() },
                usualEffort = m.filledText("usualEffort"),
                isUsual = m.flag("isUsual"),
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun dryRun(o: JSONObject): MoveDryRun = MoveDryRun(
        content = o.text("content") ?: "",
        turnCount = o.wholeNumber("turnCount") ?: 0,
        length = o.wholeNumber("length") ?: 0,
        byteCap = o.wholeNumber("byteCap")?.takeIf { it > 0 } ?: MOVE_MAX_BYTES,
    )

    private fun window(w: JSONObject?): Bucket? {
        val pct = w?.real("percentUsed") ?: return null
        return Bucket(pct, w.bigNumber("refillTime") ?: 0L)
    }

    private fun JSONObject.filledText(key: String): String? = text(key)?.takeIf { it.isNotBlank() }
}

/** For null, Codex's default (the first marked, else the first); for a value, the model with it. */
fun List<CodexLlm>.byValue(value: String?): CodexLlm? =
    if (value == null) firstOrNull { it.isUsual } ?: firstOrNull() else firstOrNull { it.setTo == value }

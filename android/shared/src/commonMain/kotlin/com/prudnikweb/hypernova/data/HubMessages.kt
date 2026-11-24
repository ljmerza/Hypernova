package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject

/** One live message from the server's WebSocket, read into a typed value (see SPEC.md, section 1). */
sealed interface HubMessage {
    data class Resync(val snapshot: Snapshot) : HubMessage
    data class SessionChanged(val session: WSession) : HubMessage
    data class SessionRemoved(val id: String, val replacedBy: String?) : HubMessage
    data class JobEnded(val died: JobDied) : HubMessage
    data class EventArrived(val sessionId: String, val event: WEvent) : HubMessage
    data class EventWithdrawn(val sessionId: String, val id: String) : HubMessage
    data class ApprovalAsked(val approval: WApproval) : HubMessage
    data class ApprovalResolved(val id: String, val sessionId: String?, val decision: String, val by: String?) : HubMessage
    data class UsageChanged(val usage: WUsage?) : HubMessage
    data class AgentChanged(val agent: WAgent, val superseded: Boolean) : HubMessage
    data class WorkflowChanged(val workflow: WWorkflow) : HubMessage
    data class ShellChanged(val shell: WShell) : HubMessage
    data class ProjectsChanged(val projects: List<Project>) : HubMessage
    data class ProvidersChanged(val providers: List<Provider>) : HubMessage
    data class AccountChanged(val account: Account) : HubMessage
    data class BatteryChanged(val battery: MacBattery?) : HubMessage
    data class BrowseChanged(val on: Boolean) : HubMessage
    data class UpdateChanged(val update: ServerUpdate) : HubMessage
    data class DebugChanged(val debug: ServerDebug) : HubMessage
    data object AgentSettingsChanged : HubMessage
    data class NoteArrived(val note: ServerNote) : HubMessage
    data class LanChanged(val lan: LanInfo?) : HubMessage
    data class CodexChanged(val codex: CodexState?) : HubMessage
    data class ClaudeChanged(val claude: ClaudeState) : HubMessage
    data class AppChanged(val app: JSONObject?) : HubMessage
    data class DeferredChanged(val items: JSONArray) : HubMessage

    companion object {
        /**
         * Reads one message by its `topic`. Never throws: anything that would gives null, as does a message this
         * app doesn't know (`beat.sent`, the heartbeat, included) or one missing what it needs.
         */
        fun read(o: JSONObject): HubMessage? = try {
            Reader.read(o)
        } catch (e: Exception) {
            null
        } catch (e: StackOverflowError) {
            null
        }

        /** The per-kind readers. */
        private object Reader {
            /** Text that is a JSON string and not blank. */
            fun JSONObject.text(key: String): String? = (opt(key) as? String)?.takeIf { it.isNotBlank() }

            /** The decision when the server names none (the wire's word for "deny"). */
            const val DENY = "refuse"

            fun read(o: JSONObject): HubMessage? = when (o.opt("topic") as? String) {
                "overview.full" -> o.obj("overview")?.let { Resync(Wire.snapshot(it)) }
                "chat.changed" -> o.obj("chat")?.let { SessionChanged(Wire.session(it)) }
                "chat.gone" -> o.text("ref")?.let { SessionRemoved(it, o.text("replacedBy")) }
                "job.died" -> JobDied.parse(o)?.let { JobEnded(it) }
                "post.added" -> {
                    val sessionId = o.text("chatRef")
                    val event = o.obj("post")
                    if (sessionId == null || event == null) null else EventArrived(sessionId, Wire.event(event))
                }
                "post.gone" -> removedEvent(o)?.let { (sessionId, id) -> EventWithdrawn(sessionId, id) }
                "permit.opened" -> o.obj("permit")?.let { ApprovalAsked(Wire.approval(it)) }
                "permit.settled" -> o.text("ref")?.let { id ->
                    ApprovalResolved(
                        id = id,
                        sessionId = o.str("chatRef")?.takeIf { it.isNotBlank() },
                        decision = o.str("verdict")?.takeIf { it.isNotBlank() } ?: DENY,
                        by = o.str("actor")?.takeIf { it.isNotBlank() },
                    )
                }
                "allowance.changed" -> UsageChanged(Wire.usage(o.obj("allowance")))
                "worker.changed" -> o.obj("worker")?.let { a -> Wire.agent(a)?.let { AgentChanged(it, a.bool("outdated")) } }
                "pipeline.changed" -> o.obj("pipeline")?.let { Wire.workflow(it) }?.let { WorkflowChanged(it) }
                "process.changed" -> o.obj("process")?.let { Wire.shell(it) }?.let { ShellChanged(it) }
                "workspaces.changed" -> ProjectsChanged(o.arr("workspaces").mapObjects { Wire.project(it) })
                "backends.changed" -> ProvidersChanged(o.arr("backends").mapObjects { Wire.provider(it) })
                "identity.changed" -> o.obj("identity")?.let { AccountChanged(Wire.account(it)) }
                "codex.changed" -> CodexChanged(try { CodexWire.state(o.obj("codex")) } catch (e: Exception) { null })
                "claude.changed" -> ClaudeState.parse(o.obj("claude"))?.let { ClaudeChanged(it) }
                "power.changed" -> BatteryChanged(Wire.battery(o.obj("power")))
                "browsing.changed" -> BrowseChanged(o.obj("browsing")?.bool("openBeyondWorkspaces") ?: false)
                "upgrade.changed" -> ServerUpdate.parse(o.obj("upgrade"))?.let { UpdateChanged(it) }
                "tracing.changed" -> ServerDebug.parse(o.obj("tracing"))?.let { DebugChanged(it) }
                "preferences.changed" -> AgentSettingsChanged
                "notice.raised" -> ServerNote.of(o.obj("notice"))?.let { NoteArrived(it) }
                "local_net.changed" -> LanChanged(LanInfo.parse(o.obj("localNet")))
                "latest_apk.changed" -> AppChanged(o.obj("latestApk"))
                "later.changed" -> o.arr("scheduled")?.let { DeferredChanged(it) }
                else -> null
            }
        }
    }
}

/** `{topic:"post.gone", chatRef, ref}` as (sessionId, id) when both are non-blank text; else null. */
fun removedEvent(o: JSONObject): Pair<String, String>? {
    val sessionId = (o.opt("chatRef") as? String)?.takeIf { it.isNotBlank() } ?: return null
    val id = (o.opt("ref") as? String)?.takeIf { it.isNotBlank() } ?: return null
    return sessionId to id
}

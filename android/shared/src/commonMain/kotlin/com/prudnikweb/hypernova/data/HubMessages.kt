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
         * Reads one message by its `t`. Never throws: anything that would gives null, as does a message this
         * app doesn't know (`ping` included) or one missing what it needs.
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

            fun read(o: JSONObject): HubMessage? = when (o.opt("t") as? String) {
                "snapshot" -> o.obj("snapshot")?.let { Resync(Wire.snapshot(it)) }
                "session" -> o.obj("session")?.let { SessionChanged(Wire.session(it)) }
                "session.removed" -> o.text("id")?.let { SessionRemoved(it, o.text("replacedBy")) }
                "job.died" -> JobDied.parse(o)?.let { JobEnded(it) }
                "event" -> {
                    val sessionId = o.text("sessionId")
                    val event = o.obj("event")
                    if (sessionId == null || event == null) null else EventArrived(sessionId, Wire.event(event))
                }
                "event.removed" -> removedEvent(o)?.let { (sessionId, id) -> EventWithdrawn(sessionId, id) }
                "approval" -> o.obj("approval")?.let { ApprovalAsked(Wire.approval(it)) }
                "approval.resolved" -> o.text("id")?.let { id ->
                    ApprovalResolved(
                        id = id,
                        sessionId = o.str("sessionId")?.takeIf { it.isNotBlank() },
                        decision = o.str("decision")?.takeIf { it.isNotBlank() } ?: "deny",
                        by = o.str("by")?.takeIf { it.isNotBlank() },
                    )
                }
                "usage" -> UsageChanged(Wire.usage(o.obj("usage")))
                "agent" -> o.obj("agent")?.let { a -> Wire.agent(a)?.let { AgentChanged(it, a.bool("superseded")) } }
                "workflow" -> o.obj("workflow")?.let { Wire.workflow(it) }?.let { WorkflowChanged(it) }
                "shell" -> o.obj("shell")?.let { Wire.shell(it) }?.let { ShellChanged(it) }
                "projects" -> ProjectsChanged(o.arr("projects").mapObjects { Wire.project(it) })
                "providers" -> ProvidersChanged(o.arr("providers").mapObjects { Wire.provider(it) })
                "account" -> o.obj("account")?.let { AccountChanged(Wire.account(it)) }
                "codex" -> CodexChanged(try { CodexWire.state(o.obj("codex")) } catch (e: Exception) { null })
                "claude" -> ClaudeState.parse(o.obj("claude"))?.let { ClaudeChanged(it) }
                "battery" -> BatteryChanged(Wire.battery(o.obj("battery")))
                "files" -> BrowseChanged(o.obj("files")?.bool("browseOutsideProjects") ?: false)
                "update" -> ServerUpdate.parse(o.obj("update"))?.let { UpdateChanged(it) }
                "debug" -> ServerDebug.parse(o.obj("debug"))?.let { DebugChanged(it) }
                "agent_settings" -> AgentSettingsChanged
                "note" -> ServerNote.of(o.obj("note"))?.let { NoteArrived(it) }
                "lan" -> LanChanged(LanInfo.parse(o.obj("lan")))
                "app" -> AppChanged(o.obj("app"))
                "deferred" -> o.arr("items")?.let { DeferredChanged(it) }
                else -> null
            }
        }
    }
}

/** `{t:"event.removed", sessionId, id}` as (sessionId, id) when both are non-blank text; else null. */
fun removedEvent(o: JSONObject): Pair<String, String>? {
    val sessionId = (o.opt("sessionId") as? String)?.takeIf { it.isNotBlank() } ?: return null
    val id = (o.opt("id") as? String)?.takeIf { it.isNotBlank() } ?: return null
    return sessionId to id
}

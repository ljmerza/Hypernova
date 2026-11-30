package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject

/** One live message from the server's WebSocket, read into a typed value (see SPEC.md, section 1). */
sealed interface HubMessage {
    data class Resync(val snapshot: Overview) : HubMessage
    data class SessionChanged(val session: ChatRecord) : HubMessage
    data class SessionRemoved(val id: String, val replacedBy: String?) : HubMessage
    data class JobEnded(val died: JobDied) : HubMessage
    data class EventArrived(val sessionId: String, val event: PostRecord) : HubMessage
    data class EventWithdrawn(val sessionId: String, val id: String) : HubMessage
    data class ApprovalAsked(val approval: PermitRecord) : HubMessage
    data class ApprovalResolved(val id: String, val sessionId: String?, val decision: String, val by: String?) : HubMessage
    data class UsageChanged(val usage: AllowanceRecord?) : HubMessage
    data class AgentChanged(val agent: WorkerRecord, val superseded: Boolean) : HubMessage
    data class WorkflowChanged(val workflow: PipelineRecord) : HubMessage
    data class ShellChanged(val shell: WShell) : HubMessage
    data class ProjectsChanged(val projects: List<Workspace>) : HubMessage
    data class ProvidersChanged(val providers: List<BackendInfo>) : HubMessage
    data class AccountChanged(val account: Identity) : HubMessage
    data class BatteryChanged(val battery: Power?) : HubMessage
    data class BrowseChanged(val on: Boolean) : HubMessage
    data class UpdateChanged(val update: ServerUpdate) : HubMessage
    data class DebugChanged(val debug: ServerDebug) : HubMessage
    data object AgentSettingsChanged : HubMessage
    data class NoteArrived(val note: ServerNote) : HubMessage
    data class LanChanged(val lan: LocalNetFacts?) : HubMessage
    data class CodexChanged(val codex: CodexFacts?) : HubMessage
    data class ClaudeChanged(val claude: ClaudeFacts) : HubMessage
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
            fun JSONObject.stringText(key: String): String? = (opt(key) as? String)?.takeIf { it.isNotBlank() }

            /** The decision when the server names none (the wire's word for "deny"). */
            const val DENY = "refuse"

            fun read(o: JSONObject): HubMessage? = when (o.opt("topic") as? String) {
                "overview.full" -> o.child("overview")?.let { Resync(Decode.overview(it)) }
                "chat.changed" -> o.child("chat")?.let { SessionChanged(Decode.chat(it)) }
                "chat.gone" -> o.stringText("ref")?.let { SessionRemoved(it, o.stringText("replacedBy")) }
                "job.died" -> JobDied.parse(o)?.let { JobEnded(it) }
                "post.added" -> {
                    val sessionId = o.stringText("chatRef")
                    val event = o.child("post")
                    if (sessionId == null || event == null) null else EventArrived(sessionId, Decode.post(event))
                }
                "post.gone" -> removedEvent(o)?.let { (sessionId, id) -> EventWithdrawn(sessionId, id) }
                "permit.opened" -> o.child("permit")?.let { ApprovalAsked(Decode.permit(it)) }
                "permit.settled" -> o.stringText("ref")?.let { id ->
                    ApprovalResolved(
                        id = id,
                        sessionId = o.text("chatRef")?.takeIf { it.isNotBlank() },
                        decision = o.text("verdict")?.takeIf { it.isNotBlank() } ?: DENY,
                        by = o.text("actor")?.takeIf { it.isNotBlank() },
                    )
                }
                "allowance.changed" -> UsageChanged(Decode.allowance(o.child("allowance")))
                "worker.changed" -> o.child("worker")?.let { a -> Decode.worker(a)?.let { AgentChanged(it, a.flag("outdated")) } }
                "pipeline.changed" -> o.child("pipeline")?.let { Decode.pipeline(it) }?.let { WorkflowChanged(it) }
                "process.changed" -> o.child("process")?.let { Decode.shell(it) }?.let { ShellChanged(it) }
                "workspaces.changed" -> ProjectsChanged(o.list("workspaces").eachChild { Decode.workspace(it) })
                "backends.changed" -> ProvidersChanged(o.list("backends").eachChild { Decode.backend(it) })
                "identity.changed" -> o.child("identity")?.let { AccountChanged(Decode.identity(it)) }
                "codex.changed" -> CodexChanged(try { CodexDecode.facts(o.child("codex")) } catch (e: Exception) { null })
                "claude.changed" -> ClaudeFacts.read(o.child("claude"))?.let { ClaudeChanged(it) }
                "power.changed" -> BatteryChanged(Decode.power(o.child("power")))
                "browsing.changed" -> BrowseChanged(o.child("browsing")?.flag("openBeyondWorkspaces") ?: false)
                "upgrade.changed" -> ServerUpdate.parse(o.child("upgrade"))?.let { UpdateChanged(it) }
                "tracing.changed" -> ServerDebug.parse(o.child("tracing"))?.let { DebugChanged(it) }
                "preferences.changed" -> AgentSettingsChanged
                "notice.raised" -> ServerNote.of(o.child("notice"))?.let { NoteArrived(it) }
                "local_net.changed" -> LanChanged(LocalNetFacts.read(o.child("localNet")))
                "latest_apk.changed" -> AppChanged(o.child("latestApk"))
                "later.changed" -> o.list("scheduled")?.let { DeferredChanged(it) }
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

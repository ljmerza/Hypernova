// Modified by Leonardo Merza, 2026. See NOTICE.
// The app's plain data types: sessions, the account, usage, the computer, a chat's rows, agent and workflow cards.
// Almost all declarations; the few rules below are pure functions of the object and never throw.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable

// ═══ Sessions ═════════════════════════════════════════════════════════════════════════════════════

/** [Session.endedBy] when a restart of the computer ended the session (Home keeps it to pick up again). */
const val MAC_RESTART = "computer_restart"

/** What a session is doing, as the server reports it. */
enum class SessionState { Working, NeedsYou, Idle }

/** A session's finer phase; [Starting], [Error], [Ended] and [Unknown] come only from the server. */
enum class Phase {
    Starting, Working, NeedsYou, Idle, Error, Ended, Unknown;

    companion object {
        /** The phase that matches a plain [SessionState]. */
        fun of(state: SessionState): Phase = when (state) {
            SessionState.Working -> Working
            SessionState.NeedsYou -> NeedsYou
            SessionState.Idle -> Idle
        }
    }
}

/** One coding-agent session on the server. */
@Immutable
data class Session(
    val hex: String,
    val id: String,
    val name: String,
    val project: String,
    val state: SessionState,
    val model: String,
    val mode: String,
    val activity: String,
    val updatedAt: Long,
    val isNew: Boolean = false,
    val phase: Phase = Phase.of(state),
    val cwd: String? = null,
    val origin: String? = null,
    val stoppedForAway: Boolean = false,
    val queued: Int = 0,
    val providerId: String? = null,
    val contextPct: Float? = null,
    val costUsd: Double? = null,
    val term: TermLink? = null,
    val menu: TermMenu? = null,
    val loginScreen: Boolean = false,
    val createdAt: Long = 0L,
    val agentsRunning: Int = 0,
    val shellsRunning: Int = 0,
    val monitorsRunning: Int = 0,
    val blocked: Blocked? = null,
    val bypassAvailable: Boolean = true,
    val endedBy: String? = null,
    val browsable: Boolean = true,
    val outsideProjects: Boolean = false,
    val agent: String = AgentKind.CLAUDE,
    val switchedFrom: String? = null,
    val switchedTo: String? = null,
    val agentJob: String? = null,
    val agentRunning: Boolean? = null,
    val removeLeavesOpen: Boolean = false,
    val agentOutdated: OutdatedClaude? = null,
    val died: Boolean = false,
    val question: String? = null,
    val questionText: String? = null,
    val blockedCalls: Int = 0,
    val effort: String? = null,
    val modelDefault: Boolean = false,
    val turnStartedAt: Long = 0L,
    val todo: TodoNow? = null,
    val turn: TurnNow? = null,
    /** The word the agent's own terminal shows for the turn under way (e.g. "Pondering", no ellipsis); plain data. */
    val verb: String? = null,
) {
    /** Runs on Codex rather than Claude. */
    val codex: Boolean get() = agent == AgentKind.CODEX

    /** Ended by a restart of the computer. */
    val cutByRestart: Boolean get() = phase == Phase.Ended && endedBy == MAC_RESTART

    /** The one "working" rule: not ended, not needing the owner, and working or running agents/monitors. */
    val busy: Boolean
        get() = phase != Phase.Ended && state != SessionState.NeedsYou && (state == SessionState.Working || goesOn)

    /** Something it started (an agent or a Monitor) still runs; plain background commands don't count. */
    val goesOn: Boolean get() = agentsRunning > 0 || monitorsRunning > 0

    /** Background commands that aren't Monitors; never below 0, and 0 once ended. */
    val plainShells: Int
        get() {
            if (phase == Phase.Ended) return 0
            val n = shellsRunning.toLong() - monitorsRunning.toLong()
            return n.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        }

    /** Its card says "Stopped with an error". */
    val diedLine: Boolean
        get() = died && phase != Phase.Ended && state != SessionState.NeedsYou && !busy

    /** Minutes from [createdAt] to [updatedAt]; 0 when unknown or negative. */
    val lengthMin: Float
        get() {
            if (createdAt <= 0L || updatedAt <= createdAt) return 0f
            return ((updatedAt - createdAt).toDouble() / 60_000.0).toFloat()
        }

    /** What stops Claude replying in this session now, or null (see SPEC "activeBlock"). */
    fun activeBlock(account: Account, providers: List<Provider>, now: Long): Blocked? {
        val b = blocked ?: return null
        if (phase == Phase.Ended) return null
        if (state != SessionState.Idle && phase != Phase.Error) return null
        val r = b.resume
        if (r != null && (r.armed || r.ready)) return b
        return when (b.kind) {
            Blocked.LIMIT, Blocked.MODEL -> {
                val at = b.resetsAt
                if (at == null || at > now) b else null
            }
            Blocked.PROVIDER -> {
                val p = providers.firstOrNull { it.id == providerId }
                when {
                    p != null -> if (p.status != null) b else null
                    providerId != null && providers.isNotEmpty() -> b
                    else -> null
                }
            }
            else -> if (account.ok) null else b
        }
    }
}

/** On Home's list: alive (or cut by a restart) and not carried on in another session. */
val Session.onHome: Boolean get() = (phase != Phase.Ended || cutByRestart) && switchedTo == null

/** In History's list: ended, and not by a restart. */
val Session.inHistory: Boolean get() = phase == Phase.Ended && !cutByRestart

/** The session's to-do list now: the [active] item and how many of [total] are [done]. */
@Immutable data class TodoNow(val active: String?, val done: Int, val total: Int)

/** The current turn: time waited, tokens and the step running. */
@Immutable data class TurnNow(val waitedMs: Long = 0L, val waitingSince: Long? = null, val tokens: Long? = null, val step: TurnStep? = null)

/** The tool step a turn is on. */
@Immutable data class TurnStep(val tool: String, val command: String?, val startedAt: Long, val running: Int)

/** The session runs an older Claude Code ([runs]) than the one [installed]. */
@Immutable data class OutdatedClaude(val runs: String, val installed: String)

/** Why a session can't reply: [kind] is one of the constants below, or kept as sent. */
@Immutable
data class Blocked(val kind: String, val text: String, val resetsAt: Long? = null, val autoResumeAt: Long? = null, val resume: Resume? = null) {
    /** Needs the owner (sign in, renew, add funds); limits, model limits and "signed in" only wait. */
    val needsYou: Boolean get() = kind != LIMIT && kind != MODEL && kind != SIGNED_IN

    companion object {
        const val LIMIT = "cap_hit"
        const val MODEL = "llm_capped"
        const val NO_CREDIT = "credit_out"
        const val LOGGED_OUT = "signed_out"
        const val NO_SUBSCRIPTION = "plan_absent"
        const val ON_HOLD = "paused_now"
        const val PROVIDER = "backend"
        const val SIGNED_IN = "signed_in"
    }
}

// ═══ The account, usage and providers ═════════════════════════════════════════════════════════════

/** The subscription account's state ([state] one of the constants below, or kept as sent). */
@Immutable
data class Account(
    val state: String = OK,
    val providerId: String = "anthropic",
    val plan: String? = null,
    val limit: Limit? = null,
    val reason: String? = null,
    val text: String? = null,
    val since: Long? = null,
    val sessionId: String? = null,
    val checkedAt: Long? = null,
    val login: Login? = null,
    val loginExpiresAt: Long? = null,
) {
    /** A usage limit the account is on. */
    @Immutable data class Limit(val window: String, val label: String?, val resetsAt: Long?, val autoResumeAt: Long?, val usingCredits: Boolean)

    /** A sign-in under way. */
    @Immutable data class Login(val state: String, val url: String?, val onMac: Boolean, val error: String?, val console: Boolean = false)

    val ok: Boolean get() = state == OK

    /** The owner must act (funds, sign in, subscription, hold). */
    val needsYou: Boolean
        get() = state == NO_CREDIT || state == LOGGED_OUT || state == NO_SUBSCRIPTION || state == ON_HOLD

    /** The app can't follow usage. */
    val eclipsed: Boolean get() = state == LOGGED_OUT || state == NO_SUBSCRIPTION || state == ON_HOLD

    /** The limit the account rests on now, or null. */
    fun resting(now: Long): Limit? {
        if (state != LIMITED && state != NO_CREDIT) return null
        val l = limit ?: return null
        val at = l.resetsAt
        return if (at == null || at > now) l else null
    }

    /** Whether a new session can't start on the subscription now. */
    fun stopsNewSessions(now: Long): Boolean {
        if (needsYou) return true
        val l = resting(now) ?: return false
        return l.window != "llm_window" && !l.usingCredits
    }

    /** The key of one account episode. */
    val episode: String
        get() = if (since != null) "$state:$since"
        else "$state:${limit?.window}:${limit?.resetsAt}:$reason"

    companion object {
        const val OK = "fine"
        const val LIMITED = "capped"
        const val NO_CREDIT = "credit_out"
        const val LOGGED_OUT = "signed_out"
        const val NO_SUBSCRIPTION = "plan_absent"
        const val ON_HOLD = "paused_now"
        const val UNKNOWN = "unclear"

        /** An account with every default. */
        val Ok: Account = Account()
    }
}

/** How fast usage climbs per window, when known. */
@Immutable data class UsageRate(val fiveHour: Float?, val sevenDay: Float?)

/** The subscription's usage. */
@Immutable
data class Usage(
    val fiveHour: Float,
    val sevenDay: Float,
    val fiveHourResetAt: Long,
    val sevenDayResetAt: Long,
    val limitedAt: Long? = null,
    val weekLimitedAt: Long? = null,
    val known: Boolean = true,
    val stale: Boolean = false,
    val models: List<ModelWeek> = emptyList(),
    val rate: UsageRate? = null,
    val fiveHourReported: Boolean = true,
    val weekReported: Boolean = true,
) {
    val limited: Boolean get() = limitedAt != null
    val weekLimited: Boolean get() = weekLimitedAt != null
    val anyLimited: Boolean get() = limited || weekLimited
}

/** The first provider a conversation now on [except] could go on with, or null. */
fun List<Provider>.healthyOther(account: Account, except: String?, now: Long): Provider? {
    val skip = except ?: "anthropic"
    return firstOrNull { p ->
        p.id != skip && p.status == null &&
            (if (p.builtIn) !account.stopsNewSessions(now) else p.hasKey || p.kind == "self_hosted")
    }
}

// ═══ The computer ═════════════════════════════════════════════════════════════════════════════════

/** The owner's server ("the Mac", though it may run Linux). */
@Immutable
data class Mac(
    val name: String,
    val online: Boolean,
    val via: String,
    val url: String? = null,
    val daemonVersion: String? = null,
    val claudeVersion: String? = null,
    val battery: MacBattery? = null,
    val platform: String = DARWIN,
    val browseOutsideProjects: Boolean? = null,
    val update: ServerUpdate? = null,
    val debug: ServerDebug? = null,
    val unavailable: Map<String, String> = emptyMap(),
) {
    /** Anything but Linux (an older server that doesn't say is a Mac). */
    val isMac: Boolean get() = platform != LINUX

    /** Whether the server offers [feature]. */
    fun has(feature: String): Boolean = !unavailable.containsKey(feature)

    companion object {
        const val DARWIN = "darwin"
        const val LINUX = "linux"
        const val FEATURE_OPEN_WINDOW = "showWindow"
        const val VIA_LOCAL = "local"
        const val VIA_REMOTE = "remote"
    }
}

/** The computer's battery. */
@Immutable
data class MacBattery(val percent: Int, val charging: Boolean, val onAC: Boolean, val minutesLeft: Int? = null) {
    val draining: Boolean get() = !charging && !onAC
    val low: Boolean get() = draining && percent <= 20
    val critical: Boolean get() = draining && percent < 10
}

// ═══ A chat's rows ════════════════════════════════════════════════════════════════════════════════

enum class ApprovalKind { Tool, Question, Plan }
enum class Tone { Info, Warn, Error }
enum class CommandKind { Local, Skill, Prompt, Bash }
enum class SendStatus { Sending, QueuedStep, QueuedReply, WaitingMac, SessionGone, Held }

/** One row of a chat. */
sealed interface Item {
    val key: String

    /** What the owner sent. */
    @Immutable data class User(
        override val key: String,
        val text: String,
        val status: SendStatus? = null,
        val files: List<Attachment> = emptyList(),
        val command: CommandRun? = null,
        val output: List<CommandOutput> = emptyList(),
        val sentAt: Long = 0L,
        val waitingId: String? = null,
        val heldId: String? = null,
        val queueId: String? = null,
        val editing: Boolean = false,
    ) : Item {
        /** Not the server's own copy yet. */
        val pending: Boolean get() = status != null
        val queued: Boolean get() = status == SendStatus.QueuedStep || status == SendStatus.QueuedReply
        /** Held on this device. */
        val waiting: Boolean get() = status == SendStatus.WaitingMac || status == SendStatus.SessionGone
        val held: Boolean get() = status == SendStatus.Held
        val changeable: Boolean get() = waiting || held || queueId != null
    }

    @Immutable data class Assistant(override val key: String, val text: String, val streaming: Boolean = false, val ports: List<Int> = emptyList()) : Item

    @Immutable data class Tool(
        override val key: String,
        val verb: String,
        val target: String,
        val path: String? = null,
        val running: Boolean = false,
        val failed: Boolean = false,
        val error: String? = null,
        val ports: List<Int> = emptyList(),
        val server: String? = null,
        val chart: WChart? = null,
    ) : Item

    @Immutable data class Terminal(
        override val key: String,
        val command: String,
        val lines: List<String>,
        val running: Boolean,
        val exitCode: Int?,
        val elapsedMs: Long,
        val startedAt: Long? = null,
        val ports: List<Int> = emptyList(),
        val stopped: Boolean = false,
    ) : Item

    @Immutable data class Diff(
        override val key: String,
        val file: String,
        val added: Int,
        val removed: Int,
        val lines: List<DiffLine>,
        val path: String? = null,
        val verb: String? = null,
    ) : Item

    @Immutable data class Approval(
        override val key: String,
        val tool: String,
        val detail: String,
        val reason: String,
        val resolved: Resolution? = null,
        val approvalId: String? = null,
        val kind: ApprovalKind = ApprovalKind.Tool,
        val canAlways: Boolean = true,
        val canSession: Boolean = false,
        val questions: List<Question> = emptyList(),
        val plan: String? = null,
        val expiresAt: Long? = null,
        val by: String? = null,
        val partial: Boolean = false,
        val agent: String? = null,
        val change: List<DiffLine>? = null,
        val autoDeny: Boolean = false,
        val alwaysRules: List<String> = emptyList(),
        val alwaysScope: String? = null,
        val why: Why? = null,
    ) : Item {
        /** Milliseconds until the server says no for nobody answering, or null. */
        fun autoDenyIn(now: Long): Long? {
            val at = expiresAt ?: return null
            if (!autoDeny || at <= now) return null
            val left = at - now
            // at > now, so a negative difference can only be an overflow: saturate.
            return if (left > 0L) left else Long.MAX_VALUE
        }
    }

    @Immutable data class Thinking(override val key: String, val chars: Int, val ongoing: Boolean = false, val tookMs: Long? = null) : Item

    @Immutable data class Result(
        override val key: String,
        val ok: Boolean,
        val durationMs: Long?,
        val costUsd: Double?,
        val turns: Int?,
        val error: String?,
    ) : Item

    @Immutable data class Notice(override val key: String, val text: String, val tone: Tone, val command: String? = null, val blocker: String? = null) : Item

    @Immutable data class AgentCard(override val key: String, val agent: AgentView, val nested: List<AgentView> = emptyList()) : Item

    @Immutable data class WorkflowCard(override val key: String, val workflow: WorkflowView) : Item
}

enum class AgentState { Running, Done, Failed, Stopped }

/** An agent as a card draws it. */
@Immutable
data class AgentView(
    val id: String,
    val label: String,
    val type: String,
    val state: AgentState,
    val activity: String?,
    val startedAt: Long,
    val endedAt: Long?,
    val tokens: Long?,
    val toolUses: Int?,
    val result: String?,
    val asking: Boolean = false,
    val depth: Int = 0,
    val phase: String? = null,
) {
    val running: Boolean get() = state == AgentState.Running
}

enum class PhaseState { Waiting, Live, Done, Failed }

/** One phase of a workflow. */
@Immutable data class PhaseView(val title: String, val detail: String?, val agents: List<AgentView>, val done: Int, val state: PhaseState)

/** A workflow as a card draws it. */
@Immutable
data class WorkflowView(
    val id: String,
    val name: String,
    val summary: String?,
    val state: AgentState,
    val startedAt: Long,
    val endedAt: Long?,
    val tokens: Long?,
    val agentCount: Int,
    val running: Int,
    val phases: List<PhaseView>,
    val finished: Int = 0,
    val loose: List<AgentView> = emptyList(),
)

/** A line a command printed. */
@Immutable data class CommandOutput(val key: String, val text: String, val tone: Tone)

/** One diff line: [kind] '+', '-' or ' '. */
@Immutable data class DiffLine(val kind: Char, val text: String)

/** A question Claude asks, with its options. */
@Immutable
data class Question(val question: String, val header: String, val multiSelect: Boolean, val options: List<Option>) {
    @Immutable data class Option(val label: String, val description: String?)
}

/** How an approval ended. */
enum class Resolution { Allowed, AllowedAlways, AllowedSession, Denied, TimedOut, Answered, PlanApproved, KeptPlanning, AnsweredOnMac, AnsweredElsewhere, Closed }

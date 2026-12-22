// The app's plain data types: sessions, the account, usage, the computer, a chat's rows, agent and workflow cards.
// Almost all declarations; the few rules below are pure functions of the object and never throw.
package io.github.ljmerza.nebrio.data

import androidx.compose.runtime.Immutable

// ═══ Sessions ═════════════════════════════════════════════════════════════════════════════════════

/** [Chat.closedBy] when a restart of the computer ended the session (Home keeps it to pick up again). */
const val COMPUTER_RESTART = "computer_restart"

/** What a session is doing, as the server reports it. */
enum class ChatState { Busy, YourTurn, Resting }

/** A session's finer phase; [Launching], [Broke], [Over] and [Unclear] come only from the server. */
enum class ChatStage {
    Launching, Busy, YourTurn, Resting, Broke, Over, Unclear;

    companion object {
        /** The phase that matches a plain [ChatState]. */
        fun from(state: ChatState): ChatStage = when (state) {
            ChatState.Busy -> Busy
            ChatState.YourTurn -> YourTurn
            ChatState.Resting -> Resting
        }
    }
}

/** One coding-agent session on the server. */
@Immutable
data class Chat(
    val tag: String,
    val ref: String,
    val name: String,
    val workspace: String,
    val condition: ChatState,
    val llm: String,
    val permissionLevel: String,
    val busyWith: String,
    val touchedTime: Long,
    val fresh: Boolean = false,
    val stage: ChatStage = ChatStage.from(condition),
    val workFolder: String? = null,
    val startedIn: String? = null,
    val pausedAway: Boolean = false,
    val waitingCount: Int = 0,
    val backendRef: String? = null,
    val contextUsedPercent: Float? = null,
    val dollars: Double? = null,
    val tty: TtyLine? = null,
    val dialog: Dialog? = null,
    val loginScreen: Boolean = false,
    val madeTime: Long = 0L,
    val busyWorkerCount: Int = 0,
    /** How many isolated sessions this one started are working now (the host fills it in; 0: none, below 0 counts as 0). */
    val isolatedWorking: Int = 0,
    val shellsRunning: Int = 0,
    val monitorsRunning: Int = 0,
    val heldUp: HoldUp? = null,
    val canSkipAsking: Boolean = true,
    val closedBy: String? = null,
    val canOpenFolder: Boolean = true,
    val beyondWorkspaces: Boolean = false,
    val engine: String = EngineKind.CLAUDE,
    val movedFrom: String? = null,
    val movedTo: String? = null,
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
    /** How many of this background job's pull requests wait for the owner's review (0: none); plain data. */
    val reviewPrs: Int = 0,
    /** The session runs in a container, with this network and these folders; null for any other session. */
    val isolation: Isolation? = null,
    /** The name a rename gives the session once it's back at its prompt; null when none waits. */
    val pendingName: String? = null,
) {
    /** Runs on Codex rather than Claude. */
    val codex: Boolean get() = engine == EngineKind.CODEX

    /** Ended by a restart of the computer. */
    val endedByRestart: Boolean get() = stage == ChatStage.Over && closedBy == COMPUTER_RESTART

    /** The one "working" rule: not ended, not needing the owner, and working or running agents/monitors/isolated sessions. */
    val occupied: Boolean
        get() = stage != ChatStage.Over && condition != ChatState.YourTurn && (condition == ChatState.Busy || goesOn)

    /** Something it started (an agent, a Monitor or an isolated session) still works; plain background commands don't count. */
    val goesOn: Boolean get() = busyWorkerCount > 0 || monitorsRunning > 0 || isolatedWorking > 0

    /** Background commands that aren't Monitors; never below 0, and 0 once ended. */
    val plainShells: Int
        get() {
            if (stage == ChatStage.Over) return 0
            val n = shellsRunning.toLong() - monitorsRunning.toLong()
            return n.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        }

    /** Its card says "Stopped with an error". */
    val diedLine: Boolean
        get() = died && stage != ChatStage.Over && condition != ChatState.YourTurn && !occupied

    /** Minutes from [madeTime] to [touchedTime]; 0 when unknown or negative. */
    val minutesLong: Float
        get() {
            if (madeTime <= 0L || touchedTime <= madeTime) return 0f
            return ((touchedTime - madeTime).toDouble() / 60_000.0).toFloat()
        }

    /** What stops Claude replying in this session now, or null (see SPEC "activeBlock"). */
    fun stopNow(account: Identity, providers: List<BackendInfo>, now: Long): HoldUp? {
        val b = heldUp ?: return null
        if (stage == ChatStage.Over) return null
        if (condition != ChatState.Resting && stage != ChatStage.Broke) return null
        val r = b.pickUp
        if (r != null && (r.scheduled || r.due)) return b
        return when (b.cause) {
            HoldUp.CAP, HoldUp.LLM -> {
                val at = b.refillTime
                if (at == null || at > now) b else null
            }
            HoldUp.BACKEND -> {
                val p = providers.firstOrNull { it.ref == backendRef }
                when {
                    p != null -> if (p.standing != null) b else null
                    backendRef != null && providers.isNotEmpty() -> b
                    else -> null
                }
            }
            else -> if (account.success) null else b
        }
    }
}

/** On Home's list: alive (or cut by a restart) and not carried on in another session. */
val Chat.onHome: Boolean get() = (stage != ChatStage.Over || endedByRestart) && movedTo == null

/** In History's list: ended, and not by a restart. */
val Chat.inHistory: Boolean get() = stage == ChatStage.Over && !endedByRestart

/** The session's to-do list now: the [active] item and how many of [total] are [done]. */
@Immutable data class TodoNow(val active: String?, val done: Int, val total: Int)

/** The current turn: time waited, tokens and the step running. */
@Immutable data class TurnNow(val waitedMs: Long = 0L, val waitingSince: Long? = null, val tokens: Long? = null, val step: TurnStep? = null)

/** The tool step a turn is on. */
@Immutable data class TurnStep(val tool: String, val command: String?, val startedAt: Long, val running: Int)

/** The session runs an older Claude Code ([runs]) than the one [installed]. */
@Immutable data class OutdatedClaude(val runs: String, val installed: String)

/** Why a session can't reply: [cause] is one of the constants below, or kept as sent. */
@Immutable
data class HoldUp(val cause: String, val content: String, val refillTime: Long? = null, val wakeTime: Long? = null, val pickUp: PickUp? = null) {
    /** Needs the owner (sign in, renew, add funds); limits, model limits and "signed in" only wait. */
    val yourMove: Boolean get() = cause != CAP && cause != LLM && cause != SIGNED_IN

    companion object {
        const val CAP = "cap_hit"
        const val LLM = "llm_capped"
        const val CREDIT_OUT = "credit_out"
        const val SIGNED_OUT = "signed_out"
        const val PLAN_ABSENT = "plan_absent"
        const val PAUSED_NOW = "paused_now"
        const val BACKEND = "backend"
        const val SIGNED_IN = "signed_in"
    }
}

// ═══ The account, usage and providers ═════════════════════════════════════════════════════════════

/** The subscription account's state ([condition] one of the constants below, or kept as sent). */
@Immutable
data class Identity(
    val condition: String = FINE,
    val backendRef: String = "anthropic",
    val tier: String? = null,
    val cap: Cap? = null,
    val cause: String? = null,
    val content: String? = null,
    val beganTime: Long? = null,
    val chatRef: String? = null,
    val verifiedTime: Long? = null,
    val signinFlow: Signin? = null,
    val loginExpiresAt: Long? = null,
) {
    /** A usage limit the account is on. */
    @Immutable data class Cap(val bucket: String, val caption: String?, val refillTime: Long?, val wakeTime: Long?, val onCredits: Boolean)

    /** A sign-in under way. */
    @Immutable data class Signin(val condition: String, val link: String?, val onComputer: Boolean, val trouble: String?, val console: Boolean = false)

    val success: Boolean get() = condition == FINE

    /** The owner must act (funds, sign in, subscription, hold). */
    val yourMove: Boolean
        get() = condition == CREDIT_OUT || condition == SIGNED_OUT || condition == PLAN_ABSENT || condition == PAUSED_NOW

    /** The app can't follow usage. */
    val shutOut: Boolean get() = condition == SIGNED_OUT || condition == PLAN_ABSENT || condition == PAUSED_NOW

    /** The limit the account rests on now, or null. */
    fun capNow(now: Long): Cap? {
        if (condition != CAPPED && condition != CREDIT_OUT) return null
        val l = cap ?: return null
        val at = l.refillTime
        return if (at == null || at > now) l else null
    }

    /** Whether a new session can't start on the subscription now. */
    fun stopsNewChats(now: Long): Boolean {
        if (yourMove) return true
        val l = capNow(now) ?: return false
        return l.bucket != "llm_window" && !l.onCredits
    }

    /** The key of one account episode. */
    val spell: String
        get() = if (beganTime != null) "$condition:$beganTime"
        else "$condition:${cap?.bucket}:${cap?.refillTime}:$cause"

    companion object {
        const val FINE = "fine"
        const val CAPPED = "capped"
        const val CREDIT_OUT = "credit_out"
        const val SIGNED_OUT = "signed_out"
        const val PLAN_ABSENT = "plan_absent"
        const val PAUSED_NOW = "paused_now"
        const val UNCLEAR = "unclear"

        /** An account with every default. */
        val Fine: Identity = Identity()
    }
}

/** How fast usage climbs per window, when known. */
@Immutable data class AllowancePace(val shortWindow: Float?, val weeklyWindow: Float?)

/** The subscription's usage. */
@Immutable
data class Allowance(
    val shortWindow: Float,
    val weeklyWindow: Float,
    val shortRefillTime: Long,
    val weeklyRefillTime: Long,
    val cappedAt: Long? = null,
    val weekCappedAt: Long? = null,
    val heard: Boolean = true,
    val old: Boolean = false,
    val perLlm: List<LlmWeek> = emptyList(),
    val pace: AllowancePace? = null,
    val fiveHourReported: Boolean = true,
    val weekReported: Boolean = true,
) {
    val capped: Boolean get() = cappedAt != null
    val weekCapped: Boolean get() = weekCappedAt != null
    val anyCapped: Boolean get() = capped || weekCapped
}

/** The first provider a conversation now on [except] could go on with, or null. */
fun List<BackendInfo>.sparePick(account: Identity, except: String?, now: Long): BackendInfo? {
    val skip = except ?: "anthropic"
    return firstOrNull { p ->
        p.ref != skip && p.standing == null &&
            (if (p.shipped) !account.stopsNewChats(now) else p.secretStored || p.category == "self_hosted")
    }
}

// ═══ The computer ═════════════════════════════════════════════════════════════════════════════════

/** The owner's server ("the Mac", though it may run Linux). */
@Immutable
data class Computer(
    val name: String,
    val reachable: Boolean,
    val over: String,
    val link: String? = null,
    val release: String? = null,
    val claudeRelease: String? = null,
    val power: Power? = null,
    val os: String = DARWIN,
    val browseOutsideWorkspaces: Boolean? = null,
    val update: ServerUpdate? = null,
    val debug: ServerDebug? = null,
    val missingFeatures: Map<String, String> = emptyMap(),
) {
    /** Anything but Linux (an older server that doesn't say is a Mac). */
    val onDarwin: Boolean get() = os != LINUX

    /** Whether the server offers [feature]. */
    fun offers(feature: String): Boolean = !missingFeatures.containsKey(feature)

    companion object {
        const val DARWIN = "darwin"
        const val LINUX = "linux"
        const val FEATURE_RAISE_WINDOW = "showWindow"
        const val OVER_LOCAL = "local"
        const val OVER_REMOTE = "remote"
    }
}

/** The computer's battery. */
@Immutable
data class Power(val charge: Int, val plugged: Boolean, val onMains: Boolean, val runtimeLeft: Int? = null) {
    val onBattery: Boolean get() = !plugged && !onMains
    val weak: Boolean get() = onBattery && charge <= 20
    val nearlyEmpty: Boolean get() = onBattery && charge < 10
}

// ═══ A chat's rows ════════════════════════════════════════════════════════════════════════════════

enum class PermitKind { Call, Inquiry, Proposal }
enum class Mood { Plain, Alert, Broke }
enum class ShortcutKind { Native, Ability, WordsSent, ShellCommand }
enum class Delivery { Delivering, UpcomingStep, UpcomingReply, AwaitingComputer, ChatGone, Held }

/** One row of a chat. */
sealed interface Post {
    val rowId: String

    /** What the owner sent. */
    @Immutable data class Mine(
        override val rowId: String,
        val content: String,
        val delivery: Delivery? = null,
        val documents: List<Enclosure> = emptyList(),
        val invocation: ShortcutCall? = null,
        val printout: List<ShortcutPrintout> = emptyList(),
        val deliveredAt: Long = 0L,
        val pendingId: String? = null,
        val heldId: String? = null,
        val queueId: String? = null,
        val editing: Boolean = false,
    ) : Post {
        /** Not the server's own copy yet. */
        val notSent: Boolean get() = delivery != null
        val linedUp: Boolean get() = delivery == Delivery.UpcomingStep || delivery == Delivery.UpcomingReply
        /** Held on this device. */
        val pending: Boolean get() = delivery == Delivery.AwaitingComputer || delivery == Delivery.ChatGone
        val held: Boolean get() = delivery == Delivery.Held
        val changeable: Boolean get() = pending || held || queueId != null
    }

    @Immutable data class Reply(override val rowId: String, val content: String, val stillComing: Boolean = false, val servesOn: List<Int> = emptyList()) : Post

    @Immutable data class Call(
        override val rowId: String,
        val action: String,
        val aim: String,
        val location: String? = null,
        val inFlight: Boolean = false,
        val broke: Boolean = false,
        val trouble: String? = null,
        val servesOn: List<Int> = emptyList(),
        val server: String? = null,
        val chart: WChart? = null,
    ) : Post

    @Immutable data class Shell(
        override val rowId: String,
        val invocation: String,
        val textRows: List<String>,
        val inFlight: Boolean,
        val exitStatus: Int?,
        val tookMs: Long,
        val launchTime: Long? = null,
        val servesOn: List<Int> = emptyList(),
        val halted: Boolean = false,
    ) : Post

    @Immutable data class Patch(
        override val rowId: String,
        val document: String,
        val linesIn: Int,
        val linesOut: Int,
        val textRows: List<PatchLine>,
        val location: String? = null,
        val action: String? = null,
    ) : Post

    @Immutable data class Permit(
        override val rowId: String,
        val function: String,
        val subline: String,
        val cause: String,
        val settled: Settlement? = null,
        val permitId: String? = null,
        val category: PermitKind = PermitKind.Call,
        val canRemember: Boolean = true,
        val canForChat: Boolean = false,
        val inquiries: List<Inquiry> = emptyList(),
        val proposal: String? = null,
        val lapseTime: Long? = null,
        val actor: String? = null,
        val incomplete: Boolean = false,
        val worker: String? = null,
        val editLines: List<PatchLine>? = null,
        val autoDeny: Boolean = false,
        val alwaysRules: List<String> = emptyList(),
        val alwaysScope: String? = null,
        val why: Why? = null,
    ) : Post {
        /** Milliseconds until the server says no for nobody answering, or null. */
        fun autoDenyIn(now: Long): Long? {
            val at = lapseTime ?: return null
            if (!autoDeny || at <= now) return null
            val left = at - now
            // at > now, so a negative difference can only be an overflow: saturate.
            return if (left > 0L) left else Long.MAX_VALUE
        }
    }

    @Immutable data class Musing(override val rowId: String, val letterCount: Int, val stillGoing: Boolean = false, val spentMs: Long? = null) : Post

    @Immutable data class RoundEnd(
        override val rowId: String,
        val success: Boolean,
        val tookMs: Long?,
        val dollars: Double?,
        val rounds: Int?,
        val trouble: String?,
    ) : Post

    @Immutable data class Alert(override val rowId: String, val content: String, val mood: Mood, val invocation: String? = null, val holdup: String? = null, val haltedBy: String? = null) : Post

    @Immutable data class WorkerCard(override val rowId: String, val worker: WorkerView, val under: List<WorkerView> = emptyList()) : Post

    @Immutable data class PipelineCard(override val rowId: String, val pipeline: PipelineView) : Post
}

enum class WorkerState { InFlight, Finished, Broke, Halted }

/** An agent as a card draws it. */
@Immutable
data class WorkerView(
    val ref: String,
    val caption: String,
    val variety: String,
    val condition: WorkerState,
    val busyWith: String?,
    val launchTime: Long,
    val closeTime: Long?,
    val units: Long?,
    val callCount: Int?,
    val finalWords: String?,
    val waitsOnYou: Boolean = false,
    val level: Int = 0,
    val stage: String? = null,
) {
    val inFlight: Boolean get() = condition == WorkerState.InFlight
}

enum class StageState { QueuedUp, Running, Finished, Broke }

/** One phase of a workflow. */
@Immutable data class StageView(val heading: String, val subline: String?, val workers: List<WorkerView>, val finished: Int, val condition: StageState)

/** A workflow as a card draws it. */
@Immutable
data class PipelineView(
    val ref: String,
    val name: String,
    val gist: String?,
    val condition: WorkerState,
    val launchTime: Long,
    val closeTime: Long?,
    val units: Long?,
    val workerCount: Int,
    val inFlight: Int,
    val stages: List<StageView>,
    val finished: Int = 0,
    val unstaged: List<WorkerView> = emptyList(),
)

/** A line a command printed. */
@Immutable data class ShortcutPrintout(val rowId: String, val content: String, val mood: Mood)

/** One diff line: [category] '+', '-' or ' '. */
@Immutable data class PatchLine(val category: Char, val content: String)

/** A question Claude asks, with its options. */
@Immutable
data class Inquiry(val inquiry: String, val chip: String, val pickMany: Boolean, val alternatives: List<Choice>) {
    @Immutable data class Choice(val caption: String, val about: String?)
}

/** How an approval ended. */
enum class Settlement { Granted, Remembered, GrantedForChat, Refused, Lapsed, Replied, WentAhead, KeptDrafting, RepliedOnComputer, RepliedElsewhere, Shut }

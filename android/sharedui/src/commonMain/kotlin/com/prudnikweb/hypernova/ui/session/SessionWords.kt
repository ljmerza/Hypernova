package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.engineName
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

// ─── The link and what can be changed ───────────────────────────────────────

/** Whether the computer is away: not linked yet, or not now (what's on screen may be stale). */
internal fun computerAway(hub: Station): Boolean = when (hub.reach.condition) {
    ReachState.Open, ReachState.Unenrolled -> false
    else -> true
}

/**
 * The link's state in a word. While [state] is Cut because the server and the app speak different protocols
 * ([problem]), the word says which side to update instead; [problem] is ignored otherwise.
 */
@Composable
internal fun reachWord(state: ReachState, problem: Issue? = null): String = stringResource(
    when (state) {
        ReachState.Opening -> Str.tether_dialing
        ReachState.Reopening -> Str.tether_rejoining
        ReachState.Unenrolled -> Str.tether_unenrolled
        ReachState.Cut -> when (problem) {
            Issue.ServerOutdated -> Str.gap_server_title
            Issue.AppOutdated -> Str.gap_app_title
            else -> Str.tether_disconnected
        }
        else -> Str.tether_disconnected
    },
)

/** The server's word (`Session.origin`) for a session this app started on the computer. */
private const val FROM_THE_APP = "this_app"

private val Chat.ended: Boolean get() = stage == ChatStage.Over

/** Whether the app can change [s]: Codex's, with a shared terminal, or started from the app; never once ended. */
internal fun canSwap(s: Chat): Boolean =
    !s.ended && (s.codex || s.tty != null || s.startedIn == FROM_THE_APP)

/** Whether [s] is a `claude agents` background job whose mode, effort and model change through the job. */
internal fun jobModeChangeable(s: Chat): Boolean = !s.ended && s.agentJob != null

internal fun canChangeMode(s: Chat): Boolean = canSwap(s) || jobModeChangeable(s)

internal fun canChangeModel(s: Chat): Boolean = canChangeMode(s)

// ─── The state's word ───────────────────────────────────────────────────────

@Composable
internal fun stageLabel(s: Chat): String = stringResource(
    when (s.stage) {
        ChatStage.Launching -> Str.condition_booting
        ChatStage.Broke -> Str.condition_fault
        ChatStage.Over -> Str.condition_concluded
        else -> when (s.condition) {
            ChatState.Busy -> Str.condition_active
            ChatState.YourTurn -> Str.condition_wants_you
            ChatState.Resting -> Str.condition_resting
        }
    },
)

// ─── What stops Claude replying ─────────────────────────────────────────────

/** How long after a block's reset it looks again, so the reset has surely happened on the server too. */
private const val LOOK_AGAIN_AFTER_RESET_MS = 500L

/**
 * What stops replies in [s] now, or null. It looks at the clock when the block comes, and once more half a second
 * after the block's reset (when that is ahead), so a limit that resets stops showing without anything else changing.
 */
@Composable
internal fun currentStall(hub: Station, s: Chat): HoldUp? {
    val blocked = s.heldUp
    // Read in composition, so a change of either is followed.
    val account = hub.identity
    val providers = hub.backends
    var lookedAt by remember(blocked) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(blocked) {
        val reset = blocked?.refillTime ?: return@LaunchedEffect
        val wait = reset - System.currentTimeMillis()
        if (wait <= 0) return@LaunchedEffect
        delay(wait + LOOK_AGAIN_AFTER_RESET_MS)
        // The wake-up is meant for half a second after the reset: never look at a time before it, should the
        // delay's clock and the wall clock disagree.
        lookedAt = maxOf(System.currentTimeMillis(), reset + LOOK_AGAIN_AFTER_RESET_MS)
    }
    if (blocked == null) return null
    return s.stopNow(account, providers, lookedAt)
}

/** The status line's word for [b]; [provider] is the health of the session's provider, for a provider's block. */
@Composable
internal fun stallLabel(b: HoldUp, provider: BackendStatus? = null): String = stringResource(
    when (b.cause) {
        HoldUp.SIGNED_OUT -> Str.condition_logged_out
        HoldUp.PLAN_ABSENT -> Str.condition_no_plan
        HoldUp.PAUSED_NOW -> Str.condition_on_freeze
        HoldUp.CREDIT_OUT -> Str.condition_no_funds
        HoldUp.BACKEND -> when (provider?.condition) {
            BackendStatus.CREDIT_OUT -> Str.condition_out_of_funds
            BackendStatus.KEY_REFUSED -> Str.condition_secret_declined
            BackendStatus.CAPPED -> Str.condition_pace_capped
            BackendStatus.UNREACHABLE_NOW -> Str.condition_not_replying
            else -> Str.condition_suspended
        }
        else -> if (b.unavailable()) Str.condition_unusable else Str.condition_suspended
    },
)

private val finalLimitWord = Regex("""\s*\blimit$""", RegexOption.IGNORE_CASE)

/** The name of the limit [b] waits out, without its final word "limit": "Opus limit" → "Opus". */
@Composable
internal fun restingLlm(hub: Station, b: HoldUp): String =
    IdentityText.caption(wordsNow(), b, hub.identity).replace(finalLimitWord, "")

/** A model this plan can't use, rather than a limit to wait out. */
internal fun HoldUp.unavailable(): Boolean = cause == HoldUp.LLM && refillTime == null && wakeTime == null

/** The everyday model to switch to while [b] holds: "opus" when the held one is Sonnet, else "sonnet". */
@Composable
internal fun otherLlm(hub: Station, b: HoldUp): String {
    val about = if (b.unavailable()) b.content else restingLlm(hub, b)
    val sonnetHeld = about.contains("sonnet", ignoreCase = true) && !about.contains("opus", ignoreCase = true)
    return if (sonnetHeld) "opus" else "sonnet"
}

/** The message box's hint while [b] stops Claude replying in [s]. */
@Composable
internal fun stalledHint(hub: Station, s: Chat, b: HoldUp): String {
    val reset = b.refillTime
    return when (b.cause) {
        HoldUp.CAP ->
            if (reset != null) stringResource(Str.cue_stalled_until, clock(reset))
            else stringResource(Str.cue_stalled_cap)
        HoldUp.LLM ->
            if (reset != null) stringResource(Str.cue_stalled_llm, restingLlm(hub, b), clock(reset))
            else stringResource(Str.cue_stalled_llm_any)
        HoldUp.SIGNED_OUT -> stringResource(Str.cue_stalled_log_in)
        HoldUp.SIGNED_IN -> stringResource(Str.request_cue)
        HoldUp.PLAN_ABSENT -> stringResource(Str.cue_stalled_plan)
        HoldUp.PAUSED_NOW -> stringResource(Str.cue_stalled_freeze)
        HoldUp.CREDIT_OUT -> stringResource(Str.cue_stalled_funds)
        else -> {
            val name = hub.backends.firstOrNull { it.ref == s.backendRef }?.name ?: s.llm
            stringResource(Str.cue_stalled_backend, name)
        }
    }
}

@Composable
private fun clock(at: Long): String = IdentityText.timeText(wordsNow(), at)

/** What the empty message box says for [s], with [block] what stops replies there (or null). */
@Composable
internal fun chatBoxHint(hub: Station, s: Chat, block: HoldUp?): String {
    if (hub.reach.condition != ReachState.Open) return stringResource(Str.cue_computer_absent_upcoming)
    val next = s.movedTo
    if (next != null) {
        val codex = hub.chat(next)?.codex ?: !s.codex
        return stringResource(Str.engine_cue_went_on, engineName(codex))
    }
    if (block != null) return stalledHint(hub, s, block)
    return stringResource(if (s.ended) Str.prompt_hint_ended else Str.request_cue)
}

// ─── Other words ────────────────────────────────────────────────────────────

/** A permission mode in plain words; a mode this app doesn't know, as given. */
@Composable
internal fun modeWords(mode: String): String {
    val key = when (mode) {
        "default" -> Str.level_caption_standard
        "acceptEdits" -> Str.level_caption_take
        "plan" -> Str.level_caption_plan
        "auto" -> Str.level_caption_auto
        "bypassPermissions" -> Str.level_caption_bypass
        "dontAsk" -> Str.level_caption_dont_query
        "read-only" -> Str.engine_level_caption_look_only
        "workspace-write" -> Str.engine_level_caption_can_amend
        else -> return mode
    }
    return stringResource(key)
}

/** For TalkBack, after another sentence: " 2 queued." with prompts waiting, else nothing. */
@Composable
internal fun stripMore(s: Chat): String =
    if (s.waitingCount > 0) " " + wordsNow().getString(Str.upcoming, s.waitingCount) + "." else ""

/** Whether [text] is the sign-in command alone. */
internal fun isSignInCommand(text: String): Boolean = text.trim() == "/login"

private const val SECONDS_A_MINUTE = 60L
private const val SECONDS_AN_HOUR = 3_600L
private const val SECONDS_A_DAY = 86_400L

/** A short "how long ago" of [t] at [now] (both in milliseconds). */
@Composable
internal fun agoShort(t: Long, now: Long): String {
    val seconds = maxOf(0L, (now - t) / 1000)
    return when {
        seconds < 45 -> stringResource(Str.since_now)
        seconds < SECONDS_AN_HOUR -> stringResource(Str.since_minutes, maxOf(1L, seconds / SECONDS_A_MINUTE))
        seconds < SECONDS_A_DAY -> stringResource(Str.since_hours, seconds / SECONDS_AN_HOUR)
        else -> stringResource(Str.since_days, seconds / SECONDS_A_DAY)
    }
}

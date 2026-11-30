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
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

// ─── The link and what can be changed ───────────────────────────────────────

/** Whether the computer is away: not linked yet, or not now (what's on screen may be stale). */
internal fun macAway(hub: Station): Boolean = when (hub.reach.condition) {
    ReachState.Open, ReachState.Unenrolled -> false
    else -> true
}

/**
 * The link's state in a word. While [state] is Cut because the server and the app speak different protocols
 * ([problem]), the word says which side to update instead; [problem] is ignored otherwise.
 */
@Composable
internal fun linkWord(state: ReachState, problem: Issue? = null): String = stringResource(
    when (state) {
        ReachState.Opening -> Str.link_connecting
        ReachState.Reopening -> Str.link_reconnecting
        ReachState.Unenrolled -> Str.link_unpaired
        ReachState.Cut -> when (problem) {
            Issue.ServerOutdated -> Str.gap_server_title
            Issue.AppOutdated -> Str.gap_app_title
            else -> Str.link_offline
        }
        else -> Str.link_offline
    },
)

/** The server's word (`Session.origin`) for a session this app started on the computer. */
private const val FROM_THE_APP = "this_app"

private val Chat.ended: Boolean get() = stage == ChatStage.Over

/** Whether the app can change [s]: Codex's, with a shared terminal, or started from the app; never once ended. */
internal fun canChange(s: Chat): Boolean =
    !s.ended && (s.codex || s.tty != null || s.startedIn == FROM_THE_APP)

/** Whether [s] is a `claude agents` background job whose mode, effort and model change through the job. */
internal fun jobModeChangeable(s: Chat): Boolean = !s.ended && s.agentJob != null

internal fun canChangeMode(s: Chat): Boolean = canChange(s) || jobModeChangeable(s)

internal fun canChangeModel(s: Chat): Boolean = canChangeMode(s)

// ─── The state's word ───────────────────────────────────────────────────────

@Composable
internal fun phaseLabel(s: Chat): String = stringResource(
    when (s.stage) {
        ChatStage.Launching -> Str.state_starting
        ChatStage.Broke -> Str.state_error
        ChatStage.Over -> Str.state_ended
        else -> when (s.condition) {
            ChatState.Busy -> Str.state_working
            ChatState.YourTurn -> Str.state_needs_you
            ChatState.Resting -> Str.state_idle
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
internal fun activeBlock(hub: Station, s: Chat): HoldUp? {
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
internal fun blockLabel(b: HoldUp, provider: BackendStatus? = null): String = stringResource(
    when (b.cause) {
        HoldUp.SIGNED_OUT -> Str.state_signed_out
        HoldUp.PLAN_ABSENT -> Str.state_no_plan
        HoldUp.PAUSED_NOW -> Str.state_on_hold
        HoldUp.CREDIT_OUT -> Str.state_no_credit
        HoldUp.BACKEND -> when (provider?.condition) {
            BackendStatus.CREDIT_OUT -> Str.state_out_of_credits
            BackendStatus.KEY_REFUSED -> Str.state_key_refused
            BackendStatus.CAPPED -> Str.state_rate_limited
            BackendStatus.UNREACHABLE_NOW -> Str.state_not_answering
            else -> Str.state_paused
        }
        else -> if (b.unavailable()) Str.state_unavailable else Str.state_paused
    },
)

private val finalLimitWord = Regex("""\s*\blimit$""", RegexOption.IGNORE_CASE)

/** The name of the limit [b] waits out, without its final word "limit": "Opus limit" → "Opus". */
@Composable
internal fun restingModel(hub: Station, b: HoldUp): String =
    IdentityText.caption(wordsNow(), b, hub.identity).replace(finalLimitWord, "")

/** A model this plan can't use, rather than a limit to wait out. */
internal fun HoldUp.unavailable(): Boolean = cause == HoldUp.LLM && refillTime == null && wakeTime == null

/** The everyday model to switch to while [b] holds: "opus" when the held one is Sonnet, else "sonnet". */
@Composable
internal fun otherModel(hub: Station, b: HoldUp): String {
    val about = if (b.unavailable()) b.content else restingModel(hub, b)
    val sonnetHeld = about.contains("sonnet", ignoreCase = true) && !about.contains("opus", ignoreCase = true)
    return if (sonnetHeld) "opus" else "sonnet"
}

/** The message box's hint while [b] stops Claude replying in [s]. */
@Composable
internal fun blockedHint(hub: Station, s: Chat, b: HoldUp): String {
    val reset = b.refillTime
    return when (b.cause) {
        HoldUp.CAP ->
            if (reset != null) stringResource(Str.hint_blocked_until, clock(reset))
            else stringResource(Str.hint_blocked_limit)
        HoldUp.LLM ->
            if (reset != null) stringResource(Str.hint_blocked_model, restingModel(hub, b), clock(reset))
            else stringResource(Str.hint_blocked_model_any)
        HoldUp.SIGNED_OUT -> stringResource(Str.hint_blocked_sign_in)
        HoldUp.SIGNED_IN -> stringResource(Str.prompt_hint)
        HoldUp.PLAN_ABSENT -> stringResource(Str.hint_blocked_plan)
        HoldUp.PAUSED_NOW -> stringResource(Str.hint_blocked_hold)
        HoldUp.CREDIT_OUT -> stringResource(Str.hint_blocked_credits)
        else -> {
            val name = hub.backends.firstOrNull { it.ref == s.backendRef }?.name ?: s.llm
            stringResource(Str.hint_blocked_provider, name)
        }
    }
}

@Composable
private fun clock(at: Long): String = IdentityText.timeText(wordsNow(), at)

/** What the empty message box says for [s], with [block] what stops replies there (or null). */
@Composable
internal fun chatBoxHint(hub: Station, s: Chat, block: HoldUp?): String {
    if (hub.reach.condition != ReachState.Open) return stringResource(Str.hint_mac_away_queue)
    val next = s.movedTo
    if (next != null) {
        val codex = hub.chat(next)?.codex ?: !s.codex
        return stringResource(Str.cx_hint_went_on, agentName(codex))
    }
    if (block != null) return blockedHint(hub, s, block)
    return stringResource(if (s.ended) Str.prompt_hint_ended else Str.prompt_hint)
}

// ─── Other words ────────────────────────────────────────────────────────────

/** A permission mode in plain words; a mode this app doesn't know, as given. */
@Composable
internal fun modeWords(mode: String): String {
    val key = when (mode) {
        "default" -> Str.mode_label_default
        "acceptEdits" -> Str.mode_label_accept
        "plan" -> Str.mode_label_plan
        "auto" -> Str.mode_label_auto
        "bypassPermissions" -> Str.mode_label_bypass
        "dontAsk" -> Str.mode_label_dont_ask
        "read-only" -> Str.cx_mode_label_read_only
        "workspace-write" -> Str.cx_mode_label_can_edit
        else -> return mode
    }
    return stringResource(key)
}

/** For TalkBack, after another sentence: " 2 queued." with prompts waiting, else nothing. */
@Composable
internal fun stripMore(s: Chat): String =
    if (s.waitingCount > 0) " " + wordsNow().getString(Str.queued, s.waitingCount) + "." else ""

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
        seconds < 45 -> stringResource(Str.ago_now)
        seconds < SECONDS_AN_HOUR -> stringResource(Str.ago_minutes, maxOf(1L, seconds / SECONDS_A_MINUTE))
        seconds < SECONDS_A_DAY -> stringResource(Str.ago_hours, seconds / SECONDS_AN_HOUR)
        else -> stringResource(Str.ago_days, seconds / SECONDS_A_DAY)
    }
}

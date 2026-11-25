package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Problem
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.ProviderStatus
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

// ─── The link and what can be changed ───────────────────────────────────────

/** Whether the computer is away: not linked yet, or not now (what's on screen may be stale). */
internal fun macAway(hub: Hub): Boolean = when (hub.link.state) {
    LinkState.Connected, LinkState.Unpaired -> false
    else -> true
}

/**
 * The link's state in a word. While [state] is Offline because the server and the app speak different protocols
 * ([problem]), the word says which side to update instead; [problem] is ignored otherwise.
 */
@Composable
internal fun linkWord(state: LinkState, problem: Problem? = null): String = stringResource(
    when (state) {
        LinkState.Connecting -> Str.link_connecting
        LinkState.Reconnecting -> Str.link_reconnecting
        LinkState.Unpaired -> Str.link_unpaired
        LinkState.Offline -> when (problem) {
            Problem.ServerOutdated -> Str.gap_server_title
            Problem.AppOutdated -> Str.gap_app_title
            else -> Str.link_offline
        }
        else -> Str.link_offline
    },
)

/** The server's word (`Session.origin`) for a session this app started on the computer. */
private const val FROM_THE_APP = "this_app"

private val Session.ended: Boolean get() = phase == Phase.Ended

/** Whether the app can change [s]: Codex's, with a shared terminal, or started from the app; never once ended. */
internal fun canChange(s: Session): Boolean =
    !s.ended && (s.codex || s.term != null || s.origin == FROM_THE_APP)

/** Whether [s] is a `claude agents` background job whose mode, effort and model change through the job. */
internal fun jobModeChangeable(s: Session): Boolean = !s.ended && s.agentJob != null

internal fun canChangeMode(s: Session): Boolean = canChange(s) || jobModeChangeable(s)

internal fun canChangeModel(s: Session): Boolean = canChangeMode(s)

// ─── The state's word ───────────────────────────────────────────────────────

@Composable
internal fun phaseLabel(s: Session): String = stringResource(
    when (s.phase) {
        Phase.Starting -> Str.state_starting
        Phase.Error -> Str.state_error
        Phase.Ended -> Str.state_ended
        else -> when (s.state) {
            SessionState.Working -> Str.state_working
            SessionState.NeedsYou -> Str.state_needs_you
            SessionState.Idle -> Str.state_idle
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
internal fun activeBlock(hub: Hub, s: Session): Blocked? {
    val blocked = s.blocked
    // Read in composition, so a change of either is followed.
    val account = hub.account
    val providers = hub.providers
    var lookedAt by remember(blocked) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(blocked) {
        val reset = blocked?.resetsAt ?: return@LaunchedEffect
        val wait = reset - System.currentTimeMillis()
        if (wait <= 0) return@LaunchedEffect
        delay(wait + LOOK_AGAIN_AFTER_RESET_MS)
        // The wake-up is meant for half a second after the reset: never look at a time before it, should the
        // delay's clock and the wall clock disagree.
        lookedAt = maxOf(System.currentTimeMillis(), reset + LOOK_AGAIN_AFTER_RESET_MS)
    }
    if (blocked == null) return null
    return s.activeBlock(account, providers, lookedAt)
}

/** The status line's word for [b]; [provider] is the health of the session's provider, for a provider's block. */
@Composable
internal fun blockLabel(b: Blocked, provider: ProviderStatus? = null): String = stringResource(
    when (b.kind) {
        Blocked.LOGGED_OUT -> Str.state_signed_out
        Blocked.NO_SUBSCRIPTION -> Str.state_no_plan
        Blocked.ON_HOLD -> Str.state_on_hold
        Blocked.NO_CREDIT -> Str.state_no_credit
        Blocked.PROVIDER -> when (provider?.state) {
            ProviderStatus.NO_CREDIT -> Str.state_out_of_credits
            ProviderStatus.BAD_KEY -> Str.state_key_refused
            ProviderStatus.LIMITED -> Str.state_rate_limited
            ProviderStatus.DOWN -> Str.state_not_answering
            else -> Str.state_paused
        }
        else -> if (b.unavailable()) Str.state_unavailable else Str.state_paused
    },
)

private val finalLimitWord = Regex("""\s*\blimit$""", RegexOption.IGNORE_CASE)

/** The name of the limit [b] waits out, without its final word "limit": "Opus limit" → "Opus". */
@Composable
internal fun restingModel(hub: Hub, b: Blocked): String =
    AccountWords.label(wordsNow(), b, hub.account).replace(finalLimitWord, "")

/** A model this plan can't use, rather than a limit to wait out. */
internal fun Blocked.unavailable(): Boolean = kind == Blocked.MODEL && resetsAt == null && autoResumeAt == null

/** The everyday model to switch to while [b] holds: "opus" when the held one is Sonnet, else "sonnet". */
@Composable
internal fun otherModel(hub: Hub, b: Blocked): String {
    val about = if (b.unavailable()) b.text else restingModel(hub, b)
    val sonnetHeld = about.contains("sonnet", ignoreCase = true) && !about.contains("opus", ignoreCase = true)
    return if (sonnetHeld) "opus" else "sonnet"
}

/** The message box's hint while [b] stops Claude replying in [s]. */
@Composable
internal fun blockedHint(hub: Hub, s: Session, b: Blocked): String {
    val reset = b.resetsAt
    return when (b.kind) {
        Blocked.LIMIT ->
            if (reset != null) stringResource(Str.hint_blocked_until, clock(reset))
            else stringResource(Str.hint_blocked_limit)
        Blocked.MODEL ->
            if (reset != null) stringResource(Str.hint_blocked_model, restingModel(hub, b), clock(reset))
            else stringResource(Str.hint_blocked_model_any)
        Blocked.LOGGED_OUT -> stringResource(Str.hint_blocked_sign_in)
        Blocked.SIGNED_IN -> stringResource(Str.prompt_hint)
        Blocked.NO_SUBSCRIPTION -> stringResource(Str.hint_blocked_plan)
        Blocked.ON_HOLD -> stringResource(Str.hint_blocked_hold)
        Blocked.NO_CREDIT -> stringResource(Str.hint_blocked_credits)
        else -> {
            val name = hub.providers.firstOrNull { it.id == s.providerId }?.name ?: s.model
            stringResource(Str.hint_blocked_provider, name)
        }
    }
}

@Composable
private fun clock(at: Long): String = AccountWords.clock(wordsNow(), at)

/** What the empty message box says for [s], with [block] what stops replies there (or null). */
@Composable
internal fun chatBoxHint(hub: Hub, s: Session, block: Blocked?): String {
    if (hub.link.state != LinkState.Connected) return stringResource(Str.hint_mac_away_queue)
    val next = s.switchedTo
    if (next != null) {
        val codex = hub.session(next)?.codex ?: !s.codex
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
internal fun stripMore(s: Session): String =
    if (s.queued > 0) " " + wordsNow().getString(Str.queued, s.queued) + "." else ""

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

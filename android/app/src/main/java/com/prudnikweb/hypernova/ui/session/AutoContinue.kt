package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.BackendText
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.data.PickUp
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.browseTo
import com.prudnikweb.hypernova.ui.home.proceedLabel
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings

internal fun HoldUp.takenByLimitCard(): Boolean = cause == HoldUp.BACKEND || pickUp?.due == true

// ─── One kind of call at a time ─────────────────────────────────────────────

/** Runs one kind of server call on a long-lived scope, refusing a second while the first is out. */
private class Chore {
    var inFlight by mutableStateOf(false)
        private set

    fun <T> launchOnce(scope: CoroutineScope, call: suspend () -> Result<T>, done: (T) -> Unit, failed: (Throwable) -> Unit) {
        if (inFlight) return
        inFlight = true
        scope.launch {
            val outcome = try {
                call()
            } catch (e: CancellationException) {
                inFlight = false
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            inFlight = false
            outcome.fold(done, failed)
        }
    }
}

private val GAP = 8.dp
private val TIGHT = 4.dp

// ─── CarryOnLine ────────────────────────────────────────────────────────────

private fun sayWhy(because: String?): Int? = when (because) {
    "way_off" -> R.string.pickup_reason_far
    "again_said" -> R.string.pickup_reason_repeated
    "preference" -> R.string.pickup_reason_setting
    "quit" -> R.string.pickup_reason_exited
    else -> null
}

@Composable
private fun TimeLine(text: String, terminal: Boolean, tone: Color) {
    val shown = if (terminal) stringResource(R.string.pickup_in_tty, text) else text
    Prose(shown, Modifier.fillMaxWidth(), style = Lettering.codeSmall, color = tone)
}

@Composable
internal fun CarryOnLine(hub: Station, s: Chat, r: PickUp, amber: Boolean, resetsAt: Long?, onMoved: (String) -> Unit = {}) {
    if (!r.scheduled && !r.inactive) return
    val strings = LocalContext.current.strings
    val scope = LocalLifeScope.current
    val flash = LocalFlash.current
    val moved by rememberUpdatedState(onMoved)
    val switching = remember(s.ref, r.condition) { Chore() }
    val resuming = remember(s.ref, r.condition) { Chore() }
    val failedWord = stringResource(R.string.pickup_broke)
    val complain: (Throwable) -> Unit = { e -> flash(e.message?.takeIf { it.isNotBlank() } ?: failedWord) }
    val now = System.currentTimeMillis()
    val watching = r.claudeDoesIt && !r.canAbort && !r.canSchedule
    val tone = if (amber) Hue.caution else Hue.highlightDim
    val ref = s.ref

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TIGHT)) {
        if (r.scheduled) {
            val at = r.moment?.takeIf { it > now }
            val line = if (at != null) {
                stringResource(R.string.pickup_brings_on, IdentityText.atTimeText(strings, at, now))
            } else {
                stringResource(R.string.pickup_brings_on_soon)
            }
            TimeLine(line, watching, tone)
            if (!watching) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                    if (r.canAbort) {
                        Button(
                            text = stringResource(if (switching.inFlight) R.string.pickup_turning_off else R.string.pickup_dont),
                            onClick = { switching.launchOnce(scope, { hub.keepGoing(ref, false) }, {}, complain) },
                            modifier = Modifier.weight(1f, fill = false),
                            kind = ButtonKind.Quiet,
                        )
                    }
                    Button(
                        text = stringResource(if (resuming.inFlight) R.string.pickup_proceeding else R.string.pickup_proceed_now),
                        onClick = { resuming.launchOnce(scope, { hub.goOnAfterCap(ref) }, { id -> moved(id) }, complain) },
                        modifier = Modifier.weight(1f, fill = false),
                        glyph = Mark.Run,
                    )
                }
            }
        } else {
            // A moment from the server wins even once it has passed; resetsAt only stands in for a missing one.
            val back = (r.moment ?: resetsAt)?.takeIf { it > now }
            val backText = back?.let { IdentityText.atTimeText(strings, it, now) }
            if (backText != null) TimeLine(stringResource(R.string.pickup_return, backText), watching, tone)
            sayWhy(r.because)?.let { Prose(stringResource(it), Modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.textDim) }
            if (r.canSchedule) {
                val label = when {
                    switching.inFlight -> stringResource(R.string.pickup_turning_on)
                    backText != null -> stringResource(R.string.pickup_arm, backText)
                    else -> stringResource(R.string.pickup_arm_bare)
                }
                Button(
                    text = label,
                    onClick = { switching.launchOnce(scope, { hub.keepGoing(ref, true) }, {}, complain) },
                    glyph = Mark.Refresh,
                )
            }
        }
    }
}

// ─── CapCard ────────────────────────────────────────────────────────────────

private const val TOPUP_URL = "https://openrouter.ai/settings/credits"
private val WHOLE_402 = Regex("""\b402\b""")

private enum class Onward { GoOn, TopUp, Keys, Shift }

/** One button on the card; [word] is its words' id (unused for [Onward.Shift], which names the other provider). */
private data class Way(val doing: Onward, val kind: ButtonKind, val glyph: Mark?, val word: Int)

/** Everything the card shows, worked out from the session, its stop and the server's providers. */
private data class CapFacts(
    val name: String,
    val provider: BackendInfo?,
    val state: BackendStatus?,
    val ready: Boolean,
    val needsYou: Boolean,
    val creditBack: Boolean,
    val balance: String?,
    val carryOn: Boolean,
    val ways: List<Way>,
)

private fun capFactsOf(hub: Station, s: Chat, b: HoldUp, other: BackendInfo?, strings: Strings): CapFacts {
    val provider = s.backendRef?.let { ref -> hub.backends.firstOrNull { it.ref == ref } }
    val backend = b.cause == HoldUp.BACKEND
    val state = if (backend) provider?.standing else null
    val pick = b.pickUp
    val ready = pick?.due == true
    val needsYou = !ready && (BackendText.yourMove(state) || (state == null && pick == null))
    val creditBack = ready && backend && (WHOLE_402.containsMatchIn(b.content) || b.content.contains("credit", ignoreCase = true))
    val balance = provider?.let { BackendText.creditText(strings, it.credit, it.standing) }
    val carryOn = pick != null && (pick.scheduled || pick.inactive) && pick.because != "no_refill"

    val ways = buildList {
        when {
            ready -> add(Way(Onward.GoOn, ButtonKind.Main, Mark.Run, R.string.pickup_proceed))
            state?.condition == BackendStatus.CREDIT_OUT -> {
                if (provider?.category == "openrouter") add(Way(Onward.TopUp, ButtonKind.Outline, Mark.World, R.string.backend_put_funds))
                add(Way(Onward.GoOn, ButtonKind.Quiet, null, R.string.redo_attempt))
            }
            state?.condition == BackendStatus.KEY_REFUSED -> add(Way(Onward.Keys, ButtonKind.Outline, null, R.string.backend_repair_secret))
            (state?.condition == BackendStatus.UNREACHABLE_NOW || state?.condition == BackendStatus.CAPPED) &&
                (pick == null || pick.because == "no_refill") ->
                add(Way(Onward.GoOn, ButtonKind.Outline, Mark.Refresh, R.string.redo_attempt))
        }
        if (!ready && other != null) add(Way(Onward.Shift, if (needsYou) ButtonKind.Main else ButtonKind.Outline, null, 0))
    }
    return CapFacts(provider?.name ?: s.llm, provider, state, ready, needsYou, creditBack, balance, carryOn, ways)
}

@Composable
private fun capTitle(f: CapFacts, b: HoldUp, strings: Strings): String {
    val because = b.pickUp?.because
    return when {
        f.ready && b.cause == HoldUp.BACKEND && f.creditBack -> stringResource(R.string.backend_funds_return_heading, f.name)
        f.ready && b.cause == HoldUp.BACKEND -> stringResource(R.string.backend_return_heading, f.name)
        f.ready && b.cause == HoldUp.SIGNED_IN && because != "discarded" -> stringResource(R.string.resume_ready_login)
        f.ready && because == "suspended" -> stringResource(R.string.pickup_primed_slept)
        f.ready && because == "discarded" -> stringResource(R.string.pickup_primed_lost)
        f.ready -> stringResource(R.string.pickup_primed_cap)
        else -> BackendText.heading(strings, f.name, f.state)
    }
}

@Composable
private fun capLine(f: CapFacts, b: HoldUp, strings: Strings): String? {
    if (f.ready) {
        if (b.cause == HoldUp.BACKEND && f.balance != null) return f.balance
        val since = b.pickUp?.moment ?: return null
        return stringResource(R.string.pickup_primed_note, IdentityText.timeText(strings, since))
    }
    if (f.carryOn) return null
    return when (f.state?.condition) {
        BackendStatus.CREDIT_OUT -> f.balance ?: f.state.content.takeIf { it.isNotBlank() }
        BackendStatus.KEY_REFUSED -> stringResource(R.string.backend_secret_note)
        BackendStatus.UNREACHABLE_NOW -> stringResource(R.string.backend_unresponsive_note)
        BackendStatus.CAPPED -> stringResource(R.string.backend_no_reset)
        else -> b.content.takeIf { it.isNotBlank() }
    }
}

@Composable
internal fun CapCard(hub: Station, s: Chat, b: HoldUp, other: BackendInfo?, onMoved: (String) -> Unit) {
    val context = LocalContext.current
    val strings = context.strings
    val scope = LocalLifeScope.current
    val flash = LocalFlash.current
    val launcher = LocalLauncher.current
    val moved by rememberUpdatedState(onMoved)
    val chore = remember(s.ref) { Chore() }
    val f = capFactsOf(hub, s, b, other, strings)
    val ref = s.ref
    val tone = if (f.needsYou) Hue.caution else Hue.highlightDim

    val handOn: (String) -> Unit = { id -> moved(id) }
    val complain: (Throwable) -> Unit = { e -> flash(e.message ?: "") }

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = if (f.needsYou) Hue.caution else Hue.highlight) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GAP)) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TIGHT)) {
                    Prose(capTitle(f, b, strings), Modifier.fillMaxWidth(), style = Lettering.headline, color = Hue.text)
                    capLine(f, b, strings)?.let { Prose(it, Modifier.fillMaxWidth(), style = Lettering.codeSmall, color = tone) }
                }
                val pick = b.pickUp
                if (!f.ready && f.carryOn && pick != null) {
                    CarryOnLine(hub, s, pick, f.needsYou, f.state?.refillTime ?: b.refillTime, onMoved)
                }
                if (f.ways.isNotEmpty()) {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(GAP),
                        verticalArrangement = Arrangement.spacedBy(TIGHT),
                    ) {
                        for (way in f.ways) {
                            val text = if (way.doing == Onward.Shift && other != null) proceedLabel(other) else stringResource(way.word)
                            Button(
                                text = text,
                                onClick = {
                                    when (way.doing) {
                                        Onward.GoOn -> chore.launchOnce(scope, { hub.goOnAfterCap(ref) }, handOn, complain)
                                        Onward.Shift -> other?.let { o -> chore.launchOnce(scope, { hub.moveBackend(ref, o.ref) }, handOn, complain) }
                                        Onward.TopUp -> browseTo(context, TOPUP_URL)
                                        Onward.Keys -> launcher.providers()
                                    }
                                },
                                kind = way.kind,
                                glyph = way.glyph,
                            )
                        }
                    }
                }
            }
        }
    }
}

package io.github.ljmerza.nebrio.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import io.github.ljmerza.nebrio.ui.home.CodexLlmSheet
import io.github.ljmerza.nebrio.ui.home.LlmPicker
import io.github.ljmerza.nebrio.ui.home.codexLlmName
import io.github.ljmerza.nebrio.data.BackendInfo
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.CodexLlm
import io.github.ljmerza.nebrio.ui.components.SheetButton
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.data.LlmCatalog
import io.github.ljmerza.nebrio.data.LlmChange
import io.github.ljmerza.nebrio.data.LlmList
import io.github.ljmerza.nebrio.data.LlmNames
import io.github.ljmerza.nebrio.ui.components.LlmChip
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.data.PaidLlm
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.ui.components.PopupDialog
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.data.SwitchAsked
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow

// ─── The session sheet's model line ─────────────────────────────────────────

@Composable
internal fun LlmLine(model: String, onClick: () -> Unit) {
    val chip = LlmNames.short(model)
    val said = stringResource(Str.facts_llm_spoken, chip)
    ListRow(
        title = consoleCase(stringResource(Str.llm)),
        modifier = Modifier.semantics { contentDescription = said },
        onClick = onClick,
        onClickLabel = stringResource(Str.llm_alter),
        trailing = { LlmChip(chip) },
    )
}

// ─── A question about a switch ──────────────────────────────────────────────

@Composable
internal fun ChangeAskedPart(asked: Pair<String?, List<String>>?, going: String?, refused: String?, onSwitch: () -> Unit, onKeep: () -> Unit) {
    when {
        asked != null -> Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val title = asked.first
            if (!title.isNullOrBlank()) Prose(title, style = Lettering.main, color = Hue.caution)
            for (p in asked.second) Prose(p, style = Lettering.fine, color = Hue.textMuted)
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(stringResource(Str.model_switch_ok), onSwitch, kind = ButtonKind.Main)
                Button(stringResource(Str.model_switch_keep), onKeep, kind = ButtonKind.Outline)
            }
        }
        going != null -> Prose(stringResource(Str.model_switching, going), Modifier.padding(vertical = 4.dp), style = Lettering.fine, color = Hue.textDim)
        refused != null -> Prose(refused, Modifier.padding(vertical = 4.dp), style = Lettering.fine, color = Hue.alarm)
    }
}

// ─── The switch's state, one place for the whole app ────────────────────────

/** A model a session is being switched to: what is sent, what the owner reads, whether it costs money. */
private class SwitchAim(val model: String?, val name: String, val paid: Boolean)

/**
 * Where one session's switch is. [payAsked]: "This costs money" is open; [waiting]: to be sent by the session's host;
 * [sent]: on its way to the server; [asked]: Claude Code's question; [going], [refused]: what the picker says;
 * [closeAsked]: the switch is done and the open picker should close. [attempt] tells an answer apart from a later one's.
 */
private data class SwitchNow(
    val aim: SwitchAim? = null,
    val payAgreed: Boolean = false,
    val switchAgreed: Boolean = false,
    val payAsked: Boolean = false,
    val waiting: Boolean = false,
    val sent: Boolean = false,
    val attempt: Long = 0L,
    val asked: Pair<String?, List<String>>? = null,
    val going: String? = null,
    val refused: String? = null,
    val closeAsked: Boolean = false,
) {
    val idle: Boolean
        get() = !payAsked && !waiting && !sent && asked == null && going == null && refused == null && !closeAsked
    val saying: Boolean get() = asked != null || going != null || refused != null
}

private val SWITCH_IDLE = SwitchNow()

/** Every session's switch, by session id. Read and written on the main thread only. */
private object SwitchLedger {
    private val bySession = mutableStateMapOf<String, SwitchNow>()
    private val openPickers = HashMap<String, Int>()
    private var attempts = 0L

    fun of(id: String): SwitchNow = bySession[id] ?: SWITCH_IDLE

    private fun change(id: String, f: (SwitchNow) -> SwitchNow) {
        val next = f(of(id))
        if (next.idle) bySession.remove(id) else bySession[id] = next
    }

    private fun nextAttempt(): Long = ++attempts

    fun pickerShown(id: String, by: Int) {
        val n = (openPickers[id] ?: 0) + by
        if (n <= 0) openPickers.remove(id) else openPickers[id] = n
    }

    fun pickerOpen(id: String): Boolean = (openPickers[id] ?: 0) > 0

    /** The picker closed, or a new switch began: it says nothing about the switch any more. */
    fun clearSaying(id: String) = change(id) { it.copy(asked = null, going = null, refused = null, closeAsked = false) }

    /** A switch is asked for: a paid one asks "This costs money" first, any other waits to be sent. */
    fun ask(id: String, aim: SwitchAim) = change(id) {
        SwitchNow(
            aim = aim,
            payAsked = aim.paid,
            waiting = !aim.paid,
            going = if (aim.paid) null else aim.name,
            attempt = nextAttempt(),
        )
    }

    fun agreeToPay(id: String) = change(id) { s ->
        if (s.aim == null || !s.payAsked) s
        else s.copy(payAsked = false, payAgreed = true, waiting = true, sent = false, going = s.aim.name, refused = null, attempt = nextAttempt())
    }

    fun cancelPay(id: String) = change(id) { it.copy(payAsked = false, aim = if (it.sent || it.waiting) it.aim else null) }

    fun agreeToSwitch(id: String) = change(id) { s ->
        if (s.aim == null || s.asked == null) s
        else s.copy(asked = null, switchAgreed = true, waiting = true, sent = false, going = s.aim.name, refused = null, attempt = nextAttempt())
    }

    fun keep(id: String) = change(id) { it.copy(asked = null) }

    fun closeHandled(id: String) = change(id) { it.copy(closeAsked = false) }

    /** Sends the waiting switch, once, in [scope] so that leaving the screen doesn't stop it. */
    fun send(id: String, attempt: Long, hub: Station, scope: CoroutineScope, toast: (String) -> Unit, words: Strings) {
        val s = of(id)
        val aim = s.aim
        if (!s.waiting || s.attempt != attempt || aim == null) return
        change(id) { it.copy(waiting = false, sent = true) }
        scope.launch {
            val answer = try {
                hub.changeLlm(id, aim.model, confirmPaid = s.payAgreed, confirmSwitch = s.switchAgreed)
            } catch (e: CancellationException) {
                change(id) { if (it.attempt == attempt) it.copy(sent = false, going = null) else it }
                throw e
            }
            answered(id, attempt, aim, s.payAgreed, s.switchAgreed, answer, toast, words)
        }
    }

    private fun answered(
        id: String,
        attempt: Long,
        aim: SwitchAim,
        payAgreed: Boolean,
        switchAgreed: Boolean,
        answer: Result<LlmChange>,
        toast: (String) -> Unit,
        words: Strings,
    ) {
        // A later switch was asked for meanwhile: this answer is about one the owner moved on from.
        if (of(id).attempt != attempt) return
        val failure = answer.exceptionOrNull()
        when {
            failure == null -> {
                if (answer.getOrNull()?.fromNextRound == true) toast(words.getString(Str.llm_following_round, aim.name))
                val open = pickerOpen(id)
                change(id) { it.copy(going = null, closeAsked = open, sent = false) }
            }
            failure is PaidLlm && !payAgreed -> change(id) { it.copy(going = null, payAsked = true, sent = false) }
            failure is SwitchAsked && !switchAgreed ->
                change(id) { it.copy(going = null, asked = failure.title to failure.warning, sent = false) }
            pickerOpen(id) -> change(id) { it.copy(going = null, refused = failure.message ?: "", sent = false) }
            else -> {
                change(id) { it.copy(going = null) }
                toast(failure.message ?: "")
                change(id) { it.copy(sent = false) }
            }
        }
    }
}

internal fun modelSwitchWaits(sessionId: String): Boolean {
    val s = SwitchLedger.of(sessionId)
    return s.payAsked || s.waiting || s.sent || s.asked != null
}

// ─── The host ───────────────────────────────────────────────────────────────

@Composable
internal fun ModelPickerHost(hub: Station, s: Chat, open: Boolean, onDismiss: () -> Unit, under: MenuAnchor? = null) {
    val state = SwitchLedger.of(s.ref)
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
    val words = wordsNow()

    if (state.waiting) {
        val attempt = state.attempt
        LaunchedEffect(s.ref, attempt) { SwitchLedger.send(s.ref, attempt, hub, scope, toast, words) }
    }

    val close: () -> Unit = {
        SwitchLedger.clearSaying(s.ref)
        onDismiss()
    }
    val stand = remember(s.ref) { PickerStand() }
    if ((open || state.asked != null) && canChangeModel(s)) {
        // Taken once as the picker comes up, so a later anchor doesn't move it while it is there.
        val place = remember(stand) { stand.comeUp(open, under) }
        if (s.codex) ChatCodexPicker(hub, s, place, close)
        else {
            val provider = hub.backends.firstOrNull { it.ref == (s.backendRef ?: SUBSCRIPTION_ID) }
                ?: hub.backends.firstOrNull { it.shipped }
            if (provider != null) ChatLlmPicker(hub, s, provider, state, place, close)
        }
    }

    val aim = state.aim
    if (state.payAsked && aim != null) {
        val providerName = hub.backends.firstOrNull { it.ref == s.backendRef }?.name ?: s.backendRef ?: ""
        PopupDialog(
            onDismiss = { SwitchLedger.cancelPay(s.ref) },
            title = stringResource(Str.llm_billed_q),
            primary = SheetButton(stringResource(Str.llm_billed_ok), { SwitchLedger.agreeToPay(s.ref) }, CapsuleKind.Main),
            eyebrow = aim.name,
            line = stringResource(Str.llm_billed_detail, providerName),
            secondary = SheetButton(stringResource(Str.abort), { SwitchLedger.cancelPay(s.ref) }),
            tint = Hue.caution,
        )
    }
}

/** The subscription's provider id: a session without one runs on it. */
private const val SUBSCRIPTION_ID = "anthropic"

/** Where a session's picker last stood: one that comes back up by itself, with Claude Code's question, stands there again. */
private class PickerStand {
    private var stood = false
    private var place: MenuAnchor? = null

    /** The place of a picker coming up now: [under] when the owner [opened] it (or it never stood), else its last one. */
    fun comeUp(opened: Boolean, under: MenuAnchor?): MenuAnchor? {
        if (opened || !stood) place = under
        stood = true
        return place
    }
}

/**
 * A Codex session's model and effort, standing at [under]: what [CodexLlmPicker] does, which has no place to give its
 * sheet. Keep the two alike.
 */
@Composable
private fun ChatCodexPicker(hub: Station, s: Chat, under: MenuAnchor?, close: () -> Unit) {
    var models by remember { mutableStateOf<List<CodexLlm>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        hub.codexLlms().fold(
            onSuccess = { models = it },
            onFailure = { note = it.message; models = emptyList() },
        )
    }
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
    val words = wordsNow()
    // A session whose model isn't known yet runs Codex's default.
    val running = s.llm.ifEmpty { null }
    CodexLlmSheet(
        models = models,
        note = note,
        model = running,
        effort = null,
        withEffort = true,
        onDone = { model, effort ->
            close()
            if (model != running || effort != null) {
                val list = models
                scope.launch {
                    hub.changeCodexLlm(s.ref, model, effort).fold(
                        onSuccess = { answer ->
                            if (answer.fromNextRound) {
                                val name = codexLlmName(list, model, words.getString(Str.llm_caption_standard))
                                toast(words.getString(Str.llm_following_round, name))
                            }
                        },
                        onFailure = { toast(it.message ?: "") },
                    )
                }
            }
        },
        under = under,
        onDismiss = close,
    )
}

/** The running session's own provider's models, with what is being said about its switch over them. */
@Composable
private fun ChatLlmPicker(hub: Station, s: Chat, provider: BackendInfo, state: SwitchNow, under: MenuAnchor?, close: () -> Unit) {
    var lists by remember { mutableStateOf<List<LlmList>?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        hub.llms().onSuccess { lists = it }
        loading = false
    }
    val now = remember { System.currentTimeMillis() }
    val options = LlmCatalog.forBackend(provider, lists)
    val running = LlmCatalog.inUse(options, s.llm)

    DisposableEffect(s.ref) {
        SwitchLedger.pickerShown(s.ref, 1)
        onDispose { SwitchLedger.pickerShown(s.ref, -1) }
    }
    if (state.closeAsked) {
        LaunchedEffect(state.attempt) {
            SwitchLedger.closeHandled(s.ref)
            close()
        }
    }

    val top: (@Composable () -> Unit)? = if (state.saying) {
        {
            ChangeAskedPart(
                asked = state.asked,
                going = state.going,
                refused = state.refused,
                onSwitch = { SwitchLedger.agreeToSwitch(s.ref) },
                onKeep = {
                    SwitchLedger.keep(s.ref)
                    close()
                },
            )
        }
    } else null

    LlmPicker(
        providers = listOf(provider),
        lists = lists,
        loading = loading,
        providerId = provider.ref,
        model = running?.setTo ?: NOTHING_PICKED,
        weeks = hub.allowance.perLlm,
        now = now,
        providerTrail = { null },
        onPick = { _, value ->
            val option = LlmCatalog.byValue(options, value)
            val paid = option != null && LlmCatalog.costsMoney(provider, option)
            if (option == null || option == running || paid) close()
            if (option != null && option != running) {
                SwitchLedger.clearSaying(s.ref)
                SwitchLedger.ask(s.ref, SwitchAim(option.setTo ?: option.llm, option.name, paid))
            }
        },
        onDismiss = close,
        top = top,
        under = under,
    )
}

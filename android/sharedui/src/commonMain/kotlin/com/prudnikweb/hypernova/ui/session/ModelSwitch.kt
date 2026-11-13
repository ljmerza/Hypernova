package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.wordsNow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.PillKind
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.launch

/* The session's model: its line in the sheet, the picker, and the switch with its question, on both systems. */

/**
 * The session sheet's Model part: the model the session runs, as its chip, and a way to another
 * one (the picker below). TalkBack hears "Model: Opus 5.5" and the action.
 */
@Composable
internal fun ModelLine(model: String, onClick: () -> Unit) {
    val res = wordsNow()
    val name = com.prudnikweb.hypernova.data.ModelNames.chip(model)
    val said = res.getString(Str.meta_model_said, name)
    // The kit's row, as the sheet's other ways somewhere: the part's name, the model's chip and a chevron at its end.
    ListRow(
        consoleCase(stringResource(Str.model)),
        Modifier.semantics { contentDescription = said },
        onClick = onClick, onClickLabel = stringResource(Str.model_change),
        trailing = { com.prudnikweb.hypernova.ui.components.ModelChip(name) },
    )
}

/**
 * The Start sheet's model picker for a running session: only its own provider's models (moving
 * to another provider is the limit card's "carry on elsewhere"), the one it runs marked. A pick
 * switches it ([Hub.setModel]); on a provider that bills it, after the owner's yes ("This costs
 * money"). It stays open for the Mac's answer: where Claude Code asked "Switch model?", its own
 * words over the list with Switch and Keep ([SwitchAskedPart]); a refusal, said there in place.
 */
@Composable
private fun SessionModelPicker(hub: Hub, s: Session, onDismiss: () -> Unit) {
    val provider = hub.providers.firstOrNull { it.id == (s.providerId ?: "anthropic") } ?: hub.providers.firstOrNull { it.builtIn } ?: return
    var lists by remember { mutableStateOf<List<com.prudnikweb.hypernova.data.ModelList>?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(hub) {
        hub.models().onSuccess { lists = it }
        loading = false
    }
    val options = remember(provider, lists) { com.prudnikweb.hypernova.data.ModelCatalog.of(provider, lists) }
    val current = com.prudnikweb.hypernova.data.ModelCatalog.current(options, s.model)
    val opened = remember { System.currentTimeMillis() }
    com.prudnikweb.hypernova.ui.home.ModelPicker(
        listOf(provider), lists, loading, provider.id,
        // None of the list runs it (a model it was started on elsewhere): nothing is marked.
        model = if (current != null) current.value else NONE_MARKED,
        weeks = hub.usage.models, now = opened,
        providerTrail = { null },
        onPick = { _, value ->
            val o = com.prudnikweb.hypernova.data.ModelCatalog.find(options, value)
            val paid = o != null && com.prudnikweb.hypernova.data.ModelCatalog.paid(provider, o)
            // A paid one asks first, in its own card; any other stays here for the Mac's answer.
            if (o == null || o == current || paid) onDismiss()
            if (o != null && o != current) ModelSwitching.ask(s.id, o.value ?: o.model, o.name, paid = paid)
        },
        onDismiss = onDismiss,
        top = if (ModelSwitching.says(s.id)) ({ SwitchAskedPart(s.id, onKeep = onDismiss) }) else null,
    )
}

/**
 * What the model picker says over its list about session [sessionId]'s switch ([ChangeAskedPart]): Claude Code's
 * "Switch model?", with Keep closing the picker ([onKeep]).
 */
@Composable
private fun SwitchAskedPart(sessionId: String, onKeep: () -> Unit) {
    val asked = ModelSwitching.confirming?.takeIf { it.go.t.first == sessionId }
    ChangeAskedPart(
        asked?.let { it.title to it.warning },
        going = ModelSwitching.going?.takeIf { it.first == sessionId }?.third,
        refused = ModelSwitching.refused?.takeIf { it.first == sessionId }?.second,
        onSwitch = { ModelSwitching.confirm() },
        onKeep = { ModelSwitching.done(); onKeep() },
    )
}

/**
 * What a picker says over its list about a change it waits on, the model's and the effort's alike (EffortPart.kt):
 * Claude Code's question about it ([asked]: its title and warning, a paragraph each) in its own words, wrapped whatever
 * the text size, with Switch (the same change, confirmed, [onSwitch]) and Keep (nothing more, [onKeep]); else the
 * change on its way, to [going]; else why it was [refused].
 */
@Composable
internal fun ChangeAskedPart(asked: Pair<String?, List<String>>?, going: String?, refused: String?, onSwitch: () -> Unit, onKeep: () -> Unit) {
    when {
        asked != null -> androidx.compose.foundation.layout.Column(Modifier.padding(start = 4.dp, end = 4.dp)) {
            asked.first?.let { HText(it, style = Type.body, color = HN.amber) }
            for (p in asked.second) {
                Spacer(Modifier.height(6.dp))
                HText(p, style = Type.small, color = HN.inkMuted)
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.prudnikweb.hypernova.ui.components.Pill(stringResource(Str.model_switch_ok), onSwitch, kind = PillKind.Primary)
                Spacer(Modifier.width(10.dp))
                com.prudnikweb.hypernova.ui.components.Pill(stringResource(Str.model_switch_keep), onKeep, kind = PillKind.Ghost)
            }
        }
        going != null -> HText(stringResource(Str.model_switching, going), style = Type.small, color = HN.inkDim, modifier = Modifier.padding(start = 4.dp))
        refused != null -> HText(refused, style = Type.small, color = HN.danger, modifier = Modifier.padding(start = 4.dp))
    }
}

/** A switch to run: session, model (null: the default) and its name, and what the owner has agreed to. */
private data class SwitchGo(val t: Triple<String, String?, String>, val paid: Boolean = false, val confirm: Boolean = false)

/** Claude Code asked "Switch model?" about [go]: its own [title] and [warning], for the picker. */
private class SwitchConfirm(val go: SwitchGo, val title: String?, val warning: List<String>)

/**
 * A model switch on its way, the "This costs money" question it may need first, and Claude Code's own question about
 * it. Kept outside the picker so a paid one's question and the switch outlive it.
 */
private object ModelSwitching {
    /** The switch waiting for the owner's yes: session, model (null: the default), its name. */
    var asking by mutableStateOf<Triple<String, String?, String>?>(null)
    var pending by mutableStateOf<SwitchGo?>(null)
    /** The switch the open picker waits on: it says so, and closes once it's done. */
    var going by mutableStateOf<Triple<String, String?, String>?>(null)
    /** Claude Code asked first: the picker shows its words (opening again for a paid switch's), Switch and Keep. */
    var confirming by mutableStateOf<SwitchConfirm?>(null)
    /** A switch refused while the picker waited on it: session and why, said there. */
    var refused by mutableStateOf<Pair<String, String>?>(null)
    /** The switch sent and not answered yet, whether or not a picker waits on it. */
    var sent by mutableStateOf<Triple<String, String?, String>?>(null)

    /**
     * Something of session [sessionId]'s switch isn't over: its "This costs money" question, a switch to send or sent, or
     * Claude Code's question. Home's menu keeps its host until it is (SessionMenuSheet.kt).
     */
    fun waits(sessionId: String): Boolean =
        asking?.first == sessionId || pending?.t?.first == sessionId || sent?.first == sessionId || confirming?.go?.t?.first == sessionId

    fun ask(sessionId: String, model: String?, name: String, paid: Boolean) {
        val t = Triple(sessionId, model, name)
        done()
        if (paid) asking = t
        else {
            going = t
            pending = SwitchGo(t)
        }
    }

    /** Switch: the same switch again, confirmed, the picker waiting on it. */
    fun confirm() {
        val c = confirming ?: return
        confirming = null
        going = c.go.t
        pending = c.go.copy(confirm = true)
    }

    /** The picker has something to say about session [sessionId]'s switch. */
    fun says(sessionId: String): Boolean =
        confirming?.go?.t?.first == sessionId || going?.first == sessionId || refused?.first == sessionId

    /** Nothing more to say in the picker. */
    fun done() {
        going = null
        confirming = null
        refused = null
    }
}

/**
 * Runs the switch [ModelSwitching] holds, and asks "This costs money" when the session's provider
 * bills it (or the Mac says so): the Mac switches only with that yes. Claude Code's own question
 * goes to the picker; done, the picker closes ([onDone]); refused, the picker says why while it's
 * [pickerOpen], else a toast.
 */
@Composable
private fun ModelSwitchHost(hub: Hub, s: Session, pickerOpen: () -> Boolean, onDone: () -> Unit) {
    val appScope = com.prudnikweb.hypernova.ui.LocalAppScope.current
    val toast = LocalToast.current
    val res = wordsNow()
    val go = ModelSwitching.pending
    val open by androidx.compose.runtime.rememberUpdatedState(pickerOpen)
    val finished by androidx.compose.runtime.rememberUpdatedState(onDone)
    LaunchedEffect(go) {
        val g = go ?: return@LaunchedEffect
        val t = g.t
        ModelSwitching.pending = null
        ModelSwitching.sent = t
        appScope.launch {
            hub.setModel(t.first, t.second, confirmPaid = g.paid, confirmSwitch = g.confirm)
                .onSuccess { sw ->
                    if (ModelSwitching.going == t) ModelSwitching.going = null
                    if (t.first == s.id && open()) finished()
                    if (sw.nextTurn) toast(res.getString(Str.model_next_turn, t.third))
                }
                .onFailure { e ->
                    if (ModelSwitching.going == t) ModelSwitching.going = null
                    when {
                        e is com.prudnikweb.hypernova.data.PaidModel && !g.paid -> ModelSwitching.asking = t
                        e is com.prudnikweb.hypernova.data.SwitchAsked && !g.confirm -> ModelSwitching.confirming = SwitchConfirm(g, e.title, e.warning)
                        t.first == s.id && open() -> ModelSwitching.refused = t.first to e.message.orEmpty()
                        else -> toast(e.message.orEmpty())
                    }
                }
            // Answered: what comes next (a question, a refusal) is set above first, so a waiting host never sees a gap.
            if (ModelSwitching.sent == t) ModelSwitching.sent = null
        }
    }
    val q = ModelSwitching.asking?.takeIf { it.first == s.id } ?: return
    val provider = hub.providers.firstOrNull { it.id == (s.providerId ?: "anthropic") }?.name ?: s.providerId.orEmpty()
    val dismiss = { ModelSwitching.asking = null }
    com.prudnikweb.hypernova.ui.components.GlassDialog(
        onDismiss = dismiss,
        eyebrow = q.third,
        title = stringResource(Str.model_paid_q),
        line = stringResource(Str.model_paid_body, provider),
        primary = com.prudnikweb.hypernova.ui.components.DialogButton(stringResource(Str.model_paid_ok), { ModelSwitching.pending = SwitchGo(q, paid = true); dismiss() }, PillKind.Primary),
        secondary = com.prudnikweb.hypernova.ui.components.DialogButton(stringResource(Str.cancel), dismiss),
        tint = HN.amber,
    )
}

/** Session [sessionId]'s model switch isn't over yet ([ModelSwitching.waits]): Home's menu keeps the picker's host till it is. */
internal fun modelSwitchWaits(sessionId: String): Boolean = ModelSwitching.waits(sessionId)

/** The model picker, while it's [open], and the switch's question: both systems' session sheets open them the same way. */
@Composable
internal fun ModelPickerHost(hub: Hub, s: Session, open: Boolean, onDismiss: () -> Unit) {
    // Claude Code's question about a switch opens the picker again if it had closed (a paid one's, after its own card).
    val asked = ModelSwitching.confirming?.go?.t?.first == s.id
    val shown = (open || asked) && canChangeModel(s)
    val close = { ModelSwitching.done(); onDismiss() }
    if (shown) {
        if (s.codex) CodexModelPicker(hub, s, onDismiss = onDismiss)
        else SessionModelPicker(hub, s, onDismiss = close)
    }
    ModelSwitchHost(hub, s, pickerOpen = { shown }, onDone = close)
}

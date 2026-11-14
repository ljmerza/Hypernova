// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.floor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.home.ChipText
import com.prudnikweb.hypernova.data.CodexModel
import com.prudnikweb.hypernova.ui.home.CodexModelSheet
import com.prudnikweb.hypernova.data.CodexWire
import com.prudnikweb.hypernova.ui.components.FieldLabel
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.LoadingLine
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.home.MODES
import com.prudnikweb.hypernova.ui.home.ModeSheet
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.data.NewSessionMemory
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.ui.home.PickChip
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.SwitchRefused
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.home.codexModelName
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.home.effortTitle
import com.prudnikweb.hypernova.ui.components.modeGlyph
import com.prudnikweb.hypernova.ui.home.modeLabel
import com.prudnikweb.hypernova.ui.home.modeTitle
import com.prudnikweb.hypernova.ui.home.modeTone
import com.prudnikweb.hypernova.data.pick
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.storage
import androidx.compose.ui.res.stringResource

@Composable
internal fun SwitchLine(hub: Hub, s: Session, modifier: Modifier = Modifier) {
    val to = s.switchedTo
    val id = to ?: s.switchedFrom ?: return
    val otherCodex = hub.session(id)?.codex ?: !s.codex
    val words = stringResource(if (to != null) R.string.cx_continued_in else R.string.cx_continued_from, agentName(otherCodex))
    val opener = LocalOpener.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = 36.dp)
            .clickable(
                interactionSource = source,
                indication = null,
                onClickLabel = stringResource(R.string.open_session),
                role = Role.Button,
            ) { if (to != null) opener.switchSession(to) else opener.session(id) }
            .semantics(mergeDescendants = true) { contentDescription = words },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(consoleCase(words), Modifier.clearAndSetSemantics {}, style = Type.label, color = HN.accentDim, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Icon(Glyph.Chevron, size = 10.dp, color = HN.accentDim)
    }
}

/** At work: a switch must stop it first. */
private fun Session.atWork(): Boolean =
    phase != Phase.Ended && (state != SessionState.Idle || phase == Phase.Starting || queued > 0)

/** A size as the sheet writes it: "0 KB", "2.4 KB", "18 KB". */
private fun kb(bytes: Int): String {
    if (bytes <= 0) return "0 KB"
    val kib = bytes / 1024.0
    return if (kib < 10) String.format(Locale.ROOT, "%.1f KB", kib)
    else "${floor(kib + 0.5).toLong()} KB"
}

private const val NO_PICKER = 0
private const val MODEL_PICKER = 1
private const val MODE_PICKER = 2
private const val STOP_WAIT_MS = 20_000L

@Composable
internal fun AgentSwitchSheet(hub: Hub, s: Session, to: String, onSwitched: (String) -> Unit, onDismiss: () -> Unit) {
    val toCodex = to == AgentKind.CODEX
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var carry by rememberSaveable { mutableStateOf("recent") }
    var text by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(0) }
    var maxBytes by remember { mutableIntStateOf(CodexWire.SWITCH_MAX_BYTES) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var switching by remember { mutableStateOf(false) }
    var mustStop by remember { mutableStateOf(false) }
    val memory = remember { NewSessionMemory.load(context.storage) }
    var model by rememberSaveable { mutableStateOf(if (toCodex) memory.codexModel else null) }
    var effort by rememberSaveable { mutableStateOf(if (toCodex) memory.codexEffort else null) }
    var mode by rememberSaveable { mutableStateOf(NewSessionMemory.startsIn(to, hub, memory)) }
    var picker by rememberSaveable { mutableIntStateOf(NO_PICKER) }
    var models by remember { mutableStateOf<List<CodexModel>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(carry) {
        loading = true
        error = null
        hub.switchPreview(s.id, to, carry)
            .onSuccess { text = it.text; count = it.messages; maxBytes = it.maxBytes }
            .onFailure { error = it.message }
        loading = false
    }

    if (toCodex) {
        LaunchedEffect(hub) {
            val result = hub.codexModels()
            val list = result.getOrElse { note = it.message; emptyList() }
            models = list
            // Only an answer from the server says what Codex no longer offers; a failure keeps the remembered choice.
            if (result.isSuccess) {
                if (model != null && list.none { it.value == model }) model = null
                val chosen = list.pick(model)
                if (effort != null && (chosen == null || effort !in chosen.efforts)) effort = null
            }
        }
    }

    val bytes = text.toByteArray(Charsets.UTF_8).size
    val over = bytes > maxBytes
    val live = hub.session(s.id) ?: s
    val stopFirst = live.atWork() || mustStop
    val hereName = agentName(s.codex)
    val targetName = agentName(toCodex)
    val stopTimeout = stringResource(R.string.cx_stop_timeout, hereName)

    fun go() {
        if (switching || loading || over) return
        switching = true
        error = null
        val stop = stopFirst
        scope.launch {
            try {
                if (stop) {
                    hub.interrupt(s.id)
                    // A race with a plain delay rather than withTimeout, so it keeps the composition's clock.
                    val rested = merge(
                        snapshotFlow { hub.session(s.id) }.filter { it == null || !it.atWork() }.map { true },
                        flow { delay(STOP_WAIT_MS); emit(false) },
                    ).first()
                    if (!rested) {
                        error = stopTimeout
                        return@launch
                    }
                    mustStop = false
                }
                hub.switchAgent(
                    s.id, to, text,
                    model = if (toCodex) model else null,
                    effort = if (toCodex) effort else null,
                    mode = mode,
                ).onSuccess { onSwitched(it) }
                    .onFailure { e ->
                        if (e is SwitchRefused) when (e.code) {
                            "switched" -> e.to?.let(onSwitched) ?: run { error = e.message }
                            "busy" -> { mustStop = true; error = e.message }
                            "context_too_large" -> error = context.getString(R.string.cx_too_long, kb(e.maxBytes ?: maxBytes))
                            else -> error = e.message
                        } else error = e.message
                    }
            } finally {
                switching = false
            }
        }
    }

    val title = stringResource(if (toCodex) R.string.cx_switch_to_codex else R.string.cx_switch_to_claude)
    ChatSheet(title, onDismiss) {
        HText(title, style = Type.title, color = HN.ink)
        Spacer(Modifier.height(4.dp))
        HText(stringResource(R.string.cx_switch_line, targetName), style = Type.small, color = HN.inkMuted)
        Spacer(Modifier.height(16.dp))

        FieldLabel(stringResource(R.string.cx_carry))
        Segments(
            listOf(
                "recent" to stringResource(R.string.cx_carry_recent),
                "all" to stringResource(R.string.cx_carry_all),
                "none" to stringResource(R.string.cx_carry_none),
            ),
            carry,
            { carry = it },
        )
        Spacer(Modifier.height(10.dp))

        if (loading) {
            LoadingLine(stringResource(R.string.cx_reading), Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        } else {
            MultiLineInput(
                text,
                onValueChange = { text = it; error = null },
                placeholder = stringResource(R.string.cx_carry_empty, targetName),
                minLines = 4,
                maxLines = 10,
                said = stringResource(R.string.cx_carry),
                error = if (over) stringResource(R.string.cx_too_long, kb(maxBytes)) else null,
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (count > 0 && carry != "none") {
                    HText(pluralStringResource(R.plurals.cx_messages, count, count), style = Type.small, color = HN.inkDim, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                HText(
                    stringResource(R.string.cx_size, kb(bytes), kb(maxBytes)),
                    style = Type.monoSmall,
                    color = if (over) HN.amber else HN.inkDim,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        FieldLabel(stringResource(R.string.cx_starts_with, targetName))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (toCodex) {
                val name = codexModelName(models, model, stringResource(R.string.model_label_default))
                val shownEffort = effort ?: models?.pick(model)?.defaultEffort
                val effortWord = shownEffort?.let { effortTitle(it) }
                val said = if (effortWord != null) stringResource(R.string.cx_model_effort_said, name, effortWord)
                else stringResource(R.string.ns_model_said, name)
                PickChip(said, onClick = { picker = MODEL_PICKER }) {
                    ChipText(name, modifier = Modifier.weight(1f, fill = false))
                    if (effortWord != null) {
                        Spacer(Modifier.width(6.dp))
                        HText(consoleCase(effortWord), style = Type.label, color = HN.inkDim, maxLines = 1)
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            val tone = modeTone(mode)
            PickChip(stringResource(R.string.ns_mode_said, modeLabel(mode)), onClick = { picker = MODE_PICKER }, tint = tone) {
                Icon(modeGlyph(mode), size = 14.dp, color = tone ?: HN.inkMuted, stroke = 1.3.dp)
                Spacer(Modifier.width(6.dp))
                ChipText(modeTitle(mode), color = tone ?: HN.ink)
            }
        }

        if (stopFirst) {
            Spacer(Modifier.height(10.dp))
            HText(stringResource(R.string.cx_stop_first, hereName), Modifier.padding(horizontal = 4.dp), style = Type.small, color = HN.amber)
        }
        error?.let {
            Spacer(Modifier.height(10.dp))
            HText(it, Modifier.padding(horizontal = 4.dp), style = Type.small, color = HN.danger)
        }

        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(R.string.cancel), onDismiss, Modifier.weight(1f), kind = ButtonKind.Quiet)
            Button(
                stringResource(
                    when {
                        switching -> R.string.cx_switching
                        stopFirst -> R.string.cx_stop_and_switch
                        else -> R.string.cx_switch
                    },
                ),
                { go() },
                Modifier.weight(1f),
                kind = ButtonKind.Main,
                enabled = switching || (!loading && !over),
            )
        }
    }

    when (picker) {
        MODEL_PICKER -> CodexModelSheet(
            models, note, model, effort, withEffort = true,
            onDone = { m, e -> model = m; effort = e; picker = NO_PICKER },
            onDismiss = { picker = NO_PICKER },
        )
        MODE_PICKER -> ModeSheet(
            mode,
            onPick = { picker = NO_PICKER; mode = it },
            onDismiss = { picker = NO_PICKER },
            modes = if (toCodex) AgentKind.CODEX_MODES else MODES,
        )
    }
}

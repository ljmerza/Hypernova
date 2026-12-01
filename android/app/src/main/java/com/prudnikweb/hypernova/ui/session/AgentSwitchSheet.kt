package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.home.TagText
import com.prudnikweb.hypernova.data.CodexLlm
import com.prudnikweb.hypernova.ui.home.CodexLlmSheet
import com.prudnikweb.hypernova.data.CodexDecode
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.ui.components.EntryCaption
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.BusyLine
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.home.CHOOSABLE
import com.prudnikweb.hypernova.ui.home.ModeDrawer
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.home.ChooseTag
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.data.MoveRefused
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.components.engineName
import com.prudnikweb.hypernova.data.byValue
import com.prudnikweb.hypernova.ui.home.codexLlmName
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.home.effortName
import com.prudnikweb.hypernova.ui.components.modeMark
import com.prudnikweb.hypernova.ui.home.modeWording
import com.prudnikweb.hypernova.ui.home.modeName
import com.prudnikweb.hypernova.ui.home.modeColour
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.storage
import androidx.compose.ui.res.stringResource

// ─── Rules ──────────────────────────────────────────────────────────────────

private const val CARRY_RECENT = "latest"
private const val CARRY_ALL = "whole"
private const val CARRY_NONE = "nothing"

private const val PICKER_NONE = 0
private const val PICKER_MODEL = 1
private const val PICKER_MODE = 2

/** How long a switch waits for an interrupted session to rest. */
private const val HALT_WAIT_MS = 20_000L

private const val KIB = 1024.0

/** A session the switch must stop first. Ended is never at work. */
private fun Chat.atWorkForSwitch(): Boolean =
    stage != ChatStage.Over && (condition != ChatState.Resting || stage == ChatStage.Launching || waitingCount > 0)

/** A size as the sheet writes it: "0 KB", "2.4 KB" under 10 KiB, else whole KiB rounded half up ("18 KB"). */
private fun kilos(bytes: Int): String {
    if (bytes <= 0) return "0 KB"
    val k = bytes / KIB
    return if (bytes < 10 * 1024) String.format(Locale.ROOT, "%.1f KB", k)
    else String.format(Locale.ROOT, "%d KB", kotlin.math.floor(k + 0.5).toLong())
}

/**
 * [block]'s answer, or null when [ms] pass first. A race with [delay] rather than withTimeout, so the wait follows the
 * composition's own clock (withTimeout's timer can run on a separate real-time clock).
 */
private suspend fun <T : Any> answerWithin(ms: Long, block: suspend () -> T): T? = coroutineScope {
    val work = async { block() }
    val timer = async { delay(ms) }
    val answer: T? = select {
        work.onAwait { it }
        timer.onAwait { null }
    }
    work.cancel()
    timer.cancel()
    answer
}

private fun utf8Bytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size

// ─── The line under a switched session's title ──────────────────────────────

@Composable
internal fun MoveLine(hub: Station, s: Chat, modifier: Modifier = Modifier) {
    val forward = s.movedTo
    val otherId = forward ?: s.movedFrom ?: return
    val otherCodex = hub.chat(otherId)?.codex ?: !s.codex
    val words = stringResource(
        if (forward != null) R.string.cx_continued_in else R.string.cx_continued_from,
        engineName(otherCodex),
    )
    val opener = LocalLauncher.current
    val openLabel = stringResource(R.string.open_session)
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClickLabel = openLabel,
            ) { if (forward != null) opener.moveChat(forward) else opener.chat(otherId) }
            .semantics(mergeDescendants = true) { contentDescription = words },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Prose(consoleCase(words), Modifier.weight(1f, fill = false), style = Lettering.caption, color = Hue.highlightDim)
        Emblem(Mark.Caret, color = Hue.highlightDim)
    }
}

// ─── The sheet ─────────────────────────────────────────────────────────────

@Composable
internal fun EngineMoveSheet(hub: Station, s: Chat, to: String, onSwitched: (String) -> Unit, onDismiss: () -> Unit) {
    val toCodex = to == EngineKind.CODEX
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val memory = remember { ChatDefaults.recall(context.storage) }

    var carry by rememberSaveable { mutableStateOf(CARRY_RECENT) }
    var text by remember { mutableStateOf("") }
    var messages by remember { mutableIntStateOf(0) }
    var maxBytes by remember { mutableIntStateOf(CodexDecode.MOVE_MAX_BYTES) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var switching by remember { mutableStateOf(false) }
    var mustStop by remember { mutableStateOf(false) }
    var model by rememberSaveable { mutableStateOf(if (toCodex) memory.codexLlm else null) }
    var effort by rememberSaveable { mutableStateOf(if (toCodex) memory.codexDepth else null) }
    var mode by rememberSaveable { mutableStateOf(ChatDefaults.startsIn(to, hub, memory)) }
    var picker by rememberSaveable { mutableIntStateOf(PICKER_NONE) }
    var models by remember(hub) { mutableStateOf<List<CodexLlm>?>(null) }
    var modelsNote by remember(hub) { mutableStateOf<String?>(null) }

    LaunchedEffect(hub, s.ref, to, carry) {
        loading = true
        error = null
        hub.moveDryRun(s.ref, to, carry)
            .onSuccess { p -> text = p.content; messages = p.turnCount; maxBytes = p.byteCap }
            .onFailure { e -> error = e.message ?: e.toString() }
        loading = false
    }

    if (toCodex) LaunchedEffect(hub) {
        val answer = hub.codexLlms()
        val list = answer.getOrElse { emptyList() }
        modelsNote = answer.exceptionOrNull()?.let { it.message ?: it.toString() }
        models = list
        // With no list to judge by (a failure), what was remembered stays.
        if (list.isNotEmpty()) {
            if (model != null && list.none { it.setTo == model }) model = null
            val chosen = list.byValue(model)
            if (effort != null && chosen != null && effort !in chosen.thinkingLevels) effort = null
        }
    }

    val live = hub.chat(s.ref) ?: s
    val bytes = utf8Bytes(text)
    val over = bytes > maxBytes
    val stopFirst = live.atWorkForSwitch() || mustStop
    val thisName = engineName(s.codex)
    val targetName = engineName(toCodex)
    val stopTimeoutWords = stringResource(R.string.cx_stop_timeout, thisName)

    fun go() {
        if (switching || loading || over) return
        switching = true
        error = null
        val sending = text
        val stopping = stopFirst
        val fallbackMax = maxBytes
        scope.launch {
            try {
                if (stopping) {
                    hub.halt(s.ref)
                    val rested = answerWithin(HALT_WAIT_MS) {
                        snapshotFlow { hub.chat(s.ref) }.first { it == null || !it.atWorkForSwitch() }
                        true
                    }
                    if (rested == null) {
                        error = stopTimeoutWords
                        return@launch
                    }
                }
                hub.moveEngine(
                    s.ref, to, sending,
                    model = if (toCodex) model else null,
                    effort = if (toCodex) effort else null,
                    mode = mode,
                ).onSuccess { id -> onSwitched(id) }
                    .onFailure { e ->
                        val refused = e as? MoveRefused
                        when (refused?.causeWord) {
                            "moved_on" -> {
                                val there = refused.toward
                                if (there != null) onSwitched(there) else error = refused.message
                            }
                            "occupied" -> { mustStop = true; error = refused.message }
                            "window_overflow" -> error = context.getString(R.string.cx_too_long, kilos(refused.byteCap ?: fallbackMax))
                            else -> error = e.message ?: e.toString()
                        }
                    }
            } finally {
                switching = false
            }
        }
    }

    val title = stringResource(if (toCodex) R.string.cx_switch_to_codex else R.string.cx_switch_to_claude)
    ChatDrawer(title, onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Prose(title, style = Lettering.banner, color = Hue.text)
                Prose(stringResource(R.string.cx_switch_line, targetName), style = Lettering.fine, color = Hue.textMuted)
            }

            Column {
                EntryCaption(stringResource(R.string.cx_carry))
                Segments(
                    options = listOf(
                        CARRY_RECENT to stringResource(R.string.cx_carry_recent),
                        CARRY_ALL to stringResource(R.string.cx_carry_all),
                        CARRY_NONE to stringResource(R.string.cx_carry_none),
                    ),
                    value = carry,
                    onChange = { carry = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (loading) {
                BusyLine(stringResource(R.string.cx_reading))
            } else {
                CarryDraftField(
                    text = text,
                    onText = { text = it; error = null },
                    targetName = targetName,
                    overWords = if (over) stringResource(R.string.cx_too_long, kilos(maxBytes)) else null,
                    messages = if (messages > 0 && carry != CARRY_NONE) messages else 0,
                    sizeWords = stringResource(R.string.cx_size, kilos(bytes), kilos(maxBytes)),
                    over = over,
                )
            }

            Column {
                EntryCaption(stringResource(R.string.cx_starts_with, targetName))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (toCodex) {
                        val chosen = models?.byValue(model)
                        val name = codexLlmName(models, model, stringResource(R.string.model_label_default))
                        val effortWord = (effort ?: chosen?.usualEffort)?.let { effortName(it) }
                        val said = if (effortWord != null) stringResource(R.string.cx_model_effort_said, name, effortWord)
                        else stringResource(R.string.ns_model_said, name)
                        ChooseTag(said, onClick = { picker = PICKER_MODEL }, modifier = Modifier.weight(1f, fill = false)) {
                            TagText(name, modifier = Modifier.weight(1f, fill = false))
                            if (effortWord != null) {
                                Spacer(Modifier.width(6.dp))
                                Prose(consoleCase(effortWord), style = Lettering.caption, color = Hue.textDim, maxLines = 1)
                            }
                        }
                    }
                    val tone = modeColour(mode)
                    ChooseTag(stringResource(R.string.ns_mode_said, modeWording(mode)), onClick = { picker = PICKER_MODE }, tint = tone) {
                        Emblem(modeMark(mode), color = tone ?: Hue.textMuted)
                        Spacer(Modifier.width(6.dp))
                        TagText(modeName(mode), color = tone ?: Hue.text)
                    }
                }
            }

            if (stopFirst) Prose(stringResource(R.string.cx_stop_first, thisName), style = Lettering.fine, color = Hue.caution)
            error?.let { Prose(it, style = Lettering.fine, color = Hue.alarm) }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(stringResource(R.string.cancel), onDismiss, Modifier.weight(1f), kind = ButtonKind.Quiet)
                Button(
                    text = stringResource(
                        when {
                            switching -> R.string.cx_switching
                            stopFirst -> R.string.cx_stop_and_switch
                            else -> R.string.cx_switch
                        },
                    ),
                    onClick = ::go,
                    modifier = Modifier.weight(1f),
                    kind = ButtonKind.Main,
                    enabled = switching || (!loading && !over),
                )
            }
        }
    }

    when (picker) {
        PICKER_MODEL -> CodexLlmSheet(
            models = models,
            note = modelsNote,
            model = model,
            effort = effort,
            withEffort = true,
            onDone = { m, e -> model = m; effort = e; picker = PICKER_NONE },
            onDismiss = { picker = PICKER_NONE },
        )
        PICKER_MODE -> ModeDrawer(
            mode = mode,
            onPick = { picker = PICKER_NONE; mode = it },
            onDismiss = { picker = PICKER_NONE },
            modes = if (toCodex) EngineKind.CODEX_SANDBOXES else CHOOSABLE,
        )
    }
}

/** The text that goes over, with its message count and size under it. */
@Composable
private fun CarryDraftField(
    text: String,
    onText: (String) -> Unit,
    targetName: String,
    overWords: String?,
    messages: Int,
    sizeWords: String,
    over: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val carryWords = stringResource(R.string.cx_carry)
        MultiLineInput(
            value = text,
            onValueChange = onText,
            placeholder = stringResource(R.string.cx_carry_empty, targetName),
            minLines = 4,
            maxLines = 10,
            said = carryWords,
            error = overWords,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (messages > 0) {
                Prose(pluralStringResource(R.plurals.cx_messages, messages, messages), Modifier.weight(1f, fill = false), style = Lettering.fine, color = Hue.textDim)
            }
            Spacer(Modifier.weight(1f))
            Prose(sizeWords, Modifier.padding(start = 8.dp), style = Lettering.codeSmall, color = if (over) Hue.caution else Hue.textDim)
        }
    }
}

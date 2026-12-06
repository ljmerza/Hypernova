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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.home.CHOOSABLE
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.home.ChooseTag
import com.prudnikweb.hypernova.data.CodexDecode
import com.prudnikweb.hypernova.data.CodexLlm
import com.prudnikweb.hypernova.ui.home.CodexLlmSheet
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.ui.components.EntryCaption
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.home.ModeDrawer
import com.prudnikweb.hypernova.data.MoveRefused
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.home.TagText
import com.prudnikweb.hypernova.data.byValue
import com.prudnikweb.hypernova.ui.home.codexLlmName
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.home.effortName
import com.prudnikweb.hypernova.ui.components.engineName
import com.prudnikweb.hypernova.ui.home.modeColour
import com.prudnikweb.hypernova.ui.components.modeMark
import com.prudnikweb.hypernova.ui.home.modeName
import com.prudnikweb.hypernova.ui.home.modeWording
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.storage
import androidx.compose.ui.res.stringResource

// ─── The moved line ─────────────────────────────────────────────────────────

@Composable
internal fun MoveLine(hub: Station, s: Chat, modifier: Modifier = Modifier) {
    val wentTo = s.movedTo
    val other = wentTo ?: s.movedFrom ?: return
    val otherCodex = hub.chat(other)?.codex ?: !s.codex
    val words = stringResource(if (wentTo != null) R.string.engine_proceeded_in else R.string.engine_proceeded_from, engineName(otherCodex))
    val launcher = LocalLauncher.current
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = stringResource(R.string.view_chat),
                role = Role.Button,
            ) { if (wentTo != null) launcher.moveChat(other) else launcher.chat(other) }
            .semantics(mergeDescendants = true) { contentDescription = words },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Prose(consoleCase(words), Modifier.weight(1f, fill = false), style = Lettering.caption, color = Hue.highlightDim)
        Spacer(Modifier.width(4.dp))
        Emblem(Mark.Caret, size = 10.dp, color = Hue.highlightDim)
    }
}

// ─── The move sheet ─────────────────────────────────────────────────────────

@Composable
internal fun EngineMoveSheet(hub: Station, s: Chat, to: String, onSwitched: (String) -> Unit, onDismiss: () -> Unit) {
    val toCodex = to == EngineKind.CODEX
    val context = LocalContext.current
    val memory = remember { ChatDefaults.recall(context.storage) }
    val scope = rememberCoroutineScope()
    val switched by rememberUpdatedState(onSwitched)

    // The person's choices, kept across a configuration change.
    var carry by rememberSaveable { mutableStateOf(CARRY_LATEST) }
    var model by rememberSaveable { mutableStateOf(if (toCodex) memory.codexLlm else null) }
    var effort by rememberSaveable { mutableStateOf(if (toCodex) memory.codexDepth else null) }
    var mode by rememberSaveable { mutableStateOf(ChatDefaults.startsIn(to, hub, memory)) }
    var openSheet by rememberSaveable { mutableIntStateOf(SHEET_SHUT) }
    var refusedBusy by rememberSaveable { mutableStateOf(false) }

    // What the server and the move answer.
    var text by remember { mutableStateOf("") }
    var drafting by remember { mutableStateOf(true) }
    var turns by remember { mutableIntStateOf(0) }
    var cap by remember { mutableIntStateOf(CodexDecode.MOVE_MAX_BYTES) }
    var error by remember { mutableStateOf<String?>(null) }
    var moving by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<CodexLlm>?>(null) }
    var modelNote by remember { mutableStateOf<String?>(null) }

    val live = hub.chat(s.ref) ?: s
    val mustStop = refusedBusy || stillWorking(live)
    val bytes = text.encodeToByteArray().size
    val over = bytes > cap
    val thisName = engineName(s.codex)
    val otherName = engineName(toCodex)

    LaunchedEffect(carry) {
        drafting = true
        callHub { hub.moveDryRun(s.ref, to, carry) }
            .onSuccess { text = it.content; turns = it.turnCount; cap = it.byteCap; error = null }
            .onFailure { error = it.message ?: it.toString() }
        drafting = false
    }

    if (toCodex) LaunchedEffect(hub) {
        callHub { hub.codexLlms() }
            .onSuccess { list ->
                models = list
                if (list.isNotEmpty()) {
                    if (model != null && list.none { it.setTo == model }) model = null
                    val offered = list.byValue(model)?.thinkingLevels.orEmpty()
                    if (effort != null && offered.none { it == effort }) effort = null
                }
            }
            .onFailure { models = emptyList(); modelNote = it.message }
    }

    fun press() {
        if (moving || drafting || over) return
        val sent = text
        val sentModel = if (toCodex) model else null
        val sentEffort = if (toCodex) effort else null
        val sentMode = mode
        val sentCap = cap
        val stopFirst = mustStop
        error = null
        moving = true
        scope.launch {
            try {
                if (stopFirst) {
                    hub.halt(s.ref)
                    if (!restsInTime { hub.chat(s.ref)?.let(::stillWorking) ?: false }) {
                        error = context.getString(R.string.engine_halt_expiry, thisName)
                        return@launch
                    }
                }
                callHub { hub.moveEngine(s.ref, to, sent, sentModel, sentEffort, sentMode) }
                    .onSuccess { switched(it) }
                    .onFailure { e ->
                        val refused = e as? MoveRefused
                        val toward = refused?.toward
                        when {
                            refused?.causeWord == CAUSE_MOVED_ON && toward != null -> switched(toward)
                            refused?.causeWord == CAUSE_OCCUPIED -> { refusedBusy = true; error = e.message ?: e.toString() }
                            refused?.causeWord == CAUSE_OVERFLOW ->
                                error = context.getString(R.string.engine_too_lengthy, kilobytes(refused.byteCap ?: sentCap))
                            else -> error = e.message ?: e.toString()
                        }
                    }
            } finally {
                moving = false
            }
        }
    }

    val title = stringResource(if (toCodex) R.string.engine_move_to_codex else R.string.engine_move_to_claude)
    ChatDrawer(title = title, onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.side, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Prose(title, Modifier.semantics { heading() }, style = Lettering.banner, color = Hue.text)
                Prose(stringResource(R.string.engine_move_note, otherName), style = Lettering.fine, color = Hue.textMuted)
            }

            Column {
                EntryCaption(stringResource(R.string.engine_bring))
                Segments(
                    options = listOf(
                        CARRY_LATEST to stringResource(R.string.engine_bring_lately),
                        CARRY_WHOLE to stringResource(R.string.engine_bring_all),
                        CARRY_NOTHING to stringResource(R.string.engine_bring_none),
                    ),
                    value = carry,
                    onChange = { carry = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (drafting) {
                BusyLine(stringResource(R.string.engine_looking))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MultiLineInput(
                        value = text,
                        onValueChange = { text = it; error = null },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = stringResource(R.string.engine_bring_blank, otherName),
                        error = if (over) stringResource(R.string.engine_too_lengthy, kilobytes(cap)) else null,
                        minLines = 4,
                        maxLines = 10,
                        said = stringResource(R.string.engine_bring),
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val count = if (turns > 0 && carry != CARRY_NOTHING) pluralStringResource(R.plurals.engine_messages, turns, turns) else null
                        Prose(count ?: "", Modifier.weight(1f), style = Lettering.fine, color = Hue.textDim)
                        Spacer(Modifier.width(12.dp))
                        Prose(
                            stringResource(R.string.engine_bulk, kilobytes(bytes), kilobytes(cap)),
                            style = Lettering.codeSmall,
                            color = if (over) Hue.caution else Hue.textDim,
                        )
                    }
                }
            }

            Column {
                EntryCaption(stringResource(R.string.engine_starts_with, otherName))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (toCodex) {
                        val name = codexLlmName(models, model, stringResource(R.string.llm_caption_standard))
                        val shownEffort = effort ?: models?.byValue(model)?.usualEffort
                        val effortWords = shownEffort?.let { effortName(it) }
                        val said = if (effortWords != null) stringResource(R.string.engine_llm_reasoning_spoken, name, effortWords)
                        else stringResource(R.string.starter_llm_spoken, name)
                        ChooseTag(said = said, onClick = { openSheet = SHEET_MODEL }, modifier = Modifier.weight(1f, fill = false)) {
                            TagText(name, modifier = Modifier.weight(1f, fill = false).align(Alignment.CenterVertically))
                            if (effortWords != null) {
                                Spacer(Modifier.width(8.dp))
                                Prose(
                                    consoleCase(effortWords),
                                    Modifier.align(Alignment.CenterVertically),
                                    style = Lettering.caption,
                                    color = Hue.textDim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Clip,
                                )
                            }
                        }
                    }
                    val tint = modeColour(mode)
                    ChooseTag(said = stringResource(R.string.starter_level_spoken, modeWording(mode)), onClick = { openSheet = SHEET_MODE }, tint = tint) {
                        Emblem(modeMark(mode), Modifier.align(Alignment.CenterVertically), color = tint ?: Hue.textMuted)
                        Spacer(Modifier.width(6.dp))
                        TagText(modeName(mode), color = tint ?: Hue.text, modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
            }

            if (mustStop) Prose(stringResource(R.string.engine_halt_first, thisName), style = Lettering.fine, color = Hue.caution)
            error?.let { Prose(it, style = Lettering.fine, color = Hue.alarm) }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(stringResource(R.string.abort), onDismiss, Modifier.weight(1f), kind = ButtonKind.Quiet)
                Button(
                    text = stringResource(
                        when {
                            moving -> R.string.engine_moving
                            mustStop -> R.string.engine_halt_and_move
                            else -> R.string.engine_move
                        },
                    ),
                    onClick = ::press,
                    modifier = Modifier.weight(1f),
                    kind = ButtonKind.Main,
                    enabled = moving || (!drafting && !over),
                )
            }
        }
    }

    when (openSheet) {
        SHEET_MODEL -> CodexLlmSheet(models, modelNote, model, effort, true, { m, e ->
            model = m
            effort = e
            openSheet = SHEET_SHUT
        }) { openSheet = SHEET_SHUT }
        SHEET_MODE -> ModeDrawer(
            mode = mode,
            onPick = { mode = it; openSheet = SHEET_SHUT },
            onDismiss = { openSheet = SHEET_SHUT },
            modes = if (toCodex) EngineKind.CODEX_SANDBOXES else CHOOSABLE,
        )
    }
}

/** At work: not ended, and busy, starting, or with prompts queued. */
private fun stillWorking(c: Chat): Boolean =
    c.stage != ChatStage.Over && (c.condition != ChatState.Resting || c.stage == ChatStage.Launching || c.waitingCount > 0)

/** Bytes as kilobytes of 1024: tenths below 10 KB, whole ones above, rounded half up. */
private fun kilobytes(bytes: Int): String = when {
    bytes <= 0 -> "0 KB"
    bytes < 10 * 1024 -> {
        val tenths = (bytes.toLong() * 10 + 512) / 1024
        "${tenths / 10}.${tenths % 10} KB"
    }
    else -> "${(bytes.toLong() + 512) / 1024} KB"
}

/**
 * Waits until [working] reads false, up to [HALT_WAIT_MS]; true when it did. The wait is a plain delay rather than
 * withTimeout, whose timer doesn't follow the composition's (test) clock.
 */
private suspend fun restsInTime(working: () -> Boolean): Boolean = coroutineScope {
    val rested = async { snapshotFlow(working).first { !it } }
    val timer = launch { delay(HALT_WAIT_MS) }
    select {
        rested.onAwait { true }
        timer.onJoin { false }
    }.also { rested.cancel(); timer.cancel() }
}

private suspend fun <T> callHub(call: suspend () -> Result<T>): Result<T> =
    try { call() } catch (c: CancellationException) { throw c } catch (e: Exception) { Result.failure(e) }

private const val CARRY_LATEST = "latest"
private const val CARRY_WHOLE = "whole"
private const val CARRY_NOTHING = "nothing"

private const val CAUSE_MOVED_ON = "moved_on"
private const val CAUSE_OCCUPIED = "occupied"
private const val CAUSE_OVERFLOW = "window_overflow"

private const val SHEET_SHUT = 0
private const val SHEET_MODEL = 1
private const val SHEET_MODE = 2

private const val HALT_WAIT_MS = 20_000L

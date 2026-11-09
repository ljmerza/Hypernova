package com.prudnikweb.hypernova.ui.later

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.later.DayTime
import com.prudnikweb.hypernova.data.later.EVERY_DAY
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.later.LocalLaterTime
import com.prudnikweb.hypernova.data.later.MONDAY_FIRST
import com.prudnikweb.hypernova.data.later.SendWhen
import com.prudnikweb.hypernova.data.later.WEEKDAYS
import com.prudnikweb.hypernova.data.later.aboutPhrase
import com.prudnikweb.hypernova.data.later.dayRowLabels
import com.prudnikweb.hypernova.data.later.dayTimeOf
import com.prudnikweb.hypernova.data.later.defaultDayTime
import com.prudnikweb.hypernova.data.later.hourStep
import com.prudnikweb.hypernova.data.later.minuteStep
import com.prudnikweb.hypernova.data.later.quickChoices
import com.prudnikweb.hypernova.data.later.repeatWords
import com.prudnikweb.hypernova.data.later.toEpochMs
import com.prudnikweb.hypernova.data.later.words

private enum class ChooserStep { Choices, At, Repeat }

private const val DEFAULT_REPEAT_HOUR = 9

/**
 * The send-later sheet content: four choices, and the At-a-time and Repeat steps, which open in place.
 * The host provides the sheet window and may provide [LocalLaterTime].
 */
@Composable
fun SendLaterChooser(
    look: LaterLook,
    sessionBusy: Boolean,
    limited: Boolean,
    limitResetsAtMs: Long?,
    nowMs: Long,
    initial: SendWhen? = null,
    onChoose: (SendWhen) -> Unit,
    onCancel: () -> Unit,
    forNewSession: Boolean = false,
) {
    val t = LocalLaterTime.current
    var step by remember {
        mutableStateOf(
            when (initial) {
                is SendWhen.At -> ChooserStep.At
                is SendWhen.Repeat -> ChooserStep.Repeat
                else -> ChooserStep.Choices
            }
        )
    }
    var at by remember {
        mutableStateOf((initial as? SendWhen.At)?.let { dayTimeOf(it.epochMs, nowMs, t) } ?: defaultDayTime(nowMs, t))
    }
    val initialRepeat = initial as? SendWhen.Repeat
    var repeatDays by remember { mutableStateOf(initialRepeat?.days ?: emptySet()) }
    var repeatHour by remember { mutableStateOf(initialRepeat?.hour ?: DEFAULT_REPEAT_HOUR) }
    var repeatMinute by remember { mutableStateOf(initialRepeat?.minute ?: 0) }

    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (step != ChooserStep.Choices) {
                LaterButton(LaterWords.back(), look, onClick = { step = ChooserStep.Choices }, filled = false, color = look.accent)
            }
            LText(if (forNewSession) LaterWords.startLater() else LaterWords.sendLater(), look.title, look.ink, Modifier.semantics { heading() })
        }
        LaterSwitch(step, look) { s ->
            when (s) {
                ChooserStep.Choices -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // A new session has no current work to wait for.
                    if (!forNewSession) Choice(
                        LaterWords.whenThisFinishes(),
                        if (sessionBusy) LaterWords.whenThisFinishesBusy() else LaterWords.whenThisFinishesIdle(),
                        look,
                        selected = initial == SendWhen.WhenFinished,
                    ) { onChoose(SendWhen.WhenFinished) }
                    Choice(
                        LaterWords.whenMyLimitResets(),
                        when {
                            limitResetsAtMs != null -> aboutPhrase(limitResetsAtMs, nowMs, t).let {
                                if (forNewSession) LaterWords.startsAbout(it) else LaterWords.aboutTime(it)
                            }
                            limited -> LaterWords.limitTimeUnknown()
                            forNewSession -> LaterWords.noLimitRightNowStarts()
                            else -> LaterWords.noLimitRightNow()
                        },
                        look,
                        selected = initial == SendWhen.WhenLimitResets,
                    ) { onChoose(SendWhen.WhenLimitResets) }
                    Choice(LaterWords.atATime(), null, look) { step = ChooserStep.At }
                    Choice(LaterWords.repeatChoice(), null, look) { step = ChooserStep.Repeat }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        LaterButton(LaterWords.cancel(), look, onClick = onCancel, filled = false, color = look.muted)
                    }
                }
                ChooserStep.At -> AtStep(look, nowMs, at, onChange = { at = it }, onChoose = onChoose)
                ChooserStep.Repeat -> RepeatStep(
                    look, repeatDays, repeatHour, repeatMinute,
                    onDays = { repeatDays = it },
                    onHour = { repeatHour = it },
                    onMinute = { repeatMinute = it },
                    onChoose = onChoose,
                )
            }
        }
    }
}

@Composable
private fun Choice(label: String, second: String?, look: LaterLook, selected: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(ChoiceShape)
            .background(if (selected) look.chosenFill() else look.raised)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (selected) Modifier.semantics { this.selected = true } else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        LText(label, look.body, look.ink)
        if (second != null) LText(second, look.small, look.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtStep(
    look: LaterLook,
    nowMs: Long,
    at: DayTime,
    onChange: (DayTime) -> Unit,
    onChoose: (SendWhen) -> Unit,
) {
    val t = LocalLaterTime.current
    val quick = remember(nowMs, t) { quickChoices(nowMs, t) }
    val days = remember(nowMs, t) { dayRowLabels(nowMs, t) }
    val atMs = at.toEpochMs(nowMs, t)
    val past = atMs <= nowMs
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LText(LaterWords.atATime(), look.body, look.muted, Modifier.semantics { heading() })
        if (quick.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                quick.forEach { (choice, ms) ->
                    LaterButton(choice.words(), look, onClick = { onChoose(SendWhen.At(ms)) })
                }
            }
        }
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            days.forEachIndexed { i, label ->
                val chosen = at.dayOffset == i
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(ChoiceShape)
                        .background(if (chosen) look.chosenFill() else look.raised)
                        .selectable(selected = chosen, role = Role.RadioButton, onClick = { onChange(at.copy(dayOffset = i)) }),
                    contentAlignment = Alignment.Center,
                ) {
                    LText(label, look.small, if (chosen) look.accent else look.ink, maxLines = 1)
                }
            }
        }
        TimeSteppers(
            look, at.hour, at.minute,
            onHour = { onChange(at.copy(hour = it)) },
            onMinute = { onChange(at.copy(minute = it)) },
        )
        LText(at.words(nowMs, t), look.body, look.ink, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (past) LText(LaterWords.inThePast(), look.small, look.warning)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            LaterButton(LaterWords.set(), look, onClick = { onChoose(SendWhen.At(atMs)) }, enabled = !past, color = look.accent)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepeatStep(
    look: LaterLook,
    days: Set<Int>,
    hour: Int,
    minute: Int,
    onDays: (Set<Int>) -> Unit,
    onHour: (Int) -> Unit,
    onMinute: (Int) -> Unit,
    onChoose: (SendWhen) -> Unit,
) {
    val t = LocalLaterTime.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LText(LaterWords.repeatChoice(), look.body, look.muted, Modifier.semantics { heading() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MONDAY_FIRST.forEach { d ->
                val on = d in days
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(ChoiceShape)
                        .background(if (on) look.chosenFill() else look.raised)
                        .toggleable(value = on, role = Role.Checkbox, onValueChange = { onDays(if (it) days + d else days - d) }),
                    contentAlignment = Alignment.Center,
                ) {
                    LText(LaterWords.dayShort(d), look.small, if (on) look.accent else look.ink, maxLines = 1)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LaterButton(LaterWords.everyDay(), look, onClick = { onDays(EVERY_DAY) })
            LaterButton(LaterWords.weekdays(), look, onClick = { onDays(WEEKDAYS) })
        }
        TimeSteppers(look, hour, minute, onHour, onMinute)
        LText(
            repeatWords(days, hour, minute, t), look.body, if (days.isEmpty()) look.muted else look.ink,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            LaterButton(
                LaterWords.set(), look,
                onClick = { onChoose(SendWhen.Repeat(days, hour, minute)) },
                enabled = days.isNotEmpty(), color = look.accent,
            )
        }
    }
}

@Composable
private fun TimeSteppers(look: LaterLook, hour: Int, minute: Int, onHour: (Int) -> Unit, onMinute: (Int) -> Unit) {
    val t = LocalLaterTime.current
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Stepper(
            look, LaterWords.hour(), LaterWords.hourValue(hour, t.use24Hour),
            LaterWords.earlierHour(), LaterWords.laterHour(),
            onDown = { onHour(hourStep(hour, up = false)) },
            onUp = { onHour(hourStep(hour, up = true)) },
        )
        Stepper(
            look, LaterWords.minute(), LaterWords.minuteValue(minute),
            LaterWords.earlierMinute(), LaterWords.laterMinute(),
            onDown = { onMinute(minuteStep(minute, up = false)) },
            onUp = { onMinute(minuteStep(minute, up = true)) },
        )
    }
}

@Composable
private fun Stepper(
    look: LaterLook,
    label: String,
    value: String,
    downDescription: String,
    upDescription: String,
    onDown: () -> Unit,
    onUp: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LText(label, look.small, look.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RepeatingButton(LaterWords.minus(), downDescription, look, onDown)
            LText(
                value, look.figure, look.ink,
                Modifier.widthIn(min = 56.dp).semantics {
                    contentDescription = "$label $value"
                    liveRegion = LiveRegionMode.Polite
                },
            )
            RepeatingButton(LaterWords.plus(), upDescription, look, onUp)
        }
    }
}

private const val REPEAT_START_MS = 450L
private const val REPEAT_EVERY_MS = 90L

/** A stepper button: one step per press, and keeps stepping while held. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RepeatingButton(symbol: String, description: String, look: LaterLook, onStep: () -> Unit) {
    val step by rememberUpdatedState(onStep)
    Box(
        Modifier
            .size(48.dp)
            .clip(ChoiceShape)
            .background(look.raised)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                onClick { step(); true }
            }
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.Spacebar || e.key == Key.NumPadEnter)) {
                    step(); true
                } else false
            }
            .focusable()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    step()
                    var wait = REPEAT_START_MS
                    while (true) {
                        // Ends on release or cancellation; times out while still held, which steps again.
                        val ended = withTimeoutOrNull(wait) {
                            waitForUpOrCancellation()?.consume()
                            true
                        }
                        if (ended != null) break
                        step()
                        wait = REPEAT_EVERY_MS
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        LText(symbol, look.title, look.ink)
    }
}

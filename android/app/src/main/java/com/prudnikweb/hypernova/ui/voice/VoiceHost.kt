package com.prudnikweb.hypernova.ui.voice

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.voice.AndroidSpeech
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.Delays
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.voice.SpeechSettings
import com.prudnikweb.hypernova.data.voice.TalkNote
import com.prudnikweb.hypernova.data.voice.TimerHandle
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.frostLayer
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.session.Whirl
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.restyle
import com.prudnikweb.hypernova.ui.console.button
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The phone's half of voice typing: what `data.voice` and this package's drawing ask of Android and of Atlas.
 * [focus] goes on the box's field: the panel's Edit focuses it and opens the keyboard once the words are in.
 */
@Stable
class VoiceBox internal constructor(val voice: BoxVoice, internal val askAgain: () -> Unit, val focus: FocusRequester)

private class ScopeDelays(private val scope: CoroutineScope) : Delays {
    override fun after(ms: Long, block: () -> Unit): TimerHandle {
        val job = scope.launch {
            delay(ms)
            block()
        }
        return TimerHandle { job.cancel() }
    }
}

/** Voice for one text box: [text] and [setText] reach the box, [onSend] is its Send (none: the box doesn't send). */
@Composable
fun rememberVoiceBox(hub: Station, text: () -> String, setText: (String) -> Unit, onSend: (() -> Unit)? = null): VoiceBox {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val settings = remember { SpeechSettings.of(context.storage) }
    val voice = remember(hub) { BoxVoice(settings, ScopeDelays(scope), SystemClock::elapsedRealtime) }
    val choice = settings.choice
    val canListen = remember(hub, choice) { AndroidSpeech.canListen(context, choice) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        voice.showNote(if (granted) TalkNote.FirstTip else TalkNote.MicNeeded(permanentlyOff = !mayAskAgain(context)))
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val box = remember(voice) {
        VoiceBox(voice, {
            voice.dismissNote()
            ask.launch(Manifest.permission.RECORD_AUDIO)
        }, focus)
    }
    SideEffect {
        voice.boxText = text
        voice.setBoxText = setText
        voice.sendBox = onSend ?: {}
        voice.boxSends = onSend != null
        voice.speechAvailable = canListen
        voice.startHearing = { AndroidSpeech.startHearing(context, settings.choice) }
        voice.micAllowed = { AndroidSpeech.micGranted(context) }
        voice.requestMic = {
            // The first press asks; after a refusal the note offers it again, or the settings page once Android won't.
            if (!settings.micRequestedBefore) {
                settings.micRequestedBefore = true
                ask.launch(Manifest.permission.RECORD_AUDIO)
            } else voice.showNote(TalkNote.MicNeeded(permanentlyOff = !mayAskAgain(context)))
        }
        voice.haptic = { AndroidSpeech.buzz(view, it) }
        voice.readAloud = { AndroidSpeech.say(view, TalkWords.inTheBox(it)) }
        // The panel's Edit, once the words are in: the box, with its keyboard (the field puts the cursor after them).
        // A box that has left the screen has no field to focus.
        voice.editBox = {
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, voice) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) voice.appLeft() }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            voice.boxGone()
        }
    }
    BackHandler(enabled = voice.micOpen) { voice.input(KeyInput.End) }
    return box
}

private fun mayAskAgain(context: Context): Boolean = context.windowOwner()?.let(AndroidSpeech::mayAskMicAgain) ?: true

private tailrec fun Context.windowOwner(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.windowOwner()
    else -> null
}

@Composable
private fun talkLook(): TalkLook {
    val reduced = LocalMovement.current.subdued
    // The Console look's square panel and one face (owner, 2026-11-10; docs/DESIGN.md, "The Console look").
    val console = com.prudnikweb.hypernova.ui.theme.atlasConsoleLook()
    return remember(reduced, console) {
        TalkLook(
            ink = Hue.text,
            soft = Hue.textMuted,
            faint = Hue.textDim,
            accent = Hue.highlight,
            danger = Hue.alarm,
            warn = Hue.caution,
            line = Hue.rule,
            panel = Hue.ground800.copy(alpha = 0.86f),
            panelSolid = Hue.ground900,
            noteFill = Hue.ground900.copy(alpha = 0.94f),
            body = console.restyle(Lettering.main),
            label = console.button,
            small = console.restyle(Lettering.fine),
            figure = Lettering.codeSmall,
            reducedMotion = reduced,
            square = true,
        )
    }
}

/** Atlas's mark for each of the key's glyphs. */
internal fun atlasGlyph(glyph: TalkGlyph): Mark = when (glyph) {
    TalkGlyph.Send -> Mark.Deliver
    TalkGlyph.Mic -> Mark.Voice
}

private val atlasParts = TalkParts(
    glyph = { glyph, tint, size ->
        Emblem(atlasGlyph(glyph), size = size, color = tint, stroke = if (glyph == TalkGlyph.Send) 1.8.dp else 1.5.dp)
    },
    disc = { lit, filled, content ->
        Box(Modifier.size(44.dp).frostLayer(lit, glowX = 22.dp, dense = true, tint = if (filled) lit else null), contentAlignment = Alignment.Center) { content() }
    },
    spinner = { Whirl(Modifier.size(18.dp)) },
)

/** The note above the box: why listening stopped, a tip, the microphone. */
@Composable
fun VoiceNote(box: VoiceBox, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    TalkNoteSlot(box.voice.note, talkLook(), box.voice::dismissNote, box.askAgain, { AndroidSpeech.openAppSettings(context) }, modifier)
}

/** The panel over the box while listening: it adds itself above the box, so the box never moves. */
@Composable
fun VoicePanelAbove(box: VoiceBox, modifier: Modifier = Modifier) = TalkPanelSlot(box.voice, talkLook(), modifier)

/** The panel laid over a field that stays (the new-session sheet). */
@Composable
fun VoicePanelOver(box: VoiceBox, modifier: Modifier = Modifier, maxLines: Int = 5, tight: Boolean = false, solid: Boolean = false) =
    TalkPanel(box.voice, talkLook(), modifier, maxLines, tight, solid)

/**
 * The key's surface in the Console look (the chat's message box; owner, 2026-11-10): a square of the box's own fill with a
 * 1dp outline, washed and outlined in its light's colour when lit, filled with it when `filled`. The rest is [atlasParts].
 */
private val consoleParts = TalkParts(
    glyph = atlasParts.glyph,
    disc = { lit, filled, content ->
        val look = com.prudnikweb.hypernova.ui.theme.atlasConsoleLook()
        val fill = when {
            lit == null -> look.panel
            filled -> lit.copy(alpha = 0.85f)
            else -> lit.copy(alpha = 0.10f).compositeOver(look.panel)
        }
        Box(
            Modifier.size(44.dp).background(fill).border(1.dp, lit?.copy(alpha = 0.6f) ?: look.line),
            contentAlignment = Alignment.Center,
        ) { content() }
    },
    spinner = atlasParts.spinner,
)

/**
 * Send and the microphone in one key. [onHold]: a long press on Send (send later); without it, holding Send adds more by voice.
 * [square]: the Console look's square surface ([consoleParts]), for the chat's box; the round one elsewhere.
 */
@Composable
fun VoiceKey(box: VoiceBox, send: Boolean, canSend: Boolean, modifier: Modifier = Modifier, uploading: Boolean = false, onHold: (() -> Unit)? = null, square: Boolean = false) {
    val haptics = SharedUi.platform.device.haptics()
    TalkKey(
        box.voice, send, canSend, stringResource(R.string.send), talkLook(), if (square) consoleParts else atlasParts, modifier, uploading,
        onLongSend = onHold?.let { hold ->
            {
                haptics.longPress()
                hold()
            }
        },
        longSendLabel = if (onHold != null) LaterWords.sendLater() else null,
    )
}

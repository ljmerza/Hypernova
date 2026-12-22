package com.prudnikweb.hypernova.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.app.Activity
import androidx.activity.result.contract.ActivityResultContracts
import com.prudnikweb.hypernova.data.voice.AndroidSpeech
import androidx.activity.compose.BackHandler
import com.prudnikweb.hypernova.data.voice.BoxVoice
import android.content.Context
import android.content.ContextWrapper
import com.prudnikweb.hypernova.data.voice.Delays
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import androidx.compose.ui.platform.LocalView
import android.Manifest
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.voice.SpeechSettings
import com.prudnikweb.hypernova.data.Station
import android.os.SystemClock
import com.prudnikweb.hypernova.data.voice.TalkNote
import com.prudnikweb.hypernova.data.voice.TimerHandle
import com.prudnikweb.hypernova.data.voice.VoiceEngines
import com.prudnikweb.hypernova.ui.session.Whirl
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.ui.console.button
import com.prudnikweb.hypernova.ui.components.frostLayer
import com.prudnikweb.hypernova.ui.theme.restyle
import com.prudnikweb.hypernova.data.storage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.res.stringResource

/**
 * Voice typing for one text box on the phone: [voice] is the shared logic, [focus] goes on the box's text field (the
 * panel's Edit focuses it and opens the keyboard). [askAgain] asks for the microphone once more, for the note's
 * "Turn on"; only this file uses it.
 */
@Stable
class VoiceBox internal constructor(
    /** The shared voice typing logic for this box. */
    val voice: BoxVoice,
    /** Goes on the box's text field, so the panel's Edit can focus it. */
    val focus: FocusRequester,
    /** Asks for the microphone again (the note's "Turn on"): dismisses the note, then asks Android. */
    internal val askAgain: () -> Unit,
)

/**
 * Voice typing for one box: [text] reads the box's words, [setText] replaces them, [onSend] is the box's Send (null
 * when the box doesn't send). Wires the shared logic to what listens (the owner's server or the phone's recogniser) and
 * to Android's microphone, haptics, screen reader, Back and the app going to the background.
 */
@Composable
fun rememberVoiceBox(hub: Station, text: () -> String, setText: (String) -> Unit, onSend: (() -> Unit)? = null): VoiceBox {
    val context = LocalContext.current
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val settings = remember { SpeechSettings.of(context.storage) }
    val scope = rememberCoroutineScope()

    val voice = remember(hub) {
        BoxVoice(
            memory = settings,
            delays = Delays { ms, block ->
                val job = scope.launch {
                    delay(ms)
                    block()
                }
                TimerHandle { job.cancel() }
            },
            nowMs = { SystemClock.elapsedRealtime() },
        )
    }
    val choice = settings.choice
    val viaServer = settings.viaServer
    val canListen = remember(hub, choice, viaServer) { VoiceEngines.canListen(hub, context, settings) }
    // Looking ahead, so the first take needn't wait to find out whether the server can listen.
    LaunchedEffect(hub, viaServer) { VoiceEngines.lookUp(hub, settings) }

    val current by rememberUpdatedState(voice)
    val here by rememberUpdatedState(context)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) current.showNote(TalkNote.FirstTip)
        else current.showNote(TalkNote.MicNeeded(permanentlyOff = !mayAskMicAgain(here)))
    }
    val launcher by rememberUpdatedState(permission)

    val focus = remember { FocusRequester() }
    val box = remember(voice) {
        VoiceBox(voice, focus) {
            voice.dismissNote()
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    SideEffect {
        voice.boxText = text
        voice.setBoxText = setText
        voice.sendBox = onSend ?: {}
        voice.boxSends = onSend != null
        voice.speechAvailable = canListen
        voice.startHearing = { VoiceEngines.startHearing(hub, context, settings) }
        voice.micAllowed = { AndroidSpeech.micGranted(context) }
        voice.requestMic = {
            if (!settings.micRequestedBefore) {
                settings.micRequestedBefore = true
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                voice.showNote(TalkNote.MicNeeded(permanentlyOff = !mayAskMicAgain(context)))
            }
        }
        voice.haptic = { feel -> AndroidSpeech.buzz(view, feel) }
        voice.readAloud = { words -> AndroidSpeech.say(view, TalkWords.inTheBox(words)) }
        voice.editBox = {
            try {
                focus.requestFocus()
            } catch (_: IllegalStateException) {
                // The field has left the screen: nothing to focus.
            }
            keyboard?.show()
        }
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, voice) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) voice.appLeft() }
        owner.lifecycle.addObserver(watcher)
        onDispose {
            owner.lifecycle.removeObserver(watcher)
            voice.boxGone()
        }
    }

    BackHandler(enabled = voice.micOpen) {
        if (voice.micOpen) voice.input(KeyInput.End)
    }

    return box
}

/** Atlas's mark for one of the key's pictures. */
internal fun atlasGlyph(glyph: TalkGlyph): Mark = when (glyph) {
    TalkGlyph.Send -> Mark.Deliver
    TalkGlyph.Mic -> Mark.Voice
}

/** The note above the box (a tip, or why the microphone can't be used), with its ways to act. */
@Composable
fun VoiceNote(box: VoiceBox, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    TalkNoteSlot(
        box.voice.note,
        phoneTalkLook(),
        onDismiss = { box.voice.dismissNote() },
        onAllow = box.askAgain,
        onOpenSettings = { AndroidSpeech.openAppSettings(context) },
        modifier = modifier,
    )
}

/** The listening panel, added above the box while the microphone is open, so the box itself never moves. */
@Composable
fun VoicePanelAbove(box: VoiceBox, modifier: Modifier = Modifier) {
    TalkPanelSlot(box.voice, phoneTalkLook(), modifier)
}

/** The listening panel laid over a field that stays where it is (the New session sheet's). */
@Composable
fun VoicePanelOver(box: VoiceBox, modifier: Modifier = Modifier, maxLines: Int = 5, tight: Boolean = false, solid: Boolean = false) {
    TalkPanel(box.voice, phoneTalkLook(), modifier, maxLines, tight, solid)
}

/**
 * Send and the microphone in one key. [send] shows Send rather than the microphone, [canSend] lets it send;
 * [onHold] is a long press on Send (send later); [square] draws it in the Console look, as the chat's box is.
 */
@Composable
fun VoiceKey(
    box: VoiceBox,
    send: Boolean,
    canSend: Boolean,
    modifier: Modifier = Modifier,
    uploading: Boolean = false,
    onHold: (() -> Unit)? = null,
    square: Boolean = false,
) {
    val haptics = SharedUi.platform.device.haptics()
    val onLongSend: (() -> Unit)? = onHold?.let { hold ->
        {
            haptics.longPress()
            hold()
        }
    }
    TalkKey(
        box.voice,
        showsSend = send,
        sendAllowed = canSend,
        sendLabel = stringResource(R.string.deliver),
        look = phoneTalkLook(),
        parts = if (square) squareParts else roundParts,
        modifier = modifier,
        uploading = uploading,
        onLongSend = onLongSend,
        longSendLabel = if (onHold != null) LaterWords.sendLater() else null,
    )
}

/** Voice typing's look on the phone: the Console look's, square. */
@Composable
private fun phoneTalkLook(): TalkLook {
    val console = atlasConsoleLook()
    val subdued = LocalMovement.current.subdued
    return remember(subdued, console) {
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
            reducedMotion = subdued,
            square = true,
        )
    }
}

/** The activity behind [context], unwrapping wrappers; null when there is none. */
private fun activityBehind(context: Context): Activity? {
    var at: Context? = context
    while (at != null) {
        if (at is Activity) return at
        at = (at as? ContextWrapper)?.baseContext
    }
    return null
}

/** Whether Android may still show the microphone's permission request (true when no activity is there to ask). */
private fun mayAskMicAgain(context: Context): Boolean =
    activityBehind(context)?.let { AndroidSpeech.mayAskMicAgain(it) } ?: true

private val keyDisc = 44.dp
private val keyMark = 18.dp

/** The key's pictures: Send's drawn a little heavier than the microphone's. */
private val keyGlyph: @Composable (TalkGlyph, Color, Dp) -> Unit = { glyph, tint, size ->
    if (glyph == TalkGlyph.Send) Emblem(atlasGlyph(glyph), size = size, color = tint, stroke = 2.dp)
    else Emblem(atlasGlyph(glyph), size = size, color = tint)
}

/** The key's busy mark, about the size of its pictures. */
private val keySpinner: @Composable () -> Unit = { Whirl(Modifier.size(keyMark)) }

/** The round key: a frosted disc, lit from its middle, washed with its light when filled. */
private val roundParts = TalkParts(
    glyph = keyGlyph,
    disc = { lit, filled, content ->
        Box(
            Modifier.size(keyDisc).frostLayer(glow = lit, glowX = keyDisc / 2, dense = true, tint = if (filled) lit else null),
            contentAlignment = Alignment.Center,
        ) { content() }
    },
    spinner = keySpinner,
)

/** The square key, in the Console look: its own fill with a thin outline. */
private val squareParts = TalkParts(
    glyph = keyGlyph,
    disc = { lit, filled, content ->
        val console = atlasConsoleLook()
        val fill = when {
            lit == null -> console.panel
            filled -> lit.copy(alpha = 0.85f)
            else -> lit.copy(alpha = 0.10f).compositeOver(console.panel)
        }
        val outline = lit?.copy(alpha = 0.6f) ?: console.line
        Box(
            Modifier.size(keyDisc).background(fill).border(1.dp, outline),
            contentAlignment = Alignment.Center,
        ) { content() }
    },
    spinner = keySpinner,
)

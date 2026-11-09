package com.prudnikweb.hypernova.ui.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.TalkNote

/** [TalkPanel] as a block with 10 dp under it, shown while the microphone is open, growing from the bottom-end corner. */
@Composable
fun TalkPanelSlot(voice: BoxVoice, look: TalkLook, modifier: Modifier = Modifier, maxLines: Int = 5) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val origin = TransformOrigin(if (rtl) 0f else 1f, 1f)
    val enter = if (look.reducedMotion) {
        fadeIn(tween(220)) + expandVertically(tween(220), expandFrom = Alignment.Bottom)
    } else {
        fadeIn(tween(220, easing = ExpoOut)) +
            scaleIn(tween(220, easing = ExpoOut), initialScale = 0.6f, transformOrigin = origin) +
            expandVertically(tween(220, easing = ExpoOut), expandFrom = Alignment.Bottom)
    }
    val exit = when {
        look.reducedMotion && voice.discarded ->
            fadeOut(tween(160)) + shrinkVertically(tween(160), shrinkTowards = Alignment.Bottom)
        look.reducedMotion ->
            fadeOut(tween(180)) + shrinkVertically(tween(180), shrinkTowards = Alignment.Bottom)
        voice.discarded ->
            fadeOut(tween(160)) +
                scaleOut(tween(160), targetScale = 0.6f, transformOrigin = origin) +
                shrinkVertically(tween(160), shrinkTowards = Alignment.Bottom)
        else ->
            fadeOut(tween(180)) +
                slideOutVertically(tween(180)) { it / 6 } +
                shrinkVertically(tween(180), shrinkTowards = Alignment.Bottom)
    }
    AnimatedVisibility(visible = voice.micOpen, modifier = modifier, enter = enter, exit = exit) {
        Column {
            TalkPanel(voice, look, maxLines = maxLines)
            Spacer(Modifier.height(10.dp))
        }
    }
}

private class NoteMemo {
    var note: TalkNote? = null
}

/** One line above the box with the current note and 10 dp under it; the last note stays drawn while it folds away. */
@Composable
fun TalkNoteSlot(
    note: TalkNote?,
    look: TalkLook,
    onDismiss: () -> Unit,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val memo = remember { NoteMemo() }
    if (note != null) memo.note = note
    AnimatedVisibility(
        visible = note != null,
        modifier = modifier,
        enter = fadeIn(tween(200)) + expandVertically(tween(200), expandFrom = Alignment.Bottom),
        exit = fadeOut(tween(200)) + shrinkVertically(tween(200), shrinkTowards = Alignment.Bottom),
    ) {
        val shown = memo.note ?: return@AnimatedVisibility
        val dot = when (shown) {
            is TalkNote.Fault, is TalkNote.MicNeeded -> look.warn
            TalkNote.HeardNothing -> look.soft
            TalkNote.FirstTip, TalkNote.MoreTip -> look.accent
        }
        val pill = RoundedCornerShape(22.dp)
        Column {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .clip(pill)
                        .background(look.noteFill, pill)
                        .clickable(onClickLabel = TalkWords.CLOSE_NOTE, role = Role.Button, onClick = onDismiss)
                        .padding(start = 14.dp, end = if (shown is TalkNote.MicNeeded) 6.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).background(dot, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    BasicText(
                        TalkWords.note(shown),
                        style = look.small.copy(color = look.ink),
                        modifier = Modifier.weight(1f, fill = false).padding(vertical = 8.dp),
                    )
                    if (shown is TalkNote.MicNeeded) {
                        Spacer(Modifier.width(10.dp))
                        val label = if (shown.permanentlyOff) TalkWords.OPEN_SETTINGS else TalkWords.TURN_ON
                        val action = if (shown.permanentlyOff) onOpenSettings else onAllow
                        val shape = RoundedCornerShape(16.dp)
                        Box(
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clip(shape)
                                .background(look.accent.copy(alpha = 0.16f), shape)
                                .clickable(role = Role.Button, onClick = action)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(label, style = look.small.copy(color = look.accent), maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

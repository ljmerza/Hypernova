package com.prudnikweb.hypernova.ui.voice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.VoiceTyping
import com.prudnikweb.hypernova.ui.VoiceTypingBox
import com.prudnikweb.hypernova.ui.theme.Motion

/**
 * The phone's voice typing for a shared text box (ui.LocalVoiceTyping): the new-session sheet's way, its mic key on its own
 * beside the box's button and the listening panel laid over the box (NewSessionSheet.kt). The words heard go into the box;
 * nothing is sent by voice.
 */
object PhoneVoiceTyping : VoiceTyping {
    @Composable
    override fun rememberBox(hub: Station, text: () -> String, setText: (String) -> Unit): VoiceTypingBox {
        val box = rememberVoiceBox(hub, text, setText)
        return remember(box) { PhoneVoiceBox(box) }
    }
}

private class PhoneVoiceBox(private val box: VoiceBox) : VoiceTypingBox {
    @Composable
    override fun Note() = VoiceNote(box)

    @Composable
    override fun Over(field: @Composable (Modifier) -> Unit) {
        val voice = box.voice
        // The field stays (hidden) under the panel, so a keyboard that was open stays open.
        val fieldAlpha by animateFloatAsState(if (voice.micOpen) 0f else 1f, tween(Motion.DIALOG), label = "field")
        // Held, the panel takes exactly the field's place; hands-free it takes the room it needs.
        Box(Modifier.zIndex(if (voice.micOpen) 1f else 0f)) {
            field(Modifier.focusRequester(box.focus).graphicsLayer { alpha = fieldAlpha })
            if (voice.micOpen) VoicePanelOver(
                box,
                (if (voice.openMic) Modifier.fillMaxWidth() else Modifier.matchParentSize()).graphicsLayer { alpha = 1f - fieldAlpha },
                maxLines = 4, tight = !voice.openMic, solid = voice.openMic,
            )
        }
    }

    @Composable
    override fun Key() = VoiceKey(box, send = false, canSend = false, square = true)
}

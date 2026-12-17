package com.prudnikweb.hypernova.desktop.ui

import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.prudnikweb.hypernova.desktop.Ui
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.paneTitle
import com.prudnikweb.hypernova.ui.platform.UiOverlays

/** The whole window, for a [Modal]'s scrim. */
internal val WholeWindow = object : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset.Zero
}

/**
 * A card over a dimmed window, as the phone's FrostedDialog: a click outside or Escape puts it away. It has the keys and
 * the pointer while it's up, so nothing behind it can be pressed.
 */
@Composable
internal fun Modal(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Popup(
        popupPositionProvider = WholeWindow,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
        onKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                onDismiss()
                true
            } else false
        },
    ) {
        Box(
            Modifier.fillMaxSize().background(Hue.ground.copy(alpha = 0.6f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            // Swallows a click, so one on the card isn't one outside it.
            FrostedCard(
                Modifier.padding(24.dp).widthIn(max = 480.dp).fillMaxWidth()
                    // A card's glass is for over the chart: what's under this one would show through its words.
                    .background(Hue.ground900, RoundedCornerShape(16.dp))
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {}),
            ) {
                Column(Modifier.padding(20.dp), content = content)
            }
        }
    }
}

/** Asks first: the phone's AffirmDialog. The focus starts on the way out, so a stray Enter does nothing. */
@Composable
internal fun ConfirmModal(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, danger: Boolean = false) {
    val focus = remember { FocusRequester() }
    Modal(onDismiss) {
        // In here: the popup's own content, not yet there when this composes.
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Prose(title, Modifier.semantics { heading() }, style = Lettering.banner)
        Spacer(Modifier.height(10.dp))
        Prose(body, style = Lettering.fine, color = Hue.textMuted)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            Capsule(Ui.abort.text(), onDismiss, Modifier.focusRequester(focus), kind = CapsuleKind.Faint)
            Capsule(confirm, onConfirm, kind = if (danger) CapsuleKind.Risky else CapsuleKind.Main)
        }
    }
}

/**
 * A floating card's window ([UiOverlays]): over the whole window, dimmed, as [Modal]. Outside the card or Escape puts it away, and it has the keys and the pointer while
 * it's up, starting on the first thing in it: a form's box, a question's way out, a menu's first row. The card is the phone's own (FrostedDialog, FrostedSheet); it arrives at once, as a mouse hasn't a thumb to rise to, in the middle of the window.
 */
internal object DeskOverlays : UiOverlays {
    @Composable
    override fun Window(onDismiss: () -> Unit, pane: String, tint: Color?, content: @Composable (shown: Boolean) -> Unit) {
        Popup(
            popupPositionProvider = WholeWindow,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true),
            onKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                    onDismiss()
                    true
                } else false
            },
        ) {
            val focus = LocalFocusManager.current
            LaunchedEffect(Unit) {
                // A frame first: what isn't laid out yet can't be found.
                withFrameNanos { }
                focus.moveFocus(FocusDirection.Next)
            }
            Box(
                Modifier.fillMaxSize().background(Hue.ground.copy(alpha = 0.6f)).then(if (tint != null) Modifier.background(tint.copy(alpha = 0.05f)) else Modifier)
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    .semantics { paneTitle = pane }
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                content(true)
            }
        }
    }

    /** A menu box's layer: the whole window and nothing drawn on it, which takes the keys only while [focusable]; Escape in it is [onEscape]. */
    @Composable
    override fun MenuLayer(focusable: Boolean, onEscape: () -> Unit, content: @Composable () -> Unit) {
        Popup(
            popupPositionProvider = WholeWindow,
            onDismissRequest = {},
            properties = PopupProperties(focusable = focusable, dismissOnBackPress = false, dismissOnClickOutside = false),
            onKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                    onEscape()
                    true
                } else false
            },
        ) { content() }
    }
}

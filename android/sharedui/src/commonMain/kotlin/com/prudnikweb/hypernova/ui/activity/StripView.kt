package com.prudnikweb.hypernova.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.activity.Strip

internal val StripHeight: Dp = 64.dp
private val Stub: Dp = 3.dp

/** Thirty slim bars, oldest on the left; no axes, gridlines or labels. */
@Composable
internal fun StripView(
    strip: Strip,
    look: ActivityLook,
    selected: Int?,
    onTap: (Int) -> Unit,
    onHover: (Int, Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(StripHeight)
            .testTag(ActivityTags.Strip)
            .semantics { contentDescription = strip.summary },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        strip.days.forEachIndexed { i, day ->
            val color = when {
                selected == i -> look.ink
                day.isToday -> look.accent
                else -> look.second
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag(ActivityTags.StripBar)
                    .pointerInput(i) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                when (e.type) {
                                    PointerEventType.Enter -> onHover(i, true)
                                    PointerEventType.Exit -> onHover(i, false)
                                }
                            }
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                    ) { onTap(i) }
                    .semantics {
                        contentDescription = day.spoken
                        this.selected = selected == i
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (day.ms > 0) {
                    val h = maxOf(StripHeight * day.fraction, Stub)
                    Box(
                        Modifier.fillMaxWidth().height(h)
                            .background(color, RoundedCornerShape(topStart = 1.dp, topEnd = 1.dp)),
                    )
                }
            }
        }
    }
}

/** The line under the strip for the chosen day. Its space is kept when nothing's chosen, so nothing moves. */
@Composable
internal fun StripLine(strip: Strip, look: ActivityLook, shown: Int?) {
    Box(Modifier.fillMaxWidth().heightIn(min = 20.dp)) {
        BasicText("Mon 1 Jan", Modifier.alpha(0f).clearAndSetSemantics { }, style = look.small)
        val day = shown?.let { strip.days.getOrNull(it) }
        if (day != null) {
            BasicText(
                day.line,
                Modifier.testTag(ActivityTags.StripLine).semantics { contentDescription = day.spoken },
                style = look.small.copy(color = look.muted),
            )
        }
    }
}

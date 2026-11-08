package com.prudnikweb.hypernova.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.prudnikweb.hypernova.data.activity.ActivityState
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.activity.Words

/** One control showing the current period; opens a small menu of the five periods. */
@Composable
fun ActivityPeriodMenu(state: ActivityState, look: ActivityLook, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Box(
            Modifier
                .testTag(ActivityTags.Menu)
                .heightIn(min = 48.dp)
                .clickable(role = Role.DropdownList, onClickLabel = Words.menuOpenHint) { open = !open }
                .semantics { stateDescription = if (open) Words.expanded else Words.collapsed }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicText(Words.menuLabel(state.period) + Words.menuOpenMark, style = look.body.copy(color = look.ink))
        }
        if (open) {
            Popup(
                offset = IntOffset(0, 0),
                alignment = Alignment.TopStart,
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                val shape = RoundedCornerShape(10.dp)
                Column(
                    Modifier
                        .testTag(ActivityTags.MenuList)
                        .width(IntrinsicSize.Max)
                        .widthIn(min = 180.dp)
                        .background(surfaceUnder(look.ink), shape)
                        .border(1.dp, look.rule, shape)
                        .padding(vertical = 6.dp)
                        .selectableGroup(),
                ) {
                    for (p in Period.entries) {
                        val chosen = p == state.period
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .widthIn(min = 180.dp)
                                .selectable(selected = chosen, role = Role.RadioButton) {
                                    open = false
                                    state.choose(p)
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicText(
                                Words.menuLabel(p),
                                style = look.body.copy(color = if (chosen) look.ink else look.muted),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The look has no background colour (the page draws none), but a menu floating over the page
 * needs one: guess the page's from the ink, which is drawn on it.
 */
internal fun surfaceUnder(ink: Color): Color =
    if (ink.luminance() < 0.5f) Color(0xFFFBFBFA) else Color(0xFF1F1F22)

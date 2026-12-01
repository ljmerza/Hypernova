package com.prudnikweb.hypernova.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.prudnikweb.hypernova.data.activity.ActivityState
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.activity.Words

private val MinTouch = 48.dp
private val ControlSidePadding = 12.dp
private val MenuMinWidth = 180.dp
private val MenuEndPadding = 6.dp
private val EntrySidePadding = 16.dp
private val MenuCorner = 8.dp
private val MenuOutline = 1.dp
private val LightSurface = Color(0xFFFAFAFA)
private val DarkSurface = Color(0xFF1C1C1E)

/**
 * The activity page's period chooser: a control on the top bar naming the period the report covers ([state]'s
 * period), which opens a small pop-up menu of every [Period]. Choosing one shuts the menu and passes it to
 * [ActivityState.choose]. [modifier] is applied to the control; [look] gives its colours and text styles.
 */
@Composable
fun ActivityPeriodMenu(state: ActivityState, look: ActivityLook, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(
        modifier
            .heightIn(min = MinTouch)
            .testTag(ActivityTags.Menu)
            .semantics { stateDescription = if (open) Words.expanded else Words.collapsed }
            .clickable(onClickLabel = Words.menuOpenHint, role = Role.DropdownList) { open = !open },
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(
            Words.menuLabel(state.period) + Words.menuOpenMark,
            Modifier.padding(horizontal = ControlSidePadding),
            style = look.body.copy(color = look.ink),
            maxLines = 1,
            softWrap = false,
        )
        if (open) {
            Popup(
                alignment = Alignment.TopStart,
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                PeriodList(state, look) { p ->
                    open = false
                    state.choose(p)
                }
            }
        }
    }
}

@Composable
private fun PeriodList(state: ActivityState, look: ActivityLook, onChoose: (Period) -> Unit) {
    val shape = RoundedCornerShape(MenuCorner)
    val surface = if (look.ink.luminance() < 0.5f) LightSurface else DarkSurface
    Column(
        Modifier
            .testTag(ActivityTags.MenuList)
            .widthIn(min = MenuMinWidth)
            .width(IntrinsicSize.Max)
            .background(surface, shape)
            .border(MenuOutline, look.rule, shape)
            .padding(vertical = MenuEndPadding)
            .selectableGroup(),
    ) {
        Period.entries.forEach { p ->
            val chosen = p == state.period
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MinTouch)
                    .selectable(selected = chosen, role = Role.RadioButton) { onChoose(p) }
                    .padding(horizontal = EntrySidePadding),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicText(
                    Words.menuLabel(p),
                    style = look.body.copy(color = if (chosen) look.ink else look.muted),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

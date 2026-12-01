package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Emblem
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.consoleCase
import androidx.compose.ui.res.stringResource

@Composable
internal fun sortWord(sort: HomeSort): String = stringResource(
    when (sort) {
        HomeSort.Name -> R.string.sort_name
        HomeSort.Recent -> R.string.sort_recent
        HomeSort.Project -> R.string.sort_project
        HomeSort.Server -> R.string.sort_server
    },
)

private val SIDE = 6.dp
private const val TINT = 0.06f

@Composable
internal fun HomeSortSheet(sort: HomeSort, offered: List<HomeSort>, onPick: (HomeSort) -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(R.string.sort_title)
    PopupSheet(title = title, onDismiss = onDismiss) {
        Prose(
            consoleCase(title),
            style = Lettering.caption,
            color = Hue.textDim,
        )
        Spacer(Modifier.height(8.dp))
        for (s in offered) {
            SortRow(s, ticked = s == sort, onTap = {
                onPick(s)
                onDismiss()
            })
        }
        Spacer(Modifier.height(8.dp))
        Prose(
            stringResource(R.string.sort_within_groups),
            Modifier.padding(horizontal = SIDE),
            style = Lettering.fine,
            color = Hue.textDim,
        )
    }
}

@Composable
private fun SortRow(sort: HomeSort, ticked: Boolean, onTap: () -> Unit) {
    val view = LocalView.current
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    val ground = when {
        pressed -> Hue.text.copy(alpha = TINT)
        ticked -> Hue.highlight.copy(alpha = TINT)
        else -> Color.Transparent
    }
    Row(
        // The tint and the touch target span the sheet's full content width; the 6 dp sits inside the row.
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .choiceShape(14.dp)
            .background(ground)
            .selectable(selected = ticked, interactionSource = presses, indication = null, role = Role.RadioButton) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onTap()
            }
            .padding(horizontal = SIDE),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            if (ticked) Emblem(Mark.Tick, size = 16.dp, color = Hue.highlight, stroke = 2.dp)
        }
        Spacer(Modifier.width(12.dp))
        Prose(
            sortWord(sort),
            Modifier.weight(1f),
            style = Lettering.main,
            color = if (ticked) Hue.text else Hue.textMuted,
            maxLines = 1,
        )
    }
}

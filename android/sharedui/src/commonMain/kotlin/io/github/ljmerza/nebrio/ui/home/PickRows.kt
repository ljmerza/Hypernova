package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.LocalConsole
import io.github.ljmerza.nebrio.ui.components.Mark

/** The slot's fixed width: the mark and some room before it (its height is the mark's). */
private val SLOT = 28.dp

/** The tick's size. */
private val TICK = 16.dp

/** The tick's stroke, a little heavier than the emblem's own. */
private val TICK_STROKE = 2.dp

/**
 * The end of a picker's row: a slot of one width whether or not the row is [selected], so every row's content lines
 * up (its height is fixed too); a tick against its end, centred on the slot's height, when [selected], nothing otherwise. Silent to TalkBack: the row itself says it is
 * selected. Callers in a row centre it on the row's height.
 */
@Composable
internal fun PickedMark(selected: Boolean) {
    Box(Modifier.size(SLOT, TICK), contentAlignment = Alignment.CenterEnd) {
        if (selected) {
            Emblem(
                Mark.Tick,
                size = TICK,
                color = LocalConsole.current?.live ?: Hue.highlight,
                stroke = TICK_STROKE,
            )
        }
    }
}

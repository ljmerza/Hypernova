package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.ReachChip
import io.github.ljmerza.nebrio.ui.components.SelectRow
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/**
 * The rows of "New session on" while "All servers" is shown: every paired computer with its link as the chip says it, one that
 * isn't linked greyed and not to be picked (its folders and models come from it). The phone has them in a sheet and the desktop in
 * a box under its New session button; the rows are the same ([min] is how tall each is).
 */
@Composable
fun ServerPickRows(picks: List<ServerPick>, onPick: (String) -> Unit, min: Dp = 56.dp) {
    for (p in picks) {
        SelectRow(
            onClick = { onPick(p.id) },
            onClickLabel = stringResource(Str.servers_new_on_label, p.name),
            enabled = p.enabled,
            min = min,
        ) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                Emblem(Mark.Add, size = 16.dp, color = if (p.enabled) Hue.highlightDim else Hue.textDim)
            }
            Spacer(Modifier.width(12.dp))
            Prose(p.name, style = Lettering.main, color = if (p.enabled) Hue.text else Hue.textDim, maxLines = 1, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            ReachChip(p.state, problem = p.problem)
        }
    }
}

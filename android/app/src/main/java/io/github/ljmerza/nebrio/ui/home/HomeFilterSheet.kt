package io.github.ljmerza.nebrio.ui.home

import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.consoleCase
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.theme.Lettering

/**
 * Home's filter sheet (owner, 2026-11-01), opened by the filter
 * button in Home's top bar, in the switcher's glass (ServerSwitcher.kt): its choices are HomeFilterChoices.kt's, which the
 * desktop's box draws too, then Done.
 */
@Composable
internal fun HomeFilterSheet(
    filter: HomeFilter,
    onChange: (HomeFilter) -> Unit,
    onClear: () -> Unit,
    projects: List<String>,
    agents: Boolean,
    servers: List<Pair<String, String>>?,
    onDismiss: () -> Unit,
) {
    val title = stringResource(R.string.filter_title)
    PopupSheet(title, onDismiss) {
        Prose(consoleCase(title), style = Lettering.caption, color = Hue.textDim)
        Spacer(Modifier.height(10.dp))
        HomeFilterChoices(
            filter, onChange, onClear, projects, agents, servers,
            trailing = { Button(stringResource(R.string.filter_done), onDismiss, kind = ButtonKind.Main) },
        )
    }
}

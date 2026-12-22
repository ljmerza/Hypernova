package io.github.ljmerza.nebrio.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.components.BlurredBottomOverScreens
import io.github.ljmerza.nebrio.ui.console.ConsoleTabs
import io.github.ljmerza.nebrio.ui.theme.Easing
import io.github.ljmerza.nebrio.ui.components.LocalFrost
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.ui.theme.atlasConsoleLook
import androidx.compose.ui.res.stringResource

private fun Pane.label(): Int = when (this) {
    Pane.Chats -> R.string.chats
    Pane.Past -> R.string.past
    Pane.Options -> R.string.prefs_page
}

@Composable
internal fun BottomTabs(selected: Pane, settingsDot: Boolean = false, onSelect: (Pane) -> Unit) {
    val panes = Pane.entries
    val labels = panes.map { stringResource(it.label()) }
    val marks = if (settingsDot) mapOf(Pane.Options.ordinal to stringResource(R.string.tab_update_dot)) else emptyMap()
    ConsoleTabs(
        labels = labels,
        selected = selected.ordinal,
        onSelect = { i -> panes.getOrNull(i)?.let(onSelect) },
        look = atlasConsoleLook(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
            .padding(bottom = 8.dp),
        marks = marks,
    )
}

@Composable
internal fun SettingsPageBar(visible: Boolean, onSelect: (Pane) -> Unit, modifier: Modifier = Modifier, settingsDot: Boolean = false) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = fadeOut(tween(durationMillis = Easing.UNVEIL, easing = Easing.Swift)),
    ) {
        BlurredBottomOverScreens(LocalFrost.current, Modifier.fillMaxWidth(), fade = 14.dp) {
            BottomTabs(Pane.Options, settingsDot, onSelect)
        }
    }
}

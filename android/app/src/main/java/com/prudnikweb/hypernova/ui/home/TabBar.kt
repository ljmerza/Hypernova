// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import androidx.compose.animation.AnimatedVisibility
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.BlurredBottomOverScreens
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.console.ConsoleTabs
import com.prudnikweb.hypernova.ui.theme.Motion

/**
 * The tabs with their words, where they stand at the bottom of the screen: Home's and Settings' pages' the same. The
 * Console look's (owner, 2026-11-10; ConsoleTabs): three equal boxes 48dp tall, 8dp apart, on the side margin, the chosen
 * one in reversed type. With [settingsDot], the tabs' own mark after Settings' word: an agent has a newer version
 * (docs/DECISIONS.md, "A daily look for a newer agent").
 */
@Composable
internal fun BottomTabs(selected: Tab, settingsDot: Boolean = false, onSelect: (Tab) -> Unit) {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val labels = Tab.entries.map { t ->
        when (t) {
            Tab.Sessions -> stringResource(R.string.sessions)
            Tab.History -> stringResource(R.string.history)
            Tab.Settings -> stringResource(R.string.settings)
        }
    }
    val dot = stringResource(R.string.tab_update_dot)
    ConsoleTabs(
        labels, selected.ordinal, { i -> onSelect(Tab.entries[i]) }, atlasConsoleLook(),
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = bottom + 8.dp),
        marks = if (settingsDot) mapOf(Tab.Settings.ordinal to dot) else emptyMap(),
    )
}

/**
 * The tabs over Settings' pages (owner, 2026-11-03), Settings selected. It stands outside the screens'
 * change, so it stays still between pages; arriving from Home it covers Home's own, in the same place,
 * and going back to Home it fades over the one coming in.
 */
@Composable
internal fun SettingsPageBar(visible: Boolean, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier, settingsDot: Boolean = false) {
    AnimatedVisibility(visible, modifier, enter = EnterTransition.None, exit = fadeOut(tween(Motion.REVEAL, easing = Motion.Expo))) {
        BlurredBottomOverScreens(LocalHaze.current, Modifier.fillMaxWidth(), fade = 14.dp) {
            BottomTabs(Tab.Settings, settingsDot, onSelect)
        }
    }
}

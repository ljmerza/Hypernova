// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.ui.theme.Spacing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.BlurredBottomOverScreens
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.nav.BottomNav
import com.prudnikweb.hypernova.ui.nav.NavLook
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.theme.Type

/**
 * The tabs with their words, where they stand at the bottom of the screen: Home's and Settings' pages' the same. With
 * [settingsDot], a small dot in the accent beside Settings' word: an agent has a newer version (docs/DECISIONS.md, "A daily
 * look for a newer agent"). It's drawn over the bar here, so the bar itself is as it was.
 */
@Composable
internal fun BottomTabs(selected: Tab, settingsDot: Boolean = false, onSelect: (Tab) -> Unit) {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val look = NavLook(
        active = HN.ink,
        idle = HN.inkMuted,
        highlight = HN.accent.copy(alpha = 0.14f),
        label = Type.small,
        reducedMotion = LocalMotion.current.reduced,
    )
    val labels = Tab.entries.map { t ->
        when (t) {
            Tab.Sessions -> stringResource(R.string.sessions)
            Tab.History -> stringResource(R.string.history)
            Tab.Settings -> stringResource(R.string.settings)
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = bottom + 6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            BottomNav(labels, selected.ordinal, { i -> onSelect(Tab.entries[i]) }, look, Modifier.screenSides())
            if (settingsDot) {
                // Each tab has an equal share of the bar and its word is centred in it: the dot sits just after the word's end, at its top.
                val measured = rememberTextMeasurer().measure(labels[Tab.Settings.ordinal], look.label)
                val density = LocalDensity.current
                val word = with(density) { measured.size.width.toDp() }
                val wordHeight = with(density) { measured.size.height.toDp() }
                val share = (maxWidth - Spacing.side * 2) / labels.size
                val start = Spacing.side + share * Tab.Settings.ordinal
                val x = minOf(start + share / 2 + word / 2 + 3.dp, start + share - DOT)
                val y = (NAV_HEIGHT - wordHeight) / 2
                val said = stringResource(R.string.tab_update_dot)
                Box(Modifier.offset(x, y).size(DOT).background(HN.accent, CircleShape).semantics { contentDescription = said })
            }
        }
    }
}

/** BottomNav's own height (ui/nav/BottomNav.kt): its words are centred in it. */
private val NAV_HEIGHT = 52.dp
private val DOT = 6.dp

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

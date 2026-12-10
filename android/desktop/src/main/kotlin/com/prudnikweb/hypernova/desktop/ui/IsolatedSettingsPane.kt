package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.settings.IsolatedSettings
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/** The widest the page grows, as Settings' own page. */
private val PAGE_MAX = 640.dp

/**
 * Isolated sessions' own page in Settings (owner, 2026-12-09): the shared part ([IsolatedSettings]) for [hub]'s server in
 * this window's frame, titled, with a way back ([onBack]) to Settings' own page.
 */
@Composable
internal fun IsolatedSettingsPane(hub: Station, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = PAGE_MAX).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Prose(stringResource(Str.iso_settings_title), Modifier.weight(1f).semantics { heading() }, style = Lettering.banner, color = Hue.text)
                Capsule(Ui.go_previous.text(), onClick = onBack, kind = CapsuleKind.Faint, height = 32.dp)
            }
            Spacer(Modifier.height(14.dp))
            IsolatedSettings(hub, Modifier.fillMaxWidth())
        }
    }
}

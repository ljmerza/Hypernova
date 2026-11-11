package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.term.TermEngine
import com.prudnikweb.hypernova.ui.term.TermEnginePref

/**
 * Settings → Terminal engine (testing only, with the testing checklist): **Draw terminals with
 * Ghostty**, the trial of Ghostty's terminal core in place of xterm.js (ui/term/TermEngine.kt).
 * Off by default; kept on this phone; the next terminal opened takes it.
 */
@Composable
internal fun TerminalEngineSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val engine by remember { TermEnginePref.state(context) }
    Section(stringResource(R.string.st_term_engine), modifier) {
        SwitchRow(
            stringResource(R.string.st_term_ghostty),
            engine == TermEngine.Ghostty,
            { TermEnginePref.set(context, if (it) TermEngine.Ghostty else TermEngine.Xterm) },
            detail = stringResource(R.string.st_term_ghostty_desc),
        )
    }
}

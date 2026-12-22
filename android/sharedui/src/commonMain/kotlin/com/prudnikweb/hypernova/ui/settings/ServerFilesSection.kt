package com.prudnikweb.hypernova.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.ExtraToggle
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import kotlinx.coroutines.launch

/**
 * A server's **Browse outside projects**: opening asks first, shutting doesn't, and why it matters folds out below. Draw it
 * only for a server that says which way the setting stands. The phone's page still has its own drawing of this
 * (app's OptionsTab.kt).
 */
@Composable
fun ServerFilesSection(hub: Station) {
    val words = wordsNow()
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()
    var busy by remember(hub) { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }

    fun set(value: Boolean) {
        busy = true
        scope.launch {
            try {
                hub.allowBeyondWorkspaces(value).onFailure { toast(it.message.orEmpty()) }
            } finally {
                busy = false
            }
        }
    }

    Section(words.getString(Str.prefs_documents)) {
        SwitchRow(
            title = words.getString(Str.prefs_explore_heading),
            checked = hub.computer.browseOutsideWorkspaces == true,
            onChange = { want ->
                if (!busy) {
                    if (!want) set(false)
                    else confirm(
                        AreYouSure(
                            words.getString(Str.prefs_explore_verify_heading),
                            words.getString(Str.prefs_explore_verify_under),
                            words.getString(Str.st_browse_check_action),
                            risky = true,
                        ) { set(true) },
                    )
                }
            },
            detail = words.getString(Str.prefs_explore_blurb),
        )
        ExtraToggle(words.getString(Str.reason_it_counts), open) { open = !open }
        AnimatedVisibility(open) {
            Prose(words.getString(Str.prefs_explore_reason), style = Lettering.fine, color = Hue.textMuted)
        }
    }
}

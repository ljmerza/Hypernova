package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.followsDefault
import com.prudnikweb.hypernova.data.setFollowsDefault
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.platform.stringResource
import kotlinx.coroutines.launch

/**
 * "Move sessions on Default to the newest model" for [hub]'s server (owner, 2026-12-21): a restart, of one session or with
 * Restart all, then puts a session that's on Default on what Default is now. Nothing for a server that hasn't the setting.
 */
@Composable
internal fun FollowDefaultRow(hub: Station) {
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
    var on by remember(hub) { mutableStateOf<Boolean?>(null) }
    var busy by remember(hub) { mutableStateOf(false) }
    LaunchedEffect(hub) { hub.followsDefault().onSuccess { on = it } }
    val now = on ?: return
    Panel {
        SwitchRow(stringResource(Str.ccs_follow), now, { want ->
            if (busy) return@SwitchRow
            busy = true
            scope.launch {
                hub.setFollowsDefault(want).onSuccess { on = it }.onFailure { toast(it.message.orEmpty()) }
                busy = false
            }
        }, detail = stringResource(Str.ccs_follow_does))
    }
}

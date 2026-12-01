package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.SwitchRow
import kotlinx.coroutines.launch

/**
 * A server's own **Continue after signing in** (docs/PROTOCOL.md, "After signing in again"; owner,
 * 2026-11-03: "default on"): kept on that server's daemon. An older one says it needs updating; one
 * without Claude Code has nothing to carry on.
 */
@Composable
internal fun LoginContinueRow(live: NetStation) {
    val toast = LocalFlash.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var asked by remember { mutableStateOf<Boolean?>(null) }
    val claude = live.claude
    if (claude?.present == false) return
    val name = live.computer.name.ifBlank { live.enrolment.computerName }
    val on = claude?.loginContinue
    if (on == null) {
        Banner(BannerKind.Warning, stringResource(R.string.lc_title), body = stringResource(R.string.lc_too_old, name))
        return
    }
    SwitchRow(stringResource(R.string.lc_title), asked ?: on, { want ->
        if (asked != null) return@SwitchRow
        asked = want
        scope.launch {
            live.setLoginContinue(want).onFailure { toast(it.message?.takeIf { m -> m.isNotBlank() } ?: context.getString(R.string.ag_claude_agents_err)) }
            asked = null
        }
    }, Modifier.alpha(if (asked != null) 0.6f else 1f), detail = stringResource(R.string.lc_body, name))
}

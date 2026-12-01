package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.SwitchRow
import androidx.compose.ui.res.stringResource

/**
 * A server's own "Continue after signing in" setting: when Claude Code loses its login there, the sessions it stopped
 * carry on once it's back. Nothing without Claude Code; a warning when the server is too old to have it; otherwise a
 * switch that asks the server to change it, dimmed while the change is on its way.
 */
@Composable
internal fun LoginContinueRow(live: NetStation) {
    val facts = live.claude
    if (facts != null && !facts.present) return

    val name = live.computer.name.ifBlank { live.enrolment.computerName }
    val onServer = facts?.loginContinue
    if (onServer == null) {
        Banner(
            kind = BannerKind.Warning,
            title = stringResource(R.string.lc_title),
            body = stringResource(R.string.lc_too_old, name),
        )
        return
    }

    var asked by remember(live) { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()
    val flash = LocalFlash.current
    val general = stringResource(R.string.ag_claude_agents_err)
    val waiting = asked

    SwitchRow(
        title = stringResource(R.string.lc_title),
        checked = waiting ?: onServer,
        onChange = { want ->
            if (asked == null) {
                asked = want
                scope.launch {
                    try {
                        val result = try {
                            live.setLoginContinue(want)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                        result.onFailure { flash(it.message?.takeIf { words -> words.isNotBlank() } ?: general) }
                    } finally {
                        asked = null
                    }
                }
            }
        },
        modifier = if (waiting != null) Modifier.alpha(dimmedWhileWaiting) else Modifier,
        detail = stringResource(R.string.lc_body, name),
    )
}

private const val dimmedWhileWaiting = 0.6f

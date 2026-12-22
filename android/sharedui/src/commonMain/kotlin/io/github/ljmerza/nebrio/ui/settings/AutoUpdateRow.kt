package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.ServerUpdate
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.data.serverUpdateFailedText
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.components.SwitchRow
import kotlinx.coroutines.launch

/**
 * The server section's **Update this server automatically** (docs/PROTOCOL.md, "The server's own
 * update"; owner, 2026-10-31): on unless turned off. Its line says what it does, or why this install
 * can't (a checkout, a container), what it is doing now or what failed, and the last update it installed.
 */
@Composable
internal fun AutoUpdateRow(hub: Station, update: ServerUpdate) {
    val words = wordsNow()
    val since = SharedUi.platform.clock.sinceNow()
    val toast = LocalFlash.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SwitchRow(words.getString(Str.su_title), update.auto, { want ->
        if (busy) return@SwitchRow
        busy = true
        scope.launch {
            hub.setAutoUpdate(want).onFailure { toast(it.message.orEmpty()) }
            busy = false
        }
    }, detail = autoUpdateLine(words, since, update))
}

/** The row's line: what it does (or why not here), then what it's doing, then the last update. */
internal fun autoUpdateLine(words: Strings, since: (Long) -> String, u: ServerUpdate): String {
    val now = when {
        u.state == ServerUpdate.INSTALLING && u.target != null -> words.getString(Str.su_installing, u.target)
        u.state == ServerUpdate.WAITING && u.target != null -> words.getString(Str.su_waiting, u.target)
        u.failure != null -> serverUpdateFailedText(words, u.failure)
        !u.available && u.reason != null -> words.getString(Str.su_unavailable, u.reason)
        else -> words.getString(Str.su_desc)
    }
    val last = u.last?.let {
        words.getString(Str.su_last, it.to, it.from, since(it.at))
    }
    return listOfNotNull(now, last).joinToString("\n")
}

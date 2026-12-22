package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.ServerDebug
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.components.SwitchRow
import kotlinx.coroutines.launch

/**
 * The server section's **Server debug log** (docs/PROTOCOL.md, "The server's debug log"; owner,
 * 2026-11-02): the switch and when it ends. Not the app's own logs, which have their own place: what
 * this turns on is written on the server and stays there.
 */
@Composable
internal fun ServerDebugRow(hub: Station, debug: ServerDebug) {
    val words = wordsNow()
    val dayAndTime = SharedUi.platform.clock.dayAndTime()
    val toast = LocalFlash.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SwitchRow(words.getString(Str.sd_title), debug.on, { want ->
        if (busy) return@SwitchRow
        busy = true
        scope.launch {
            hub.setServerDebug(want).onFailure { toast(it.message.orEmpty()) }
            busy = false
        }
    }, detail = serverDebugLine(words, dayAndTime, debug))
}

/** The row's line: when it ends, or what it does. */
internal fun serverDebugLine(words: Strings, dayAndTime: (Long) -> String, d: ServerDebug): String =
    if (d.on && d.until != null) words.getString(Str.sd_on, dayAndTime(d.until!!)) else words.getString(Str.sd_off)

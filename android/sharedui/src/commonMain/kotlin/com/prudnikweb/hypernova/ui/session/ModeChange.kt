package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.ModeBadge
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.launch

/**
 * A session's permission mode and the way to change it, as the session sheet's Permissions tab has it and Home's long-press
 * menu opens it (owner, 2026-11-13): Codex's two sandboxes as segments (from its next turn while one runs); Claude Code's
 * five with Auto and Bypass behind the think-twice card ([com.prudnikweb.hypernova.ui.components.ModePicker]); or, where
 * [change] is false, the mode alone with why it can't change. [Station.changeMode] changes it, and what the server says of a
 * change shows under the picker, in its words, not in a toast (the owner, 2026-11-04). [onChanged]: a change went and has
 * nothing more to say (Home's sheet closes on it; the session sheet stays open, showing the new mode).
 */
@Composable
internal fun ModeChangePart(hub: Station, s: Chat, change: Boolean, onChanged: (() -> Unit)? = null) {
    val appScope = LocalLifeScope.current
    val res = wordsNow()
    val codexNextTurn = stringResource(Str.engine_level_following_round)
    val bypassNextTurn = stringResource(Str.level_bypass_following_round)
    val changed by rememberUpdatedState(onChanged)
    // What a change said, here in the sheet: its window is over the toast's, so a toast would never be seen (the owner, 2026-11-04).
    var modeSaid by remember(s.ref) { mutableStateOf<String?>(null) }
    var modeRefused by remember(s.ref) { mutableStateOf(false) }
    fun modeChange(m: String, later: String) {
        modeSaid = null
        appScope.launch {
            hub.changeMode(s.ref, m)
                .onSuccess { nextTurn ->
                    modeRefused = false
                    modeSaid = later.takeIf { nextTurn }
                    if (!nextTurn) changed?.invoke()
                }
                .onFailure { modeRefused = true; modeSaid = it.message.orEmpty() }
        }
    }
    when {
        change && s.codex -> com.prudnikweb.hypernova.ui.components.SplitChoice(
            EngineKind.CODEX_SANDBOXES.map { it to com.prudnikweb.hypernova.ui.home.modeName(it) },
            s.permissionLevel,
            { m ->
                if (m != s.permissionLevel) modeChange(m, codexNextTurn)
            },
        )
        change -> com.prudnikweb.hypernova.ui.components.ModeChooser(
            s.permissionLevel,
            { m ->
                if (m != s.permissionLevel) modeChange(m, bypassNextTurn)
            },
            bypassAvailable = s.canSkipAsking,
        )
        else -> {
            val words = modeWords(s.permissionLevel)
            val said = res.getString(Str.facts_level_spoken, words)
            ModeBadge(s.permissionLevel, words, Modifier.padding(start = 4.dp).clearAndSetSemantics { contentDescription = said }, color = Hue.textMuted)
            Spacer(Modifier.height(6.dp))
            Prose(
                stringResource(modeFixedWhy(s)),
                style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
    modeSaid?.takeIf { it.isNotBlank() }?.let { said ->
        Spacer(Modifier.height(8.dp))
        Prose(said, style = Lettering.fine, color = if (modeRefused) Hue.alarm else Hue.textMuted, modifier = Modifier.padding(start = 4.dp))
    }
}

/**
 * Why a session's mode, model or effort can't be changed from here, as the session sheet says it: it has ended (writing in
 * it resumes it), or it's a terminal Hypernova only watches.
 */
internal fun modeFixedWhy(s: Chat): Str =
    if (s.stage == ChatStage.Over) Str.session_sheet_mode_ended else Str.session_sheet_mode_watched

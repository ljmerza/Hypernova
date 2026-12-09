package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/*
 * A rename asked for while Claude Code waits on an approval, a question or a menu (owner, 2026-12-08): the server types
 * it once that's answered, and until then the session carries the new name ([com.prudnikweb.hypernova.data.Chat.pendingName]).
 * Shown where the name shows, with a short note; nothing blocks.
 */

/** The note beside a waiting name: "renames after you answer". */
@Composable
fun pendingNameNote(): String = stringResource(Str.pending_name_note)

/** The waiting name as it's heard: "Renames to Parser fix after you answer". */
@Composable
fun pendingNameSaid(name: String): String = stringResource(Str.pending_name_said, name)

/** The waiting name, then its note, dim, in small type that wraps rather than being cut; heard as one sentence. */
@Composable
fun PendingNameLine(name: String, modifier: Modifier = Modifier) {
    val note = pendingNameNote()
    val said = pendingNameSaid(name)
    val words = buildAnnotatedString {
        append(name)
        withStyle(SpanStyle(color = Hue.textDim)) { append(" · $note") }
    }
    Prose(words, modifier.clearAndSetSemantics { contentDescription = said }, style = Lettering.fine, color = Hue.text)
}

package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.data.Why
import com.prudnikweb.hypernova.data.whyAsksOf
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

// Why it asked (IDEAS PA7): one line, the rule in mono, on the
// Always sheet and in the session sheet's Permissions tab. Never on the chat's approval card nor
// on Home (the owner: nothing more on the chat screen).

/**
 * "Why it asked: Ask rule `Bash(python:*)` overrides auto mode for this command." [label]: lead with
 * "Why it asked:" (off under a seam that already says it). The daemon's own reading ends
 * "· Hypernova's reading".
 */
@Composable
internal fun WhyLine(why: Why, modifier: Modifier = Modifier, label: Boolean = true) {
    val lead = stringResource(Str.why_label)
    val reading = stringResource(Str.why_hypernova)
    val mono = Lettering.code.let { SpanStyle(fontFamily = it.fontFamily, fontWeight = it.fontWeight, fontSize = it.fontSize, color = Hue.highlight) }
    val text = buildAnnotatedString {
        if (label) withStyle(SpanStyle(color = Hue.textDim)) { append("$lead ") }
        for (s in why.spans()) if (s.mono) withStyle(mono) { append(s.text) } else append(s.text)
        if (why.hypernovas) withStyle(SpanStyle(color = Hue.textDim)) { append(" · $reading") }
    }
    Prose(text, modifier, style = Lettering.fine, color = Hue.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/**
 * The Permissions tab's "Why it asked", while fewer than two tool asks wait (with two or more,
 * "Asks waiting" says why under each): the waiting ask's command and why, and Claude Code's own
 * dialog in the terminal's. Nothing when none says why.
 */
@Composable
internal fun WhyAskedPart(hub: Station, s: Chat) {
    val dialog = s.dialog?.permission?.takeIf { TerminalAsk.of(s) != null }
    val asks = whyAsksOf(hub.waitingAsks(s.ref), dialog)
    if (asks.isEmpty()) return
    Column {
        Spacer(Modifier.height(14.dp))
        ThinRule(Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Prose(consoleCase(stringResource(Str.why_seam)), style = Lettering.caption, color = Hue.textDim)
        Spacer(Modifier.height(8.dp))
        for (a in asks) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Prose(if (a.tool == "Bash") "$" else "›", style = Lettering.code, color = Hue.caution)
                Spacer(Modifier.width(8.dp))
                Prose(
                    if (a.tool == "Bash" || a.tool.isBlank()) a.text else "${a.tool}: ${a.text}", style = Lettering.code, color = Hue.text,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
            }
            WhyLine(a.why, Modifier.padding(start = 16.dp, bottom = 4.dp), label = false)
        }
    }
}

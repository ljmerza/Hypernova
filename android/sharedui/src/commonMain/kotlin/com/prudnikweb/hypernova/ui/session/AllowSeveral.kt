package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.wordsNow

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Plural
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.data.Why
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.AffirmDialog
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.launch

// "Allow these N" (IDEAS PA6; docs/PROTOCOL.md, "Approvals"): when one session has several asks
// waiting (parallel agents), the session sheet's Permissions tab lists each command and allows them
// all with one confirmation. Only Allow: a deny stays one at a time, on its card in the chat.
// Nothing here is on the chat screen itself (the owner: nothing more on the chat screen).

/** One ask in the list: its command (or a tool's one line), the agent that asks if not the main one, and why it asked. */
internal data class SeveralAsk(val id: String, val tool: String, val text: String, val agent: String?, val why: Why? = null)

/** What the part shows: the tool asks it can allow, oldest first, and how many other asks wait (questions, plans). */
internal data class Several(val asks: List<SeveralAsk>, val others: Int)

/**
 * The session's waiting asks as the part shows them, or null when there aren't two tool asks to
 * allow together: a question or a plan needs its own answer, so it never counts.
 */
internal fun severalOf(waiting: List<PermitRecord>): Several? {
    val tools = waiting.filter { it.category == "call" }.sortedBy { it.madeTime }
    if (tools.size < 2) return null
    return Several(
        tools.map { a ->
            val text = a.toolArgs["command"]?.takeIf { it.isNotBlank() } ?: a.gist.removePrefix("${a.function}: ").ifBlank { a.function }
            SeveralAsk(a.ref, a.function, text, a.workerCaption ?: a.workerRef?.let { "" }, a.why)
        },
        waiting.size - tools.size,
    )
}

/** The Permissions tab's "Allow these N": nothing while fewer than two tool asks wait. */
@Composable
internal fun AllowSeveralPart(hub: Station, s: Chat) {
    val several = severalOf(hub.waitingAsks(s.ref)) ?: return
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    val res = wordsNow()
    var confirm by remember { mutableStateOf<List<String>?>(null) }
    val n = several.asks.size
    Column {
        Spacer(Modifier.height(14.dp))
        ThinRule(Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Prose(consoleCase(stringResource(Str.several_seam)), style = Lettering.caption, color = Hue.textDim, modifier = Modifier.weight(1f))
            Prose("$n", style = Lettering.codeSmall, color = Hue.caution, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        for (a in several.asks) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Prose(if (a.tool == "Bash") "$" else "›", style = Lettering.code, color = Hue.caution)
                Spacer(Modifier.width(8.dp))
                // Whole, never cut: Allow is only ever beside the whole command ("Rules that stand").
                Prose(
                    if (a.tool == "Bash") a.text else "${a.tool}: ${a.text}", style = Lettering.code, color = Hue.text,
                    modifier = Modifier.weight(1f),
                )
                if (a.agent != null) {
                    Spacer(Modifier.width(8.dp))
                    Prose(
                        a.agent.ifBlank { stringResource(Str.worker_caption) }, style = Lettering.codeSmall, color = Hue.textDim,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 110.dp)
                            .choiceShape(8.dp)
                            .background(Hue.text.copy(alpha = 0.06f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            // Why it asked, under its command (WhyAsked.kt).
            if (a.why != null) WhyLine(a.why, Modifier.padding(start = 16.dp, bottom = 4.dp), label = false)
        }
        if (several.others > 0) {
            Spacer(Modifier.height(4.dp))
            Prose(stringResource(Str.several_more), style = Lettering.fine, color = Hue.textDim)
        }
        Spacer(Modifier.height(10.dp))
        Button(
            pluralStringResource(Plural.several_allow, n, n), { confirm = several.asks.map { it.id } },
            Modifier.fillMaxWidth(), kind = ButtonKind.Main,
        )
    }
    val ids = confirm
    AffirmDialog(
        visible = ids != null,
        title = pluralStringResource(Plural.several_q, ids?.size ?: n, ids?.size ?: n),
        body = stringResource(Str.several_body),
        confirm = pluralStringResource(Plural.several_allow, ids?.size ?: n, ids?.size ?: n),
        onConfirm = {
            confirm = null
            // The asks shown when Allow was tapped, not any that came in since.
            if (ids != null) appScope.launch { hub.allowSeveral(s.ref, ids).onFailure { toast(it.message ?: res.getString(Str.fault_verdict)) } }
        },
        onDismiss = { confirm = null },
    )
}

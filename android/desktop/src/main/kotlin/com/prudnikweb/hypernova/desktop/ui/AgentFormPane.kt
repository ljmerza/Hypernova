package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.settings.SettingsFormList
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.settings.rememberSettingsForm
import com.prudnikweb.hypernova.ui.platform.stringResource

/** The widest the form grows. */
private val FORM_MAX = 720.dp

/**
 * Every one of [agent]'s settings on [hub]: the phone's own form in this window's frame, titled for the agent with a
 * way back ([onBack]). What runs code or loosens something asks the phone's one-tap question; the form's notices are
 * said under the title. A setting with a screen of its own does nothing here yet.
 */
@Composable
internal fun AgentFormPane(hub: Station, agent: String, onBack: () -> Unit) {
    var question by remember(hub, agent) { mutableStateOf<AreYouSure?>(null) }
    var notice by remember(hub, agent) { mutableStateOf<String?>(null) }
    val form = rememberSettingsForm(hub, agent, confirm = { question = it }, toast = { notice = it })
    val title = stringResource(if (agent == AgentSettingsReply.CODEX) Str.sf_title_codex else Str.sf_title_claude)

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = FORM_MAX).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Prose(title, Modifier.weight(1f).semantics { heading() }, style = Lettering.banner, color = Hue.text)
                Capsule(Ui.go_previous.text(), onClick = onBack, kind = CapsuleKind.Faint, height = 32.dp)
            }
            notice?.let { words ->
                Spacer(Modifier.height(6.dp))
                Prose(words, style = Lettering.fine, color = Hue.textMuted)
            }
            Spacer(Modifier.height(14.dp))
            SettingsFormList(form, onScreen = {}, modifier = Modifier.fillMaxWidth())
        }
    }

    question?.let { q ->
        ConfirmModal(
            title = q.heading,
            body = q.mainText,
            confirm = q.intent,
            onConfirm = {
                question = null
                q.onYes()
            },
            onDismiss = { question = null },
            danger = q.risky,
        )
    }
}

/** Settings' way in to each agent's full settings form: [onOpen] is given the agent's name on the wire. */
@Composable
internal fun AgentFormLinks(onOpen: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Ribbon(stringResource(Str.sf_row))
        Spacer(Modifier.height(8.dp))
        FrostedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Prose(stringResource(Str.sf_row_body), style = Lettering.fine, color = Hue.text)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Capsule(stringResource(Str.sf_title_claude), onClick = { onOpen(AgentSettingsReply.CLAUDE) }, kind = CapsuleKind.Neutral, height = 36.dp)
                    Capsule(stringResource(Str.sf_title_codex), onClick = { onOpen(AgentSettingsReply.CODEX) }, kind = CapsuleKind.Neutral, height = 36.dp)
                }
            }
        }
    }
}

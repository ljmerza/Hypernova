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
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.settings.SettingsFormList
import com.prudnikweb.hypernova.ui.settings.rememberSettingsForm
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * Every one of an agent's settings on the desktop: the phone's form, in this window's frame. What runs code or loosens something asks
 * the same plain one-tap question as on the phone, since neither has a fingerprint here. A setting with a screen
 * of its own says which, and those screens aren't on the desktop yet (docs/PLATFORMS.md).
 */
@Composable
internal fun AgentFormPane(hub: Station, agent: String, onBack: () -> Unit) {
    var asking by remember { mutableStateOf<AreYouSure?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val form = rememberSettingsForm(hub, agent, confirm = { asking = it }, toast = { notice = it })
    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Prose(
                    stringResource(if (agent == AgentSettingsReply.CODEX) Str.sf_title_codex else Str.sf_title_claude),
                    Modifier.weight(1f).semantics { heading() },
                    style = Lettering.banner,
                )
                Capsule(Ui.back.text(), onBack, kind = CapsuleKind.Faint, height = 32.dp)
            }
            notice?.let {
                Spacer(Modifier.height(6.dp))
                Prose(it, style = Lettering.fine, color = Hue.textMuted)
            }
            Spacer(Modifier.height(12.dp))
            SettingsFormList(form, onScreen = {}, modifier = Modifier.fillMaxWidth())
        }
    }
    asking?.let { c ->
        ConfirmModal(
            c.heading,
            c.mainText,
            c.intent,
            onConfirm = {
                asking = null
                c.onYes()
            },
            onDismiss = { asking = null },
            danger = c.risky,
        )
    }
}

/** Settings' way in: one for each agent. */
@Composable
internal fun AgentFormLinks(onOpen: (String) -> Unit) {
    Ribbon(stringResource(Str.sf_row))
    Spacer(Modifier.height(10.dp))
    FrostedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Prose(stringResource(Str.sf_row_body), style = Lettering.fine)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Capsule(stringResource(Str.sf_title_claude), { onOpen(AgentSettingsReply.CLAUDE) }, kind = CapsuleKind.Neutral, height = 36.dp)
                Capsule(stringResource(Str.sf_title_codex), { onOpen(AgentSettingsReply.CODEX) }, kind = CapsuleKind.Neutral, height = 36.dp)
            }
        }
    }
}

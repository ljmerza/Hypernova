package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.LocalConfirm
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.AskBeforeTabs
import com.prudnikweb.hypernova.ui.components.NavRow
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.screenBottom

/** The phone's frame for the form (the parts: :sharedui's ui.settings). [onScreen]: a setting with a screen of its own. */
@Composable
fun AgentFormScreen(hub: Station, agent: String, onBack: () -> Unit, onScreen: (String) -> Unit) {
    val context = LocalContext.current
    val bottom = screenBottom()
    val form = rememberSettingsForm(hub, agent, LocalConfirm.current, LocalToast.current)
    val confirm = LocalConfirm.current
    /** Leaving loses what's typed and not saved, so it asks first, as the JSON tab does. */
    fun leaving(go: () -> Unit) {
        if (!form.dirty) return go()
        confirm(AreYouSure(context.getString(R.string.raw_discard_title), context.getString(R.string.raw_discard_body), context.getString(R.string.raw_discard_action), risky = true) { go() })
    }
    AskBeforeTabs { go -> leaving(go) }
    BackHandler(enabled = form.dirty) { leaving(onBack) }
    // In the kit's look (docs/DESIGN.md, "The kit"): its pieces and what's still the older kit inside draw in it.
    KitScreen {
    ScreenScaffold(
        sourceKey = "agent-form:$agent",
        title = stringResource(if (agent == AgentSettingsReply.CODEX) R.string.sf_title_codex else R.string.sf_title_claude),
        subtitle = hub.computer.name,
        onBack = { leaving(onBack) },
    ) { top, source ->
        SettingsFormList(
            form,
            onScreen = { screen -> leaving { onScreen(screen) } },
            modifier = Modifier.fillMaxSize().then(source),
            contentPadding = screenPadding(top = top, bottom = bottom + 32.dp),
        )
    }
    }
}

/** The one row on an agent's settings screen that opens the form. */
@Composable
internal fun AllSettingsRow(onClick: () -> Unit) {
    ListRow(stringResource(R.string.sf_row), detail = stringResource(R.string.sf_row_body), onClick = onClick)
}

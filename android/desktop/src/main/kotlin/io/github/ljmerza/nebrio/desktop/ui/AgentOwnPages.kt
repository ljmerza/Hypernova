@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.AgentSettingsReply
import io.github.ljmerza.nebrio.data.McpFolder
import io.github.ljmerza.nebrio.data.Mcp
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.hasClaude
import io.github.ljmerza.nebrio.desktop.Shell
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.Card
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.components.MenuBox
import io.github.ljmerza.nebrio.ui.components.MenuRow
import io.github.ljmerza.nebrio.ui.components.PageFrame
import io.github.ljmerza.nebrio.ui.components.RadioRow
import io.github.ljmerza.nebrio.ui.components.Ribbon
import io.github.ljmerza.nebrio.ui.components.ThinRule
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.components.pageBottom
import io.github.ljmerza.nebrio.ui.console.ConsoleFact
import io.github.ljmerza.nebrio.ui.mcp.AgentSettingsFailure
import io.github.ljmerza.nebrio.ui.mcp.mcpScopeWord
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.settings.AgentVersionPart
import io.github.ljmerza.nebrio.ui.settings.EnvAdd
import io.github.ljmerza.nebrio.ui.settings.EnvEdit
import io.github.ljmerza.nebrio.ui.settings.EnvFileTrouble
import io.github.ljmerza.nebrio.ui.settings.EnvUndoRow
import io.github.ljmerza.nebrio.ui.settings.EnvVars
import io.github.ljmerza.nebrio.ui.settings.RawState
import io.github.ljmerza.nebrio.ui.settings.RawText
import io.github.ljmerza.nebrio.ui.settings.SaidMark
import io.github.ljmerza.nebrio.ui.settings.SkillCard
import io.github.ljmerza.nebrio.ui.settings.SkillDetail
import io.github.ljmerza.nebrio.ui.settings.SkillSource
import io.github.ljmerza.nebrio.ui.settings.SkillsIntro
import io.github.ljmerza.nebrio.ui.settings.agentFolderName
import io.github.ljmerza.nebrio.ui.settings.rawStateWords
import io.github.ljmerza.nebrio.ui.settings.rememberEnvState
import io.github.ljmerza.nebrio.ui.settings.rememberRawState
import io.github.ljmerza.nebrio.ui.settings.rememberSkillsState
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/*
 * An agent's own pages in this window's Settings: Version with the ways to MCP servers, Plugins (DeskExtensionPages.kt), Skills,
 * Environment variables and the raw settings files. What they fetch, change and ask is the phone's (ui/settings in :sharedui); how they're laid out is this window's:
 * list and file beside each other from [WIDE] of the page's width up.
 */

/** The names of these pages in [Shell.settingsPage]: "agent:claude", "agent:claude:skills", and so on. */
internal const val AGENT_PAGE = "agent:"

internal val WIDE = 900.dp
private val PAGE_WIDEST = 1200.dp
private val FILES_WIDTH = 340.dp

private fun agentsOf(hub: Station): List<String> = listOfNotNull(
    AgentSettingsReply.CLAUDE.takeIf { hub.hasClaude },
    AgentSettingsReply.CODEX.takeIf { hub.codex?.present == true },
)

/** Settings' rows for the agents [hub]'s server has. */
@Composable
internal fun DeskAgentRows(shell: Shell, hub: Station) {
    val agents = agentsOf(hub)
    if (agents.isEmpty()) return
    Spacer(Modifier.height(16.dp))
    KitScreen {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Ribbon(Ui.desk_agent_pages.text())
            for (agent in agents) {
                val codex = agent == AgentSettingsReply.CODEX
                ListRow(
                    stringResource(if (codex) Str.engine_worker_codex else Str.engine_worker_claude),
                    Modifier.fillMaxWidth(),
                    detail = if (codex) Ui.desk_agent_codex_row.text() else Ui.desk_agent_claude_row.text(),
                    onClick = { shell.settingsPage = AGENT_PAGE + agent },
                )
            }
        }
    }
}

/** The agent's page called [page], or one of the three it leads to. */
@Composable
internal fun DeskAgentPage(shell: Shell, hub: Station?, page: String, onBack: () -> Unit) {
    val agent = page.removePrefix(AGENT_PAGE).substringBefore(':')
    val part = page.removePrefix(AGENT_PAGE).substringAfter(':', "")
    if (hub == null || agent !in agentsOf(hub)) {
        LaunchedEffect(page) { onBack() }
        return
    }
    val up = { shell.settingsPage = AGENT_PAGE + agent }
    key(hub, agent, part) {
        when (part) {
            "mcp" -> DeskMcpPages(hub, agent, up)
            "plugins" -> DeskPluginPages(hub, agent, up)
            "skills" -> SkillsPage(hub, agent, up)
            "env" -> EnvPage(hub, agent, up)
            "raw" -> RawPage(hub, agent, up)
            else -> AgentOverview(shell, hub, agent, onBack)
        }
    }
}

/** [content] with Escape calling [onStep], one step back, wherever in it the keys are. */
@Composable
internal fun EscapeSteps(onStep: () -> Unit, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    val focus = remember { FocusRequester() }
    var held by remember { mutableStateOf(false) }
    val step by rememberUpdatedState(onStep)
    // Escape reaches the page only while the keys are in it: they come back when what had them goes.
    LaunchedEffect(held) {
        if (!held) {
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .focusRequester(focus)
            .onFocusChanged { held = it.hasFocus }
            .onPreviewKeyEvent { e ->
                if (e.key == Key.Escape && e.type == KeyEventType.KeyDown) {
                    step()
                    true
                } else false
            }
            .focusable(),
        content = content,
    )
}

/** A page titled [title] with Back, where Back and Escape both call [onStep]: one step back. [content] is told whether there's room for two panes. */
@Composable
private fun StepPage(hub: Station, title: String, onStep: () -> Unit, content: @Composable (wide: Boolean) -> Unit) {
    val step by rememberUpdatedState(onStep)
    EscapeSteps(onStep) {
        val wide = maxWidth >= WIDE
        CompositionLocalProvider(LocalDeskPageMax provides PAGE_WIDEST) {
            KitScreen {
                PageFrame("agent-own-page", title, { step() }, hub.computer.name) { top, _ ->
                    Box(Modifier.fillMaxSize().padding(top = top)) { content(wide) }
                }
            }
        }
    }
}

/** A column that scrolls by itself, its rows 10 dp apart. */
@Composable
private fun Pane(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = pageBottom()), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/** A mark with its words on hover. */
private val HoverMark: SaidMark = { words, mark ->
    TooltipArea(tooltip = { Tip(words) }, delayMillis = 500) { mark() }
}

/** The folder looked from, as a button with its folders in a box under it. [ask] runs before the box opens. */
@Composable
private fun FolderBox(folders: List<McpFolder>, chosen: String, ask: (go: () -> Unit) -> Unit, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { bounds = it.boundsInWindow() }) {
        Card(Modifier.fillMaxWidth(), onClick = { ask { open = true } }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Prose(stringResource(Str.mcp_folder), Modifier.weight(1f), style = Lettering.main, color = Hue.text)
                Prose(agentFolderName(folders, chosen), style = Lettering.codeSmall, color = Hue.text)
                Emblem(Mark.Caret, color = Hue.textDim)
            }
        }
    }
    if (open) {
        MenuBox(MenuAnchor.Under(bounds), { open = false }, pane = stringResource(Str.mcp_folder_pick)) {
            for (f in folders) {
                MenuRow(agentFolderName(folders, f.id), { open = false; onPick(f.id) }, ticked = f.id == chosen)
            }
        }
    }
}

// ─── The agent's page ───────────────────────────────────────────────────────

@Composable
private fun AgentOverview(shell: Shell, hub: Station, agent: String, onBack: () -> Unit) {
    val codex = agent == AgentSettingsReply.CODEX
    StepPage(hub, stringResource(if (codex) Str.as_title_codex else Str.as_title_claude), onBack) { wide ->
        val version: @Composable ColumnScope.() -> Unit = {
            Ribbon(stringResource(Str.av_section))
            SelectionContainer {
                AgentVersionPart(hub, agent) { label, value, color, body ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        ConsoleFact(label, value, kitLook(), tone = color)
                        if (body != null) Prose(body, Modifier.padding(top = 4.dp), Lettering.fine, Hue.textDim)
                    }
                }
            }
        }
        val pages: @Composable ColumnScope.() -> Unit = {
            fun open(part: String) {
                shell.settingsPage = "$AGENT_PAGE$agent:$part"
            }
            Ribbon(stringResource(Str.as_extensions))
            ListRow(stringResource(Str.as_mcp), Modifier.fillMaxWidth(), detail = stringResource(Str.as_mcp_manage), onClick = { open("mcp") })
            ListRow(stringResource(Str.as_plugins), Modifier.fillMaxWidth(), detail = stringResource(Str.as_plugins_manage), onClick = { open("plugins") })
            ListRow(stringResource(Str.as_skills), Modifier.fillMaxWidth(), detail = stringResource(Str.as_skills_manage), onClick = { open("skills") })
            ListRow(stringResource(Str.env_title), Modifier.fillMaxWidth(), detail = stringResource(Str.env_row), onClick = { open("env") })
            if (!codex) ListRow(stringResource(Str.raw_title), Modifier.fillMaxWidth(), detail = Ui.desk_agent_raw_row.text(), onClick = { open("raw") })
        }
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Pane(Modifier.weight(1f), version)
                Pane(Modifier.weight(1f), pages)
            }
        } else {
            Pane(Modifier.fillMaxWidth()) {
                version()
                pages()
            }
        }
    }
}

// ─── Skills ─────────────────────────────────────────────────────────────────

@Composable
private fun SkillsPage(hub: Station, agent: String, onBack: () -> Unit) {
    val state = rememberSkillsState(hub, agent)
    var chosen by remember { mutableStateOf<String?>(null) }
    val data = state.reply?.getOrNull()
    val open = data?.skills?.firstOrNull { it.name == chosen }
    val title = stringResource(if (state.codex) Str.sk_title_codex else Str.sk_title_claude)
    StepPage(hub, title, { if (open != null) chosen = null else onBack() }) { wide ->
        val list: @Composable (Modifier) -> Unit = { modifier ->
            Pane(modifier) {
                val r = state.reply
                when {
                    r == null -> BusyLine(stringResource(Str.pulling), Modifier.padding(vertical = 8.dp))
                    r.isFailure -> AgentSettingsFailure(r.exceptionOrNull(), stringResource(Str.sk_err)) { state.again() }
                    else -> {
                        val got = r.getOrThrow()
                        SkillsIntro(state.codex)
                        if (!state.codex) FolderBox(got.folders, state.folder, { it() }) { chosen = null; state.folder = it }
                        state.trouble?.let { Prose(it, style = Lettering.fine, color = Hue.caution) }
                        if (got.skills.isEmpty()) Prose(stringResource(Str.sk_none), style = Lettering.main, color = Hue.textMuted)
                        for ((from, rows) in got.skills.groupBy { it.source ?: "" }) {
                            SkillSource(from)
                            SkillCard(state, rows, chosen.takeIf { wide }) { chosen = it.name }
                        }
                    }
                }
            }
        }
        val detail: @Composable () -> Unit = {
            if (open != null) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        // In a narrow window the details are in the list's place, so a pick gives it back.
                        SkillDetail(open, data.states, onSame = { if (!wide) chosen = null }) {
                            if (!wide) chosen = null
                            state.pick(open, it)
                        }
                    }
                }
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                list(Modifier.weight(1f))
                Pane(Modifier.weight(1f)) {
                    if (open != null) detail()
                    else if (data?.skills?.isNotEmpty() == true) Prose(Ui.desk_skill_pick.text(), style = Lettering.fine, color = Hue.textDim)
                }
            }
        } else if (open != null) {
            Pane(Modifier.fillMaxWidth()) { detail() }
        } else {
            list(Modifier.fillMaxSize())
        }
    }
}

// ─── Environment variables ──────────────────────────────────────────────────

@Composable
private fun EnvPage(hub: Station, agent: String, onBack: () -> Unit) {
    val state = rememberEnvState(hub, agent)
    /** The variable whose value is being changed: its file and its name. */
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    val data = state.reply?.getOrNull()
    val edited = data?.vars?.firstOrNull { it.scope to it.name == editing }
    StepPage(hub, stringResource(Str.env_title), { if (edited != null) editing = null else onBack() }) { wide ->
        val form: @Composable () -> Unit = {
            if (data != null) Card(Modifier.fillMaxWidth()) {
                if (edited == null) {
                    EnvAdd(state, data)
                } else {
                    Column(Modifier.padding(vertical = 10.dp)) {
                        // Beside the list the way out is a button; in a narrow window it's Back.
                        val cancel: @Composable () -> Unit = { if (wide) Button(stringResource(Str.abort), { editing = null }, kind = ButtonKind.Quiet) }
                        EnvEdit(edited, beside = cancel) { value ->
                            editing = null
                            state.save(edited, value)
                        }
                    }
                }
            }
        }
        val list: @Composable (Modifier) -> Unit = { modifier ->
            Pane(modifier) {
                Prose(stringResource(if (state.codex) Str.env_when_codex else Str.env_when_claude), style = Lettering.fine, color = Hue.textMuted)
                val r = state.reply
                when {
                    r == null -> BusyLine(stringResource(Str.pulling), Modifier.padding(vertical = 8.dp))
                    r.isFailure -> AgentSettingsFailure(r.exceptionOrNull(), stringResource(Str.env_err)) { state.again() }
                    else -> {
                        val got = r.getOrThrow()
                        if (!state.codex) FolderBox(got.folders, state.folder, { it() }) { editing = null; state.folder = it }
                        got.undo?.let { EnvUndoRow(state, it) }
                        for (f in got.files) {
                            if (!f.changeable) EnvFileTrouble(f.where)
                        }
                        state.trouble?.let { Prose(it, style = Lettering.fine, color = Hue.caution) }
                        Card(Modifier.fillMaxWidth()) {
                            Column {
                                EnvVars(state, got, HoverMark) { editing = it.scope to it.name }
                                if (!wide) {
                                    ThinRule(Modifier.fillMaxWidth())
                                    EnvAdd(state, got)
                                }
                            }
                        }
                        if (state.busy) BusyLine(stringResource(Str.as_saving), Modifier)
                    }
                }
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                list(Modifier.weight(1f))
                Pane(Modifier.weight(1f)) { form() }
            }
        } else if (edited != null) {
            Pane(Modifier.fillMaxWidth()) { form() }
        } else {
            list(Modifier.fillMaxSize())
        }
    }
}

// ─── The raw files ──────────────────────────────────────────────────────────

private val SCOPES = listOf(Mcp.USER, Mcp.PROJECT, Mcp.LOCAL)

@Composable
private fun RawPage(hub: Station, agent: String, onBack: () -> Unit) {
    val state = rememberRawState(hub, agent)
    StepPage(hub, stringResource(Str.raw_title), { state.leaving(onBack) }) { wide ->
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Pane(Modifier.width(FILES_WIDTH)) {
                    for (s in SCOPES) RadioRow(stringResource(mcpScopeWord(s)), s == state.where, { state.show(s) }, Modifier.fillMaxWidth())
                    RawFolder(state)
                    RawAbout(state)
                    if (state.file?.getOrNull()?.text != null) RawSave(state)
                }
                Pane(Modifier.weight(1f)) {
                    RawFetch(state)
                    RawShown(state)
                }
            }
        } else {
            Pane(Modifier.fillMaxWidth()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in SCOPES) Button(stringResource(mcpScopeWord(s)), { state.show(s) }, kind = if (s == state.where) ButtonKind.Main else ButtonKind.Quiet)
                }
                RawFolder(state)
                RawFetch(state)
                RawAbout(state)
                RawShown(state)
                if (state.file?.getOrNull()?.text != null) RawSave(state)
            }
        }
    }
}

/** The project whose file it is, for the two files that are a folder's. */
@Composable
private fun RawFolder(state: RawState) {
    if (state.where == Mcp.USER) return
    FolderBox(state.file?.getOrNull()?.folders.orEmpty(), state.folder, state::leaving, state::lookFrom)
}

/** While the file is fetched, or why it can't be shown. */
@Composable
private fun RawFetch(state: RawState) {
    val r = state.file
    val data = r?.getOrNull()
    when {
        r == null -> BusyLine(stringResource(Str.pulling), Modifier.padding(vertical = 8.dp))
        r.isFailure -> AgentSettingsFailure(r.exceptionOrNull(), stringResource(Str.raw_err)) { state.again() }
        data?.text == null -> Prose(rawStateWords(data), style = Lettering.fine, color = Hue.caution)
    }
}

/** What's known of the file, and what can be done to it as a whole. */
@Composable
private fun RawAbout(state: RawState) {
    val data = state.file?.getOrNull()?.takeIf { it.text != null } ?: return
    data.undo?.let { ListRow(stringResource(Str.as_undo_row), detail = stringResource(Str.raw_undo_body), onClick = { state.undo() }) }
    SelectionContainer { Prose(data.where, style = Lettering.codeSmall, color = Hue.textMuted) }
    if (data.hidden > 0) Prose(pluralStringResource(Plural.raw_hidden, data.hidden, data.hidden, data.placeholder), style = Lettering.fine, color = Hue.textDim)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(stringResource(Str.raw_collapse_all), { state.collapseAll() }, kind = ButtonKind.Quiet)
        Button(stringResource(Str.raw_expand_all), { state.expandAll() }, kind = ButtonKind.Quiet)
    }
}

/** The text, and why folding is off or where it stops being JSON. */
@Composable
private fun RawShown(state: RawState) {
    if (state.file?.getOrNull()?.text == null) return
    state.plainBecause?.let { Prose(stringResource(Str.raw_no_fold, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
        ?: state.stops?.let { Prose(stringResource(Str.raw_bad_at, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
    RawText(state, HoverMark)
}

/** What the server said of a save, then Save and Reopen. */
@Composable
private fun RawSave(state: RawState) {
    val data = state.file?.getOrNull() ?: return
    state.trouble?.let { Prose(it, style = Lettering.fine, color = Hue.caution) }
    if (state.saving) BusyLine(stringResource(Str.as_saving), Modifier)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(stringResource(Str.raw_save), { state.save(data.hash) }, kind = ButtonKind.Main, enabled = state.dirty && !state.saving)
        Button(stringResource(Str.raw_reopen), { state.reopen() }, kind = ButtonKind.Quiet)
    }
    Prose(stringResource(Str.raw_note), style = Lettering.fine, color = Hue.textDim)
}

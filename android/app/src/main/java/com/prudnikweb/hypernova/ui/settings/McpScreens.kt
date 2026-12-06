@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.mcp.AgentSettingsFailure
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.AreYouSure
import android.content.Context
import com.prudnikweb.hypernova.ui.components.EntryCaption
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.LocalAffirm
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.ui.mcp.McpAnnotationLines
import com.prudnikweb.hypernova.data.McpFolder
import com.prudnikweb.hypernova.data.McpForm
import com.prudnikweb.hypernova.data.McpList
import com.prudnikweb.hypernova.data.McpLive
import com.prudnikweb.hypernova.data.McpLiveReply
import com.prudnikweb.hypernova.data.McpLiveTool
import com.prudnikweb.hypernova.ui.mcp.McpLiveToolSheet
import com.prudnikweb.hypernova.data.McpLogin
import com.prudnikweb.hypernova.ui.mcp.McpLoginSheet
import com.prudnikweb.hypernova.data.McpPair
import com.prudnikweb.hypernova.data.McpParam
import com.prudnikweb.hypernova.data.McpRow
import com.prudnikweb.hypernova.data.McpServer
import com.prudnikweb.hypernova.data.McpSetup
import com.prudnikweb.hypernova.data.McpThing
import com.prudnikweb.hypernova.data.McpTool
import com.prudnikweb.hypernova.data.McpFacts
import com.prudnikweb.hypernova.ui.mcp.McpToolRow
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.Ribbon
import androidx.annotation.StringRes
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.id
import com.prudnikweb.hypernova.data.mcpAdd
import com.prudnikweb.hypernova.data.mcpApproval
import com.prudnikweb.hypernova.data.mcpEdit
import com.prudnikweb.hypernova.data.mcpList
import com.prudnikweb.hypernova.data.mcpLive
import com.prudnikweb.hypernova.data.mcpLogin
import com.prudnikweb.hypernova.data.mcpLoginCancel
import com.prudnikweb.hypernova.data.mcpLoginFinish
import com.prudnikweb.hypernova.data.mcpLogout
import com.prudnikweb.hypernova.data.mcpReconnect
import com.prudnikweb.hypernova.data.mcpRemove
import com.prudnikweb.hypernova.data.mcpResetChoices
import com.prudnikweb.hypernova.ui.mcp.mcpScopeWord
import com.prudnikweb.hypernova.data.mcpServer
import com.prudnikweb.hypernova.ui.mcp.mcpStatusColor
import com.prudnikweb.hypernova.ui.mcp.mcpStatusWord
import com.prudnikweb.hypernova.data.mcpToggle
import com.prudnikweb.hypernova.ui.mcp.mcpToolMark
import com.prudnikweb.hypernova.data.mcpTools
import com.prudnikweb.hypernova.data.mcpUndo
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import com.prudnikweb.hypernova.ui.components.screenSides
import androidx.compose.ui.res.stringResource

// ─── Room ───────────────────────────────────────────────────────────────────
// Every size here is this file's own choice for the Console look on a narrow phone.

/** Room between two items of a screen. */
private val MzItemGap = 10.dp

/** Room above a section heading. */
private val MzSeamGap = 22.dp

/** Room between two things inside one box. */
private val MzInnerGap = 6.dp

/** Room between buttons of a row of them. */
private val MzButtonGap = 8.dp

/** Room between a row's words and what is at its end. */
private val MzEndGap = 10.dp

/** Room above a form's label. */
private val MzLabelGap = 18.dp

/** What a screen leaves under its last item beyond [screenBottom]. */
private val MzTail = 32.dp

/** A tap target's least height. */
private val MzTapHeight = 48.dp

// ─── Small shared pieces ────────────────────────────────────────────────────

/** An answer and the request it answers, so a screen can tell an answer still coming from one that came. */
private class MzGot<T>(val ask: Any, val result: Result<T>)

/** A failure's message when it isn't blank, else [fallback]. */
private fun Throwable?.mzSaid(fallback: String): String = this?.message?.takeIf { it.isNotBlank() } ?: fallback

/** The parts that are there, joined by a middle dot. */
private fun mzJoin(vararg parts: String?): String = parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")

/** Small, dim words. */
@Composable
private fun MzDim(text: String, modifier: Modifier = Modifier) {
    Prose(text, modifier, Lettering.fine, Hue.textDim)
}

/** Trouble words. */
@Composable
private fun MzTroubleLine(text: String, modifier: Modifier = Modifier) {
    Prose(text, modifier, Lettering.fine, Hue.caution)
}

/** A section heading in a list, with its room above. */
@Composable
private fun MzHeading(text: String) {
    Ribbon(text, Modifier.fillMaxWidth().padding(top = MzSeamGap))
}

/** One item of a list, with its room above. */
@Composable
private fun MzItem(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = MzItemGap)) { content() }
}

/** A box of rows: the kit's card across the width, a hairline between two rows. */
@Composable
private fun <T> MzRowsBox(things: List<T>, row: @Composable (T) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        things.forEachIndexed { i, t ->
            if (i > 0) ThinRule(Modifier.fillMaxWidth())
            row(t)
        }
    }
}

/** A label and its value, one node for a screen reader; the value in code letters when [code]. */
@Composable
private fun MzFactLine(label: String, value: String, code: Boolean = true, color: Color = Hue.text) {
    Column(Modifier.fillMaxWidth().padding(vertical = MzInnerGap).semantics(mergeDescendants = true) {}) {
        Prose(label, style = Lettering.fine, color = Hue.textDim)
        Prose(value, style = if (code) Lettering.codeSmall else Lettering.main, color = color)
    }
}

/** A server in a list: its name, where and how, its status, a chevron; it taps as a whole. */
@Composable
private fun MzServerLine(name: String, scope: String, how: String, status: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MzTapHeight)
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = MzInnerGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Prose(name, style = Lettering.main, color = Hue.text)
            val where = mzJoin(stringResource(mcpScopeWord(scope).id), how)
            if (where.isNotEmpty()) Prose(where, style = Lettering.codeSmall, color = Hue.textMuted)
        }
        Spacer(Modifier.width(MzEndGap))
        Prose(stringResource(mcpStatusWord(status).id), style = Lettering.codeSmall, color = mcpStatusColor(status), maxLines = 1)
        Spacer(Modifier.width(MzInnerGap))
        Emblem(Mark.Caret, color = Hue.textDim)
    }
}

/** A row of buttons that wraps onto more lines when the phone is narrow. */
@Composable
private fun MzButtonFlow(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MzButtonGap),
        verticalArrangement = Arrangement.spacedBy(MzButtonGap),
    ) { content() }
}

// ─── The contract's shared parts ────────────────────────────────────────────

/** A folder's name as a person reads it: the home folder's own words, else its name. */
@Composable
internal fun mcpFolderName(f: McpFolder): String = if (f.id == Mcp.HOME) stringResource(R.string.mcp_home) else f.name

/** What couldn't be fetched: the failure's message, else the words of [fallback]; and Try again. */
@Composable
internal fun McpFailure(e: Throwable?, @StringRes fallback: Int, onRetry: () -> Unit) {
    AgentSettingsFailure(e, stringResource(fallback), onRetry)
}

/** Asks before anything that runs a program on [server], showing exactly what ([command]; unknown when null). */
internal fun mcpRunCheck(context: Context, confirm: (AreYouSure) -> Unit, toast: (String) -> Unit, server: String, name: String, command: String?, go: () -> Unit) {
    confirm(
        AreYouSure(
            heading = context.getString(R.string.mcp_run_title, server),
            mainText = context.getString(R.string.mcp_run_body, name, command ?: context.getString(R.string.mcp_run_unknown)),
            intent = context.getString(R.string.mcp_run_action),
            risky = true,
            onYes = go,
        ),
    )
}

/** How a server is set up: a box of the facts that aren't blank, then what isn't shown. */
@Composable
internal fun SetupCard(setup: McpSetup) {
    val rows: List<Pair<Int, String>> = listOf(
        R.string.mcp_type to (setup.transport?.takeIf { it.isNotBlank() } ?: stringResource(R.string.sm_other)),
        R.string.mcp_command to setup.command,
        R.string.mcp_args to setup.args.joinToString("\n"),
        R.string.mcp_url to setup.url,
        R.string.mcp_env to setup.envNames.joinToString("\n"),
        R.string.mcp_headers to setup.headerNames.joinToString("\n"),
        R.string.mcp_helper to setup.headersHelper,
        R.string.mcp_oauth_client to setup.clientId,
        R.string.mcp_oauth_port to setup.callbackPort?.toString(),
        R.string.mcp_timeout to setup.timeout?.let { stringResource(R.string.mcp_timeout_ms, it) },
        R.string.mcp_bearer to setup.bearerEnv,
        R.string.mcp_cwd to setup.cwd,
        R.string.mcp_tools_on to setup.toolsOn.joinToString("\n"),
        R.string.mcp_tools_off to setup.toolsOff.joinToString("\n"),
        R.string.mcp_startup to setup.startupTimeout?.let { stringResource(R.string.mcp_startup_s, it) },
    ).mapNotNull { (label, value) -> value?.takeIf { it.isNotBlank() }?.let { label to it } }
    Column(Modifier.fillMaxWidth()) {
        MzRowsBox(rows) { (label, value) -> MzFactLine(stringResource(label), value) }
        if (setup.envNames.isNotEmpty() || setup.headerNames.isNotEmpty()) {
            MzDim(stringResource(R.string.mcp_values_stay), Modifier.padding(top = MzInnerGap))
        }
        if (setup.hidden > 0) {
            MzDim(pluralStringResource(R.plurals.as_hidden, setup.hidden, setup.hidden), Modifier.padding(top = MzInnerGap))
        }
    }
}

// ─── The list ───────────────────────────────────────────────────────────────

/** The live server of a row of the list, seen from [folder]. */
private fun mzLiveOf(r: McpRow, lives: List<McpLive>, folder: String): McpLive? =
    if (r.folder != null) {
        if (r.folder == folder) lives.firstOrNull { it.name == r.name && it.source == r.scope } else null
    } else {
        lives.firstOrNull { it.name == r.name && it.source == r.scope }
            ?: lives.firstOrNull { it.name == r.name && it.source == Mcp.USER }
    }

/** A row's status: its live server's, else what its approval says, else none. */
private fun mzRowStatus(r: McpRow, lives: List<McpLive>, folder: String): String? =
    mzLiveOf(r, lives, folder)?.status
        ?: r.approval?.takeIf { it != "approved" }?.let { if (it == "awaiting") Mcp.WAITING else Mcp.REJECTED }

/** The words of an undo's row. */
@Composable
private fun mzUndoWords(op: String, name: String): String = when (op) {
    "insert" -> stringResource(R.string.mcp_undo_add, name)
    "drop" -> stringResource(R.string.mcp_undo_remove, name)
    else -> stringResource(R.string.mcp_undo_edit, name)
}

@Composable
fun McpServersScreen(hub: Station, agent: String, onBack: () -> Unit, onOpen: (name: String, scope: String, folder: String?) -> Unit, onAdd: () -> Unit = {}) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val work = rememberCoroutineScope()
    val codex = agent == AgentSettingsReply.CODEX
    val version = hub.agentSettingsVersion
    var attempt by remember { mutableIntStateOf(0) }
    var folder by remember { mutableStateOf(Mcp.HOME) }
    var picking by remember { mutableStateOf(false) }
    var undoing by remember { mutableStateOf(false) }

    val listAsk = listOf(agent, attempt, version)
    var listGot by remember { mutableStateOf<MzGot<McpList>?>(null) }
    LaunchedEffect(listAsk) { listGot = MzGot(listAsk, hub.mcpList(agent)) }
    // A list already shown stays while it's read again; a missing or failed one is Loading.
    val listResult = listGot?.let { if (it.ask != listAsk && it.result.isFailure) null else it.result }

    val liveAsk = listOf(agent, folder, attempt, version)
    var liveGot by remember { mutableStateOf<MzGot<McpLiveReply>?>(null) }
    LaunchedEffect(liveAsk) { liveGot = MzGot(liveAsk, hub.mcpLive(agent, folder)) }
    // Null while checking.
    val liveResult = liveGot?.takeIf { it.ask == liveAsk }?.result
    val checking = liveResult == null
    val lives = liveResult?.getOrNull()?.servers.orEmpty()

    fun undoNow(confirmed: Boolean) {
        undoing = true
        work.launch {
            hub.mcpUndo(agent, confirmed).fold(
                onSuccess = { toast(context.getString(R.string.as_undone, hub.computer.name)) },
                onFailure = { toast(it.mzSaid(context.getString(R.string.as_edit_err))) },
            )
            attempt++
            undoing = false
        }
    }

    KitScreen {
        ScreenFrame(
            sourceKey = "mcp:$agent",
            title = stringResource(if (codex) R.string.mcp_title_codex else R.string.mcp_title_claude),
            onBack = onBack,
            subtitle = hub.computer.name,
        ) { top, source ->
            LazyColumn(Modifier.fillMaxSize().then(source), contentPadding = screenPadding(top = top, bottom = screenBottom() + MzTail)) {
                item(key = "intro") {
                    Prose(stringResource(R.string.mcp_intro, hub.computer.name), Modifier.fillMaxWidth().padding(bottom = MzInnerGap), Lettering.fine, Hue.textMuted)
                }
                val got = listResult
                when {
                    got == null -> item(key = "loading") { MzItem { BusyLine(stringResource(R.string.pulling)) } }
                    got.isFailure -> item(key = "failure") { MzItem { McpFailure(got.exceptionOrNull(), R.string.mcp_err) { attempt++ } } }
                    else -> {
                        val list = got.getOrThrow()
                        item(key = "add") {
                            MzItem { Button(stringResource(R.string.mcp_add), onAdd, Modifier.fillMaxWidth(), glyph = Mark.Add) }
                        }
                        list.undo?.let { u ->
                            item(key = "undo") {
                                MzItem {
                                    ListRow(
                                        stringResource(R.string.as_undo_row),
                                        Modifier.fillMaxWidth(),
                                        detail = if (undoing) stringResource(R.string.as_saving) else mzUndoWords(u.op, u.name),
                                        onClick = {
                                            if (!undoing) {
                                                if (u.needsCheck) {
                                                    mcpRunCheck(context, confirm, toast, hub.computer.name, u.name, u.command) { undoNow(true) }
                                                } else {
                                                    undoNow(false)
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        val others = lives.filter { it.source != Mcp.USER && it.source != Mcp.LOCAL && it.source != Mcp.PROJECT }
                        if (codex) {
                            if (liveResult == null) {
                                item(key = "checking") { MzItem { MzDim(stringResource(R.string.mcp_status_checking)) } }
                            } else if (liveResult.isFailure) {
                                item(key = "checking") {
                                    MzItem { MzTroubleLine(liveResult.exceptionOrNull().mzSaid(stringResource(R.string.mcp_status_err))) }
                                }
                            }
                        } else {
                            item(key = "folder") {
                                val chosen = list.folders.firstOrNull { it.id == folder }?.let { mcpFolderName(it) } ?: stringResource(R.string.mcp_home)
                                MzItem {
                                    Card(Modifier.fillMaxWidth(), onClick = { picking = true }, onClickLabel = stringResource(R.string.mcp_folder_pick)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Prose(stringResource(R.string.mcp_folder), Modifier.weight(1f), Lettering.main, Hue.text)
                                            Spacer(Modifier.width(MzEndGap))
                                            // At most half the row, so the label keeps its room; long names wrap.
                                            Prose(chosen, Modifier.weight(1f, fill = false), Lettering.codeSmall, Hue.text)
                                            Spacer(Modifier.width(MzInnerGap))
                                            Emblem(Mark.Caret, color = Hue.textDim)
                                        }
                                        val below = Modifier.padding(top = MzInnerGap)
                                        when {
                                            liveResult == null -> MzDim(stringResource(R.string.mcp_status_checking), below)
                                            liveResult.isFailure -> MzTroubleLine(liveResult.exceptionOrNull().mzSaid(stringResource(R.string.mcp_status_err)), below)
                                            else -> MzDim(stringResource(R.string.mcp_folder_body), below)
                                        }
                                    }
                                }
                            }
                        }
                        if (list.state == AgentSettingsFile.MALFORMED || list.state == AgentSettingsFile.UNREADABLE) {
                            item(key = "trouble") { MzItem { MzTroubleLine(stringResource(R.string.as_mcp_trouble)) } }
                        }
                        if (list.servers.isEmpty() && others.isEmpty() && !checking) {
                            item(key = "none") {
                                MzItem { Prose(stringResource(R.string.mcp_none), Modifier.padding(bottom = MzInnerGap), Lettering.main, Hue.textMuted) }
                            }
                        }
                        val groups = buildList {
                            add(Triple("common", null as String?, list.servers.filter { it.folder == null }))
                            list.servers.filter { it.folder != null }
                                .groupBy { it.project ?: it.folder.orEmpty() }
                                .toList()
                                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
                                .forEach { (title, rows) -> add(Triple("folder-$title", title, rows)) }
                        }
                        for ((groupKey, title, rows) in groups) {
                            if (rows.isEmpty()) continue
                            item(key = "$groupKey-seam") { MzHeading(title ?: stringResource(R.string.mcp_seam_user)) }
                            item(key = "$groupKey-card") {
                                MzItem {
                                    MzRowsBox(rows) { r ->
                                        MzServerLine(r.name, r.scope, mzJoin(r.transport, r.summary), mzRowStatus(r, lives, folder)) {
                                            onOpen(r.name, r.scope, r.folder ?: folder)
                                        }
                                    }
                                }
                            }
                        }
                        if (others.isNotEmpty()) {
                            item(key = "others-seam") { MzHeading(stringResource(R.string.mcp_seam_plugin)) }
                            item(key = "others") {
                                MzItem {
                                    MzRowsBox(others) { o ->
                                        val how = o.setup?.let { s -> mzJoin(s.transport, s.command?.takeIf { it.isNotBlank() } ?: s.url) }.orEmpty()
                                        MzServerLine(o.name, o.source, how, o.status) { onOpen(o.name, o.source, folder) }
                                    }
                                }
                            }
                        }
                        if (list.hidden > 0) {
                            item(key = "hidden") { MzItem { MzDim(pluralStringResource(R.plurals.as_hidden, list.hidden, list.hidden)) } }
                        }
                        if (list.foldersNotRead > 0) {
                            item(key = "not-read") {
                                MzItem { MzDim(pluralStringResource(R.plurals.as_mcp_not_read, list.foldersNotRead, list.foldersNotRead)) }
                            }
                        }
                    }
                }
            }
        }
        if (picking) {
            val folders = listResult?.getOrNull()?.folders.orEmpty()
            PopupSheet(stringResource(R.string.mcp_folder_pick), onDismiss = { picking = false }) {
                Prose(stringResource(R.string.mcp_folder_pick), Modifier.padding(bottom = MzInnerGap), Lettering.banner, Hue.text)
                folders.forEach { f ->
                    val chosen = f.id == folder
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = MzTapHeight)
                            .selectable(selected = chosen, interactionSource = null, indication = null, role = Role.RadioButton) {
                                folder = f.id
                                picking = false
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Prose(mcpFolderName(f), Modifier.weight(1f), Lettering.main, if (chosen) Hue.text else Hue.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (chosen) {
                            Spacer(Modifier.width(MzEndGap))
                            Emblem(Mark.Tick, color = Hue.highlight)
                        }
                    }
                }
            }
        }
    }
}

// ─── One server ─────────────────────────────────────────────────────────────

/** The words for why the server's own tools aren't listed. */
private fun mzWhyWords(why: String?): Int = when (why) {
    "permit" -> R.string.mcp_why_approval
    "disabled" -> R.string.mcp_why_disabled
    "needs_auth" -> R.string.mcp_why_auth
    "too_slow" -> R.string.mcp_why_slow
    "broke" -> R.string.mcp_why_failed
    else -> R.string.mcp_why_names
}

/** Where a server is defined, in words; [place] is its folder's. */
@Composable
private fun mzScopeBody(scope: String, place: String): String = when (scope) {
    Mcp.USER -> stringResource(R.string.mcp_scope_user_body)
    Mcp.LOCAL -> stringResource(R.string.mcp_scope_local_body, place)
    Mcp.PROJECT -> stringResource(R.string.mcp_scope_project_body, place)
    Mcp.SETTINGS -> stringResource(R.string.mcp_scope_settings_body)
    "managed", "enterprise" -> stringResource(R.string.mcp_scope_managed_body)
    "claudeai" -> stringResource(R.string.mcp_scope_claudeai_body)
    else -> stringResource(R.string.mcp_scope_plugin_body)
}

/** A prompt or a resource: its name and args, what it is, its address; one node for a screen reader. */
@Composable
private fun MzOffer(t: McpThing) {
    Column(Modifier.fillMaxWidth().padding(vertical = MzInnerGap).semantics(mergeDescendants = true) {}) {
        val title = if (t.args.isEmpty()) t.name else t.name + " " + "(" + t.args.joinToString(", ") + ")"
        Prose(title, style = Lettering.codeSmall, color = Hue.text)
        t.description?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.fine, color = Hue.textMuted) }
        t.uri?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.codeSmall, color = Hue.textDim) }
    }
}

/** One parameter of a tool; one node for a screen reader. */
@Composable
private fun MzParamLine(p: McpParam) {
    Column(Modifier.fillMaxWidth().padding(vertical = MzInnerGap).semantics(mergeDescendants = true) {}) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Prose(p.name, Modifier.weight(1f), Lettering.codeSmall, Hue.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(MzEndGap))
            Prose(
                mzJoin(p.type, stringResource(if (p.required) R.string.mcp_param_required else R.string.mcp_param_optional)),
                style = Lettering.fine,
                color = if (p.required) Hue.text else Hue.textDim,
            )
        }
        p.description?.takeIf { it.isNotBlank() }?.let { Prose(it, style = Lettering.fine, color = Hue.textMuted) }
        p.default?.let { Prose(stringResource(R.string.mcp_param_default, it), style = Lettering.codeSmall, color = Hue.textDim) }
        if (p.choices.isNotEmpty()) Prose(p.choices.joinToString(" · "), style = Lettering.codeSmall, color = Hue.textDim)
    }
}

/** All the server says of one of its tools. */
@Composable
private fun MzToolSheetOf(t: McpTool, onClose: () -> Unit) {
    var schemaShown by remember(t) { mutableStateOf(false) }
    PopupSheet(t.name, onClose) {
        Prose(t.name, style = Lettering.banner, color = Hue.text)
        t.title?.takeIf { it.isNotBlank() && it != t.name }?.let { Prose(it, style = Lettering.fine, color = Hue.textMuted) }
        t.description?.takeIf { it.isNotBlank() }?.let { Prose(it, Modifier.padding(top = MzInnerGap), Lettering.main, Hue.textMuted) }
        McpAnnotationLines(t.readOnly, t.destructive, t.idempotent, t.openWorld)
        Prose(consoleCase(stringResource(R.string.mcp_params)), Modifier.padding(top = MzSeamGap), Lettering.caption, Hue.textDim)
        if (t.params.isEmpty()) {
            MzDim(stringResource(R.string.mcp_params_none), Modifier.padding(top = MzInnerGap))
        } else {
            t.params.forEachIndexed { i, p ->
                if (i > 0) ThinRule(Modifier.fillMaxWidth())
                MzParamLine(p)
            }
        }
        t.schema?.let { schema ->
            Button(
                stringResource(if (schemaShown) R.string.mcp_schema_hide else R.string.mcp_schema_show),
                { schemaShown = !schemaShown },
                Modifier.padding(top = MzItemGap),
                kind = ButtonKind.Quiet,
            )
            if (schemaShown) Prose(schema, style = Lettering.codeSmall, color = Hue.textMuted)
        }
    }
}

@Composable
fun McpServerScreen(hub: Station, agent: String, name: String, scope: String, folder: String?, onBack: () -> Unit, onEdit: () -> Unit = {}) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val work = rememberCoroutineScope()
    val version = hub.agentSettingsVersion
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var signIn by remember { mutableStateOf<McpLogin?>(null) }
    var toolOpen by remember { mutableStateOf<McpTool?>(null) }
    var liveToolOpen by remember { mutableStateOf<McpLiveTool?>(null) }

    val ask = listOf(agent, name, scope, folder, attempt, version)
    var serverGot by remember { mutableStateOf<MzGot<McpServer>?>(null) }
    var liveGot by remember { mutableStateOf<MzGot<McpLiveReply>?>(null) }
    var factsGot by remember { mutableStateOf<MzGot<McpFacts>?>(null) }
    LaunchedEffect(ask) {
        launch { serverGot = MzGot(ask, hub.mcpServer(agent, name, scope, folder)) }
        launch { liveGot = MzGot(ask, hub.mcpLive(agent, folder)) }
        launch { factsGot = MzGot(ask, hub.mcpTools(agent, name, scope, folder)) }
    }
    // A server already shown stays while it comes again; the live state is checking and the facts none while they come.
    val serverResult = serverGot?.let { if (it.ask != ask && it.result.isFailure) null else it.result }
    val liveResult = liveGot?.takeIf { it.ask == ask }?.result
    val factsResult = factsGot?.takeIf { it.ask == ask }?.result
    val liveServer = liveResult?.getOrNull()?.servers?.firstOrNull { it.name == name }
    val status = liveServer?.status

    fun act(words: String?, after: () -> Unit = {}, call: suspend () -> Result<*>) {
        busy = true
        trouble = null
        work.launch {
            val r = call()
            if (r.isSuccess) {
                words?.let(toast)
                attempt++
                after()
            } else {
                trouble = r.exceptionOrNull().mzSaid(context.getString(R.string.as_edit_err))
                attempt++
            }
            busy = false
        }
    }

    fun signInNow() {
        busy = true
        trouble = null
        work.launch {
            hub.mcpLogin(agent, name, folder).fold(
                onSuccess = { l ->
                    if (l.done) {
                        l.words?.takeIf { it.isNotBlank() }?.let(toast)
                        attempt++
                    } else {
                        signIn = l
                    }
                },
                onFailure = { trouble = it.mzSaid(context.getString(R.string.as_edit_err)) },
            )
            busy = false
        }
    }

    KitScreen {
        ScreenFrame(sourceKey = "mcp:$agent:$scope:$folder:$name", title = name, onBack = onBack, subtitle = hub.computer.name) { top, source ->
            LazyColumn(Modifier.fillMaxSize().then(source), contentPadding = screenPadding(top = top, bottom = screenBottom() + MzTail)) {
                val got = serverResult
                when {
                    got == null -> item(key = "loading") { MzItem { BusyLine(stringResource(R.string.pulling)) } }
                    got.isFailure -> item(key = "failure") { MzItem { McpFailure(got.exceptionOrNull(), R.string.mcp_err) { attempt++ } } }
                    else -> {
                        val s = got.getOrThrow()
                        item(key = "where-seam") { MzHeading(stringResource(R.string.mcp_seam_where)) }
                        item(key = "where") {
                            MzItem {
                                Card(Modifier.fillMaxWidth()) {
                                    MzFactLine(stringResource(R.string.mcp_scope), mzScopeBody(s.scope, s.project ?: stringResource(R.string.mcp_home)), code = false)
                                    s.where?.takeIf { it.isNotBlank() }?.let { file ->
                                        ThinRule(Modifier.fillMaxWidth())
                                        MzFactLine(stringResource(R.string.mcp_file), file)
                                    }
                                }
                            }
                        }
                        item(key = "status-seam") { MzHeading(stringResource(R.string.mcp_seam_status)) }
                        item(key = "status") {
                            MzItem {
                                Card(Modifier.fillMaxWidth()) {
                                    when {
                                        liveResult == null -> BusyLine(stringResource(R.string.mcp_status_checking))
                                        liveResult.isFailure -> MzTroubleLine(liveResult.exceptionOrNull().mzSaid(stringResource(R.string.mcp_status_err)))
                                        else -> {
                                            Prose(stringResource(mcpStatusWord(status).id), style = Lettering.main, color = mcpStatusColor(status))
                                            liveServer?.serverName?.takeIf { it.isNotBlank() }?.let { sn ->
                                                val said = listOfNotNull(sn, liveServer.version?.takeIf { it.isNotBlank() }).joinToString(" ")
                                                Prose(said, style = Lettering.codeSmall, color = Hue.textMuted)
                                            }
                                            liveServer?.error?.takeIf { it.isNotBlank() }?.let { MzTroubleLine(it, Modifier.padding(top = MzInnerGap)) }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "actions") {
                            MzItem {
                                MzActions(
                                    s = s,
                                    status = status,
                                    busy = busy,
                                    trouble = trouble,
                                    codex = agent == AgentSettingsReply.CODEX,
                                    onApprove = {
                                        mcpRunCheck(context, confirm, toast, hub.computer.name, name, mzCommandLine(s.setup)) {
                                            act(context.getString(R.string.mcp_approved)) { hub.mcpApproval(agent, name, folder, true) }
                                        }
                                    },
                                    onReject = { act(context.getString(R.string.mcp_rejected)) { hub.mcpApproval(agent, name, folder, false) } },
                                    onToggle = { on ->
                                        act(context.getString(if (on) R.string.mcp_turned_on else R.string.mcp_turned_off)) { hub.mcpToggle(agent, name, folder, on) }
                                    },
                                    onReconnect = { act(context.getString(R.string.mcp_reconnected)) { hub.mcpReconnect(agent, name, folder) } },
                                    onSignIn = { signInNow() },
                                    onSignOut = { act(context.getString(R.string.mcp_signed_out)) { hub.mcpLogout(agent, name, folder) } },
                                    onReset = {
                                        confirm(
                                            AreYouSure(
                                                context.getString(R.string.mcp_reset_title),
                                                context.getString(R.string.mcp_reset_body),
                                                context.getString(R.string.mcp_reset_action),
                                                risky = false,
                                            ) { act(null) { hub.mcpResetChoices(agent, folder) } },
                                        )
                                    },
                                    onEdit = onEdit,
                                    onRemove = {
                                        confirm(
                                            AreYouSure(
                                                context.getString(R.string.mcp_remove_title, name),
                                                context.getString(R.string.mcp_remove_body),
                                                context.getString(R.string.mcp_remove_action),
                                                risky = true,
                                            ) { act(context.getString(R.string.mcp_removed, hub.computer.name), after = onBack) { hub.mcpRemove(s) } },
                                        )
                                    },
                                )
                            }
                        }
                        item(key = "setup-seam") { MzHeading(stringResource(R.string.mcp_seam_setup)) }
                        item(key = "setup") { MzItem { SetupCard(s.setup) } }
                        item(key = "tools-seam") { MzHeading(stringResource(R.string.mcp_seam_tools)) }
                        item(key = "tools") {
                            MzItem {
                                MzToolsBox(factsResult, liveServer, onTool = { toolOpen = it }, onLiveTool = { liveToolOpen = it })
                            }
                        }
                        val facts = factsResult?.getOrNull()
                        if (facts != null) {
                            facts.instructions?.takeIf { it.isNotBlank() }?.let { words ->
                                item(key = "instructions-seam") { MzHeading(stringResource(R.string.mcp_seam_instructions)) }
                                item(key = "instructions") {
                                    MzItem { Card(Modifier.fillMaxWidth()) { Prose(words, style = Lettering.fine, color = Hue.textMuted) } }
                                }
                            }
                            if (facts.prompts.isNotEmpty()) {
                                item(key = "prompts-seam") { MzHeading(stringResource(R.string.mcp_seam_prompts)) }
                                item(key = "prompts") { MzItem { MzRowsBox(facts.prompts) { MzOffer(it) } } }
                            }
                            if (facts.resources.isNotEmpty()) {
                                item(key = "resources-seam") { MzHeading(stringResource(R.string.mcp_seam_resources)) }
                                item(key = "resources") { MzItem { MzRowsBox(facts.resources) { MzOffer(it) } } }
                            }
                        }
                    }
                }
            }
        }
        signIn?.let { l ->
            McpLoginSheet(
                l,
                onCancel = {
                    signIn = null
                    l.login?.let { id -> work.launch { hub.mcpLoginCancel(agent, id) } }
                },
                onFinish = { address, done ->
                    work.launch {
                        hub.mcpLoginFinish(agent, l.login.orEmpty(), address).fold(
                            onSuccess = {
                                signIn = null
                                toast(context.getString(R.string.mcp_signed_in))
                                attempt++
                                done(null)
                            },
                            onFailure = { done(it.mzSaid(context.getString(R.string.as_edit_err))) },
                        )
                    }
                },
            )
        }
        toolOpen?.let { MzToolSheetOf(it) { toolOpen = null } }
        liveToolOpen?.let { McpLiveToolSheet(it, stringResource(R.string.mcp_why_names)) { liveToolOpen = null } }
    }
}

/** What a server runs, as one line: its command and args, else its url, else none. */
private fun mzCommandLine(setup: McpSetup): String? =
    setup.command?.takeIf { it.isNotBlank() }?.let { (listOf(it) + setup.args).joinToString(" ") }
        ?: setup.url?.takeIf { it.isNotBlank() }

/** The page's buttons, and under them what's under way, the trouble and the note. */
@Composable
private fun MzActions(
    s: McpServer,
    status: String?,
    busy: Boolean,
    trouble: String?,
    codex: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onReset: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val waiting = status == Mcp.WAITING || status == Mcp.REJECTED || s.approval == "awaiting" || s.approval == "turned_down"
    val hasAddress = s.setup.transport == Mcp.HTTP || s.setup.transport == Mcp.SSE
    val canSignIn = hasAddress && if (s.agent == AgentSettingsReply.CODEX) {
        s.authStatus == Mcp.CODEX_OAUTH || s.authStatus == Mcp.CODEX_SIGNED_OUT || status == Mcp.NEEDS_AUTH
    } else {
        s.setup.headerNames.none { it.equals("Authorization", ignoreCase = true) }
    }
    val on = !busy
    Column(Modifier.fillMaxWidth()) {
        MzButtonFlow {
            if (s.scope == Mcp.PROJECT && waiting) {
                Button(stringResource(R.string.mcp_approve), onApprove, kind = ButtonKind.Main, enabled = on)
                if (s.approval != "turned_down") Button(stringResource(R.string.mcp_reject), onReject, enabled = on)
            }
            if (!waiting && status != null) {
                if (status == Mcp.DISABLED) {
                    Button(stringResource(R.string.mcp_enable), { onToggle(true) }, kind = ButtonKind.Main, enabled = on)
                } else {
                    Button(stringResource(R.string.mcp_disable), { onToggle(false) }, enabled = on)
                    Button(stringResource(R.string.mcp_reconnect), onReconnect, enabled = on)
                }
            }
            if (canSignIn) {
                if (status == Mcp.NEEDS_AUTH) {
                    Button(stringResource(R.string.mcp_sign_in), onSignIn, kind = ButtonKind.Main, enabled = on)
                } else {
                    Button(stringResource(R.string.mcp_sign_in_again), onSignIn, kind = ButtonKind.Outline, enabled = on)
                    Button(stringResource(R.string.mcp_sign_out), onSignOut, kind = ButtonKind.Quiet, enabled = on)
                }
            }
            if (s.scope == Mcp.PROJECT) {
                Button(stringResource(R.string.mcp_reset), onReset, kind = ButtonKind.Quiet, enabled = on)
            }
            if (s.editable) {
                Button(stringResource(R.string.mcp_edit), onEdit, enabled = on, glyph = Mark.Pen)
                Button(stringResource(R.string.mcp_remove), onRemove, kind = ButtonKind.Danger, enabled = on)
            }
        }
        if (busy) BusyLine(stringResource(R.string.as_saving), Modifier.padding(top = MzInnerGap))
        trouble?.let { MzTroubleLine(it, Modifier.padding(top = MzInnerGap)) }
        MzDim(stringResource(if (codex) R.string.mcp_actions_note_codex else R.string.mcp_actions_note), Modifier.padding(top = MzInnerGap))
    }
}

/** The server's tools: its own when it said them, else the names the agent knows and why. */
@Composable
private fun MzToolsBox(factsResult: Result<McpFacts>?, liveServer: McpLive?, onTool: (McpTool) -> Unit, onLiveTool: (McpLiveTool) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        val facts = factsResult?.getOrNull()
        when {
            factsResult == null -> BusyLine(stringResource(R.string.mcp_tools_asking))
            facts != null && facts.tools.isNotEmpty() -> {
                facts.tools.forEachIndexed { i, t ->
                    if (i > 0) ThinRule(Modifier.fillMaxWidth())
                    McpToolRow(t.name, t.description, mcpToolMark(t.readOnly, t.destructive)) { onTool(t) }
                }
                if (facts.moreTools > 0) {
                    MzDim(pluralStringResource(R.plurals.mcp_more_tools, facts.moreTools, facts.moreTools), Modifier.padding(top = MzInnerGap, bottom = MzInnerGap))
                }
            }
            else -> {
                val liveTools = liveServer?.tools.orEmpty()
                liveTools.forEachIndexed { i, t ->
                    if (i > 0) ThinRule(Modifier.fillMaxWidth())
                    McpToolRow(t.name, null, mcpToolMark(if (t.readOnly) true else null, if (t.destructive) true else null)) { onLiveTool(t) }
                }
                val why = facts?.whyNot?.let { if (it == "needs_auth" && liveServer?.status == Mcp.CONNECTED) "no_direct" else it }
                val room = Modifier.padding(top = if (liveTools.isEmpty()) 0.dp else MzInnerGap, bottom = MzInnerGap)
                if (why != null || factsResult.isFailure) {
                    MzDim(stringResource(mzWhyWords(why)), room)
                } else if (liveTools.isEmpty()) {
                    MzDim(stringResource(R.string.mcp_no_tools), room)
                }
            }
        }
    }
}

// ─── The form ───────────────────────────────────────────────────────────────

/** An env var or a header on the form; [kept]: its value on the server stays. [id] tells pairs apart while they change. */
private data class MzFormPair(val name: String, val value: String, val kept: Boolean, val id: Any = Any())

/** A form's label; the first has no room above. */
@Composable
private fun MzFieldLabel(text: String, first: Boolean = false) {
    EntryCaption(text, if (first) Modifier else Modifier.padding(top = MzLabelGap))
}

/** A row of choices: a button per option, the chosen one solid. */
@Composable
private fun <T> MzChoices(options: List<Pair<T, String>>, chosen: T?, onPick: (T) -> Unit) {
    MzButtonFlow {
        options.forEach { (v, words) ->
            Button(words, { onPick(v) }, kind = if (v == chosen) ButtonKind.Main else ButtonKind.Quiet)
        }
    }
}

/** Env vars or headers: kept ones by name, the others to type; [change] gets a function of the pairs. */
@Composable
private fun MzPairsEditor(title: String, pairs: List<MzFormPair>, change: ((List<MzFormPair>) -> List<MzFormPair>) -> Unit) {
    MzFieldLabel(title)
    val nameWords = stringResource(R.string.mcp_pair_name)
    val valueWords = stringResource(R.string.mcp_pair_value)
    val removeWords = stringResource(R.string.mcp_value_remove)
    fun update(id: Any, f: (MzFormPair) -> MzFormPair) = change { ps -> ps.map { if (it.id == id) f(it) else it } }
    fun remove(id: Any) = change { ps -> ps.filter { it.id != id } }
    pairs.forEach { p ->
        key(p.id) {
            Column(Modifier.fillMaxWidth().padding(bottom = MzInnerGap)) {
                if (p.kept) {
                    Row(Modifier.fillMaxWidth().heightIn(min = MzTapHeight), verticalAlignment = Alignment.CenterVertically) {
                        Prose(p.name, Modifier.weight(1f), Lettering.codeSmall, Hue.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(MzEndGap))
                        Prose(stringResource(R.string.mcp_value_kept), style = Lettering.fine, color = Hue.textDim, maxLines = 1)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(MzButtonGap)) {
                        Button(stringResource(R.string.mcp_value_replace), { update(p.id) { it.copy(value = "", kept = false) } }, kind = ButtonKind.Quiet)
                        Button(removeWords, { remove(p.id) }, kind = ButtonKind.Quiet)
                    }
                } else {
                    TextInput(
                        p.name,
                        { v -> update(p.id) { it.copy(name = v, kept = false) } },
                        Modifier.fillMaxWidth(),
                        placeholder = nameWords,
                        code = true,
                        said = nameWords,
                    )
                    Row(Modifier.fillMaxWidth().padding(top = MzInnerGap), verticalAlignment = Alignment.CenterVertically) {
                        TextInput(
                            p.value,
                            { v -> update(p.id) { it.copy(value = v, kept = false) } },
                            Modifier.weight(1f),
                            placeholder = valueWords,
                            secret = true,
                            said = valueWords,
                        )
                        Spacer(Modifier.width(MzButtonGap))
                        Button(removeWords, { remove(p.id) }, kind = ButtonKind.Quiet)
                    }
                }
            }
        }
    }
    Button(stringResource(R.string.mcp_pair_add), { change { it + MzFormPair("", "", false) } }, kind = ButtonKind.Quiet, glyph = Mark.Add)
}

@Composable
fun McpEditScreen(hub: Station, agent: String, name: String?, scope: String?, folder: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val work = rememberCoroutineScope()
    val codex = agent == AgentSettingsReply.CODEX
    val changing = name != null

    var nameText by remember { mutableStateOf(name.orEmpty()) }
    var where by remember { mutableStateOf(scope ?: Mcp.USER) }
    var theFolder by remember { mutableStateOf(folder) }
    var transport by remember { mutableStateOf(Mcp.STDIO) }
    var command by remember { mutableStateOf("") }
    var argsText by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var env by remember { mutableStateOf(listOf<MzFormPair>()) }
    var headers by remember { mutableStateOf(listOf<MzFormPair>()) }
    var clientId by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var bearer by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var folders by remember { mutableStateOf(listOf<McpFolder>()) }
    var loaded by remember { mutableStateOf<McpServer?>(null) }
    var loadFailure by remember { mutableStateOf<Throwable?>(null) }

    LaunchedEffect(Unit) {
        launch { hub.mcpList(agent).onSuccess { folders = it.folders } }
        if (name != null) {
            launch {
                hub.mcpServer(agent, name, scope ?: Mcp.USER, folder).fold(
                    onSuccess = { s ->
                        val st = s.setup
                        transport = st.transport ?: Mcp.STDIO
                        command = st.command.orEmpty()
                        argsText = st.args.joinToString("\n")
                        url = st.url.orEmpty()
                        env = st.envNames.map { MzFormPair(it, "", kept = true) }
                        headers = st.headerNames.map { MzFormPair(it, "", kept = true) }
                        clientId = st.clientId.orEmpty()
                        port = st.callbackPort?.toString().orEmpty()
                        bearer = st.bearerEnv.orEmpty()
                        loaded = s
                    },
                    onFailure = { loadFailure = it },
                )
            }
        }
    }

    val arguments = argsText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val folderChosen = theFolder != null && theFolder != Mcp.HOME
    val ready = nameText.trim().isNotBlank() &&
        (if (transport == Mcp.STDIO) command.isNotBlank() else url.isNotBlank()) &&
        (changing || where == Mcp.USER || folderChosen) &&
        !saving
    val was = loaded
    val runsSomething = transport == Mcp.STDIO && (
        was == null ||
            was.setup.transport != Mcp.STDIO ||
            was.setup.command != command.trim() ||
            was.setup.args != arguments ||
            env.any { !it.kept } ||
            env.map { it.name } != was.setup.envNames
        )

    fun formOf(confirmed: Boolean) = McpForm(
        agent = agent,
        scope = where,
        folder = if (where == Mcp.USER) null else theFolder,
        name = nameText.trim(),
        transport = transport,
        command = command.trim(),
        args = arguments,
        url = url.trim(),
        env = env.map { McpPair(it.name.trim(), if (it.kept) null else it.value) },
        headers = headers.map { McpPair(it.name.trim(), if (it.kept) null else it.value) },
        clientId = clientId.trim().ifEmpty { null },
        callbackPort = port.trim().toIntOrNull(),
        clientSecret = secret.ifEmpty { null },
        confirmRun = confirmed,
        expected = was?.hash,
        bearerEnv = bearer.trim().ifEmpty { null },
    )

    fun send(form: McpForm) {
        saving = true
        trouble = null
        work.launch {
            val r = if (changing) hub.mcpEdit(form) else hub.mcpAdd(form)
            r.fold(
                onSuccess = {
                    toast(context.getString(R.string.as_saved, hub.computer.name))
                    onBack()
                },
                onFailure = { trouble = it.mzSaid(context.getString(R.string.as_edit_err)) },
            )
            saving = false
        }
    }

    fun save() {
        val form = formOf(confirmed = false)
        if (runsSomething) {
            val line = (listOf(form.command) + form.args).joinToString(" ")
            mcpRunCheck(context, confirm, toast, hub.computer.name, form.name, line) { send(form.copy(confirmRun = true)) }
        } else {
            send(form)
        }
    }

    KitScreen {
        ScreenFrame(
            sourceKey = "mcp-edit:$agent:$scope:$folder:$name",
            title = stringResource(if (changing) R.string.mcp_edit_title else R.string.mcp_add_title),
            onBack = onBack,
            subtitle = hub.computer.name,
        ) { top, source ->
            Column(
                Modifier
                    .fillMaxSize()
                    .then(source)
                    .verticalScroll(rememberScrollState())
                    .screenSides()
                    .padding(top = top, bottom = screenBottom() + MzTail),
            ) {
                val failure = loadFailure
                if (failure != null) {
                    McpFailure(failure, R.string.mcp_err, onBack)
                } else {
                    val nameWords = stringResource(R.string.mcp_f_name)
                    MzFieldLabel(nameWords, first = true)
                    if (name != null) {
                        Prose(name, Modifier.padding(bottom = MzInnerGap), Lettering.code, Hue.text)
                    } else {
                        TextInput(nameText, { nameText = it }, Modifier.fillMaxWidth(), placeholder = "my-server", code = true, said = nameWords)
                    }

                    if (!codex && !changing) {
                        MzFieldLabel(stringResource(R.string.mcp_f_where))
                        MzChoices(
                            listOf(
                                Mcp.USER to stringResource(R.string.mcp_f_global),
                                Mcp.PROJECT to stringResource(R.string.mcp_f_project),
                                Mcp.LOCAL to stringResource(R.string.mcp_f_local),
                            ),
                            where,
                        ) { where = it }
                        val whereBody = when (where) {
                            Mcp.USER -> R.string.mcp_f_global_body
                            Mcp.PROJECT -> R.string.mcp_f_project_body
                            else -> R.string.mcp_f_local_body
                        }
                        MzDim(stringResource(whereBody), Modifier.padding(top = MzInnerGap))
                        if (where != Mcp.USER) {
                            MzFieldLabel(stringResource(R.string.mcp_f_folder))
                            val choosable = folders.filter { it.id != Mcp.HOME }
                            if (choosable.isEmpty()) {
                                MzTroubleLine(stringResource(R.string.mcp_f_no_folders))
                            } else {
                                MzChoices(choosable.map { it.id to it.name }, theFolder) { theFolder = it }
                            }
                        }
                    }

                    MzFieldLabel(stringResource(R.string.mcp_f_type))
                    MzChoices(
                        listOfNotNull(Mcp.STDIO to "stdio", Mcp.HTTP to "HTTP", if (codex) null else Mcp.SSE to "SSE"),
                        transport,
                    ) { transport = it }

                    if (transport == Mcp.STDIO) {
                        val commandWords = stringResource(R.string.mcp_command)
                        MzFieldLabel(commandWords)
                        TextInput(command, { command = it }, Modifier.fillMaxWidth(), placeholder = "npx", code = true, said = commandWords)
                        MzFieldLabel(stringResource(R.string.mcp_f_args))
                        MultiLineInput(
                            argsText,
                            { argsText = it },
                            Modifier.fillMaxWidth(),
                            placeholder = "-y\n@acme/mcp",
                            code = true,
                            minLines = 2,
                            said = stringResource(R.string.mcp_args),
                        )
                        MzPairsEditor(stringResource(R.string.mcp_env), env) { f -> env = f(env) }
                    } else {
                        val urlWords = stringResource(R.string.mcp_url)
                        MzFieldLabel(urlWords)
                        TextInput(url, { url = it }, Modifier.fillMaxWidth(), placeholder = "https://mcp.example.com/mcp", code = true, said = urlWords)
                        MzPairsEditor(stringResource(R.string.mcp_headers), headers) { f -> headers = f(headers) }
                        if (codex) {
                            val bearerWords = stringResource(R.string.mcp_bearer)
                            MzFieldLabel(bearerWords)
                            TextInput(bearer, { bearer = it }, Modifier.fillMaxWidth(), placeholder = "MY_API_TOKEN", code = true, said = bearerWords)
                            MzDim(stringResource(R.string.mcp_f_codex_note), Modifier.padding(top = MzInnerGap))
                        } else {
                            MzFieldLabel(stringResource(R.string.mcp_f_oauth))
                            val clientWords = stringResource(R.string.mcp_oauth_client)
                            val portWords = stringResource(R.string.mcp_oauth_port)
                            val secretWords = stringResource(R.string.mcp_f_client_secret)
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MzInnerGap)) {
                                TextInput(clientId, { clientId = it }, Modifier.fillMaxWidth(), placeholder = clientWords, code = true, said = clientWords)
                                TextInput(
                                    port,
                                    { port = it },
                                    Modifier.fillMaxWidth(),
                                    placeholder = portWords,
                                    code = true,
                                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    said = portWords,
                                )
                                TextInput(secret, { secret = it }, Modifier.fillMaxWidth(), placeholder = secretWords, secret = true, said = secretWords)
                            }
                        }
                    }

                    MzDim(stringResource(R.string.mcp_f_secrets_note, hub.computer.name), Modifier.padding(top = MzLabelGap))
                    trouble?.let { MzTroubleLine(it, Modifier.padding(top = MzInnerGap)) }
                    Button(
                        stringResource(R.string.mcp_f_save),
                        { save() },
                        Modifier.fillMaxWidth().padding(top = MzLabelGap),
                        kind = ButtonKind.Main,
                        enabled = ready,
                    )
                }
            }
        }
    }
}

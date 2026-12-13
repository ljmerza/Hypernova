package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.session.ChatDrawer
import com.prudnikweb.hypernova.data.FolderPick
import com.prudnikweb.hypernova.data.Folders
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.MarkButton
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.data.Fault
import com.prudnikweb.hypernova.ui.components.Faults
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.components.SelectRow
import com.prudnikweb.hypernova.data.Workspace
import com.prudnikweb.hypernova.data.WorkspacePick
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Imprint
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.DoubleCheckCard
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.components.modeMark
import com.prudnikweb.hypernova.ui.components.needsDoubleCheck
import com.prudnikweb.hypernova.ui.theme.popupConsoleLook
import androidx.compose.ui.res.stringResource

// ─── The chips ───────────────────────────────────────────────────────────────

/** The look the pop-up provides; a pop-up's own when drawn outside one. */
@Composable
private fun nspLook(): ConsoleLook = LocalConsole.current ?: popupConsoleLook()

/** A choice on a sheet, as a chip that opens a list: one stop to a screen reader, saying [said]. */
@Composable
internal fun ChooseTag(said: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color? = null, content: @Composable RowScope.() -> Unit) {
    val look = nspLook()
    val view = LocalView.current
    val change = stringResource(R.string.starter_alter)
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val tap = {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onClick()
    }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clearAndSetSemantics {
                contentDescription = said
                role = Role.Button
                onClick(label = change) { tap(); true }
            }
            .clickable(interactionSource = source, indication = null, onClick = tap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .background(if (held) look.pressed else look.panel)
                .border(1.dp, tint?.let { it.copy(alpha = it.alpha * 0.67f) } ?: look.line)
                .heightIn(min = 36.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            content()
            Emblem(Mark.Caret, Modifier.rotate(90f), size = 10.dp, color = Hue.textDim)
        }
    }
}

/** A chip's words: small, semi-bold, wrapping whole. */
@Composable
internal fun TagText(text: String, color: Color = Hue.text, modifier: Modifier = Modifier) {
    Prose(text, modifier, style = Lettering.fine.copy(fontWeight = FontWeight.SemiBold), color = color)
}

/** The chips in a flowing row: the project, the first model variant, the first effort variant, the first mode variant. */
@Composable
internal fun TagLine(
    project: @Composable () -> Unit,
    model: List<@Composable () -> Unit>,
    mode: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    effort: List<@Composable () -> Unit> = emptyList(),
) {
    val chips = listOfNotNull(project, model.firstOrNull(), effort.firstOrNull(), mode.firstOrNull())
    Layout(content = { chips.forEach { it() } }, modifier = modifier.fillMaxWidth()) { measurables, constraints ->
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val g = gap.roundToPx()
        val ps = measurables.map { it.measure(Constraints(maxWidth = width)) }
        val lines = mutableListOf<MutableList<Int>>()
        var used = 0
        ps.forEachIndexed { i, p ->
            val line = lines.lastOrNull()
            if (line != null && used + g + p.width <= width) {
                line += i; used += g + p.width
            } else {
                lines += mutableListOf(i); used = p.width
            }
        }
        val heights = lines.map { line -> line.maxOf { ps[it].height } }
        val height = (heights.sum() + g * (lines.size - 1).coerceAtLeast(0)).coerceAtLeast(constraints.minHeight)
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth else lines.maxOfOrNull { l -> l.sumOf { ps[it].width } + g * (l.size - 1) } ?: 0
        layout(w, height) {
            var y = 0
            lines.forEachIndexed { li, line ->
                var x = 0
                line.forEach { i ->
                    val p = ps[i]
                    p.placeRelative(x, y + (heights[li] - p.height) / 2)
                    x += p.width + g
                }
                y += heights[li] + g
            }
        }
    }
}

/** Which variant of each chip to use so the three widths fit [room]: narrow the model first, then the effort, then the mode. */
internal fun chipVariants(model: List<Int>, effort: List<Int>, mode: List<Int>, room: Int): Triple<Int, Int, Int> {
    fun at(list: List<Int>, i: Int) = list.getOrElse(i) { 0 }
    var m = 0
    var e = 0
    var d = 0
    while (at(model, m) + at(effort, e) + at(mode, d) > room) {
        when {
            m < model.size - 1 -> m++
            e < effort.size - 1 -> e++
            d < mode.size - 1 -> d++
            else -> break
        }
    }
    return Triple(m, e, d)
}

// ─── Shared drawing ──────────────────────────────────────────────────────────

/** A small square badge holding [glyph] in [color]. */
@Composable
private fun NspBadge(glyph: Mark, color: Color) {
    Box(
        Modifier.size(30.dp).border(1.dp, color.copy(alpha = color.alpha * 0.6f)),
        contentAlignment = Alignment.Center,
    ) { Emblem(glyph, size = 14.dp, color = color) }
}

/** A quiet chevron, pointing down while [down], else to the end. */
@Composable
private fun NspChevron(down: Boolean = false) {
    Emblem(Mark.Caret, if (down) Modifier.rotate(90f) else Modifier, size = 12.dp, color = Hue.textDim)
}

/** A list's keys for its rows that aren't projects or folders (ints: they never meet a path). */
private const val KEY_NEW = 1
private const val KEY_BROWSE = 2
private const val KEY_FORM = 3
private const val KEY_NONE = 4
private const val KEY_UP = 5
private const val KEY_LOADING = 6
private const val KEY_EMPTY = 7
private const val KEY_TRUNCATED = 8

// ─── Part 2: the project picker ──────────────────────────────────────────────

/**
 * Where a new session runs: a project, a new project's name, or any folder through the browser. With [offerNew] false,
 * neither the New project row nor its naming form is ever shown, whatever is typed; everything else is the same.
 */
@Composable
internal fun WorkspacePicker(
    projects: List<Workspace>,
    root: String?,
    selected: String?,
    newName: String,
    now: Long,
    onPick: (String) -> Unit,
    onNew: (String) -> Unit,
    onDismiss: () -> Unit,
    folders: suspend (path: String, hidden: Boolean) -> Result<Folders>,
    offerNew: Boolean = true,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var formOpen by rememberSaveable { mutableStateOf(selected == NEW_WORKSPACE && newName.isEmpty()) }
    var browseAt by rememberSaveable { mutableStateOf<String?>(null) }
    // The project the browser was opened on (its path), if it was: at that project's own folder, Use means the project.
    var browseFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var flipped by rememberSaveable(stateSaver = nspSetSaver) { mutableStateOf(emptySet<String>()) }
    // The list's place is kept out here, so coming back from the browser finds the list where it was.
    val listState = rememberSaveable(saver = LazyListState.Saver) {
        LazyListState(nspStartIndex(WorkspacePick.bands(projects, root), selected, flipped, offerNew, formOpen && offerNew))
    }
    val firstQuery = remember { arrayOf(query) }
    val openBrowser: (String, Workspace?) -> Unit = { path, from ->
        browseFrom = from?.location
        browseAt = path
    }
    val closeBrowser = { browseAt = null; browseFrom = null }

    ChatDrawer(title = stringResource(R.string.workspace), onDismiss = onDismiss, height = 760.dp, scroll = false) {
        // While the browser shows, the phone's Back does what its Back key does: the list returns. A pop-up is a window
        // of its own and Back goes to it, so the handler is composed inside the pop-up's content; from the list there is
        // none, and the pop-up closes itself.
        BackHandler(enabled = browseAt != null, onBack = closeBrowser)
        val at = browseAt
        if (at != null) {
            val from = browseFrom?.let { path -> projects.firstOrNull { it.location == path } }
            NspBrowser(start = at, selected = selected, project = from, onUse = onPick, onBack = closeBrowser, folders = folders)
            return@ChatDrawer
        }
        Prose(stringResource(R.string.workspace), Modifier.padding(bottom = 10.dp), style = Lettering.banner, color = Hue.text)
        // Without the new-project offer the form never shows (a saved one included).
        val form = formOpen && offerNew
        if (!form) {
            FindBox(query, { query = it }, stringResource(R.string.starter_find_workspaces))
            Spacer(Modifier.height(8.dp))
        }

        val rootWords = root?.let { WorkspacePick.homeShort(it) } ?: TILDE
        val trimmed = query.trim()
        val w = WorkspacePick.toName(query)
        val isPath = trimmed.startsWith(SLASH) || trimmed.startsWith(TILDE)
        val found = if (trimmed.isEmpty()) emptyList() else WorkspacePick.seek(projects, query)
        val groups = remember(projects, root) { WorkspacePick.bands(projects, root) }
        fun open(g: WorkspacePick.Band): Boolean = nspOpen(g, selected, flipped)

        LaunchedEffect(query) {
            if (firstQuery[0] != query) {
                firstQuery[0] = query
                listState.requestScrollToItem(0)
            }
        }

        val offer = w.isNotEmpty() && WorkspacePick.nameAllowed(w) && projects.none { it.name.equals(w, ignoreCase = true) }
        val newSecond = if (offer) rootWords.trimEnd('/') + SLASH + w else stringResource(R.string.starter_fresh_workspace_in, rootWords)
        val browseSecond = if (isPath) trimmed else stringResource(R.string.ns_browse_sub)
        val onNewRow = { if (offer) onNew(w) else formOpen = true }
        val onBrowseRow = {
            when {
                isPath -> openBrowser(trimmed, null)
                // Opened on the selected project: at its folder, Use means it.
                selected != null && selected != NEW_WORKSPACE ->
                    openBrowser(selected.trimEnd('/') + SLASH, projects.firstOrNull { it.location == selected })
                else -> openBrowser(TILDE + SLASH, null)
            }
        }
        val newTitle = stringResource(R.string.fresh_workspace)
        val browseTitle = stringResource(R.string.ns_browse)
        val noMatch = stringResource(R.string.starter_no_match, trimmed)

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = listFoot(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (form) {
                item(key = KEY_FORM) {
                    NspNameForm(
                        start = newName.ifEmpty { w },
                        root = root,
                        onUse = onNew,
                        onCancel = { formOpen = false },
                    )
                }
                return@LazyColumn
            }
            val newRow: LazyListScope.() -> Unit = {
                if (offerNew) item(key = KEY_NEW) { NspOfferRow(Mark.Add, newTitle, newSecond, chosen = selected == NEW_WORKSPACE, onClick = onNewRow) }
            }
            val browseRow: LazyListScope.() -> Unit = {
                item(key = KEY_BROWSE) { NspOfferRow(Mark.Directory, browseTitle, browseSecond, chosen = null, onClick = onBrowseRow) }
            }
            when {
                trimmed.isEmpty() -> { newRow(); browseRow() }
                found.isNotEmpty() && isPath -> browseRow()
                found.isEmpty() && isPath -> { newRow(); browseRow() }
                found.isEmpty() -> newRow()
            }
            if (trimmed.isEmpty()) {
                for (g in groups) {
                    val key = nspGroupKey(g)
                    val isOpen = open(g)
                    item(key = key) {
                        NspGroupHeading(g, isOpen) { flipped = if (key in flipped) flipped - key else flipped + key }
                    }
                    // Keyed by the group too: a project shown in two groups still has two keys.
                    if (isOpen) for (p in g.workspaces) item(key = key + SLASH + p.location) {
                        if (g.category == WorkspacePick.Sort.Latest) NspProjectRow(p, selected, now, openBrowser)
                        else NspProjectLine(p, selected, openBrowser)
                    }
                }
            } else {
                for (p in found) item(key = p.location) { NspProjectRow(p, selected, now, openBrowser) }
                if (found.isEmpty()) item(key = KEY_NONE) {
                    Prose(noMatch, Modifier.padding(vertical = 10.dp), style = Lettering.fine, color = Hue.textDim)
                }
                if (found.isNotEmpty()) newRow()
            }
        }
    }
}

private const val SLASH = "/"
private const val TILDE = "~"

/** Whether group [g] is open: the latest group and the one holding [selected] start open; a tap on its heading flips it. */
private fun nspOpen(g: WorkspacePick.Band, selected: String?, flipped: Set<String>): Boolean {
    val start = g.category == WorkspacePick.Sort.Latest || g.workspaces.any { it.location == selected }
    return start != (nspGroupKey(g) in flipped)
}

/**
 * Where the list opens: the selected project's place as the list is drawn with nothing searched, with the item before it
 * at the top when it's further than a screenful; else the top.
 */
private fun nspStartIndex(groups: List<WorkspacePick.Band>, selected: String?, flipped: Set<String>, offerNew: Boolean, form: Boolean): Int {
    // The rows before the groups: New project (when offered) and Choose a folder.
    var i = if (offerNew) 2 else 1
    var place = -1
    for (g in groups) {
        i++
        if (nspOpen(g, selected, flipped)) for (p in g.workspaces) {
            if (p.location == selected && place < 0) place = i
            i++
        }
    }
    return if (form || place <= 3 + WorkspacePick.LATEST) 0 else place - 1
}

/** A group's stable key: its kind and its label. */
private fun nspGroupKey(g: WorkspacePick.Band): String = g.category.name + SLASH + (g.caption ?: "")

/** Keeps a set of strings across the screen being rebuilt. */
private val nspSetSaver = listSaver<Set<String>, String>(
    save = { ArrayList(it) },
    restore = { it.toSet() },
)

/** A group's heading: one target the full width that opens and closes the group. */
@Composable
private fun NspGroupHeading(g: WorkspacePick.Band, open: Boolean, onFlip: () -> Unit) {
    val view = LocalView.current
    val label = when (g.category) {
        WorkspacePick.Sort.Latest -> stringResource(R.string.starter_lately)
        WorkspacePick.Sort.Checkouts -> stringResource(R.string.starter_worktrees, g.caption ?: "")
        else -> g.caption ?: ""
    }
    val mono = g.category == WorkspacePick.Sort.Top || g.category == WorkspacePick.Sort.Directory
    val clickLabel = stringResource(if (open) R.string.ns_part_hide else R.string.ns_part_show)
    val state = stringResource(if (open) R.string.ns_part_open else R.string.ns_part_closed)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = clickLabel,
            ) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onFlip()
            }
            .semantics { stateDescription = state },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PartTitle(label, mono = mono, trail = g.workspaces.size.toString(), modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        NspChevron(down = open)
    }
}

/** Into [p]'s own folder in the browser, opened on [p]. */
private fun nspInto(p: Workspace, open: (String, Workspace?) -> Unit) = open(p.location.trimEnd('/') + SLASH, p)

/** A project as a row: its name, its path, its age, the chosen mark and a chevron; a tap goes into its folder. */
@Composable
private fun NspProjectRow(p: Workspace, selected: String?, now: Long, open: (String, Workspace?) -> Unit) {
    val chosen = p.location == selected
    val path = WorkspacePick.homeShort(p.location)
    val age = p.recentTime?.let { sinceText(it, now) }
    val said = listOfNotNull(p.name, path, age).joinToString(COMMA)
    val inside = stringResource(R.string.ns_browse_inside, p.name)
    SelectRow(onClick = { nspInto(p, open) }, chosen = chosen, radio = false, said = said, onClickLabel = inside) {
        Column(Modifier.weight(1f).padding(start = 12.dp, top = 6.dp, bottom = 6.dp).clearAndSetSemantics {}) {
            Prose(p.name, style = Lettering.main, color = Hue.text)
            Prose(path, style = Lettering.codeSmall, color = Hue.textDim)
        }
        if (age != null) {
            Spacer(Modifier.width(8.dp))
            Imprint(Mark.Watch, age, Modifier.clearAndSetSemantics {})
        }
        Spacer(Modifier.width(8.dp))
        PickedMark(chosen)
        Spacer(Modifier.width(8.dp))
        NspChevron()
        Spacer(Modifier.width(12.dp))
    }
}

/** A project as one line: its name, its folder's own name when that differs, the chosen mark, a chevron; a tap goes in. */
@Composable
private fun NspProjectLine(p: Workspace, selected: String?, open: (String, Workspace?) -> Unit) {
    val chosen = p.location == selected
    val look = nspLook()
    val folder = FolderPick.name(p.location)
    val words: AnnotatedString = buildAnnotatedString {
        append(p.name)
        if (folder != p.name) {
            append(SPACE)
            withStyle(SpanStyle(fontFamily = look.mono, fontSize = Lettering.codeSmall.fontSize, color = Hue.textDim)) { append(folder) }
        }
    }
    val inside = stringResource(R.string.ns_browse_inside, p.name)
    SelectRow(
        onClick = { nspInto(p, open) }, chosen = chosen, radio = false,
        said = p.name + COMMA + WorkspacePick.homeShort(p.location), onClickLabel = inside,
    ) {
        Prose(words, Modifier.weight(1f).padding(start = 12.dp, top = 8.dp, bottom = 8.dp).clearAndSetSemantics {}, style = Lettering.main, color = Hue.text)
        Spacer(Modifier.width(8.dp))
        PickedMark(chosen)
        Spacer(Modifier.width(8.dp))
        NspChevron()
        Spacer(Modifier.width(12.dp))
    }
}

/** New project or Choose a folder: a badge, the title in the accent, its second line; [chosen] null: a chevron instead. */
@Composable
private fun NspOfferRow(glyph: Mark, title: String, second: String, chosen: Boolean?, onClick: () -> Unit) {
    SelectRow(onClick = onClick, chosen = chosen == true, radio = true, said = title + COMMA + second) {
        Spacer(Modifier.width(10.dp))
        Box(Modifier.clearAndSetSemantics {}) { NspBadge(glyph, Hue.highlight) }
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 6.dp, bottom = 6.dp).clearAndSetSemantics {}) {
            Prose(title, style = Lettering.main, color = Hue.highlight)
            Prose(second, style = Lettering.codeSmall, color = Hue.textDim)
        }
        Spacer(Modifier.width(8.dp))
        if (chosen == null) NspChevron() else PickedMark(chosen)
        Spacer(Modifier.width(12.dp))
    }
}

/** The form for naming a new project. */
@Composable
private fun NspNameForm(start: String, root: String?, onUse: (String) -> Unit, onCancel: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(start) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val valid = WorkspacePick.nameAllowed(name)
    val hint = stringResource(R.string.fresh_workspace_cue)
    val use = { if (WorkspacePick.nameAllowed(name)) onUse(name.trim()) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Prose(stringResource(R.string.starter_naming_it), style = Lettering.fine, color = Hue.textMuted)
        TextInput(
            value = name,
            onValueChange = { name = it.replace(' ', '-') },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = hint,
            help = stringResource(R.string.fresh_workspace_creates, (root ?: TILDE).trimEnd('/') + SLASH + name.trim().ifEmpty { hint }),
            error = if (name.isNotEmpty() && !valid) stringResource(R.string.fresh_workspace_malformed) else null,
            code = true,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            onDone = use,
            said = stringResource(R.string.fresh_workspace),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(stringResource(R.string.starter_employ_naming), use, Modifier.weight(2f), kind = ButtonKind.Main, enabled = valid)
            Button(stringResource(R.string.abort), onCancel, Modifier.weight(1f), kind = ButtonKind.Quiet)
        }
    }
}

private const val COMMA = ", "
private const val SPACE = " "

// ─── Part 3: the folder browser ──────────────────────────────────────────────

/** The listing kept: the folder it was asked for (null: forgotten after a failure) and the answer. */
private class NspKept(val asked: String?, val listing: Folders)

/** Lists a folder's folders on the server; Use picks the folder it's on. */
@Composable
private fun ColumnScope.NspBrowser(
    start: String,
    selected: String?,
    project: Workspace?,
    onUse: (String) -> Unit,
    onBack: () -> Unit,
    folders: suspend (path: String, hidden: Boolean) -> Result<Folders>,
) {
    var field by rememberSaveable { mutableStateOf(start) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var kept by remember { mutableStateOf<NspKept?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Whether the next request goes out at once (the first, a tap, the switch) rather than after the quiet.
    val atOnce = remember { booleanArrayOf(true) }

    val (folder, typed) = FolderPick.split(field)
    LaunchedEffect(folder, hidden) {
        if (atOnce[0]) atOnce[0] = false else delay(250)
        val answer = folders(folder, hidden)
        ensureActive()
        answer.fold(
            onSuccess = { kept = NspKept(folder, it); error = null },
            onFailure = { e ->
                error = e.message ?: e.toString()
                kept = kept?.let { NspKept(null, it.listing) }
            },
        )
    }

    val k = kept
    val current = k?.takeIf { it.asked == folder && error == null }?.listing
    val home = current?.home ?: k?.listing?.home
    val shown = current?.let { FolderPick.matching(it.folders, typed) }.orEmpty()
    // At the project it was opened on, with nothing typed after it, Use means that project at once, listed or not.
    val means = project?.takeIf { typed.isEmpty() && nspAt(folder, it.location, home) }?.location
        ?: current?.let { FolderPick.chosen(it, typed) }
    fun go(path: String) {
        atOnce[0] = true
        field = FolderPick.field(path, home)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(current?.path) { listState.requestScrollToItem(0) }

    // 1. Back, the title, the hidden switch.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MarkButton(Mark.Return, stringResource(R.string.go_previous), onBack)
        Prose(stringResource(R.string.ns_folder_title), Modifier.weight(1f).padding(horizontal = 8.dp), style = Lettering.banner, color = Hue.text)
        NspHiddenSwitch(hidden) {
            atOnce[0] = true
            hidden = it
        }
    }
    Spacer(Modifier.height(8.dp))
    // 2. The path box.
    TextInput(
        value = field,
        onValueChange = { field = it },
        modifier = Modifier.fillMaxWidth(),
        placeholder = stringResource(R.string.ns_folder_path),
        code = true,
        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        onDone = { means?.let(onUse) },
        said = stringResource(R.string.ns_folder_path),
        glyph = Mark.Directory,
        clearable = true,
    )
    // 3. The error.
    error?.let {
        Spacer(Modifier.height(6.dp))
        Prose(it, style = Lettering.fine, color = Hue.alarm)
    }
    // 4. The crumbs.
    if (k != null) NspCrumbs(FolderPick.crumbs(k.listing.path, k.listing.home)) { go(it) }
    Spacer(Modifier.height(4.dp))
    // 5. The list.
    val upWords = stringResource(R.string.parent_folder)
    val emptyWords = if (typed.isEmpty()) stringResource(R.string.ns_folder_empty) else stringResource(R.string.starter_no_match, typed)
    val truncatedWords = current?.let { stringResource(R.string.ns_folder_truncated, it.folders.size, it.total) }
    val loadingWords = stringResource(R.string.pulling)
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = listFoot(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (current == null) {
            if (error == null) item(key = KEY_LOADING) { BusyLine(loadingWords, Modifier.padding(vertical = 10.dp)) }
            return@LazyColumn
        }
        val parent = current.parent
        if (parent != null && typed.isEmpty()) item(key = KEY_UP) {
            NspFolderLine(Mark.Rise, upWords, FolderPick.tilde(parent, home), chosen = false, folder = false) { go(parent) }
        }
        for (f in shown) item(key = f.path) {
            NspFolderLine(Mark.Directory, f.name, null, chosen = f.path == selected, folder = true) { go(f.path) }
        }
        if (shown.isEmpty()) item(key = KEY_EMPTY) {
            Prose(emptyWords, Modifier.padding(vertical = 10.dp), style = Lettering.fine, color = Hue.textDim)
        }
        if (current.truncated && truncatedWords != null) item(key = KEY_TRUNCATED) {
            Prose(truncatedWords, Modifier.padding(vertical = 6.dp), style = Lettering.fine, color = Hue.textDim)
        }
    }
    // 6. What Use means.
    Prose(means?.let { FolderPick.tilde(it, home) } ?: "", Modifier.fillMaxWidth().padding(vertical = 6.dp), style = Lettering.codeSmall, color = Hue.textDim)
    // 7. Use.
    Button(
        text = means?.let { stringResource(R.string.ns_use_folder, FolderPick.name(it)) } ?: stringResource(R.string.ns_use_this_folder),
        onClick = { means?.let(onUse) },
        modifier = Modifier.fillMaxWidth(),
        kind = ButtonKind.Main,
        enabled = means != null,
    )
}

/** Whether the box's [folder] is the folder at [path], as written or `~`-shortened. */
private fun nspAt(folder: String, path: String, home: String?): Boolean {
    val f = folder.trimEnd('/').ifEmpty { SLASH }
    val p = path.trimEnd('/').ifEmpty { SLASH }
    return f == p || f == FolderPick.tilde(p, home) || f == WorkspacePick.homeShort(p)
}

/** The hidden folders' switch: a small square box with its word, lit while on. */
@Composable
private fun NspHiddenSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val said = stringResource(R.string.ns_folder_hidden_said)
    val tone = if (on) Hue.highlight else Hue.textDim
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .toggleable(
                value = on,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clearAndSetSemantics {}
                .then(if (on) Modifier.background(Hue.highlight.copy(alpha = 0.15f)) else Modifier)
                .border(1.dp, tone)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) { Prose(stringResource(R.string.ns_folder_hidden), style = Lettering.fine, color = tone) }
    }
}

/** The crumbs: one sideways-scrolling row kept at its end; every crumb but the last goes into its path. */
@Composable
private fun NspCrumbs(crumbs: List<Pair<String, String>>, onGo: (String) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(crumbs) { snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
    val look = nspLook()
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        crumbs.forEachIndexed { i, (name, path) ->
            val last = i == crumbs.lastIndex
            if (i > 0) Emblem(Mark.Caret, size = 10.dp, color = Hue.textFaint)
            val tap = if (last) Modifier else Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
            ) { onGo(path) }
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .then(tap)
                    .clearAndSetSemantics { contentDescription = path; if (!last) { role = Role.Button; onClick { onGo(path); true } } }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Prose(name, style = Lettering.code.copy(fontFamily = look.mono), color = if (last) Hue.text else Hue.textMuted)
            }
        }
    }
}

/** A folder line: its glyph, its name, its second line; a folder ends in a chevron. */
@Composable
private fun NspFolderLine(glyph: Mark, name: String, second: String?, chosen: Boolean, folder: Boolean, onClick: () -> Unit) {
    val said = if (folder) stringResource(R.string.documents_line_folder, name) else listOfNotNull(name, second).joinToString(COMMA)
    SelectRow(onClick = onClick, chosen = chosen, radio = false, said = said) {
        Spacer(Modifier.width(12.dp))
        Emblem(glyph, size = 16.dp, color = if (folder) Hue.highlight else Hue.textMuted)
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 6.dp, bottom = 6.dp).clearAndSetSemantics {}) {
            Prose(name, style = Lettering.main, color = Hue.text)
            if (second != null) Prose(second, style = Lettering.codeSmall, color = Hue.textDim)
        }
        if (folder) {
            Spacer(Modifier.width(8.dp))
            NspChevron()
        }
        Spacer(Modifier.width(12.dp))
    }
}

// ─── Part 4: the mode picker ─────────────────────────────────────────────────

private const val TAP_NOW = 0
private const val TAP_ASK = 1
private const val TAP_NOTHING = 2

/** What a tap on [mode] does while [current] is chosen, [case] the think-twice case found (null: none could be read). */
private fun nspModeTap(mode: String, current: String, case: Fault?): Int = when {
    mode == current || !needsDoubleCheck(mode) -> TAP_NOW
    case != null -> TAP_ASK
    nspBypass(mode) -> TAP_NOTHING
    else -> TAP_NOW
}

/** Bypass: the mode drawn with the struck shield. */
private fun nspBypass(mode: String): Boolean = modeMark(mode) == Mark.GuardOff

/** The permission-mode picker: a row for each of [modes], [mode] chosen; Auto and Bypass ask to think twice first. */
@Composable
internal fun ModeDrawer(mode: String, onPick: (String) -> Unit, onDismiss: () -> Unit, modes: List<String> = CHOOSABLE) {
    val context = LocalContext.current
    var askId by rememberSaveable { mutableStateOf<String?>(null) }
    var askMode by rememberSaveable { mutableStateOf<String?>(null) }
    val title = stringResource(R.string.level)
    ChatDrawer(title = title, onDismiss = onDismiss) {
        val asked = askMode
        val case = askId?.let { Faults.lookup(context, it) }
        if (asked != null && case != null) {
            DoubleCheckCard(
                mode = asked,
                incident = case,
                onKeep = { askId = null; askMode = null },
                onGoOn = { askId = null; askMode = null; onPick(asked) },
            )
            return@ChatDrawer
        }
        Prose(title, Modifier.padding(bottom = 10.dp), style = Lettering.banner, color = Hue.text)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in modes) NspModeRow(m, m == mode) {
                val found = if (m != mode && needsDoubleCheck(m)) Faults.next(context) else null
                when (nspModeTap(m, mode, found)) {
                    TAP_NOW -> onPick(m)
                    TAP_ASK -> { askId = found?.ref; askMode = m }
                    else -> {}
                }
            }
        }
    }
}

/** A mode row: a badge with the mode's glyph, its name and line, the chosen mark. */
@Composable
private fun NspModeRow(mode: String, chosen: Boolean, onClick: () -> Unit) {
    val tone = modeColour(mode)
    val title = modeName(mode)
    val line = modeRow(mode)
    SelectRow(onClick = onClick, chosen = chosen, radio = true, said = title + DOT + line) {
        Spacer(Modifier.width(10.dp))
        Box(Modifier.clearAndSetSemantics {}) { NspBadge(modeMark(mode), tone ?: if (chosen) Hue.highlight else Hue.textMuted) }
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 8.dp, bottom = 8.dp).clearAndSetSemantics {}) {
            Prose(title, style = Lettering.main, color = tone ?: Hue.text)
            Prose(line, style = Lettering.fine, color = Hue.textDim)
        }
        Spacer(Modifier.width(8.dp))
        PickedMark(chosen)
        Spacer(Modifier.width(12.dp))
    }
}

private const val DOT = ". "

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.session.ChatSheet
import com.prudnikweb.hypernova.data.FolderPick
import com.prudnikweb.hypernova.data.Folders
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphButton
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.Incidents
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.components.PickRow
import com.prudnikweb.hypernova.data.Project
import com.prudnikweb.hypernova.data.ProjectPick
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Stamp
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.ThinkTwiceCard
import com.prudnikweb.hypernova.ui.theme.Type
import android.view.View
import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.frostedGlass
import com.prudnikweb.hypernova.ui.components.glassChoice
import com.prudnikweb.hypernova.ui.components.modeGlyph
import com.prudnikweb.hypernova.ui.components.needsThinkTwice
import androidx.compose.ui.res.stringResource

// ─── Part 1: the chips ─────────────────────────────────────────────────────────

private fun View.tick() {
    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}

@Composable
internal fun PickChip(said: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color? = null, content: @Composable RowScope.() -> Unit) {
    val view = LocalView.current
    val look = LocalConsole.current
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val change = stringResource(R.string.ns_change)
    val box = if (look != null) {
        Modifier
            .heightIn(min = 36.dp)
            .background(if (held) look.pressed else look.panel, RectangleShape)
            .border(1.dp, tint?.copy(alpha = 0.6f) ?: look.line, RectangleShape)
            .padding(start = 12.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
    } else {
        Modifier
            .offset(y = if (held) 1.dp else 0.dp)
            .alpha(if (held) 0.8f else 1f)
            .height(36.dp)
            .frostedGlass(glow = null, glowX = 0.dp, dense = true, tint = tint)
            .padding(start = 12.dp, end = 10.dp)
    }
    Box(
        modifier
            .clickable(interactionSource = source, indication = null, onClickLabel = change, role = Role.Button) {
                view.tick()
                onClick()
            }
            .semantics { contentDescription = said }
            .padding(vertical = 6.dp),
    ) {
        Row(Modifier.clearAndSetSemantics { }.then(box), verticalAlignment = Alignment.CenterVertically) {
            content()
            Spacer(Modifier.width(6.dp))
            Icon(Glyph.Chevron, Modifier.rotate(90f), size = 10.dp, color = HN.inkDim, stroke = 1.3.dp)
        }
    }
}

@Composable
internal fun ChipText(text: String, color: Color = HN.ink, modifier: Modifier = Modifier) {
    HText(text, modifier, style = Type.small.copy(fontWeight = FontWeight(600)), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun ChipRow(
    project: @Composable () -> Unit,
    model: List<@Composable () -> Unit>,
    mode: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    effort: List<@Composable () -> Unit> = emptyList(),
) {
    if (LocalConsole.current != null) {
        FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            project()
            model.firstOrNull()?.invoke()
            effort.firstOrNull()?.invoke()
            mode.firstOrNull()?.invoke()
        }
        return
    }
    val groups: List<@Composable () -> Unit> = listOf(
        { Box { project() } },
        { model.forEach { v -> Box { v() } } },
        { effort.forEach { v -> Box { v() } } },
        { mode.forEach { v -> Box { v() } } },
    )
    Layout(contents = groups, modifier = modifier) { (pm, mm, em, dm), constraints ->
        val rowW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE / 2
        val loose = Constraints(maxHeight = constraints.maxHeight)
        val ms = mm.map { it.measure(loose) }
        val es = em.map { it.measure(loose) }
        val ds = dm.map { it.measure(loose) }
        val chips = 1 + (if (ms.isNotEmpty()) 1 else 0) + (if (es.isNotEmpty()) 1 else 0) + (if (ds.isNotEmpty()) 1 else 0)
        val gapPx = gap.roundToPx()
        val gaps = gapPx * (chips - 1).coerceAtLeast(0)
        val p = pm.first()
        val need = p.maxIntrinsicWidth(if (constraints.hasBoundedHeight) constraints.maxHeight else Constraints.Infinity)
        val w = need.coerceAtLeast(112.dp.roundToPx()).coerceAtMost((rowW * 0.6f).toInt())
        val (mi, ei, di) = chipVariants(ms.map { it.width }, es.map { it.width }, ds.map { it.width }, rowW - w - gaps)
        val chosen = listOfNotNull(ms.getOrNull(mi), es.getOrNull(ei), ds.getOrNull(di))
        val left = (rowW - gaps - chosen.sumOf { it.width }).coerceAtLeast(0)
        val pp = p.measure(Constraints(maxWidth = left, maxHeight = constraints.maxHeight))
        val placed = listOf(pp) + chosen
        val height = placed.maxOf { it.height }.coerceIn(constraints.minHeight, constraints.maxHeight)
        val width = (placed.sumOf { it.width } + gapPx * (placed.size - 1)).coerceIn(constraints.minWidth, constraints.maxWidth)
        layout(width, height) {
            var x = 0
            placed.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gapPx
            }
        }
    }
}

internal fun chipVariants(model: List<Int>, effort: List<Int>, mode: List<Int>, room: Int): Triple<Int, Int, Int> {
    var m = 0
    var e = 0
    var d = 0
    fun total() = (model.getOrNull(m) ?: 0) + (effort.getOrNull(e) ?: 0) + (mode.getOrNull(d) ?: 0)
    while (total() > room) {
        when {
            m < model.size - 1 -> m++
            e < effort.size - 1 -> e++
            d < mode.size - 1 -> d++
            else -> break
        }
    }
    return Triple(m, e, d)
}

// ─── Part 2: the project picker ────────────────────────────────────────────────

/** What fills the picker's pop-up: the rows, the form for a new project's name, or the folder browser from a place. */
private sealed interface Pane {
    data object Rows : Pane
    data object NameForm : Pane
    data class Browser(val from: String) : Pane
}

/** Kept as one string: `r`, `f`, or `b` followed by where the browser opened. */
private val PaneSaver = Saver<MutableState<Pane>, String>(
    save = { state ->
        when (val p = state.value) {
            Pane.Rows -> "r"
            Pane.NameForm -> "f"
            is Pane.Browser -> "b" + p.from
        }
    },
    restore = { s ->
        mutableStateOf(
            when (s.firstOrNull()) {
                'f' -> Pane.NameForm
                'b' -> Pane.Browser(s.drop(1))
                else -> Pane.Rows
            },
        )
    },
)

/** The parts the person opened (true) or closed (false) by hand, kept as `+key` / `-key`. */
private val HandSetSaver = listSaver<SnapshotStateMap<String, Boolean>, String>(
    save = { m -> m.map { (k, open) -> (if (open) "+" else "-") + k } },
    restore = { saved -> mutableStateMapOf<String, Boolean>().apply { saved.forEach { put(it.drop(1), it.startsWith("+")) } } },
)

/** The two rows that can stand around the projects. */
private enum class Lead { Create, Browse }

/** Which of [Lead] go before and after the projects, for the box's words and how many projects they find. */
private class Frame(val before: List<Lead>, val after: List<Lead>)

private fun frameFor(words: String, hits: Int): Frame {
    val asked = words.trim()
    val looksLikePath = asked.startsWith("/") || asked.startsWith("~")
    return when {
        asked.isEmpty() -> Frame(listOf(Lead.Create, Lead.Browse), emptyList())
        hits > 0 -> Frame(if (looksLikePath) listOf(Lead.Browse) else emptyList(), listOf(Lead.Create))
        looksLikePath -> Frame(listOf(Lead.Create, Lead.Browse), emptyList())
        else -> Frame(listOf(Lead.Create), emptyList())
    }
}

/** One entry of the picker's list. */
private sealed interface PickItem {
    val key: String

    data class Head(val group: ProjectPick.Group, val open: Boolean) : PickItem {
        override val key get() = "head:" + groupKey(group)
    }

    /** A project under a part's heading; [recent] draws it as a row with its age and a browse mark. */
    data class Member(val group: ProjectPick.Group, val project: Project, val recent: Boolean) : PickItem {
        override val key get() = "member:" + groupKey(group) + ":" + project.path
    }

    data class Hit(val project: Project) : PickItem {
        override val key get() = "hit:" + project.path
    }

    data class Leading(val which: Lead) : PickItem {
        override val key get() = "lead:" + which.name
    }

    data object Miss : PickItem {
        override val key get() = "miss"
    }
}

private fun groupKey(g: ProjectPick.Group): String = g.kind.name + "/" + (g.label ?: "")

private fun openAtFirst(g: ProjectPick.Group, selected: String?): Boolean =
    g.kind == ProjectPick.Kind.Recent || g.projects.any { it.path == selected }

/** The list's entries, top to bottom. [handSet]: the parts the person opened or closed. */
private fun pickItems(
    words: String,
    projects: List<Project>,
    parts: List<ProjectPick.Group>,
    selected: String?,
    handSet: Map<String, Boolean>,
): List<PickItem> {
    val hits = ProjectPick.search(projects, words)
    val frame = frameFor(words, hits.size)
    val out = ArrayList<PickItem>()
    frame.before.forEach { out += PickItem.Leading(it) }
    if (words.isBlank()) {
        for (g in parts) {
            val open = handSet[groupKey(g)] ?: openAtFirst(g, selected)
            out += PickItem.Head(g, open)
            if (open) g.projects.forEach { out += PickItem.Member(g, it, g.kind == ProjectPick.Kind.Recent) }
        }
    } else {
        if (hits.isEmpty()) out += PickItem.Miss
        hits.forEach { out += PickItem.Hit(it) }
    }
    frame.after.forEach { out += PickItem.Leading(it) }
    return out
}

@Composable
internal fun ProjectPicker(
    projects: List<Project>,
    root: String?,
    selected: String?,
    newName: String,
    now: Long,
    onPick: (String) -> Unit,
    onNew: (String) -> Unit,
    onDismiss: () -> Unit,
    folders: suspend (path: String, hidden: Boolean) -> Result<Folders>,
) {
    val view = LocalView.current
    var words by rememberSaveable { mutableStateOf("") }
    var pane by rememberSaveable(saver = PaneSaver) {
        mutableStateOf(if (selected == NEW_PROJECT && newName.isEmpty()) Pane.NameForm else Pane.Rows)
    }
    val handSet = rememberSaveable(saver = HandSetSaver) { mutableStateMapOf() }

    val parts = ProjectPick.groups(projects, root)
    val projectsDir = root?.let { ProjectPick.tilde(it) } ?: "~"
    val wanted = ProjectPick.asName(words)
    val freshName = wanted.takeIf { w ->
        w.isNotEmpty() && ProjectPick.validName(w) && projects.none { it.name.equals(w, ignoreCase = true) }
    }

    val firstIndex = remember {
        val place = pickItems("", projects, parts, selected, emptyMap())
            .indexOfFirst { it is PickItem.Member && it.project.path == selected }
        if (place > 3 + ProjectPick.RECENT) place - 1 else 0
    }
    val scroller = rememberLazyListState(firstIndex)
    LaunchedEffect(scroller) {
        snapshotFlow { words }.drop(1).collect { scroller.requestScrollToItem(0) }
    }

    ChatSheet(title = stringResource(R.string.project), onDismiss = onDismiss, height = 640.dp, scroll = false) {
        when (val p = pane) {
            is Pane.Browser -> FolderBrowser(p.from, selected, folders, onUse = onPick, onBack = { pane = Pane.Rows })
            Pane.NameForm -> {
                HText(stringResource(R.string.project), style = Type.title, color = HN.ink)
                Spacer(Modifier.height(12.dp))
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroller, contentPadding = listBottom()) {
                    item("form") {
                        NewProjectForm(newName.ifEmpty { wanted }, projectsDir, onUse = onNew, onCancel = { pane = Pane.Rows })
                    }
                }
            }
            Pane.Rows -> {
                HText(stringResource(R.string.project), style = Type.title, color = HN.ink)
                Spacer(Modifier.height(12.dp))
                SearchField(words, { words = it }, stringResource(R.string.ns_search_projects))
                Spacer(Modifier.height(4.dp))
                val asked = words.trim()
                val createSub = freshName?.let { "$projectsDir/$it" } ?: stringResource(R.string.ns_new_project_in, projectsDir)
                val browseSub = asked.takeIf { it.startsWith("/") || it.startsWith("~") }
                val items = pickItems(words, projects, parts, selected, handSet)
                val missWords = stringResource(R.string.ns_no_match, asked)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroller, contentPadding = listBottom()) {
                    items(items, key = { it.key }) { item ->
                        when (item) {
                            is PickItem.Leading -> when (item.which) {
                                Lead.Create -> CreateRow(createSub, chosen = selected == NEW_PROJECT) {
                                    if (freshName != null) onNew(freshName) else pane = Pane.NameForm
                                }
                                Lead.Browse -> BrowseRow(browseSub ?: stringResource(R.string.ns_browse_sub)) {
                                    pane = Pane.Browser(
                                        browseSub
                                            ?: selected?.takeIf { it != NEW_PROJECT }?.let { it.trimEnd('/') + "/" }
                                            ?: "~/",
                                    )
                                }
                            }
                            is PickItem.Head -> PartHeading(item.group, item.open) {
                                view.tick()
                                handSet[groupKey(item.group)] = !item.open
                            }
                            is PickItem.Member ->
                                if (item.recent) {
                                    ProjectRow(item.project, item.project.path == selected, now, onPick) {
                                        pane = Pane.Browser(item.project.path.trimEnd('/') + "/")
                                    }
                                } else {
                                    ProjectBrief(item.project, item.project.path == selected, onPick)
                                }
                            is PickItem.Hit -> ProjectRow(item.project, item.project.path == selected, now, onPick, browse = null)
                            PickItem.Miss -> HText(missWords, Modifier.padding(horizontal = 10.dp, vertical = 14.dp), style = Type.small, color = HN.inkDim)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PartHeading(g: ProjectPick.Group, open: Boolean, onFlip: () -> Unit) {
    val words = when (g.kind) {
        ProjectPick.Kind.Recent -> stringResource(R.string.ns_recent)
        ProjectPick.Kind.Worktrees -> stringResource(R.string.ns_worktrees, g.label ?: "")
        else -> g.label ?: ""
    }
    val codeFace = g.kind == ProjectPick.Kind.Root || g.kind == ProjectPick.Kind.Folder
    val clickLabel = stringResource(if (open) R.string.ns_part_hide else R.string.ns_part_show)
    val state = stringResource(if (open) R.string.ns_part_open else R.string.ns_part_closed)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = clickLabel, role = Role.Button, onClick = onFlip)
            .semantics { stateDescription = state },
        verticalAlignment = Alignment.Bottom,
    ) {
        PartHeader(words, codeFace, g.projects.size.toString(), modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Icon(Glyph.Chevron, Modifier.padding(bottom = 8.dp).rotate(if (open) 90f else 0f), size = 10.dp, color = HN.inkDim, stroke = 1.3.dp)
    }
}

@Composable
private fun ProjectRow(p: Project, chosen: Boolean, now: Long, onPick: (String) -> Unit, browse: (() -> Unit)?) {
    val path = ProjectPick.tilde(p.path)
    val age = p.lastActivityAt?.let { ago(it, now) }
    val said = listOfNotNull(p.name, path, age).filter { it.isNotEmpty() }.joinToString(", ")
    val browseSaid = stringResource(R.string.ns_browse_inside, p.name)
    PickRow(onClick = { onPick(p.path) }, chosen = chosen, radio = true, said = said, min = 56.dp) {
        Column(Modifier.weight(1f).clearAndSetSemantics { }) {
            HText(p.name, style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            HText(path, style = Type.monoSmall, color = HN.inkDim, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        if (age != null) {
            Spacer(Modifier.width(10.dp))
            Stamp(Glyph.Clock, age, Modifier.clearAndSetSemantics { })
        }
        ChosenMark(chosen)
        if (browse != null) {
            Box(
                Modifier
                    .size(44.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = browseSaid, role = Role.Button, onClick = browse)
                    .semantics { contentDescription = browseSaid },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
            }
        }
    }
}

/** A project under a part other than Recent: its name and, when it differs, its folder's own name. */
@Composable
private fun ProjectBrief(p: Project, chosen: Boolean, onPick: (String) -> Unit) {
    val path = ProjectPick.tilde(p.path)
    val folder = FolderPick.name(p.path)
    PickRow(onClick = { onPick(p.path) }, chosen = chosen, radio = true, said = "${p.name}, $path", min = 48.dp) {
        Row(Modifier.weight(1f).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            HText(p.name, Modifier.weight(1f, fill = false), style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (folder != p.name) {
                Spacer(Modifier.width(10.dp))
                HText(folder, Modifier.weight(1f, fill = false), style = Type.monoSmall, color = HN.inkDim, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        ChosenMark(chosen)
    }
}

@Composable
private fun CreateRow(sub: String, chosen: Boolean, onClick: () -> Unit) {
    LeadingRow(stringResource(R.string.new_project), sub, chosen, onClick, badge = { Icon(Glyph.Plus, size = 12.dp, color = HN.accent) }) {
        ChosenMark(chosen)
    }
}

@Composable
private fun BrowseRow(sub: String, onClick: () -> Unit) {
    LeadingRow(stringResource(R.string.ns_browse), sub, chosen = false, onClick, badge = { Icon(Glyph.Folder, size = 14.dp, color = HN.accent, stroke = 1.3.dp) }) {
        Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
    }
}

/** New project and Choose a folder: a glass badge, the title over [sub], then [end]. */
@Composable
private fun LeadingRow(
    title: String,
    sub: String,
    chosen: Boolean,
    onClick: () -> Unit,
    badge: @Composable () -> Unit,
    end: @Composable () -> Unit,
) {
    PickRow(onClick = onClick, chosen = chosen, radio = true, said = "$title, $sub", min = 56.dp) {
        Box(
            Modifier.size(28.dp).choiceShape(null).frostedGlass(glow = HN.accent, glowX = 14.dp, dense = true),
            contentAlignment = Alignment.Center,
        ) { badge() }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).clearAndSetSemantics { }) {
            HText(title, style = Type.body, color = HN.accent, maxLines = 1)
            HText(sub, style = Type.monoSmall, color = HN.inkDim, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        end()
    }
}

@Composable
private fun NewProjectForm(start: String, dirShown: String, onUse: (String) -> Unit, onCancel: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(start) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val valid = ProjectPick.validName(name)
    val hint = stringResource(R.string.new_project_hint)
    val error = if (name.isNotEmpty() && !valid) stringResource(R.string.new_project_invalid) else null
    val help = stringResource(R.string.new_project_creates, "$dirShown/${name.trim().ifEmpty { hint }}")
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        HText(stringResource(R.string.ns_name_it), style = Type.small, color = HN.inkMuted)
        Spacer(Modifier.height(8.dp))
        TextInput(
            value = name,
            onValueChange = { name = it.replace(' ', '-') },
            modifier = Modifier.focusRequester(focus),
            placeholder = hint,
            help = help,
            error = error,
            code = true,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            onDone = { if (ProjectPick.validName(name)) onUse(name.trim()) },
            said = stringResource(R.string.new_project),
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(R.string.ns_use_name), { onUse(name.trim()) }, Modifier.weight(1f), kind = ButtonKind.Main, enabled = valid)
            Button(stringResource(R.string.cancel), onCancel, kind = ButtonKind.Quiet)
        }
    }
}

// ─── Part 3: the folder browser ────────────────────────────────────────────────

/** A listing that came back, with the folder it was asked for. */
private class Answered(val askedFor: String, val listing: Folders)

/**
 * The folder browser's memory. [box] and [showDots] are kept across rebuilding by the caller; the rest lives with the
 * screen. [skipWait] says the next request goes out at once; [ticket] numbers the requests so only the newest is kept.
 */
private class BrowserMemory(boxState: MutableState<String>, dotsState: MutableState<Boolean>) {
    var box by boxState
    var showDots by dotsState
    var answered by mutableStateOf<Answered?>(null)
    var trouble by mutableStateOf<String?>(null)
    var skipWait = true
    private var ticket = 0

    /** The `~` of the last listing that came back. */
    val userDir: String? get() = answered?.listing?.home

    fun goInto(path: String) {
        skipWait = true
        box = FolderPick.field(path, userDir)
    }

    fun setDots(on: Boolean) {
        skipWait = true
        showDots = on
    }

    suspend fun request(folder: String, dots: Boolean, folders: suspend (path: String, hidden: Boolean) -> Result<Folders>) {
        val mine = ++ticket
        if (skipWait) skipWait = false else delay(250)
        val result = folders(folder, dots)
        if (mine != ticket) return
        result.fold(
            onSuccess = { answered = Answered(folder, it); trouble = null },
            onFailure = { trouble = it.message ?: it.toString() },
        )
    }

    /** The listing for [folder], while it's the one that answered and nothing has failed since. */
    fun currentFor(folder: String): Folders? = answered?.takeIf { it.askedFor == folder && trouble == null }?.listing
}

@Composable
private fun FolderBrowser(
    start: String,
    selected: String?,
    folders: suspend (path: String, hidden: Boolean) -> Result<Folders>,
    onUse: (String) -> Unit,
    onBack: () -> Unit,
) {
    val boxState = rememberSaveable { mutableStateOf(start) }
    val dotsState = rememberSaveable { mutableStateOf(false) }
    val memory = remember { BrowserMemory(boxState, dotsState) }

    val (folder, namePart) = FolderPick.split(memory.box)
    val dots = memory.showDots
    LaunchedEffect(folder, dots) { memory.request(folder, dots, folders) }

    val current = memory.currentFor(folder)
    val userDir = memory.userDir
    val shown = current?.let { FolderPick.matching(it.folders, namePart) }.orEmpty()
    val target = current?.let { FolderPick.chosen(it, namePart) }
    val scroller = rememberLazyListState()
    LaunchedEffect(current?.path) { scroller.requestScrollToItem(0) }

    Column(
        Modifier.onPreviewKeyEvent {
            if (it.key == Key.Back && it.type == KeyEventType.KeyUp) { onBack(); true } else it.key == Key.Back
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlyphButton(Glyph.Back, stringResource(R.string.back), onBack)
            Spacer(Modifier.width(4.dp))
            HText(stringResource(R.string.ns_folder_title), Modifier.weight(1f), style = Type.title, color = HN.ink)
            val hiddenSaid = stringResource(R.string.ns_folder_hidden_said)
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .toggleable(dots, remember { MutableInteractionSource() }, indication = null, role = Role.Switch) { memory.setDots(it) }
                    .semantics { contentDescription = hiddenSaid },
                contentAlignment = Alignment.Center,
            ) {
                HText(
                    stringResource(R.string.ns_folder_hidden),
                    Modifier.choiceShape(14.dp).glassChoice(dots, 14.dp).padding(horizontal = 12.dp, vertical = 7.dp),
                    style = Type.small,
                    color = if (dots) HN.accent else HN.inkMuted,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        TextInput(
            value = memory.box,
            onValueChange = { memory.box = it },
            placeholder = stringResource(R.string.ns_folder_path),
            code = true,
            keyboard = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
            onDone = { target?.let(onUse) },
            said = stringResource(R.string.ns_folder_path),
            glyph = Glyph.Folder,
            clearable = true,
        )
        memory.trouble?.let {
            Spacer(Modifier.height(6.dp))
            HText(it, Modifier.padding(horizontal = 4.dp), style = Type.small, color = HN.danger)
        }
        memory.answered?.listing?.let { Crumbs(FolderPick.crumbs(it.path, it.home), memory::goInto) }

        val waiting = stringResource(R.string.loading)
        val upWords = stringResource(R.string.up_one)
        val emptyWords = if (namePart.isEmpty()) stringResource(R.string.ns_folder_empty) else stringResource(R.string.ns_no_match, namePart)
        val cutWords = current?.let { stringResource(R.string.ns_folder_truncated, it.folders.size, it.total) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroller, contentPadding = listBottom()) {
            if (current == null) {
                if (memory.trouble == null) item("waiting") { LoadingLine(waiting, Modifier.padding(horizontal = 10.dp, vertical = 14.dp)) }
                return@LazyColumn
            }
            val parent = current.parent
            if (parent != null && namePart.isEmpty()) {
                item("up") { FolderEntry(upWords, FolderPick.tilde(parent, userDir), up = true, chosen = false) { memory.goInto(parent) } }
            }
            shown.forEach { f ->
                item("dir:${f.path}") { FolderEntry(f.name, null, up = false, chosen = f.path == selected) { memory.goInto(f.path) } }
            }
            if (shown.isEmpty()) {
                item("empty") { HText(emptyWords, Modifier.padding(horizontal = 10.dp, vertical = 14.dp), style = Type.small, color = HN.inkDim) }
            }
            if (current.truncated && cutWords != null) {
                item("cut") { HText(cutWords, Modifier.padding(10.dp), style = Type.small, color = HN.inkDim) }
            }
        }
        Spacer(Modifier.height(6.dp))
        HText(
            target?.let { FolderPick.tilde(it, userDir) } ?: " ",
            Modifier.padding(horizontal = 4.dp),
            style = Type.monoSmall,
            color = HN.inkDim,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        Spacer(Modifier.height(6.dp))
        Button(
            if (target != null) stringResource(R.string.ns_use_folder, FolderPick.name(target)) else stringResource(R.string.ns_use_this_folder),
            { target?.let(onUse) },
            Modifier.fillMaxWidth(),
            kind = ButtonKind.Main,
            enabled = target != null,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Crumbs(crumbs: List<Pair<String, String>>, goInto: (String) -> Unit) {
    val scroll = rememberScrollState()
    // Reversed scrolling: 0 is the end, so the row rests at its end.
    LaunchedEffect(crumbs) { scroll.scrollTo(0) }
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(scroll, reverseScrolling = true),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, (name, path) ->
            if (i > 0) Icon(Glyph.Chevron, size = 8.dp, color = HN.inkGhost)
            val last = i == crumbs.lastIndex
            val tap = if (last) Modifier else Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
            ) { goInto(path) }
            Box(
                Modifier.heightIn(min = 44.dp).then(tap).semantics { contentDescription = path }.padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                HText(name, style = Type.monoSmall, color = if (last) HN.ink else HN.inkMuted, maxLines = 1)
            }
        }
    }
}

/** A folder, or Up ([up]) with [sub] under its words. */
@Composable
private fun FolderEntry(name: String, sub: String?, up: Boolean, chosen: Boolean, onClick: () -> Unit) {
    val said = if (up) listOfNotNull(name, sub).joinToString(", ") else stringResource(R.string.fl_row_folder, name)
    PickRow(onClick = onClick, chosen = chosen, radio = false, said = said, min = 52.dp) {
        Icon(if (up) Glyph.Up else Glyph.Folder, size = 18.dp, color = if (up) HN.inkMuted else HN.accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).clearAndSetSemantics { }) {
            HText(name, style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (sub != null) HText(sub, style = Type.monoSmall, color = HN.inkDim, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        if (!up) Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
    }
}


// ─── Part 4: the mode picker ───────────────────────────────────────────────────

@Composable
internal fun ModeSheet(mode: String, onPick: (String) -> Unit, onDismiss: () -> Unit, modes: List<String> = MODES) {
    val context = LocalContext.current
    var caseId by rememberSaveable { mutableStateOf<String?>(null) }
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    ChatSheet(title = stringResource(R.string.mode), onDismiss = onDismiss) {
        val want = asked
        val case = caseId?.let { Incidents.byId(context, it) }
        if (want != null && case != null) {
            ThinkTwiceCard(
                want,
                case,
                onKeep = { caseId = null; asked = null },
                onGoOn = { caseId = null; asked = null; onPick(want) },
            )
            return@ChatSheet
        }
        HText(stringResource(R.string.mode), style = Type.title, color = HN.ink)
        Spacer(Modifier.height(10.dp))
        modes.forEach { m ->
            ModeRow(m, m == mode) {
                if (m == mode || !needsThinkTwice(m)) {
                    onPick(m)
                } else {
                    val next = Incidents.next(context)
                    when {
                        next != null -> { caseId = next.id; asked = m }
                        m != "bypassPermissions" -> onPick(m)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeRow(mode: String, chosen: Boolean, onClick: () -> Unit) {
    val tone = modeTone(mode)
    val title = modeTitle(mode)
    val blurb = modeLine(mode)
    PickRow(onClick = onClick, chosen = chosen, radio = true, said = "$title. $blurb", min = 56.dp) {
        Box(
            Modifier
                .size(36.dp)
                .clearAndSetSemantics { }
                .choiceShape(null)
                .frostedGlass(glow = tone ?: if (chosen) HN.accent else null, glowX = 18.dp, dense = true),
            contentAlignment = Alignment.Center,
        ) {
            Icon(modeGlyph(mode), size = 18.dp, color = tone ?: if (chosen) HN.accent else HN.inkMuted, stroke = 1.4.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).clearAndSetSemantics { }) {
            HText(title, style = Type.body, color = tone ?: HN.ink, maxLines = 1)
            HText(blurb, style = Type.small, color = HN.inkDim, maxLines = 2)
        }
        ChosenMark(chosen)
    }
}

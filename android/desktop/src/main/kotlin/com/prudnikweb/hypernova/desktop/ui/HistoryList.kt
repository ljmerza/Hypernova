package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.data.FullText
import com.prudnikweb.hypernova.desktop.HistoryLine
import com.prudnikweb.hypernova.desktop.HistoryModel
import com.prudnikweb.hypernova.desktop.HistoryView
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.home.SessionMenuState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.desktop.agoWords

/** The pane's room at its sides. */
private val SIDE_ROOM = 16.dp

/** The widest a line of History grows. */
private val LINE_MAX = 720.dp

/** The widest a row's server name grows before it is cut with an ellipsis. */
private val SERVER_MAX = 160.dp

/** The scrollbar thumb's strength at rest and under the pointer. */
private const val THUMB_REST = 0.12f
private const val THUMB_HOVER = 0.30f

/** The search box's fill strength, and its outline's without the focus. */
private const val BOX_FILL_ALPHA = 0.6f
private const val BOX_EDGE_ALPHA = 0.1f

/**
 * History on the left pane, as [model] (worked out by the caller) has it: a heading with how many sessions ended, a
 * search ([view]'s query, with the server's full-text answer [full] said while it looks) and project chips that stay
 * put, then every ended session by the day it ended. The rows may come from several servers (All servers): each acts on
 * its own server (its own hub, else [hub]) and shows its server's name when it has one. A row is [chosen] or
 * [cursor]-marked by its key (the row's id, which names its server in All servers); a click gives [onChoose] that key,
 * and the other mouse button on a row opens its server's session menu on it ([menuOf] that server, by default [menu]
 * for every one); the arrows from the search box go to [onArrow]. While [stale] the rows are drawn faint; [now] is when
 * ages count from.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistoryList(
    hub: Station,
    view: HistoryView,
    model: HistoryModel,
    full: FullText,
    stale: Boolean,
    chosen: String?,
    cursor: String?,
    now: Long,
    menu: SessionMenuState,
    menuOf: (Station) -> SessionMenuState = { menu },
    modifier: Modifier = Modifier,
    onArrow: (Int) -> Boolean,
    onChoose: (String) -> Unit,
) {
    Column(modifier.testTag(LIST_TAG)) {
        Column(
            Modifier.fillMaxWidth().padding(start = SIDE_ROOM, end = SIDE_ROOM, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Ribbon(
                Ui.past.text(),
                modifier = Modifier.semantics { heading() },
                trailContent = {
                    Prose(Ui.past_trail.format(model.endedCount), style = Lettering.caption, color = Hue.textDim, maxLines = 1)
                },
            )
            if (model.endedCount == 0) {
                Prose(Ui.past_blank.text(), style = Lettering.banner, color = Hue.textMuted)
                return@Column
            }
            SearchBox(value = view.query, onChange = { view.query = it }, placeholder = Ui.past_find.text(), onArrow = onArrow)
            if (model.projects.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    model.projects.forEach { project ->
                        val narrowed = project == model.narrowed
                        Capsule(
                            project,
                            onClick = { view.project = if (narrowed) null else project },
                            modifier = Modifier.semantics { selected = narrowed },
                            kind = if (narrowed) CapsuleKind.Main else CapsuleKind.Faint,
                            height = 30.dp,
                        )
                    }
                }
            }
            val note = when {
                full.searching -> Ui.history_searching.text()
                full.hits?.partial == true -> Ui.history_partial.text()
                else -> null
            }
            note?.let {
                Prose(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Lettering.fine, color = Hue.textDim)
            }
            if (model.lines.isEmpty() && !full.searching) {
                val words = if (view.query.isBlank()) Ui.past_none_in.format(model.narrowed ?: "")
                else Ui.past_no_match.format(view.query.trim())
                Prose(words, style = Lettering.fine, color = Hue.textDim)
            }
        }
        if (model.endedCount == 0) return@Column
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = view.list,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = SIDE_ROOM, end = SIDE_ROOM, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(model.lines, key = { it.key }) { line ->
                    val fill = Modifier.widthIn(max = LINE_MAX).fillMaxWidth()
                    when (line) {
                        is HistoryLine.Day -> Prose(
                            line.label.uppercase(),
                            fill.semantics { heading() }.padding(start = 4.dp, end = 4.dp, top = 10.dp),
                            style = Lettering.caption,
                            color = Hue.textDim,
                            maxLines = 1,
                        )
                        is HistoryLine.Row -> EndedSessionCard(
                            hub = line.hub ?: hub,
                            line = line,
                            chosen = line.key == chosen,
                            marked = line.key == cursor,
                            now = now,
                            menu = menuOf(line.hub ?: hub),
                            onChoose = onChoose,
                            modifier = fill.alpha(if (stale) STALE_ALPHA else 1f),
                        )
                    }
                }
            }
            val style = LocalScrollbarStyle.current
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(view.list),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                style = style.copy(unhoverColor = Hue.text.copy(alpha = THUMB_REST), hoverColor = Hue.text.copy(alpha = THUMB_HOVER)),
            )
        }
    }
}

/**
 * A one-line box to search by: [value] typed, [onChange] told of each change, [placeholder] behind it while empty (and
 * its description to a screen reader). The arrows walk a list from here ([onArrow] answers whether it used them), and
 * Escape empties it while there's text; a small clear button does the same.
 */
@Composable
internal fun SearchBox(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    onArrow: (Int) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val edge = if (focused) Hue.highlightDim else Hue.text.copy(alpha = BOX_EDGE_ALPHA)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .background(Hue.ground800.copy(alpha = BOX_FILL_ALPHA))
            .border(1.dp, edge)
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown -> onArrow(1)
                        Key.DirectionUp -> onArrow(-1)
                        Key.Escape -> if (value.isNotEmpty()) {
                            onChange("")
                            true
                        } else {
                            false
                        }
                        else -> false
                    }
                }
                .semantics { contentDescription = placeholder },
            textStyle = Lettering.main.copy(color = Hue.text),
            singleLine = true,
            cursorBrush = SolidColor(Hue.highlight),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Prose(placeholder, style = Lettering.main, color = Hue.textDim, maxLines = 1)
                    field()
                }
            },
        )
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            ClearMark(onClear = { onChange("") })
        }
    }
}

/** The search box's small square clear button: a thin ×. */
@Composable
private fun ClearMark(onClear: () -> Unit) {
    val words = Ui.dismiss.text()
    Box(
        Modifier
            .size(24.dp)
            .clickable(onClickLabel = words, role = Role.Button, onClick = onClear)
            .semantics { contentDescription = words }
            .drawBehind {
                val inset = size.minDimension * 0.32f
                val stroke = 1.2.dp.toPx()
                drawLine(Hue.textMuted, Offset(inset, inset), Offset(size.width - inset, size.height - inset), stroke)
                drawLine(Hue.textMuted, Offset(size.width - inset, inset), Offset(inset, size.height - inset), stroke)
            },
    )
}

/**
 * A History row: the project with (when it has one) its server's name, (when it must say so) the agent, and the age; the
 * name; and a find or its last line. [hub] is the row's own server. A click gives [onChoose] the row's key. The card
 * wears [menu]'s (its server's) row action for its session, outside its click, so the other mouse button opens the menu.
 */
@Composable
private fun EndedSessionCard(
    hub: Station,
    line: HistoryLine.Row,
    chosen: Boolean,
    marked: Boolean,
    now: Long,
    menu: SessionMenuState,
    onChoose: (String) -> Unit,
    modifier: Modifier,
) {
    val chat = line.entry.chat
    RowCard(chosen = chosen, marked = marked, onChoose = { onChoose(line.key) }, modifier = modifier.then(menu.onRow(chat))) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Ribbon(
                chat.workspace,
                trailContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        line.server?.let { server ->
                            Prose(
                                server,
                                Modifier.widthIn(max = SERVER_MAX),
                                style = Lettering.caption,
                                color = Hue.textDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        if (chat.codex && EngineLead.twoEngines(hub.claude, hub.codex)) {
                            Prose(Ui.engine_worker_codex.text().uppercase(), style = Lettering.caption, color = Hue.textDim, maxLines = 1)
                            Spacer(Modifier.width(8.dp))
                        }
                        Prose(agoWords((now - chat.touchedTime).coerceAtLeast(0L)), style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
                    }
                },
            )
            Spacer(Modifier.size(4.dp))
            Prose(chat.name, style = Lettering.headline, color = Hue.text, maxLines = 2)
            val hit = line.hit
            if (hit != null) {
                Spacer(Modifier.size(4.dp))
                Prose(markedSnippet(hit), style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 3)
            } else if (chat.busyWith.isNotBlank()) {
                Spacer(Modifier.size(4.dp))
                Prose(chat.busyWith, style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 1)
            }
        }
    }
}

/** A find's snippet with each of its marks (inclusive ranges, kept inside the snippet) in the highlight. */
private fun markedSnippet(hit: TextHit): AnnotatedString = buildAnnotatedString {
    val text = hit.snippet
    append(text)
    hit.marks.forEach { range ->
        val start = range.first.coerceAtLeast(0)
        val end = (range.last + 1).coerceAtMost(text.length)
        if (start < end) addStyle(SpanStyle(color = Hue.highlight), start, end)
    }
}

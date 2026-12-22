package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.Orb
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.data.named
import com.prudnikweb.hypernova.data.alertShortcuts
import com.prudnikweb.hypernova.ui.platform.stringResource

// ─── Reading the box ────────────────────────────────────────────────────────

/** While a command's name is being typed ("/mo"): what follows the "/". Null once whitespace is typed or without "/". */
fun shortcutQuery(text: String): String? {
    if (!text.startsWith("/")) return null
    if (text.any { it.isWhitespace() }) return null
    return text.substring(1)
}

/** The command a message starts with once its name is complete ("/compact keep it short" → "compact"), or null. */
fun shortcutOf(text: String): String? {
    if (!text.startsWith("/")) return null
    val end = text.indexOfFirst { it.isWhitespace() }
    if (end <= 1) return null
    return text.substring(1, end)
}

/** A folder's "/" list ([entries] null until it has come) and why asking failed ([issue], null unless it did). */
class ShortcutsState(val entries: List<Shortcut>?, val issue: String?)

/** The command whose argument hint to show: its name is complete and nothing is typed after it yet. */
fun ShortcutsState.picked(text: String): Shortcut? {
    val all = entries ?: return null
    val name = shortcutOf(text) ?: return null
    if (text.trimEnd() != "/$name") return null
    return all.named(name)
}

/** Whether picking [command] sends it at once rather than putting it in the box: those that take no words. */
fun sendsAtOnce(command: Shortcut): Boolean = command.name in sentAtOnce

private val sentAtOnce = setOf("clear", "reset", "new")

// ─── Asking the server ──────────────────────────────────────────────────────

/**
 * The "/" list of [cwd], asked of the server once while [wanted]. A new folder starts from nothing; a list, once come,
 * is never asked for again; after a failure it's asked again only when [wanted] goes false and then true.
 */
@Composable
fun rememberShortcuts(hub: Station, cwd: String?, wanted: Boolean): ShortcutsState {
    var list by remember(cwd) { mutableStateOf<List<Shortcut>?>(null) }
    var error by remember(cwd) { mutableStateOf<String?>(null) }
    val currentHub by rememberUpdatedState(hub)
    // Keyed by wanted too: going false cancels nothing that has come and going true again starts a fresh ask.
    LaunchedEffect(cwd, wanted) {
        if (!wanted || list != null) return@LaunchedEffect
        val answer = try {
            currentHub.shortcuts(cwd)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        answer.fold(
            onSuccess = {
                list = it
                error = null
                alertShortcuts(cwd, it)
            },
            onFailure = { error = whyFailed(it) },
        )
    }
    return ShortcutsState(list, error)
}

/** A failure's words: its message, or (when it has none) what it is, so a failure never reads as "still asking". */
private fun whyFailed(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t.toString()

// ─── What the list shows ────────────────────────────────────────────────────

/**
 * The commands for [q] (what follows "/"), best first. When [q] is empty, everything: the owner's own, then MCP
 * servers' skills grouped by server, then Claude Code's.
 */
fun filtered(all: List<Shortcut>, q: String): List<Shortcut> {
    if (q.isEmpty()) return all.sortedWith(byPartThenName)
    return all.mapNotNull { c -> rankOf(c, q)?.let { it to c } }
        .sortedWith(compareBy<Pair<Int, Shortcut>> { it.first }.thenBy(ownersFirstByName) { it.second })
        .map { it.second }
}

private val ownersFirstByName: Comparator<Shortcut> = compareBy<Shortcut> { it.stock }.thenBy { it.name }

/** Which part of the whole list [c] is in: 0 the owner's own, 1 a server's skill, 2 Claude Code's. */
private fun partOf(c: Shortcut): Int = when {
    c.stock -> PART_BUILTIN
    c.connector != null -> PART_CONNECTOR
    else -> PART_YOURS
}

private const val PART_YOURS = 0
private const val PART_CONNECTOR = 1
private const val PART_BUILTIN = 2

/** The whole list's order: by part, a server's skills by their server, then by name. */
private val byPartThenName: Comparator<Shortcut> = compareBy<Shortcut> { partOf(it) }
    .thenBy { if (partOf(it) == PART_CONNECTOR) it.connector else null }
    .thenBy { it.name }

/**
 * How well [c] matches [q] (0 best), or null when it doesn't. An MCP server's prompt found by its own name
 * ([Shortcut.connectorPrompt]) ranks as found by a part.
 */
private fun rankOf(c: Shortcut, q: String): Int? = when {
    c.name.startsWith(q, ignoreCase = true) -> 0
    c.otherNames.any { it.startsWith(q, ignoreCase = true) } ||
        c.name.split(':', '-').any { it.startsWith(q, ignoreCase = true) } ||
        c.connectorPrompt?.startsWith(q, ignoreCase = true) == true -> 1
    c.name.contains(q, ignoreCase = true) -> 2
    q.length > 2 && c.about.contains(q, ignoreCase = true) -> 3
    else -> null
}

// ─── The list over the box ──────────────────────────────────────────────────

/** One line of the list: a group's heading, or a command. */
private sealed class SuggestionLine {
    /** A heading: the words of [words], with [server] put in when it's a server's. */
    class Heading(val words: Str, val server: String? = null) : SuggestionLine()
    class Command(val command: Shortcut) : SuggestionLine()
}

private fun suggestionLines(list: List<Shortcut>, query: String): List<SuggestionLine> {
    val shown = filtered(list, query)
    if (query.isNotEmpty()) return shown.map { SuggestionLine.Command(it) }
    val lines = ArrayList<SuggestionLine>(shown.size + 2)
    var group: Pair<Int, String?>? = null
    for (c in shown) {
        val part = partOf(c)
        val server = if (part == PART_CONNECTOR) c.connector else null
        if (group != part to server) {
            group = part to server
            lines += when (part) {
                PART_YOURS -> SuggestionLine.Heading(Str.shortcuts_yours)
                PART_CONNECTOR -> SuggestionLine.Heading(Str.commands_connector, server)
                else -> SuggestionLine.Heading(Str.shortcuts_builtin)
            }
        }
        lines += SuggestionLine.Command(c)
    }
    return lines
}

/**
 * The shortcuts [ShortcutSuggestions] draws for [state] and [query], in the order they are drawn, without the headings;
 * empty while the list is being fetched, when that failed and when nothing matches.
 */
fun shownShortcuts(state: ShortcutsState, query: String): List<Shortcut> =
    suggestionLines(state.entries.orEmpty(), query).mapNotNull { (it as? SuggestionLine.Command)?.command }

/** Which of [lines] is [wanted]'s row: that very object's, else the first equal one's; -1 for none. */
private fun lineOf(lines: List<SuggestionLine>, wanted: Shortcut?): Int {
    if (wanted == null) return -1
    val same = lines.indexOfFirst { it is SuggestionLine.Command && it.command === wanted }
    return if (same >= 0) same else lines.indexOfFirst { it is SuggestionLine.Command && it.command == wanted }
}

private val listMaxHeight = 300.dp
private val rowGap = 2.dp

/**
 * The "/" list over the message box: the commands matching [query], a tap calls [onPick]. The row of [highlighted] (the
 * one the keys are on) is drawn as chosen and scrolled into view. [shownShortcuts] answers the same rows as a list.
 */
@Composable
fun ShortcutSuggestions(
    state: ShortcutsState,
    query: String,
    onPick: (Shortcut) -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Shortcut? = null,
) {
    KitScreen {
        Panel(modifier.fillMaxWidth()) {
            val list = state.entries
            when {
                list == null && state.issue != null -> QuietWords(state.issue)
                list == null -> FetchingCommands()
                else -> {
                    val lines = remember(list, query) { suggestionLines(list, query) }
                    if (lines.isEmpty()) {
                        QuietWords(stringResource(Str.shortcuts_none))
                    } else {
                        Suggestions(lines, onPick, highlighted)
                    }
                }
            }
        }
    }
}

@Composable
private fun Suggestions(lines: List<SuggestionLine>, onPick: (Shortcut) -> Unit, highlighted: Shortcut?) {
    val pick by rememberUpdatedState(onPick)
    val scroll = rememberLazyListState()
    val chosen = remember(lines, highlighted) { lineOf(lines, highlighted) }
    LaunchedEffect(lines, chosen) {
        if (chosen < 0) return@LaunchedEffect
        // By the next frame these lines are laid out, so what is in view is known.
        withFrameNanos { }
        scroll.reveal(chosen)
    }
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = listMaxHeight),
        state = scroll,
        verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
        itemsIndexed(lines, contentType = { _, it -> if (it is SuggestionLine.Heading) 0 else 1 }) { index, line ->
            when (line) {
                is SuggestionLine.Heading -> Prose(
                    if (line.server == null) stringResource(line.words) else stringResource(line.words, line.server),
                    Modifier.padding(top = 8.dp),
                    style = Lettering.caption,
                    color = Hue.textDim,
                )
                is SuggestionLine.Command -> {
                    val c = line.command
                    ListRow(
                        title = rowTitle(c),
                        modifier = if (index == chosen) chosenRow else Modifier,
                        detail = c.about.takeIf { it.isNotBlank() },
                        value = c.argsHint.takeIf { it.isNotBlank() },
                        chevron = false,
                        onClick = { pick(c) },
                    )
                }
            }
        }
    }
}

/**
 * The look of the row the keys are on (the kit's row has none of its own), and selected to TalkBack. It's drawn over the
 * row, since the kit's row paints its own ground over the modifier it's given: a light tint, and a line inside its edge.
 */
private val chosenRow = Modifier
    .drawWithContent {
        drawContent()
        drawRect(Hue.highlight, alpha = 0.12f)
        val line = 1.dp.toPx()
        drawRect(
            Hue.highlight,
            topLeft = Offset(line / 2, line / 2),
            size = Size(size.width - line, size.height - line),
            style = Stroke(line),
        )
    }
    .semantics { selected = true }

/** Scrolls just far enough for the line at [index] to be whole in view (its top, when it's taller than the view). */
private suspend fun LazyListState.reveal(index: Int) {
    fun line() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    val wasLaidOut = line() != null
    if (!wasLaidOut) {
        val above = index < firstVisibleItemIndex
        scrollToItem(index) // Its top is at the view's top now: just far enough when it was above.
        if (above) return
    }
    val found = line() ?: return
    val overTop = found.offset - layoutInfo.viewportStartOffset
    val overBottom = found.offset + found.size - layoutInfo.viewportEndOffset
    when {
        // It was below and is at the top: back down until its end is at the view's end.
        !wasLaidOut -> scrollBy(minOf(overBottom, overTop).toFloat())
        overTop < 0 -> scrollBy(overTop.toFloat())
        overBottom > 0 -> scrollBy(minOf(overBottom, overTop).toFloat())
    }
}

/** A row's title: an MCP server's prompt by its own name (it can't be typed, so no "/"), any other "/" and its name. */
private fun rowTitle(c: Shortcut): String = c.connectorPrompt ?: ("/" + c.name)

@Composable
private fun QuietWords(words: String) {
    Prose(words, Modifier.padding(vertical = 12.dp), style = Lettering.fine, color = Hue.textDim)
}

@Composable
private fun FetchingCommands() {
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Orb(Liveliness.Busy)
        Spacer(Modifier.width(8.dp))
        Prose(stringResource(Str.shortcuts_pulling), style = Lettering.fine, color = Hue.textDim)
    }
}

// ─── What the command takes ─────────────────────────────────────────────────

/** Under the box once a command's name is complete: "/name  [what it takes]". */
@Composable
fun ShortcutHint(c: Shortcut, modifier: Modifier = Modifier) {
    val words = remember(c.name, c.argsHint) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = Hue.highlight)) { append("/") }
            withStyle(SpanStyle(color = Hue.textMuted)) { append(c.name) }
            withStyle(SpanStyle(color = Hue.textDim)) { append("  " + c.argsHint) }
        }
    }
    Prose(words, modifier, style = Lettering.codeSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

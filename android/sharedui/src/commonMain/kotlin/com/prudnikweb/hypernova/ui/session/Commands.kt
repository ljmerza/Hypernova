// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.data.SlashCommand
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.find
import com.prudnikweb.hypernova.data.noteCommands
import com.prudnikweb.hypernova.ui.platform.stringResource

// ─── Reading the box ────────────────────────────────────────────────────────

/** While a command's name is being typed ("/mo"): what follows the "/". Null once whitespace is typed or without "/". */
fun commandQuery(text: String): String? {
    if (!text.startsWith("/")) return null
    if (text.any { it.isWhitespace() }) return null
    return text.substring(1)
}

/** The command a message starts with once its name is complete ("/compact keep it short" → "compact"), or null. */
fun commandOf(text: String): String? {
    if (!text.startsWith("/")) return null
    val end = text.indexOfFirst { it.isWhitespace() }
    if (end <= 1) return null
    return text.substring(1, end)
}

/** A folder's "/" list ([list] null until it has come) and why asking failed ([error], null unless it did). */
class CommandsState(val list: List<SlashCommand>?, val error: String?)

/** The command whose argument hint to show: its name is complete and nothing is typed after it yet. */
fun CommandsState.picked(text: String): SlashCommand? {
    val all = list ?: return null
    val name = commandOf(text) ?: return null
    if (text.trimEnd() != "/$name") return null
    return all.find(name)
}

/** Whether picking [command] sends it at once rather than putting it in the box: those that take no words. */
fun sendsAtOnce(command: SlashCommand): Boolean = command.name in sentAtOnce

private val sentAtOnce = setOf("clear", "reset", "new")

// ─── Asking the server ──────────────────────────────────────────────────────

/**
 * The "/" list of [cwd], asked of the server once while [wanted]. A new folder starts from nothing; a list, once come,
 * is never asked for again; after a failure it's asked again only when [wanted] goes false and then true.
 */
@Composable
fun rememberCommands(hub: Hub, cwd: String?, wanted: Boolean): CommandsState {
    var list by remember(cwd) { mutableStateOf<List<SlashCommand>?>(null) }
    var error by remember(cwd) { mutableStateOf<String?>(null) }
    val currentHub by rememberUpdatedState(hub)
    // Keyed by wanted too: going false cancels nothing that has come and going true again starts a fresh ask.
    LaunchedEffect(cwd, wanted) {
        if (!wanted || list != null) return@LaunchedEffect
        val answer = try {
            currentHub.commands(cwd)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        answer.fold(
            onSuccess = {
                list = it
                error = null
                noteCommands(cwd, it)
            },
            onFailure = { error = whyFailed(it) },
        )
    }
    return CommandsState(list, error)
}

/** A failure's words: its message, or (when it has none) what it is, so a failure never reads as "still asking". */
private fun whyFailed(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t.toString()

// ─── What the list shows ────────────────────────────────────────────────────

/**
 * The commands for [q] (what follows "/"), best first. When [q] is empty, everything: the owner's own, then MCP
 * servers' skills grouped by server, then Claude Code's.
 */
fun matching(all: List<SlashCommand>, q: String): List<SlashCommand> {
    if (q.isEmpty()) return all.sortedWith(byPartThenName)
    return all.mapNotNull { c -> rankOf(c, q)?.let { it to c } }
        .sortedWith(compareBy<Pair<Int, SlashCommand>> { it.first }.thenBy(ownersFirstByName) { it.second })
        .map { it.second }
}

private val ownersFirstByName: Comparator<SlashCommand> = compareBy<SlashCommand> { it.builtin }.thenBy { it.name }

/** Which part of the whole list [c] is in: 0 the owner's own, 1 a server's skill, 2 Claude Code's. */
private fun partOf(c: SlashCommand): Int = when {
    c.builtin -> PART_BUILTIN
    c.connector != null -> PART_CONNECTOR
    else -> PART_YOURS
}

private const val PART_YOURS = 0
private const val PART_CONNECTOR = 1
private const val PART_BUILTIN = 2

/** The whole list's order: by part, a server's skills by their server, then by name. */
private val byPartThenName: Comparator<SlashCommand> = compareBy<SlashCommand> { partOf(it) }
    .thenBy { if (partOf(it) == PART_CONNECTOR) it.connector else null }
    .thenBy { it.name }

/** How well [c] matches [q] (0 best), or null when it doesn't. */
private fun rankOf(c: SlashCommand, q: String): Int? = when {
    c.name.startsWith(q, ignoreCase = true) -> 0
    c.aliases.any { it.startsWith(q, ignoreCase = true) } ||
        c.name.split(':', '-').any { it.startsWith(q, ignoreCase = true) } -> 1
    c.name.contains(q, ignoreCase = true) -> 2
    q.length > 2 && c.description.contains(q, ignoreCase = true) -> 3
    else -> null
}

// ─── The list over the box ──────────────────────────────────────────────────

/** One line of the list: a group's heading, or a command. */
private sealed class SuggestionLine {
    /** A heading: the words of [words], with [server] put in when it's a server's. */
    class Heading(val words: Str, val server: String? = null) : SuggestionLine()
    class Command(val command: SlashCommand) : SuggestionLine()
}

private fun suggestionLines(list: List<SlashCommand>, query: String): List<SuggestionLine> {
    val shown = matching(list, query)
    if (query.isNotEmpty()) return shown.map { SuggestionLine.Command(it) }
    val lines = ArrayList<SuggestionLine>(shown.size + 2)
    var group: Pair<Int, String?>? = null
    for (c in shown) {
        val part = partOf(c)
        val server = if (part == PART_CONNECTOR) c.connector else null
        if (group != part to server) {
            group = part to server
            lines += when (part) {
                PART_YOURS -> SuggestionLine.Heading(Str.commands_yours)
                PART_CONNECTOR -> SuggestionLine.Heading(Str.commands_connector, server)
                else -> SuggestionLine.Heading(Str.commands_builtin)
            }
        }
        lines += SuggestionLine.Command(c)
    }
    return lines
}

private val listMaxHeight = 300.dp
private val rowGap = 2.dp

/** The "/" list over the message box: the commands matching [query], a tap calls [onPick]. */
@Composable
fun CommandSuggestions(
    state: CommandsState,
    query: String,
    onPick: (SlashCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    KitScreen {
        Panel(modifier.fillMaxWidth()) {
            val list = state.list
            when {
                list == null && state.error != null -> QuietWords(state.error)
                list == null -> FetchingCommands()
                else -> {
                    val lines = remember(list, query) { suggestionLines(list, query) }
                    if (lines.isEmpty()) {
                        QuietWords(stringResource(Str.commands_none))
                    } else {
                        Suggestions(lines, onPick)
                    }
                }
            }
        }
    }
}

@Composable
private fun Suggestions(lines: List<SuggestionLine>, onPick: (SlashCommand) -> Unit) {
    val pick by rememberUpdatedState(onPick)
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = listMaxHeight),
        verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
        items(lines, contentType = { if (it is SuggestionLine.Heading) 0 else 1 }) { line ->
            when (line) {
                is SuggestionLine.Heading -> HText(
                    if (line.server == null) stringResource(line.words) else stringResource(line.words, line.server),
                    Modifier.padding(top = 8.dp),
                    style = Type.label,
                    color = HN.inkDim,
                )
                is SuggestionLine.Command -> {
                    val c = line.command
                    ListRow(
                        title = "/" + c.name,
                        detail = c.description.takeIf { it.isNotBlank() },
                        value = c.argumentHint.takeIf { it.isNotBlank() },
                        chevron = false,
                        onClick = { pick(c) },
                    )
                }
            }
        }
    }
}

@Composable
private fun QuietWords(words: String) {
    HText(words, Modifier.padding(vertical = 12.dp), style = Type.small, color = HN.inkDim)
}

@Composable
private fun FetchingCommands() {
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Planet(Activity.Live)
        Spacer(Modifier.width(8.dp))
        HText(stringResource(Str.commands_loading), style = Type.small, color = HN.inkDim)
    }
}

// ─── What the command takes ─────────────────────────────────────────────────

/** Under the box once a command's name is complete: "/name  [what it takes]". */
@Composable
fun CommandHint(c: SlashCommand, modifier: Modifier = Modifier) {
    val words = remember(c.name, c.argumentHint) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = HN.accent)) { append("/") }
            withStyle(SpanStyle(color = HN.inkMuted)) { append(c.name) }
            withStyle(SpanStyle(color = HN.inkDim)) { append("  " + c.argumentHint) }
        }
    }
    HText(words, modifier, style = Type.monoSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

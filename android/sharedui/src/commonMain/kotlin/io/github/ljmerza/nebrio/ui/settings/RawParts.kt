@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.AgentSettingRefused
import io.github.ljmerza.nebrio.data.AreYouSure
import io.github.ljmerza.nebrio.data.EnvReply
import io.github.ljmerza.nebrio.data.FoldRow
import io.github.ljmerza.nebrio.data.JsonFold
import io.github.ljmerza.nebrio.data.JsonRows
import io.github.ljmerza.nebrio.data.Mcp
import io.github.ljmerza.nebrio.data.RawFile
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.data.rawFile
import io.github.ljmerza.nebrio.data.rawSave
import io.github.ljmerza.nebrio.data.rawUndo
import io.github.ljmerza.nebrio.ui.LocalAffirm
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.Card
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Between the settings as rows and the file as text. Each is a screen; this says which. */
@Composable
fun SettingsModeSwitch(json: Boolean, onSettings: () -> Unit, onJson: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(stringResource(Str.raw_mode_settings), { if (json) onSettings() }, kind = if (json) ButtonKind.Quiet else ButtonKind.Main)
        Button(stringResource(Str.raw_mode_json), { if (!json) onJson() }, kind = if (json) ButtonKind.Main else ButtonKind.Quiet)
    }
}

/**
 * One of an agent's settings files on [hub]'s server as text, for the page each app lays out its own way. The server keeps the
 * secrets, and refuses or asks for what it must. Here the text is [rows], whatever's folded: what's saved is [JsonRows.join].
 */
@Stable
class RawState internal constructor(private val hub: Station, val agent: String, private val scope: CoroutineScope) {
    internal var attempt by mutableIntStateOf(0)
    var where by mutableStateOf(Mcp.USER)
        private set
    var folder by mutableStateOf(Mcp.HOME)
        private set
    var file by mutableStateOf<Result<RawFile>?>(null)
        private set
    var rows by mutableStateOf<List<FoldRow>>(emptyList())
        private set
    private var folded by mutableStateOf<Set<String>>(emptySet())
    /** Set while folding is off because the text isn't JSON: it's one plain row until it is. */
    var plainBecause by mutableStateOf<JsonFold.Parsed.Bad?>(null)
        private set
    private var opened by mutableStateOf("")
    var saving by mutableStateOf(false)
        private set
    var trouble by mutableStateOf<String?>(null)
        private set
    internal lateinit var words: Strings
    internal lateinit var toast: (String) -> Unit
    internal lateinit var confirm: (AreYouSure) -> Unit

    private val doc by derivedStateOf { JsonRows.join(rows) }
    /** Where the text stops being JSON, if it does. */
    val stops: JsonFold.Parsed.Bad? by derivedStateOf { JsonFold.parse(doc) as? JsonFold.Parsed.Bad }
    val dirty: Boolean get() = file?.getOrNull()?.text != null && doc != opened
    private val target get() = if (where == Mcp.USER) null else folder

    internal suspend fun load() {
        file = null
        trouble = null
        val got = hub.rawFile(agent, where, target)
        file = got
        got.getOrNull()?.text?.let { text ->
            opened = text
            val parsed = JsonFold.parse(text)
            folded = if (parsed is JsonFold.Parsed.Ok) JsonFold.opening(text, parsed.regions) else emptySet()
            val (built, bad) = JsonRows.build(text, folded)
            rows = built
            plainBecause = bad
        }
    }

    /** Folds again from the whole text, or, if that isn't JSON now, falls back to plain text rather than lose anything. */
    private fun refold(next: Set<String>, text: String = doc) {
        val (built, bad) = JsonRows.build(text, next)
        rows = built
        plainBecause = bad
        if (bad == null) folded = next
    }

    fun collapseAll() = refold((JsonFold.parse(doc) as? JsonFold.Parsed.Ok)?.regions?.mapTo(HashSet()) { it.path }.orEmpty())

    fun expandAll() = refold(emptySet())

    fun toggle(path: String) = refold(if (path in folded) folded - path else folded + path)

    /** Row [i] reads [text] now. */
    fun edit(i: Int, text: String) {
        val next = JsonRows.renumber(rows.toMutableList().also { it[i] = it[i].copy(text = text) })
        rows = next
        // Valid again: folding comes back as it was.
        val whole = JsonRows.join(next)
        if (plainBecause != null && JsonFold.parse(whole) is JsonFold.Parsed.Ok) refold(folded, whole)
    }

    private fun afterSave() {
        toast(words.getString(Str.as_saved, hub.computer.name))
        attempt++
    }

    private fun failed(e: Throwable) {
        trouble = e.message?.takeIf { it.isNotBlank() } ?: words.getString(Str.as_edit_err)
    }

    private fun checked(what: String, resend: () -> Unit) {
        confirm(AreYouSure(words.getString(Str.raw_check_title, hub.computer.name), what, words.getString(Str.raw_check_action), risky = true, onYes = resend))
    }

    fun save(hash: String?) {
        trouble = null
        // Checked here for the moment's answer; the server checks again.
        stops?.let {
            trouble = words.getString(Str.raw_bad_at, it.line, it.column)
            return
        }
        saving = true
        val at = where
        val target = target
        val text = doc
        scope.launch {
            hub.rawSave(agent, at, target, text, hash)
                .onSuccess { afterSave() }
                .onFailure { e ->
                    if (e is AgentSettingRefused && e.code == EnvReply.CONFIRM_RUN) {
                        checked(e.message.orEmpty()) {
                            saving = true
                            scope.launch {
                                hub.rawSave(agent, at, target, text, hash, confirmRun = true).onSuccess { afterSave() }.onFailure(::failed)
                                saving = false
                            }
                        }
                    } else failed(e)
                }
            saving = false
        }
    }

    fun undo() {
        if (saving) return
        saving = true
        trouble = null
        fun undone() {
            toast(words.getString(Str.as_undone, hub.computer.name))
            attempt++
        }
        scope.launch {
            hub.rawUndo(agent)
                .onSuccess { undone() }
                .onFailure { e ->
                    if (e is AgentSettingRefused && e.code == EnvReply.CONFIRM_RUN) {
                        checked(e.message.orEmpty()) {
                            scope.launch { hub.rawUndo(agent, confirmRun = true).onSuccess { undone() }.onFailure(::failed) }
                        }
                    } else failed(e)
                }
            saving = false
        }
    }

    /** A change of file loses what's typed, so it asks first. */
    fun leaving(go: () -> Unit) {
        if (!dirty) return go()
        confirm(AreYouSure(words.getString(Str.raw_discard_title), words.getString(Str.raw_discard_body), words.getString(Str.raw_discard_action), risky = true) { go() })
    }

    fun show(scope: String) {
        if (scope != where) leaving { where = scope }
    }

    fun lookFrom(id: String) {
        folder = id
    }

    fun reopen() = leaving { attempt++ }

    fun again() {
        attempt++
    }
}

@Composable
fun rememberRawState(hub: Station, agent: String): RawState {
    val scope = rememberCoroutineScope()
    val state = remember(agent) { RawState(hub, agent, scope) }
    state.words = wordsNow()
    state.toast = LocalFlash.current
    state.confirm = LocalAffirm.current
    LaunchedEffect(state.attempt, state.where, state.folder) { state.load() }
    return state
}

/** The file's text in its card, a row for each foldable part. */
@Composable
fun RawText(state: RawState, mark: SaidMark = PlainMark) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp)) {
            state.rows.forEachIndexed { i, row ->
                key(row.region?.path ?: "text-$i") {
                    JsonRow(row, onEdit = { state.edit(i, it) }, onFold = state::toggle, mark = mark)
                }
            }
        }
    }
}

/** Why there's no text to edit. */
@Composable
fun rawStateWords(f: RawFile?): String = when {
    f == null -> stringResource(Str.raw_err)
    f.state == RawFile.MALFORMED -> stringResource(Str.raw_malformed, f.line ?: 1, f.column ?: 1)
    f.state == "points_elsewhere" -> stringResource(Str.raw_link)
    f.state == "too_big" -> stringResource(Str.raw_too_big)
    else -> stringResource(Str.raw_err)
}

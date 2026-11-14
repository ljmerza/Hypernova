package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.prudnikweb.hypernova.ui.session.ChatSheet
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphFigure
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.data.ModelCatalog
import com.prudnikweb.hypernova.data.ModelList
import com.prudnikweb.hypernova.data.ModelOption
import com.prudnikweb.hypernova.data.ModelWeek
import com.prudnikweb.hypernova.data.ModelWeeks
import com.prudnikweb.hypernova.ui.components.PickRow
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.TagChip
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.UsageMeterCompact
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** One entry of the model picker's list. */
private sealed interface ModelEntry {
    val key: String

    data class Head(val provider: Provider) : ModelEntry {
        override val key get() = "head:${provider.id}"
    }

    data class PartHead(val provider: Provider, val part: ModelCatalog.Part, val count: Int) : ModelEntry {
        override val key get() = "part:${provider.id}:$part"
    }

    data class Model(val provider: Provider, val option: ModelOption, val all: List<ModelOption>, override val key: String) : ModelEntry

    data class Loading(val provider: Provider) : ModelEntry {
        override val key get() = "loading:${provider.id}"
    }

    data class Partial(val provider: Provider) : ModelEntry {
        override val key get() = "partial:${provider.id}"
    }
}

private fun modelEntries(
    providers: List<Provider>,
    options: List<List<ModelOption>>,
    lists: List<ModelList>?,
    loading: Boolean,
    words: String,
): List<ModelEntry> {
    val seeking = words.isNotBlank()
    val out = ArrayList<ModelEntry>()
    val keys = HashSet<String>()
    providers.forEachIndexed { i, p ->
        val all = options[i]
        val found = ModelCatalog.search(all, words)
        if (seeking && found.isEmpty()) return@forEachIndexed
        out += ModelEntry.Head(p)
        val parts = ModelCatalog.parts(found, p.builtIn)
        for ((part, opts) in parts) {
            val headed = !(part == ModelCatalog.Part.Current || (part == ModelCatalog.Part.Own && parts.size == 1))
            if (headed) out += ModelEntry.PartHead(p, part, opts.size)
            for (o in opts) {
                var key = "model:${p.id}:$part:${o.value ?: "\u0000"}"
                var n = 1
                while (!keys.add(key)) key = "model:${p.id}:$part:${o.value ?: "\u0000"}#${n++}"
                out += ModelEntry.Model(p, o, all, key)
            }
        }
        if (!seeking) {
            val own = lists?.firstOrNull { it.providerId == p.id }
            if (!p.builtIn && loading && own == null) out += ModelEntry.Loading(p)
            else if (own?.error != null) out += ModelEntry.Partial(p)
        }
    }
    return out
}

@Composable
internal fun ModelPicker(
    providers: List<Provider>,
    lists: List<ModelList>?,
    loading: Boolean,
    providerId: String?,
    model: String?,
    weeks: List<ModelWeek>,
    now: Long,
    providerTrail: @Composable (Provider) -> Pair<String, Boolean>?,
    onPick: (String, String?) -> Unit,
    onDismiss: () -> Unit,
    top: (@Composable () -> Unit)? = null,
    forNewSession: Boolean = false,
) {
    var words by rememberSaveable { mutableStateOf("") }
    val options = providers.map { if (forNewSession) ModelCatalog.forNewSession(it, lists) else ModelCatalog.of(it, lists) }
    val total = options.sumOf { it.size }
    val boxShown = total > 14
    val entries = modelEntries(providers, options, lists, loading, words)

    val start = remember {
        val at = entries.indexOfFirst { it is ModelEntry.Model && it.provider.id == providerId && it.option.value == model }
        if (at > 0) at - 1 else 0
    }
    val listState = rememberLazyListState(start)
    val firstWords = remember { booleanArrayOf(true) }
    LaunchedEffect(words) {
        if (firstWords[0]) firstWords[0] = false else listState.requestScrollToItem(0)
    }

    ChatSheet(
        title = stringResource(Str.model),
        onDismiss = onDismiss,
        height = if (total > 8) 640.dp else null,
        scroll = false,
    ) {
        HText(stringResource(Str.model), style = Type.title, color = HN.ink)
        if (top != null) {
            Spacer(Modifier.height(10.dp))
            top()
        }
        if (boxShown) {
            Spacer(Modifier.height(12.dp))
            SearchField(words, { words = it }, stringResource(Str.ns_search_models))
        } else {
            Spacer(Modifier.height(4.dp))
        }
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), state = listState, contentPadding = listBottom()) {
            entries.forEach { e ->
                item(e.key) {
                    when (e) {
                        is ModelEntry.Head -> ProviderHeading(e.provider, providerTrail)
                        is ModelEntry.PartHead -> ModelPartHeading(e.part, e.count)
                        is ModelEntry.Model -> ModelRow(
                            e.provider, e.option, e.all, weeks, now,
                            chosen = e.provider.id == providerId && e.option.value == model,
                            onPick = onPick,
                        )
                        is ModelEntry.Loading -> LoadingLine(stringResource(Str.ns_loading_models), Modifier.padding(10.dp))
                        is ModelEntry.Partial -> HText(
                            stringResource(Str.ns_models_partial),
                            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            style = Type.small,
                            color = HN.inkDim,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderHeading(p: Provider, providerTrail: @Composable (Provider) -> Pair<String, Boolean>?) {
    val trail = providerTrail(p)
    PartHeader(p.name, trail = trail?.first, trailColor = if (trail?.second == true) HN.amber else HN.inkDim)
}

@Composable
private fun ModelPartHeading(part: ModelCatalog.Part, count: Int) {
    val words = stringResource(
        when (part) {
            ModelCatalog.Part.Older -> Str.ns_earlier
            ModelCatalog.Part.Own -> Str.ns_own_models
            else -> Str.ns_all_models
        },
    )
    Row(
        Modifier.padding(start = 10.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(consoleCase(words), style = Type.label, color = HN.inkDim)
        if (part == ModelCatalog.Part.Catalogue) {
            Spacer(Modifier.width(8.dp))
            HText(
                pluralStringResource(Plural.ns_models_count, count, count),
                style = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.5f),
                color = HN.inkGhost,
            )
        }
    }
}

/** What sits under a model's name: its description, or failing that its id in the code's face. */
private sealed interface Under {
    val words: String

    class Description(override val words: String) : Under
    class ModelId(override val words: String) : Under
}

/**
 * How a model's row names it. [defaultAs]: for the default option, the name of the model it stands for when that's not
 * its own; [tag]: the chip beside the name; [under]: what's under the name.
 */
private class RowFace(val defaultAs: String?, val tag: String?, val under: Under?)

private fun faceOf(o: ModelOption, all: List<ModelOption>): RowFace {
    val defaultAs = if (o.value != null) null else ModelCatalog.shown(o, all).takeUnless { it == o.name }
    val under = when {
        o.description != null -> Under.Description(o.description)
        o.model != null && o.model != o.name -> Under.ModelId(o.model)
        else -> null
    }
    return RowFace(defaultAs, defaultAs ?: o.slot?.uppercase(), under)
}

@Composable
private fun ModelRow(
    p: Provider,
    o: ModelOption,
    all: List<ModelOption>,
    weeks: List<ModelWeek>,
    now: Long,
    chosen: Boolean,
    onPick: (String, String?) -> Unit,
) {
    val face = faceOf(o, all)
    val price = o.price?.let {
        if (ModelCatalog.free(it)) stringResource(Str.ns_free) else "${ModelCatalog.dollars(it.input)} / ${ModelCatalog.dollars(it.output)}"
    }
    val week = if (p.builtIn) ModelCatalog.week(o, weeks) else null
    val meter = week?.let {
        val reset = if (ModelWeeks.trail(it, now) == ModelWeeks.Trail.None) 0L else it.resetsAt ?: 0L
        UsageWindow.of(it.pct, reset, now, limited = it.full)
    }
    val w = wordsNow()
    val said = buildList {
        add(w.getString(Str.ns_row_said, o.name))
        face.defaultAs?.let { add(w.getString(Str.ns_runs_said, it)) }
        o.description?.let { add("$it.") }
        o.context?.let { add(w.getString(Str.ns_context_said, ModelCatalog.contextText(it))) }
        o.price?.let {
            add(
                if (ModelCatalog.free(it)) w.getString(Str.ns_free_said)
                else w.getString(Str.ns_price_said, ModelCatalog.dollars(it.input), ModelCatalog.dollars(it.output)),
            )
        }
        week?.let { add(w.getString(Str.ns_week_said, (it.pct * 100).roundToInt().coerceIn(0, 100))) }
    }.joinToString(" ")

    PickRow(onClick = { onPick(p.id, o.value) }, chosen = chosen, radio = true, said = said, min = 56.dp) {
        Column(Modifier.weight(1f).clearAndSetSemantics { }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HText(o.name, Modifier.weight(1f, fill = false), style = Type.body, color = HN.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                face.tag?.let {
                    Spacer(Modifier.width(8.dp))
                    TagChip(it, compact = true)
                }
            }
            when (val u = face.under) {
                is Under.Description -> HText(u.words, style = Type.small, color = HN.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                is Under.ModelId -> HText(u.words, style = Type.monoSmall, color = HN.inkDim, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                null -> {}
            }
            if (meter != null) {
                Spacer(Modifier.height(6.dp))
                UsageMeterCompact(stringResource(Str.seven_days), meter, barWidth = 48.dp)
            }
        }
        if (o.context != null || price != null) {
            Spacer(Modifier.width(10.dp))
            Column(Modifier.clearAndSetSemantics { }, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Top) {
                o.context?.let { GlyphFigure(Glyph.Token, ModelCatalog.contextText(it)) }
                if (price != null) {
                    Spacer(Modifier.height(4.dp))
                    GlyphFigure(Glyph.Note, price)
                }
            }
        }
        ChosenMark(chosen)
    }
}

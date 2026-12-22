package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.BackendInfo
import io.github.ljmerza.nebrio.ui.session.ChatDrawer
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.MarkFigure
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.data.LlmCatalog
import io.github.ljmerza.nebrio.data.LlmChoice
import io.github.ljmerza.nebrio.data.LlmList
import io.github.ljmerza.nebrio.data.LlmWeek
import io.github.ljmerza.nebrio.data.LlmWeeks
import io.github.ljmerza.nebrio.ui.components.SelectRow
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import io.github.ljmerza.nebrio.ui.components.LabelChip
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.components.UsageMeterCompact
import io.github.ljmerza.nebrio.data.UsageWindow
import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import kotlin.math.roundToInt

/** More options than this in all, and the sheet gets a search box and a tall height of its own. */
private const val PICKER_MANY = 12

/** The sheet's own height when its list is long, so narrowing it by a search doesn't make it jump. */
private val PICKER_TALL = 640.dp

/** One entry of the picker's flat list: what it draws and the key that keeps it apart from every other. */
private sealed interface PickerEntry {
    val key: String

    class ProviderHead(val provider: BackendInfo) : PickerEntry {
        override val key = "p:${provider.ref}"
    }

    class GroupHead(val provider: BackendInfo, val part: LlmCatalog.Shelf, val count: Int) : PickerEntry {
        override val key = "g:${provider.ref}:${part.name}"
    }

    class OptionEntry(
        val provider: BackendInfo,
        val option: LlmChoice,
        val all: List<LlmChoice>,
        val chosen: Boolean,
        override val key: String,
    ) : PickerEntry

    class LoadingEntry(val provider: BackendInfo) : PickerEntry {
        override val key = "l:${provider.ref}"
    }

    class PartialEntry(val provider: BackendInfo) : PickerEntry {
        override val key = "e:${provider.ref}"
    }
}

/** The picker's list, provider by provider, as section 1 lays it out. */
private fun pickerEntries(
    providers: List<BackendInfo>,
    offers: List<List<LlmChoice>>,
    lists: List<LlmList>?,
    loading: Boolean,
    query: String,
    providerId: String?,
    model: String?,
): List<PickerEntry> {
    val searching = query.isNotBlank()
    val out = ArrayList<PickerEntry>()
    val used = HashMap<String, Int>()
    providers.forEachIndexed { i, p ->
        val all = offers[i]
        val shown = if (searching) LlmCatalog.seek(all, query) else all
        if (searching && shown.isEmpty()) return@forEachIndexed
        out += PickerEntry.ProviderHead(p)
        val parts = LlmCatalog.shelves(shown, p.shipped)
        for ((part, options) in parts) {
            val headed = part != LlmCatalog.Shelf.Latest && !(part == LlmCatalog.Shelf.Mine && parts.size == 1)
            if (headed) out += PickerEntry.GroupHead(p, part, options.size)
            for (o in options) {
                val base = "o:${p.ref}:${part.name}:${o.setTo ?: "\u0000default"}"
                val n = used[base] ?: 0
                used[base] = n + 1
                val chosen = p.ref == providerId && o.setTo == model
                out += PickerEntry.OptionEntry(p, o, all, chosen, "$base:$n")
            }
        }
        if (!searching) {
            val list = lists?.firstOrNull { it.backendId == p.ref }
            if (!p.shipped && loading && list == null) out += PickerEntry.LoadingEntry(p)
            else if (list?.trouble != null) out += PickerEntry.PartialEntry(p)
        }
    }
    return out
}

private fun entryKind(e: PickerEntry): Int = when (e) {
    is PickerEntry.ProviderHead -> 0
    is PickerEntry.GroupHead -> 1
    is PickerEntry.OptionEntry -> 2
    is PickerEntry.LoadingEntry -> 3
    is PickerEntry.PartialEntry -> 4
}

/** Where the list starts on opening: one row above the chosen one, the list's start when it's the first row. */
private fun openingIndex(entries: List<PickerEntry>): Int {
    val chosen = entries.indexOfFirst { it is PickerEntry.OptionEntry && it.chosen }
    if (chosen < 0) return -1
    val above = (chosen - 1 downTo 0).firstOrNull { entries[it] is PickerEntry.OptionEntry } ?: return 0
    return above
}

@Composable
internal fun LlmPicker(
    providers: List<BackendInfo>,
    lists: List<LlmList>?,
    loading: Boolean,
    providerId: String?,
    model: String?,
    weeks: List<LlmWeek>,
    now: Long,
    providerTrail: @Composable (BackendInfo) -> Pair<String, Boolean>?,
    onPick: (String, String?) -> Unit,
    onDismiss: () -> Unit,
    top: (@Composable () -> Unit)? = null,
    forNewSession: Boolean = false,
    under: MenuAnchor? = null,
) {
    val title = stringResource(Str.llm)
    val offers = remember(providers, lists, forNewSession) {
        providers.map { if (forNewSession) LlmCatalog.forNewSession(it, lists) else LlmCatalog.forBackend(it, lists) }
    }
    val total = offers.sumOf { it.size }
    val long = total > PICKER_MANY
    var query by rememberSaveable { mutableStateOf("") }
    val entries = remember(providers, offers, lists, loading, query, providerId, model) {
        pickerEntries(providers, offers, lists, loading, query, providerId, model)
    }

    // Opening shows the chosen row with one above it; a list that only comes later is scrolled once it does,
    // unless the owner has moved it already.
    val start = remember { openingIndex(entries) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(start, 0))
    var placed by rememberSaveable { mutableStateOf(start >= 0) }
    val laterStart = if (placed || query.isNotBlank()) -1 else openingIndex(entries)
    LaunchedEffect(laterStart) {
        if (laterStart >= 0 && !placed) {
            placed = true
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.scrollToItem(laterStart)
        }
    }

    // Each change of the words takes the list back to its top; opening (or coming back with saved words) doesn't.
    var lastQuery by remember { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (query != lastQuery) {
            lastQuery = query
            listState.scrollToItem(0)
        }
    }

    ChatDrawer(title = title, onDismiss = onDismiss, height = if (long) PICKER_TALL else null, scroll = false, under = under) {
        Prose(title, Modifier.padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 8.dp).semantics { heading() }, style = Lettering.banner)
        if (top != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp)) { top() }
        }
        if (long) {
            FindBox(
                value = query,
                onChange = { query = it },
                placeholder = stringResource(Str.starter_find_llms),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
        }
        val words = wordsNow()
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = listState, contentPadding = listFoot()) {
            items(entries.size, key = { entries[it].key }, contentType = { entryKind(entries[it]) }) { i ->
                when (val e = entries[i]) {
                    is PickerEntry.ProviderHead -> ProviderHeading(e.provider, providerTrail)
                    is PickerEntry.GroupHead -> GroupLabel(e.part, e.count)
                    is PickerEntry.OptionEntry -> PickLine(e, weeks, now, words, onPick)
                    is PickerEntry.LoadingEntry -> BusyLine(stringResource(Str.starter_pulling_llms), Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                    is PickerEntry.PartialEntry -> Prose(
                        stringResource(Str.starter_llms_partial),
                        Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        style = Lettering.fine,
                        color = Hue.textDim,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProviderHeading(p: BackendInfo, providerTrail: @Composable (BackendInfo) -> Pair<String, Boolean>?) {
    val trail = providerTrail(p)
    PartTitle(
        label = p.name,
        trail = trail?.first,
        trailColor = if (trail?.second == true) Hue.caution else Hue.textDim,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun GroupLabel(part: LlmCatalog.Shelf, count: Int) {
    val label = when (part) {
        LlmCatalog.Shelf.Earlier -> stringResource(Str.starter_older)
        LlmCatalog.Shelf.Mine -> stringResource(Str.starter_own_llms)
        else -> stringResource(Str.starter_all_llms)
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp).semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Prose(consoleCase(label), Modifier.weight(1f, fill = false), style = Lettering.caption, color = Hue.textDim)
        if (part == LlmCatalog.Shelf.Everyone) {
            Prose(pluralStringResource(Plural.starter_llms_count, count, count), style = Lettering.caption, color = Hue.textFaint)
        }
    }
}

/** What an option's row shows and says, worked out once. */
private class OfferFacts(
    val tag: String?,
    val under: String?,
    val underIsId: Boolean,
    val week: LlmWeek?,
    val context: String?,
    val price: String?,
)

@Composable
private fun rowFacts(e: PickerEntry.OptionEntry, weeks: List<LlmWeek>): OfferFacts {
    val o = e.option
    val runs = if (o.setTo == null) LlmCatalog.caption(o, e.all).takeIf { it != o.name } else null
    val tag = if (o.setTo == null) runs else o.seat?.uppercase()
    val under = o.about ?: o.llm?.takeIf { it != o.name }
    val price = o.cost?.let {
        if (LlmCatalog.noCost(it)) stringResource(Str.starter_gratis) else "${LlmCatalog.priceText(it.promptRate)} / ${LlmCatalog.priceText(it.replyRate)}"
    }
    return OfferFacts(
        tag = tag,
        under = under,
        underIsId = o.about == null && under != null,
        week = if (e.provider.shipped) LlmCatalog.sevenDayFor(o, weeks) else null,
        context = o.windowTokens?.let { LlmCatalog.windowText(it) },
        price = price,
    )
}

/** The row as one sentence for a screen reader. */
private fun rowSaid(e: PickerEntry.OptionEntry, f: OfferFacts, words: Strings): String {
    val o = e.option
    val parts = ArrayList<String>()
    parts += words.getString(Str.starter_line_spoken, o.name)
    if (o.setTo == null && f.tag != null) parts += words.getString(Str.starter_runs_spoken, f.tag)
    o.about?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += if (it.endsWith(".")) it else "$it." }
    f.context?.let { parts += words.getString(Str.starter_window_spoken, it) }
    o.cost?.let {
        parts += if (LlmCatalog.noCost(it)) words.getString(Str.starter_gratis_spoken)
        else words.getString(Str.starter_cost_spoken, LlmCatalog.priceText(it.promptRate), LlmCatalog.priceText(it.replyRate))
    }
    f.week?.let { parts += words.getString(Str.starter_sevenday_spoken, (it.percentUsed * 100).roundToInt().coerceIn(0, 100)) }
    return parts.joinToString(" ")
}

@Composable
private fun PickLine(e: PickerEntry.OptionEntry, weeks: List<LlmWeek>, now: Long, words: Strings, onPick: (String, String?) -> Unit) {
    val f = rowFacts(e, weeks)
    val o = e.option
    SelectRow(
        onClick = { onPick(e.provider.ref, o.setTo) },
        modifier = Modifier.padding(horizontal = 8.dp),
        chosen = e.chosen,
        radio = true,
        said = rowSaid(e, f, words),
        min = 64.dp,
    ) {
        Spacer(Modifier.width(12.dp))
        Column(
            Modifier.weight(1f).align(Alignment.CenterVertically).padding(vertical = 10.dp).semantics { hideFromAccessibility() },
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Prose(o.name, Modifier.weight(1f, fill = false), style = Lettering.main)
                if (f.tag != null) LabelChip(f.tag, compact = true)
            }
            if (f.under != null) {
                Prose(f.under, style = if (f.underIsId) Lettering.codeSmall else Lettering.fine, color = Hue.textDim)
            }
            val week = f.week
            if (week != null) {
                val reset = if (LlmWeeks.tail(week, now) == LlmWeeks.Tail.Blank) 0L else week.refillTime ?: 0L
                UsageMeterCompact(
                    label = stringResource(Str.week_span),
                    p = UsageWindow.of(week.percentUsed, reset, now, limited = week.whole),
                    modifier = Modifier.padding(top = 4.dp),
                    barWidth = 28.dp,
                )
            }
        }
        if (f.context != null || f.price != null) {
            Column(
                Modifier.align(Alignment.CenterVertically).padding(start = 8.dp).semantics { hideFromAccessibility() },
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (f.context != null) MarkFigure(Mark.Coin, f.context)
                if (f.price != null) MarkFigure(Mark.Memo, f.price)
            }
        }
        Row(Modifier.align(Alignment.CenterVertically).padding(start = 8.dp, end = 4.dp)) { PickedMark(e.chosen) }
    }
}

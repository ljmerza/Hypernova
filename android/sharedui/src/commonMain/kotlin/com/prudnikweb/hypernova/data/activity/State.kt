package com.prudnikweb.hypernova.data.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** What the page shows for the chosen period. */
sealed interface ActivityView {
    /** First load: "Adding it up…". */
    data object Loading : ActivityView

    /** Nothing to show: "Couldn't get this report", [why], Try again. */
    data class Failed(val why: String) : ActivityView

    /** No numbers, only these lines (servers that need updating, servers not responding). */
    data class Unavailable(val lines: List<String>) : ActivityView

    data class Ready(
        val report: ActivityReport,
        val story: Story,
        /** Above the report, in warning: servers not counted. */
        val warnings: List<String>,
        /** "Couldn't update this. Showing the numbers from 14:05." */
        val stale: String?,
        /** A newer answer is being asked for. */
        val refreshing: Boolean,
    ) : ActivityView
}

internal sealed interface Answer {
    data class Numbers(val report: ActivityReport, val story: Story, val warnings: List<String>) : Answer
    data class Unavailable(val lines: List<String>) : Answer
}

internal data class Entry(
    val answer: Answer? = null,
    val answeredAt: Long = 0,
    val asking: Boolean = false,
    /** The latest ask failed with this, after [answer] (if any) arrived. */
    val failure: String? = null,
)

/**
 * The page's state: which period is chosen, and the answers for each period.
 * Each period asks every source once when chosen; its answer is reused for [REUSE_MS], and
 * the next time it's shown after that it asks again while still showing the old answer.
 */
@Stable
class ActivityState internal constructor(
    private val sources: () -> List<ActivitySource>,
    val combined: Boolean,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val entries = mutableStateMapOf<Period, Entry>()

    var period: Period by mutableStateOf(Period.Week)
        private set

    /** What to show for [period]. */
    val view: ActivityView get() = viewOf(period)

    fun viewOf(p: Period): ActivityView {
        val e = entries[p] ?: return ActivityView.Loading
        return when (val a = e.answer) {
            is Answer.Numbers -> ActivityView.Ready(
                report = a.report,
                story = a.story,
                warnings = a.warnings,
                stale = e.failure?.let { Words.stale(e.answeredAt, zone(), today()) },
                refreshing = e.asking,
            )
            is Answer.Unavailable -> if (e.failure != null) ActivityView.Failed(e.failure) else ActivityView.Unavailable(a.lines)
            null -> if (e.failure != null && !e.asking) ActivityView.Failed(e.failure) else ActivityView.Loading
        }
    }

    /** Chooses a period and asks for it if its answer isn't fresh. */
    fun choose(p: Period) {
        period = p
        show()
    }

    /** The chosen period is being shown: ask if there's no fresh answer and no ask under way. */
    fun show() {
        val p = period
        val e = entries[p]
        if (e?.asking == true) return
        if (e?.answer != null && e.failure == null && now() - e.answeredAt < REUSE_MS) return
        ask(p)
    }

    /** Asks again now, whatever the age of the answer. */
    fun retry() {
        if (entries[period]?.asking == true) return
        ask(period)
    }

    private fun today() = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()

    private fun ask(p: Period) {
        val before = entries[p] ?: Entry()
        entries[p] = before.copy(asking = true, failure = if (before.answer == null) null else before.failure)
        val asked = sources()
        scope.launch {
            val results = asked.map { s -> async { s to fetchOne(s, p) } }.awaitAll()
            entries[p] = resolve(entries[p] ?: Entry(), results, p)
        }
    }

    private suspend fun fetchOne(s: ActivitySource, p: Period): Outcome = try {
        when (val f = s.fetch(p)) {
            is Fetched.Report -> try {
                Outcome.Got(ReportParser.parse(f.json))
            } catch (_: MalformedReport) {
                Outcome.Fail(Words.unreadable)
            }
            Fetched.TooOld -> Outcome.Old
            is Fetched.Failed -> Outcome.Fail(f.why.ifBlank { Words.noAnswer })
        }
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        Outcome.Fail(t.message?.takeIf { it.isNotBlank() } ?: Words.noAnswer)
    }

    private fun resolve(prev: Entry, results: List<Pair<ActivitySource, Outcome>>, p: Period): Entry {
        val reports = results.mapNotNull { (_, o) -> (o as? Outcome.Got)?.report }
        val failed = results.filter { it.second is Outcome.Fail }
        val old = results.filter { it.second is Outcome.Old }.map { it.first.name }
        val lines = buildList {
            if (failed.isNotEmpty()) add(Words.notResponding(failed.map { it.first.name }))
            if (old.isNotEmpty()) add(Words.needsUpdate(old))
        }
        val at = now()
        return when {
            reports.isNotEmpty() -> {
                val report = Combiner.combine(reports)
                val name = if (combined) "" else results.firstOrNull()?.first?.name.orEmpty()
                val story = StoryWriter.write(report, p, combined, name, zone(), Instant.ofEpochMilli(at).atZone(zone()).toLocalDate())
                Entry(Answer.Numbers(report, story, lines), at, asking = false, failure = null)
            }
            old.isNotEmpty() -> Entry(
                Answer.Unavailable(lines.reversed()),
                at, asking = false, failure = null,
            )
            else -> prev.copy(
                asking = false,
                failure = (failed.firstOrNull()?.second as? Outcome.Fail)?.why ?: Words.noServers,
            )
        }
    }

    private sealed interface Outcome {
        data class Got(val report: ActivityReport) : Outcome
        data object Old : Outcome
        data class Fail(val why: String) : Outcome
    }

    companion object {
        const val REUSE_MS = 30_000L

        /** For tests and hosts that manage their own scope. */
        fun create(
            sources: List<ActivitySource>,
            combined: Boolean,
            scope: CoroutineScope,
            now: () -> Long = System::currentTimeMillis,
            zone: ZoneId = ZoneId.systemDefault(),
        ) = ActivityState({ sources }, combined, scope, now, { zone })
    }
}

/**
 * The page's state, kept while the page is shown. [combined] is true when the page adds up every
 * server in [sources], and false when [sources] holds exactly one.
 */
@Composable
fun rememberActivityState(
    sources: List<ActivitySource>,
    combined: Boolean,
    now: () -> Long = System::currentTimeMillis,
): ActivityState {
    val scope = rememberCoroutineScope()
    val latestSources by rememberUpdatedState(sources)
    val latestNow by rememberUpdatedState(now)
    val state = remember(sources.map { it.id }, combined) {
        ActivityState({ latestSources }, combined, scope, { latestNow() })
    }
    LaunchedEffect(state, state.period) { state.show() }
    return state
}

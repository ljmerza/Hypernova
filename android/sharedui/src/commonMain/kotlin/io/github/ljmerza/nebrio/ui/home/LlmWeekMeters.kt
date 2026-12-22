package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.LlmWeek
import io.github.ljmerza.nebrio.data.LlmWeeks
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.UsageMeter
import io.github.ljmerza.nebrio.data.UsageWindow
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.components.usageSaid
import io.github.ljmerza.nebrio.ui.platform.wordsNow

/**
 * The usage pop-up's per-model weekly meters: one meter for each of [weeks], in order, each with [gap] above it,
 * reading its reset as a day and time when it is far off at [now] (ms since the epoch), else leaving the meter its
 * own countdown. Draws nothing at all for no weeks.
 */
@Composable
internal fun LlmWeekMeters(weeks: List<LlmWeek>, now: Long, gap: Dp = 12.dp) {
    if (weeks.isEmpty()) return
    val is24 = SharedUi.platform.clock.style().is24Hour
    Column {
        weeks.forEach { week -> WeekMeter(week, now, is24, Modifier.padding(top = gap)) }
    }
}

/** One model's week as a meter. */
@Composable
private fun WeekMeter(week: LlmWeek, now: Long, is24: Boolean, modifier: Modifier) {
    val p = UsageWindow.of(week.percentUsed, week.refillTime ?: 0L, now, limited = week.whole)
    val at = (LlmWeeks.tail(week, now) as? LlmWeeks.Tail.At)?.moment
    val resetText = at?.let { LlmWeeks.dayAndTime(it, is24) }
    val resetAt = at?.let {
        val (day, time) = LlmWeeks.dayAndTimeSpoken(it, is24)
        stringResource(Str.allowance_reset_day_at, day, time)
    }
    val name = stringResource(Str.allowance_naming_llm, week.caption)
    UsageMeter(
        label = stringResource(Str.week_span),
        p = p,
        spoken = usageSaid(wordsNow(), name, p, resetAt),
        modifier = modifier,
        resetText = resetText,
        model = week.caption,
    )
}

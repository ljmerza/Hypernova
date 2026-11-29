// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.LlmWeek
import com.prudnikweb.hypernova.data.LlmWeeks
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.ui.components.UsageMeter
import com.prudnikweb.hypernova.ui.components.usageSaid
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** One meter per model with a weekly limit of its own, each after [gap] of space; nothing at all when there are none. */
@Composable
internal fun ModelWeekMeters(weeks: List<LlmWeek>, now: Long, gap: Dp = 12.dp) {
    if (weeks.isEmpty()) return
    val is24 = SharedUi.platform.clock.style().is24Hour
    val words = wordsNow()
    val window = stringResource(Str.seven_days)
    Column {
        for (week in weeks) {
            Spacer(Modifier.height(gap))
            val p = UsageWindow.of(week.percentUsed, week.refillTime ?: 0L, now, limited = week.whole)
            val on = LlmWeeks.tail(week, now) as? LlmWeeks.Tail.At
            val resetAt = if (on != null) {
                val (day, time) = LlmWeeks.dayAndTimeSpoken(on.moment, is24)
                stringResource(Str.usage_reset_day_at, day, time)
            } else {
                null
            }
            UsageMeter(
                label = window,
                p = p,
                spoken = usageSaid(words, stringResource(Str.usage_name_model, week.caption), p, resetAt),
                resetText = on?.let { LlmWeeks.dayAndTime(it.moment, is24) },
                model = week.caption,
            )
        }
    }
}

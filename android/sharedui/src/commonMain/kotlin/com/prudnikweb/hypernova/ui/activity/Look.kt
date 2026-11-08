package com.prudnikweb.hypernova.ui.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.data.activity.ActivityState
import com.prudnikweb.hypernova.data.activity.Words

/** Colours and type the host supplies. */
@Immutable
data class ActivityLook(
    val ink: Color, val muted: Color, val faint: Color, val accent: Color, val second: Color,
    val warning: Color, val danger: Color, val rule: Color,
    /** The report's sentences, large. */
    val lead: TextStyle,
    val body: TextStyle, val small: TextStyle,
    /** Monospaced. */
    val figure: TextStyle,
    val reducedMotion: Boolean,
)

/** "Your week", for the host's top bar. */
@Composable
fun ActivityTitle(state: ActivityState): String = Words.title(state.period)

/** Test tags, so hosts' and our own tests can find the parts. */
object ActivityTags {
    const val OneColumn = "activity-one-column"
    const val TwoColumns = "activity-two-columns"
    const val Left = "activity-left"
    const val Right = "activity-right"
    const val Headline = "activity-headline"
    const val Hours = "activity-hours"
    const val HoursChart = "activity-hours-chart"
    const val HoursBar = "activity-hours-bar"
    const val HoursLine = "activity-hours-line"
    const val TokensChart = "activity-tokens-chart"
    const val TokensBar = "activity-tokens-bar"
    const val TokensLine = "activity-tokens-line"
    const val Peak = "activity-peak"
    const val Projects = "activity-projects"
    const val TokenMix = "activity-token-mix"
    const val Tools = "activity-tools"
    const val Time = "activity-time"
    const val Agents = "activity-agents"
    const val You = "activity-you"
    const val Sentences = "activity-sentences"
    const val Notes = "activity-notes"
    /** One row of a bar list, and its bar's track and fill. */
    const val BarRow = "activity-bar-row"
    const val BarTrack = "activity-bar-track"
    const val BarFill = "activity-bar-fill"
    const val Split = "activity-split"
    const val Menu = "activity-period-menu"
    const val MenuList = "activity-period-list"
    const val Retry = "activity-retry"
}

internal fun TextStyle.sizedOr(default: Float, times: Float): TextStyle {
    val base = if (fontSize.isSpecified) fontSize.value else default
    return copy(fontSize = (base * times).sp, lineHeight = (base * times * 1.1f).sp)
}

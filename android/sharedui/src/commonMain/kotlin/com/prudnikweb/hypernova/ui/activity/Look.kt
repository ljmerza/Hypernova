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
    const val Strip = "activity-strip"
    const val StripBar = "activity-strip-bar"
    const val StripLine = "activity-strip-line"
    const val Rule = "activity-rule"
    const val Menu = "activity-period-menu"
    const val MenuList = "activity-period-list"
    const val ProjectList = "activity-projects"
    const val LimitList = "activity-limits"
    const val Details = "activity-details"
    const val Retry = "activity-retry"
}

internal fun TextStyle.sizedOr(default: Float, times: Float): TextStyle {
    val base = if (fontSize.isSpecified) fontSize.value else default
    return copy(fontSize = (base * times).sp, lineHeight = (base * times * 1.1f).sp)
}

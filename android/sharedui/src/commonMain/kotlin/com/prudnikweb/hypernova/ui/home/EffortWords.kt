package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * The name of a reasoning [effort] as every picker and chip shows it. The six efforts the app knows read their own
 * word; any other effort reads as itself with its first character in upper case (an empty effort stays empty).
 */
@Composable
internal fun effortName(effort: String): String =
    when (val key = effortKey(effort)) {
        null -> effort.replaceFirstChar { it.uppercase() }
        else -> stringResource(key)
    }

/** The word for each effort the app has a name for; null for any other. */
private fun effortKey(effort: String): Str? = when (effort) {
    "none" -> Str.engine_reasoning_none
    "minimal" -> Str.engine_reasoning_minimal
    "low" -> Str.engine_reasoning_low
    "medium" -> Str.engine_reasoning_medium
    "high" -> Str.engine_reasoning_high
    "xhigh" -> Str.engine_reasoning_xhigh
    else -> null
}

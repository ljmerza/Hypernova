package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.R
import androidx.compose.ui.res.stringResource

/** A permission mode in plain words; a mode it doesn't know comes back as it is. */
@Composable
fun modeWording(mode: String): String = when (mode) {
    "default" -> stringResource(R.string.level_caption_standard)
    "acceptEdits" -> stringResource(R.string.level_caption_take)
    "plan" -> stringResource(R.string.level_caption_plan)
    "auto" -> stringResource(R.string.level_caption_auto)
    "bypassPermissions" -> stringResource(R.string.level_caption_bypass)
    "dontAsk" -> stringResource(R.string.level_caption_dont_query)
    "read-only" -> stringResource(R.string.engine_level_caption_look_only)
    "workspace-write" -> stringResource(R.string.engine_level_caption_can_amend)
    else -> mode
}

/** How long ago [t] was at [now], in short words (`now`, `5m`, `2h`, `3d`). */
@Composable
fun sinceText(t: Long, now: Long): String {
    val s = maxOf(0L, (now - t) / 1000)
    return when {
        s < 45 -> stringResource(R.string.since_now)
        s < 3600 -> stringResource(R.string.since_minutes, maxOf(1L, s / 60).toInt())
        s < 86_400 -> stringResource(R.string.since_hours, (s / 3600).toInt())
        else -> stringResource(R.string.since_days, (s / 86_400).toInt())
    }
}

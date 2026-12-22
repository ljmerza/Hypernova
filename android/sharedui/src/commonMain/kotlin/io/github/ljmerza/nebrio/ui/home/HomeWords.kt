package io.github.ljmerza.nebrio.ui.home

import androidx.compose.runtime.Composable
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.platform.stringResource

/** A permission mode in plain words; a mode it doesn't know comes back as it is. */
@Composable
fun modeWording(mode: String): String = when (mode) {
    "default" -> stringResource(Str.level_caption_standard)
    "acceptEdits" -> stringResource(Str.level_caption_take)
    "plan" -> stringResource(Str.level_caption_plan)
    "auto" -> stringResource(Str.level_caption_auto)
    "bypassPermissions" -> stringResource(Str.level_caption_bypass)
    "dontAsk" -> stringResource(Str.level_caption_dont_query)
    "read-only" -> stringResource(Str.engine_level_caption_look_only)
    "workspace-write" -> stringResource(Str.engine_level_caption_can_amend)
    else -> mode
}

/** How long ago [t] was at [now], in short words (`now`, `5m`, `2h`, `3d`). */
@Composable
fun sinceText(t: Long, now: Long): String {
    val s = maxOf(0L, (now - t) / 1000)
    return when {
        s < 45 -> stringResource(Str.since_now)
        s < 3600 -> stringResource(Str.since_minutes, maxOf(1L, s / 60).toInt())
        s < 86_400 -> stringResource(Str.since_hours, (s / 3600).toInt())
        else -> stringResource(Str.since_days, (s / 86_400).toInt())
    }
}

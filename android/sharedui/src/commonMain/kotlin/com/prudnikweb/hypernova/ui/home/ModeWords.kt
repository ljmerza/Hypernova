package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * The permission modes a Claude Code session can be started in or switched to, in the order a picker lists them.
 * These are the wire words Claude Code itself takes.
 */
internal val CHOOSABLE: List<String> = listOf("default", "acceptEdits", "plan", "auto", "bypassPermissions")

/** A permission [mode]'s short name, for its chip and its row; also Codex's two sandboxes. Unknown modes read as the default one. */
@Composable
internal fun modeName(mode: String): String = stringResource(modeWords(mode).first)

/** One sentence on what a permission [mode] lets the agent do, for its row in a picker. Unknown modes read as the default one. */
@Composable
internal fun modeRow(mode: String): String = stringResource(modeWords(mode).second)

/**
 * The warning colour a [mode]'s chip and row take when it is the chosen one: red for bypassing every question, amber
 * for letting the agent decide; null for every other mode, which stays quiet.
 */
internal fun modeColour(mode: String): Color? = when (mode) {
    "bypassPermissions" -> Hue.alarm
    "auto" -> Hue.caution
    else -> null
}

/** A mode's name key and description key. */
private fun modeWords(mode: String): Pair<Str, Str> = when (mode) {
    "acceptEdits" -> Str.mode_title_accept to Str.mode_accept_desc
    "plan" -> Str.mode_title_plan to Str.mode_plan_desc
    "auto" -> Str.mode_title_auto to Str.mode_auto_desc
    "bypassPermissions" -> Str.mode_title_bypass to Str.mode_bypass_desc
    EngineKind.READ_ONLY -> Str.cx_mode_read_only to Str.cx_mode_read_only_desc
    EngineKind.WORKSPACE_WRITE -> Str.cx_mode_can_edit to Str.cx_mode_can_edit_desc
    else -> Str.mode_title_default to Str.mode_default_desc
}

package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.session.ChatDrawer
import io.github.ljmerza.nebrio.data.ClaudeEffort
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.components.SelectRow
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.platform.stringResource

/** A row's least height: the name's line over one line of its sentence; the row itself centres them. */
private val ROW_MIN = 56.dp

/** The gap under the drawn title before `top`. */
private val TOP_GAP = 8.dp

/** The gap before the rows. */
private val ROWS_GAP = 12.dp

/**
 * Claude Code's effort [level] as its chip and its picker name it: "Default" for null (nothing chosen, so Claude
 * Code's own setting), else the effort's name.
 */
@Composable
internal fun claudeEffortTitle(level: String?): String =
    if (level == null) stringResource(Str.effort_default) else effortName(level)

/** What Claude Code's effort [level] does, in one sentence; null or an unknown level gets the default's sentence. */
@Composable
internal fun claudeEffortLine(level: String?): String = stringResource(
    when (level) {
        "low" -> Str.effort_low_desc
        "medium" -> Str.effort_medium_desc
        "high" -> Str.effort_high_desc
        "xhigh" -> Str.effort_xhigh_desc
        "max" -> Str.effort_max_desc
        else -> Str.effort_default_desc
    },
)

/**
 * The effort picker, a sheet with one row per Claude Code effort level (and first a Default row, null, when
 * [withDefault]); the row whose level is [effort] is the chosen one. A tap calls [onPick] with the row's level and
 * nothing else: the caller closes the sheet or keeps it. [top], when given, sits between the title and the rows;
 * [onDismiss] is the sheet's own close. [under], when given, is where the sheet opens as a box on a platform whose
 * menus are boxes (a desktop: under the button that opened it); a phone ignores it.
 */
@Composable
internal fun EffortSheet(
    effort: String?,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
    withDefault: Boolean = true,
    under: MenuAnchor? = null,
    top: (@Composable () -> Unit)? = null,
) {
    val title = stringResource(Str.effort)
    ChatDrawer(title = title, onDismiss = onDismiss, under = under) {
        Prose(
            title,
            Modifier.semantics { heading() },
            style = Lettering.banner,
            color = Hue.text,
        )
        if (top != null) {
            Spacer(Modifier.height(TOP_GAP))
            top()
        }
        Spacer(Modifier.height(ROWS_GAP))
        val levels: List<String?> = if (withDefault) listOf(null) + ClaudeEffort.LEVELS else ClaudeEffort.LEVELS
        // The host's row spaces rows in a list by itself: no gap of our own between them.
        levels.forEach { level -> EffortRow(level, chosen = level == effort, onPick = onPick) }
    }
}

/** One level's row: its name over its sentence, heard once as both, and the mark at its end. */
@Composable
private fun EffortRow(level: String?, chosen: Boolean, onPick: (String?) -> Unit) {
    val name = claudeEffortTitle(level)
    val line = claudeEffortLine(level)
    SelectRow(
        onClick = { onPick(level) },
        chosen = chosen,
        radio = true,
        said = "$name. $line",
        min = ROW_MIN,
    ) {
        Column(
            Modifier
                .weight(1f)
                .align(Alignment.CenterVertically)
                .semantics { hideFromAccessibility() },
        ) {
            Prose(name, style = Lettering.main, color = Hue.text, maxLines = 1)
            Prose(line, style = Lettering.fine, color = Hue.textDim, maxLines = 2)
        }
        Box(Modifier.align(Alignment.CenterVertically)) { PickedMark(chosen) }
    }
}

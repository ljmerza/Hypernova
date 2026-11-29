// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.data.Fault
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.stringResource
import kotlin.math.max

private const val AutoMode = "auto"
private const val BypassMode = "bypassPermissions"

/**
 * Whether picking [mode] first shows the think-twice card: true for Auto (`"auto"`) and Bypass
 * (`"bypassPermissions"`), the modes where the agent acts without asking.
 */
fun needsThinkTwice(mode: String): Boolean = mode == AutoMode || mode == BypassMode

/**
 * The think-twice card, shown before the owner lets the agent act without asking: it tells one real [incident] of an
 * agent given too much freedom, and makes "Keep asking" ([onKeep], also Back and a tap outside) the easy choice over
 * using [mode] anyway ([onGoOn]). Bypass (`"bypassPermissions"`) is warned of in red; anything else is treated as Auto.
 */
@Composable
fun ThinkTwiceCard(mode: String, incident: Fault, onKeep: () -> Unit, onGoOn: () -> Unit) {
    val bypass = mode == BypassMode
    PopupDialog(
        onDismiss = onKeep,
        title = incident.heading,
        primary = DialogButton(stringResource(Str.think_keep), onKeep, PillKind.Primary),
        eyebrow = stringResource(if (bypass) Str.think_kicker_bypass else Str.think_kicker_auto),
        line = stringResource(Str.think_ai_mistakes),
        secondary = if (bypass) DialogButton(stringResource(Str.think_use_bypass), onGoOn, PillKind.Danger)
        else DialogButton(stringResource(Str.think_use_auto), onGoOn, PillKind.Ghost),
        tint = if (bypass) HN.danger else HN.amber,
        warm = bypass,
        moreLabel = stringResource(Str.why_it_matters),
        more = { IncidentStory(incident) },
    )
}

/** The card's "Why it matters": the story, where and when, and the way to the published report. */
@Composable
private fun IncidentStory(incident: Fault) {
    val look = kitLook()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(incident.happened, style = look.body.copy(color = look.muted))
        FactsFlow {
            QuietFact(Glyph.Terminal, incident.product, look)
            QuietFact(Glyph.Clock, incident.period(), look)
        }
        val source = incident.links.firstOrNull()
        if (source != null) {
            val browser = SharedUi.platform.device.browser()
            val described = stringResource(Str.think_story_desc, source.heading)
            Button(
                text = stringResource(Str.think_story),
                onClick = { browser.open(source.link) {} },
                modifier = Modifier.semantics { contentDescription = described },
                kind = ButtonKind.Quiet,
                glyph = Glyph.Globe,
            )
        }
    }
}

/** A glyph and its fact's words, in the quiet colour. */
@Composable
private fun QuietFact(glyph: Glyph, words: String, look: ConsoleLook) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(glyph, size = 12.dp, color = look.dim)
        BasicText(words, style = look.body.copy(color = look.dim))
    }
}

/**
 * Lays facts out on a line, breaking only between them: each is measured against the whole width, so it stays on one
 * line whenever it can, and goes to the next line when it doesn't fit beside the one before.
 */
@Composable
private fun FactsFlow(content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val gapX = 16.dp.roundToPx()
        val gapY = 4.dp.roundToPx()
        val maxW = constraints.maxWidth
        val placeables = measurables.map { it.measure(Constraints(maxWidth = maxW)) }
        val spots = ArrayList<Pair<Int, Int>>(placeables.size)
        var x = 0; var y = 0; var lineH = 0; var widest = 0
        for (pl in placeables) {
            if (x > 0 && x + pl.width > maxW) { y += lineH + gapY; x = 0; lineH = 0 }
            spots += x to y
            widest = max(widest, x + pl.width)
            x += pl.width + gapX
            lineH = max(lineH, pl.height)
        }
        layout(widest.coerceIn(constraints.minWidth, maxW), y + lineH) {
            placeables.forEachIndexed { i, pl -> pl.place(spots[i].first, spots[i].second) }
        }
    }
}

/**
 * The permission-mode picker: Ask, Edits, Plan, Auto and Bypass, the chosen one [mode]. A tap on Auto or Bypass (when not
 * already in it) shows the think-twice card first and calls [onChange] only if the owner goes on; any other tap calls
 * [onChange] at once. When not [bypassAvailable], Bypass can't be chosen and a line under the choices says why. The
 * card being asked survives the screen being made again.
 */
@Composable
fun ModePicker(mode: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, bypassAvailable: Boolean = true) {
    val look = kitLook()
    val incidents = SharedUi.platform.device.incidents()
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var caseId by rememberSaveable { mutableStateOf<String?>(null) }
    val choices = listOf(
        "default" to stringResource(Str.mode_default),
        "acceptEdits" to stringResource(Str.mode_accept),
        "plan" to stringResource(Str.mode_plan),
        AutoMode to stringResource(Str.mode_auto),
        BypassMode to stringResource(Str.mode_bypass),
    )
    Column(modifier) {
        Segments(
            options = choices,
            value = mode,
            onChange = { picked ->
                when {
                    picked == BypassMode && !bypassAvailable -> Unit
                    needsThinkTwice(picked) && picked != mode -> {
                        val case = incidents.next()
                        when {
                            case != null -> { asking = picked; caseId = case.ref }
                            picked == AutoMode -> onChange(AutoMode)
                            else -> Unit // Bypass never goes ahead without the card.
                        }
                    }
                    else -> onChange(picked)
                }
            },
            enabled = { it != BypassMode || bypassAvailable },
        )
        if (!bypassAvailable) {
            Spacer(Modifier.height(8.dp))
            BasicText(stringResource(Str.mode_bypass_unavailable), style = look.body.copy(color = look.dim))
        }
        val asked = asking
        val case = if (asked != null) incidents.byId(caseId) else null
        if (asked != null && case != null) {
            val close = { asking = null; caseId = null }
            ThinkTwiceCard(
                mode = asked,
                incident = case,
                onKeep = close,
                onGoOn = { close(); onChange(asked) },
            )
        }
    }
}

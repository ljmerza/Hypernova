package io.github.ljmerza.nebrio.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.AskDetail
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.platform.SelectableOutput
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.windowHeightDp
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.LocalConsole
import io.github.ljmerza.nebrio.ui.theme.consoleCodeLook

/**
 * What an ask is about, as a card with room for a few lines shows it ([AskDetail.short]) and, one press of "Show all N lines"
 * later, all of it, with "Fold away" to shut it again (the phone's approval card's words and its change's lines). [lead] comes
 * before the text (`"$ "` for a command), in the ask's colour. A text or a change that isn't cut has no control. Open, its
 * text can be selected and, when it's long, scrolls inside the box, so the control under it stays in reach.
 */
@Composable
fun AskDetailBox(detail: AskDetail, lead: String, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val style = Lettering.codeSmall.copy(color = Hue.text)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val change = detail.change
        // How many lines the words take at this width: the short text for the cut, the whole of it for the count.
        val seen = remember(detail, lead, width) {
            if (change != null || width == Constraints.Infinity) 0
            else measurer.measure(AnnotatedString(lead + detail.short.text), style, constraints = Constraints(maxWidth = width)).lineCount
        }
        val cut = detail.isCut || seen > AskDetail.SHORT_LINES
        val all = remember(detail, lead, width, cut) {
            if (change != null || !cut || width == Constraints.Infinity) 0
            else measurer.measure(AnnotatedString(lead + detail.text), style, constraints = Constraints(maxWidth = width)).lineCount
        }
        val count = if (change != null) detail.lines else maxOf(detail.lines, all, seen)
        val shown = if (open) detail else detail.short
        val body: @Composable () -> Unit = {
            Column {
                if (change == null) {
                    BasicText(
                        leadAnd(lead, shown.text), style = style,
                        maxLines = if (open) Int.MAX_VALUE else AskDetail.SHORT_LINES, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    BasicText(leadAnd("› ", shown.text), style = style)
                    Spacer(Modifier.height(6.dp))
                    shown.change?.let { lines ->
                        Box(Modifier.fillMaxWidth().background(Hue.ground900.copy(alpha = 0.6f)).border(1.dp, Hue.rule).padding(vertical = 4.dp)) {
                            CompositionLocalProvider(LocalConsole provides consoleCodeLook(kitLook())) { PatchLines(lines, side = 8.dp) }
                        }
                    }
                }
            }
        }
        Column {
            if (open) {
                // Open, its words scroll inside a share of the window, so the control under them stays in reach however long they are.
                val held = (windowHeightDp() * OPEN_SHARE).dp.coerceAtLeast(OPEN_MIN)
                Box(Modifier.heightIn(max = held).verticalScroll(rememberScrollState())) { SelectableOutput(body) }
            } else body()
            if (cut || open) {
                Spacer(Modifier.height(4.dp))
                ShowAllLine(if (open) stringResource(Str.query_display_less) else pluralStringResource(Plural.query_display_all, count, count), onToggle)
            }
        }
    }
}

/** The share of the window's height what's open may take before it scrolls inside, and the least. */
private const val OPEN_SHARE = 0.25f
private val OPEN_MIN: Dp = 120.dp

private fun leadAnd(lead: String, text: String): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = Hue.caution)) { append(lead) }
    append(text)
}

/** The control's line: its words in the ask's colour, a button for a screen reader, reached by Tab and pressed with Enter or Space, ringed while it has the focus. */
@Composable
private fun ShowAllLine(words: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Box(
        Modifier
            .heightIn(min = 32.dp)
            .then(if (focused) Modifier.border(1.dp, Hue.highlight) else Modifier)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(words, style = Lettering.fine.copy(color = Hue.caution))
    }
}

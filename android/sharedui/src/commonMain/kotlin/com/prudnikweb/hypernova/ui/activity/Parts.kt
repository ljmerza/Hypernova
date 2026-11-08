package com.prudnikweb.hypernova.ui.activity

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.activity.Details
import com.prudnikweb.hypernova.data.activity.Line
import com.prudnikweb.hypernova.data.activity.Paragraph
import com.prudnikweb.hypernova.data.activity.ProjectRow
import com.prudnikweb.hypernova.data.activity.Row as InfoRow
import com.prudnikweb.hypernova.data.activity.Words

internal fun Line.annotated(strong: Color, quiet: Color): AnnotatedString = buildAnnotatedString {
    for (b in bits) withStyle(SpanStyle(color = if (b.strong) strong else quiet)) { append(b.text) }
}

/** One paragraph, read as one unit in full words. */
@Composable
internal fun Para(
    p: Paragraph,
    style: TextStyle,
    strong: Color,
    quiet: Color,
    modifier: Modifier = Modifier,
) {
    BasicText(
        p.line.annotated(strong, quiet),
        modifier.fillMaxWidth().semantics { contentDescription = p.spoken },
        style = style,
    )
}

/** A quiet control that opens something in place. */
@Composable
internal fun Toggle(label: String, open: Boolean, look: ActivityLook, onToggle: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (open) Words.expanded else Words.collapsed },
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(label + if (open) " ▴" else " ▾", style = look.body.copy(color = look.muted))
    }
}

/** Shows [content] in place when [open]; eased unless motion is reduced. */
@Composable
internal fun Reveal(open: Boolean, look: ActivityLook, content: @Composable () -> Unit) {
    if (look.reducedMotion) {
        if (open) content()
    } else {
        AnimatedVisibility(
            visible = open,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) { content() }
    }
}

@Composable
internal fun ProjectList(rows: List<ProjectRow>, look: ActivityLook) {
    Column(
        Modifier.fillMaxWidth().testTag(ActivityTags.ProjectList).padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        for (r in rows) {
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = r.spoken }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    BasicText(r.name, Modifier.weight(1f), style = look.body.copy(color = look.ink))
                    BasicText(r.duration, style = look.figure.copy(color = look.muted))
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(3.dp)) {
                    if (r.fraction > 0f) {
                        Box(
                            Modifier.fillMaxWidth(r.fraction.coerceAtLeast(0.01f)).height(3.dp)
                                .background(look.second, RoundedCornerShape(1.5.dp)),
                        )
                    }
                }
                if (r.detail.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    BasicText(r.detail, style = look.small.copy(color = look.muted))
                }
            }
        }
    }
}

@Composable
internal fun InfoRows(rows: List<InfoRow>, look: ActivityLook, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        for (r in rows) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    .semantics(mergeDescendants = true) { contentDescription = r.spoken },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(r.label, Modifier.weight(1f), style = look.small.copy(color = look.muted))
                BasicText(r.value, style = look.figure.copy(color = look.ink, textAlign = TextAlign.End))
            }
        }
    }
}

@Composable
private fun Group(title: String, look: ActivityLook, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        BasicText(title, style = look.small.copy(color = look.faint))
        Spacer(Modifier.height(4.dp))
        content()
    }
}

@Composable
internal fun DetailsView(d: Details, look: ActivityLook) {
    Column(
        Modifier.fillMaxWidth().testTag(ActivityTags.Details).padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Group(Words.timeGroup, look) { InfoRows(d.time, look) }
        if (d.tokenSplit.isNotEmpty()) {
            Group(Words.tokensGroup, look) {
                SplitBar(d.tokenSplit, listOf(look.accent, look.second, look.muted, look.faint), d.tokenSplitSpoken)
                Spacer(Modifier.height(6.dp))
                InfoRows(d.tokens, look)
                if (d.cacheNote != null) {
                    Spacer(Modifier.height(4.dp))
                    BasicText(d.cacheNote, style = look.small.copy(color = look.muted))
                }
            }
        }
        if (d.tools.isNotEmpty()) Group(Words.toolsGroup, look) { InfoRows(d.tools, look) }
        Group(Words.startedGroup, look) { InfoRows(d.started, look) }
    }
}

@Composable
private fun SplitBar(parts: List<Long>, colors: List<Color>, spoken: String) {
    Row(
        Modifier.fillMaxWidth().height(4.dp).semantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        parts.forEachIndexed { i, v ->
            if (v > 0) Box(Modifier.weight(v.toFloat()).height(4.dp).background(colors[i % colors.size]))
        }
    }
}

@Composable
internal fun Rule(look: ActivityLook) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(look.rule).testTag(ActivityTags.Rule))
}

@Composable
internal fun Gap(h: Int = 28) = Spacer(Modifier.height(h.dp).width(1.dp))

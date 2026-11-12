package com.prudnikweb.hypernova.ui.share

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal val ShareMinTouch = 48.dp
internal val ShareGlyphSize = 16.dp

/** Words that wrap rather than end in "…" (unless [maxLines] says otherwise). */
@Composable
internal fun ShareText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.merge(TextStyle(color = color)),
        softWrap = true,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

/** A square, outlined, tappable row: a button for screen readers, its words merged into it. */
@Composable
internal fun ShareRow(
    look: ShareLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outline: Color = look.line,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ShareMinTouch)
            .background(look.panel)
            .border(1.dp, outline)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** A square outlined button; [main] draws it in the accent. */
@Composable
internal fun ShareButton(
    look: ShareLook,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    main: Boolean = false,
) {
    Box(
        modifier = modifier
            .heightIn(min = ShareMinTouch)
            .background(look.panel)
            .border(1.dp, if (main) look.accent else look.line)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        ShareText(label, if (main) look.strong else look.body, look.ink)
    }
}

@Composable
internal fun SharePlusGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(ShareGlyphSize).testTag(ShareTags.PLUS_GLYPH)) {
        val w = 1.5.dp.toPx()
        val inset = size.minDimension * 0.15f
        val c = size.width / 2f
        val m = size.height / 2f
        drawLine(color, Offset(c, inset), Offset(c, size.height - inset), w, StrokeCap.Square)
        drawLine(color, Offset(inset, m), Offset(size.width - inset, m), w, StrokeCap.Square)
    }
}

@Composable
internal fun ShareFileGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(14.dp).testTag(ShareTags.FILE_GLYPH)) {
        val w = 1.2.dp.toPx()
        val l = size.width * 0.18f
        val r = size.width * 0.82f
        val t = size.height * 0.08f
        val b = size.height * 0.92f
        val fold = size.width * 0.24f
        val outline = Path().apply {
            moveTo(l, t)
            lineTo(r - fold, t)
            lineTo(r, t + fold)
            lineTo(r, b)
            lineTo(l, b)
            close()
            // The folded corner.
            moveTo(r - fold, t)
            lineTo(r - fold, t + fold)
            lineTo(r, t + fold)
        }
        drawPath(outline, color, style = Stroke(width = w, join = StrokeJoin.Miter))
    }
}

@Composable
internal fun ShareFolderGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(ShareGlyphSize).testTag(ShareTags.FOLDER_GLYPH)) {
        val w = 1.2.dp.toPx()
        val l = size.width * 0.08f
        val r = size.width * 0.92f
        val t = size.height * 0.2f
        val b = size.height * 0.85f
        val tabEnd = size.width * 0.42f
        val tabTop = t
        val body = size.height * 0.33f
        val outline = Path().apply {
            moveTo(l, b)
            lineTo(l, tabTop)
            lineTo(tabEnd, tabTop)
            lineTo(tabEnd + size.width * 0.08f, body)
            lineTo(r, body)
            lineTo(r, b)
            close()
        }
        drawPath(outline, color, style = Stroke(width = w, join = StrokeJoin.Miter))
    }
}

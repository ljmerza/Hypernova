package com.prudnikweb.hypernova.ui.reply

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.reply.ColumnAlign
import com.prudnikweb.hypernova.data.reply.ReplyTable
import com.prudnikweb.hypernova.data.reply.cellMarkdown
import com.prudnikweb.hypernova.data.reply.isBlankCell
import com.prudnikweb.hypernova.data.reply.isDividerRow
import com.prudnikweb.hypernova.data.reply.isQuantity
import com.prudnikweb.hypernova.data.reply.plainText
import kotlin.math.max
import kotlin.math.roundToInt

/** Columns once seen numeric while a table streams stay numeric until it's finished. */
private class StickyNumeric {
    var seen: Set<Int> = emptySet()
    fun update(table: ReplyTable): List<Boolean> {
        val now = table.numeric.indices.filter { table.numeric[it] }.toSet()
        seen = if (table.live) seen + now else now
        return List(table.columns) { it in seen }
    }
}

/** A drawn row: the header (source -1) or a body row (its index in table.rows). */
private class DrawnRow(
    val source: Int,
    val cells: List<AnnotatedString>,
    val numbers: List<Boolean>,
    val topLine: Color?,
    val spoken: String?,
)

private class TablePlan(
    val rows: List<DrawnRow>,
    val columns: Int,
    val aligns: List<ColumnAlign>,
    val textColumns: List<Boolean>,
)

private fun planTable(table: ReplyTable, numeric: List<Boolean>, look: ChatLook, calls: ChatCalls): TablePlan {
    val n = table.columns
    val names = table.header.map { plainText(it) }
    val rows = ArrayList<DrawnRow>()
    val headerText = table.header.map { replyInline(cellMarkdown(it, table.headerOpen), look, calls) }
    val headerSpoken = names.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }
    rows += DrawnRow(-1, headerText, List(n) { false }, null, headerSpoken)
    var previousDivider = false
    var drawnBody = 0
    val textColumns = MutableList(n) { !numeric[it] }
    table.rows.forEachIndexed { r, row ->
        if (isDividerRow(row)) { previousDivider = true; return@forEachIndexed }
        val typing = table.live && r == table.rows.lastIndex
        val numbers = List(n) { c -> numeric[c] && (isQuantity(row[c]) || isBlankCell(row[c])) }
        for (c in 0 until n) if (numeric[c] && !numbers[c]) textColumns[c] = true
        val line = if (drawnBody == 0 || previousDivider) look.rule else look.ruleSoft
        val parts = ArrayList<String>()
        row.forEachIndexed { c, cell ->
            val value = plainText(cell)
            if (value.isEmpty()) return@forEachIndexed
            parts += if (c == 0 || names[c].isEmpty()) value else ReplyWords.cell(names[c], value)
        }
        rows += DrawnRow(r, row.map { replyInline(cellMarkdown(it, typing), look, calls) }, numbers, line,
            parts.joinToString(". ").ifEmpty { null })
        previousDivider = false
        drawnBody++
    }
    val aligns = List(n) { c ->
        table.marks.getOrNull(c) ?: if (numeric[c]) ColumnAlign.Right else ColumnAlign.Left
    }
    return TablePlan(rows, n, aligns, textColumns)
}

private class TableScroll {
    var offset by mutableFloatStateOf(0f)
    var max by mutableFloatStateOf(0f)
}

private class WidthGlide {
    var from: List<Int>? = null
    var to: List<Int>? = null
    val progress = Animatable(1f)
    var job: Job? = null

    fun current(p: Float): List<Int> {
        val f = from ?: return to.orEmpty()
        val t = to ?: return f
        if (p >= 1f || f.size != t.size) return t
        return roundRunning(List(t.size) { f[it] + (t[it] - f[it]) * p })
    }

    /** The widths to draw now, starting a glide when the target changed. */
    fun step(target: List<Int>, still: Boolean, scope: CoroutineScope): List<Int> {
        val old = to
        if (old == null || still || old.size != target.size) {
            job?.cancel(); from = target; to = target
            return target
        }
        var p = progress.value
        if (old != target) {
            from = current(p)
            to = target
            p = 0f
            job?.cancel()
            job = scope.launch {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(durationMillis = 500, easing = EaseOut))
            }
        }
        return current(p)
    }
}

private val CellSide = 12.dp
private val CellOuter = 14.dp
private val CellBody = 8.dp
private val CellHead = 9.dp

/** A table: a square box the reply's full width, with its grid inside. */
@Composable
internal fun TableBox(table: ReplyTable, look: ChatLook, calls: ChatCalls, tone: Color, modifier: Modifier = Modifier) {
    val sticky = remember { StickyNumeric() }
    val numeric = sticky.update(table)
    val plan = remember(table, numeric, look, calls) { planTable(table, numeric, look, calls) }
    val scroll = remember { TableScroll() }
    val glide = remember { WidthGlide() }
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scrollable = rememberScrollableState { delta ->
        val signed = if (rtl) -delta else delta
        val next = (scroll.offset - signed).coerceIn(0f, scroll.max)
        val used = scroll.offset - next
        scroll.offset = next
        if (rtl) -used else used
    }
    val copyAction = remember(table.source, calls) {
        listOf(CustomAccessibilityAction(ReplyWords.copyTable) { calls.copy(table.source, ReplyWords.copyTable); true })
    }
    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .background(look.codeFill, RectangleShape)
            .border(1.dp, look.rule, RectangleShape)
            .padding(1.dp)
    ) {
        val n = plan.columns
        val backgrounds = @Composable {
            plan.rows.forEachIndexed { index, row ->
                val header = row.source < 0
                val line = row.topLine
                Box(
                    Modifier
                        .drawBehind {
                            if (header) drawRect(look.headerFill)
                            if (line != null) drawRect(line, Offset.Zero, Size(size.width, 1.dp.toPx()))
                        }
                        .then(
                            if (row.spoken == null) Modifier else Modifier.semantics {
                                contentDescription = row.spoken
                                if (header) heading()
                                collectionItemInfo = CollectionItemInfo(index, 1, 0, n)
                                customActions = copyAction
                            }
                        )
                )
            }
        }
        val cells = @Composable {
            plan.rows.forEach { row ->
                val header = row.source < 0
                for (c in 0 until n) {
                    val number = row.numbers[c]
                    val align = when (plan.aligns[c]) {
                        ColumnAlign.Left -> TextAlign.Start
                        ColumnAlign.Center -> TextAlign.Center
                        ColumnAlign.Right -> TextAlign.End
                    }
                    val color = when {
                        header || c == 0 -> look.ink
                        else -> tone
                    }
                    val style = look.small.copy(
                        color = color,
                        textAlign = align,
                        fontWeight = if (header) FontWeight.Bold else look.small.fontWeight,
                    )
                    val vertical = if (header) CellHead else CellBody
                    Box(
                        Modifier
                            .semantics { hideFromAccessibility() }
                            .padding(
                                start = if (c == 0) CellOuter else CellSide,
                                end = if (c == n - 1) CellOuter else CellSide,
                                top = vertical,
                                bottom = vertical,
                            )
                    ) {
                        BasicText(
                            row.cells[c],
                            Modifier.fillMaxWidth().semantics { hideFromAccessibility() },
                            style = style,
                        )
                    }
                }
            }
        }
        val policy = remember(plan, look.still, scroll, glide, scope) {
            GridPolicy(plan, look.still, scroll, glide, scope)
        }
        Layout(
            contents = listOf(backgrounds, cells),
            modifier = Modifier
                .semantics { collectionInfo = CollectionInfo(plan.rows.size, n) }
                .clipToBounds()
                .scrollable(scrollable, Orientation.Horizontal, enabled = scroll.max > 0f)
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    val max = scroll.max
                    if (max <= 0f) return@drawWithContent
                    val fade = kotlin.math.min(28.dp.toPx(), size.width / 2f)
                    val atStart = scroll.offset <= 0.5f
                    val atEnd = scroll.offset >= max - 0.5f
                    val leftMore = if (rtl) !atEnd else !atStart
                    val rightMore = if (rtl) !atStart else !atEnd
                    if (leftMore) drawRect(
                        Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = fade),
                        Offset.Zero, Size(fade, size.height), blendMode = BlendMode.DstIn,
                    )
                    if (rightMore) drawRect(
                        Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent,
                            startX = size.width - fade, endX = size.width),
                        Offset(size.width - fade, 0f), Size(fade, size.height), blendMode = BlendMode.DstIn,
                    )
                },
            measurePolicy = policy,
        )
    }
}

private class GridPolicy(
    val plan: TablePlan,
    val still: Boolean,
    val scroll: TableScroll,
    val glide: WidthGlide,
    val scope: CoroutineScope,
) : MultiContentMeasurePolicy {

    private fun IntrinsicMeasureScope.target(cells: List<IntrinsicMeasurable>, visible: Int?): ColumnFit {
        val n = plan.columns
        val least = FloatArray(n)
        val most = FloatArray(n)
        plan.rows.forEachIndexed { r, row ->
            for (c in 0 until n) {
                val m = cells[r * n + c]
                val wide = m.maxIntrinsicWidth(Constraints.Infinity).toFloat()
                val narrow = if (row.numbers[c]) wide else m.minIntrinsicWidth(Constraints.Infinity).toFloat()
                least[c] = max(least[c], narrow)
                most[c] = max(most[c], wide)
            }
        }
        val room = visible?.toFloat() ?: most.sum()
        return fitColumns(least.toList(), most.toList(), plan.textColumns, room, density, fontScale)
    }

    override fun MeasureScope.measure(measurables: List<List<Measurable>>, constraints: Constraints): MeasureResult {
        val backgrounds = measurables[0]
        val cells = measurables[1]
        val n = plan.columns
        val visible = if (constraints.hasBoundedWidth) constraints.maxWidth else null
        val fit = target(cells, visible)
        val widths = glide.step(fit.widths, still, scope)
        val total = widths.sum()
        val starts = IntArray(n)
        for (c in 1 until n) starts[c] = starts[c - 1] + widths[c - 1]

        val placed = ArrayList<Placeable>(cells.size)
        val ys = IntArray(cells.size)
        val rowTops = IntArray(plan.rows.size)
        val rowHeights = IntArray(plan.rows.size)
        var y = 0
        plan.rows.forEachIndexed { r, _ ->
            val row = (0 until n).map { c -> cells[r * n + c].measure(Constraints.fixedWidth(widths[c].coerceAtLeast(0))) }
            val baselines = row.map { p -> p[FirstBaseline].let { if (it == androidx.compose.ui.layout.AlignmentLine.Unspecified) 0 else it } }
            val base = baselines.maxOrNull() ?: 0
            var height = 0
            row.forEachIndexed { c, p ->
                val dy = base - baselines[c]
                ys[r * n + c] = y + dy
                height = max(height, dy + p.height)
                placed += p
            }
            rowTops[r] = y
            rowHeights[r] = height
            y += height
        }
        val bgs = backgrounds.mapIndexed { r, m -> m.measure(Constraints.fixed(total, rowHeights[r])) }
        val width = (visible ?: total).coerceIn(constraints.minWidth, constraints.maxWidth)
        val maxScroll = max(0, total - width).toFloat()
        if (scroll.max != maxScroll) scroll.max = maxScroll
        if (scroll.offset > maxScroll) scroll.offset = maxScroll
        val height = y.coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(width, height) {
            val dx = -scroll.offset.roundToInt()
            bgs.forEachIndexed { r, p -> p.placeRelative(dx, rowTops[r]) }
            placed.forEachIndexed { i, p -> p.placeRelative(dx + starts[i % n], ys[i]) }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int): Int =
        target(measurables[1], null).widths.withIndex().sumOf { (c, _) ->
            val n = plan.columns
            plan.rows.indices.maxOfOrNull { r -> measurables[1][r * n + c].minIntrinsicWidth(height) } ?: 0
        }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int): Int =
        target(measurables[1], null).total

    private fun IntrinsicMeasureScope.height(measurables: List<List<IntrinsicMeasurable>>, width: Int): Int {
        val n = plan.columns
        val fit = target(measurables[1], if (width == Constraints.Infinity) null else width)
        return plan.rows.indices.sumOf { r ->
            (0 until n).maxOfOrNull { c -> measurables[1][r * n + c].maxIntrinsicHeight(fit.widths[c]) } ?: 0
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int): Int =
        height(measurables, width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int): Int =
        height(measurables, width)
}

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Attention
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.platform.Haptics
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.console.tag
import com.prudnikweb.hypernova.ui.console.title
import androidx.compose.ui.res.stringResource
import kotlin.math.abs
import kotlin.math.min

/**
 * What Home's attention cards have put away, for as long as the process lives. Each call hands [gone] (and the wall clock,
 * where the rule needs it) to the host's [Attention] rules and keeps their answer.
 */
object AttentionStore {
    var gone: Map<String, Attention.Gone> by mutableStateOf(emptyMap())
        private set

    fun show(id: String, state: String): Attention.Show = Attention.show(gone, id, state, System.currentTimeMillis())

    fun dismiss(id: String, state: String) {
        gone = Attention.dismiss(gone, id, state, System.currentTimeMillis())
    }

    fun undo(id: String) {
        gone = Attention.undo(gone, id)
    }

    fun settle(id: String) {
        gone = Attention.settle(gone, id)
    }

    fun forgetChanged(id: String, state: String) {
        val before = gone
        val after = Attention.forgetChanged(before, id, state)
        if (after !== before) gone = after
    }
}

/** The server a card belongs to, where Home lists several at once; null says nothing. */
val LocalAttentionFrom: ProvidableCompositionLocal<String?> = staticCompositionLocalOf { null }

/** A way on from a card: its words, what a tap does, a glyph before the words, and what a screen reader says (null: the words). */
class AttentionAction(val text: String, val onClick: () -> Unit, val glyph: Glyph? = null, val description: String? = null)

// Sizes of the card (the Console look leaves them to us).
private val AtnBadgeSize = 28.dp
private val AtnGap = 10.dp
private val AtnRowGap = 6.dp
/** The words keep at least this much beside a narrow action… */
private val AtnWordsMin = 160.dp
/** …and at least this share of the room past the badge. */
private const val AtnWordsShare = 0.55f
/** Let go past this share of the width: the card goes. */
private const val AtnSwipeShare = 0.4f
/** A fling this fast toward the end (dp/s), once moved [AtnFlingMove], also sends it. */
private const val AtnFlingSpeed = 1000f
private val AtnFlingMove = 16.dp
/** How far a drag toward the start may move it, and how much of the finger's travel it follows. */
private val AtnBackCap = 24.dp
private const val AtnBackGive = 0.25f
/** The faintest the card gets while dragged out. */
private const val AtnMinAlpha = 0.3f
private const val AtnOutMs = 220

@Composable
fun AttentionCard(
    id: String, state: String, tone: Color, title: String, line: String?,
    modifier: Modifier = Modifier, glyph: Glyph? = null, stamp: String? = null, stampGlyph: Glyph? = Glyph.Timer,
    action: AttentionAction? = null, links: List<AttentionAction> = emptyList(), onClick: (() -> Unit)? = null,
    dismissible: Boolean = true, content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    when (AttentionStore.show(id, state)) {
        Attention.Show.Nothing -> Unit
        Attention.Show.Undo -> KitScreen { AtnUndoRow(id, title, modifier) }
        Attention.Show.Card -> {
            KitScreen {
                AtnSwipeable(id, state, dismissible, modifier) { swipeModifier ->
                    AtnCardBody(tone, title, line, glyph, stamp, stampGlyph, action, links, onClick, content, swipeModifier)
                }
            }
            SideEffect { AttentionStore.forgetChanged(id, state) }
        }
    }
}

/** The links under a card: words in the accent's dim shade, each its own 48dp button, wrapping onto further lines. */
@Composable
fun AttentionLinks(links: List<AttentionAction>, modifier: Modifier = Modifier) {
    val look = kitLook()
    val haptics = rememberHaptics()
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for (link in links) AtnLink(link, look, haptics)
    }
}

@Composable
private fun AtnLink(link: AttentionAction, look: ConsoleLook, haptics: Haptics) {
    val said = link.description
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clickable(role = Role.Button) { haptics.tick(); link.onClick() }
            .then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val words = Modifier.then(if (said != null) Modifier.clearAndSetSemantics { } else Modifier)
        link.glyph?.let {
            Icon(it, size = 14.dp, color = HN.accentDim)
            Spacer(Modifier.width(6.dp))
        }
        HText(link.text, words, style = look.strong, color = HN.accentDim)
    }
}

/** The card's box, with the swipe that puts it away when [dismissible]. */
@Composable
private fun AtnSwipeable(
    id: String,
    state: String,
    dismissible: Boolean,
    modifier: Modifier,
    card: @Composable (Modifier) -> Unit,
) {
    val haptics = rememberHaptics()
    val reduced = LocalMotion.current.reduced
    val latestState by rememberUpdatedState(state)
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    val dismissLabel = stringResource(R.string.attention_dismiss)

    val goOut: suspend () -> Unit = {
        val end = width.toFloat().coerceAtLeast(offset.value)
        if (reduced) offset.snapTo(end) else offset.animateTo(end, tween(AtnOutMs))
        haptics.tick()
        AttentionStore.dismiss(id, latestState)
    }

    val back: suspend () -> Unit = { if (reduced) offset.snapTo(0f) else offset.animateTo(0f, spring()) }

    val swipe = if (!dismissible) Modifier else Modifier.pointerInput(id, reduced) {
        val tracker = VelocityTracker()
        var raw = 0f
        var past = false
        detectHorizontalDragGestures(
            onDragStart = { tracker.resetTracking(); raw = offset.value; past = false },
            onDragEnd = {
                val speed = tracker.calculateVelocity().x / density
                val threshold = size.width * AtnSwipeShare
                val far = offset.value >= threshold
                val flung = speed >= AtnFlingSpeed && offset.value >= AtnFlingMove.toPx()
                scope.launch { if (far || flung) goOut() else back() }
            },
            onDragCancel = { scope.launch { back() } },
            onHorizontalDrag = { change, dx ->
                tracker.addPointerInputChange(change)
                change.consume()
                raw += dx
                val to = if (raw >= 0f) raw else -min(AtnBackCap.toPx(), abs(raw) * AtnBackGive)
                val nowPast = to >= size.width * AtnSwipeShare
                if (nowPast != past) { past = nowPast; haptics.tick() }
                scope.launch { offset.snapTo(to) }
            },
        )
    }

    val a11y = if (!dismissible) Modifier else Modifier.semantics(mergeDescendants = true) {
        customActions = listOf(CustomAccessibilityAction(dismissLabel) { scope.launch { goOut() }; true })
    }

    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width }.then(swipe)) {
        card(
            Modifier
                .graphicsLayer {
                    translationX = offset.value
                    val share = if (width > 0) (offset.value / width).coerceIn(0f, 1f) else 0f
                    alpha = 1f - (1f - AtnMinAlpha) * share
                }
                .then(a11y),
        )
    }
}

@Composable
private fun AtnCardBody(
    tone: Color,
    title: String,
    line: String?,
    glyph: Glyph?,
    stamp: String?,
    stampGlyph: Glyph?,
    action: AttentionAction?,
    links: List<AttentionAction>,
    onClick: (() -> Unit)?,
    content: (@Composable ColumnScope.() -> Unit)?,
    cardModifier: Modifier,
) {
    val look = kitLook()
    val from = LocalAttentionFrom.current
    Card(cardModifier.fillMaxWidth(), onClick = onClick, edge = tone) {
        AtnCardLayout(
            badge = { AtnBadge(glyph, tone) },
            words = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (from != null) HText(from, style = look.tag, color = look.dim)
                    HText(title, style = look.title, color = look.ink)
                    if (line != null) HText(line, style = look.body, color = look.muted)
                    if (stamp != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (stampGlyph != null) {
                                Icon(stampGlyph, size = 12.dp, color = look.dim)
                                Spacer(Modifier.width(6.dp))
                            }
                            HText(stamp, Modifier.weight(1f, fill = false), style = look.body, color = look.dim)
                        }
                    }
                }
            },
            action = action?.let { a -> { AtnActionButton(a) } },
            extra = if (links.isEmpty() && content == null) null else {
                {
                    Column(verticalArrangement = Arrangement.spacedBy(AtnRowGap)) {
                        if (links.isNotEmpty()) AttentionLinks(links)
                        if (content != null) Column(content = content)
                    }
                }
            },
        )
    }
}

@Composable
private fun AtnActionButton(a: AttentionAction) {
    val said = a.description
    Button(
        a.text, a.onClick,
        modifier = if (said != null) Modifier.semantics { contentDescription = said } else Modifier,
        kind = ButtonKind.Main, glyph = a.glyph,
    )
}

@Composable
private fun AtnBadge(glyph: Glyph?, tone: Color) {
    Box(
        Modifier.size(AtnBadgeSize).border(1.dp, tone.copy(alpha = 0.6f)).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        if (glyph != null) Icon(glyph, size = 16.dp, color = tone) else EclipseMark(tone, size = 14.dp)
    }
}

/**
 * The card's inside: the badge at the start, the words beside it, the action at the end beside the words when that leaves
 * the words a comfortable width (at least [AtnWordsMin] and [AtnWordsShare] of the room past the badge), else on its own
 * line under them, at the end; then the links and content, starting where the words start.
 */
@Composable
private fun AtnCardLayout(
    badge: @Composable () -> Unit,
    words: @Composable () -> Unit,
    action: (@Composable () -> Unit)?,
    extra: (@Composable () -> Unit)?,
) {
    Layout(
        contents = listOf(badge, words, action ?: {}, extra ?: {}),
    ) { (badgeM, wordsM, actionM, extraM), constraints ->
        val gap = AtnGap.roundToPx()
        val rowGap = AtnRowGap.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val badgeP = badgeM.firstOrNull()?.measure(loose)
        val start = (badgeP?.width ?: 0) + gap
        val full = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val room = if (full == Constraints.Infinity) Constraints.Infinity else (full - start).coerceAtLeast(0)

        val act = actionM.firstOrNull()
        val actWide = act?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val wordsNeed = if (room == Constraints.Infinity) 0 else maxOf(AtnWordsMin.roundToPx(), (room * AtnWordsShare).toInt())
        val beside = act != null && (room == Constraints.Infinity || actWide + gap <= room - wordsNeed)

        val wordsRoom = when {
            room == Constraints.Infinity -> Constraints.Infinity
            beside -> room - actWide - gap
            else -> room
        }
        val wordsP = wordsM.first().measure(Constraints(maxWidth = wordsRoom))
        val actP = act?.measure(Constraints(maxWidth = if (beside) actWide else room))
        val extraP = extraM.firstOrNull()?.measure(Constraints(maxWidth = room))

        val width = if (full != Constraints.Infinity) full else
            start + maxOf(wordsP.width + if (beside) gap + (actP?.width ?: 0) else 0, actP?.width ?: 0, extraP?.width ?: 0)
        val topRow = maxOf(badgeP?.height ?: 0, wordsP.height, if (beside) actP?.height ?: 0 else 0)
        var y = topRow
        val actY = if (actP != null && !beside) { y += rowGap; y.also { y += actP.height } } else 0
        val extraY = if (extraP != null) { y += rowGap; y.also { y += extraP.height } } else 0
        val height = y.coerceIn(constraints.minHeight, constraints.maxHeight)

        layout(width, height) {
            badgeP?.place(0, 0)
            wordsP.place(start, 0)
            actP?.place(width - actP.width, actY)
            extraP?.place(start, extraY)
        }
    }
}

/** Where a card was swiped away: Hidden, its title, and Undo; it settles by itself [Attention.UNDO_MS] after it first shows. */
@Composable
private fun AtnUndoRow(id: String, title: String, modifier: Modifier) {
    val look = kitLook()
    val at = AttentionStore.gone[id]?.at
    LaunchedEffect(id, at) {
        val since = if (at == null) 0L else System.currentTimeMillis() - at
        delay((Attention.UNDO_MS - since).coerceIn(0L, Attention.UNDO_MS))
        AttentionStore.settle(id)
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(look.panel)
            .border(1.dp, look.line)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(stringResource(R.string.attention_hidden), style = look.tag, color = look.dim)
        Spacer(Modifier.width(AtnGap))
        HText(title, Modifier.weight(1f).padding(vertical = 8.dp), style = look.body, color = look.muted)
        Spacer(Modifier.width(AtnGap))
        Button(stringResource(R.string.attention_undo), { AttentionStore.undo(id) }, kind = ButtonKind.Quiet)
    }
}

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Attention
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.theme.Type
import androidx.compose.ui.res.stringResource

/**
 * The attention cards swiped away, kept for as long as the app's process lives. Each call hands [gone] (and the time, where
 * the rule needs it) to the host's [Attention] rules; [gone] is Compose state, so whatever asked [show] composes again
 * when a card goes or comes back.
 */
object AttentionStore {
    /** The cards put away, by id: what each said, when, and whether its Undo is over. Empty at first. */
    var gone: Map<String, Attention.Gone> by mutableStateOf(emptyMap())
        private set

    /** What to draw in place of the card [id] saying [state] now: the card, its Undo, or nothing. */
    fun show(id: String, state: String): Attention.Show = Attention.show(gone, id, state, System.currentTimeMillis())

    /** Puts the card [id] away while it says [state], leaving its Undo for a while. */
    fun dismiss(id: String, state: String) {
        gone = Attention.dismiss(gone, id, state, System.currentTimeMillis())
    }

    /** Brings the card [id] back. */
    fun undo(id: String) {
        gone = Attention.undo(gone, id)
    }

    /** Ends the card [id]'s Undo: it stays away, with nothing drawn in its place. */
    fun settle(id: String) {
        gone = Attention.settle(gone, id)
    }

    /** Forgets the card [id]'s dismissal once it says something other than [state]; changes nothing otherwise. */
    fun forgetChanged(id: String, state: String) {
        val next = Attention.forgetChanged(gone, id, state)
        if (next !== gone) gone = next
    }
}

/** The computer an attention card is about, shown small above its title where Home lists every server; null: don't say. */
val LocalAttentionFrom: ProvidableCompositionLocal<String?> = staticCompositionLocalOf { null }

/** A way on from an attention card: its [text], what a tap does, an optional [glyph] before it, and what TalkBack says. */
class AttentionAction(val text: String, val onClick: () -> Unit, val glyph: Glyph? = null, val description: String? = null)

/**
 * Something on Home that needs a look (a session waiting, a provider in trouble, a limit, a sign-in ending): the kit's card
 * edged in [tone], a [glyph] badge, [title] and [line], a countdown [stamp], one [action] button, quieter [links] and any
 * [content] it grows. Swiped right (or TalkBack's Dismiss) it goes, leaving an Undo for a few seconds, and stays away
 * until [state] changes; [id] names it. [dismissible] false keeps it in place. A tap on it calls [onClick].
 */
@Composable
fun AttentionCard(
    id: String,
    state: String,
    tone: Color,
    title: String,
    line: String?,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
    stamp: String? = null,
    stampGlyph: Glyph? = Glyph.Timer,
    action: AttentionAction? = null,
    links: List<AttentionAction> = emptyList(),
    onClick: (() -> Unit)? = null,
    dismissible: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    when (AttentionStore.show(id, state)) {
        Attention.Show.Nothing -> Unit
        Attention.Show.Undo -> AttUndoRow(id, title, modifier)
        Attention.Show.Card -> {
            SideEffect { AttentionStore.forgetChanged(id, state) }
            AttShownCard(id, state, tone, title, line, modifier, glyph, stamp, stampGlyph, action, links, onClick, dismissible, content)
        }
    }
}

/**
 * The ways on that aren't a card's one button: [links] as words in the accent, 18dp apart, wrapping. A tap gives a haptic
 * tick and calls the link.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AttentionLinks(links: List<AttentionAction>, modifier: Modifier = Modifier) {
    val view = LocalView.current
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        for (link in links) {
            val source = remember { MutableInteractionSource() }
            val described = link.description
            Row(
                Modifier
                    .heightIn(min = 40.dp)
                    .clickable(interactionSource = source, indication = null, role = Role.Button) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        link.onClick()
                    }
                    .then(if (described != null) Modifier.semantics { contentDescription = described } else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (link.glyph != null) {
                    Icon(link.glyph, size = 12.dp, color = HN.accentDim)
                    Spacer(Modifier.width(6.dp))
                }
                HText(link.text, style = Type.small.copy(fontWeight = FontWeight(600)), color = HN.accentDim, maxLines = 1)
            }
        }
    }
}

/** How far a card must go, as a share of its width, to be dismissed when let go. */
private const val AttFarShare = 0.38f

/** The card itself, with its swipe, while [AttentionStore] says to show it. */
@Composable
private fun AttShownCard(
    id: String,
    state: String,
    tone: Color,
    title: String,
    line: String?,
    modifier: Modifier,
    glyph: Glyph?,
    stamp: String?,
    stampGlyph: Glyph?,
    action: AttentionAction?,
    links: List<AttentionAction>,
    onClick: (() -> Unit)?,
    dismissible: Boolean,
    content: (@Composable ColumnScope.() -> Unit)?,
) {
    val view = LocalView.current
    val reduced = LocalMotion.current.reduced
    val latestState by rememberUpdatedState(state)
    val latestReduced by rememberUpdatedState(reduced)
    val scope = rememberCoroutineScope()
    val offset = remember(id) { Animatable(0f) }
    var width by remember { mutableIntStateOf(1) }
    val dismissWord = stringResource(R.string.attention_dismiss)

    val dismiss: () -> Unit = {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        AttentionStore.dismiss(id, latestState)
    }
    val latestDismiss by rememberUpdatedState(dismiss)

    var cardModifier = modifier
        .fillMaxWidth()
        .onSizeChanged { width = maxOf(1, it.width) }
        .graphicsLayer {
            translationX = offset.value
            alpha = 1f - 0.85f * (offset.value / width).coerceIn(0f, 1f)
        }
    if (dismissible) {
        cardModifier = cardModifier
            .semantics { customActions = listOf(CustomAccessibilityAction(dismissWord) { dismiss(); true }) }
            .pointerInput(id) {
                val tracker = VelocityTracker()
                var crossed = false
                detectHorizontalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        crossed = false
                    },
                    onDragEnd = {
                        val w = width.toFloat()
                        val now = offset.value
                        val far = now > w * AttFarShare || (tracker.calculateVelocity().x > 1400f && now > 24.dp.toPx())
                        scope.launch {
                            if (far) {
                                if (!latestReduced) offset.animateTo(w, tween(Motion.DIALOG))
                                latestDismiss()
                            } else {
                                offset.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 500f))
                            }
                        }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                ) { change, amount ->
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    val w = width.toFloat()
                    val next = offset.value + amount
                    val shown = if (next < 0f) maxOf(next * 0.3f, -16.dp.toPx()) else next
                    val over = shown > w * AttFarShare
                    if (over != crossed) {
                        crossed = over
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { offset.snapTo(shown) }
                }
            }
    }

    KitScreen {
        Card(cardModifier, edge = tone, onClick = onClick) {
            Column {
                AttParts(tone, title, line, glyph, stamp, stampGlyph, action, links)
                if (content != null) {
                    Column(Modifier.padding(start = 44.dp, top = 10.dp)) { content() }
                }
            }
        }
    }
}

/** The card's words, its action and its links, laid out beside or below one another. */
@Composable
private fun AttParts(
    tone: Color,
    title: String,
    line: String?,
    glyph: Glyph?,
    stamp: String?,
    stampGlyph: Glyph?,
    action: AttentionAction?,
    links: List<AttentionAction>,
) {
    val hasAction = action != null
    val hasLinks = links.isNotEmpty()
    Layout(
        content = {
            AttWords(tone, title, line, glyph, stamp, stampGlyph)
            if (action != null) {
                val described = action.description
                val m = if (described != null) Modifier.semantics { contentDescription = described } else Modifier
                Button(action.text, action.onClick, m, kind = ButtonKind.Main, glyph = action.glyph)
            } else {
                Box(Modifier)
            }
            if (hasLinks) AttentionLinks(links) else Box(Modifier)
        },
    ) { measurables, c ->
        val gap = 12.dp.roundToPx()
        val indent = 44.dp.roundToPx()
        val four = 4.dp.roundToPx()
        val eight = 8.dp.roundToPx()
        val w = c.maxWidth
        val free = c.copy(minWidth = 0, minHeight = 0)
        fun fit(maxW: Int) = free.copy(maxWidth = maxOf(0, maxW))

        val actionP = if (hasAction) measurables[1].measure(Constraints(maxWidth = w)) else null
        val beside = actionP == null || actionP.width.toFloat() <= w * 0.42f
        if (beside) {
            val wordsP = measurables[0].measure(fit(if (actionP != null) w - actionP.width - gap else w))
            val emptyP = if (actionP == null) measurables[1].measure(fit(0)) else null
            val linksP = measurables[2].measure(fit(w - indent))
            val top = maxOf(wordsP.height, actionP?.height ?: 0)
            val height = top + if (hasLinks) four + linksP.height else 0
            layout(w, height) {
                wordsP.place(0, 0)
                if (actionP != null) {
                    val y = maxOf(0, (minOf(wordsP.height, 48.dp.roundToPx()) - actionP.height) / 2)
                    actionP.place(w - actionP.width, y)
                }
                emptyP?.place(0, 0)
                if (hasLinks) linksP.place(indent, top + four)
            }
        } else {
            val a = actionP!!
            val wordsP = measurables[0].measure(fit(w))
            val linksP = measurables[2].measure(fit(w - indent))
            val row = wordsP.height + eight
            val shared = hasLinks && linksP.width <= maxOf(0, w - indent - a.width - gap)
            val height = when {
                !hasLinks -> row + a.height
                shared -> row + maxOf(a.height, linksP.height)
                else -> row + a.height + four + linksP.height
            }
            layout(w, height) {
                wordsP.place(0, 0)
                a.place(w - a.width, row)
                if (hasLinks) {
                    if (shared) linksP.place(indent, row + (a.height - linksP.height) / 2)
                    else linksP.place(indent, row + a.height + four)
                }
            }
        }
    }
}

/** The card's badge, then (from the computer, title, line and stamp) its words. */
@Composable
private fun AttWords(tone: Color, title: String, line: String?, glyph: Glyph?, stamp: String?, stampGlyph: Glyph?) {
    val from = LocalAttentionFrom.current
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).frostedGlass(tone, glowX = 16.dp, dense = true),
            contentAlignment = Alignment.Center,
        ) {
            if (glyph != null) Icon(glyph, size = 15.dp, color = tone, stroke = 1.4.dp) else EclipseMark(tone, size = 15.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 1.dp)) {
            if (from != null) {
                HText(from, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
                Spacer(Modifier.height(2.dp))
            }
            HText(title, style = Type.heading, color = HN.ink)
            if (line != null) {
                Spacer(Modifier.height(3.dp))
                HText(line, style = Type.small, color = HN.inkMuted)
            }
            if (stamp != null) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (stampGlyph != null) {
                        Icon(stampGlyph, size = 11.dp, color = HN.inkDim, stroke = 1.1.dp)
                        Spacer(Modifier.width(5.dp))
                    }
                    HText(stamp, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
                }
            }
        }
    }
}

/** What's left where a card was swiped away: Hidden, its title and Undo, until its Undo settles by itself. */
@Composable
private fun AttUndoRow(id: String, title: String, modifier: Modifier) {
    LaunchedEffect(id) {
        delay(Attention.UNDO_MS)
        AttentionStore.settle(id)
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .frostedGlass(null, glowX = 0.dp, dense = true, radius = 16.dp)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(stringResource(R.string.attention_hidden).uppercase(), style = Type.label, color = HN.inkDim, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        HText(title, style = Type.small, color = HN.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Button(stringResource(R.string.attention_undo), { AttentionStore.undo(id) }, kind = ButtonKind.Quiet)
    }
}

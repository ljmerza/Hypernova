// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.console.ConsoleAnswers
import com.prudnikweb.hypernova.ui.console.ConsoleButton
import com.prudnikweb.hypernova.ui.console.ConsoleLine
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import androidx.compose.ui.res.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The colour of a notice's [kind]: the accent when there's nothing for the owner to do (a finished turn, an update, a
 * usage limit, a message waiting to be sent later), danger for an error or a failed server update, amber (the owner is
 * wanted) for every other kind.
 */
fun noticeColor(kind: Notice.Kind): Color = when (kind) {
    Notice.Kind.Finished, Notice.Kind.Update, Notice.Kind.Limit, Notice.Kind.Later -> HN.accent
    Notice.Kind.Error, Notice.Kind.ServerUpdateFailed -> HN.danger
    Notice.Kind.Approval, Notice.Kind.Question, Notice.Kind.Plan, Notice.Kind.Waiting,
    Notice.Kind.Account, Notice.Kind.Power -> HN.amber
}

/** The word a banner's tag shows for a notice's [kind] ("Needs you", "A question", …), in the phone's language. */
@Composable
fun noticeLabel(kind: Notice.Kind): String = stringResource(
    when (kind) {
        Notice.Kind.Approval, Notice.Kind.Power -> R.string.notice_kind_needs_you
        Notice.Kind.Question -> R.string.notice_kind_question
        Notice.Kind.Plan -> R.string.notice_kind_plan
        Notice.Kind.Waiting -> R.string.notice_kind_waiting
        Notice.Kind.Finished -> R.string.notice_kind_finished
        Notice.Kind.Error -> R.string.notice_kind_error
        Notice.Kind.Update -> R.string.update_title
        Notice.Kind.Limit -> R.string.notice_kind_limit
        Notice.Kind.Account -> R.string.notice_kind_account
        Notice.Kind.Later -> R.string.later_notice_label
        Notice.Kind.ServerUpdateFailed -> R.string.su_notice_label
    },
)

/**
 * The banner that drops in along the top of the phone, above every screen, when something happens in a session: shows
 * [notice] (null: none, the last one slides away), calls [onOpen] with it when tapped, and [onDismiss] when it's swiped
 * up or to a side or its × is tapped. One at a time; a notice with another id replaces it. Fills the screen ([modifier]).
 *
 * With an [ask] for the shown notice (its `noticeId` is the notice's `id`), the banner shows the ask's short words in
 * place of the notice's title and text, with buttons to answer it or open it. Allow shows whenever the ask gives it,
 * whether its line is whole or cut.
 */
@Composable
fun NoticeHost(
    notice: Notice?,
    onOpen: (Notice) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    ask: NoticeAsk? = null,
) {
    val last = remember { arrayOfNulls<Notice>(1) }
    val lastAsk = remember { arrayOfNulls<NoticeAsk>(1) }
    if (notice != null) {
        last[0] = notice
        lastAsk[0] = ask
    }
    val shown = notice ?: last[0]
    // While leaving, the banner keeps the ask it had, like its notice.
    val shownAsk = (if (notice != null) ask else lastAsk[0])?.takeIf { shown != null && it.noticeId == shown.id }

    // Answers run here, not in the banner's box, so they carry on when the banner leaves. Notice id → Allow (true) or
    // Deny (false) being sent.
    val answerScope = rememberCoroutineScope()
    val answering = remember { mutableStateMapOf<String, Boolean>() }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = notice != null,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = NoticeDrop)
                .screenSides(),
            enter = fadeIn(tween(Motion.DIALOG)) +
                slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { -it },
            exit = fadeOut(tween(Motion.DIALOG)) + slideOutVertically(tween(Motion.DIALOG)) { -it / 2 },
        ) {
            if (shown != null) {
                key(shown.id) {
                    NoticeCard(shown, onOpen, onDismiss, shownAsk, answering[shown.id]) { allow ->
                        if (shownAsk != null) answer(shownAsk, allow, answering, answerScope)
                    }
                }
            }
        }
    }
}

/**
 * Sends [ask]'s Allow ([allow]) or Deny in [scope], marking its notice as answering meanwhile. Not through (false, or
 * the call threw): the mark goes and the buttons come back. Through: the mark stays; the root puts the banner away.
 */
private fun answer(ask: NoticeAsk, allow: Boolean, answering: MutableMap<String, Boolean>, scope: CoroutineScope) {
    val id = ask.noticeId
    if (id in answering) return
    val call = (if (allow) ask.allow else ask.deny) ?: return
    answering[id] = allow
    scope.launch {
        val through = try {
            call()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            false
        }
        if (!through && answering[id] == allow) answering.remove(id)
    }
}

/** The room between the status bar and the banner. */
private val NoticeDrop = 8.dp

/** Dragged up more than this (about a finger's width) and let go: put away. */
private val NoticeFlingUp = 15.dp

/** Dragged sideways more than this share of its width and let go: put away. */
private const val NoticeFlingSide = 0.3f

/** How faint the banner gets at a full width's distance sideways. */
private const val NoticeFaintest = 0.4f

/** The room between the answer buttons, and above them. */
private val NoticeAnswerGap = 8.dp

/** How much wider Open is than Deny beside it. */
private const val NoticeOpenShare = 1.6f

@Composable
private fun NoticeCard(
    notice: Notice,
    onOpen: (Notice) -> Unit,
    onDismiss: () -> Unit,
    ask: NoticeAsk?,
    answering: Boolean?,
    onAnswer: (allow: Boolean) -> Unit,
) {
    val look = kitLook()
    val tone = noticeColor(notice.kind)
    val word = noticeLabel(notice.kind)
    val dismissWord = stringResource(R.string.notice_dismiss)
    val upPx = with(LocalDensity.current) { NoticeFlingUp.toPx() }

    var drag by remember { mutableStateOf(Offset.Zero) }
    var widthPx by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val springBack = remember { arrayOfNulls<Job>(1) }
    val latestDismiss by rememberUpdatedState(onDismiss)

    fun settle() {
        springBack[0]?.cancel()
        springBack[0] = scope.launch {
            animate(
                Offset.VectorConverter, drag, Offset.Zero,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            ) { value, _ -> drag = value }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            // The drag is tracked here, on an element that stays put; the offset comes after it.
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { springBack[0]?.cancel() },
                    onDragEnd = {
                        val away = -drag.y > upPx || abs(drag.x) > NoticeFlingSide * widthPx
                        if (away) latestDismiss() else settle()
                    },
                    onDragCancel = { settle() },
                    onDrag = { change, amount ->
                        change.consume()
                        drag = Offset(drag.x + amount.x, (drag.y + amount.y).coerceAtMost(0f))
                    },
                )
            }
            .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
            .graphicsLayer {
                val share = if (widthPx > 0) (abs(drag.x) / widthPx).coerceIn(0f, 1f) else 0f
                alpha = 1f - (1f - NoticeFaintest) * share
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = { onOpen(notice) },
            )
            .then(if (ask != null) Modifier.semantics { contentDescription = ask.said } else Modifier)
            .background(look.panel.compositeOver(HN.bg))
            .border(1.dp, tone.copy(alpha = 0.5f)),
    ) {
        if (ask != null) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()) {
                    NoticeAskWords(ask, tone, look, Modifier.weight(1f).padding(start = 14.dp, top = 12.dp))
                    NoticeCross(dismissWord, look, onDismiss)
                }
                NoticeAnswers(
                    ask, answering, look,
                    onOpen = { onOpen(notice) }, onAnswer = onAnswer,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = NoticeAnswerGap, bottom = 12.dp),
                )
            }
            return@Box
        }
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).padding(start = 14.dp, top = 12.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Tag(word, tone = tone, filled = true)
                    if (notice.kind != Notice.Kind.Update) {
                        Spacer(Modifier.width(8.dp))
                        HText(
                            notice.title, Modifier.weight(1f, fill = false), style = look.body, color = look.dim,
                            maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                HText(
                    notice.text, style = look.body, color = look.ink,
                    maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip,
                )
            }
            NoticeCross(dismissWord, look, onDismiss)
        }
    }
}

/** The × at the banner's end: its own 48dp square button, which calls [onDismiss]. */
@Composable
private fun NoticeCross(dismissWord: String, look: ConsoleLook, onDismiss: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .semantics { contentDescription = dismissWord }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = dismissWord,
                role = Role.Button,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Glyph.Cross, color = look.dim)
    }
}

/**
 * An ask's words: the "Needs you" tag in the kind's [tone] with the ask's head beside it, then its line (whole, or held
 * to two lines). A screen reader hears none of it: the banner says the ask's `said` instead.
 */
@Composable
private fun NoticeAskWords(ask: NoticeAsk, tone: Color, look: ConsoleLook, modifier: Modifier) {
    Column(modifier.clearAndSetSemantics {}) {
        Row(verticalAlignment = Alignment.Top) {
            Tag(stringResource(R.string.notice_kind_needs_you), tone = tone, filled = true)
            if (ask.head.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                HText(
                    ask.head, Modifier.weight(1f, fill = false), style = look.body, color = look.dim,
                    maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        if (ask.whole) {
            HText(ask.line, style = look.body, color = look.ink, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
        } else {
            ConsoleLine(ask.line, look, tone = look.ink, maxLines = 2)
        }
    }
}

/**
 * The ask's buttons: Deny and Allow, else Allow alone, else Deny and Open, else Open; `whole` has no say. While an
 * answer is being sent ([answering]: true Allow, false Deny) they give way to one line saying so.
 */
@Composable
private fun NoticeAnswers(
    ask: NoticeAsk,
    answering: Boolean?,
    look: ConsoleLook,
    onOpen: () -> Unit,
    onAnswer: (allow: Boolean) -> Unit,
    modifier: Modifier,
) {
    if (answering != null) {
        Box(
            modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
            },
            contentAlignment = Alignment.CenterEnd,
        ) {
            HText(
                stringResource(if (answering) R.string.widget_allowing else R.string.widget_denying),
                style = look.strong, color = if (answering) look.live else look.dim,
                maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip,
            )
        }
        return
    }
    val canAllow = ask.allow != null
    val canDeny = ask.deny != null
    val denyWord = stringResource(R.string.deny)
    val allowWord = stringResource(R.string.allow)
    val openWord = stringResource(R.string.notif_open)
    when {
        canAllow && canDeny -> ConsoleAnswers(
            denyWord, allowWord, onDeny = { onAnswer(false) }, onAllow = { onAnswer(true) }, look = look,
            modifier = modifier.fillMaxWidth(),
        )
        canAllow -> ConsoleButton(
            allowWord, { onAnswer(true) }, look.live, look, modifier.fillMaxWidth(), filled = true,
        )
        canDeny -> Row(modifier.fillMaxWidth()) {
            ConsoleButton(denyWord, { onAnswer(false) }, look.stop, look, Modifier.weight(1f))
            Spacer(Modifier.width(NoticeAnswerGap))
            ConsoleButton(openWord, onOpen, look.ink, look, Modifier.weight(NoticeOpenShare))
        }
        else -> ConsoleButton(openWord, onOpen, look.ink, look, modifier.fillMaxWidth())
    }
}

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.console.ConsoleAnswers
import com.prudnikweb.hypernova.ui.console.ConsoleButton
import com.prudnikweb.hypernova.ui.console.ConsoleLine
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.console.body
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.ui.console.strong
import kotlin.math.abs

/** The colour a notice's kind is drawn in: nothing to do, something failed, or the owner is wanted. */
fun noticeColor(kind: Notice.Kind): Color = when (kind) {
    Notice.Kind.Finished, Notice.Kind.Update, Notice.Kind.Limit, Notice.Kind.Later -> HN.accent
    Notice.Kind.Error, Notice.Kind.ServerUpdateFailed -> HN.danger
    Notice.Kind.Approval, Notice.Kind.Question, Notice.Kind.Plan, Notice.Kind.Waiting, Notice.Kind.Account, Notice.Kind.Power -> HN.amber
}

/** The word a notice's tag shows. */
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

/** An answer on its way (or taken) for a notice. */
private enum class NbAnswering { Allowing, Denying }

/** The notice (and the ask it had) the banner draws: the latest one, kept while it leaves. */
private class NbShown {
    var notice: Notice? = null
    var ask: NoticeAsk? = null
}

/** Room between the status bar and the banner. */
private val NbTopRoom = 8.dp
/** Dragged up this far and let go: put away (about a finger's width). */
private val NbUpFar = 48.dp
/** Dragged sideways this share of the width and let go: put away. */
private const val NbSideShare = 0.35f
/** The faintest the banner gets while dragged sideways. */
private const val NbMinAlpha = 0.25f

@Composable
fun NoticeHost(
    notice: Notice?, onOpen: (Notice) -> Unit, onDismiss: () -> Unit,
    modifier: Modifier = Modifier, ask: NoticeAsk? = null,
) {
    // Answers run here, not in the banner, so one carries on when the banner leaves.
    val answers = rememberCoroutineScope()
    val answering = remember { mutableStateMapOf<String, NbAnswering>() }
    val shown = remember { NbShown() }
    if (notice != null) {
        shown.notice = notice
        shown.ask = ask?.takeIf { it.noticeId == notice.id }
    }
    val n = shown.notice
    val a = shown.ask
    val reduced = LocalMotion.current.reduced
    val enter: EnterTransition = fadeIn(tween(Motion.DIALOG)) +
        if (reduced) EnterTransition.None else slideInVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { -it }
    val exit: ExitTransition = fadeOut(tween(Motion.DIALOG)) +
        if (reduced) ExitTransition.None else slideOutVertically(tween(Motion.REVEAL, easing = Motion.Expo)) { -it / 2 }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = notice != null,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = NbTopRoom)
                .screenSides()
                .fillMaxWidth(),
            enter = enter,
            exit = exit,
        ) {
            if (n != null) {
                key(n.id) {
                    NbBanner(n, a, onOpen, onDismiss, answering[n.id]) { allow, call ->
                        nbAnswer(answers, answering, n.id, allow, call)
                    }
                }
            }
        }
    }
}

/** Sends an answer for [id] unless one is already on its way; true keeps the line, false or a throw brings the buttons back. */
private fun nbAnswer(
    scope: CoroutineScope,
    answering: MutableMap<String, NbAnswering>,
    id: String,
    allow: Boolean,
    call: suspend () -> Boolean,
) {
    if (answering.containsKey(id)) return
    answering[id] = if (allow) NbAnswering.Allowing else NbAnswering.Denying
    scope.launch {
        val took = try {
            call()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!took) answering.remove(id)
    }
}

@Composable
private fun NbBanner(
    notice: Notice,
    ask: NoticeAsk?,
    onOpen: (Notice) -> Unit,
    onDismiss: () -> Unit,
    answering: NbAnswering?,
    answer: (allow: Boolean, call: suspend () -> Boolean) -> Unit,
) {
    KitScreen {
        val look = kitLook()
        val tone = noticeColor(notice.kind)
        val scope = rememberCoroutineScope()
        val drag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
        val latestDismiss by rememberUpdatedState(onDismiss)
        val reduced = LocalMotion.current.reduced
        val said = ask?.said
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationX = drag.value.x
                    translationY = drag.value.y
                    val share = if (size.width > 0f) (abs(drag.value.x) / size.width).coerceIn(0f, 1f) else 0f
                    alpha = 1f - (1f - NbMinAlpha) * share
                }
                .pointerInput(reduced) {
                    var at = Offset.Zero
                    detectDragGestures(
                        onDragStart = { at = drag.value },
                        onDragEnd = {
                            val gone = -drag.value.y >= NbUpFar.toPx() || abs(drag.value.x) >= size.width * NbSideShare
                            if (gone) latestDismiss() else scope.launch { if (reduced) drag.snapTo(Offset.Zero) else drag.animateTo(Offset.Zero, spring()) }
                        },
                        onDragCancel = { scope.launch { if (reduced) drag.snapTo(Offset.Zero) else drag.animateTo(Offset.Zero, spring()) } },
                        onDrag = { change, by ->
                            change.consume()
                            at += by
                            val to = Offset(at.x, at.y.coerceAtMost(0f))
                            scope.launch { drag.snapTo(to) }
                        },
                    )
                }
                .background(HN.bg)
                .background(look.panel)
                .border(1.dp, tone.copy(alpha = 0.5f))
                .clickable { onOpen(notice) }
                .then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier),
        ) {
            Column(Modifier.padding(bottom = if (ask != null) 12.dp else 0.dp)) {
                Row {
                    Box(Modifier.weight(1f).padding(start = 12.dp, top = 10.dp, bottom = 10.dp)) {
                        if (ask == null) NbPlain(notice, tone, look) else NbAskWords(ask, tone, look)
                    }
                    NbCross(onDismiss, look)
                }
                // The buttons take the banner's whole width, under the words and the ×.
                if (ask != null) {
                    Box(Modifier.padding(horizontal = 12.dp)) { NbAskButtons(notice, ask, look, onOpen, answering, answer) }
                }
            }
        }
    }
}

@Composable
private fun NbPlain(notice: Notice, tone: Color, look: ConsoleLook) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Tag(noticeLabel(notice.kind), tone = tone, filled = true)
            if (notice.kind != Notice.Kind.Update) {
                Spacer(Modifier.width(8.dp))
                HText(notice.title, Modifier.weight(1f), style = look.body, color = look.dim)
            }
        }
        HText(notice.text, style = look.body, color = look.ink)
    }
}

@Composable
private fun NbAskWords(ask: NoticeAsk, tone: Color, look: ConsoleLook) {
    // The banner says ask.said; these add nothing of their own.
    Column(Modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Tag(stringResource(R.string.notice_kind_needs_you), tone = tone, filled = true)
            if (ask.head.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                HText(ask.head, Modifier.weight(1f), style = look.body, color = look.dim)
            }
        }
        if (ask.whole) HText(ask.line, style = look.body, color = look.ink)
        else ConsoleLine(ask.line, look, tone = look.ink, maxLines = 2)
    }
}

@Composable
private fun NbAskButtons(
    notice: Notice,
    ask: NoticeAsk,
    look: ConsoleLook,
    onOpen: (Notice) -> Unit,
    answering: NbAnswering?,
    answer: (allow: Boolean, call: suspend () -> Boolean) -> Unit,
) {
    if (answering != null) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (answering == NbAnswering.Allowing) HText(stringResource(R.string.widget_allowing), style = look.strong, color = look.live)
            else HText(stringResource(R.string.widget_denying), style = look.strong, color = look.dim)
        }
        return
    }
    val allow = ask.allow
    val deny = ask.deny
    val open = { onOpen(notice) }
    val row = Modifier.fillMaxWidth()
    when {
        allow != null && deny != null -> ConsoleAnswers(
            stringResource(R.string.deny), stringResource(R.string.allow),
            onDeny = { answer(false, deny) }, onAllow = { answer(true, allow) }, look = look, modifier = row,
        )
        allow != null -> ConsoleButton(
            stringResource(R.string.allow), { answer(true, allow) }, look.live, look, row.heightIn(min = 48.dp), filled = true,
        )
        deny != null -> Row(row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConsoleButton(stringResource(R.string.deny), { answer(false, deny) }, look.stop, look, Modifier.weight(1f).heightIn(min = 48.dp))
            ConsoleButton(stringResource(R.string.notif_open), open, look.ink, look, Modifier.weight(1.6f).heightIn(min = 48.dp))
        }
        else -> ConsoleButton(stringResource(R.string.notif_open), open, look.ink, look, row.heightIn(min = 48.dp))
    }
}

@Composable
private fun NbCross(onDismiss: () -> Unit, look: ConsoleLook) {
    val label = stringResource(R.string.notice_dismiss)
    Box(
        Modifier
            .size(48.dp)
            .semantics { contentDescription = label }
            .clickable(onClickLabel = label, role = Role.Button, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Glyph.Cross, size = 14.dp, color = look.dim)
    }
}

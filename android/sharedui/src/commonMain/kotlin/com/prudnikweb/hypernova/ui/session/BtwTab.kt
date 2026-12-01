package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Aside
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalVoiceTyping
import com.prudnikweb.hypernova.ui.VoiceTypingBox
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.EmptyState
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.restyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How often an answer being read on the Mac is asked for while the tab is open. */
internal const val ASIDE_POLL_MS = 1200L

/** The lines an older answer shows folded. */
internal const val ASIDE_FOLD_LINES = 4

/**
 * The session sheet's BTW tab (owner, 2026-11-12, option 1): Claude Code's side question,
 * moved out of the Commands tab. Every side question this phone has for the session ([Asides.of], from here or the prompt
 * box), oldest first and the newest at the foot just over the box, each with its answer or how it stands. The newest shows
 * whole; an older one's answer is folded to its first lines, opened whole and folded again with a tap. Then the box: what's
 * typed is kept per session in [Asides.draft], so closing the sheet to answer an approval in the chat loses nothing, and it
 * clears once the question is asked. The microphone is the system's ([LocalVoiceTyping]): the phone's, none on the desktop.
 * The card over the prompt box and the chat's "/btw" line are unchanged.
 */
@Composable
internal fun ColumnScope.BtwTab(hub: Station, s: Chat, onDismiss: () -> Unit, box: BtwBox) {
    val opener = LocalLauncher.current
    val reach = asideReach(s)
    val entries = Asides.of(s.ref)
    val last = entries.lastOrNull()?.aside
    if (reach) {
        LaunchedEffect(s.ref) { hub.aside(s.ref).onSuccess { a -> Asides.heard(s.ref, a) } }
        // Asked for again while the Mac is still reading the answer off the terminal.
        LaunchedEffect(s.ref, last?.id, last?.asking) {
            while (Asides.last(s.ref)?.asking == true) {
                delay(ASIDE_POLL_MS)
                hub.aside(s.ref).onSuccess { a -> Asides.heard(s.ref, a) }
            }
        }
    }

    // ─── The questions asked, the newest at the foot ───
    // Opened at the foot; a new question, or an answer coming in, scrolls there again.
    val scroll = rememberScrollState(Int.MAX_VALUE)
    LaunchedEffect(entries.size, last?.id, last?.state) {
        withFrameNanos { }
        scroll.scrollTo(scroll.maxValue)
    }
    // The older answers opened whole, while the tab is open.
    val opened = remember(s.ref) { mutableStateListOf<String>() }
    val terminal = terminalReach(s)
    // A gap under the tab row, so the questions scrolled under its edge don't touch it.
    Spacer(Modifier.height(10.dp))
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val floor = if (constraints.hasBoundedHeight) maxHeight else 0.dp
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min = floor),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
        ) {
            Spacer(Modifier.height(8.dp))
            if (entries.isEmpty() && reach) EmptyState(stringResource(Str.aside_empty), body = stringResource(Str.aside_intro))
            entries.forEachIndexed { i, e ->
                val id = e.aside.id
                key(id) {
                    AsideEntry(
                        e.aside, whole = i == entries.lastIndex, open = id in opened,
                        onOpen = { on -> if (on) opened += id else opened -= id },
                        terminal = terminal, onTerminal = { onDismiss(); opener.tty(s.ref) },
                    )
                }
            }
        }
    }

    // ─── Why the last one wasn't asked: the server's words, with the terminal a tap away ───
    val refused = box.refused
    if (reach && refused != null) {
        Spacer(Modifier.height(10.dp))
        Refusal(refused, terminal) { onDismiss(); opener.tty(s.ref) }
    }

    // ─── The box ───
    Spacer(Modifier.height(10.dp))
    if (!reach) {
        Prose(stringResource(Str.aside_unreachable), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp))
        return
    }
    val draft = Asides.draft(s.ref)
    val voice = box.voice
    voice?.Note()
    val said = stringResource(Str.aside_seam)
    val placeholder = stringResource(Str.aside_placeholder)
    val field: @Composable (Modifier) -> Unit = { m ->
        MultiLineInput(
            draft, { Asides.draft(s.ref, it) }, m,
            placeholder = placeholder, said = said,
            minLines = 2, maxLines = 5,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            onSend = box::ask, canSend = box.canAsk,
        )
    }
    if (voice != null) voice.Over(field) else field(Modifier)
}

/**
 * What the BTW tab's box shares with its microphone and Ask, which sit in the sheet's Close row (owner, 2026-11-15: "make them
 * in line with the close button"): the voice parts for the box, whether a question is being sent, and the asking itself. The
 * sheet makes it while the tab is open ([rememberBtwBox]) and hands it to both [BtwTab] and [BtwActions].
 */
@Stable
internal class BtwBox(private val sessionId: String, val voice: VoiceTypingBox?, private val send: (BtwBox, String) -> Unit) {
    /** A question is on its way to the Mac. */
    var sending by mutableStateOf(false)

    /** Why the last question wasn't asked (the server's words, such as the question showing in the terminal); null once one goes. */
    var refused by mutableStateOf<String?>(null)

    private val busy: Boolean get() = sending || Asides.last(sessionId)?.asking == true

    /** Something is typed and nothing is being asked. */
    val canAsk: Boolean get() = Asides.draft(sessionId).isNotBlank() && !busy

    /** Asks what's typed; nothing when the box is empty or a question is still out. */
    fun ask() {
        val q = Asides.draft(sessionId).trim()
        if (q.isEmpty() || busy) return
        send(this, q)
    }
}

/** The BTW tab's shared parts for session [s], kept while the tab is open. */
@Composable
internal fun rememberBtwBox(hub: Station, s: Chat): BtwBox {
    val fallback by rememberUpdatedState(stringResource(Str.aside_err_ask))
    val appScope = LocalLifeScope.current
    val voice = LocalVoiceTyping.current?.rememberBox(hub, { Asides.draft(s.ref) }, { Asides.draft(s.ref, it) })
    return remember(s.ref, voice) {
        BtwBox(s.ref, voice) { box, q ->
            box.sending = true
            box.refused = null
            appScope.launch {
                try {
                    hub.askAside(s.ref, q)
                        .onSuccess { Asides.note(s.ref, it); Asides.asked(s.ref, q) }
                        // Kept over the box rather than a toast: it says what's in the way and opens the terminal at it.
                        .onFailure { box.refused = it.message?.takeIf { m -> m.isNotBlank() } ?: fallback }
                } finally {
                    box.sending = false
                }
            }
        }
    }
}

/**
 * The BTW tab's microphone (where the system has one) and its Ask, for the start of the sheet's Close row; nothing while the
 * session can't be asked ([asideReach]), as the tab then has no box.
 */
@Composable
internal fun RowScope.BtwActions(s: Chat, box: BtwBox) {
    if (!asideReach(s)) return
    box.voice?.Key()
    Spacer(Modifier.weight(1f))
    Button(stringResource(Str.aside_ask), box::ask, kind = ButtonKind.Main, enabled = box.canAsk, glyph = Mark.Deliver)
}

/**
 * One side question: the question as Claude Code's command, then its answer (selectable) or how it stands, with Open the
 * terminal where the answer is there and not here. [whole]: the newest, never folded; else a long answer shows its first
 * [ASIDE_FOLD_LINES] lines until [open] ([onOpen] opens and folds it). Nothing is cut with an ellipsis.
 */
@Composable
private fun AsideEntry(a: Aside, whole: Boolean, open: Boolean, onOpen: (Boolean) -> Unit, terminal: Boolean, onTerminal: () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        val said = stringResource(Str.aside_question_said, a.question)
        Prose(
            stringResource(Str.aside_question, a.question), style = Lettering.codeSmall, color = Hue.textMuted,
            modifier = Modifier.semantics { contentDescription = said },
        )
        when (a.state) {
            Aside.ASKING -> BusyLine(stringResource(Str.aside_asking))
            Aside.ANSWERED -> {
                // Whether it runs past the fold: then it has the tap that opens it.
                var long by remember(a.id) { mutableStateOf(false) }
                AnswerText(a.answer.orEmpty(), folded = !whole && !open, onLong = { long = true })
                if (!whole && long) {
                    Button(
                        stringResource(if (open) Str.aside_fold else Str.aside_unfold), { onOpen(!open) },
                        kind = ButtonKind.Quiet,
                    )
                }
                if (a.clipped) Prose(stringResource(Str.aside_clipped), style = Lettering.fine, color = Hue.textDim)
            }
            Aside.FAILED -> Prose(stringResource(Str.aside_failed, a.error.orEmpty()), style = Lettering.fine, color = Hue.caution)
            else -> Prose(stringResource(Str.aside_unseen), style = Lettering.fine, color = Hue.textDim)
        }
        val more = a.state == Aside.UNSEEN || (a.state == Aside.ANSWERED && a.clipped)
        if (more && terminal) Button(stringResource(Str.open_terminal), onTerminal, glyph = Mark.Tty)
    }
}

/**
 * A question that wasn't asked: [Str.aside_not_asked] over the server's [why] (it names a question or menu showing in the
 * terminal, as read there), with Open the terminal where there is one ([terminal]).
 */
@Composable
private fun Refusal(why: String, terminal: Boolean, onTerminal: () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        Prose(stringResource(Str.aside_not_asked), style = Lettering.codeSmall, color = Hue.caution)
        Prose(why, style = Lettering.fine, color = Hue.text)
        if (terminal) Button(stringResource(Str.open_terminal), onTerminal, glyph = Mark.Tty)
    }
}

/**
 * An answer, selectable, in the look's body words: whole, or [folded] to its first [ASIDE_FOLD_LINES] lines, cut at a line's
 * foot and never with an ellipsis ([HText] in the Console look shows every line, so this draws its own). [onLong]: it runs
 * past the fold.
 */
@Composable
private fun AnswerText(text: String, folded: Boolean, onLong: () -> Unit) {
    val style = (LocalConsole.current?.restyle(Lettering.main) ?: Lettering.main).copy(color = Hue.text)
    SelectionContainer {
        BasicText(
            text, Modifier.fillMaxWidth(), style = style,
            maxLines = if (folded) ASIDE_FOLD_LINES else Int.MAX_VALUE, overflow = TextOverflow.Clip,
            onTextLayout = { if (it.hasVisualOverflow || it.lineCount > ASIDE_FOLD_LINES) onLong() },
        )
    }
}

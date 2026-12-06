package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.reply.ChatCalls
import com.prudnikweb.hypernova.ui.reply.ChatLook
import com.prudnikweb.hypernova.ui.reply.CodeBox
import com.prudnikweb.hypernova.data.ShortcutKind
import com.prudnikweb.hypernova.data.ShortcutCall
import com.prudnikweb.hypernova.ui.platform.DiagramBlock
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.reply.NoteTone
import com.prudnikweb.hypernova.ui.reply.OwnerLine
import com.prudnikweb.hypernova.ui.reply.ReplyBody
import com.prudnikweb.hypernova.data.reply.ReplyDoc
import com.prudnikweb.hypernova.ui.reply.ReplyLine
import com.prudnikweb.hypernova.data.Delivery
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.reply.ToolLine
import com.prudnikweb.hypernova.ui.reply.ToolState
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.platform.longPressCopies
import com.prudnikweb.hypernova.data.reply.readReply
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.platform.wordsNow

// ─── The look ───────────────────────────────────────────────────────────────

/** How far the owner's band reaches past a row's edges; a chat in a pane gives its own. */
val LocalChatSide: ProvidableCompositionLocal<Dp> = staticCompositionLocalOf { Spacing.side }

/** The words' gap above a plain message, a skill or one of the owner's commands ("Console, spaced"). */
private val OWNER_GAP = 10.dp

/** The chat's look ("Console, spaced"), made again only when Reduce Motion, the side or the words' face changes. */
@Composable
fun chatLook(): ChatLook {
    val still = LocalMovement.current.subdued
    val side = LocalChatSide.current
    val words = Faces.words
    return remember(still, side, words) { consoleLook(still, side, words) }
}

private fun consoleLook(still: Boolean, side: Dp, words: FontFamily): ChatLook {
    val wash = Hue.text.copy(alpha = 0.05f)
    return ChatLook(
        ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim,
        accent = Hue.highlight, link = Hue.highlightBright,
        ownerMark = Hue.caution, danger = Hue.alarm,
        rule = Hue.rule, ruleSoft = Hue.ruleSoft,
        ownerBand = wash, headerFill = wash,
        codeFill = Hue.ground950.copy(alpha = 0.6f),
        text = wordsStyle(words, 13.sp, 19.sp),
        small = wordsStyle(words, 12.sp, 17.sp),
        heading = wordsStyle(words, 14.sp, 20.sp),
        code = Lettering.code.copy(fontSize = 12.sp, lineHeight = 17.sp, fontFamily = Faces.code),
        side = side,
        still = still,
    )
}

/** A words style: [Lettering.code] at a size; in the words' own face (without the code face's features) when it differs. */
private fun wordsStyle(words: FontFamily, size: TextUnit, line: TextUnit): TextStyle {
    val sized = Lettering.code.copy(fontSize = size, lineHeight = line)
    return if (words == Faces.code) sized else sized.copy(fontFamily = words, fontFeatureSettings = null)
}

/** What the reply part asks of the app: its one link handler, the clipboard, the system's long press, diagrams. */
@Composable
fun rememberChatCalls(): ChatCalls {
    val links = LocalUriHandler.current
    val copier = rememberCopier()
    val haptics = rememberHaptics()
    val copied = wordsNow().getString(Str.thread_clipped)
    return remember(links, copier, haptics, copied) {
        ChatCalls(
            openLink = { url -> links.openUri(url) },
            openFile = { path -> links.openUri(path) },
            copy = { text, label ->
                copier.copy(label, text)
                haptics.longPress()
                copier.sayCopied(copied)
            },
            longPressCopies = { modifier, key, copy -> modifier.longPressCopies(key, copy) },
            diagram = { source -> DiagramBlock(source) },
        )
    }
}

// ─── The owner's messages ───────────────────────────────────────────────────

/** How one of the owner's messages is drawn and heard. */
private class OwnerShape(
    val text: String,
    val mark: String,
    val lead: String?,
    val command: Boolean,
    val links: Boolean,
    val gap: Boolean,
    /** What a screen reader says (before the status); null: as the reply part says it. */
    val heard: String?,
    /** What it printed is read from its end (a shell's). */
    val tail: Boolean,
)

private fun shapeOf(words: Strings, text: String, run: ShortcutCall?): OwnerShape {
    if (run == null) return OwnerShape(text, ">", null, command = false, links = true, gap = true, heard = null, tail = false)
    val args = run.arguments.trim()
    val slash = "/" + run.plainName
    return when (run.variety) {
        ShortcutKind.Native -> OwnerShape(
            args, ">", slash, command = true, links = false, gap = false,
            heard = words.getString(Str.shortcut_blurb, "$slash $args".trim()), tail = false,
        )
        ShortcutKind.ShellCommand -> OwnerShape(
            run.arguments, "!", null, command = true, links = false, gap = false,
            heard = words.getString(Str.shell_blurb, run.arguments), tail = true,
        )
        ShortcutKind.Ability -> OwnerShape(
            args, ">", slash, command = false, links = true, gap = true,
            heard = if (args.isEmpty()) words.getString(Str.ability_blurb, run.plainName) else words.getString(Str.ability_blurb_args, run.plainName, args),
            tail = false,
        )
        ShortcutKind.WordsSent -> OwnerShape(
            args, ">", slash, command = false, links = true, gap = true,
            heard = if (args.isEmpty()) words.getString(Str.shortcut_blurb, run.plainName) else words.getString(Str.shortcut_blurb_args, run.plainName, args),
            tail = false,
        )
    }
}

/** The status and hint under a message that isn't Claude's yet; nulls for the server's copy. */
private fun waitWords(item: Post.Mine, codex: Boolean): Pair<Str?, Str?> = when {
    item.editing -> Str.waiting_editing_label to Str.waiting_editing_hint
    else -> when (item.delivery) {
        null -> null to null
        Delivery.Delivering -> Str.delivering to null
        Delivery.UpcomingStep -> Str.upcoming_caption to (if (codex) Str.upcoming_cue_respond else Str.upcoming_cue_stage)
        Delivery.UpcomingReply -> Str.upcoming_caption to Str.upcoming_cue_respond
        Delivery.AwaitingComputer -> Str.pending_computer_caption to Str.pending_computer_cue
        Delivery.ChatGone -> Str.pending_vanished_caption to Str.pending_vanished_cue
        Delivery.Held -> Str.held_label to Str.held_hint
    }
}

/** What the owner sent, on the owner's band. */
@Composable
fun MineBubble(
    item: Post.Mine,
    modifier: Modifier = Modifier,
    known: List<Shortcut>? = null,
    files: (@Composable () -> Unit)? = null,
    onStartNew: (() -> Unit)? = null,
    codex: Boolean = false,
) {
    val look = chatLook()
    val calls = rememberChatCalls()
    val run = remember(item.invocation, known) { item.invocation?.checked(known) }
    val words = wordsNow()
    val shape = shapeOf(words, item.content, run)
    val (statusId, hintId) = waitWords(item, codex)
    val status = statusId?.let { words.getString(it) }
    val hint = hintId?.let { words.getString(it) }
    val heard = shape.heard?.let { if (status != null) "$it, $status" else it }
    val startNew = onStartNew?.takeIf { item.delivery == Delivery.ChatGone }
    val printed = item.printout.isNotEmpty()
    val below: (@Composable () -> Unit)? = if (startNew == null && !printed) null else {
        {
            if (startNew != null) {
                Spacer(Modifier.height(8.dp))
                Button(words.getString(Str.pending_begin_fresh), onClick = startNew, glyph = Mark.Add)
            }
            if (printed) Emitted(item.printout, shape.tail)
        }
    }
    OwnerLine(
        text = shape.text,
        look = look,
        calls = calls,
        who = words.getString(Str.user_self),
        modifier = if (shape.gap) Modifier.padding(top = OWNER_GAP).then(modifier) else modifier,
        mark = shape.mark,
        lead = shape.lead,
        links = shape.links,
        command = shape.command,
        pending = item.notSent,
        status = status,
        note = hint,
        spoken = heard,
        selectable = LocalCopyableText.current,
        files = if (item.documents.isNotEmpty()) files else null,
        below = below,
    )
}

// ─── Replies and tool calls ─────────────────────────────────────────────────

/** One of the agent's replies, with preview pills for any development server it mentions. */
@Composable
fun ReplyBubble(item: Post.Reply, modifier: Modifier = Modifier, onPreview: (Int) -> Unit = {}, codex: Boolean = false) {
    val ports = item.servesOn
    ReplyLine(
        text = item.content,
        look = chatLook(),
        calls = rememberChatCalls(),
        who = wordsNow().getString(if (codex) Str.engine_worker_codex else Str.anthropic_agent),
        modifier = modifier,
        streaming = item.stillComing,
        selectable = LocalCopyableText.current,
        below = if (ports.isEmpty()) null else ({ PreviewCapsules(ports, onPreview) }),
    )
}

/** One tool call on one line; a tap opens its path when it has one and [onOpen] is given. */
@Composable
fun CallRow(item: Post.Call, modifier: Modifier = Modifier, onOpen: ((String) -> Unit)? = null, onPreview: (Int) -> Unit = {}) {
    val state = when {
        item.inFlight -> ToolState.Running
        item.broke -> ToolState.Failed
        else -> ToolState.Done
    }
    val words = wordsNow()
    val stateWords = when (state) {
        ToolState.Running -> words.getString(Str.condition_active)
        ToolState.Failed -> words.getString(Str.worker_broke_brief)
        ToolState.Done -> null
    }
    val path = item.location
    val tap: (() -> Unit)? = if (path != null && onOpen != null) ({ onOpen(path) }) else null
    val ports = item.servesOn
    val chart = item.chart
    // Under the line: the chart a chart tool's call drew (Change 2), then any preview pills.
    val below: (@Composable () -> Unit)? = if (chart == null && ports.isEmpty()) null else {
        {
            if (chart != null) ToolChart(chart)
            if (ports.isNotEmpty()) PreviewCapsules(ports, onPreview)
        }
    }
    ToolLine(
        name = item.action,
        detail = item.aim.ifEmpty { null },
        look = chatLook(),
        modifier = modifier,
        state = state,
        stateWords = stateWords,
        onClick = tap,
        note = item.trouble?.ifEmpty { null },
        noteTone = NoteTone.Danger,
        below = below,
    )
}

// ─── A reply's words and code ───────────────────────────────────────────────

/** A reply's words without the reply's mark, in [color]. */
@Composable
fun Markdown(text: String, modifier: Modifier = Modifier, color: Color = Hue.textMuted, streaming: Boolean = false) {
    ReplyBody(text, chatLook(), rememberChatCalls(), modifier, streaming = streaming, tone = color)
}

/** The whole text read ahead; safe off the main thread. */
fun markdownDocument(text: String): ReplyDoc = readReply(text)

/** A code box, [endRoom] kept free at its end for a control over its corner. */
@Composable
fun CodeBlock(text: String, modifier: Modifier = Modifier, endRoom: Dp = 0.dp) {
    CodeBox(text, chatLook(), rememberChatCalls(), modifier, endRoom = endRoom)
}

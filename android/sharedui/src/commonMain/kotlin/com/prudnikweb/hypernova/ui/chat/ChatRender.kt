package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.data.CommandKind
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.SendStatus
import com.prudnikweb.hypernova.data.SlashCommand
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.reply.ReplyDoc
import com.prudnikweb.hypernova.data.reply.readReply
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.Pill
import com.prudnikweb.hypernova.ui.components.PillKind
import com.prudnikweb.hypernova.ui.platform.DiagramBlock
import com.prudnikweb.hypernova.ui.platform.longPressCopies
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.reply.ChatCalls
import com.prudnikweb.hypernova.ui.reply.ChatLook
import com.prudnikweb.hypernova.ui.reply.CodeBox
import com.prudnikweb.hypernova.ui.reply.NoteTone
import com.prudnikweb.hypernova.ui.reply.OwnerLine
import com.prudnikweb.hypernova.ui.reply.ReplyBody
import com.prudnikweb.hypernova.ui.reply.ReplyLine
import com.prudnikweb.hypernova.ui.reply.ToolLine
import com.prudnikweb.hypernova.ui.reply.ToolState
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.ui.theme.Type

/*
 * The chat's messages in the new look, "Console, spaced" (owner, 2026-11-10; docs/DESIGN.md, "The chat"): the owner's
 * messages, Claude's replies and tool rows, drawn by the part in ui.reply and data.reply, which was written in the sealed
 * sandbox from a description and is kept as it came. This file is the app's side of it: the look, what a tap or a copy
 * does, and the app's words.
 */

/**
 * How far the owner's band reaches past a row's edges: the screen's side margin on the phone, where the chat's list keeps
 * it. A system whose list sits in a pane with less room at its sides gives its own.
 */
val LocalChatSide = staticCompositionLocalOf { Spacing.side }

/**
 * The chat's text, sized for the owner's small text (the app's text size scales it as it does everything): the words in the
 * Font setting's face ([Faces.words]: JetBrains Mono with Console, as Type.mono is), code always JetBrains Mono.
 */
private fun chatWords(face: FontFamily, size: Int, line: Int): TextStyle =
    if (face == Faces.code) Type.mono.copy(fontSize = size.sp, lineHeight = line.sp)
    else Type.mono.copy(fontFamily = face, fontFeatureSettings = null, fontSize = size.sp, lineHeight = line.sp)
private val ChatCode: TextStyle = Type.mono.copy(fontSize = 12.sp, lineHeight = 17.sp)

/** The chat's look on the star background, from the app's tokens. */
@Composable
fun chatLook(): ChatLook {
    val still = LocalMotion.current.reduced
    val side = LocalChatSide.current
    val words = Faces.words
    return remember(still, side, words) {
        ChatLook(
            ink = HN.ink,
            muted = HN.inkMuted,
            faint = HN.inkDim,
            accent = HN.accent,
            link = HN.accentBright,
            ownerMark = HN.amber,
            danger = HN.danger,
            rule = HN.line,
            ruleSoft = HN.lineSoft,
            ownerBand = HN.ink.copy(alpha = 0.05f),
            codeFill = HN.bg950.copy(alpha = 0.6f),
            headerFill = HN.ink.copy(alpha = 0.05f),
            text = chatWords(words, 13, 19),
            small = chatWords(words, 12, 17),
            heading = chatWords(words, 14, 20),
            code = ChatCode,
            side = side,
            still = still,
        )
    }
}

/**
 * What a tap or a copy in the chat does: every link goes through the app's one link handler ([LinkHandler], the
 * [LocalUriHandler]), which asks before the web, opens a dev server's preview and a picture's path in the viewer. A copy
 * goes to the clipboard with a tick and "Copied"; a code box's long press is the system's ([longPressCopies]).
 */
@Composable
fun rememberChatCalls(): ChatCalls {
    val uri = LocalUriHandler.current
    val copier = rememberCopier()
    val haptics = rememberHaptics()
    val copied = stringResource(Str.chat_copied)
    return remember(uri, copier, haptics, copied) {
        ChatCalls(
            openLink = { uri.openUri(it) },
            openFile = { uri.openUri(it) },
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

/**
 * What the owner sent: a message, or a command drawn as what it is, on the owner's band after a `>` (a shell line after
 * `!`). A command's name leads it in the accent; what it printed is under the band. [known]: the project's "/" list
 * when this app has it, so a command typed here draws as its kind before the server's copy says. Sets its own top
 * spacing. Not Claude's yet ([Item.User.status]): its status under the words, and when Claude gets it.
 */
@Composable
fun UserMessage(
    item: Item.User,
    modifier: Modifier = Modifier,
    known: List<SlashCommand>? = null,
    files: (@Composable () -> Unit)? = null,
    /** A prompt whose session is gone: starts a new session with it. */
    onStartNew: (() -> Unit)? = null,
    /** A Codex session's: its queue waits for the turn to end (Codex takes nothing mid-turn). */
    codex: Boolean = false,
) {
    val cmd = remember(item.command, known) { item.command?.refined(known) }
    val status = if (item.editing) stringResource(Str.waiting_editing_label) else when (item.status) {
        SendStatus.Sending -> stringResource(Str.sending)
        SendStatus.QueuedStep, SendStatus.QueuedReply -> stringResource(Str.queued_label)
        SendStatus.WaitingMac -> stringResource(Str.waiting_mac_label)
        SendStatus.SessionGone -> stringResource(Str.waiting_gone_label)
        SendStatus.Held -> stringResource(Str.held_label)
        null -> null
    }
    // Claude Code hands a queued prompt to Claude when the step it's on finishes; an SDK session
    // runs one prompt at a time, so there it waits for the whole reply, and so does a Codex
    // session's (its terminal too: the server queues it behind the turn).
    val hint = if (item.editing) stringResource(Str.waiting_editing_hint) else when (item.status) {
        SendStatus.QueuedStep -> stringResource(if (codex) Str.queued_hint_reply else Str.queued_hint_step)
        SendStatus.QueuedReply -> stringResource(Str.queued_hint_reply)
        SendStatus.WaitingMac -> stringResource(Str.waiting_mac_hint)
        SendStatus.SessionGone -> stringResource(Str.waiting_gone_hint)
        SendStatus.Held -> stringResource(Str.held_hint)
        else -> null
    }
    val attached = files?.takeIf { item.files.isNotEmpty() }
    val look = chatLook()
    val calls = rememberChatCalls()
    val you = stringResource(Str.you)
    val selectable = LocalSelectableText.current
    when (cmd?.type) {
        null -> OwnerLine(
            item.text, look, calls, you, modifier.padding(top = 10.dp),
            pending = item.pending, status = status, note = hint, selectable = selectable, files = attached,
            below = if (item.output.isEmpty() && !(item.status == SendStatus.SessionGone && onStartNew != null)) null else {
                {
                    Column {
                        if (item.status == SendStatus.SessionGone && onStartNew != null) {
                            Spacer(Modifier.height(6.dp))
                            Pill(stringResource(Str.waiting_start_new), onStartNew, kind = PillKind.Outline, height = 40.dp, leading = Glyph.Plus)
                        }
                        Outputs(item.output, tail = false)
                    }
                }
            },
        )
        // Claude Code's own command ("/effort ultracode") and a "!" line: one stop for TalkBack saying what it is.
        CommandKind.Local -> OwnerLine(
            cmd.args.trim(), look, calls, you, modifier,
            lead = "/" + cmd.bare, links = false, command = true, pending = item.pending, status = status, note = hint,
            spoken = spoken(stringResource(Str.command_desc, ("/" + cmd.bare + " " + cmd.args).trim()), status),
            selectable = selectable, files = attached,
            below = outputs(item, tail = false),
        )
        CommandKind.Bash -> OwnerLine(
            cmd.args, look, calls, you, modifier,
            mark = "!", links = false, command = true, pending = item.pending, status = status, note = hint,
            spoken = spoken(stringResource(Str.shell_desc, cmd.args), status),
            selectable = selectable, files = attached,
            below = outputs(item, tail = true),
        )
        // A skill or one of the owner's own commands: a prompt, its name first.
        CommandKind.Skill, CommandKind.Prompt -> {
            val skill = cmd.type == CommandKind.Skill
            val args = cmd.args.trim()
            OwnerLine(
                args, look, calls, you, modifier.padding(top = 10.dp),
                lead = "/" + cmd.bare, pending = item.pending, status = status, note = hint,
                spoken = spoken(
                    when {
                        skill && args.isEmpty() -> stringResource(Str.skill_desc, cmd.bare)
                        skill -> stringResource(Str.skill_desc_args, cmd.bare, args)
                        args.isEmpty() -> stringResource(Str.command_desc, cmd.bare)
                        else -> stringResource(Str.command_desc_args, cmd.bare, args)
                    },
                    status,
                ),
                selectable = selectable, files = attached,
                below = outputs(item, tail = false),
            )
        }
    }
}

/** What TalkBack says for a command: what it is, then whether it's still on its way. */
private fun spoken(what: String, status: String?) = if (status != null) "$what, $status" else what

/** What a command printed, under its band; nothing when it printed nothing. */
private fun outputs(item: Item.User, tail: Boolean): (@Composable () -> Unit)? =
    if (item.output.isEmpty()) null else { { Column { Outputs(item.output, tail) } } }

/** A reply from Claude, or from Codex in a Codex session ([codex]; data/Codex.kt), after its dot; a dev server it mentions gets a preview pill. */
@Composable
fun AssistantMessage(item: Item.Assistant, modifier: Modifier = Modifier, onPreview: (Int) -> Unit = {}, codex: Boolean = false) {
    ReplyLine(
        item.text, chatLook(), rememberChatCalls(), stringResource(if (codex) Str.cx_agent_codex else Str.claude), modifier,
        streaming = item.streaming, selectable = LocalSelectableText.current,
        below = if (item.ports.isEmpty()) null else { { PreviewPills(item.ports, onPreview) } },
    )
}

/** A tool call on one line, `● Read(src/parser.ts)`: a tap opens its file where [onOpen] can; its error under it. */
@Composable
fun ToolRow(item: Item.Tool, modifier: Modifier = Modifier, onOpen: ((String) -> Unit)? = null, onPreview: (Int) -> Unit = {}) {
    val path = item.path
    ToolLine(
        item.verb, item.target, chatLook(), modifier,
        state = when {
            item.running -> ToolState.Running
            item.failed -> ToolState.Failed
            else -> ToolState.Done
        },
        stateWords = when {
            item.running -> stringResource(Str.state_working)
            item.failed -> stringResource(Str.agent_failed_short)
            else -> null
        },
        onClick = if (path != null && onOpen != null) { { onOpen(path) } } else null,
        note = item.error, noteTone = NoteTone.Danger,
        below = if (item.ports.isEmpty()) null else { { PreviewPills(item.ports, onPreview) } },
    )
}

/**
 * Markdown as the chat draws a reply, without the reply's dot: for a plan, a message's menu and the places that show a
 * reply's words. [streaming]: the text is still arriving, so a table already shows from its first line.
 */
@Composable
fun Markdown(text: String, modifier: Modifier = Modifier, color: Color = HN.inkMuted, streaming: Boolean = false) {
    ReplyBody(text, chatLook(), rememberChatCalls(), modifier, streaming = streaming, tone = color)
}

/** A whole document's [Markdown], read ahead: it can be long, so off the main thread. */
fun markdownDocument(text: String): ReplyDoc = readReply(text)

/** A code box: copies whole on a long press and as TalkBack's action. [endRoom] leaves room for a control over its corner. */
@Composable
fun CodeBlock(text: String, modifier: Modifier = Modifier, endRoom: Dp = 0.dp) {
    CodeBox(text, chatLook(), rememberChatCalls(), modifier, endRoom = endRoom)
}

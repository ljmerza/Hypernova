package com.prudnikweb.hypernova.widget.rules

import com.prudnikweb.hypernova.R
import java.util.TimeZone

/** Words to show, as resource names and plain text; the views turn them into text. */
sealed interface Say {
    data class Plain(val text: String) : Say

    /** A string resource; an argument that is a [Say] is said first. */
    data class Res(val id: Int, val args: List<Any> = emptyList()) : Say

    data class Plural(val id: Int, val count: Int, val args: List<Any> = emptyList()) : Say

    /** A clock time, read in [form] (see [TimeReading]). */
    data class Clock(val at: Long, val form: TimeReading.Form) : Say

    data class Join(val parts: List<Say>, val separator: String = ". ") : Say
}

/** The colour roles of "Console". */
enum class Tone { Ink, Muted, Quiet, Accent, Amber, Danger, Dark, Line }

/** What a row waits on (the model's kinds). */
enum class AskKind { Tool, Terminal, Question, Plan, Waiting }

// ---- the header ----

data class HeaderLook(
    /** The count's text; null: hidden. */
    val count: String?,
    /** The quiet "Last updated" note; null: none. */
    val note: Say?,
    /** What TalkBack hears for the whole header. */
    val speech: Say,
)

object HeaderRule {
    fun look(count: Int, paired: Boolean, live: Boolean, updatedAt: Long, now: Long, zone: TimeZone): HeaderLook {
        val note = if (paired && !live && updatedAt > 0) {
            Say.Res(R.string.widget_last_updated, listOf(Say.Clock(updatedAt, TimeReading.read(updatedAt, now, zone).form)))
        } else {
            null
        }
        val first = if (count > 0) Say.Plural(R.plurals.widget_a11y_count, count, listOf(count)) else Say.Res(R.string.widget_nothing)
        return HeaderLook(
            count = if (count > 0) count.toString() else null,
            note = note,
            speech = Say.Join(listOfNotNull(first, note)),
        )
    }
}

// ---- the empty list ----

data class EmptyLook(val first: Say, val second: Say?)

object EmptyRule {
    fun look(paired: Boolean, live: Boolean, known: Boolean, offline: List<String>): EmptyLook {
        if (!paired) return EmptyLook(Say.Res(R.string.widget_no_computer), Say.Res(R.string.widget_pair))
        if (!known) return EmptyLook(Say.Res(if (live) R.string.widget_connecting else R.string.widget_app_only), null)
        val names = offline.filter { it.isNotBlank() }
        val second = when {
            names.isNotEmpty() -> Say.Res(R.string.widget_cant_reach, listOf(names.joinToString(", ")))
            !live -> Say.Res(R.string.widget_app_only)
            else -> null
        }
        return EmptyLook(Say.Res(R.string.widget_nothing), second)
    }
}

// ---- a computer's line ----

data class ServerLook(val name: Say, val count: String, val offline: Boolean, val speech: Say)

object ServerRule {
    fun look(name: String, count: Int, offline: Boolean): ServerLook {
        val said = if (name.isBlank()) Say.Res(R.string.widget_computer) else Say.Plain(name)
        val speech = Say.Join(
            listOfNotNull(
                Say.Plural(R.plurals.widget_a11y_server, count, listOf(count, said)),
                if (offline) Say.Res(R.string.widget_offline) else null,
            ),
        )
        return ServerLook(said, count.toString(), offline, speech)
    }
}

// ---- a session's row ----

/** A row's facts as the model has them; [dimmed]: its group is kept or offline. */
data class RowFacts(
    val title: String,
    val project: String,
    val kind: AskKind,
    val tool: String,
    val detail: String,
    /** The command is shown whole (not cut, nothing masked). */
    val whole: Boolean,
    val more: Int,
    val deny: Boolean,
    val allow: Boolean,
    val note: AnswerNote?,
    val dimmed: Boolean,
)

/** The command's box: [prompt] in [promptTone], then [text], at most [maxLines] lines. */
data class CommandLook(val prompt: String, val promptTone: Tone, val text: String, val maxLines: Int)

/** Every part of a session's row: each is set every time the row is built. */
data class RowLook(
    val title: Say,
    val titleTone: Tone,
    /** "+N more"; null: hidden. */
    val more: Say?,
    val tag: Say,
    /** The tag's fill (its word is always the page's darkest colour). */
    val tagFill: Tone,
    val waitsOn: Say,
    val waitsOnTone: Tone,
    /** The project after what it waits on; null: hidden. */
    val project: String?,
    /** The command box; null: hidden. */
    val command: CommandLook?,
    /** The detail as prose ([RowRule.PROSE_LINES] lines at most); null: hidden. */
    val prose: String?,
    /** The note on the left of the buttons; null: empty. */
    val note: Say?,
    val noteTone: Tone,
    val deny: Boolean,
    val allow: Boolean,
    val open: Boolean,
    /** The box's outline: amber while it can be answered, the line colour when dimmed. */
    val boxAnswerable: Boolean,
    val denySpeech: Say,
    val allowSpeech: Say,
    val openSpeech: Say,
    val rowSpeech: Say,
)

object RowRule {
    const val PROSE_LINES = 3
    const val COMMAND_LINES = 2
    const val WHOLE_LINES = Int.MAX_VALUE

    /** A group's rows are drawn dimmed when it is kept or offline. */
    fun dimmed(kept: Boolean, offline: Boolean): Boolean = kept || offline

    fun look(f: RowFacts): RowLook {
        val title = when {
            f.title.isNotBlank() -> Say.Plain(f.title)
            f.project.isNotBlank() -> Say.Plain(f.project)
            else -> Say.Res(R.string.untitled_session)
        }
        val waitsOn = when (f.kind) {
            AskKind.Tool -> if (f.tool.isNotBlank()) Say.Plain(f.tool) else Say.Res(R.string.widget_kind_tool)
            AskKind.Terminal -> if (f.tool.isNotBlank()) Say.Plain(f.tool) else Say.Res(R.string.widget_kind_terminal)
            AskKind.Question -> Say.Res(R.string.widget_question)
            AskKind.Plan -> Say.Res(R.string.widget_plan)
            AskKind.Waiting -> Say.Res(R.string.widget_kind_waiting)
        }
        val askTone = if (f.dimmed) Tone.Quiet else Tone.Amber
        val hasDetail = f.detail.isNotEmpty()
        val commandLike = f.kind == AskKind.Tool || f.kind == AskKind.Terminal
        val command = if (commandLike && hasDetail) {
            CommandLook(
                prompt = if (f.tool.startsWith("Bash", ignoreCase = true)) "$ " else "› ",
                promptTone = askTone,
                text = f.detail,
                maxLines = if (f.whole && f.allow) WHOLE_LINES else COMMAND_LINES,
            )
        } else {
            null
        }
        val (note, noteTone) = when (f.note) {
            AnswerNote.Granting -> Say.Res(R.string.widget_allowing) to Tone.Accent
            AnswerNote.Refusing -> Say.Res(R.string.widget_denying) to Tone.Muted
            AnswerNote.Broke -> Say.Res(R.string.widget_failed) to Tone.Danger
            null -> null to Tone.Muted
        }
        val onItsWay = f.note == AnswerNote.Granting || f.note == AnswerNote.Refusing
        return RowLook(
            title = title,
            titleTone = if (f.dimmed) Tone.Quiet else Tone.Ink,
            more = if (f.more > 0) Say.Plural(R.plurals.widget_more, f.more, listOf(f.more)) else null,
            tag = Say.Res(if (f.kind == AskKind.Waiting) R.string.console_tag_wait else R.string.console_tag_ask),
            tagFill = if (f.dimmed || f.kind == AskKind.Waiting) Tone.Quiet else Tone.Amber,
            waitsOn = waitsOn,
            waitsOnTone = askTone,
            project = if (f.project.isNotBlank() && f.title.isNotBlank()) f.project else null,
            command = command,
            prose = if (!commandLike && hasDetail) f.detail else null,
            note = note,
            noteTone = noteTone,
            deny = f.deny && !onItsWay,
            allow = f.allow && !onItsWay,
            open = !f.allow && !onItsWay,
            boxAnswerable = !f.dimmed,
            denySpeech = Say.Res(R.string.widget_a11y_deny, listOf(f.detail)),
            allowSpeech = Say.Res(R.string.widget_a11y_allow, listOf(f.detail)),
            openSpeech = Say.Res(R.string.widget_a11y_open, listOf(title)),
            rowSpeech = if (hasDetail) {
                Say.Res(R.string.widget_a11y_row, listOf(title, waitsOn, f.detail))
            } else {
                Say.Res(R.string.widget_a11y_row_plain, listOf(title, waitsOn))
            },
        )
    }
}

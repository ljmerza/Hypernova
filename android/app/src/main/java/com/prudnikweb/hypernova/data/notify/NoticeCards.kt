package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Secrets
import com.prudnikweb.hypernova.data.TermMenu
import com.prudnikweb.hypernova.data.TerminalAsk

/** A session's notice (finished, waiting, failed, or anything else to tell), one per session. */
object NoticeCards {
    /** Silenced: the session's last notification goes, so a switched-off kind still takes its place. */
    fun move(gate: Gate, n: Notice, server: String?, label: String?, codex: Boolean): Move = when {
        !gate.canPost -> Move.Skip
        !gate.allows(n.kind) -> Move.Drop(Ids.notice(server, n))
        else -> Move.Show(card(n, server, failed = false, label = label, codex = codex))
    }

    /** An answer from the notice didn't get through: posted whatever the switches say. */
    fun failed(canPost: Boolean, n: Notice, server: String?, label: String?, codex: Boolean): Move =
        if (!canPost) Move.Skip else Move.Show(card(n, server, failed = true, label = label, codex = codex))

    fun title(n: Notice): Say {
        val res = when (n.kind) {
            Notice.Kind.Finished -> R.string.notice_title_finished
            Notice.Kind.Waiting -> R.string.notice_title_waiting
            Notice.Kind.Error -> R.string.notice_title_error
            Notice.Kind.Approval, Notice.Kind.Question, Notice.Kind.Plan, Notice.Kind.Power -> R.string.notice_title_needs_you
            else -> return Say.Text(n.title)
        }
        return Say.Res(res, listOf(Say.Text(n.title)))
    }

    /** The menu a notice shows: only a waiting session's. */
    fun menuOf(n: Notice): TermMenu? = if (n.kind == Notice.Kind.Waiting && n.sessionId != null) n.menu else null

    fun card(n: Notice, server: String?, failed: Boolean, label: String?, codex: Boolean): Card {
        val session = n.sessionId
        val subject = Ids.noticeSubject(server, session ?: n.id)
        val menu = menuOf(n)
        val summary = if (session != null) menu?.let { NeedsYouSummary.of(it, n.title) } else null
        val title = summary?.let { ApprovalCards.title(it) } ?: title(n)
        val short = summary?.let { Say.Text(it.shortLine) }
        val failure = Say.Res(R.string.notif_answer_failed)
        val text = if (failed) failure else short ?: Say.Text(n.text)
        val open = ButtonActs.opening(session, server)
        val tap = when {
            n.kind == Notice.Kind.Update && n.text.isNotEmpty() -> Opening(Door.AppUpdate, null, server)
            n.kind == Notice.Kind.ServerUpdateFailed -> Opening(Door.ServerUpdate, null, server)
            else -> open
        }
        var big: Say = text
        var locked: Locked? = null
        val acts: List<Act>
        if (summary != null && menu != null && session != null) {
            acts = dialogActs(menu, summary, session, server, subject, open)
            big = Say.Lines(listOfNotNull(failure.takeIf { failed }, short))
            locked = Locked(Lane.Sessions, Hue.Ask, title, Say.Res(R.string.notif_unlock_to_see))
        } else if (menu != null && session != null) {
            val buttons = NotifyButtons.forMenu(menu, Wire.MAX_CHARS, Wire.MAX_LINES)
            acts = ButtonActs.of(buttons, session, null, server, subject, open)
            big = Say.Lines(
                listOfNotNull(
                    text.takeIf { failed },
                    asks(menu, buttons).takeIf { it.isNotEmpty() }?.let { Say.Text(it) },
                    ButtonActs.listed(buttons),
                ),
            )
            locked = Locked(Lane.Sessions, Hue.Ask, title, Say.Res(R.string.notif_unlock_to_answer))
        } else if (session != null && (n.kind == Notice.Kind.Finished || n.kind == Notice.Kind.Waiting)) {
            val reply = ButtonActs.reply(session, server, subject, codex)
            acts = if (n.kind == Notice.Kind.Waiting) {
                listOf(reply, Act(Say.Res(R.string.notif_open), Ids.code(Purpose.Button, subject, 0), Fire.Open(open)))
            } else {
                listOf(reply)
            }
        } else {
            acts = emptyList()
        }
        return Card(
            id = Ids.notice(server, n),
            lane = Lane.Sessions,
            hue = if (n.kind == Notice.Kind.Error || n.kind == Notice.Kind.ServerUpdateFailed) Hue.Stop else Hue.Live,
            title = title,
            text = text,
            big = big,
            sub = ButtonActs.sub(label),
            tap = tap,
            tapCode = Ids.code(Purpose.Tap, subject),
            acts = acts,
            locked = locked,
            sort = Sort.Status,
            alertOnce = failed,
            kind = n.kind,
        )
    }

    /**
     * Claude Code's permission dialog [menu] answered from its notification: Deny (its No), then Allow (its Yes) only
     * beside the [summary]'s whole command, else Open in Allow's place. Without the Yes and No that [TerminalAsk]
     * finds, Open alone, as before.
     */
    private fun dialogActs(
        menu: TermMenu,
        summary: NeedsYouSummary,
        session: String,
        server: String?,
        subject: String,
        open: Opening,
    ): List<Act> {
        val ask = TerminalAsk.of(menu)
            ?: return listOf(Act(Say.Res(R.string.notif_open), Ids.code(Purpose.Button, subject, 0), Fire.Open(open)))
        fun press(choice: Int) = ButtonActs.fire(NotifyButtons.Press.Menu(menu.id, choice, menu.shownAt), session, null, server, open)
        val deny = Act(Say.Res(R.string.deny), Ids.code(Purpose.Button, subject, 0), press(ask.deny))
        val second = if (summary.exact != null) {
            Act(Say.Res(R.string.allow), Ids.code(Purpose.Button, subject, 1), press(ask.allow))
        } else {
            Act(Say.Res(R.string.notif_open), Ids.code(Purpose.Button, subject, 1), Fire.Open(open))
        }
        return listOf(deny, second)
    }

    /**
     * What [menu] asks. A permission dialog: its tool, its command (whole beside a Yes, else masked, on one line and
     * cut) and its question, the absent ones left out. Any other menu: its title, else its last body line with
     * words, masked as prose.
     */
    fun asks(menu: TermMenu, buttons: List<NotifyButtons.Button>): String {
        val p = menu.permission
        if (p != null) {
            val whole = buttons.any { it.word == NotifyButtons.Word.Yes }
            val command = p.command?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (whole) it else AllowRule.oneLine(Secrets.shown(it, command = true)).take(Wire.MAX_CHARS)
            }
            return listOfNotNull(
                p.tool?.takeIf { it.isNotBlank() },
                command?.takeIf { it.isNotEmpty() },
                p.question.takeIf { it.isNotBlank() },
            ).joinToString("\n")
        }
        val raw = menu.title?.takeIf { it.isNotBlank() } ?: menu.body.lastOrNull { it.isNotBlank() } ?: ""
        return Secrets.shown(raw, command = false)
    }
}

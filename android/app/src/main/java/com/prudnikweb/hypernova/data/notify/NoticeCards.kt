package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Secrets
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.data.TerminalAsk

/** A session's notice (finished, waiting, failed, or anything else to tell), one per session. */
object NoticeCards {
    /** Silenced: the session's last notification goes, so a switched-off kind still takes its place. */
    fun move(gate: Gate, n: Alert, server: String?, label: String?, codex: Boolean): Move = when {
        !gate.canPost -> Move.Skip
        !gate.allows(n.category) -> Move.Drop(Ids.notice(server, n))
        else -> Move.Show(card(n, server, failed = false, label = label, codex = codex))
    }

    /** An answer from the notice didn't get through: posted whatever the switches say. */
    fun failed(canPost: Boolean, n: Alert, server: String?, label: String?, codex: Boolean): Move =
        if (!canPost) Move.Skip else Move.Show(card(n, server, failed = true, label = label, codex = codex))

    fun title(n: Alert): Say {
        val res = when (n.category) {
            Alert.Sort.Done -> R.string.alert_heading_wrapped
            Alert.Sort.Pending -> R.string.alert_heading_pending
            Alert.Sort.Broke -> R.string.alert_heading_fault
            Alert.Sort.Permit, Alert.Sort.Inquiry, Alert.Sort.Proposal, Alert.Sort.Power -> R.string.alert_heading_wants_you
            else -> return Say.Text(n.heading)
        }
        return Say.Res(res, listOf(Say.Text(n.heading)))
    }

    /** The menu a notice shows: only a waiting session's. */
    fun menuOf(n: Alert): Dialog? = if (n.category == Alert.Sort.Pending && n.chatId != null) n.menu else null

    fun card(n: Alert, server: String?, failed: Boolean, label: String?, codex: Boolean): Card {
        val session = n.chatId
        val subject = Ids.noticeSubject(server, session ?: n.ref)
        val menu = menuOf(n)
        val summary = if (session != null) menu?.let { NeedsYouSummary.of(it, n.heading) } else null
        val title = summary?.let { ApprovalCards.title(it) } ?: title(n)
        val short = summary?.let { Say.Text(it.shortLine) }
        val failure = Say.Res(R.string.shade_verdict_broke)
        val text = if (failed) failure else short ?: Say.Text(n.content)
        val open = ButtonActs.opening(session, server)
        val tap = when {
            n.category == Alert.Sort.Upgrade && n.content.isNotEmpty() -> Opening(Door.AppUpdate, null, server)
            n.category == Alert.Sort.ServerUpdateFailed -> Opening(Door.ServerUpdate, null, server)
            else -> open
        }
        var big: Say = text
        var locked: Locked? = null
        val acts: List<Act>
        if (summary != null && menu != null && session != null) {
            acts = dialogActs(menu, session, server, subject, open)
            big = Say.Lines(listOfNotNull(failure.takeIf { failed }, short))
            locked = Locked(Lane.Sessions, Tint.Ask, title, Say.Res(R.string.shade_unlock_to_see))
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
            locked = Locked(Lane.Sessions, Tint.Ask, title, Say.Res(R.string.notif_unlock_to_answer))
        } else if (session != null && (n.category == Alert.Sort.Done || n.category == Alert.Sort.Pending)) {
            val reply = ButtonActs.reply(session, server, subject, codex)
            acts = if (n.category == Alert.Sort.Pending) {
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
            hue = if (n.category == Alert.Sort.Broke || n.category == Alert.Sort.ServerUpdateFailed) Tint.Stop else Tint.Live,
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
            kind = n.category,
        )
    }

    /**
     * Claude Code's permission dialog [menu] answered from its notification: Deny (its No), then Allow (its Yes),
     * always, whether the short line shows the command whole, cut or masked (Change 3). Without the Yes and No that [TerminalAsk]
     * finds, Open alone, as before.
     */
    private fun dialogActs(
        menu: Dialog,
        session: String,
        server: String?,
        subject: String,
        open: Opening,
    ): List<Act> {
        val ask = TerminalAsk.of(menu)
            ?: return listOf(Act(Say.Res(R.string.notif_open), Ids.code(Purpose.Button, subject, 0), Fire.Open(open)))
        fun press(choice: Int) = ButtonActs.fire(NotifyButtons.Press.Menu(menu.ref, choice, menu.shownAt), session, null, server, open)
        val deny = Act(Say.Res(R.string.refuse), Ids.code(Purpose.Button, subject, 0), press(ask.deny))
        val allow = Act(Say.Res(R.string.let), Ids.code(Purpose.Button, subject, 1), press(ask.allow))
        return listOf(deny, allow)
    }

    /**
     * What [menu] asks. A permission dialog: its tool, its command (whole beside a Yes, else masked, on one line and
     * cut) and its question, the absent ones left out. Any other menu: its title, else its last body line with
     * words, masked as prose.
     */
    fun asks(menu: Dialog, buttons: List<NotifyButtons.Button>): String {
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
        val raw = menu.heading?.takeIf { it.isNotBlank() } ?: menu.mainText.lastOrNull { it.isNotBlank() } ?: ""
        return Secrets.shown(raw, command = false)
    }
}

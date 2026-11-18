package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.WApproval

/** An approval's notification: a tool's, a question's or a plan's ask. */
object ApprovalCards {
    fun move(gate: Gate, a: WApproval, s: Session?, failed: Boolean, server: String?, label: String?, untitled: String): Move =
        if (!gate.canPost || !gate.allows(Notice.Kind.Approval)) Move.Skip else Move.Show(card(a, s, failed, server, label, untitled))

    /** The ask's short summary, the same as the app's own banner shows. */
    fun summary(a: WApproval, s: Session?, untitled: String): NeedsYouSummary = NeedsYouSummary.of(a, s, untitled)

    /** "Needs you · <session> · <what>", either part left out when absent; with neither, the plain tool words. */
    fun title(summary: NeedsYouSummary): Say {
        val what: Say? = when (summary.kind) {
            NeedsYouSummary.Kind.Tool -> summary.tool?.let { Say.Text(it) }
            NeedsYouSummary.Kind.Question -> Say.Res(R.string.needs_you_question)
            NeedsYouSummary.Kind.Plan -> Say.Res(R.string.needs_you_plan)
        }
        val session = summary.session?.let { Say.Text(it) }
        return when {
            session != null && what != null -> Say.Res(R.string.needs_you_head, listOf(session, what))
            session != null -> Say.Res(R.string.needs_you_head_plain, listOf(session))
            what != null -> Say.Res(R.string.needs_you_head_plain, listOf(what))
            else -> Say.Res(R.string.notif_tool_plain)
        }
    }

    fun card(a: WApproval, s: Session?, failed: Boolean, server: String?, label: String?, untitled: String): Card {
        val summary = summary(a, s, untitled)
        val title = title(summary)
        val exact = summary.exact
        val subject = Ids.askSubject(server, a.id)
        val open = ButtonActs.opening(a.sessionId, server)
        val buttons = if (a.kind == "tool") emptyList() else NotifyButtons.forApproval(a).orEmpty()
        val acts = if (a.kind == "tool") {
            listOf(
                denyOrAllow(a.id, server, subject, allow = false),
                if (exact != null) denyOrAllow(a.id, server, subject, allow = true) else openAct(subject, open),
            )
        } else {
            ButtonActs.of(buttons, a.sessionId, a.id, server, subject, open)
        }
        val short = Say.Text(summary.shortLine)
        val failure = Say.Res(R.string.notif_answer_failed)
        val big = Say.Lines(
            listOfNotNull(
                failure.takeIf { failed },
                short,
                ButtonActs.listed(buttons),
            ),
        )
        return Card(
            id = Ids.approval(a.id),
            lane = Lane.Approvals,
            hue = Hue.Ask,
            title = title,
            text = if (failed) failure else short,
            big = big,
            sub = ButtonActs.sub(label, a.agentId, a.agentLabel),
            tap = open,
            tapCode = Ids.code(Purpose.Tap, subject),
            acts = acts,
            locked = Locked(Lane.Approvals, Hue.Ask, title, Say.Res(R.string.notif_unlock_to_see)),
            sort = Sort.Message,
            urgency = Urgency.High,
            alertOnce = failed,
            kind = Notice.Kind.Approval,
        )
    }

    /** Open, in Allow's place when the short line can't hold the whole command: the session, as a tap opens it. */
    private fun openAct(subject: String, open: Opening): Act =
        Act(Say.Res(R.string.notif_open), Ids.code(Purpose.Button, subject, 0), Fire.Open(open))

    private fun denyOrAllow(id: String, server: String?, subject: String, allow: Boolean): Act {
        val extras = LinkedHashMap<String, Any>()
        extras[Wire.APPROVAL] = id
        server?.let { extras[Wire.SERVER] = it }
        return Act(
            words = Say.Res(if (allow) R.string.allow else R.string.deny),
            code = Ids.code(if (allow) Purpose.Allow else Purpose.Deny, subject),
            fire = Fire.Broadcast(if (allow) Wire.ALLOW else Wire.DENY, extras),
        )
    }
}

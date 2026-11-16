package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.WApproval

/** An approval's notification: a tool's, a question's or a plan's ask. */
object ApprovalCards {
    fun move(gate: Gate, a: WApproval, s: Session?, failed: Boolean, server: String?, label: String?, untitled: String): Move =
        if (!gate.canPost || !gate.allows(Notice.Kind.Approval)) Move.Skip else Move.Show(card(a, s, failed, server, label, untitled))

    /** The exact command beside Allow: whole, unmasked, at most [Wire.MAX_CHARS] characters on [Wire.MAX_LINES] lines. */
    fun exact(a: WApproval): String? = AllowRule.answerable(a, Wire.MAX_CHARS)?.takeIf { it.lines().size <= Wire.MAX_LINES }

    /** The session by its name, else its project; else the plain words for the kind. */
    fun title(a: WApproval, s: Session?, untitled: String): Say {
        val name = s?.name?.takeIf { it.isNotBlank() && it.trim() != untitled.trim() } ?: s?.project?.takeIf { it.isNotBlank() }
        val (named, plain) = when (a.kind) {
            "question" -> R.string.notif_question to R.string.notif_question_plain
            "plan" -> R.string.notif_plan to R.string.notif_plan_plain
            else -> R.string.notif_tool to R.string.notif_tool_plain
        }
        return if (name != null) Say.Res(named, listOf(Say.Text(name))) else Say.Res(plain)
    }

    fun card(a: WApproval, s: Session?, failed: Boolean, server: String?, label: String?, untitled: String): Card {
        val title = title(a, s, untitled)
        val exact = exact(a)
        val subject = Ids.askSubject(server, a.id)
        val open = ButtonActs.opening(a.sessionId, server)
        val buttons = if (a.kind == "tool") emptyList() else NotifyButtons.forApproval(a).orEmpty()
        val acts = if (a.kind == "tool") {
            listOfNotNull(denyOrAllow(a.id, server, subject, allow = false), exact?.let { denyOrAllow(a.id, server, subject, allow = true) })
        } else {
            ButtonActs.of(buttons, a.sessionId, a.id, server, subject, open)
        }
        val failure = Say.Res(R.string.notif_answer_failed)
        val big = Say.Lines(
            listOfNotNull(
                failure.takeIf { failed },
                Say.Text(exact ?: a.summary),
                a.reason?.takeIf { it.isNotBlank() }?.let { Say.Text(it) },
                ButtonActs.listed(buttons),
            ),
        )
        return Card(
            id = Ids.approval(a.id),
            lane = Lane.Approvals,
            hue = Hue.Ask,
            title = title,
            text = if (failed) failure else Say.Text(a.summary),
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

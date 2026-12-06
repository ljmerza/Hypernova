package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.PermitRecord

/** An approval's notification: a tool's, a question's or a plan's ask. */
object ApprovalCards {
    fun move(gate: Gate, a: PermitRecord, s: Chat?, failed: Boolean, server: String?, label: String?, untitled: String): Move =
        if (!gate.canPost || !gate.allows(Alert.Sort.Permit)) Move.Skip else Move.Show(card(a, s, failed, server, label, untitled))

    /** The ask's short summary, the same as the app's own banner shows (the host reads its kind in its own words). */
    fun summary(a: PermitRecord, s: Chat?, untitled: String): NeedsYouSummary = NeedsYouSummary.of(a, s, untitled)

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
            else -> Say.Res(R.string.shade_action_bare)
        }
    }

    fun card(a: PermitRecord, s: Chat?, failed: Boolean, server: String?, label: String?, untitled: String): Card {
        val summary = summary(a, s, untitled)
        val title = title(summary)
        val subject = Ids.askSubject(server, a.ref)
        val open = ButtonActs.opening(a.chatRef, server)
        val call = AskKind.isCall(a)
        val buttons = if (call) emptyList() else NotifyButtons.forApproval(a).orEmpty()
        // A tool's ask always offers Deny and Allow (Change 3): the short line, whole, cut or masked, changes neither.
        val acts = if (call) {
            listOf(
                denyOrAllow(a.ref, server, subject, allow = false),
                denyOrAllow(a.ref, server, subject, allow = true),
            )
        } else {
            ButtonActs.of(buttons, a.chatRef, a.ref, server, subject, open)
        }
        val short = Say.Text(summary.shortLine)
        val failure = Say.Res(R.string.shade_verdict_broke)
        val big = Say.Lines(
            listOfNotNull(
                failure.takeIf { failed },
                short,
                ButtonActs.listed(buttons),
            ),
        )
        return Card(
            id = Ids.approval(a.ref),
            lane = Lane.Approvals,
            hue = Tint.Ask,
            title = title,
            text = if (failed) failure else short,
            big = big,
            sub = ButtonActs.sub(label, a.workerRef, a.workerCaption),
            tap = open,
            tapCode = Ids.code(Purpose.Tap, subject),
            acts = acts,
            locked = Locked(Lane.Approvals, Tint.Ask, title, Say.Res(R.string.shade_unlock_to_see)),
            sort = Sort.Message,
            urgency = Urgency.High,
            alertOnce = failed,
            kind = Alert.Sort.Permit,
        )
    }

    private fun denyOrAllow(id: String, server: String?, subject: String, allow: Boolean): Act {
        val extras = LinkedHashMap<String, Any>()
        extras[Wire.APPROVAL] = id
        server?.let { extras[Wire.SERVER] = it }
        return Act(
            words = Say.Res(if (allow) R.string.let else R.string.refuse),
            code = Ids.code(if (allow) Purpose.Allow else Purpose.Deny, subject),
            fire = Fire.Broadcast(if (allow) Wire.ALLOW else Wire.DENY, extras),
        )
    }
}

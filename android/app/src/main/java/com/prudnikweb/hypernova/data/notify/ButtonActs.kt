package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R

/** `NotifyButtons`' buttons, Reply, and the sub text: the parts several notifications share. */
object ButtonActs {
    /** A button's words: Claude Code's label, else the app's word for it. */
    fun words(b: NotifyButtons.Button): Say = b.label?.let { Say.Text(it) } ?: Say.Res(
        when (b.word) {
            NotifyButtons.Word.Yes -> R.string.notif_yes
            NotifyButtons.Word.No -> R.string.notif_no
            NotifyButtons.Word.ApprovePlan -> R.string.grant_plan
            NotifyButtons.Word.KeepPlanning -> R.string.retain_drafting
            NotifyButtons.Word.Open, null -> R.string.notif_open
        },
    )

    /**
     * [buttons] at their places on the notification [subject] about [session] on [server]; [approval] when they
     * answer one; [open] is what the session's tap opens.
     */
    fun of(
        buttons: List<NotifyButtons.Button>,
        session: String,
        approval: String?,
        server: String?,
        subject: String,
        open: Opening,
    ): List<Act> = buttons.mapIndexed { i, b ->
        Act(words(b), Ids.code(Purpose.Button, subject, i), fire(b.press, session, approval, server, open))
    }

    /** What pressing [p] does: a broadcast with its action and extras, or the session opened as a tap opens it. */
    fun fire(p: NotifyButtons.Press, session: String, approval: String?, server: String?, open: Opening): Fire {
        val extras = LinkedHashMap<String, Any>()
        val action = when (p) {
            NotifyButtons.Press.Open -> return Fire.Open(open)
            is NotifyButtons.Press.Plan -> Wire.PLAN.also { extras[Wire.APPROVE] = p.approve }
            is NotifyButtons.Press.Pick -> Wire.PICK.also {
                extras[Wire.QUESTION] = p.question
                extras[Wire.LABEL] = p.label
            }
            is NotifyButtons.Press.Menu -> Wire.MENU.also {
                extras[Wire.MENU_ID] = p.menuId
                extras[Wire.CHOICE] = p.choice
                p.shownAt?.let { extras[Wire.SHOWN] = it }
            }
        }
        extras[Wire.SESSION] = session
        server?.let { extras[Wire.SERVER] = it }
        approval?.let { extras[Wire.APPROVAL] = it }
        return Fire.Broadcast(action, extras)
    }

    /** The buttons' own words, one `• ` line each, when any button has Claude Code's label; else null. */
    fun listed(buttons: List<NotifyButtons.Button>): Say? =
        if (buttons.any { it.label != null }) Say.Lines(buttons.map { Say.Bullet(words(it)) }) else null

    /** Reply: typed words sent as a prompt to [session]; mutable, so the system can add them. */
    fun reply(session: String, server: String?, subject: String, codex: Boolean): Act {
        val extras = LinkedHashMap<String, Any>()
        extras[Wire.SESSION] = session
        server?.let { extras[Wire.SERVER] = it }
        return Act(
            words = Say.Res(R.string.shade_respond),
            code = Ids.code(Purpose.Reply, subject),
            fire = Fire.Broadcast(Wire.REPLY, extras, mutable = true),
            typed = Typed(Wire.KEY_REPLY, Say.Res(R.string.shade_respond_cue, listOf(Say.AgentName(codex)))),
        )
    }

    /** Opening the app at [session] (none: just the app) on [server]. */
    fun opening(session: String?, server: String?): Opening =
        Opening(if (session != null) Door.Session else Door.App, session, server)

    /** Where it's from: the computer's [label] while several are paired, and for an approval its subagent. */
    fun sub(label: String?, agentId: String? = null, agentLabel: String? = null): Say? {
        val agent = agentLabel?.takeIf { it.isNotBlank() }
        return when {
            agentId == null -> label?.let { Say.Text(it) }
            label == null && agent != null -> Say.Res(R.string.shade_from_worker, listOf(Say.Text(agent)))
            label == null -> Say.Res(R.string.shade_from_a_worker)
            agent != null -> Say.Res(R.string.notif_server_from_agent, listOf(Say.Text(label), Say.Text(agent)))
            else -> Say.Res(R.string.notif_server_from_an_agent, listOf(Say.Text(label)))
        }
    }
}

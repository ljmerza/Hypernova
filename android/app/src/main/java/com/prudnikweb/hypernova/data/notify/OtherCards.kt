package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.R

/** What follows an answer from a notification: it moved on, or a reply didn't get through. */
object AnswerCards {
    /** Nothing was sent: what it answered had moved on. Posted whatever the switches say; no buttons. */
    fun moved(canPost: Boolean, session: String, approval: String?, server: String?, sessionName: String?, label: String?): Move {
        if (!canPost) return Move.Skip
        val title = sessionName?.takeIf { it.isNotBlank() }?.let { Say.Res(R.string.alert_heading_wants_you, listOf(Say.Text(it))) }
            ?: Say.Res(R.string.app_name)
        val lane = if (approval != null) Lane.Approvals else Lane.Sessions
        val subject = if (approval != null) Ids.askSubject(server, approval) else Ids.noticeSubject(server, session)
        val words = Say.Res(R.string.notif_moved_on)
        return Move.Show(
            Card(
                id = if (approval != null) Ids.approval(approval) else Ids.notice(server, session),
                lane = lane,
                hue = Tint.Ask,
                title = title,
                text = words,
                big = words,
                sub = ButtonActs.sub(label),
                tap = ButtonActs.opening(session, server),
                tapCode = Ids.code(Purpose.Tap, subject),
                locked = Locked(lane, Tint.Ask, title, Say.Res(R.string.notif_unlock_to_answer)),
                sort = Sort.Status,
                urgency = if (approval != null) Urgency.High else Urgency.Default,
                alertOnce = true,
            ),
        )
    }

    /** A reply that didn't get through, saying why, with Reply again. Posted whatever the switches say. */
    fun replyFailed(canPost: Boolean, session: String, title: String, why: String, server: String?, label: String?, codex: Boolean): Move {
        if (!canPost) return Move.Skip
        val subject = Ids.noticeSubject(server, session)
        return Move.Show(
            Card(
                id = Ids.notice(server, session),
                lane = Lane.Sessions,
                hue = Tint.Stop,
                title = Say.Text(title),
                text = Say.Text(why),
                big = Say.Text(why),
                sub = ButtonActs.sub(label),
                tap = ButtonActs.opening(session, server),
                tapCode = Ids.code(Purpose.Tap, subject),
                acts = listOf(ButtonActs.reply(session, server, subject, codex)),
                sort = Sort.Status,
                alertOnce = true,
            ),
        )
    }
}

/** The background connection's permanent notification. */
object ConnectionCard {
    fun of(title: String, text: String): Card = Card(
        id = Ids.CONNECTION,
        lane = Lane.Connection,
        hue = Tint.Live,
        title = Say.Text(title),
        text = Say.Text(text),
        tap = Opening(Door.App, null, null),
        tapCode = Ids.CONNECTION_TAP,
        acts = listOf(Act(Say.Res(R.string.shade_disconnect), 0, Fire.Given, unlock = false)),
        sort = Sort.Service,
        urgency = Urgency.Low,
        alertOnce = true,
        autoCancel = false,
        ongoing = true,
        silent = true,
        showTime = false,
        immediate = true,
    )
}

/** A paired computer's note. */
object NoteCards {
    fun move(gate: Gate, server: String?, key: String, title: String, text: String): Move {
        if (!gate.canPost || !gate.allows(Alert.Sort.Later)) return Move.Skip
        return Move.Show(
            Card(
                id = Ids.note(server, key),
                lane = Lane.Notes,
                hue = Tint.Live,
                title = Say.Text(title),
                text = Say.Text(text),
                big = Say.Text(text),
                tap = Opening(Door.App, null, server),
                tapCode = Ids.code(Purpose.Tap, Ids.noteSubject(server, key)),
                sort = Sort.Status,
                kind = Alert.Sort.Later,
            ),
        )
    }
}

/** Which notes were already told: the stored comma-separated list, the most recent [KEEP]. */
object NoteMemory {
    const val FILE = "hypernova"
    const val KEY = "notesShown"
    const val KEEP = 50

    /** The list to save once [ids] are told, or null when none of them is new (nothing changes). */
    fun add(stored: String?, ids: List<String>): String? {
        val known = stored.orEmpty().split(',').filter { it.isNotEmpty() }
        val seen = known.toHashSet()
        val fresh = ids.filter { it.isNotEmpty() && ',' !in it && seen.add(it) }
        if (fresh.isEmpty()) return null
        return (known + fresh).takeLast(KEEP).joinToString(",")
    }
}

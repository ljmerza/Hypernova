package com.prudnikweb.hypernova.data

import android.content.Context
import com.prudnikweb.hypernova.data.NoteNotifier
import com.prudnikweb.hypernova.data.notify.Gate
import com.prudnikweb.hypernova.data.notify.Lane
import com.prudnikweb.hypernova.data.notify.Move
import com.prudnikweb.hypernova.data.notify.NoteCards
import com.prudnikweb.hypernova.data.notify.NoteMemory

/** A paired computer's notes ([server]; null: the first one) as notifications on the notes channel. */
class NoteNotifications(context: Context, server: String? = null) : NoteNotifier {
    private val context: Context = context.applicationContext ?: context
    private val server: String? = server
    private val manager = managerOf(this.context)

    init {
        makeLane(this.context, manager, Lane.Notes)
        try {
            manager?.deleteNotificationChannel(Lane.GONE)
        } catch (e: Exception) {
            // Already gone.
        }
    }

    override fun firstTime(ids: List<String>): Boolean = synchronized(notesLock) {
        val prefs = context.getSharedPreferences(NoteMemory.FILE, Context.MODE_PRIVATE)
        val next = NoteMemory.add(prefs.getString(NoteMemory.KEY, null), ids) ?: return false
        prefs.edit().putString(NoteMemory.KEY, next).apply()
        true
    }

    override fun post(key: String, title: String, text: String) {
        val m = manager ?: return
        try {
            val gate = Gate(canPostOn(context)) { allowsOn(context, it) }
            val move = NoteCards.move(gate, server, key, title, text)
            if (move is Move.Show) AndroidTray(context, m).post(move.card)
        } catch (e: Exception) {
            // Not posted: a note is told again only by the computer.
        }
    }
}

/** One computer's notes and another's share the preferences file. */
private val notesLock = Any()

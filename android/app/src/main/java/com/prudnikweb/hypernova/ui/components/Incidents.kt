// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import android.content.Context
import com.prudnikweb.hypernova.data.IncidentList
import com.prudnikweb.hypernova.R
import kotlin.random.Random
import com.prudnikweb.hypernova.data.Incident as HostIncident

/** A real case of an AI agent given too much freedom that did damage, as the think-twice card tells it. */
typealias Incident = HostIncident

/**
 * The cases the think-twice card tells, read from the file the app ships ([R.raw.incidents]) once per process and
 * shared by every screen. Call it on the main thread.
 */
object Incidents {
    /** The id of the case [next] returned last, so the same story isn't told twice in a row. */
    private var lastTold: String? = null

    /**
     * What was read from the file (an empty list if it couldn't be read or parsed), or null before it's been read.
     * Tests set it to put a list in place, or null to read the file again; setting it keeps the last case told.
     */
    internal var loaded: List<Incident>? = null

    /** Every case in the file, read on first use and kept; empty when the file can't be read or parsed. */
    fun all(context: Context): List<Incident> = loaded ?: readFile(context).also { loaded = it }

    /** The case with [id], or null when there's none (or no id). */
    fun byId(context: Context, id: String?): Incident? {
        if (id == null) return null
        return all(context).firstOrNull { it.id == id }
    }

    /**
     * A case to tell now, chosen with [random]: never the one this returned last unless it's the only one; null when
     * there's nothing to tell. Remembers what it returns.
     */
    fun next(context: Context, random: Random = Random): Incident? {
        val picked = IncidentList.pick(all(context), lastTold, random) ?: return null
        lastTold = picked.id
        return picked
    }

    private fun readFile(context: Context): List<Incident> = try {
        val fileText = context.resources.openRawResource(R.raw.incidents).bufferedReader().use { it.readText() }
        IncidentList.parse(fileText)
    } catch (e: Exception) {
        emptyList()
    }
}

package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.data.Fault
import com.prudnikweb.hypernova.data.IncidentList
import com.prudnikweb.hypernova.ui.platform.IncidentSource

/**
 * The think-twice card's real cases, shown before a risky permission mode is chosen: the phone's own file, copied in
 * by the build as a resource and read once, the first time a case is needed. A missing or unreadable file gives no
 * cases (and then a choice goes on rather than being blocked).
 */
object DeskIncidents : IncidentSource {
    /** A permission [mode] waiting on the think-twice card, and the [incident] the card shows for it. */
    class Asked(val mode: String, val incident: Fault)

    private val cases: List<Fault> by lazy { readCases() }

    private val lock = Any()
    private var lastRef: String? = null

    /** A case to show: never the one shown last unless it's the only one; null with no cases. */
    override fun next(): Fault? = synchronized(lock) {
        val picked = IncidentList.pick(cases, lastRef) ?: return null
        lastRef = picked.ref
        picked
    }

    /** The case whose ref is [id]; null when there's none (or no [id]). */
    override fun byId(id: String?): Fault? {
        if (id == null) return null
        return cases.firstOrNull { it.ref == id }
    }

    private fun readCases(): List<Fault> = try {
        val stream = DeskIncidents::class.java.classLoader?.getResourceAsStream("res/raw/incidents.json")
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }
        if (text == null) emptyList() else IncidentList.parse(text)
    } catch (_: Exception) {
        emptyList()
    }
}

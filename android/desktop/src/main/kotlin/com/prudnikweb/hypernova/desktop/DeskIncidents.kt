package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.ui.platform.IncidentSource

import com.prudnikweb.hypernova.data.Fault
import com.prudnikweb.hypernova.data.IncidentList

/** The think-twice card's cases: the phone's own file, which the build copies in (desktop/build.gradle.kts). */
object DeskIncidents : IncidentSource {
    /** A mode waiting on the card, and the case it shows. */
    class Asked(val mode: String, val incident: Fault)

    private val all: List<Fault> by lazy {
        runCatching {
            IncidentList.parse(checkNotNull(DeskIncidents::class.java.classLoader.getResourceAsStream("res/raw/incidents.json")).bufferedReader().use { it.readText() })
        }.getOrDefault(emptyList())
    }
    private var last: String? = null

    /** Never the one shown last, unless it is the only one. Null with no list to show (the file is damaged): the choice goes on rather than being blocked. */
    override fun next(): Fault? = IncidentList.pick(all, last)?.also { last = it.ref }

    override fun byId(id: String?): Fault? = all.firstOrNull { it.ref == id }
}

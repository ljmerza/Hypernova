package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.PastSearch
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.COMPUTER_RESTART
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.data.TextHits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** History with "All servers" (AllHistory.kt): every computer's ended sessions by time, each row going to its own. */
class AllHistoryTest {
    private fun s(
        id: String, name: String, updatedAt: Long = 0L, project: String = "p", activity: String = "",
        phase: ChatStage = ChatStage.Over, endedBy: String? = null,
    ) = Chat(
        tag = id.take(2), ref = id, name = name, workspace = project, condition = ChatState.Resting, llm = "opus", permissionLevel = "default",
        busyWith = activity, touchedTime = updatedAt, stage = phase, closedBy = endedBy,
    )

    /** Each computer's hub is its name here: where a row's opening would go. */
    private fun part(id: String, name: String, sessions: List<Chat>, state: ReachState = ReachState.Open, hits: TextHits? = null) =
        ServerPart(id, name, state, hub = "hub-$name", sessions = sessions, hits = hits)


    private val vega = part(
        "0", "vega",
        listOf(
            s("a1", "fix the widget", updatedAt = 50),
            s("a2", "still working", updatedAt = 99, phase = ChatStage.Resting),
            s("a3", "old notes", updatedAt = 10),
            s("a4", "brief one", updatedAt = 40),
            s("a5", "brief two", updatedAt = 20),
        ),
    )
    private val atlas = part(
        "b", "atlas",
        listOf(
            s("b1", "backup check", updatedAt = 60),
            s("b2", "cut short", updatedAt = 70, endedBy = COMPUTER_RESTART),
            s("b3", "brief", updatedAt = 30),
        ),
    )

    private fun shape(rows: List<HistoryItem<String>>) = rows.map { "${it.name}:${it.session.name}" }

    @Test fun everyComputersEndedSessionsMostRecentFirst() {
        assertEquals(
            // Live ones are Home's, and what a restart cut short stays there.
            listOf("atlas:backup check", "vega:fix the widget", "vega:brief one", "atlas:brief", "vega:brief two", "vega:old notes"),
            shape(AllHistory.rows(listOf(vega, atlas))),
        )
    }

    @Test fun eachRowGoesToItsOwnComputer() {
        val rows = AllHistory.rows(listOf(vega, atlas))
        val b1 = rows.single { it.session.ref == "b1" }
        assertEquals("b", b1.server)
        assertEquals("atlas", b1.name)
        assertEquals("hub-atlas", b1.hub)
        assertEquals(AllHome.key("b", "b1"), b1.key)
    }

    @Test fun theSameIdOnTwoComputersIsTwoRows() {
        val rows = AllHistory.rows(listOf(part("0", "vega", listOf(s("same", "x", 5))), part("b", "atlas", listOf(s("same", "x", 5)))))
        assertEquals(2, rows.map { it.key }.toSet().size)
        // The same moment: in the order paired.
        assertEquals(listOf("vega", "atlas"), rows.map { it.name })
    }

    @Test fun searchFindsOnEveryComputer() {
        val rows = AllHistory.rows(listOf(vega, atlas), "widget backup")
        assertTrue(rows.isEmpty())
        assertEquals(listOf("a1"), AllHistory.rows(listOf(vega, atlas), "widget").map { it.session.ref })
        assertEquals(listOf("b1"), AllHistory.rows(listOf(vega, atlas), "backup").map { it.session.ref })
        assertEquals(6, AllHistory.rows(listOf(vega, atlas), "  ").size)
    }

    @Test fun eachComputersFullTextHitsAreMergedIntoItsOwn() {
        fun hit(id: String) = TextHit(id, "…the VPN port…", listOf(5 until 8), fromClaude = true, matches = 1)
        // vega says it found "vpn" in a3 (and b1, which isn't its own); atlas found it in b1.
        val one = part("0", "vega", vega.sessions, hits = TextHits(listOf(hit("a3"), hit("b1")), partial = false))
        val two = part("b", "atlas", atlas.sessions, hits = TextHits(listOf(hit("b1")), partial = true))
        val rows = AllHistory.rows(listOf(one, two), "vpn")
        assertEquals(listOf("b:b1", "0:a3"), rows.map { it.key })
        // Each row's snippet is its own computer's.
        assertTrue(rows.all { it.hit != null })
        // A hit on a session Home keeps (a live one) stays off History.
        val live = part("0", "vega", vega.sessions, hits = TextHits(listOf(hit("a2")), partial = false))
        assertTrue(AllHistory.rows(listOf(live), "vpn").isEmpty())
    }

    @Test fun theProjectNarrowsEveryComputer() {
        val one = part("0", "vega", listOf(s("a1", "x", 3, project = "hypernova"), s("a2", "y", 2, project = "inkwell")))
        val two = part("b", "atlas", listOf(s("b1", "z", 1, project = "hypernova")))
        assertEquals(listOf("a1", "b1"), AllHistory.rows(listOf(one, two), project = "hypernova").map { it.session.ref })
        // One chip for a project of the same name on two computers, the busiest first.
        assertEquals(listOf("hypernova", "inkwell"), AllHistory.projects(listOf(one, two)))
        assertEquals(3, AllHistory.endedCount(listOf(one, two)))
    }

    @Test fun anOfflineComputersRowsStayDimmedAndItIsNamed() {
        val down = part("b", "atlas", atlas.sessions, state = ReachState.Cut)
        val rows = AllHistory.rows(listOf(vega, down))
        assertTrue(rows.filter { it.server == "b" }.let { it.isNotEmpty() && it.all { r -> r.offline } })
        assertTrue(rows.filter { it.server == "0" }.none { it.offline })
        assertEquals(listOf("atlas"), AllHistory.offline(listOf(vega, down)))
        // Reconnecting is still current; connecting (nothing heard yet) isn't, even with nothing to list.
        assertTrue(AllHistory.offline(listOf(part("b", "atlas", atlas.sessions, ReachState.Reopening))).isEmpty())
        assertEquals(listOf("mini"), AllHistory.offline(listOf(part("d", "mini", emptyList(), ReachState.Opening))))
    }

    @Test fun oneComputerIsHistoryAsItWas() {
        val hits = TextHits(listOf(TextHit("a3", "notes", listOf(0 until 5), fromClaude = false, matches = 1)), partial = false)
        val one = part("0", "vega", vega.sessions, state = ReachState.Cut, hits = hits)
        for ((query, project) in listOf("" to null, "notes" to null, "brief" to null, "" to "p")) {
            val rows = AllHistory.rows(listOf(one), query, project, tagged = false)
            val ended = AllHistory.ended(one.sessions)
            val before = PastSearch.merge(ended, PastSearch.seek(ended, query, project), hits, project)
            assertEquals(before.map { it.ref }, rows.map { it.key })
            // No tag, never dimmed, whatever its link says.
            assertTrue(rows.all { it.server == null && it.name == null && !it.offline })
        }
        assertNull(AllHistory.rows(listOf(one), tagged = false).single { it.session.ref == "a1" }.hit)
        assertFalse(AllHistory.rows(listOf(one), "notes", tagged = false).single().hit == null)
    }
}

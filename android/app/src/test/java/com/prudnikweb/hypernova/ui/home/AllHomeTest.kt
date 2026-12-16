package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.COMPUTER_RESTART
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.data.TextHits
import com.prudnikweb.hypernova.data.starterOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home's "All servers" (AllHome.kt): every computer's sessions together, each card going to its own. */
class AllHomeTest {
    private fun s(
        id: String, name: String, state: ChatState = ChatState.Resting, updatedAt: Long = 0L,
        phase: ChatStage = ChatStage.from(state), project: String = "p", activity: String = "", endedBy: String? = null,
    ) = Chat(tag = id.take(2), ref = id, name = name, workspace = project, condition = state, llm = "opus", permissionLevel = "default", busyWith = activity, touchedTime = updatedAt, stage = phase, closedBy = endedBy)

    /** Each computer's hub is its name here: where a card's actions would go. */
    private fun part(id: String, name: String, sessions: List<Chat>, state: ReachState = ReachState.Open, hits: TextHits? = null) =
        ServerPart(id, name, state, hub = "hub-$name", sessions = sessions, hits = hits)

    private val vega = part(
        "0", "vega",
        listOf(
            s("a1", "zeta work", ChatState.Busy),
            s("a2", "asks first", ChatState.YourTurn),
            s("a3", "older done", updatedAt = 10),
            s("a4", "gone", phase = ChatStage.Over),
        ),
    )
    private val atlas = part(
        "b", "atlas",
        listOf(
            s("b1", "Alpha work", ChatState.Busy),
            s("b2", "Backup asks", ChatState.YourTurn),
            s("b3", "newest done", updatedAt = 30),
            s("b4", "cut short", phase = ChatStage.Over, updatedAt = 20, endedBy = COMPUTER_RESTART),
        ),
    )

    private fun shape(groups: List<Pair<HomeGroup, List<HomeCard<String>>>>) =
        groups.map { (g, list) -> g to list.map { "${it.name}:${it.session.name}" } }

    @Test fun everyComputersSessionsInTheThreeGroupsAndTheirSorts() {
        val groups = AllHome.groups(AllHome.cards(listOf(vega, atlas)))
        assertEquals(
            listOf(
                // A to Z, any case, whichever computer.
                HomeGroup.NeedsInput to listOf("vega:asks first", "atlas:Backup asks"),
                HomeGroup.Working to listOf("atlas:Alpha work", "vega:zeta work"),
                // By name too since the sort button (Name by default); what a restart cut short is
                // with them; ended ones are History's.
                HomeGroup.Completed to listOf("atlas:cut short", "atlas:newest done", "vega:older done"),
            ),
            shape(groups),
        )
        // Recent: newest first, across both computers.
        assertEquals(
            listOf("atlas:newest done", "atlas:cut short", "vega:older done"),
            shape(AllHome.groups(AllHome.cards(listOf(vega, atlas)), HomeSort.Recent)).toMap().getValue(HomeGroup.Completed),
        )
    }

    @Test fun byServerGroupsEachComputersCardsTogetherThenByName() {
        val groups = AllHome.groups(AllHome.cards(listOf(vega, atlas)), HomeSort.Server).toMap()
        assertEquals(listOf("atlas:Backup asks", "vega:asks first"), groups.getValue(HomeGroup.NeedsInput).map { "${it.name}:${it.session.name}" })
        assertEquals(listOf("atlas:cut short", "atlas:newest done", "vega:older done"), groups.getValue(HomeGroup.Completed).map { "${it.name}:${it.session.name}" })
    }

    @Test fun theGroupCountsAreAllOfThem() {
        val groups = AllHome.groups(AllHome.cards(listOf(vega, atlas))).toMap()
        assertEquals(2, groups.getValue(HomeGroup.NeedsInput).size)
        assertEquals(2, groups.getValue(HomeGroup.Working).size)
        assertEquals(3, groups.getValue(HomeGroup.Completed).size)
        assertEquals(2, AllHome.needsYou(AllHome.cards(listOf(vega, atlas))))
    }

    @Test fun eachCardIsTaggedWithItsComputer() {
        val cards = AllHome.cards(listOf(vega, atlas))
        assertEquals("vega", cards.first { it.session.ref == "a1" }.name)
        assertEquals("atlas", cards.first { it.session.ref == "b1" }.name)
        assertEquals("0", cards.first { it.session.ref == "a1" }.server)
    }

    @Test fun oneComputerHasNoTag() {
        val card = HomeCard(null, null, "hub", s("a1", "x"))
        assertNull(card.name)
        assertFalse(card.offline)
        assertEquals("a1", card.key)
    }

    @Test fun theSameIdOnTwoComputersIsTwoCards() {
        val one = part("0", "vega", listOf(s("same", "fix it")))
        val two = part("b", "atlas", listOf(s("same", "fix it")))
        val cards = AllHome.cards(listOf(one, two))
        assertEquals(2, cards.map { it.key }.toSet().size)
        // Same name and id: by the computer's name, so they hold still.
        assertEquals(listOf("atlas", "vega"), AllHome.groups(cards).single().second.map { it.name })
    }

    @Test fun aCardsActionsGoToItsOwnComputer() {
        val cards = AllHome.cards(listOf(vega, atlas))
        val b2 = AllHome.cardOf(cards, AllHome.key("b", "b2"))!!
        assertEquals("b", b2.server)
        assertEquals("hub-atlas", b2.hub)
        val a2 = AllHome.cardOf(cards, AllHome.key("0", "a2"))!!
        assertEquals("hub-vega", a2.hub)
        // A session the other computer doesn't have isn't found there.
        assertNull(AllHome.cardOf(cards, AllHome.key("0", "b2")))
    }

    @Test fun anOfflineComputersCardsAreDimmedAndSaySo() {
        val down = part("b", "atlas", listOf(s("b1", "Alpha work", ChatState.Busy)), state = ReachState.Cut)
        val cards = AllHome.cards(listOf(vega, down))
        assertTrue(cards.filter { it.server == "b" }.all { it.offline && !it.live })
        assertTrue(cards.filter { it.server == "0" }.none { it.offline })
        // Reconnecting is still current; connecting (nothing heard yet) isn't.
        assertFalse(AllHome.cards(listOf(part("b", "atlas", atlas.sessions, ReachState.Reopening))).any { it.offline })
        assertTrue(AllHome.cards(listOf(part("b", "atlas", atlas.sessions, ReachState.Opening))).all { it.offline })
    }

    @Test fun theProjectFilterNarrowsEachComputer() {
        val one = part("0", "vega", listOf(s("a1", "x", project = "hypernova"), s("a2", "y", project = "inkwell")))
        val two = part("b", "atlas", listOf(s("b1", "z", project = "hypernova")))
        val cards = AllHome.cards(listOf(one, two)) { list -> list.filter { it.workspace == "hypernova" } }
        assertEquals(setOf("a1", "b1"), cards.map { it.session.ref }.toSet())
    }

    @Test fun searchFindsOnEveryComputer() {
        val one = part("0", "vega", listOf(s("a1", "Fix the widget"), s("a2", "Weather")))
        val two = part("b", "atlas", listOf(s("b1", "widget colours"), s("b2", "Backups")))
        val cards = AllHome.cards(listOf(one, two), "widget")
        assertEquals(setOf("a1", "b1"), cards.map { it.session.ref }.toSet())
        assertTrue(AllHome.cards(listOf(one, two), "zzqx").isEmpty())
        assertEquals(4, AllHome.cards(listOf(one, two), "  ").size)
    }

    @Test fun eachComputersFullTextHitsAreMergedIntoItsOwn() {
        fun hit(id: String) = TextHit(id, "…the VPN port…", listOf(5 until 8), fromClaude = true, matches = 1)
        // atlas's server found "vpn" inside b2; vega's found it inside a2. Each merges only its own.
        val one = part("0", "vega", listOf(s("a1", "Fix the widget"), s("a2", "Weather")), hits = TextHits(listOf(hit("a2"), hit("b2")), partial = false))
        val two = part("b", "atlas", listOf(s("b1", "widget colours"), s("b2", "Backups")), hits = TextHits(listOf(hit("b2")), partial = false))
        val cards = AllHome.cards(listOf(one, two), "vpn")
        assertEquals(listOf("0:a2", "b:b2"), cards.map { it.key }.sorted())
    }

    @Test fun homeListsWhatsAliveAndWhatARestartCut() {
        val list = listOf(
            s("1", "live", ChatState.Busy),
            s("2", "ended", phase = ChatStage.Over),
            s("3", "cut", phase = ChatStage.Over, endedBy = COMPUTER_RESTART),
            s("4", "switched").copy(movedTo = "5"),
        )
        assertEquals(listOf("live", "cut"), AllHome.homeSessions(list).map { it.name })
    }

    @Test fun theNewSessionPickerListsEveryComputerOnlyLinkedOnesToPick() {
        val picks = AllHome.picks(
            listOf(
                ServerStatus("0", "vega", ReachState.Open, 0, active = true),
                ServerStatus("b", "atlas", ReachState.Cut, 1, active = false),
                ServerStatus("c", "pico", ReachState.Reopening, 0, active = false),
                ServerStatus("d", "mini", ReachState.Opening, 0, active = false),
            ),
        )
        assertEquals(listOf("vega", "atlas", "pico", "mini"), picks.map { it.name })
        assertEquals(listOf(true, false, false, false), picks.map { it.enabled })
        assertEquals(ReachState.Cut, picks[1].state)
    }

    // The rows Home draws (data/Family.kt, FamilyTest): Home's own groups, sort and folds in it, for one computer as for all.
    @Test fun aStartedSessionSitsUnderItsStarterOnItsOwnComputerInTheSortsOrder() {
        fun kid(id: String, name: String, state: ChatState, at: Long) =
            s(id, name, state, at).copy(isolation = Isolation(Isolation.INTERNET, emptyList(), startedBy = "m"))
        val sessions = listOf(s("m", "main"), kid("1", "alpha", ChatState.Busy, 1), kid("2", "beta", ChatState.Resting, 2), kid("3", "asks", ChatState.YourTurn, 3))
        val parts = listOf(part("0", "vega", sessions), part("b", "atlas", sessions))
        fun reads(cards: List<HomeCard<String>>, sort: HomeSort, folded: Set<String> = emptySet()) =
            AllHome.rows(cards, sort, folded) { c -> starterOf(c.session, { id -> sessions.firstOrNull { it.ref == id } }) }
                .map { (g, rows) -> g to rows.map { (if (it.under) "+" else "") + (it.item.name?.plus(":") ?: "") + it.item.session.name } }
        assertEquals(
            listOf(
                HomeGroup.NeedsInput to listOf("atlas:asks", "vega:asks"),
                HomeGroup.Completed to listOf("atlas:main", "+atlas:alpha", "+atlas:beta", "vega:main", "+vega:alpha", "+vega:beta"),
            ),
            reads(AllHome.cards(parts), HomeSort.Name),
        )
        val one = sessions.map { HomeCard(null, null, "hub", it) }
        assertEquals(HomeGroup.Completed to listOf("main", "+beta", "+alpha"), reads(one, HomeSort.Recent).last())
        assertEquals(
            listOf(HomeGroup.NeedsInput to listOf("asks"), HomeGroup.Working to listOf("alpha"), HomeGroup.Completed to listOf("beta", "main")),
            reads(one, HomeSort.Name, setOf(HomeGroup.Completed.key)),
        )
    }
}

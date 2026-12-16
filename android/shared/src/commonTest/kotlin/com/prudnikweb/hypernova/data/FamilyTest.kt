package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** An isolated session under the one that started it (Family.kt): who started it, and where it sits in a list. */
class FamilyTest {
    private enum class G { Needs, Working, Done }

    /** A row's session and its server, as "All servers" has them. */
    private data class Item(val server: String?, val chat: Chat)

    private fun s(
        id: String, name: String = id, condition: ChatState = ChatState.Resting, by: String? = null,
        stage: ChatStage = ChatStage.from(condition), movedTo: String? = null, made: Long = 0L,
    ) = Chat(
        tag = id.take(2), ref = id, name = name, workspace = "p", condition = condition, llm = "opus", permissionLevel = "default",
        busyWith = "", touchedTime = 0L, stage = stage, movedTo = movedTo, madeTime = made,
        isolation = by?.let { Isolation(Isolation.INTERNET, emptyList(), startedBy = it) },
    )

    private val byName = compareBy<Item> { it.chat.name }

    private fun group(s: Chat): G = when {
        s.condition == ChatState.YourTurn -> G.Needs
        s.condition == ChatState.Busy -> G.Working
        else -> G.Done
    }

    private fun groups(shown: List<Item>) = G.entries.mapNotNull { g ->
        shown.filter { group(it.chat) == g }.sortedWith(byName).takeIf { it.isNotEmpty() }?.let { g to it }
    }

    /** [shown] as rows; [known] is what each server has, shown or not. */
    private fun rows(shown: List<Item>, known: List<Item> = shown, folded: Set<G> = emptySet(), order: Comparator<Item> = byName) =
        familyRows(
            groups(shown), order, { it in folded }, { it.chat },
            starterOf = { i -> starterOf(i.chat, find = { id -> known.firstOrNull { it.server == i.server && it.chat.ref == id }?.chat }) },
            server = { it.server },
        )

    /** The list as it reads: a group and its count, then its rows, a child under its starter as "├" (more below) or "└". */
    private fun read(rows: List<Pair<G, List<FamilyRow<Item>>>>): String = rows.joinToString(" | ") { (g, r) ->
        "$g ${r.size}: " + r.joinToString(", ") { row ->
            (if (!row.under) "" else if (row.goesOn) "├ " else "└ ") + row.item.chat.name + (row.from?.let { " (from $it)" } ?: "")
        }
    }

    private fun one(vararg chats: Chat) = chats.map { Item(null, it) }

    @Test fun aChildSitsUnderItsStarterInItsGroupWhereverSortingPutsIt() {
        val list = one(s("a"), s("m", "main"), s("z"), s("k", "kid", ChatState.Busy, by = "m"), s("w", "other", ChatState.Busy))
        assertEquals("Working 1: other | Done 4: a, main, └ kid, z", read(rows(list)))
        // Another order: the child goes where its starter goes.
        val down = byName.reversed()
        assertEquals(
            listOf("z", "main", "kid", "a"),
            familyRows(
                groups(list).map { (g, l) -> g to l.sortedWith(down) }, down, { false }, { it.chat },
                { i -> starterOf(i.chat, { id -> list.firstOrNull { it.chat.ref == id }?.chat }) },
            ).last().second.map { it.item.chat.name },
        )
    }

    @Test fun aRowUnderItsStarterKnowsWhoseItIsAndDrawsNoFromLine() {
        val row = rows(one(s("m", "main"), s("k", by = "m"))).single().second[1]
        assertTrue(row.under)
        assertEquals("m", row.starter?.ref)
        assertEquals("main", row.starterName)
        assertNull(row.from)
    }

    @Test fun severalChildrenSitUnderEachOtherInTheListsOrderAndTheLineEndsAtTheLast() {
        // From three groups, in one order.
        val list = one(s("m", "main", ChatState.Busy), s("3", "c", by = "m"), s("1", "a", ChatState.Busy, by = "m"), s("2", "b", by = "m"), s("n"))
        assertEquals("Working 4: main, ├ a, ├ b, └ c | Done 1: n", read(rows(list)))
        assertEquals(
            "Working 4: main, ├ c, ├ b, └ a | Done 1: n",
            read(rows(list, order = byName.reversed())),
        )
    }

    @Test fun aGroupWhoseOnlySessionsWentUnderTheirStarterGoes() {
        assertEquals("Done 2: main, └ kid", read(rows(one(s("m", "main"), s("k", "kid", ChatState.Busy, by = "m")))))
    }

    @Test fun aChildThatNeedsThePersonStandsInItsGroupAndGoesBackWhenAnswered() {
        fun list(c: ChatState) = one(s("m", "main", ChatState.Busy), s("k", "kid", c, by = "m"))
        assertEquals("Working 2: main, └ kid", read(rows(list(ChatState.Busy))))
        assertEquals("Needs 1: kid (from main) | Working 1: main", read(rows(list(ChatState.YourTurn))))
        assertEquals("Working 2: main, └ kid", read(rows(list(ChatState.Busy))))
    }

    @Test fun itStandsByItselfAlsoWhenItsStarterNeedsThePersonToo() {
        assertEquals(
            "Needs 2: kid (from main), main",
            read(rows(one(s("m", "main", ChatState.YourTurn), s("k", "kid", ChatState.YourTurn, by = "m")))),
        )
    }

    @Test fun aChildThatNeedsAnAnswerIsSeenWhileItsStartersGroupIsFolded() {
        val list = one(s("m", "main"), s("k", "kid", ChatState.YourTurn, by = "m"))
        assertEquals("Needs 1: kid (from main) | Done 1: main", read(rows(list, folded = setOf(G.Done))))
    }

    @Test fun withItsStartersGroupFoldedItStandsInItsOwnAndBothCountsAreTrue() {
        val list = one(s("a"), s("m", "main"), s("k", "kid", ChatState.Busy, by = "m"), s("r", "resting kid", by = "m"))
        assertEquals("Done 4: a, main, ├ kid, └ resting kid", read(rows(list)))
        // Folded, what it hides is what it counts: the resting child is in that group by itself anyway.
        assertEquals(
            "Working 1: kid (from main) | Done 3: a, main, resting kid (from main)",
            read(rows(list, folded = setOf(G.Done))),
        )
        // The child's own group folded, its starter's open: it's under its starter, in view.
        assertEquals("Done 4: a, main, ├ kid, └ resting kid", read(rows(list, folded = setOf(G.Working))))
    }

    @Test fun aFilterThatHidesOneOfThemLeavesTheOtherAsItIs() {
        val all = one(s("m", "main"), s("k", "kid", ChatState.Busy, by = "m"), s("w", ChatState.Busy.name, ChatState.Busy))
        // The starter only.
        assertEquals("Working 2: Busy, kid (from main)", read(rows(all.filter { it.chat.condition == ChatState.Busy }, known = all)))
        // The child only.
        assertEquals("Done 1: main", read(rows(all.filter { it.chat.condition == ChatState.Resting }, known = all)))
    }

    @Test fun aStarterThatEndedIsStillNamedAndOneThatsGoneIsnt() {
        val kid = s("k", "kid", ChatState.Busy, by = "m")
        val ended = s("m", "main", stage = ChatStage.Over)
        assertEquals("Working 1: kid (from main)", read(rows(one(kid), known = one(kid, ended))))
        assertEquals("Working 1: kid", read(rows(one(kid))))
        // Nor a "from" with nothing after it.
        assertEquals("Working 1: kid", read(rows(one(kid), known = one(kid, ended.copy(name = " ")))))
    }

    @Test fun anUnknownIdOrItsOwnIsNoStarter() {
        for (by in listOf("nobody", "k")) {
            val row = rows(one(s("m", "main"), s("k", "kid", by = by))).single().second.first()
            assertEquals(FamilyRow(row.item), row)
            assertEquals("kid", row.item.chat.name)
        }
    }

    @Test fun theSameIdOnTwoServersIsTwoSessions() {
        val list = listOf(
            Item("a", s("m", "main on a")), Item("b", s("m", "main on b")),
            Item("a", s("k", "kid", by = "m")), Item("b", s("k", "kid", ChatState.Busy, by = "m")),
            // Started by a session that only another server has.
            Item("b", s("x", "stray", by = "only-a")), Item("a", s("only-a", "zed")),
        )
        assertEquals("Done 6: main on a, └ kid, main on b, └ kid, stray, zed", read(rows(list)))
        val done = rows(list).single().second
        assertEquals(listOf("a", "b"), done.filter { it.under }.map { it.item.server })
    }

    @Test fun oneLevelOnlyAndNothingIsLostWhateverTheServerSays() {
        // A child's child, and two that say they started each other.
        val list = one(s("m", "main"), s("k", "kid", by = "m"), s("g", "grandkid", by = "k"), s("x", by = "y"), s("y", by = "x"))
        assertEquals("Done 5: grandkid (from kid), main, └ kid, x (from y), y (from x)", read(rows(list)))
    }

    @Test fun everySessionIsInExactlyOneRow() {
        val random = Random(7)
        repeat(500) {
            val ids = (0 until 8).map { "s$it" }
            val list = listOf("a", "b").flatMap { server ->
                ids.filter { random.nextInt(4) > 0 }.map { id ->
                    val by = (ids + "nobody")[random.nextInt(9)].takeIf { random.nextBoolean() }
                    Item(server, s(id, "n${random.nextInt(5)}", ChatState.entries[random.nextInt(3)], by = by))
                }
            }
            val folded = G.entries.filter { random.nextInt(3) == 0 }.toSet()
            val out = rows(list, folded = folded)
            assertEquals(list.toSet(), out.flatMap { it.second }.map { it.item }.toSet())
            assertEquals(list.size, out.sumOf { it.second.size })
            assertTrue(out.all { it.second.isNotEmpty() })
            for ((g, r) in out) for ((i, row) in r.withIndex()) {
                if (!row.under) {
                    assertFalse(row.goesOn)
                    assertEquals(g, group(row.item.chat))
                    continue
                }
                assertFalse(g in folded)
                assertFalse(row.item.chat.condition == ChatState.YourTurn)
                // Above it: its starter, or another of its children, whose line goes on to it.
                val above = r[i - 1]
                if (above.under) assertTrue(above.goesOn && above.starter?.ref == row.starter?.ref) else assertEquals(row.starter?.ref, above.item.chat.ref)
                assertEquals(row.goesOn, r.getOrNull(i + 1)?.let { it.under } == true)
                assertEquals(above.item.server, row.item.server)
            }
        }
    }

    @Test fun aListWithoutChildrenIsTheListAsItWas() {
        val list = one(s("b"), s("a", condition = ChatState.Busy), s("c", condition = ChatState.YourTurn))
        assertEquals(groups(list).map { (g, l) -> g to l.map { FamilyRow(it) } }, rows(list))
    }

    @Test fun aStarterThatWentOnAsAnotherSessionIsThatOne() {
        val kid = s("k", by = "m")
        val codex = s("m2", "main on codex")
        val known = listOf(s("m", "main", stage = ChatStage.Over, movedTo = "m2"), codex, kid).associateBy { it.ref }
        assertEquals(codex, starterOf(kid, known::get))
        // Moved to one that isn't here: the one that is.
        assertEquals("m", starterOf(kid, (known - "m2")::get)?.ref)
        // A rewind's copy took its place; the old one is gone.
        assertEquals(codex, starterOf(kid, (known - "m")::get, replacedBy = { if (it == "m") "m2" else null }))
        // Going round in circles, or ending at itself, is nobody.
        assertNull(starterOf(kid, { null }, replacedBy = { if (it == "m") "n" else "m" }))
        assertNull(starterOf(kid, known::get, replacedBy = { null }).takeIf { it?.ref == "k" })
        assertNull(starterOf(kid, mapOf("k" to kid)::get, replacedBy = { if (it == "m") "k" else null }))
    }

    @Test fun whatASessionStartedIsTheOpenOnesThenTheEndedEachInTheOrderTheyWereStarted() {
        val all = listOf(
            s("m"), s("late", by = "m", made = 30), s("gone", by = "m", made = 5, stage = ChatStage.Over),
            s("first", condition = ChatState.Busy, by = "m", made = 10), s("other", by = "n", made = 1), s("plain"),
        )
        val by = all.associateBy { it.ref }
        assertEquals(listOf("first", "late", "gone"), startedFrom("m", all) { starterOf(it, by::get) }.map { it.ref })
        assertEquals(emptyList<Chat>(), startedFrom("n", all) { starterOf(it, by::get) })
    }

    @Test fun startedByIsReadFromTheSessionsIsolation() {
        fun read(json: String) = Isolation.read(JSONObject(json))!!.startedBy
        assertEquals("s-main", read("""{"network":"internet","directories":[],"startedBy":"s-main"}"""))
        // An older server, and what isn't an id.
        assertNull(read("""{"network":"internet","directories":[]}"""))
        for (odd in listOf("null", "\"\"", "\" \"", "7", "{}")) assertNull(read("""{"network":"internet","directories":[],"startedBy":$odd}"""))
    }
}

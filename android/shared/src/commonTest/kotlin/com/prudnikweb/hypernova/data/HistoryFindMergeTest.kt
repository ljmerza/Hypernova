package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ses(id: String, name: String = "", project: String = "app", activity: String = "", at: Long = 0L) = Chat(
    tag = "#000000", ref = id, name = name, workspace = project, condition = ChatState.Resting,
    llm = "m", permissionLevel = "default", busyWith = activity, touchedTime = at,
)

private fun hit(id: String) = TextHit(id = id, snippet = "", marks = emptyList(), fromClaude = false, matches = 1)

private fun hits(vararg ids: String) = TextHits(ids.map { hit(it) }, partial = false)

private fun ids(list: List<Chat>) = list.map { it.ref }

class HistoryFindMergeTest {
    private val a = ses("a", name = "Fix the parser", project = "core", at = 100)
    private val b = ses("b", name = "Write docs", project = "web", at = 300)
    private val c = ses("c", name = "Login bug", project = "core", at = 200)
    private val d = ses("d", name = "Deploy", project = "web", at = 50)
    private val ended = listOf(a, b, c, d)

    @Test fun nullHitsGiveLocalAsItIs() {
        val local = listOf(c, a)
        assertSame(local, PastSearch.merge(ended, local, null))
    }

    @Test fun emptyHitsGiveLocalAsItIs() {
        val local = listOf(c, a)
        assertSame(local, PastSearch.merge(ended, local, TextHits(emptyList(), partial = true)))
    }

    @Test fun hitOnSessionAlreadyFoundAddsNothing() {
        val local = listOf(c, a)
        assertSame(local, PastSearch.merge(ended, local, hits("a", "c", "a")))
    }

    @Test fun hitOnSessionNotFoundIsAdded() {
        val local = listOf(a)
        assertEquals(listOf("b", "a"), ids(PastSearch.merge(ended, local, hits("b"))))
    }

    @Test fun hitOnSessionNotInEndedAddsNothing() {
        val local = listOf(a)
        assertSame(local, PastSearch.merge(ended, local, hits("zz")))
        assertEquals(listOf("a", "d"), ids(PastSearch.merge(ended, local, hits("zz", "d"))))
    }

    @Test fun eachAddedOnce() {
        val local = listOf(a)
        assertEquals(listOf("c", "a"), ids(PastSearch.merge(ended, local, hits("c", "c", "c"))))
        // Even if the list itself holds the session twice.
        assertEquals(listOf("c", "a"), ids(PastSearch.merge(listOf(a, c, c), local, hits("c"))))
    }

    @Test fun projectNarrowsTheAddedOnes() {
        val local = listOf(a)
        assertEquals(listOf("c", "a"), ids(PastSearch.merge(ended, local, hits("b", "c", "d"), project = "core")))
        assertSame(local, PastSearch.merge(ended, local, hits("b", "d"), project = "core"))
    }

    @Test fun resultIsNewestFirst() {
        val local = listOf(c, a)
        assertEquals(listOf("b", "c", "a", "d"), ids(PastSearch.merge(ended, local, hits("d", "b"))))
    }

    @Test fun emptyLocalGetsTheHits() {
        assertEquals(listOf("b", "d"), ids(PastSearch.merge(ended, emptyList(), hits("d", "b"))))
    }

    @Test fun equalTimesKeepLocalFirst() {
        val x = ses("x", at = 5)
        val y = ses("y", at = 5)
        assertEquals(listOf("x", "y"), ids(PastSearch.merge(listOf(y, x), listOf(x), hits("y"))))
    }

    @Test fun rowsWithoutAnything() {
        val rows = PastSearch.rows(ended)
        assertEquals(listOf("b", "c", "a", "d"), rows.map { it.rowId })
        assertEquals(listOf(b, c, a, d), rows.map { it.chat })
        rows.forEach { assertSame(it.chat.ref, it.rowId) }
    }

    @Test fun rowsWithQuery() {
        val rows = PastSearch.rows(ended, "parser")
        assertEquals(listOf("a"), rows.map { it.rowId })
        assertSame(a, rows[0].chat)
    }

    @Test fun rowsWithProject() {
        assertEquals(listOf("b", "d"), PastSearch.rows(ended, project = "web").map { it.rowId })
    }

    @Test fun rowsWithHits() {
        val rows = PastSearch.rows(ended, "parser", hits = hits("d", "zz"))
        assertEquals(listOf("a", "d"), rows.map { it.rowId })
        assertEquals(listOf(a, d), rows.map { it.chat })
    }

    @Test fun rowsWithQueryProjectAndHits() {
        val rows = PastSearch.rows(ended, "login", project = "core", hits = hits("a", "b"))
        assertEquals(listOf("c", "a"), rows.map { it.rowId })
        assertEquals(listOf(c, a), rows.map { it.chat })
    }

    @Test fun rowsNothingFound() {
        assertTrue(PastSearch.rows(ended, "zzz", hits = hits("zz")).isEmpty())
    }

    @Test fun textHitsOf() {
        val first = TextHit("a", "one", emptyList(), true, 2)
        val second = TextHit("a", "two", emptyList(), false, 1)
        val th = TextHits(listOf(hit("b"), first, second), partial = false)
        assertSame(first, th.of("a"))
        assertEquals(null, th.of("zz"))
    }
}

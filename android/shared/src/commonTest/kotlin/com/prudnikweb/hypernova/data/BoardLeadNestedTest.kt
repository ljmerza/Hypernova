package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun agent(id: String, parent: String?, startedAt: Long = 0) = WorkerRecord(
    ref = id, chatRef = "s", caption = id, variety = "general", progress = "in_flight", launchTime = startedAt,
    recentTime = startedAt, callRef = null, parentWorkerRef = parent, pipelineRef = null, stage = null,
    llm = null, detached = false, busyWith = null, closeTime = null, units = null, callCount = null, finalWords = null,
)

private fun board(vararg agents: WorkerRecord) =
    WorkerBoard(workers = linkedMapOf(*agents.map { it.ref to it }.toTypedArray()), pipelines = emptyMap())

class BoardLeadNestedTest {
    private fun shape(list: List<WorkerView>) = list.map { "${it.ref}@${it.level}" }

    @Test fun treeOrderAcrossThreeLevels() {
        val b = board(
            agent("root", null),
            agent("b", "root", startedAt = 20),
            agent("a", "root", startedAt = 10),
            agent("c", "root", startedAt = 30),
            agent("a2", "a", startedAt = 9),
            agent("a1", "a", startedAt = 2),
            agent("a1y", "a1", startedAt = 8),
            agent("a1x", "a1", startedAt = 7),
            agent("c1", "c", startedAt = 1),
        )
        assertEquals(
            listOf("a@1", "a1@2", "a1x@3", "a1y@3", "a2@2", "b@1", "c@1", "c1@2"),
            shape(b.under("root", emptySet())),
        )
        assertEquals(listOf("a1x@1", "a1y@1"), shape(b.under("a1", emptySet())))
    }

    @Test fun depthLimitIsFour() {
        val chain = (1..6).map { agent("n$it", if (it == 1) "top" else "n${it - 1}", startedAt = it.toLong()) }
        val b = board(agent("top", null), *chain.toTypedArray())
        assertEquals(listOf("n1@1", "n2@2", "n3@3", "n4@4"), shape(b.under("top", emptySet())))
    }

    @Test fun wideTreeStopsAtTwelve() {
        val kids = (1..20).map { agent("k%02d".format(it), "p", startedAt = it.toLong()) }.shuffled(java.util.Random(7))
        val b = board(agent("p", null), *kids.toTypedArray())
        val out = b.under("p", emptySet())
        assertEquals(12, out.size)
        assertEquals((1..12).map { "k%02d".format(it) }, out.map { it.ref })
        assertTrue(out.all { it.level == 1 })
    }

    @Test fun deepAndWideKeepsTreeOrderUpToTheCut() {
        // Each of 4 children has 3 children of its own: 16 in all, cut at 12.
        val list = ArrayList<WorkerRecord>()
        list.add(agent("p", null))
        for (i in 1..4) {
            list.add(agent("c$i", "p", startedAt = (10 * i).toLong()))
            for (j in 1..3) list.add(agent("c$i-$j", "c$i", startedAt = (10 * i + j).toLong()))
        }
        list.reverse()
        val b = board(*list.toTypedArray())
        assertEquals(
            listOf(
                "c1@1", "c1-1@2", "c1-2@2", "c1-3@2",
                "c2@1", "c2-1@2", "c2-2@2", "c2-3@2",
                "c3@1", "c3-1@2", "c3-2@2", "c3-3@2",
            ),
            shape(b.under("p", emptySet())),
        )
    }

    @Test fun askingMarksOnlyThoseIds() {
        val b = board(agent("p", null), agent("x", "p", 1), agent("y", "p", 2), agent("z", "x", 3))
        val out = b.under("p", setOf("y", "z", "p", "other"))
        assertEquals(listOf("x", "z", "y"), out.map { it.ref })
        assertFalse(out[0].waitsOnYou)
        assertTrue(out[1].waitsOnYou)
        assertTrue(out[2].waitsOnYou)
    }

    @Test fun unknownIdAndChildlessGiveNothing() {
        val b = board(agent("p", null), agent("x", "p"))
        assertTrue(b.under("nobody", emptySet()).isEmpty())
        assertTrue(b.under("x", emptySet()).isEmpty())
        assertTrue(WorkerBoard.Nothing.under("p", emptySet()).isEmpty())
    }

    @Test fun loopOfParentsEndsAtTheLevelLimit() {
        val b = board(agent("a", "b", 1), agent("b", "a", 2))
        assertEquals(listOf("b@1", "a@2", "b@3", "a@4"), shape(b.under("a", emptySet())))
        val self = board(agent("s", "s"))
        assertEquals(listOf("s@1", "s@2", "s@3", "s@4"), shape(self.under("s", emptySet())))
    }

    @Test fun cardsCarryTheAgent() {
        val b = board(agent("p", null), agent("x", "p", startedAt = 42))
        val v = b.under("p", emptySet()).single()
        assertEquals(WorkerState.InFlight, v.condition)
        assertEquals(42L, v.launchTime)
        assertEquals("x", v.caption)
    }
}

package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.Attention.Gone
import com.prudnikweb.hypernova.data.Attention.Show
import com.prudnikweb.hypernova.data.Attention.UNDO_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperRulesAttentionTest {
    private val t0 = 1_000_000L
    private val empty: Map<String, Gone> = emptyMap()

    @Test fun neverSwipedShowsCard() {
        assertEquals(Show.Card, Attention.show(empty, "signin", "out", t0))
        val other = Attention.dismiss(empty, "provider", "down", t0)
        assertEquals(Show.Card, Attention.show(other, "signin", "out", t0))
    }

    @Test fun justSwipedOffersUndo() {
        val g = Attention.dismiss(empty, "signin", "out", t0)
        assertEquals(Show.Undo, Attention.show(g, "signin", "out", t0))
        assertEquals(Show.Undo, Attention.show(g, "signin", "out", t0 + 1))
        assertEquals(Show.Undo, Attention.show(g, "signin", "out", t0 + UNDO_MS - 1))
    }

    @Test fun exactlyAtUndoMsShowsNothing() {
        val g = Attention.dismiss(empty, "signin", "out", t0)
        assertEquals(Show.Nothing, Attention.show(g, "signin", "out", t0 + UNDO_MS))
        assertEquals(Show.Nothing, Attention.show(g, "signin", "out", t0 + UNDO_MS + 1))
        assertEquals(Show.Nothing, Attention.show(g, "signin", "out", t0 + 10 * UNDO_MS))
    }

    @Test fun settledAtOnceShowsNothingWhateverTheTime() {
        val g = Attention.settle(Attention.dismiss(empty, "signin", "out", t0), "signin")
        assertEquals(Gone("out", t0, true), g["signin"])
        for (now in listOf(t0 - 5_000L, t0, t0 + 1, t0 + UNDO_MS - 1, t0 + UNDO_MS, t0 + 100 * UNDO_MS)) {
            assertEquals("at $now", Show.Nothing, Attention.show(g, "signin", "out", now))
        }
    }

    @Test fun clockSetBackCountsAsLessThanUndoMs() {
        val g = Attention.dismiss(empty, "signin", "out", t0)
        assertEquals(Show.Undo, Attention.show(g, "signin", "out", t0 - 1))
        assertEquals(Show.Undo, Attention.show(g, "signin", "out", t0 - 10 * UNDO_MS))
        assertEquals(Show.Undo, Attention.show(g, "signin", "out", 0L))
    }

    @Test fun undoBringsTheCardBack() {
        val g = Attention.dismiss(empty, "signin", "out", t0)
        val back = Attention.undo(g, "signin")
        assertFalse(back.containsKey("signin"))
        assertEquals(Show.Card, Attention.show(back, "signin", "out", t0 + 1))
        // undo after settling also brings it back
        val settledBack = Attention.undo(Attention.settle(g, "signin"), "signin")
        assertEquals(Show.Card, Attention.show(settledBack, "signin", "out", t0 + UNDO_MS))
    }

    @Test fun undoWithoutEntryLeavesContentAlone() {
        val g = Attention.dismiss(empty, "a", "x", t0)
        assertEquals(g, Attention.undo(g, "b"))
        assertEquals(empty, Attention.undo(empty, "a"))
    }

    @Test fun changedStateShowsCardThenForgetChangedDropsEntry() {
        val g = Attention.settle(Attention.dismiss(empty, "provider", "codex:down", t0), "provider")
        // a new message: the card shows, while the entry is still there
        assertEquals(Show.Card, Attention.show(g, "provider", "codex:slow", t0 + UNDO_MS))
        assertTrue(g.containsKey("provider"))
        // the old message back without forgetting stays hidden
        assertEquals(Show.Nothing, Attention.show(g, "provider", "codex:down", t0 + UNDO_MS))
        val forgot = Attention.forgetChanged(g, "provider", "codex:slow")
        assertFalse(forgot.containsKey("provider"))
        // now the old state shows again too
        assertEquals(Show.Card, Attention.show(forgot, "provider", "codex:down", t0 + UNDO_MS))
    }

    @Test fun forgetChangedReturnsSameMapWhenNothingToDo() {
        val g = Attention.dismiss(empty, "provider", "down", t0)
        assertSame(g, Attention.forgetChanged(g, "provider", "down"))
        assertSame(g, Attention.forgetChanged(g, "other", "anything"))
        assertSame(empty, Attention.forgetChanged(empty, "provider", "down"))
    }

    @Test fun settleReturnsSameMapWithoutEntry() {
        val g = Attention.dismiss(empty, "provider", "down", t0)
        assertSame(g, Attention.settle(g, "other"))
        assertSame(empty, Attention.settle(empty, "provider"))
    }

    @Test fun settleKeepsStateAndAt() {
        val g = Attention.dismiss(empty, "a", "x", t0)
        val s = Attention.settle(g, "a")
        assertEquals(Gone("x", t0, true), s["a"])
        assertEquals(1, s.size)
    }

    @Test fun dismissReplacesEarlierEntryAndResetsSettled() {
        val first = Attention.settle(Attention.dismiss(empty, "net", "unreachable", t0), "net")
        val later = t0 + 50_000L
        val again = Attention.dismiss(first, "net", "slow", later)
        assertEquals(Gone("slow", later, false), again["net"])
        assertEquals(1, again.size)
        assertEquals(Show.Undo, Attention.show(again, "net", "slow", later + 1))
        // same state swiped again also starts a fresh Undo window
        val same = Attention.dismiss(first, "net", "unreachable", later)
        assertEquals(Gone("unreachable", later), same["net"])
        assertEquals(Show.Undo, Attention.show(same, "net", "unreachable", later))
    }

    @Test fun severalIdsAreIndependent() {
        var g = empty
        g = Attention.dismiss(g, "signin", "out", t0)
        g = Attention.dismiss(g, "provider", "down", t0 + 1_000L)
        g = Attention.dismiss(g, "net", "unreachable", t0 + 2_000L)
        g = Attention.settle(g, "provider")
        assertEquals(Gone("out", t0), g["signin"])
        assertEquals(Gone("down", t0 + 1_000L, true), g["provider"])
        assertEquals(Gone("unreachable", t0 + 2_000L), g["net"])

        val now = t0 + UNDO_MS + 500L
        assertEquals(Show.Nothing, Attention.show(g, "signin", "out", now))
        assertEquals(Show.Nothing, Attention.show(g, "provider", "down", now))
        assertEquals(Show.Undo, Attention.show(g, "net", "unreachable", now))
        assertEquals(Show.Card, Attention.show(g, "account", "anything", now))

        val undone = Attention.undo(g, "signin")
        assertEquals(g - "signin", undone)
        val forgot = Attention.forgetChanged(g, "net", "ok")
        assertEquals(g - "net", forgot)
        val settled = Attention.settle(g, "net")
        assertEquals(g["signin"], settled["signin"])
        assertEquals(g["provider"], settled["provider"])
        assertEquals(Gone("unreachable", t0 + 2_000L, true), settled["net"])
    }

    @Test fun givenMapIsNeverChanged() {
        val base = Attention.dismiss(Attention.dismiss(empty, "a", "x", t0), "b", "y", t0 + 1)
        val mutable = HashMap(base)
        val copy = HashMap(mutable)

        Attention.show(mutable, "a", "x", t0)
        Attention.dismiss(mutable, "a", "z", t0 + 9)
        Attention.dismiss(mutable, "c", "w", t0 + 9)
        Attention.undo(mutable, "a")
        Attention.settle(mutable, "b")
        Attention.forgetChanged(mutable, "a", "changed")
        assertEquals(copy, mutable)

        val baseCopy = LinkedHashMap(base)
        Attention.dismiss(base, "a", "z", t0 + 9)
        Attention.undo(base, "b")
        Attention.settle(base, "a")
        Attention.forgetChanged(base, "b", "changed")
        assertEquals(baseCopy, base)
    }
}

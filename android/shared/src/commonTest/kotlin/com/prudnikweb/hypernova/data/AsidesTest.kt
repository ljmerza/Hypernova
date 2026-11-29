package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "/btw" from the prompt box (data/Asides.kt): what goes as a side question, and its line in the chat. */
class AsidesTest {
    private fun aside(id: String, at: Long, state: String = Aside.ASKING, q: String = "why $id?") = Aside(id, q, state, null, null, false, at)

    @Test fun onlyBtwWithAQuestionIsASideQuestion() {
        assertEquals("why is it slow?", Asides.sideQuestion("/btw why is it slow?"))
        assertEquals("I'm testing the btw", Asides.sideQuestion("  /btw I'm testing the btw \n"))
        // Lines are one: Claude Code puts the question on one line.
        assertEquals("first second", Asides.sideQuestion("/btw first\nsecond"))
        assertNull(Asides.sideQuestion("/btw"))
        assertNull(Asides.sideQuestion("/btw   "))
        assertNull(Asides.sideQuestion("/btwx why"))
        assertNull(Asides.sideQuestion("/model opus"))
        assertNull(Asides.sideQuestion("please /btw why"))
        assertNull(Asides.sideQuestion("why is it slow?"))
    }

    @Test fun oneBeingAnsweredThatTheServerNoLongerHasIsUnseen() {
        val id = "s-asides-heard"
        Asides.note(id, aside("h1", 100))
        // The server answers none (it restarted and forgot it).
        Asides.heard(id, null)
        assertEquals(Aside.UNSEEN, Asides.last(id)!!.state)
        // Its word on the one being answered is noted as it is.
        Asides.note(id, aside("h2", 200))
        Asides.heard(id, aside("h2", 200, Aside.ASKING))
        assertTrue(Asides.last(id)!!.asking)
        Asides.heard(id, aside("h2", 200, Aside.ANSWERED))
        assertEquals(Aside.ANSWERED, Asides.last(id)!!.state)
        // One only this phone has, still on its way, is left alone.
        Asides.note(id, aside("local:h3", 300))
        Asides.heard(id, null)
        assertTrue(Asides.last(id)!!.asking)
    }

    @Test fun anUpdateReplacesItInPlaceAndKeepsWhereItWasAsked() {
        val a = aside("a", 100)
        val list = Asides.merged(emptyList(), a, chat = true)
        val answered = a.copy(condition = Aside.ANSWERED, answer = "Because.")
        // The poll doesn't know where it was asked: it stays the prompt box's.
        val next = Asides.merged(list, answered, chat = false)
        assertEquals(1, next.size)
        assertEquals(Aside.ANSWERED, next[0].aside.state)
        assertTrue(next[0].chat)
    }

    @Test fun keptOldestFirstAndOnlyTheNewest() {
        var list = emptyList<Asides.Entry>()
        list = Asides.merged(list, aside("b", 200), chat = true)
        list = Asides.merged(list, aside("a", 100), chat = false)
        assertEquals(listOf("a", "b"), list.map { it.aside.id })
        for (i in 0 until Asides.MAX + 5) list = Asides.merged(list, aside("n$i", 1000L + i), chat = true)
        assertEquals(Asides.MAX, list.size)
        assertEquals("n${Asides.MAX + 4}", list.last().aside.id)
    }

    @Test fun itsLineIsClaudeCodesOwnCommandAsTyped() {
        val e = Asides.event(Asides.Entry(aside("x", 5, q = "I'm testing the btw"), chat = true))
        assertEquals("${Asides.KEY}x", e.ref)
        assertEquals("/btw I'm testing the btw", e.content)
        assertEquals(ShortcutCall("/btw", "I'm testing the btw", "local"), e.slashCall)
        assertEquals(ShortcutKind.Native, e.slashCall!!.variety)
    }

    @Test fun claudeCodesOwnCommandsReadAsTyped() {
        // Typed on the phone, before the Mac's copy (or with none: /btw never reaches the transcript).
        assertEquals(ShortcutKind.Native, ShortcutCall.fromText("/btw I'm testing the btw")!!.variety)
        assertEquals("I'm testing the btw", ShortcutCall.fromText("/btw I'm testing the btw")!!.arguments)
        assertEquals(ShortcutKind.Native, ShortcutCall.fromText("/model opus")!!.variety)
        assertEquals(ShortcutKind.Native, ShortcutCall.fromText("/stop")!!.variety)
        // A skill or the owner's own command stays a message with its chip.
        assertEquals(ShortcutKind.WordsSent, ShortcutCall.fromText("/hyper-cosmos make it glow")!!.variety)
    }

    @Test fun aSkillsChipKeepsEverySentenceAndLineAfterIt() {
        val words = "look at the auth changes and ignore the tests. Also check the migrations.\n\nAnd the docs."
        val c = ShortcutCall.fromText("/code-review $words")!!
        assertEquals("/code-review", c.name)
        assertEquals(words, c.arguments)
        assertEquals(ShortcutKind.WordsSent, c.variety)
        assertEquals(words, ShortcutCall.fromText("/code-review\n$words")!!.arguments)
    }

    @Test fun linesGoWhereTheyFallInTime() {
        val events = listOf<PostRecord>(
            PostRecord.Mine("u1", 100, "fix it"),
            PostRecord.Reply("a1", 200, "On it.", stillComing = false),
            PostRecord.Reply("a2", 400, "Done.", stillComing = false),
        )
        val asides = listOf(Asides.Entry(aside("late", 900), true), Asides.Entry(aside("mid", 300), true), Asides.Entry(aside("first", 50), false))
        val out = Asides.into(events, asides).map { it.ref }
        assertEquals(listOf("aside:first", "u1", "a1", "aside:mid", "a2", "aside:late"), out)
        // None: the same list back.
        assertTrue(Asides.into(events, emptyList()) === events)
    }

    // ─── The BTW tab's typed question (owner, 2026-11-12) ───

    @Test fun aTypedQuestionIsKeptPerSessionUntilCleared() {
        assertEquals("", Asides.draft("d-one"))
        Asides.draft("d-one", "why is the build slow")
        Asides.draft("d-two", "something else")
        assertEquals("why is the build slow", Asides.draft("d-one"))
        assertEquals("something else", Asides.draft("d-two"))
        // Cleared: nothing kept for it.
        Asides.draft("d-one", "")
        assertEquals("", Asides.draft("d-one"))
        assertEquals("something else", Asides.draft("d-two"))
        Asides.draft("d-two", "")
    }

    @Test fun askingClearsOnlyTheQuestionThatWasAsked() {
        Asides.draft("d-asked", "  where are the flags? ")
        Asides.asked("d-asked", "where are the flags?")
        assertEquals("", Asides.draft("d-asked"))
        // Typed on while it went: what's there now stays.
        Asides.draft("d-asked", "where are the flags? and the tests")
        Asides.asked("d-asked", "where are the flags?")
        assertEquals("where are the flags? and the tests", Asides.draft("d-asked"))
        Asides.draft("d-asked", "")
    }

    @Test fun aRewindTakesTheTypedQuestionToTheNewSession() {
        Asides.draft("d-old", "half a question")
        Asides.moved("d-old", "d-new")
        assertEquals("", Asides.draft("d-old"))
        assertEquals("half a question", Asides.draft("d-new"))
        Asides.draft("d-new", "")
    }
}

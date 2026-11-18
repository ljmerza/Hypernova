package com.prudnikweb.hypernova.widget.rules

import com.prudnikweb.hypernova.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class NeedsLooksTest {
    private val zone = TimeZone.getTimeZone("UTC")
    private val now = 1_780_000_000_000L

    // ---- the header ----

    @Test fun theHeaderShowsTheCountAboveZero() {
        val h = HeaderRule.look(count = 3, paired = true, live = true, updatedAt = now, now = now, zone = zone)
        assertEquals("3", h.count)
        assertNull(h.note)
        assertEquals(Say.Join(listOf(Say.Plural(R.plurals.widget_a11y_count, 3, listOf(3)))), h.speech)
    }

    @Test fun theHeaderHidesAZeroCount() {
        val h = HeaderRule.look(count = 0, paired = true, live = true, updatedAt = now, now = now, zone = zone)
        assertNull(h.count)
        assertEquals(Say.Join(listOf(Say.Res(R.string.widget_nothing))), h.speech)
    }

    @Test fun theLastUpdatedNoteWhileNothingKeepsItCurrent() {
        val h = HeaderRule.look(count = 1, paired = true, live = false, updatedAt = now - 60_000, now = now, zone = zone)
        val note = Say.Res(R.string.widget_last_updated, listOf(Say.Clock(now - 60_000, TimeReading.Form.Clock)))
        assertEquals(note, h.note)
        assertEquals(Say.Join(listOf(Say.Plural(R.plurals.widget_a11y_count, 1, listOf(1)), note)), h.speech)
        // Its form follows how a time reads.
        val old = HeaderRule.look(count = 0, paired = true, live = false, updatedAt = now - 10L * 86_400_000, now = now, zone = zone)
        assertEquals(Say.Res(R.string.widget_last_updated, listOf(Say.Clock(now - 10L * 86_400_000, TimeReading.Form.Date))), old.note)
    }

    @Test fun noNoteWhenLiveUnpairedOrWithoutATime() {
        assertNull(HeaderRule.look(count = 0, paired = true, live = true, updatedAt = now, now = now, zone = zone).note)
        assertNull(HeaderRule.look(count = 0, paired = false, live = false, updatedAt = now, now = now, zone = zone).note)
        assertNull(HeaderRule.look(count = 0, paired = true, live = false, updatedAt = 0, now = now, zone = zone).note)
    }

    // ---- the empty list ----

    @Test fun emptyNotPaired() {
        assertEquals(EmptyLook(Say.Res(R.string.widget_no_computer), Say.Res(R.string.widget_pair)), EmptyRule.look(false, false, false, emptyList()))
    }

    @Test fun emptyNothingKnownYet() {
        assertEquals(EmptyLook(Say.Res(R.string.widget_connecting), null), EmptyRule.look(true, true, false, emptyList()))
        assertEquals(EmptyLook(Say.Res(R.string.widget_app_only), null), EmptyRule.look(true, false, false, listOf("a")))
    }

    @Test fun emptyNothingWaits() {
        val nothing = Say.Res(R.string.widget_nothing)
        assertEquals(EmptyLook(nothing, Say.Res(R.string.widget_cant_reach, listOf("studio, attic"))), EmptyRule.look(true, true, true, listOf("studio", "attic")))
        assertEquals(EmptyLook(nothing, Say.Res(R.string.widget_cant_reach, listOf("studio"))), EmptyRule.look(true, false, true, listOf("studio")))
        assertEquals(EmptyLook(nothing, Say.Res(R.string.widget_app_only)), EmptyRule.look(true, false, true, emptyList()))
        assertEquals(EmptyLook(nothing, null), EmptyRule.look(true, true, true, emptyList()))
    }

    // ---- a computer's line ----

    @Test fun aComputersLine() {
        val l = ServerRule.look("studio", 2, offline = false)
        assertEquals(Say.Plain("studio"), l.name)
        assertEquals("2", l.count)
        assertFalse(l.offline)
        assertEquals(Say.Join(listOf(Say.Plural(R.plurals.widget_a11y_server, 2, listOf(2, Say.Plain("studio"))))), l.speech)
    }

    @Test fun aBlankNameIsComputerAndOfflineIsSaid() {
        val l = ServerRule.look("  ", 1, offline = true)
        assertEquals(Say.Res(R.string.widget_computer), l.name)
        assertTrue(l.offline)
        assertEquals(
            Say.Join(listOf(Say.Plural(R.plurals.widget_a11y_server, 1, listOf(1, Say.Res(R.string.widget_computer))), Say.Res(R.string.widget_offline))),
            l.speech,
        )
    }

    // ---- a session's row ----

    private fun facts(
        title: String = "Fix the build",
        project: String = "api",
        kind: AskKind = AskKind.Tool,
        tool: String = "Bash",
        detail: String = "git status",
        whole: Boolean = true,
        more: Int = 0,
        deny: Boolean = true,
        allow: Boolean = true,
        note: AnswerNote? = null,
        dimmed: Boolean = false,
    ) = RowFacts(title = title, project = project, kind = kind, tool = tool, detail = detail, whole = whole, more = more, deny = deny, allow = allow, note = note, dimmed = dimmed)

    @Test fun theTitleFallsBackToTheProjectThenUntitled() {
        assertEquals(Say.Plain("Fix the build"), RowRule.look(facts()).title)
        assertEquals(Say.Plain("api"), RowRule.look(facts(title = "")).title)
        assertEquals(Say.Res(R.string.untitled_session), RowRule.look(facts(title = " ", project = "")).title)
        assertEquals(Tone.Ink, RowRule.look(facts()).titleTone)
        assertEquals(Tone.Quiet, RowRule.look(facts(dimmed = true)).titleTone)
    }

    @Test fun moreOnlyAboveZero() {
        assertNull(RowRule.look(facts()).more)
        assertEquals(Say.Plural(R.plurals.widget_more, 2, listOf(2)), RowRule.look(facts(more = 2)).more)
    }

    @Test fun theTags() {
        for (k in listOf(AskKind.Tool, AskKind.Terminal, AskKind.Question, AskKind.Plan)) {
            val l = RowRule.look(facts(kind = k))
            assertEquals(Say.Res(R.string.console_tag_ask), l.tag)
            assertEquals(Tone.Amber, l.tagFill)
            assertEquals(Tone.Quiet, RowRule.look(facts(kind = k, dimmed = true)).tagFill)
        }
        val w = RowRule.look(facts(kind = AskKind.Waiting))
        assertEquals(Say.Res(R.string.console_tag_wait), w.tag)
        assertEquals(Tone.Quiet, w.tagFill)
    }

    @Test fun eachKindsWords() {
        assertEquals(Say.Plain("Bash"), RowRule.look(facts(kind = AskKind.Tool, tool = "Bash")).waitsOn)
        assertEquals(Say.Res(R.string.widget_kind_tool), RowRule.look(facts(kind = AskKind.Tool, tool = "")).waitsOn)
        assertEquals(Say.Plain("Bash command"), RowRule.look(facts(kind = AskKind.Terminal, tool = "Bash command")).waitsOn)
        assertEquals(Say.Res(R.string.widget_kind_terminal), RowRule.look(facts(kind = AskKind.Terminal, tool = "")).waitsOn)
        assertEquals(Say.Res(R.string.widget_question), RowRule.look(facts(kind = AskKind.Question, tool = "")).waitsOn)
        assertEquals(Say.Res(R.string.widget_plan), RowRule.look(facts(kind = AskKind.Plan, tool = "")).waitsOn)
        assertEquals(Say.Res(R.string.widget_kind_waiting), RowRule.look(facts(kind = AskKind.Waiting, tool = "")).waitsOn)
        assertEquals(Tone.Amber, RowRule.look(facts()).waitsOnTone)
        assertEquals(Tone.Quiet, RowRule.look(facts(dimmed = true)).waitsOnTone)
    }

    @Test fun theProjectOnlyWhenBothItAndTheTitleShow() {
        assertEquals("api", RowRule.look(facts()).project)
        assertNull(RowRule.look(facts(title = "")).project)
        assertNull(RowRule.look(facts(project = " ")).project)
    }

    @Test fun thePromptSign() {
        assertEquals("$ ", RowRule.look(facts(tool = "Bash")).command!!.prompt)
        assertEquals("$ ", RowRule.look(facts(kind = AskKind.Terminal, tool = "bash command")).command!!.prompt)
        assertEquals("› ", RowRule.look(facts(tool = "Read")).command!!.prompt)
        assertEquals("› ", RowRule.look(facts(kind = AskKind.Terminal, tool = "")).command!!.prompt)
        assertEquals(Tone.Amber, RowRule.look(facts()).command!!.promptTone)
        assertEquals(Tone.Quiet, RowRule.look(facts(dimmed = true, deny = false, allow = false)).command!!.promptTone)
    }

    @Test fun wholeBesideAllowElseTwoLines() {
        val whole = RowRule.look(facts(detail = "a\nb\nc")).command!!
        assertEquals("a\nb\nc", whole.text)
        assertEquals(Int.MAX_VALUE, whole.maxLines)
        assertEquals(2, RowRule.look(facts(allow = false)).command!!.maxLines)
        assertNull(RowRule.look(facts()).prose)
    }

    @Test fun aCutOrMaskedCommandBesideAllowStaysAtTwoLines() {
        for (k in listOf(AskKind.Tool, AskKind.Terminal)) {
            val l = RowRule.look(facts(kind = k, detail = "export TOKEN=••• && " + "x".repeat(150), whole = false))
            assertEquals(2, l.command!!.maxLines)
            assertTrue(l.deny)
            assertTrue(l.allow)
            assertFalse(l.open)
            // Not whole and no Allow: two lines with Open, as before.
            assertEquals(2, RowRule.look(facts(kind = k, whole = false, deny = false, allow = false, dimmed = true)).command!!.maxLines)
            // Whole but kept (no Allow): two lines with Open.
            val kept = RowRule.look(facts(kind = k, detail = "a\nb\nc", deny = false, allow = false, dimmed = true))
            assertEquals(2, kept.command!!.maxLines)
            assertTrue(kept.open)
            assertFalse(kept.allow)
        }
    }

    @Test fun otherKindsAreProseOfThreeLines() {
        val q = RowRule.look(facts(kind = AskKind.Question, tool = "", detail = "Which one?", deny = false, allow = false))
        assertNull(q.command)
        assertEquals("Which one?", q.prose)
        assertEquals(3, RowRule.PROSE_LINES)
        assertEquals("waiting", RowRule.look(facts(kind = AskKind.Waiting, detail = "waiting", allow = false, deny = false)).prose)
    }

    @Test fun anEmptyDetailHidesBoth() {
        val l = RowRule.look(facts(detail = "", allow = false))
        assertNull(l.command)
        assertNull(l.prose)
        assertNull(RowRule.look(facts(kind = AskKind.Plan, detail = "")).prose)
    }

    @Test fun theNotes() {
        assertNull(RowRule.look(facts()).note)
        RowRule.look(facts(note = AnswerNote.Allowing)).let {
            assertEquals(Say.Res(R.string.widget_allowing), it.note)
            assertEquals(Tone.Accent, it.noteTone)
        }
        RowRule.look(facts(note = AnswerNote.Denying)).let {
            assertEquals(Say.Res(R.string.widget_denying), it.note)
            assertEquals(Tone.Muted, it.noteTone)
        }
        RowRule.look(facts(note = AnswerNote.Failed)).let {
            assertEquals(Say.Res(R.string.widget_failed), it.note)
            assertEquals(Tone.Danger, it.noteTone)
        }
    }

    @Test fun theButtons() {
        fun buttons(f: RowFacts) = RowRule.look(f).let { Triple(it.deny, it.allow, it.open) }
        assertEquals(Triple(true, true, false), buttons(facts()))
        assertEquals(Triple(true, false, true), buttons(facts(allow = false)))
        assertEquals(Triple(false, false, true), buttons(facts(allow = false, deny = false)))
        // An answer on its way hides all three.
        assertEquals(Triple(false, false, false), buttons(facts(note = AnswerNote.Allowing)))
        assertEquals(Triple(false, false, false), buttons(facts(note = AnswerNote.Denying, allow = false)))
        // One that didn't get through isn't on its way: the buttons are back beside the note.
        assertEquals(Triple(true, true, false), buttons(facts(note = AnswerNote.Failed)))
        assertEquals(Triple(true, false, true), buttons(facts(note = AnswerNote.Failed, allow = false)))
    }

    @Test fun whatTalkBackHears() {
        val l = RowRule.look(facts())
        assertEquals(Say.Res(R.string.widget_a11y_deny, listOf("git status")), l.denySpeech)
        assertEquals(Say.Res(R.string.widget_a11y_allow, listOf("git status")), l.allowSpeech)
        assertEquals(Say.Res(R.string.widget_a11y_open, listOf(Say.Plain("Fix the build"))), l.openSpeech)
        assertEquals(Say.Res(R.string.widget_a11y_row, listOf(Say.Plain("Fix the build"), Say.Plain("Bash"), "git status")), l.rowSpeech)
        val plain = RowRule.look(facts(title = "", project = "", kind = AskKind.Waiting, detail = ""))
        assertEquals(Say.Res(R.string.widget_a11y_row_plain, listOf(Say.Res(R.string.untitled_session), Say.Res(R.string.widget_kind_waiting))), plain.rowSpeech)
    }

    @Test fun aDimmedRowsBox() {
        assertTrue(RowRule.look(facts()).boxAnswerable)
        assertFalse(RowRule.look(facts(dimmed = true, deny = false, allow = false)).boxAnswerable)
    }

    @Test fun dimmedRowsOnlyFromKeptOrOfflineGroups() {
        assertFalse(RowRule.dimmed(kept = false, offline = false))
        assertTrue(RowRule.dimmed(kept = true, offline = false))
        assertTrue(RowRule.dimmed(kept = false, offline = true))
    }
}

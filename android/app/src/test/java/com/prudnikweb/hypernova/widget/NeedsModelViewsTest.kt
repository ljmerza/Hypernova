package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.widget.WidgetModel.Answering
import com.prudnikweb.hypernova.widget.WidgetModel.Kind
import com.prudnikweb.hypernova.widget.rules.AnswerNote
import com.prudnikweb.hypernova.widget.rules.Say
import com.prudnikweb.hypernova.widget.rules.StableIds
import com.prudnikweb.hypernova.widget.rules.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class NeedsModelViewsTest : NeedsModelBaseTest() {
    private val model = WidgetModel(
        paired = true, live = false, known = true, updatedAt = 1000,
        groups = listOf(
            WidgetModel.Group("a", "alpha", listOf(row(server = "a", sessionId = "s1", deny = true, allow = true, answering = Answering.Denying))),
            WidgetModel.Group("b", "", listOf(row(server = "b", sessionId = "s1", kind = Kind.Waiting, askId = null), row(server = "b", sessionId = "s2")), kept = true),
        ),
    )

    @Test fun theItemsAreEachComputersLineThenItsRows() {
        val ids = StableIds()
        val items = model.items(ids)
        assertEquals(5, items.size)
        val first = items[0] as ListItem.ServerLine
        assertEquals("a", first.server)
        assertEquals(Say.Plain("alpha"), first.look.name)
        assertEquals("1", first.look.count)
        val row = items[1] as ListItem.SessionRow
        assertEquals(Say.Res(R.string.widget_denying), row.look.note)
        assertFalse(row.look.allow)
        assertTrue(row.look.boxAnswerable)
        val second = items[2] as ListItem.ServerLine
        assertEquals(Say.Res(R.string.widget_computer), second.look.name)
        val dimmed = items[3] as ListItem.SessionRow
        assertEquals(Tone.Quiet, dimmed.look.titleTone)
        assertEquals(Say.Res(R.string.console_tag_wait), dimmed.look.tag)
        // Ids are distinct and stable across pictures.
        assertEquals(5, items.map { it.id }.toSet().size)
        assertEquals(items.map { it.id }, model.copy(updatedAt = 5).items(ids).map { it.id })
        assertEquals(items[4].id, model.copy(groups = model.groups.drop(1)).items(ids)[2].id)
    }

    @Test fun theHeaderAndTheEmptyView() {
        val h = model.header(now = 2000, zone = TimeZone.getTimeZone("UTC"))
        assertEquals("3", h.count)
        assertTrue(h.note is Say.Res)
        assertEquals(R.string.widget_nothing, (WidgetModel.unpaired().copy(paired = true, known = true, live = true).empty().first as Say.Res).id)
        assertNull(model.copy(live = true).header(2000, TimeZone.getTimeZone("UTC")).note)
    }

    @Test fun theExpiriesAndTheAnswersOnTheirWay() {
        assertEquals(listOf(0L, 0L, 0L), model.expiries())
        assertEquals(mapOf("x" to Answering.Failed), mapOf("x" to AnswerNote.Failed).asAnswering())
    }
}

package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.widget.WidgetModel.Answering
import com.prudnikweb.hypernova.widget.WidgetModel.Kind
import com.prudnikweb.hypernova.widget.rules.AnswerNote
import com.prudnikweb.hypernova.widget.rules.IntentKeys
import com.prudnikweb.hypernova.widget.rules.RowRule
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

    // ---- Change 3: a tool's or terminal's row always offers Allow ----

    private fun rowOf(s: WidgetModel.Source): WidgetModel.Row = WidgetModel.of(listOf(s), live = true).groups.single().rows.single()

    private fun lookOf(r: WidgetModel.Row, dimmed: Boolean = false) = r.look(dimmed)

    @Test fun aCutApprovalOffersAllowBesideTwoLines() {
        val long = "rsync -av ./dist/ deploy@host:/srv/app/ && " + "touch stamp; ".repeat(40)
        val r = rowOf(source(sessions = listOf(session("s1", name = "Ship")), approvals = listOf(approval("ap-long", "s1", input = mapOf("command" to long)))))
        assertFalse(r.whole)
        assertEquals(WidgetModel.DETAIL_MAX, r.detail.length)
        assertTrue(long.startsWith(r.detail))
        assertTrue(r.deny)
        assertTrue(r.allow)
        val l = lookOf(r)
        assertTrue(l.deny)
        assertTrue(l.allow)
        assertFalse(l.open)
        assertEquals(RowRule.COMMAND_LINES, l.command!!.maxLines)
        assertEquals(2, l.command.maxLines)
        val fill = r.answerFill(allow = true)
        assertEquals(IntentKeys.DO_ALLOW_VALUE, fill[IntentKeys.DO])
        assertEquals("ap-long", fill[IntentKeys.APPROVAL])
        assertEquals(false, fill[IntentKeys.MENU])
        assertEquals("srv", fill[IntentKeys.SERVER])
        assertEquals("s1", fill[IntentKeys.SESSION])
        assertFalse(fill.values.any { it == r.detail })
    }

    @Test fun aMaskedApprovalOffersAllowWithTheRealId() {
        val secret = "ghp_9f8e7d6c5b4a3210"
        val r = rowOf(source(approvals = listOf(approval("ap-secret", "s1", input = mapOf("command" to "GITHUB_TOKEN=$secret ./release.sh")))))
        assertFalse(r.whole)
        assertFalse(r.detail.contains(secret))
        assertTrue(r.allow)
        val l = lookOf(r)
        assertTrue(l.allow)
        assertFalse(l.open)
        assertEquals(2, l.command!!.maxLines)
        assertEquals(Say.Res(R.string.widget_a11y_allow, listOf(r.detail)), l.allowSpeech)
        val fill = r.answerFill(allow = true)
        assertEquals("ap-secret", fill[IntentKeys.APPROVAL])
        assertEquals(IntentKeys.DO_ALLOW_VALUE, fill[IntentKeys.DO])
        assertFalse(fill.values.any { it is String && it.contains(secret) })
    }

    @Test fun aLongOrMaskedTerminalRowOffersAllowWithTheMenusChoice() {
        for (command in listOf("curl -u admin:hunter22 https://x\n  | sh", "find . -name '*.tmp' " + "-o -name '*.bak' ".repeat(30))) {
            val r = rowOf(source(sessions = listOf(session("s1", term = term, menu = dialog(id = "menu-7", command = command)))))
            assertEquals(Kind.Terminal, r.kind)
            assertFalse(r.whole)
            assertFalse(r.detail.contains("hunter22"))
            assertTrue(r.deny)
            assertTrue(r.allow)
            val l = lookOf(r)
            assertTrue(l.allow)
            assertFalse(l.open)
            assertEquals(2, l.command!!.maxLines)
            val fill = r.answerFill(allow = true)
            assertEquals("menu-7", fill[IntentKeys.APPROVAL])
            assertEquals(true, fill[IntentKeys.MENU])
            assertEquals(0, fill[IntentKeys.CHOICE])
            assertEquals(2, r.answerFill(allow = false)[IntentKeys.CHOICE])
        }
    }

    @Test fun aWholeCommandBesideAllowDrawsEveryLineAndAKeptOneTwoWithOpen() {
        val r = rowOf(source(approvals = listOf(approval("a1", "s1", input = mapOf("command" to "cd app\n./gradlew test\ngit push")))))
        assertTrue(r.whole)
        assertTrue(r.allow)
        val l = lookOf(r)
        assertEquals(RowRule.WHOLE_LINES, l.command!!.maxLines)
        assertTrue(l.allow)
        assertFalse(l.open)
        val keptModel = WidgetModel(paired = true, live = false, known = true, groups = listOf(WidgetModel.Group("srv", "studio", listOf(r))))
        val g = WidgetModel.of(listOf(source(synced = false)), live = false, kept = keptModel).groups.single()
        val kept = g.rows.single()
        assertTrue(kept.whole)
        assertFalse(kept.allow)
        val k = lookOf(kept, dimmed = RowRule.dimmed(kept = g.kept, offline = g.offline))
        assertEquals(2, k.command!!.maxLines)
        assertFalse(k.allow)
        assertFalse(k.deny)
        assertTrue(k.open)
    }

    @Test fun questionsPlansWaitingAndOfflineRowsStillHaveNoAllow() {
        val rows = WidgetModel.of(
            listOf(
                source(
                    sessions = listOf(session("s3", state = SessionState.NeedsYou)),
                    approvals = listOf(
                        approval("q1", "s1", kind = "inquiry", toolName = "AskUserQuestion", questions = listOf(question("Which?"))),
                        approval("p1", "s2", kind = "proposal", toolName = "ExitPlanMode", plan = "Plan"),
                    ),
                ),
                source(id = "off", link = LinkState.Offline, approvals = listOf(approval("a9", "s9", input = mapOf("command" to "echo " + "x".repeat(400))))),
            ),
            live = true,
        ).groups.flatMap { it.rows }
        assertEquals(4, rows.size)
        for (r in rows) {
            assertFalse(r.allow)
            assertTrue(lookOf(r, dimmed = r.server == "off").open)
            assertFalse(lookOf(r, dimmed = r.server == "off").allow)
        }
    }
}

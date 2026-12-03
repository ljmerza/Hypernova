package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.assistant
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.user
import org.junit.Assert.*
import org.junit.Test

// Change 8: a notice row passes on who stopped the turn (`haltedBy`), as sent.
class ChatRowsChange8Test {

    private fun halt(id: String, by: String?, text: String = "Turn stopped", tone: String = "plain", command: String? = null, blocker: String? = null) =
        PostRecord.Alert(id, 3_500, text, tone, slashCall = command, holdup = blocker, haltedBy = by)

    private fun noticeRow(by: String?, tone: String = "alert", blocker: String? = "limit"): Post.Alert {
        val r = rows(listOf(user("u-8", text = "sort the seed packets"), halt("n-8", by, "Stopped by someone", tone, blocker = blocker), assistant("a-8", "pausing")))
        assertEquals(listOf("u-8", "n-8", "a-8"), r.map { it.rowId })
        return r[1] as Post.Alert
    }

    @Test fun eachHaltedByWordIsPassedOnAsSent() {
        for (word in listOf("person", "other_chat", "claude_code", "unclear", "gardener_bot")) {
            assertEquals(Post.Alert("n-8", "Stopped by someone", Mood.Alert, null, "limit", word), noticeRow(word))
        }
        val plain = noticeRow("person", tone = "plain", blocker = null)
        assertEquals("person", plain.haltedBy)
        assertEquals(Mood.Plain, plain.mood)
        assertNull(plain.holdup)
    }

    @Test fun noHaltedByGivesNullAndTheSameRowAsBefore() {
        val row = noticeRow(null)
        assertNull(row.haltedBy)
        assertEquals(Post.Alert("n-8", "Stopped by someone", Mood.Alert, null, "limit"), row)
    }

    @Test fun commandOutputWithHaltedByIsStillFolded() {
        val u = user("u-8c", command = ShortcutCall("clear", "", "stock"))
        val r = rows(listOf(u, halt("n-8c", "person", "cleared", "broke", command = "u-8c"), assistant("a-8c", "ok")))
        assertEquals(listOf("u-8c", "a-8c"), r.map { it.rowId })
        assertEquals(listOf(ShortcutPrintout("n-8c", "cleared", Mood.Broke)), (r[0] as Post.Mine).printout)
    }

    @Test fun reuseAndAChangedHaltedBy() {
        val memo = Posts.Memo()
        val u = user("u-8r")
        val n = halt("n-8r", "unclear")
        val first = rows(listOf(u, n), cache = memo)[1] as Post.Alert
        val second = rows(listOf(u, n), cache = memo)[1] as Post.Alert
        assertSame(first, second)
        assertEquals("unclear", second.haltedBy)
        val third = rows(listOf(u, n.copy(haltedBy = "person")), cache = memo)[1] as Post.Alert
        assertEquals("person", third.haltedBy)
        assertNotSame(first, third)
    }

    @Test fun unknownEventStaysAPlainNoticeWithNullHaltedBy() {
        val r = rows(listOf(PostRecord.Unrecognised("x-8", 4_000, "mystery", "a new kind of event")))
        assertEquals(listOf(Post.Alert("x-8", "a new kind of event", Mood.Plain)), r)
        assertNull((r.single() as Post.Alert).haltedBy)
    }
}

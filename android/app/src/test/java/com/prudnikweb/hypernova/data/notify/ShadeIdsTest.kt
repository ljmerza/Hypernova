package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.SERVER_UPDATE_NOTICE
import com.prudnikweb.hypernova.data.Servers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ShadeIdsTest {
    @Test fun keyedWithoutServerIsTheKey() = assertEquals("s1", Ids.keyed(null, "s1"))

    @Test fun keyedOnTheFirstComputerIsTheKey() = assertEquals("s1", Ids.keyed(Servers.LEGACY_ID, "s1"))

    @Test fun keyedOnAnotherComputerNamesIt() = assertEquals("b7:s1", Ids.keyed("b7", "s1"))

    @Test fun approvalIdIsItsOwnHash() {
        assertEquals("a1".hashCode(), Ids.approval("a1"))
    }

    @Test fun noticeIdIsTheSessionKeyed() {
        assertEquals("session:s1".hashCode(), Ids.notice(null, "s1"))
        assertEquals("session:s1".hashCode(), Ids.notice("0", "s1"))
        assertEquals("session:b7:s1".hashCode(), Ids.notice("b7", "s1"))
    }

    @Test fun noticeWithoutSessionUsesItsOwnId() {
        assertEquals("session:b7:n9".hashCode(), Ids.notice("b7", aNotice(Notice.Kind.Limit, sessionId = null, id = "n9")))
        assertEquals("session:b7:s1".hashCode(), Ids.notice("b7", aNotice(Notice.Kind.Finished, sessionId = "s1", id = "n9")))
    }

    @Test fun accountAndServerUpdateIds() {
        assertEquals("session:${AccountWords.NOTICE_ID}".hashCode(), Ids.account(null))
        assertEquals("session:b7:${AccountWords.NOTICE_ID}".hashCode(), Ids.account("b7"))
        assertEquals("session:$SERVER_UPDATE_NOTICE".hashCode(), Ids.serverUpdate("0"))
        assertEquals("session:b7:$SERVER_UPDATE_NOTICE".hashCode(), Ids.serverUpdate("b7"))
    }

    @Test fun noteIdNamesTheServerAsItIs() {
        assertEquals("note::k".hashCode(), Ids.note(null, "k"))
        assertEquals("note:0:k".hashCode(), Ids.note("0", "k"))
        assertEquals("note:b7:k".hashCode(), Ids.note("b7", "k"))
    }

    @Test fun connectionIdAndTapCode() {
        assertEquals(4732, Ids.CONNECTION)
        assertEquals(1, Ids.CONNECTION_TAP)
        assertEquals(1, ConnectionCard.of("t", "x").tapCode)
    }

    @Test fun twoComputersSameNotificationDiffer() {
        val a = Desking().also { it.desk.notice(aNotice(Notice.Kind.Waiting), "a") }.tray.posted.single()
        val b = Desking().also { it.desk.notice(aNotice(Notice.Kind.Waiting), "b") }.tray.posted.single()
        assertNotEquals(a.id, b.id)
        assertNotEquals(a.tapCode, b.tapCode)
        a.acts.zip(b.acts).forEach { (x, y) -> assertNotEquals(x.code, y.code) }
        assertNotEquals(Ids.code(Purpose.Tap, Ids.noteSubject("a", "k")), Ids.code(Purpose.Tap, Ids.noteSubject("b", "k")))
        assertNotEquals(Ids.code(Purpose.Deny, Ids.askSubject("a", "a1")), Ids.code(Purpose.Deny, Ids.askSubject("b", "a1")))
    }

    @Test fun buttonsOfOneNotificationDiffer() {
        val t = Desking()
        t.desk.approval(anAsk(), aSession(), false, "b7")
        t.desk.notice(aNotice(Notice.Kind.Waiting, menu = aMenu(labels = listOf("One", "Two", "Three"))), "b7")
        t.desk.notice(aNotice(Notice.Kind.Waiting, sessionId = "s2"), "b7")
        for (card in t.tray.posted) {
            val codes = card.acts.map { it.code } + card.tapCode
            assertEquals(codes.toString(), codes.size, codes.toSet().size)
            assertEquals(false, 1 in codes)
        }
    }

    @Test fun sameButtonOfTwoNotificationsDiffers() {
        val t = Desking()
        t.desk.approval(anAsk(id = "a1"), aSession(), false, null)
        t.desk.approval(anAsk(id = "a2"), aSession(), false, null)
        val (one, two) = t.tray.posted
        assertNotEquals(one.tapCode, two.tapCode)
        one.acts.zip(two.acts).forEach { (x, y) -> assertNotEquals(x.code, y.code) }
        t.desk.notice(aNotice(Notice.Kind.Finished, sessionId = "s1"), null)
        t.desk.notice(aNotice(Notice.Kind.Finished, sessionId = "s2"), null)
        val (n1, n2) = t.tray.posted.drop(2)
        assertNotEquals(n1.acts.single().code, n2.acts.single().code)
    }

    @Test fun purposesDifferForOneSubject() {
        val s = Ids.askSubject(null, "a1")
        val codes = Purpose.values().map { Ids.code(it, s) } + (0..3).map { Ids.code(Purpose.Button, s, it) }
        assertEquals(codes.size - 1, codes.toSet().size) // Button slot 0 is listed twice
    }

    @Test fun wireNamesAreTheContracts() {
        assertEquals("approvals", Lane.Approvals.id)
        assertEquals("sessions", Lane.Sessions.id)
        assertEquals("connection", Lane.Connection.id)
        assertEquals("notes", Lane.Notes.id)
        assertEquals("com.prudnikweb.hypernova.notify.ALLOW", Wire.ALLOW)
        assertEquals("com.prudnikweb.hypernova.notify.MENU", Wire.MENU)
        assertEquals("shownAt", Wire.SHOWN)
        assertEquals("reply", Wire.KEY_REPLY)
        assertEquals("hypernova.kind", KindTag.KEY)
    }
}

/** A Desk over a fake tray and environment. */
class Desking(val env: FakeEnv = FakeEnv()) {
    val tray = FakeTray()
    val desk = Desk(tray, env)
}

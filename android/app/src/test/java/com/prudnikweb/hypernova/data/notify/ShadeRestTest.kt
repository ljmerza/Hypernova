package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeRestTest {
    // ---- answerMoved ----

    @Test fun movedWithAnApproval() {
        val t = Desking(FakeEnv(allowed = emptySet(), labels = mapOf<String?, String>("b7" to "Desk"), sessions = mapOf("s1" to aSession())))
        t.desk.answerMoved("s1", "a1", "b7")
        val c = t.tray.posted.single()
        assertEquals(Ids.approval("a1"), c.id)
        assertEquals(Lane.Approvals, c.lane)
        assertEquals(Tint.Ask, c.hue)
        assertEquals("notice_title_needs_you(Fixer)", c.title.read())
        assertEquals("notif_moved_on", c.text.read())
        assertEquals("notif_moved_on", c.big.read())
        assertEquals("Desk", c.sub.read())
        assertTrue(c.acts.isEmpty())
        assertTrue(c.alertOnce)
        assertTrue(c.autoCancel)
        assertNull(c.kind)
        assertEquals(Opening(Door.Session, "s1", "b7"), c.tap)
        assertEquals(Locked(Lane.Approvals, Tint.Ask, c.title, Say.Res(R.string.notif_unlock_to_answer)), c.locked)
    }

    @Test fun movedForgetsTheApproval() {
        val t = Desking()
        t.desk.approval(anAsk(), null, false, null)
        t.desk.answerMoved("s1", "a1", null)
        assertTrue(t.desk.remembered().isEmpty())
        t.desk.cancelApproval("a1")
        t.desk.cancelAllApprovals(null)
        assertTrue(t.tray.cancelled.isEmpty())
    }

    @Test fun movedWithoutAnApproval() {
        val t = Desking()
        t.desk.answerMoved("s1", null, "b7")
        val c = t.tray.posted.single()
        assertEquals(Ids.notice("b7", "s1"), c.id)
        assertEquals(Lane.Sessions, c.lane)
        assertEquals("app_name", c.title.read())
        assertEquals(Locked(Lane.Sessions, Tint.Ask, c.title, Say.Res(R.string.notif_unlock_to_answer)), c.locked)
    }

    @Test fun movedTitleFallsBackOnABlankName() {
        val t = Desking(FakeEnv(sessions = mapOf("s1" to aSession(name = " "))))
        t.desk.answerMoved("s1", null, null)
        assertEquals("app_name", t.tray.posted.single().title.read())
    }

    @Test fun movedNotWhenItCantPost() {
        val t = Desking(FakeEnv(post = false))
        t.desk.answerMoved("s1", "a1", null)
        assertTrue(t.tray.posted.isEmpty())
    }

    // ---- replyFailed ----

    @Test fun replyFailed() {
        val t = Desking(FakeEnv(allowed = emptySet(), sessions = mapOf("s1" to aSession(agent = EngineKind.CODEX))))
        t.desk.replyFailed("s1", "Fixer", "Unsent text in its terminal", "b7")
        val c = t.tray.posted.single()
        assertEquals(Ids.notice("b7", "s1"), c.id)
        assertEquals(Lane.Sessions, c.lane)
        assertEquals(Tint.Stop, c.hue)
        assertEquals("Fixer", c.title.read())
        assertEquals("Unsent text in its terminal", c.text.read())
        assertEquals("Unsent text in its terminal", c.big.read())
        assertTrue(c.alertOnce)
        assertNull(c.kind)
        assertEquals(Opening(Door.Session, "s1", "b7"), c.tap)
        val reply = c.acts.single()
        assertEquals("notif_reply", reply.words.read())
        assertEquals("notif_reply_hint(Codex)", reply.typed!!.label.read())
        assertEquals(true, (reply.fire as Fire.Broadcast).mutable)
        val unable = Desking(FakeEnv(post = false))
        unable.desk.replyFailed("s1", "t", "w", null)
        assertTrue(unable.tray.posted.isEmpty())
    }

    // ---- cancelSilenced ----

    @Test fun cancelSilencedTakesOnlySwitchedOffKinds() {
        val t = Desking(FakeEnv(allowed = setOf(Alert.Sort.Done, Alert.Sort.Permit)))
        t.desk.approval(anAsk(id = "a1"), null, false, null)
        t.tray.shade = listOf(
            InShade(null, Ids.notice(null, "s1"), "Waiting"),
            InShade("old", 5, "Finished"),
            InShade(null, Ids.approval("a1"), "Approval"),
            InShade(null, 4732, null),
            InShade(null, 9, "NoSuchKind"),
            InShade("tagged", 11, "Later"),
        )
        t.desk.cancelSilenced()
        assertEquals(listOf<Pair<String?, Int>>(null to Ids.notice(null, "s1"), "tagged" to 11), t.tray.cancelledTagged)
        assertEquals(mapOf("a1" to ""), t.desk.remembered())
    }

    @Test fun cancelSilencedForgetsTheApprovalsItTakes() {
        val t = Desking(FakeEnv())
        t.desk.approval(anAsk(id = "a1"), null, false, null)
        t.env.allowed = emptySet()
        t.tray.shade = listOf(InShade(null, Ids.approval("a1"), "Approval"))
        t.desk.cancelSilenced()
        assertEquals(listOf(Ids.approval("a1")), t.tray.cancelled)
        assertTrue(t.desk.remembered().isEmpty())
    }

    @Test fun cancelSilencedWithAFailingListDoesNothing() {
        val t = Desking(FakeEnv(allowed = emptySet()))
        t.tray.activeFails = true
        t.desk.cancelSilenced()
        assertTrue(t.tray.cancelled.isEmpty())
    }

    // ---- approvals' cancels ----

    @Test fun answeredForgetsAndCancels() {
        val t = Desking()
        t.desk.approval(anAsk(id = "a1"), null, false, null)
        t.desk.answered("a1")
        assertEquals(listOf(Ids.approval("a1")), t.tray.cancelled)
        assertTrue(t.desk.remembered().isEmpty())
    }

    @Test fun cancelApprovalOnlyWhenPostedHere() {
        val t = Desking()
        t.desk.cancelApproval("never")
        assertTrue(t.tray.cancelled.isEmpty())
        t.desk.approval(anAsk(id = "a1"), null, false, null)
        t.desk.cancelApproval("a1")
        t.desk.cancelApproval("a1")
        assertEquals(listOf(Ids.approval("a1")), t.tray.cancelled)
    }

    @Test fun cancelAllApprovalsByComputer() {
        val t = Desking()
        t.desk.approval(anAsk(id = "a1"), null, false, null)
        t.desk.approval(anAsk(id = "a2"), null, false, "b7")
        t.desk.approval(anAsk(id = "a3"), null, false, "b7")
        t.desk.approval(anAsk(id = "a4"), null, false, "c9")
        t.desk.cancelAllApprovals("b7")
        assertEquals(setOf(Ids.approval("a2"), Ids.approval("a3")), t.tray.cancelled.toSet())
        assertEquals(mapOf("a1" to "", "a4" to "c9"), t.desk.remembered())
        t.desk.cancelAllApprovals("")
        assertEquals(mapOf("a4" to "c9"), t.desk.remembered())
    }

    @Test fun cancelAllApprovalsEverywhere() {
        val t = Desking()
        t.desk.approval(anAsk(id = "a1"), null, false, null)
        t.desk.approval(anAsk(id = "a2"), null, false, "b7")
        t.desk.cancelAllApprovals(null)
        assertEquals(setOf(Ids.approval("a1"), Ids.approval("a2")), t.tray.cancelled.toSet())
        assertTrue(t.desk.remembered().isEmpty())
    }

    // ---- the connection and the channels ----

    @Test fun connectionCard() {
        val c = ConnectionCard.of("Connected", "To Desk")
        assertEquals(Ids.CONNECTION, c.id)
        assertEquals(Lane.Connection, c.lane)
        assertEquals(Tint.Live, c.hue)
        assertEquals("Connected", c.title.read())
        assertEquals("To Desk", c.text.read())
        assertTrue(c.ongoing && c.silent && c.alertOnce && c.immediate)
        assertEquals(false, c.showTime)
        assertEquals(Sort.Service, c.sort)
        assertEquals(Urgency.Low, c.urgency)
        assertEquals(Opening(Door.App, null, null), c.tap)
        assertEquals(1, c.tapCode)
        val act = c.acts.single()
        assertEquals("notif_disconnect", act.words.read())
        assertEquals(Fire.Given, act.fire)
        assertEquals(false, act.unlock)
        assertNull(c.kind)
        assertNull(c.locked)
    }

    @Test fun channels() {
        assertEquals(listOf(Lane.Approvals, Lane.Sessions, Lane.Connection), Lane.notifier)
        assertEquals(Loudness.High, Lane.Approvals.loudness)
        assertEquals(Loudness.Default, Lane.Sessions.loudness)
        assertEquals(Loudness.Low, Lane.Connection.loudness)
        assertEquals(false, Lane.Connection.badge)
        assertTrue(Lane.Approvals.badge)
        assertEquals(R.string.notif_channel, Lane.Approvals.label)
        assertEquals(R.string.notif_sessions_channel_desc, Lane.Sessions.description)
        assertEquals(R.string.later_channel, Lane.Notes.label)
        assertEquals(Loudness.Default, Lane.Notes.loudness)
        assertEquals("automations", Lane.GONE)
    }

    @Test fun huesAreTheRoles() {
        assertEquals(0xFFFFA63C.toInt(), Tint.Ask.argb)
        assertEquals(0xFF6FE0C2.toInt(), Tint.Live.argb)
        assertEquals(0xFFEE4468.toInt(), Tint.Stop.argb)
    }

    @Test fun kindTag() {
        assertEquals("Waiting", KindTag.name(Alert.Sort.Pending))
        assertEquals(Alert.Sort.Later, KindTag.kindOf("Later"))
        assertNull(KindTag.kindOf("Nope"))
        assertNull(KindTag.kindOf(null))
    }
}

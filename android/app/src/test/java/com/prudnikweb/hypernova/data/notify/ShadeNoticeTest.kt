package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.Notice.Kind
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Secrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeNoticeTest {
    private fun post(n: Notice, server: String? = null, env: FakeEnv = FakeEnv()): Card =
        Desking(env).also { it.desk.notice(n, server) }.tray.posted.single()

    private fun failed(n: Notice, server: String? = null, env: FakeEnv = FakeEnv()): Card =
        Desking(env).also { it.desk.noticeFailed(n, server) }.tray.posted.single()

    // ---- each kind ----

    @Test fun titles() {
        val want = mapOf(
            Kind.Finished to "notice_title_finished(Fixer)",
            Kind.Waiting to "notice_title_waiting(Fixer)",
            Kind.Error to "notice_title_error(Fixer)",
            Kind.Approval to "notice_title_needs_you(Fixer)",
            Kind.Question to "notice_title_needs_you(Fixer)",
            Kind.Plan to "notice_title_needs_you(Fixer)",
            Kind.Power to "notice_title_needs_you(Fixer)",
            Kind.Update to "Fixer",
            Kind.Limit to "Fixer",
            Kind.Account to "Fixer",
            Kind.Later to "Fixer",
            Kind.ServerUpdateFailed to "Fixer",
        )
        assertEquals(Kind.values().toSet(), want.keys)
        for ((k, t) in want) assertEquals(k.name, t, post(aNotice(k)).title.read())
    }

    @Test fun colours() {
        for (k in Kind.values()) {
            val want = if (k == Kind.Error || k == Kind.ServerUpdateFailed) Hue.Stop else Hue.Live
            assertEquals(k.name, want, post(aNotice(k)).hue)
        }
    }

    @Test fun taps() {
        assertEquals(Opening(Door.AppUpdate, null, "b7"), post(aNotice(Kind.Update, sessionId = null), "b7").tap)
        assertEquals(Opening(Door.App, null, "b7"), post(aNotice(Kind.Update, sessionId = null, text = ""), "b7").tap)
        assertEquals(Opening(Door.AppUpdate, null, null), post(aNotice(Kind.Update, sessionId = null)).tap)
        assertEquals(Opening(Door.ServerUpdate, null, "b7"), post(aNotice(Kind.ServerUpdateFailed, sessionId = null), "b7").tap)
        assertEquals(Opening(Door.Session, "s1", "b7"), post(aNotice(Kind.Finished), "b7").tap)
        assertEquals(Opening(Door.App, null, null), post(aNotice(Kind.Limit, sessionId = null)).tap)
        val a = post(aNotice(Kind.ServerUpdateFailed, sessionId = null), "a")
        val b = post(aNotice(Kind.ServerUpdateFailed, sessionId = null), "b")
        assertTrue(a.tapCode != b.tapCode)
    }

    @Test fun formOfEveryNotice() {
        for (k in Kind.values()) {
            val c = post(aNotice(k), "b7", FakeEnv(labels = mapOf<String?, String>("b7" to "Desk")))
            assertEquals(Lane.Sessions, c.lane)
            assertEquals(Sort.Status, c.sort)
            assertTrue(c.autoCancel)
            assertEquals(false, c.alertOnce)
            assertEquals(k, c.kind)
            assertEquals("Desk", c.sub.read())
            assertEquals(Ids.notice("b7", "s1"), c.id)
            assertEquals("Done with the tests", c.text.read())
        }
        assertNull(post(aNotice(Kind.Finished)).sub)
    }

    // ---- Reply and Open ----

    @Test fun finishedHasReply() {
        val c = post(aNotice(Kind.Finished), "b7")
        val reply = c.acts.single()
        assertEquals("notif_reply", reply.words.read())
        assertEquals(Fire.Broadcast(Wire.REPLY, mapOf(Wire.SESSION to "s1", Wire.SERVER to "b7"), mutable = true), reply.fire)
        assertEquals(Typed(Wire.KEY_REPLY, Say.Res(R.string.notif_reply_hint, listOf(Say.AgentName(false)))), reply.typed)
        assertEquals("notif_reply_hint(Claude)", reply.typed!!.label.read())
        assertTrue(reply.unlock)
        assertNull(c.locked)
        assertEquals("Done with the tests", c.big.read())
    }

    @Test fun replyNamesCodex() {
        val env = FakeEnv(sessions = mapOf("s1" to aSession(agent = AgentKind.CODEX)))
        assertEquals("notif_reply_hint(Codex)", post(aNotice(Kind.Finished), env = env).acts.single().typed!!.label.read())
    }

    @Test fun waitingHasReplyThenOpen() {
        val c = post(aNotice(Kind.Waiting), "b7")
        assertEquals(listOf("notif_reply", "notif_open"), c.acts.map { it.words.read() })
        assertEquals(Fire.Open(Opening(Door.Session, "s1", "b7")), c.acts[1].fire)
        assertTrue(c.acts.all { it.unlock })
    }

    @Test fun noButtonsOtherwise() {
        assertTrue(post(aNotice(Kind.Finished, sessionId = null)).acts.isEmpty())
        assertTrue(post(aNotice(Kind.Waiting, sessionId = null)).acts.isEmpty())
        assertTrue(post(aNotice(Kind.Error)).acts.isEmpty())
        assertTrue(post(aNotice(Kind.Limit)).acts.isEmpty())
    }

    // ---- a menu ----

    @Test fun menuButtonsAndTheirExtras() {
        val c = post(aNotice(Kind.Waiting, menu = aMenu()), "b7")
        assertEquals(listOf("Red", "Blue"), c.acts.map { it.words.read() })
        assertEquals(
            Fire.Broadcast(Wire.MENU, mapOf(Wire.MENU_ID to "m1", Wire.CHOICE to 1, Wire.SHOWN to 77L, Wire.SESSION to "s1", Wire.SERVER to "b7")),
            c.acts[1].fire,
        )
        assertEquals("Pick a colour\n• Red\n• Blue", c.big.read())
        assertEquals(Locked(Lane.Sessions, Hue.Ask, c.title, Say.Res(R.string.notif_unlock_to_answer)), c.locked)
        assertEquals(Hue.Live, c.hue)
    }

    @Test fun menuWithoutShowingSendsNoShown() {
        val c = post(aNotice(Kind.Waiting, menu = aMenu(shownAt = null)))
        assertEquals(mapOf(Wire.MENU_ID to "m1", Wire.CHOICE to 0, Wire.SESSION to "s1"), (c.acts[0].fire as Fire.Broadcast).extras)
    }

    @Test fun menuOnlyWhenWaitingWithASession() {
        assertEquals(listOf("notif_reply"), post(aNotice(Kind.Finished, menu = aMenu())).acts.map { it.words.read() })
        assertTrue(post(aNotice(Kind.Waiting, sessionId = null, menu = aMenu())).acts.isEmpty())
    }

    @Test fun menuThatCantBeButtonsHasOpen() {
        val c = post(aNotice(Kind.Waiting, menu = aMenu(labels = listOf("A1", "B2", "C3", "D4"))))
        assertEquals(listOf("notif_open"), c.acts.map { it.words.read() })
        assertEquals("Pick a colour", c.big.read())
    }

    @Test fun permissionWholeBesideYes() {
        val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu("  ls -la  ")))
        assertEquals(listOf("notif_no", "notif_yes"), c.acts.map { it.words.read() })
        assertEquals("Bash command\nls -la\nDo you want to proceed?", c.big.read())
        assertEquals(listOf(2, 0), c.acts.map { (it.fire as Fire.Broadcast).extras[Wire.CHOICE] })
    }

    @Test fun permissionMaskedAndCutWithoutYes() {
        val secret = post(aNotice(Kind.Waiting, menu = aPermissionMenu("curl -u admin:hunter2pass\n  https://x.io")))
        assertEquals(listOf("notif_no"), secret.acts.map { it.words.read() })
        assertEquals("Bash command\ncurl -u ••• https://x.io\nDo you want to proceed?", secret.big.read())
        val long = "echo " + "word ".repeat(80)
        val cut = post(aNotice(Kind.Waiting, menu = aPermissionMenu(long)))
        assertEquals(listOf("notif_no"), cut.acts.map { it.words.read() })
        val line = cut.big.read().lines()[1]
        assertEquals(240, line.length)
        assertEquals(AllowRule.oneLine(Secrets.shown(long.trim(), command = true)).take(240), line)
        val lines = post(aNotice(Kind.Waiting, menu = aPermissionMenu("a\nb\nc\nd\ne"))).big.read()
        assertEquals("Bash command\na b c d e\nDo you want to proceed?", lines)
    }

    @Test fun permissionWithoutCommand() {
        val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu(null)))
        assertEquals(listOf("notif_no"), c.acts.map { it.words.read() })
        assertEquals("Bash command\nDo you want to proceed?", c.big.read())
        assertEquals("Do you want to proceed?", post(aNotice(Kind.Waiting, menu = aPermissionMenu("   ", tool = null))).big.read())
    }

    @Test fun otherMenuAsks() {
        assertEquals("Pick a colour", NoticeCards.asks(aMenu(), emptyList()))
        assertEquals("second", NoticeCards.asks(aMenu(title = " ", body = listOf("first", "second", "  ")), emptyList()))
        assertEquals("", NoticeCards.asks(aMenu(title = null, body = listOf(" ")), emptyList()))
        assertEquals("password: •••", NoticeCards.asks(aMenu(title = "password: Zq9xLm2Pw8Kd"), emptyList()))
    }

    // ---- switches and failures ----

    @Test fun silencedNoticeCancelsInstead() {
        val t = Desking(FakeEnv(allowed = setOf(Kind.Finished)))
        t.desk.notice(aNotice(Kind.Waiting), "b7")
        assertTrue(t.tray.posted.isEmpty())
        assertEquals(listOf(Ids.notice("b7", "s1")), t.tray.cancelled)
    }

    @Test fun nothingWhenItCantPost() {
        val t = Desking(FakeEnv(post = false, allowed = emptySet()))
        t.desk.notice(aNotice(Kind.Waiting), "b7")
        t.desk.noticeFailed(aNotice(Kind.Waiting, menu = aMenu()), "b7")
        assertTrue(t.tray.posted.isEmpty())
        assertTrue(t.tray.cancelled.isEmpty())
    }

    @Test fun failedPostedWhateverTheSwitches() {
        val c = failed(aNotice(Kind.Waiting, menu = aMenu()), "b7", FakeEnv(allowed = emptySet()))
        assertEquals("notif_answer_failed", c.text.read())
        assertEquals("notif_answer_failed\nPick a colour\n• Red\n• Blue", c.big.read())
        assertTrue(c.alertOnce)
        assertEquals(listOf("Red", "Blue"), c.acts.map { it.words.read() })
        assertEquals(Kind.Waiting, c.kind)
        assertEquals("notif_answer_failed", failed(aNotice(Kind.Finished)).big.read())
    }

    @Test fun cancelsByTheirIds() {
        val t = Desking()
        t.desk.replied("s1", "b7")
        t.desk.cancelAccount("b7")
        t.desk.cancelServerUpdate(null)
        assertEquals(listOf(Ids.notice("b7", "s1"), Ids.account("b7"), Ids.serverUpdate(null)), t.tray.cancelled)
    }

}

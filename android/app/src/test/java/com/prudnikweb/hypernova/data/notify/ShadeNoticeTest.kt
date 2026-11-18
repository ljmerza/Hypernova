package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.Notice.Kind
import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // ---- Claude Code's own permission dialog: short, as an approval's (Change 2) ----

    private val deploy = "cd /srv/shop && git pull --rebase origin main\nnpm ci --omit=dev\nnpm run build -- --prod\nsudo systemctl restart shop-web"
    private val rsync = "rsync -avz --delete --exclude node_modules ./dist/ deploy@web-01.example.net:/srv/shop/releases/current/"

    private fun menuPress(choice: Int, server: String? = "b7"): Fire.Broadcast {
        val extras = linkedMapOf<String, Any>(Wire.MENU_ID to "pm", Wire.CHOICE to choice, Wire.SHOWN to 77L, Wire.SESSION to "s1")
        server?.let { extras[Wire.SERVER] = it }
        return Fire.Broadcast(Wire.MENU, extras)
    }

    private fun assertCodesApart(c: Card) {
        val codes = c.acts.map { it.code } + c.tapCode
        assertEquals(codes.toString(), codes.size, codes.toSet().size)
    }

    @Test fun dialogShortCommandHasDenyThenAllow() {
        val c = post(aNotice(Kind.Waiting, title = "Fixer", menu = aPermissionMenu("  git status --short  ")), "b7")
        assertEquals("needs_you_head(Fixer,Bash command)", c.title.read())
        assertEquals("git status --short", c.text.read())
        assertEquals("git status --short", c.big.read())
        assertEquals(listOf("deny", "allow"), c.acts.map { it.words.read() })
        assertEquals(menuPress(2), c.acts[0].fire)
        assertEquals(menuPress(0), c.acts[1].fire)
        assertTrue(c.acts.all { it.unlock })
        assertCodesApart(c)
    }

    @Test fun dialogPressesWithoutAServer() {
        val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu("git status")))
        assertEquals(listOf(menuPress(2, null), menuPress(0, null)), c.acts.map { it.fire })
    }

    @Test fun dialogLongCommandHasDenyThenAllow() {
        for (command in listOf(deploy, rsync)) {
            val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu(command)), "b7")
            val line = c.text.read()
            assertTrue(line, line.endsWith("…"))
            assertTrue(line, line.length <= NeedsYouSummary.LINE_MAX)
            assertFalse(line, '\n' in line)
            assertEquals(NeedsYouSummary.of(aPermissionMenu(command), "Fixer")!!.shortLine, line)
            assertEquals(line, c.big.read())
            assertEquals(listOf("deny", "allow"), c.acts.map { it.words.read() })
            assertEquals(menuPress(2), c.acts[0].fire)
            assertEquals(menuPress(0), c.acts[1].fire)
            assertTrue(c.acts.none { it.fire is Fire.Open })
            assertTrue(c.acts.all { it.unlock })
            assertCodesApart(c)
        }
    }

    @Test fun dialogAllowIsTheSameWhateverTheShortLine() {
        val short = post(aNotice(Kind.Waiting, menu = aPermissionMenu("git status")), "b7")
        for (command in listOf(deploy, rsync, "PGPASSWORD=hunter2pass psql -U admin shop")) {
            val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu(command)), "b7")
            assertEquals(short.acts, c.acts)
        }
    }

    @Test fun dialogMaskedSecretStillHasAllow() {
        val n = aNotice(Kind.Waiting, menu = aPermissionMenu("PGPASSWORD=hunter2pass psql -U admin shop"))
        for (c in listOf(post(n, "b7"), failed(n, "b7"))) {
            assertEquals(listOf("deny", "allow"), c.acts.map { it.words.read() })
            assertEquals(listOf(menuPress(2), menuPress(0)), c.acts.map { it.fire })
            val shown = listOf(c.title.read(), c.text.read(), c.big.read(), c.locked!!.title.read(), c.locked.text.read())
            for (s in shown) assertFalse(s, s.contains("hunter2pass"))
        }
        assertTrue(post(n).text.read().contains("psql"))
    }

    @Test fun dialogWithoutCommandShowsItsQuestion() {
        val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu(null, question = "Do you want\n  to let it run?")), "b7")
        assertEquals("Do you want to let it run?", c.text.read())
        assertEquals("Do you want to let it run?", c.big.read())
        assertEquals(listOf("deny", "allow"), c.acts.map { it.words.read() })
        assertEquals(listOf(menuPress(2), menuPress(0)), c.acts.map { it.fire })
        assertEquals("Do you want to proceed?", post(aNotice(Kind.Waiting, menu = aPermissionMenu("   "))).text.read())
    }

    @Test fun dialogTitles() {
        assertEquals("needs_you_head_plain(Bash command)", post(aNotice(Kind.Waiting, title = "  ", menu = aPermissionMenu("ls"))).title.read())
        assertEquals("needs_you_head_plain(Fixer)", post(aNotice(Kind.Waiting, menu = aPermissionMenu("ls", tool = " "))).title.read())
        assertEquals("notif_tool_plain", post(aNotice(Kind.Waiting, title = "", menu = aPermissionMenu("ls", tool = null))).title.read())
    }

    @Test fun dialogWithoutYesFirstAndNoHasOpenAlone() {
        for (labels in listOf(listOf("No", "Yes"), listOf("Yes", "Maybe"), listOf("Proceed", "No"))) {
            val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu("git status", labels = labels)), "b7")
            assertEquals(labels.toString(), listOf("notif_open"), c.acts.map { it.words.read() })
            assertEquals(Fire.Open(Opening(Door.Session, "s1", "b7")), c.acts.single().fire)
            assertEquals("needs_you_head(Fixer,Bash command)", c.title.read())
            assertEquals("git status", c.text.read())
            assertEquals("git status", c.big.read())
            assertCodesApart(c)
        }
    }

    @Test fun dialogFailed() {
        val c = failed(aNotice(Kind.Waiting, menu = aPermissionMenu("git status")), "b7", FakeEnv(allowed = emptySet()))
        assertEquals("notif_answer_failed", c.text.read())
        assertEquals("notif_answer_failed\ngit status", c.big.read())
        assertEquals(listOf("deny", "allow"), c.acts.map { it.words.read() })
        assertEquals(listOf(menuPress(2), menuPress(0)), c.acts.map { it.fire })
        assertTrue(c.alertOnce)
        val long = failed(aNotice(Kind.Waiting, menu = aPermissionMenu(deploy)), "b7")
        val big = long.big.read().lines()
        assertEquals(listOf("notif_answer_failed", NeedsYouSummary.of(aPermissionMenu(deploy), "Fixer")!!.shortLine), big)
        assertEquals(listOf("deny", "allow"), long.acts.map { it.words.read() })
        assertEquals(listOf(menuPress(2), menuPress(0)), long.acts.map { it.fire })
    }

    @Test fun dialogOnTheLockScreen() {
        for (command in listOf("git status", deploy, null)) {
            val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu(command)), "b7")
            assertEquals(Locked(Lane.Sessions, Hue.Ask, c.title, Say.Res(R.string.notif_unlock_to_see)), c.locked)
            assertEquals("notif_unlock_to_see", c.locked!!.text.read())
        }
    }

    @Test fun dialogKeepsTheNoticesForm() {
        val c = post(aNotice(Kind.Waiting, menu = aPermissionMenu("git status")), "b7", FakeEnv(labels = mapOf<String?, String>("b7" to "Desk")))
        assertEquals(Lane.Sessions, c.lane)
        assertEquals(Ids.notice("b7", "s1"), c.id)
        assertEquals(Hue.Live, c.hue)
        assertEquals("Desk", c.sub.read())
        assertEquals(Opening(Door.Session, "s1", "b7"), c.tap)
        assertEquals(Sort.Status, c.sort)
        assertTrue(c.autoCancel)
        assertEquals(false, c.alertOnce)
        assertEquals(Kind.Waiting, c.kind)
        val t = Desking(FakeEnv(allowed = setOf(Kind.Finished)))
        t.desk.notice(aNotice(Kind.Waiting, menu = aPermissionMenu("git status")), "b7")
        assertTrue(t.tray.posted.isEmpty())
        assertEquals(listOf(Ids.notice("b7", "s1")), t.tray.cancelled)
    }

    @Test fun dialogOnlyOnAWaitingSessionsNotice() {
        val finished = post(aNotice(Kind.Finished, menu = aPermissionMenu("git status")))
        assertEquals("notice_title_finished(Fixer)", finished.title.read())
        assertEquals("Done with the tests", finished.text.read())
        assertEquals(listOf("notif_reply"), finished.acts.map { it.words.read() })
        val sessionless = post(aNotice(Kind.Waiting, sessionId = null, menu = aPermissionMenu("git status")))
        assertEquals("notice_title_waiting(Fixer)", sessionless.title.read())
        assertEquals("Done with the tests", sessionless.text.read())
        assertTrue(sessionless.acts.isEmpty())
        assertNull(sessionless.locked)
    }

    @Test fun askedOfADialogForOtherCallers() {
        val menu = aPermissionMenu("  ls -la  ")
        assertEquals("Bash command\nls -la\nDo you want to proceed?", NoticeCards.asks(menu, NotifyButtons.forMenu(menu, Wire.MAX_CHARS, Wire.MAX_LINES)))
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

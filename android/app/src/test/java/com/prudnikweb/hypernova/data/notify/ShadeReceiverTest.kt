package com.prudnikweb.hypernova.data.notify

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.Alerter
import com.prudnikweb.hypernova.data.NotifySent
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.PermitRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeReceiverTest {
    // ---- fakes ----

    class Bagged(private val extras: Map<String, Any> = emptyMap(), private val words: String? = null) : Bag {
        override fun text(key: String): String? = extras[key] as? String
        override fun flag(key: String): Boolean = extras[key] as? Boolean ?: false
        override fun whole(key: String): Int? = extras[key] as? Int
        override fun long(key: String): Long? = extras[key] as? Long
        override fun typed(): String? = words
    }

    class Hub(
        override val serverId: String = "b7",
        var pending: List<PermitRecord> = emptyList(),
        var sessions: Map<String, Chat> = emptyMap(),
        var sent: NotifySent = NotifySent.Ok,
        var reply: Result<String> = Result.success("ok"),
        var wait: Long = 0L,
        var boom: Boolean = false,
    ) : HubLink {
        val answers = mutableListOf<Pair<String, Ruling>>()
        val presses = mutableListOf<List<Any?>>()
        val prompts = mutableListOf<Pair<String, String>>()
        override fun pending(id: String): PermitRecord? = pending.firstOrNull { it.ref == id }
        override fun session(id: String): Chat? = sessions[id]
        override suspend fun answer(id: String, answer: Ruling): NotifySent {
            answers += id to answer; delay(wait); if (boom) error("down"); return sent
        }
        override suspend fun pressMenu(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent {
            presses += listOf(sessionId, menuId, choice, shownAt); delay(wait); if (boom) error("down"); return sent
        }
        override suspend fun send(sessionId: String, text: String): Result<String> {
            prompts += sessionId to text; delay(wait); if (boom) error("down"); return reply
        }
    }

    class Finder(var hub: Hub? = Hub()) : HubFinder {
        val asked = mutableListOf<String>()
        override fun hub(server: String?): HubLink? { asked += "hub:$server"; return hub }
        override fun forApproval(server: String?, id: String): HubLink? { asked += "forApproval:$server:$id"; return hub }
    }

    class Calls : Alerter {
        val log = mutableListOf<String>()
        val notices = mutableListOf<Alert>()
        val asks = mutableListOf<PermitRecord>()
        override fun mayAlert() = true
        override fun permit(a: PermitRecord, s: Chat?, failed: Boolean, server: String?) { asks += a; log += "approval(${a.ref},${s?.ref},$failed,$server)" }
        override fun permitSettled(id: String) { log += "answered($id)" }
        override fun alert(n: Alert, server: String?) { log += "notice(${n.category},$server)" }
        override fun gotReply(sessionId: String, server: String?) { log += "replied($sessionId,$server)" }
        override fun cancelSilenced() {}
        override fun replyBroke(sessionId: String, title: String, why: String, server: String?) { log += "replyFailed($sessionId,$title,$why,$server)" }
        override fun cancelIdentity(server: String?) {}
        override fun cancelServerUpdate(server: String?) {}
        override fun cancelPermit(id: String) {}
        override fun cancelAllPermits(server: String?) {}
        override fun answerMoved(sessionId: String, approvalId: String?, server: String?) { log += "answerMoved($sessionId,$approvalId,$server)" }
        override fun noticeFailed(n: Alert, server: String?) { notices += n; log += "noticeFailed(${n.category},$server)" }
    }

    private class Rig(hub: Hub? = Hub()) {
        val finder = Finder(hub)
        val calls = Calls()
        val errands = Errands(finder, calls) { it.read() }
    }

    private fun read(action: String?, vararg extras: Pair<String, Any>, words: String? = null, debug: Boolean = true) =
        Intake.read(action, Bagged(mapOf(*extras), words), debug)

    // ---- reading intents ----

    @Test fun sampleOnlyInDebug() {
        assertEquals(Errand.Sample, read(Wire.SAMPLE))
        assertEquals(Errand.None, read(Wire.SAMPLE, debug = false))
    }

    @Test fun allowAndDeny() {
        assertEquals(Errand.Verdict("a1", true, "b7"), read(Wire.ALLOW, Wire.APPROVAL to "a1", Wire.SERVER to "b7"))
        assertEquals(Errand.Verdict("a1", false, null), read(Wire.DENY, Wire.APPROVAL to "a1"))
        assertEquals(Errand.None, read(Wire.ALLOW))
        assertEquals(Errand.None, read(Wire.DENY, Wire.SESSION to "s1"))
    }

    @Test fun plan() {
        assertEquals(Errand.Plan("a1", "s1", true, null), read(Wire.PLAN, Wire.APPROVAL to "a1", Wire.SESSION to "s1", Wire.APPROVE to true))
        assertEquals(Errand.Plan("a1", "s1", false, "b7"), read(Wire.PLAN, Wire.APPROVAL to "a1", Wire.SESSION to "s1", Wire.SERVER to "b7"))
        assertEquals(Errand.None, read(Wire.PLAN, Wire.APPROVAL to "a1"))
        assertEquals(Errand.None, read(Wire.PLAN, Wire.SESSION to "s1"))
    }

    @Test fun pick() {
        val all = arrayOf<Pair<String, Any>>(Wire.APPROVAL to "a1", Wire.SESSION to "s1", Wire.QUESTION to "Which?", Wire.LABEL to "Red")
        assertEquals(Errand.Pick("a1", "s1", "Which?", "Red", null), read(Wire.PICK, *all))
        for (i in all.indices) assertEquals(Errand.None, read(Wire.PICK, *all.filterIndexed { j, _ -> j != i }.toTypedArray()))
    }

    @Test fun menu() {
        assertEquals(Errand.Menu("s1", "m1", 2, 77L, "b7"), read(Wire.MENU, Wire.SESSION to "s1", Wire.MENU_ID to "m1", Wire.CHOICE to 2, Wire.SHOWN to 77L, Wire.SERVER to "b7"))
        assertEquals(Errand.Menu("s1", "m1", 0, null, null), read(Wire.MENU, Wire.SESSION to "s1", Wire.MENU_ID to "m1", Wire.CHOICE to 0))
        assertEquals(Errand.None, read(Wire.MENU, Wire.SESSION to "s1", Wire.MENU_ID to "m1", Wire.CHOICE to -1))
        assertEquals(Errand.None, read(Wire.MENU, Wire.SESSION to "s1", Wire.MENU_ID to "m1"))
        assertEquals(Errand.None, read(Wire.MENU, Wire.SESSION to "s1", Wire.CHOICE to 1))
        assertEquals(Errand.None, read(Wire.MENU, Wire.MENU_ID to "m1", Wire.CHOICE to 1))
    }

    @Test fun reply() {
        assertEquals(Errand.Reply("s1", "b7", "go on"), read(Wire.REPLY, Wire.SESSION to "s1", Wire.SERVER to "b7", words = "  go on \n"))
        assertEquals(Errand.Reply("s1", null, ""), read(Wire.REPLY, Wire.SESSION to "s1"))
        assertEquals(Errand.None, read(Wire.REPLY, words = "hi"))
    }

    @Test fun unknownActions() {
        assertEquals(Errand.None, read(null))
        assertEquals(Errand.None, read("something.else", Wire.APPROVAL to "a1"))
    }

    @Test fun whatIsHeld() {
        assertEquals(false, Errand.Sample.held)
        assertEquals(false, Errand.None.held)
        assertTrue(Errand.Verdict("a", true, null).held)
        assertTrue(Errand.Plan("a", "s", true, null).held)
        assertTrue(Errand.Pick("a", "s", "q", "l", null).held)
        assertTrue(Errand.Menu("s", "m", 0, null, null).held)
        assertTrue(Errand.Reply("s", null, "x").held)
    }

    // ---- Allow and Deny ----

    @Test fun allowTaken() {
        val r = Rig()
        r.errands.allowed(Errand.Verdict("a1", true, "b7"), taken = true)
        assertEquals(listOf("answered(a1)"), r.calls.log)
    }

    @Test fun allowNotTakenStillPending() {
        val r = Rig(Hub(serverId = "c9", pending = listOf(anAsk()), sessions = mapOf("s1" to aSession())))
        r.errands.allowed(Errand.Verdict("a1", false, "b7"), taken = false)
        assertEquals(listOf("approval(a1,s1,true,c9)"), r.calls.log)
        assertEquals(listOf("hub:b7"), r.finder.asked)
    }

    @Test fun allowNotTakenGoneOrNoHub() {
        val gone = Rig(Hub(pending = emptyList()))
        gone.errands.allowed(Errand.Verdict("a1", true, null), taken = false)
        assertTrue(gone.calls.log.isEmpty())
        val none = Rig(null)
        none.errands.allowed(Errand.Verdict("a1", true, null), taken = false)
        assertTrue(none.calls.log.isEmpty())
    }

    // ---- a plan or a pick ----

    @Test fun planAnswers() = runTest {
        val hub = Hub()
        val r = Rig(hub)
        r.errands.run(Errand.Plan("a1", "s1", true, "b7"))
        r.errands.run(Errand.Plan("a2", "s1", false, "b7"))
        assertEquals(listOf("a1" to Ruling.GoAhead, "a2" to Ruling.KeepDrafting), hub.answers)
        assertEquals(listOf("forApproval:b7:a1", "forApproval:b7:a2"), r.finder.asked)
        assertEquals(listOf("answered(a1)", "answered(a2)"), r.calls.log)
    }

    @Test fun pickAnswersOneChoice() = runTest {
        val hub = Hub()
        val r = Rig(hub)
        r.errands.run(Errand.Pick("a1", "s1", "Which?", "Red", null))
        assertEquals(listOf("a1" to Ruling.Replies(mapOf("Which?" to "Red"))), hub.answers)
        assertEquals(listOf("answered(a1)"), r.calls.log)
    }

    @Test fun answerMoved() = runTest {
        val r = Rig(Hub(serverId = "c9", sent = NotifySent.Moved))
        r.errands.run(Errand.Plan("a1", "s1", true, "b7"))
        assertEquals(listOf("answerMoved(s1,a1,c9)"), r.calls.log)
    }

    @Test fun answerFailedRepostsWhenPending() = runTest {
        val r = Rig(Hub(serverId = "c9", sent = NotifySent.Failed, pending = listOf(anAsk()), sessions = mapOf("s1" to aSession())))
        r.errands.run(Errand.Pick("a1", "s1", "q", "l", "b7"))
        assertEquals(listOf("approval(a1,s1,true,c9)"), r.calls.log)
        val gone = Rig(Hub(sent = NotifySent.Failed))
        gone.errands.run(Errand.Pick("a1", "s1", "q", "l", "b7"))
        assertTrue(gone.calls.log.isEmpty())
    }

    @Test fun answerTimesOutAfterNineSeconds() = runTest {
        val late = Rig(Hub(wait = 9_001L, pending = listOf(anAsk())))
        late.errands.run(Errand.Plan("a1", "s1", true, null))
        assertEquals(listOf("approval(a1,null,true,b7)"), late.calls.log)
        val inTime = Rig(Hub(wait = 8_999L, pending = listOf(anAsk())))
        inTime.errands.run(Errand.Plan("a1", "s1", true, null))
        assertEquals(listOf("answered(a1)"), inTime.calls.log)
    }

    @Test fun answerThrowingCountsAsFailed() = runTest {
        val r = Rig(Hub(boom = true, pending = listOf(anAsk())))
        r.errands.run(Errand.Plan("a1", "s1", true, null))
        assertEquals(listOf("approval(a1,null,true,b7)"), r.calls.log)
    }

    @Test fun answerWithoutHubDoesNothing() = runTest {
        val r = Rig(null)
        r.errands.run(Errand.Plan("a1", "s1", true, null))
        r.errands.run(Errand.Menu("s1", "m1", 0, null, null))
        assertTrue(r.calls.log.isEmpty())
    }

    // ---- a menu's press ----

    @Test fun menuOk() = runTest {
        val hub = Hub()
        val r = Rig(hub)
        r.errands.run(Errand.Menu("s1", "m1", 1, 77L, "b7"))
        assertEquals(listOf(listOf<Any?>("s1", "m1", 1, 77L)), hub.presses)
        assertEquals(listOf("hub:b7"), r.finder.asked)
        assertEquals(listOf("replied(s1,b7)"), r.calls.log)
    }

    @Test fun menuMoved() = runTest {
        val r = Rig(Hub(sent = NotifySent.Moved))
        r.errands.run(Errand.Menu("s1", "m1", 1, null, "b7"))
        assertEquals(listOf("answerMoved(s1,null,b7)"), r.calls.log)
    }

    @Test fun menuFailedWhileStillShown() = runTest {
        val menu = aMenu(id = "m1", title = "Pick a colour")
        val r = Rig(Hub(sent = NotifySent.Failed, sessions = mapOf("s1" to aSession(menu = menu))))
        r.errands.run(Errand.Menu("s1", "m1", 1, null, "b7"))
        assertEquals(listOf("noticeFailed(Pending,b7)"), r.calls.log)
        val n = r.calls.notices.single()
        assertEquals("s1", n.chatId)
        assertEquals("Fixer", n.heading)
        assertEquals("Pick a colour", n.content)
        assertEquals(menu, n.menu)
    }

    @Test fun menuFailedTextFallsBackOnTheName() = runTest {
        val menu = aMenu(id = "m1", title = " ")
        val r = Rig(Hub(wait = 10_000L, sessions = mapOf("s1" to aSession(menu = menu))))
        r.errands.run(Errand.Menu("s1", "m1", 1, null, null))
        assertEquals("Fixer", r.calls.notices.single().content)
    }

    @Test fun menuFailedWhenGone() = runTest {
        val other = Rig(Hub(sent = NotifySent.Failed, sessions = mapOf("s1" to aSession(menu = aMenu(id = "m2")))))
        other.errands.run(Errand.Menu("s1", "m1", 1, null, "b7"))
        assertEquals(listOf("answerMoved(s1,null,b7)"), other.calls.log)
        val none = Rig(Hub(boom = true))
        none.errands.run(Errand.Menu("s1", "m1", 1, null, "b7"))
        assertEquals(listOf("answerMoved(s1,null,b7)"), none.calls.log)
    }

    // ---- a reply ----

    @Test fun replyEmptyIsNotSent() = runTest {
        val hub = Hub()
        val r = Rig(hub)
        r.errands.run(Errand.Reply("s1", "b7", ""))
        assertEquals(listOf("replied(s1,b7)"), r.calls.log)
        assertTrue(hub.prompts.isEmpty())
    }

    @Test fun replyWithoutHub() = runTest {
        val r = Rig(null)
        r.errands.run(Errand.Reply("s1", "b7", "go"))
        assertEquals(listOf("replyFailed(s1,app_name,shade_respond_broke,b7)"), r.calls.log)
    }

    @Test fun replySent() = runTest {
        val hub = Hub()
        val r = Rig(hub)
        r.errands.run(Errand.Reply("s1", null, "go on"))
        assertEquals(listOf("s1" to "go on"), hub.prompts)
        assertEquals(listOf("replied(s1,null)"), r.calls.log)
    }

    @Test fun replyRefusedWithAMessage() = runTest {
        val r = Rig(Hub(reply = Result.failure(IllegalStateException("Unsent text in its terminal")), sessions = mapOf("s1" to aSession())))
        r.errands.run(Errand.Reply("s1", "b7", "go"))
        assertEquals(listOf("replyFailed(s1,Fixer,Unsent text in its terminal,b7)"), r.calls.log)
    }

    @Test fun replyRefusedWithoutAMessage() = runTest {
        val blank = Rig(Hub(reply = Result.failure(IllegalStateException("  "))))
        blank.errands.run(Errand.Reply("s1", "b7", "go"))
        assertEquals(listOf("replyFailed(s1,app_name,shade_respond_broke,b7)"), blank.calls.log)
        val none = Rig(Hub(reply = Result.failure(IllegalStateException())))
        none.errands.run(Errand.Reply("s1", "b7", "go"))
        assertEquals(listOf("replyFailed(s1,app_name,shade_respond_broke,b7)"), none.calls.log)
        val thrown = Rig(Hub(boom = true))
        thrown.errands.run(Errand.Reply("s1", "b7", "go"))
        assertEquals(listOf("replyFailed(s1,app_name,down,b7)"), thrown.calls.log)
    }

    @Test fun replyTimedOut() = runTest {
        val r = Rig(Hub(wait = 9_500L, sessions = mapOf("s1" to aSession(name = "Fixer"))))
        r.errands.run(Errand.Reply("s1", "b7", "go"))
        assertEquals(listOf("replyFailed(s1,Fixer,shade_respond_broke,b7)"), r.calls.log)
    }

    // ---- the sample ----

    @Test fun sample() {
        val r = Rig()
        r.errands.sample()
        assertEquals(2, r.calls.log.size)
        assertTrue(r.calls.log[0].startsWith("approval("))
        assertTrue(r.calls.log[0].endsWith(",false,null)"))
        assertEquals("notice(Done,null)", r.calls.log[1])
        assertTrue(r.finder.asked.isEmpty())
    }

    @Test fun sampleIsACallWithDenyAndAllow() {
        val r = Rig()
        r.errands.sample()
        val ask = r.calls.asks.single()
        assertEquals("call", ask.category)
        val c = Desking().also { it.desk.approval(ask, null, false, null) }.tray.posted.single()
        assertEquals(listOf("refuse", "let"), c.acts.map { it.words.read() })
        assertEquals("ls -la", c.text.read())
    }
}

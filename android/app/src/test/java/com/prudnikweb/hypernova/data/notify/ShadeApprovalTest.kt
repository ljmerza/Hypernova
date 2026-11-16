package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.WApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeApprovalTest {
    private fun post(
        a: WApproval = anAsk(),
        s: Session? = aSession(),
        failed: Boolean = false,
        server: String? = null,
        env: FakeEnv = FakeEnv(),
    ): Card = Desking(env).also { it.desk.approval(a, s, failed, server) }.tray.posted.single()

    // ---- titles ----

    @Test fun titlesWithAName() {
        assertEquals("notif_tool(Fixer)", post().title.read())
        assertEquals("notif_question(Fixer)", post(anAsk(kind = "question", questions = listOf(aQuestion()))).title.read())
        assertEquals("notif_plan(Fixer)", post(anAsk(kind = "plan", plan = "# Do it")).title.read())
    }

    @Test fun titlesWithOnlyAProject() {
        assertEquals("notif_tool(shop)", post(s = aSession(name = "  ")).title.read())
        assertEquals("notif_question(shop)", post(anAsk(kind = "question"), aSession(name = "")).title.read())
        assertEquals("notif_plan(shop)", post(anAsk(kind = "plan"), aSession(name = "Untitled session")).title.read())
    }

    @Test fun titlesWithNeither() {
        assertEquals("notif_tool_plain", post(s = aSession(name = "Untitled session", project = " ")).title.read())
        assertEquals("notif_tool_plain", post(s = null).title.read())
        assertEquals("notif_question_plain", post(anAsk(kind = "question"), null).title.read())
        assertEquals("notif_plan_plain", post(anAsk(kind = "plan"), aSession(name = "", project = "")).title.read())
    }

    @Test fun anyOtherKindTitlesAsATool() {
        assertEquals("notif_tool(Fixer)", post(anAsk(kind = "elicit")).title.read())
    }

    // ---- the exact command and Deny / Allow ----

    @Test fun wholeCommandHasDenyAndAllow() {
        val c = post(server = "b7")
        assertEquals(listOf("deny", "allow"), c.acts.map { it.words.read() })
        assertEquals("ls -la", ApprovalCards.exact(anAsk()))
        val deny = c.acts[0].fire as Fire.Broadcast
        val allow = c.acts[1].fire as Fire.Broadcast
        assertEquals(Wire.DENY, deny.action)
        assertEquals(Wire.ALLOW, allow.action)
        assertEquals(mapOf(Wire.APPROVAL to "a1", Wire.SERVER to "b7"), allow.extras)
        assertEquals(mapOf<String, Any>(Wire.APPROVAL to "a1"), (post().acts[0].fire as Fire.Broadcast).extras)
        assertTrue(c.acts.all { it.unlock && it.typed == null })
        assertEquals("ls -la", c.big.read())
    }

    @Test fun tooLongCommandHasDenyAlone() {
        val a = anAsk(input = mapOf("command" to "x".repeat(241)), summary = "Run a long one")
        assertNull(ApprovalCards.exact(a))
        assertEquals(listOf("deny"), post(a).acts.map { it.words.read() })
        assertEquals("Run a long one", post(a).big.read())
        assertEquals("y".repeat(240), ApprovalCards.exact(anAsk(input = mapOf("command" to "y".repeat(240)))))
    }

    @Test fun tooManyLinesHasDenyAlone() {
        val four = anAsk(input = mapOf("command" to "a\nb\nc\nd"))
        val five = anAsk(input = mapOf("command" to "a\nb\nc\nd\ne"))
        assertEquals("a\nb\nc\nd", ApprovalCards.exact(four))
        assertNull(ApprovalCards.exact(five))
        assertEquals(listOf("deny"), post(five).acts.map { it.words.read() })
    }

    @Test fun maskedCommandHasDenyAlone() {
        val a = anAsk(input = mapOf("command" to "curl -u admin:hunter2pass https://x.io"))
        assertNull(ApprovalCards.exact(a))
        assertEquals(listOf("deny"), post(a).acts.map { it.words.read() })
    }

    @Test fun notAToolHasNoExactCommand() {
        assertNull(ApprovalCards.exact(anAsk(kind = "question", questions = listOf(aQuestion()))))
        assertNull(ApprovalCards.exact(anAsk(kind = "plan", plan = "ls")))
    }

    // ---- a plan's and a question's buttons ----

    @Test fun planButtons() {
        val c = post(anAsk(kind = "plan", plan = "# Fix"), server = "b7")
        assertEquals(listOf("keep_planning", "approve_plan"), c.acts.map { it.words.read() })
        val keep = c.acts[0].fire as Fire.Broadcast
        val approve = c.acts[1].fire as Fire.Broadcast
        assertEquals(Wire.PLAN, keep.action)
        assertEquals(mapOf(Wire.APPROVE to false, Wire.SESSION to "s1", Wire.APPROVAL to "a1", Wire.SERVER to "b7"), keep.extras)
        assertEquals(true, approve.extras[Wire.APPROVE])
        assertTrue(c.acts.all { it.unlock })
    }

    @Test fun questionPicks() {
        val c = post(anAsk(kind = "question", questions = listOf(aQuestion("Which?", "Red", "Blue"))))
        assertEquals(listOf("Red", "Blue"), c.acts.map { it.words.read() })
        val red = c.acts[0].fire as Fire.Broadcast
        assertEquals(Wire.PICK, red.action)
        assertEquals(mapOf(Wire.QUESTION to "Which?", Wire.LABEL to "Red", Wire.SESSION to "s1", Wire.APPROVAL to "a1"), red.extras)
    }

    @Test fun questionTooBigHasOpen() {
        val c = post(anAsk(kind = "question", questions = listOf(aQuestion("Which?", "A1", "B2", "C3", "D4"))), server = "b7")
        assertEquals(listOf("notif_open"), c.acts.map { it.words.read() })
        assertEquals(Fire.Open(Opening(Door.Session, "s1", "b7")), c.acts[0].fire)
        assertEquals(c.tap, (c.acts[0].fire as Fire.Open).to)
    }

    // ---- text and expanded text ----

    @Test fun textIsTheSummaryOrTheFailure() {
        assertEquals("Run ls -la", post().text.read())
        assertEquals("notif_answer_failed", post(failed = true).text.read())
    }

    @Test fun expandedLinesInOrder() {
        val c = post(anAsk(reason = "It lists files"), failed = true)
        assertEquals("notif_answer_failed\nls -la\nIt lists files", c.big.read())
    }

    @Test fun expandedListsTheChoices() {
        val c = post(anAsk(kind = "question", summary = "Colour?", reason = "Needed", questions = listOf(aQuestion("Which?", "Red", "Blue"))))
        assertEquals("Colour?\nNeeded\n• Red\n• Blue", c.big.read())
        val plan = post(anAsk(kind = "plan", summary = "Plan"))
        assertEquals("Plan", plan.big.read())
    }

    // ---- sub text ----

    @Test fun subTextTable() {
        fun sub(label: String?, agentId: String?, agentLabel: String?): String? {
            val env = FakeEnv(labels = if (label == null) emptyMap() else mapOf<String?, String>("b7" to label))
            return post(anAsk(agentId = agentId, agentLabel = agentLabel), server = "b7", env = env).sub.readOrNull()
        }
        assertEquals("notif_from_agent(impl:fix)", sub(null, "ag", "impl:fix"))
        assertEquals("notif_from_an_agent", sub(null, "ag", null))
        assertEquals("notif_from_an_agent", sub(null, "ag", " "))
        assertNull(sub(null, null, null))
        assertEquals("notif_server_from_agent(Desk,impl:fix)", sub("Desk", "ag", "impl:fix"))
        assertEquals("notif_server_from_an_agent(Desk)", sub("Desk", "ag", null))
        assertEquals("Desk", sub("Desk", null, null))
    }

    // ---- the rest of its form ----

    @Test fun itsForm() {
        val c = post(server = "b7")
        assertEquals(Ids.approval("a1"), c.id)
        assertEquals(Lane.Approvals, c.lane)
        assertEquals(Hue.Ask, c.hue)
        assertEquals(Sort.Message, c.sort)
        assertEquals(Urgency.High, c.urgency)
        assertTrue(c.autoCancel)
        assertEquals(false, c.alertOnce)
        assertTrue(post(failed = true).alertOnce)
        assertEquals(Notice.Kind.Approval, c.kind)
        assertEquals(Opening(Door.Session, "s1", "b7"), c.tap)
        assertEquals(Locked(Lane.Approvals, Hue.Ask, c.title, Say.Res(R.string.notif_unlock_to_see)), c.locked)
    }

    @Test fun notPostedWhenSwitchedOffOrUnable() {
        val off = Desking(FakeEnv(allowed = Notice.Kind.values().toSet() - Notice.Kind.Approval))
        off.desk.approval(anAsk(), aSession(), false, null)
        assertTrue(off.tray.posted.isEmpty())
        assertTrue(off.desk.remembered().isEmpty())
        val unable = Desking(FakeEnv(post = false))
        unable.desk.approval(anAsk(), aSession(), false, null)
        assertTrue(unable.tray.posted.isEmpty())
    }

    @Test fun remembersTheComputer() {
        val t = Desking()
        t.desk.approval(anAsk(id = "a1"), null, false, null)
        t.desk.approval(anAsk(id = "a2"), null, false, "b7")
        assertEquals(mapOf("a1" to "", "a2" to "b7"), t.desk.remembered())
    }
}

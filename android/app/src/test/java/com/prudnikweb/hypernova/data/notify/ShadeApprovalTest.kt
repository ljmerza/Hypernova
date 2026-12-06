package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.NotifyButtons
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.PermitRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeApprovalTest {
    private fun post(
        a: PermitRecord = anAsk(),
        s: Chat? = aSession(),
        failed: Boolean = false,
        server: String? = null,
        env: FakeEnv = FakeEnv(),
    ): Card = Desking(env).also { it.desk.approval(a, s, failed, server) }.tray.posted.single()

    private fun failed(a: PermitRecord, server: String? = null): Card = post(a, failed = true, server = server)

    private val untitled = "Untitled session"
    private fun summary(a: PermitRecord, s: Chat? = aSession()) = ApprovalCards.summary(a, s, untitled)

    private val longLines = anAsk(
        input = mapOf(
            "command" to "cd /srv/shop && git pull --rebase origin main\nnpm ci --no-audit\n" +
                "npm run build -- --production\nsudo systemctl restart shop-web.service",
        ),
        summary = "Run the deploy",
        reason = "Deploying the fix",
    )
    private val longOne = anAsk(input = mapOf("command" to "rsync -avz --delete ./dist/ deploy@web01.example.com:/var/www/shop/ --exclude node_modules --exclude .git"))

    // ---- titles ----

    @Test fun titlesWithAName() {
        assertEquals("needs_you_head(Fixer,Bash)", post().title.read())
        assertEquals("needs_you_head(Fixer,needs_you_question)", post(anAsk(kind = "inquiry", questions = listOf(aQuestion()))).title.read())
        assertEquals("needs_you_head(Fixer,needs_you_plan)", post(anAsk(kind = "proposal", plan = "# Do it")).title.read())
    }

    @Test fun mcpToolByItsShortName() {
        val a = anAsk(toolName = "mcp__github__create_issue", input = mapOf("title" to "Bug"))
        assertEquals("needs_you_head(Fixer,create_issue)", post(a).title.read())
    }

    @Test fun titlesWithOnlyAProject() {
        assertEquals("needs_you_head(shop,Bash)", post(s = aSession(name = "  ")).title.read())
        assertEquals("needs_you_head(shop,needs_you_question)", post(anAsk(kind = "inquiry"), aSession(name = "")).title.read())
        assertEquals("needs_you_head(shop,needs_you_plan)", post(anAsk(kind = "proposal"), aSession(name = "Untitled session")).title.read())
    }

    @Test fun titlesWithNoSession() {
        assertEquals("needs_you_head_plain(Bash)", post(s = aSession(name = "Untitled session", project = " ")).title.read())
        assertEquals("needs_you_head_plain(Bash)", post(s = null).title.read())
        assertEquals("needs_you_head_plain(needs_you_question)", post(anAsk(kind = "inquiry"), null).title.read())
        assertEquals("needs_you_head_plain(needs_you_plan)", post(anAsk(kind = "proposal"), aSession(name = "", project = "")).title.read())
    }

    @Test fun titleWithASessionButNoTool() {
        assertEquals("needs_you_head_plain(Fixer)", post(anAsk(toolName = " ")).title.read())
    }

    @Test fun titleWithNeither() {
        assertEquals("shade_action_bare", post(anAsk(toolName = ""), null).title.read())
    }

    @Test fun anyOtherKindTitlesAsATool() {
        assertEquals("needs_you_head(Fixer,Bash)", post(anAsk(kind = "elicit")).title.read())
    }

    // ---- a short command: whole, Deny then Allow ----

    @Test fun shortCommandIsWholeWithDenyAndAllow() {
        val c = post(server = "b7")
        assertEquals("ls -la", c.text.read())
        assertEquals("ls -la", c.big.read())
        assertEquals(listOf("refuse", "let"), c.acts.map { it.words.read() })
        val deny = c.acts[0].fire as Fire.Broadcast
        val allow = c.acts[1].fire as Fire.Broadcast
        assertEquals(Wire.DENY, deny.action)
        assertEquals(Wire.ALLOW, allow.action)
        assertEquals(mapOf(Wire.APPROVAL to "a1", Wire.SERVER to "b7"), allow.extras)
        assertEquals(mapOf<String, Any>(Wire.APPROVAL to "a1"), (post().acts[0].fire as Fire.Broadcast).extras)
        assertTrue(c.acts.all { it.unlock && it.typed == null })
    }

    @Test fun twoLineCommandIsStillWhole() {
        val a = anAsk(input = mapOf("command" to "cd /tmp\nls -la"), reason = "Look around")
        val c = post(a)
        assertEquals("cd /tmp\nls -la", c.text.read())
        assertEquals("cd /tmp\nls -la", c.big.read())
        assertEquals(listOf("refuse", "let"), c.acts.map { it.words.read() })
    }

    // ---- a long command: short line, Deny then Allow all the same (Change 3) ----

    @Test fun longCommandIsCutWithDenyAndAllow() {
        for (a in listOf(longLines, longOne)) {
            val c = post(a, server = "b7")
            val short = summary(a).shortLine
            assertNull(summary(a).exact)
            assertEquals(short, c.text.read())
            assertTrue(short.endsWith("…"))
            assertTrue(short.length <= NeedsYouSummary.LINE_MAX)
            assertEquals(short, c.big.read())
            assertEquals(listOf("refuse", "let"), c.acts.map { it.words.read() })
            val deny = c.acts[0].fire as Fire.Broadcast
            val allow = c.acts[1].fire as Fire.Broadcast
            assertEquals(Wire.DENY, deny.action)
            assertEquals(Wire.ALLOW, allow.action)
            assertEquals(mapOf(Wire.APPROVAL to "a1", Wire.SERVER to "b7"), allow.extras)
            assertTrue(c.acts.none { it.fire is Fire.Open })
            assertTrue(c.acts.all { it.unlock && it.typed == null })
        }
    }

    @Test fun longCommandShowsNothingPastTheShortLine() {
        val c = post(longLines)
        val shown = listOf(c.title.read(), c.text.read(), c.big.read()).joinToString("\n")
        assertFalse(shown.contains("systemctl"))
        assertFalse(shown.contains("shop-web.service"))
        assertFalse(shown.contains("Deploying the fix"))
        assertFalse(shown.contains("Run the deploy"))
        assertEquals(1, c.big.read().lines().size)
    }

    @Test fun allowIsTheSameWhateverTheShortLine() {
        val short = post(server = "b7")
        for (a in listOf(longLines, longOne)) {
            val c = post(a, server = "b7")
            assertEquals(short.acts, c.acts)
            assertNotEquals(c.acts[0].code, c.acts[1].code)
            assertNotEquals(c.tapCode, c.acts[1].code)
            assertNotEquals(c.tapCode, c.acts[0].code)
            assertEquals(Opening(Door.Session, "s1", "b7"), c.tap)
        }
        val noServer = post(longOne).acts[1].fire as Fire.Broadcast
        assertEquals(mapOf<String, Any>(Wire.APPROVAL to "a1"), noServer.extras)
    }

    // ---- a masked secret ----

    @Test fun maskedSecretHasDenyAndAllowAndShowsNoSecret() {
        val a = anAsk(input = mapOf("command" to "PGPASSWORD=hunter2pass psql -U admin shop"), summary = "Run PGPASSWORD=hunter2pass psql")
        assertNull(summary(a).exact)
        val c = post(a, server = "b7")
        assertEquals(listOf("refuse", "let"), c.acts.map { it.words.read() })
        val allow = c.acts[1].fire as Fire.Broadcast
        assertEquals(Wire.ALLOW, allow.action)
        assertEquals(mapOf(Wire.APPROVAL to "a1", Wire.SERVER to "b7"), allow.extras)
        val l = c.locked!!
        val shown = listOf(c.title.read(), c.text.read(), c.big.read(), l.title.read(), l.text.read()).joinToString("\n")
        assertFalse(shown, shown.contains("hunter2pass"))
        assertTrue(c.text.read().contains("psql"))
        val again = failed(a)
        assertEquals(listOf("refuse", "let"), again.acts.map { it.words.read() })
        val shownFailed = listOf(again.title.read(), again.text.read(), again.big.read()).joinToString("\n")
        assertFalse(shownFailed, shownFailed.contains("hunter2pass"))
    }

    // ---- a question's and a plan's buttons ----

    @Test fun planButtons() {
        val c = post(anAsk(kind = "proposal", plan = "# Fix"), server = "b7")
        assertEquals(listOf("retain_drafting", "grant_plan"), c.acts.map { it.words.read() })
        val keep = c.acts[0].fire as Fire.Broadcast
        val approve = c.acts[1].fire as Fire.Broadcast
        assertEquals(Wire.PLAN, keep.action)
        assertEquals(mapOf(Wire.APPROVE to false, Wire.SESSION to "s1", Wire.APPROVAL to "a1", Wire.SERVER to "b7"), keep.extras)
        assertEquals(true, approve.extras[Wire.APPROVE])
        assertTrue(c.acts.all { it.unlock })
    }

    @Test fun questionPicks() {
        val c = post(anAsk(kind = "inquiry", questions = listOf(aQuestion("Which?", "Red", "Blue"))))
        assertEquals(listOf("Red", "Blue"), c.acts.map { it.words.read() })
        val red = c.acts[0].fire as Fire.Broadcast
        assertEquals(Wire.PICK, red.action)
        assertEquals(mapOf(Wire.QUESTION to "Which?", Wire.LABEL to "Red", Wire.SESSION to "s1", Wire.APPROVAL to "a1"), red.extras)
    }

    @Test fun questionTooBigHasOpen() {
        val c = post(anAsk(kind = "inquiry", questions = listOf(aQuestion("Which?", "A1", "B2", "C3", "D4"))), server = "b7")
        assertEquals(listOf("notif_open"), c.acts.map { it.words.read() })
        assertEquals(Fire.Open(Opening(Door.Session, "s1", "b7")), c.acts[0].fire)
        assertEquals(c.tap, (c.acts[0].fire as Fire.Open).to)
    }

    @Test fun questionAndPlanHaveNoAllowAndNoReason() {
        val q = post(anAsk(kind = "inquiry", summary = "Colour?", reason = "Needed", questions = listOf(aQuestion("Which?", "Red", "Blue"))))
        assertEquals("Which?", q.text.read())
        assertEquals("Which?\n• Red\n• Blue", q.big.read())
        val p = post(anAsk(kind = "proposal", summary = "Plan", reason = "Needed", plan = "# Fix the cart\nThen test"))
        assertEquals("Fix the cart", p.text.read())
        assertEquals("Fix the cart", p.big.read())
        for (c in listOf(q, p)) {
            assertTrue(c.acts.none { it.words.read() == "let" })
            assertFalse(c.big.read().contains("Needed"))
        }
    }

    @Test fun otherKindKeepsItsButtons() {
        assertTrue(post(anAsk(kind = "elicit")).acts.isEmpty())
    }

    // ---- failed ----

    @Test fun failedSaysSoFirst() {
        for (a in listOf(anAsk(reason = "It lists files"), longLines)) {
            val ok = post(a)
            val c = post(a, failed = true)
            assertEquals("shade_verdict_broke", c.text.read())
            assertEquals("shade_verdict_broke", c.big.read().lines().first())
            assertEquals(listOf("shade_verdict_broke", summary(a).shortLine), c.big.read().split("\n", limit = 2))
            assertEquals(ok.acts.map { it.words.read() to it.fire }, c.acts.map { it.words.read() to it.fire })
        }
    }

    // ---- the lock screen ----

    @Test fun lockScreenHasTheNewTitleOnly() {
        for (a in listOf(anAsk(), longLines)) {
            val c = post(a)
            val l = c.locked!!
            assertEquals(c.title, l.title)
            assertEquals("needs_you_head(Fixer,Bash)", l.title.read())
            assertEquals("shade_unlock_to_see", l.text.read())
        }
    }

    // ---- sub text ----

    @Test fun subTextTable() {
        fun sub(label: String?, agentId: String?, agentLabel: String?): String? {
            val env = FakeEnv(labels = if (label == null) emptyMap() else mapOf<String?, String>("b7" to label))
            return post(anAsk(agentId = agentId, agentLabel = agentLabel), server = "b7", env = env).sub.readOrNull()
        }
        assertEquals("shade_from_worker(impl:fix)", sub(null, "ag", "impl:fix"))
        assertEquals("shade_from_a_worker", sub(null, "ag", null))
        assertEquals("shade_from_a_worker", sub(null, "ag", " "))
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
        assertEquals(Tint.Ask, c.hue)
        assertEquals(Sort.Message, c.sort)
        assertEquals(Urgency.High, c.urgency)
        assertTrue(c.autoCancel)
        assertEquals(false, c.alertOnce)
        assertTrue(post(failed = true).alertOnce)
        assertEquals(Alert.Sort.Permit, c.kind)
        assertEquals(Opening(Door.Session, "s1", "b7"), c.tap)
        assertEquals(Locked(Lane.Approvals, Tint.Ask, c.title, Say.Res(R.string.shade_unlock_to_see)), c.locked)
    }

    @Test fun notPostedWhenSwitchedOffOrUnable() {
        val off = Desking(FakeEnv(allowed = Alert.Sort.values().toSet() - Alert.Sort.Permit))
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

    // ---- Change 4: the server's kind words ----

    @Test fun callIsAToolsAsk() {
        val s = summary(anAsk())
        assertEquals(NeedsYouSummary.Kind.Tool, s.kind)
        assertEquals("Bash", s.tool)
        assertEquals("ls -la", s.exact)
        assertEquals(NeedsYouSummary.Kind.Question, summary(anAsk(kind = "inquiry", questions = listOf(aQuestion()))).kind)
        assertEquals(NeedsYouSummary.Kind.Plan, summary(anAsk(kind = "proposal", plan = "# Do it")).kind)
    }

    /** What an approval of a word nobody knows gives, with everything else the same. */
    private fun asUnknown(a: PermitRecord, server: String? = "b7"): Card = post(a.copy(category = "elicit"), server = server)

    @Test fun oldToolWordIsAnUnknownKind() {
        val old = anAsk(kind = "tool")
        val c = post(old, server = "b7")
        assertEquals(asUnknown(old), c)
        assertTrue(c.acts.isEmpty())
        assertNull(summary(old).exact)
        assertNotEquals(post(anAsk(), server = "b7").acts, c.acts)
        val failedOld = post(old, failed = true, server = "b7")
        assertTrue(failedOld.acts.isEmpty())
    }

    @Test fun oldQuestionWordIsAnUnknownKind() {
        val old = anAsk(kind = "question", questions = listOf(aQuestion("Which?", "Red", "Blue")))
        val c = post(old, server = "b7")
        assertEquals(asUnknown(old), c)
        assertEquals("needs_you_head(Fixer,Bash)", c.title.read())
        assertTrue(c.acts.isEmpty())
        assertEquals(NeedsYouSummary.Kind.Tool, summary(old).kind)
    }

    @Test fun oldPlanWordIsAnUnknownKind() {
        val old = anAsk(kind = "plan", plan = "# Fix the cart")
        val c = post(old, server = "b7")
        assertEquals(asUnknown(old), c)
        assertEquals("needs_you_head(Fixer,Bash)", c.title.read())
        assertTrue(c.acts.isEmpty())
    }

    @Test fun callIsTheSameAsTheOldToolWordWas() {
        // A call's whole notification: the summary, buttons and every field a tool's ask had before Change 4.
        val c = post(anAsk(), server = "b7")
        assertEquals("needs_you_head(Fixer,Bash)", c.title.read())
        assertEquals("ls -la", c.text.read())
        assertEquals(listOf(Wire.DENY, Wire.ALLOW), c.acts.map { (it.fire as Fire.Broadcast).action })
        assertEquals(Ids.approval("a1"), c.id)
    }

    // ---- Change 5: the host reads the new words; each approval reaches it as it came ----

    private val everyKind = listOf("call", "inquiry", "proposal", "tool", "question", "plan", "elicit", "")

    private fun withKind(kind: String): PermitRecord =
        anAsk(kind = kind, questions = listOf(aQuestion("Which?", "Red", "Blue")), plan = "# Fix the cart")

    @Test fun summaryIsTheHostsOwnForTheApprovalAsItCame() {
        for (kind in everyKind) {
            val a = withKind(kind)
            for (s in listOf(aSession(), aSession(name = ""), null)) {
                assertEquals(kind, NeedsYouSummary.of(a, s, untitled), ApprovalCards.summary(a, s, untitled))
            }
        }
    }

    @Test fun buttonsAreTheHostsOwnForTheApprovalAsItCame() {
        for (kind in everyKind.filter { it != "call" }) {
            val a = withKind(kind)
            val words = NotifyButtons.forApproval(a).orEmpty().map { b ->
                b.label ?: when (b.word) {
                    NotifyButtons.Word.KeepPlanning -> "retain_drafting"
                    NotifyButtons.Word.ApprovePlan -> "grant_plan"
                    NotifyButtons.Word.Open -> "notif_open"
                    else -> b.word.toString()
                }
            }
            assertEquals(kind, words, post(a).acts.map { it.words.read() })
        }
    }

    @Test fun hostKnowsTheNewWordsAndNotTheOld() {
        assertEquals(NeedsYouSummary.Kind.Question, NeedsYouSummary.kindOf("inquiry"))
        assertEquals(NeedsYouSummary.Kind.Plan, NeedsYouSummary.kindOf("proposal"))
        assertEquals(NeedsYouSummary.Kind.Tool, NeedsYouSummary.kindOf("question"))
        assertEquals(NeedsYouSummary.Kind.Tool, NeedsYouSummary.kindOf("plan"))
        assertEquals("ls -la", AllowRule.answerable(anAsk(), NeedsYouSummary.LINE_MAX))
        assertNull(AllowRule.answerable(anAsk(kind = "tool"), NeedsYouSummary.LINE_MAX))
        assertNull(NotifyButtons.forApproval(withKind("question")))
        assertNull(NotifyButtons.forApproval(withKind("plan")))
    }

    @Test fun oldWordsKeepNoneOfTheirOldEffect() {
        // Each old word, posted, is exactly what its new word is not: titled like a tool's, never whole, no buttons.
        for ((old, new) in listOf("tool" to "call", "question" to "inquiry", "plan" to "proposal")) {
            val c = post(withKind(old), server = "b7")
            assertEquals(old, post(withKind("elicit"), server = "b7"), c)
            assertNotEquals(old, post(withKind(new), server = "b7"), c)
            assertTrue(old, c.acts.isEmpty())
            assertNull(old, summary(withKind(old)).exact)
        }
    }
}

package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Why it asked (IDEAS PA7; WhyAsked.kt): read from an approval and a terminal dialog's
 * `menu.permission`, the line in runs with the rule in mono, and which asks the Permissions tab
 * says why for. Never on the chat's card: the Item carries it only for the Always sheet.
 */
class WhyAskedTest {
    private val askRule = Why("ask_rule", "Ask rule Bash(python:*) overrides auto mode for this command.", "Bash(python:*)", "claude")

    @Test fun readsFromTheWire() {
        assertEquals(askRule, Why.wire(JSONObject("""{"category":"ask_rule","content":"Ask rule Bash(python:*) overrides auto mode for this command.","policy":"Bash(python:*)","comesFrom":"claude"}""")))
        val mine = Why.wire(JSONObject("""{"category":"no_rule","content":"No allow rule matches this command.","comesFrom":"this_app"}"""))!!
        assertNull(mine.rule)
        assertTrue(mine.hypernovas)
        // A kind this phone doesn't know is still shown; an unknown source is Claude Code's.
        assertEquals("sandbox", Why.wire(JSONObject("""{"category":"sandbox","content":"x","comesFrom":"elsewhere"}"""))!!.kind)
        assertFalse(Why.wire(JSONObject("""{"category":"sandbox","content":"x","comesFrom":"elsewhere"}"""))!!.hypernovas)
        // No text, nothing to show (an older daemon sends no why at all).
        assertNull(Why.wire(JSONObject("""{"category":"ask_rule","content":"  "}""")))
        assertNull(Why.wire(null))
    }

    @Test fun theRuleInMonoWhereTheTextNamesIt() {
        assertEquals(
            listOf(Why.Span("Ask rule ", false), Why.Span("Bash(python:*)", true), Why.Span(" overrides auto mode for this command.", false)),
            askRule.spans(),
        )
        // A rule the text doesn't name follows it.
        assertEquals(
            listOf(Why.Span("One of its own checks, most likely.", false), Why.Span(" · ", false), Why.Span("Bash(npm test *)", true)),
            Why("safety", "One of its own checks, most likely.", "Bash(npm test *)", "hypernova").spans(),
        )
        assertEquals(listOf(Why.Span("No allow rule matches this command.", false)), Why("no_rule", "No allow rule matches this command.", null, "hypernova").spans())
        // The rule at the very start: no empty run before it.
        assertEquals(listOf(Why.Span("Bash(x)", true), Why.Span(" asks.", false)), Why("ask_rule", "Bash(x) asks.", "Bash(x)", "claude").spans())
    }

    private fun approval(json: String) = Decode.permit(JSONObject(json))

    @Test fun anApprovalAndADialogCarryIt() {
        val a = approval("""{"ref":"a1","chatRef":"s1","category":"call","function":"Bash","gist":"Bash: python x.py","toolArgs":{"command":"python x.py"},"because":{"category":"ask_rule","content":"Ask rule Bash(python:*) in your user settings matches this command.","policy":"Bash(python:*)","comesFrom":"this_app"}}""")
        assertEquals("Bash(python:*)", a.why!!.rule)
        assertNull(approval("""{"ref":"a2","chatRef":"s1","category":"call","function":"Bash","gist":"Bash: ls","toolArgs":{}}""").why)
        val m = Decode.chat(
            JSONObject(
                """{"ref":"s1","workFolder":"/p","condition":"your_turn","tty":{"ref":"t1","computerCols":0,"handsetCols":1},
                "dialog":{"ref":"m1","heading":"Bash command","mainText":["Ask rule Bash(python:*) overrides auto mode for this command.","Do you want to proceed?"],
                "alternatives":[{"caption":"Yes"},{"caption":"No"}],"caret":0,"beyondShown":false,"backOut":true,"alternate":null,
                "permission":{"function":"Bash command","invocation":"python x.py","inquiry":"Do you want to proceed?","because":{"category":"ask_rule","content":"Ask rule Bash(python:*) overrides auto mode for this command.","policy":"Bash(python:*)","comesFrom":"claude"}}}}""",
            ),
        ).dialog!!
        assertEquals(askRule, m.permission!!.why)
    }

    private fun ask(id: String, at: Long, command: String, why: Why?, kind: String = "call") = PermitRecord(
        ref = id, chatRef = "s", madeTime = at, lapseTime = null, category = kind, function = if (kind == "call") "Bash" else "AskUserQuestion",
        gist = "Bash: $command", toolArgs = mapOf("command" to command), cause = null, canRemember = true, inquiries = emptyList(), proposal = null, why = why,
    )
    private val none = Why("no_rule", "No allow rule matches this command.", null, "hypernova")

    @Test fun thePermissionsTabSaysWhyForTheOneAskAndTheTerminalsDialog() {
        assertEquals(listOf(WhyAsk("Bash", "python x.py", askRule)), whyAsksOf(listOf(ask("a", 1, "python x.py", askRule)), null))
        // An ask that says nothing, and a question, aren't listed.
        assertEquals(emptyList<WhyAsk>(), whyAsksOf(listOf(ask("a", 1, "ls", null), ask("q", 2, "", none, kind = "inquiry")), null))
        // Claude Code's own dialog in the terminal, after the ask (a Bash title reads with "$ ").
        val dialog = Dialog.Permission("Bash command · from the Explore agent", "make deploy", "Do you want to proceed?", none)
        assertEquals(listOf(WhyAsk("Bash", "make deploy", none)), whyAsksOf(emptyList(), dialog))
        assertEquals(listOf(WhyAsk("Edit file", "Do you want to make this edit?", none)), whyAsksOf(emptyList(), Dialog.Permission("Edit file", null, "Do you want to make this edit?", none)))
        assertEquals(emptyList<WhyAsk>(), whyAsksOf(emptyList(), Dialog.Permission("Bash command", "ls", "Do you want to proceed?", null)))
        // Two tool asks: "Asks waiting" says why under each instead.
        assertEquals(emptyList<WhyAsk>(), whyAsksOf(listOf(ask("a", 1, "python x.py", askRule), ask("b", 2, "make", none)), dialog))
    }

    @Test fun theApprovalItemCarriesItForTheAlwaysSheet() {
        val a = ask("ap1", 1, "python x.py", askRule)
        val items = Posts.assemble(listOf(PostRecord.Permit("e1", 1L, "ap1", a.gist, null)), mapOf("ap1" to a), emptyMap(), emptyMap(), "s", "/p", now = 2L)
        assertEquals(askRule, (items.single() as Post.Permit).why)
        // Its `reason` (shown on the card) stays Claude Code's own, empty here: the card is unchanged.
        assertEquals("", (items.single() as Post.Permit).cause)
    }
}

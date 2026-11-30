package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.ui.home.CardAsk
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fork: Claude Code's own permission dialog in a session's terminal (`menu.permission`) is drawn as
 * an approval: Allow its Yes, Deny its last No, other options as they are, on Home too. Any other
 * menu keeps its menu card; Codex's terminal and a session with no shared terminal have none.
 */
class TerminalAskTest {
    /** The Arc session's dialog as the daemon sends it (2026-10-30). */
    private val arc = """{"ref":"30ccf6a3eb6b","heading":"Bash command",
        "mainText":["Smoke-check all live pages","Ask rule Bash(python:*) overrides auto mode for this command.","/permissions to let auto mode decide","Do you want to proceed?"],
        "alternatives":[{"caption":"Yes","subline":null,"selected":false},{"caption":"No","subline":null,"selected":false}],
        "pageMark":0,"beyondShown":false,"backOut":true,"alternate":null,
        "permission":{"function":"Bash command","invocation":"/p/.venv/bin/python /p/check.py http://h:8108 /healthz","inquiry":"Do you want to proceed?"}}"""

    private fun wire(menu: String, extra: String = """"tty":{"ref":"t1","computerCols":0,"handsetCols":1}""") =
        Decode.chat(JSONObject("""{"ref":"s1","workFolder":"/p","condition":"your_turn",$extra,"dialog":$menu}"""))

    private fun session(menu: Dialog?, term: Boolean = true, agent: String = EngineKind.CLAUDE) =
        Chat("s1", "s1", "t", "p", ChatState.YourTurn, "opus", "auto", "", 0L, tty = if (term) TtyLine("t1", 0, 1) else null, dialog = menu, engine = agent)

    @Test fun theArcDialogIsAnApproval() {
        val m = wire(arc).dialog
        assertEquals(Dialog.Permission("Bash command", "/p/.venv/bin/python /p/check.py http://h:8108 /healthz", "Do you want to proceed?"), m?.permission)
        val ask = TerminalAsk.of(session(m))!!
        assertEquals("30ccf6a3eb6b", ask.menuId)
        assertEquals(0, ask.allow)
        assertEquals(1, ask.deny)
        assertEquals(emptyList<TerminalAsk.Extra>(), ask.extras)
        assertTrue(ask.isBash)
        assertEquals("Do you want to proceed?", ask.lines.last())
    }

    @Test fun moreOptionsStayAsTheyAre() {
        val m = Dialog(
            "m2", "Bash command", listOf("Do you want to proceed?"),
            listOf(
                Dialog.Choice("Yes", null, false),
                Dialog.Choice("Yes, and always allow access to /tmp/x from this project", null, false),
                Dialog.Choice("Yes, and switch to auto mode", "auto mode handles these prompts for you", false),
                Dialog.Choice("No", null, false),
            ),
            0, false, true, null, Dialog.Permission("Bash command", "touch /tmp/x/ok", "Do you want to proceed?"),
        )
        val ask = TerminalAsk.of(m)!!
        assertEquals(0, ask.allow)
        assertEquals(3, ask.deny)
        assertEquals(listOf(1, 2), ask.extras.map { it.choice })
        assertEquals("auto mode handles these prompts for you", ask.extras[1].detail)
    }

    @Test fun otherMenusKeepTheirCard() {
        // /model, or an older daemon (no permission): the menu card as before.
        val model = wire("""{"ref":"m3","heading":"Select model","mainText":[],"alternatives":[{"caption":"Opus"},{"caption":"Sonnet"}],"pageMark":0,"beyondShown":false,"backOut":true}""").dialog
        assertNull(model?.permission)
        assertNull(TerminalAsk.of(session(model)))
        // Without a Yes first and a No, it isn't one to Allow or Deny.
        val odd = wire(arc).dialog!!.copy(alternatives = listOf(Dialog.Choice("Maybe", null, false), Dialog.Choice("No", null, false)))
        assertNull(TerminalAsk.of(odd))
    }

    @Test fun onlyInAClaudeCodeTerminal() {
        val m = wire(arc).dialog
        assertNull(TerminalAsk.of(session(m, term = false)))
        assertNull(TerminalAsk.of(session(m, agent = EngineKind.CODEX)))
    }

    @Test fun homeCardAllowsAndDeniesIt() {
        val m = wire(arc).dialog
        val card = CardAsk.of(null, session(m))
        assertTrue(card is CardAsk.Terminal)
        assertEquals("30ccf6a3eb6b", card!!.id)
        assertTrue(card.allow)
        // A command too long for the summary's two lines still has Allow (owner, 2026-11-18, "Alerts always offer Allow").
        val long = m!!.copy(permission = m.permission!!.copy(command = "/p/.venv/bin/python /p/check.py --all-pages --retries 3 --timeout 30 http://h:8108 /healthz"))
        assertTrue((CardAsk.of(null, session(long)) as CardAsk.Terminal).allow)
        // An approval waiting comes first (the daemon shows no menu then anyway).
        val approval = Decode.permit(JSONObject("""{"ref":"ap1","chatRef":"s1","category":"call","function":"Bash","gist":"Bash: ls","toolArgs":{"command":"ls"}}"""))
        assertEquals(CardAsk.Exact("ap1", "Bash", "ls"), CardAsk.of(approval, session(m)))
        assertNull(CardAsk.of(null, session(null)))
    }
}

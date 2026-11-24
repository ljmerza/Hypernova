package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.Aside
import com.prudnikweb.hypernova.data.AsideWire
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.TermLink
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the session sheet's BTW tab (ui/session/BtwTab.kt) can ask, and the side question it reads (data/Aside.kt). Its screen: ui/screens/BtwTabTest. */
class BtwTabTest {
    private fun session(phase: Phase = Phase.Idle, origin: String? = "terminal", term: TermLink? = null, agentJob: String? = null, agent: String = AgentKind.CLAUDE) =
        Session("00", "s", "s", "p", SessionState.Idle, "claude-opus-5-5", "default", "", 0L, phase = phase, origin = origin, term = term, agentJob = agentJob, agent = agent)

    @Test fun aSideQuestionGoesToAnOpenClaudeSessionInATerminalOrAJob() {
        assertTrue(asideReach(session(term = TermLink("t", 0, 1))))
        assertTrue(asideReach(session(agentJob = "feedbeef")))
        assertFalse(asideReach(session(origin = "this_app")))
        assertFalse(asideReach(session(origin = "tty")))
        assertFalse(asideReach(session(phase = Phase.Ended, agentJob = "feedbeef")))
        assertFalse(asideReach(session(term = TermLink("t", 0, 1), agent = AgentKind.CODEX)))
    }

    @Test fun theMacsAnswerReadsAsAnAside() {
        val a = AsideWire.of(JSONObject("""{"aside":{"ref":"a1","inquiry":"why?","condition":"replied","explanation":"Because.","trouble":null,"clipped":true,"posedTime":5,"moment":9}}"""))!!
        assertEquals("Because.", a.answer)
        assertEquals(Aside.ANSWERED, a.state)
        assertTrue(a.clipped)
        assertFalse(a.asking)
        assertNull(AsideWire.of(JSONObject("""{"aside":null}""")))
        assertTrue(AsideWire.of(JSONObject("""{"aside":{"ref":"a2","inquiry":"q","condition":"thinking_it_over"}}"""))!!.asking)
    }

    @Test fun theTabComesRightAfterOverview() {
        assertEquals(SheetTab.Btw, SheetTab.entries[SheetTab.Overview.ordinal + 1])
    }
}

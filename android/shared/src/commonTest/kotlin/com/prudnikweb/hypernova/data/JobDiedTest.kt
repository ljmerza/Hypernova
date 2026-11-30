package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A `claude agents` job that died (data/JobDied.kt; docs/PROTOCOL.md, `{t:"job.died"}`, Session.died). */
class JobDiedTest {
    @Test fun theMessageIsRead() {
        val d = JobDied.parse(JSONObject("""{"topic":"job.died","chatRef":"s1","chore":"ab12","cause":"exit 1 — boom","moment":1700000000000}"""))
        assertEquals(JobDied("s1", "exit 1 — boom", 1700000000000L), d)
        assertEquals(JobDied("s1", null, 0L), JobDied.parse(JSONObject("""{"chatRef":"s1","cause":"  "}""")))
        assertNull(JobDied.parse(JSONObject("""{"cause":"x"}""")))
    }

    /** Said as a session stopping on an error: its kind, the session it opens, why; one id per death. */
    @Test fun theNoticeIsAnErrorThatOpensTheSession() {
        val n = JobDied("s1", "SIGKILL (137)", 5L).notice("Crashy", "fallback")
        assertEquals(Alert.Sort.Broke, n.category)
        assertEquals("s1", n.chatId)
        assertEquals("Crashy", n.heading)
        assertEquals("SIGKILL (137)", n.content)
        assertEquals("fallback", JobDied("s1", null, 5L).notice("Crashy", "fallback").content)
        assertEquals(n.ref, JobDied("s1", "other words", 5L).notice("Crashy", "x").ref)
        assertTrue(n.ref != JobDied("s1", "SIGKILL (137)", 6L).notice("Crashy", "x").ref)
    }

    @Test fun theSessionSaysItDied() {
        val base = """"ref":"s1","heading":"t","workFolder":"/w","workspaceName":"w","startedIn":"tty","condition":"resting","backendRef":"anthropic""""
        assertTrue(Decode.chat(JSONObject("""{$base,"died":{"cause":"exit 1"}}""")).died)
        assertTrue(Decode.chat(JSONObject("""{$base,"died":{"cause":null}}""")).died)
        assertFalse(Decode.chat(JSONObject("""{$base}""")).died)
    }

    private fun job(died: Boolean, state: ChatState = ChatState.Resting, phase: ChatStage = ChatStage.from(state), agents: Int = 0) =
        Chat("s1", "s1", "t", "p", state, "opus", "default", "", 0L, stage = phase, agentJob = "j1", died = died, busyWorkerCount = agents)

    /** Only a Completed card says it: not one at work again, waiting on the owner, or gone to History. */
    @Test fun theCardLineIsForACompletedJobThatDied() {
        assertTrue(job(true).diedLine)
        assertFalse(job(false).diedLine)
        assertFalse(job(true, ChatState.Busy).diedLine)
        assertFalse(job(true, ChatState.YourTurn).diedLine)
        assertFalse(job(true, agents = 2).diedLine)
        assertFalse(job(true, phase = ChatStage.Over).diedLine)
    }
}

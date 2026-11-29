package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Home's Restart all (data/OutdatedJobs.kt; docs/PROTOCOL.md, `POST /v1/jobs/respawn`). */
class OutdatedJobsTest {
    private fun job(id: String, runs: String? = "2.1.312", installed: String = "2.1.314", agentJob: String? = "j$id", phase: ChatStage = ChatStage.Resting) =
        Chat(id, id, id, "p", ChatState.Resting, "claude-opus-5-5", "default", "", 0L, stage = phase, agentJob = agentJob, agentOutdated = runs?.let { OutdatedClaude(it, installed) })

    @Test fun onlyOpenJobsOnAnOlderClaudeCodeAreRestarted() {
        val list = listOf(job("a"), job("b", runs = null), job("c", agentJob = null), job("d", phase = ChatStage.Over), job("e"))
        assertEquals(listOf("a", "e"), OutdatedJobs.of(list).map { it.ref })
        assertEquals(emptyList<Chat>(), OutdatedJobs.of(listOf(job("b", runs = null))))
    }

    /** Swiped away, the notice comes back for another job behind, or once Claude Code updates again; not for the same ones. */
    @Test fun theNoticeComesBackForAnotherJobOrANewerInstall() {
        val two = OutdatedJobs.attention(listOf(job("a"), job("e")))
        assertEquals(two, OutdatedJobs.attention(listOf(job("e"), job("a"))))
        assertNotEquals(two, OutdatedJobs.attention(listOf(job("a"), job("e"), job("f"))))
        assertNotEquals(two, OutdatedJobs.attention(listOf(job("a", installed = "2.1.320"), job("e", installed = "2.1.320"))))
    }

    @Test fun eachJobsAnswerIsRead() {
        val o = JSONObject("""{"hits":[{"ref":"a","chore":"ja","success":true,"spokenText":"Respawned"},{"ref":"e","chore":"je","success":false,"spokenText":"Couldn't respawn je: it isn't running"},{"chore":"x","success":true}]}""")
        assertEquals(listOf(JobRestart("a", true, "Respawned"), JobRestart("e", false, "Couldn't respawn je: it isn't running")), OutdatedJobs.results(o))
        assertEquals(emptyList<JobRestart>(), OutdatedJobs.results(JSONObject("{}")))
    }

    @Test fun aReleasePageOnlyForWhatReadsAsAVersion() {
        assertEquals("https://github.com/anthropics/claude-code/releases/tag/v2.1.317", OutdatedJobs.releaseUrl("2.1.317"))
        assertEquals("https://github.com/anthropics/claude-code/releases/tag/v2.1.317-beta.1", OutdatedJobs.releaseUrl("2.1.317-beta.1"))
        for (bad in listOf(null, "", "latest", "2.1", "2.1.317/../../evil", "2.1.317?x=1", "https://evil.example/2.1.317", "2.1.317 evil")) {
            assertEquals("$bad", null, OutdatedJobs.releaseUrl(bad))
        }
    }
}

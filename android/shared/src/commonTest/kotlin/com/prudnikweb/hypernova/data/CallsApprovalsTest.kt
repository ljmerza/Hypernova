package com.prudnikweb.hypernova.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallsApprovalsTest {

    private val table: List<Triple<Answer, String, Resolution>> = listOf(
        Triple(Answer.Allow, """{"verdict":"allow"}""", Resolution.Allowed),
        Triple(Answer.Always, """{"verdict":"remember"}""", Resolution.AllowedAlways),
        Triple(
            Answer.AlwaysAs(AlwaysScope.Project, listOf("Bash(ls:*)", "Read")),
            """{"verdict":"remember","reach":"project","policies":["Bash(ls:*)","Read"]}""",
            Resolution.AllowedAlways,
        ),
        Triple(Answer.Session, """{"verdict":"chat"}""", Resolution.AllowedSession),
        Triple(Answer.Deny, """{"verdict":"refuse"}""", Resolution.Denied),
        Triple(Answer.ApprovePlan, """{"verdict":"allow"}""", Resolution.PlanApproved),
        Triple(Answer.KeepPlanning, """{"verdict":"refuse","sentence":"plan_keep_message"}""", Resolution.KeptPlanning),
        Triple(
            Answer.Answers(mapOf("Which?" to "This one", "Why?" to "Because")),
            """{"verdict":"allow","responses":{"Which?":"This one","Why?":"Because"}}""",
            Resolution.Answered,
        ),
    )

    @Test
    fun eachAnswerShowsAtOnceThenSendsItsBody() {
        for ((answer, body, shown) in table) {
            callsTest { rig ->
                rig.answer("{}")
                val sent = rig.calls.answerSent("a1", answer)
                assertEquals("$answer shown at once", shown, rig.state.answered["a1"])
                assertEquals("$answer before any request", 0, rig.server.requestCount)
                assertEquals(NotifySent.Ok, sent.await())
                callsAssertRequest(rig.take(), "POST", "/api/permits/a1", body)
            }
        }
    }

    @Test
    fun okDropsTheApproval() = callsTest { rig ->
        assertTrue("a1" in rig.state.approvals)
        rig.answer("{}")
        assertEquals(NotifySent.Ok, rig.calls.answerSent("a1", Answer.Allow).await())
        assertFalse("a1" in rig.state.approvals)
        assertTrue(rig.toasts.isEmpty())
    }

    @Test
    fun a409IsAnsweredElsewhereWithAToast() = callsTest { rig ->
        rig.refuse(409, "settled_already", "This was already answered.")
        assertEquals(NotifySent.Moved, rig.calls.answerSent("a1", Answer.Deny).await())
        assertNull(rig.state.answered["a1"])
        assertFalse("a1" in rig.state.approvals)
        assertEquals("elsewhere", rig.state.resolved["a1"]?.decision)
        assertEquals(listOf("err_already_answered"), rig.toasts)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun anyOtherFailureUnmarksAndToastsTheFailure() = callsTest { rig ->
        rig.refuse(500, "boom", "It broke")
        assertEquals(NotifySent.Failed, rig.calls.answerSent("a1", Answer.Allow).await())
        assertNull(rig.state.answered["a1"])
        assertTrue("a1" in rig.state.approvals)
        assertEquals(listOf("It broke"), rig.toasts)
        rig.refuse(500, "boom", null)
        assertEquals(NotifySent.Failed, rig.calls.answerSent("a1", Answer.Allow).await())
        assertEquals("err_answer", rig.toasts.last())
    }

    @Test
    fun a401UnpairsAndFails() = callsTest { rig ->
        rig.refuse(401, null, null)
        assertEquals(NotifySent.Failed, rig.calls.answerSent("a1", Answer.Allow).await())
        assertEquals(1, rig.unpaired)
        assertEquals(listOf("problem_unpaired"), rig.toasts)
    }

    @Test
    fun answerAsyncIsTrueUnlessItFailed() = callsTest { rig ->
        rig.answer("{}")
        assertTrue(rig.calls.answerAsync("a1", Answer.Allow).await())
        rig.refuse(409, "settled_already", null)
        assertTrue(rig.calls.answerAsync("a2", Answer.Allow).await())
        rig.refuse(500, "boom", null)
        val d = rig.calls.answerAsync("a3", Answer.Session)
        assertEquals(Resolution.AllowedSession, rig.state.answered["a3"])
        assertFalse(d.await())
    }

    @Test
    fun answerApprovalWaitsForTheOutcome() = callsTest { rig ->
        rig.answer("{}")
        assertTrue(rig.calls.answerApproval("a1", Answer.Allow))
        rig.refuse(500, "boom", null)
        assertFalse(rig.calls.answerApproval("a2", Answer.Allow))
    }

    @Test
    fun answerUsesTheItemsApprovalId() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.answer("s1", Item.Approval("k", "Bash", "ls", "", approvalId = "a2"), Answer.Deny)
        assertEquals(Resolution.Denied, rig.state.answered["a2"])
        callsWaitFor { "a2" !in rig.state.approvals }
        callsAssertRequest(rig.take(), "POST", "/api/permits/a2", """{"verdict":"refuse"}""")
    }

    @Test
    fun answerWithoutAnApprovalIdDoesNothing() = callsTest { rig ->
        rig.calls.answer("s1", Item.Approval("k", "Bash", "ls", ""), Answer.Allow)
        advanceUntilIdle()
        Thread.sleep(50)
        advanceUntilIdle()
        assertEquals(0, rig.server.requestCount)
        assertTrue(rig.state.answered.isEmpty())
    }

    @Test
    fun allowSeveralMarksAtOnceAndCountsTheAllowed() = callsTest { rig ->
        rig.answer("""{"granted":["a1"]}""")
        assertEquals(1, rig.calls.allowSeveral("s1", listOf("a1", "a2")).getOrThrow())
        assertFalse("a1" in rig.state.approvals)
        assertFalse("a2" in rig.state.approvals)
        rig.answer("{}")
        assertEquals(1, rig.calls.allowSeveral("s1", listOf("a3")).getOrThrow())
        assertFalse("a3" in rig.state.approvals)
    }

    @Test
    fun allowSeveralShowsAllowedBeforeTheAnswer() = callsTest { rig ->
        rig.server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("{}").setHeadersDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS))
        val job = backgroundScope.async { rig.calls.allowSeveral("s1", listOf("a1", "a2")) }
        callsWaitFor { rig.server.requestCount == 1 }
        assertEquals(Resolution.Allowed, rig.state.answered["a1"])
        assertEquals(Resolution.Allowed, rig.state.answered["a2"])
        assertEquals(2, job.await().getOrThrow())
    }

    @Test
    fun allowSeveralFailingUnmarks() = callsTest { rig ->
        rig.refuse(500, "boom", null)
        assertEquals("err_answer", callsFailure(rig.calls.allowSeveral("s1", listOf("a1", "a2"))).message)
        assertTrue(rig.state.answered.isEmpty())
        assertTrue("a1" in rig.state.approvals)
    }
}

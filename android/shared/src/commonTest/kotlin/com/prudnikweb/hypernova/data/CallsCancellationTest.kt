package com.prudnikweb.hypernova.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import com.prudnikweb.hypernova.data.activity.Period
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** A coroutine cancelled while its request is out is passed on, never turned into an outcome. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallsCancellationTest {

    private suspend fun TestScope.cancelledWhileOut(rig: CallsRig, block: suspend () -> Any?) {
        rig.server.enqueue(MockResponse().setBody("{}").setHeadersDelay(300, TimeUnit.MILLISECONDS))
        var outcome: Any? = "none"
        val job = launch { outcome = block() }
        runCurrent()
        rig.take()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals("no outcome", "none", outcome)
    }

    private val patterns: List<Pair<String, suspend (CallsRig) -> Any?>> = listOf(
        "the usual rule" to { r -> r.calls.renameSession("s1", "x") },
        "a required part" to { r -> r.calls.start(NewSessionRequest("/p", null, "hi", null, null, "default")) },
        "askAside" to { r -> r.calls.askAside("s1", "q") },
        "setModel" to { r -> r.calls.setModel("s1", "m") },
        "signIn" to { r -> r.calls.signIn(true) },
        "answerMenuFrom" to { r -> r.calls.answerMenuFrom("s1", "m1", 1, null) },
        "switchAgent" to { r -> r.calls.switchAgent("s1", "codex", "t", null, null, null) },
        "the setting rule" to { r -> r.calls.changeAgentSetting("claude", "k", "v", null) },
        "the provider rule" to { r -> r.calls.saveProvider(null, ProviderInput("P", "self_hosted", null, null, ProviderModels())) },
        "files" to { r -> r.calls.files("/p") },
        "send later" to { r -> r.calls.loadDeferred("s1") },
        "searchHistory" to { r -> r.calls.searchHistory("x") },
        "activityReport" to { r -> r.calls.activityReport(Period.Day) },
        "models" to { r -> r.calls.models() },
        "codexModels" to { r -> r.calls.codexModels() },
        "commands" to { r -> r.calls.commands(null) },
        "forget" to { r -> r.calls.forget() },
        "answerApproval" to { r -> r.calls.answerApproval("a1", Answer.Allow) },
    )

    @Test
    fun everyKindOfMemberPassesCancellationOn() {
        val problems = ArrayList<String>()
        for ((name, run) in patterns) {
            try {
                callsTest { rig -> cancelledWhileOut(rig) { run(rig) } }
            } catch (e: Throwable) {
                problems += "$name: $e"
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun aCancelledAllowSeveralUndoesItsMark() = callsTest { rig ->
        rig.server.enqueue(MockResponse().setBody("{}").setHeadersDelay(300, TimeUnit.MILLISECONDS))
        var outcome: Any? = "none"
        val job = launch { outcome = rig.calls.allowSeveral("s1", listOf("a1", "a2")) }
        runCurrent()
        assertEquals(Resolution.Allowed, rig.state.answered["a1"])
        rig.take()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals("none", outcome)
        assertTrue(rig.state.answered.isEmpty())
        assertTrue("a1" in rig.state.approvals)
    }

    @Test
    fun aCancelledAnswerUndoesItsMark() = callsTest { rig ->
        rig.server.enqueue(MockResponse().setBody("{}").setHeadersDelay(300, TimeUnit.MILLISECONDS))
        val sent = rig.calls.answerSent("a1", Answer.Deny)
        assertEquals(Resolution.Denied, rig.state.answered["a1"])
        runCurrent()
        rig.take()
        sent.cancel()
        sent.join()
        assertTrue(sent.isCancelled)
        assertFalse("a1" in rig.state.answered)
        assertTrue(rig.toasts.isEmpty())
    }

    @Test
    fun aCancelledModelsFetchKeepsNothing() = callsTest { rig ->
        rig.calls.clock = { 0L }
        cancelledWhileOut(rig) { rig.calls.models() }
        rig.answer("""{"backends":[]}""")
        assertTrue(rig.calls.models().isSuccess)
        assertEquals(2, rig.server.requestCount)
    }
}

package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.approval
import com.prudnikweb.hypernova.data.StateKit.provider
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Change 11: `laterHeard` counts the send-later lists heard live, and nothing else. */
class StateLaterHeardTest {
    private fun ready(): StateHarness = StateHarness(visible = false).also { it.snap(snapshot(listOf(session("s")))) }

    private fun later(items: String) = """{"topic":"later.changed","scheduled":$items}"""

    @Test fun itStartsAtZero() {
        assertEquals(0, StateHarness(visible = false).state.laterHeard)
        assertEquals("a snapshot doesn't count", 0, ready().state.laterHeard)
    }

    @Test fun eachListHeardAddsOneWhateverItHolds() {
        val h = ready()
        val one = """[{"ref":"1","chatRef":"s","content":"one"}]"""
        h.msg(later(one))
        assertEquals(1, h.state.laterHeard)
        h.msg(later(one))
        assertEquals("an unchanged list counts too", 2, h.state.laterHeard)
        assertEquals(JSONArray(one).toString(), h.state.deferredJson("s"))
        h.msg(later("[]"))
        assertEquals("an empty list counts too", 3, h.state.laterHeard)
        h.msg(later("[]"))
        assertEquals("an empty list again counts too", 4, h.state.laterHeard)
        h.msg(later("""[{"ref":"2","chatRef":null,"startChat":{"directory":"/x"}}]"""))
        assertEquals("a list naming no session counts too", 5, h.state.laterHeard)
    }

    @Test fun theRequestsAnswersLeaveItAlone() {
        val h = ready()
        h.state.deferredChanged("s", """[{"ref":"9"}]""")
        h.state.deferredChanged("s", "[]")
        h.state.scheduledChanged("""[{"ref":"9"}]""")
        h.state.scheduledChanged("[]")
        assertEquals(0, h.state.laterHeard)
        h.msg(later("[]"))
        h.state.deferredChanged("s", """[{"ref":"9"}]""")
        h.state.scheduledChanged("[1]")
        assertEquals(1, h.state.laterHeard)
        assertEquals("""[{"ref":"9"}]""", h.state.deferredJson("s"))
        assertEquals("[1]", h.state.scheduledJson())
    }

    @Test fun everyOtherMessageLeavesItAlone() {
        val h = ready()
        h.msg(later("[]"))
        val others = listOf(
            """{"topic":"overview.full","overview":${snapshot(listOf(session("s")))}}""",
            """{"topic":"chat.changed","chat":${session("n")}}""",
            """{"topic":"chat.gone","ref":"n"}""",
            """{"topic":"job.died","chatRef":"s","cause":"exit 1","moment":5}""",
            """{"topic":"post.added","chatRef":"s","post":{"ref":"n:1","category":"heads_up","content":"x"}}""",
            """{"topic":"post.gone","chatRef":"s","ref":"n:1"}""",
            """{"topic":"permit.opened","permit":${approval("1", "s")}}""",
            """{"topic":"permit.settled","ref":"1","verdict":"grant"}""",
            """{"topic":"allowance.changed","allowance":{"comesFrom":"from_anthropic"}}""",
            """{"topic":"worker.changed","worker":{"ref":"a1","chatRef":"s"}}""",
            """{"topic":"pipeline.changed","pipeline":{"ref":"w1","chatRef":"s"}}""",
            """{"topic":"process.changed","process":{"ref":"b1","chatRef":"s"}}""",
            """{"topic":"workspaces.changed","workspaces":[{"location":"/p"}]}""",
            JSONObject().put("topic", "backends.changed").put("backends", JSONArray(listOf(provider("p")))).toString(),
            """{"topic":"identity.changed","identity":{"condition":"fine","tier":"max"}}""",
            """{"topic":"codex.changed","codex":{"present":true,"isOn":true,"linked":false}}""",
            """{"topic":"claude.changed","claude":{"present":false,"release":"2"}}""",
            """{"topic":"power.changed","power":{"charge":84,"plugged":false,"onMains":false}}""",
            """{"topic":"browsing.changed","browsing":{"openBeyondWorkspaces":true}}""",
            """{"topic":"upgrade.changed","upgrade":{"automatic":false,"present":true,"condition":"setting_up"}}""",
            """{"topic":"tracing.changed","tracing":{"engaged":true,"endTime":9}}""",
            """{"topic":"preferences.changed"}""",
            """{"topic":"notice.raised","notice":{"ref":"no_1","handle":"N","content":"t","toward":"handset"}}""",
            """{"topic":"local_net.changed","localNet":{"certHash":"${"ab".repeat(32)}"}}""",
            """{"topic":"latest_apk.changed","latestApk":{"build":4300,"release":"0.43.0"}}""",
        )
        // Every message kind but DeferredChanged, each read as the kind it is meant to be.
        val kinds = others.map { HubMessage.read(JSONObject(it))!!::class }.toSet()
        assertEquals(25, kinds.size)
        assertFalse(HubMessage.DeferredChanged::class in kinds)
        for (m in others) {
            h.msg(m)
            assertEquals(m, 1, h.state.laterHeard)
        }
        h.snap(snapshot(listOf(session("s"))))
        h.state.foreground()
        assertEquals(1, h.state.laterHeard)
        h.msg(later("[]"))
        assertEquals(2, h.state.laterHeard)
    }

    @Test fun itIsNeverReset() {
        val h = ready()
        h.msg(later("[]"))
        h.msg(later("[]"))
        h.snap(snapshot(listOf(session("x"))))
        assertEquals("a new snapshot doesn't reset it", 2, h.state.laterHeard)
        h.state.close()
        h.msg(later("[]"))
        assertEquals(3, h.state.laterHeard)
    }
}

package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.WorkerBoard
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Posts
import com.prudnikweb.hypernova.data.Decode
import com.prudnikweb.hypernova.data.eachChild
import com.prudnikweb.hypernova.ui.session.TranscriptPost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The chat's agent and workflow cards (ui/components: AgentCard, WorkflowCard), built as the live hub
 * builds them: the contract fixtures' transcript (an Agent call and a Workflow call) with their board
 * (rest-agents.json, its times moved to the samples' clock and both ended, so the picture holds still).
 * A tap on an agent opens its own screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h1400dp")
class AgentCardsChatTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private companion object {
        const val MAIN = "c0ffee00-0000-4000-8000-00000000c0de"
        const val PLAIN = "a5e1c7d3b9f208641"
    }

    @Before fun setUp() = resetPrefs()

    private fun board(): WorkerBoard {
        val o = ScreenFixtures.json("rest-agents")
        val start = Samples.NOW - 5 * 60_000L
        val end = Samples.NOW - 60_000L
        val agents = o.getJSONArray("workers")
        for (i in 0 until agents.length()) agents.getJSONObject(i).put("progress", "finished").put("launchTime", start).put("closeTime", end).put("recentTime", end)
        agents.getJSONObject(1).put("finalWords", "Two messages name the wrong line.")
        val wfs = o.getJSONArray("pipelines")
        wfs.getJSONObject(0).put("progress", "finished").put("launchTime", start).put("closeTime", end)
        return WorkerBoard(o.optJSONArray("workers").eachChild(Decode::worker).associateBy { it.ref }, o.optJSONArray("pipelines").eachChild(Decode::pipeline).associateBy { it.ref })
    }

    private fun cards(): List<Post> {
        val events = ScreenFixtures.events("rest-session-events")
        val items = Posts.assemble(events, emptyMap(), emptyMap(), emptyMap(), MAIN, "/home/me/Projects/app-parser-fix", Samples.NOW, active = false, board = board(), orphans = false)
        return items.filter { it is Post.WorkerCard || it is Post.PipelineCard }
    }

    @Test fun anAgentsCardAndAWorkflowsCardAreDrawnAndAnAgentOpensItsScreen() {
        val items = cards()
        assertEquals(listOf(Post.WorkerCard::class, Post.PipelineCard::class), items.map { it::class })
        val hub = DemoStation()
        rule.setContent {
            Harness(spy) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    for (it in items) TranscriptPost(hub, MAIN, it, Modifier.fillMaxWidth())
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Check the error messages", substring = true, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("docs-sweep", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithText("Find", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.snap("chat_agent_and_workflow_cards")
        rule.onNodeWithText("Check the error messages", substring = true, useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertTrue(spy.opened.toString(), "agent:$MAIN/$PLAIN" in spy.opened)
    }
}

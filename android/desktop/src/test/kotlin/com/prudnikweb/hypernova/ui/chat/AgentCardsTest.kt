package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.AgentView
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.PhaseState
import com.prudnikweb.hypernova.data.PhaseView
import com.prudnikweb.hypernova.data.WorkflowView
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class AgentCardsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = testSetUp()

    private fun countText(t: String, substring: Boolean = false) =
        rule.onAllNodesWithText(t, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun agent(
        id: String = "a1",
        state: AgentState = AgentState.Done,
        label: String = "Review the parser",
        type: String = "Explore",
        activity: String? = null,
        tokens: Long? = 20_000,
        toolUses: Int? = 1,
        result: String? = "The parser never trims its input.",
        asking: Boolean = false,
        depth: Int = 0,
    ) = AgentView(id, label, type, state, activity, startedAt = 1_000, endedAt = 241_000, tokens = tokens, toolUses = toolUses, result = result, asking = asking, depth = depth)

    // ─── Agent card ──────────────────────────────────────────────────

    @Test fun agentCardDoneSentence() {
        rule.setContent { AgentCard(Item.AgentCard("c", agent()), onOpen = {}) }
        rule.onNode(hasContentDescription("Explore agent. Review the parser. Done Ran for 4m 0s, 20k tokens, 1 tool call.")).assertExists()
        rule.onNodeWithText("EXPLORE AGENT", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("The parser never trims its input.", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("4m 0s", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("20k", useUnmergedTree = true).assertExists()
    }

    @Test fun agentCardFailedSentence() {
        rule.setContent { AgentCard(Item.AgentCard("c", agent(state = AgentState.Failed, tokens = null, toolUses = 3, result = null, type = "general-purpose")), onOpen = {}) }
        rule.onNode(hasContentDescription("general agent. Review the parser. Failed. Ran for 4m 0s, 3 tool calls.")).assertExists()
        assertEquals(HN.danger.copy(alpha = 0.85f), rule.onNodeWithText("Failed.", useUnmergedTree = true).textColor())
    }

    @Test fun agentCardStoppedSentence() {
        rule.setContent { AgentCard(Item.AgentCard("c", agent(state = AgentState.Stopped, tokens = null, toolUses = 0, result = "")), onOpen = {}) }
        rule.onNode(hasContentDescription("Explore agent. Review the parser. Stopped before it finished. Ran for 4m 0s.")).assertExists()
        rule.onNodeWithText("stopped", useUnmergedTree = true).assertExists()
        assertEquals(HN.inkDim, rule.onNodeWithText("Stopped before it finished.", useUnmergedTree = true).textColor())
    }

    @Test fun agentCardRunningSentences() {
        rule.setContent {
            Column {
                AgentCard(Item.AgentCard("c", agent(id = "1", state = AgentState.Running, activity = "Reading parser.ts", tokens = null, toolUses = 0).copy(endedAt = 61_000)), onOpen = {})
                AgentCard(Item.AgentCard("d", agent(id = "2", state = AgentState.Running, tokens = null, toolUses = 0).copy(endedAt = 61_000)), onOpen = {})
                AgentCard(Item.AgentCard("e", agent(id = "3", state = AgentState.Running, asking = true, tokens = null, toolUses = 0).copy(endedAt = 61_000)), onOpen = {})
            }
        }
        rule.onNode(hasContentDescription("Explore agent. Review the parser. Working: Reading parser.ts Ran for 1m 0s.")).assertExists()
        rule.onNode(hasContentDescription("Explore agent. Review the parser. Working Ran for 1m 0s.")).assertExists()
        rule.onNode(hasContentDescription("Explore agent. Review the parser. Waiting for your answer Ran for 1m 0s.")).assertExists()
        assertEquals(1, countText("Reading parser.ts"))
        assertEquals(1, countText("Starting…"))
        assertEquals(1, countText("Waiting for your answer"))
        assertEquals(3, countText("▸ "))
        assertEquals(3, rule.onAllNodes(androidx.compose.ui.test.hasTestTag("tx-cursor"), useUnmergedTree = true).fetchSemanticsNodes().size)
        // A running agent's report isn't shown.
        assertEquals(0, countText("The parser never trims its input."))
    }

    @Test fun agentCardClick() {
        val opened = mutableListOf<String>()
        rule.setContent { AgentCard(Item.AgentCard("c", agent(id = "zz")), onOpen = { opened += it }) }
        rule.onNode(hasClickLabel("Open agent") and hasButtonRole()).performClick()
        assertEquals(listOf("zz"), opened)
    }

    @Test fun agentCardReportLines() {
        rule.setContent { AgentCard(Item.AgentCard("c", agent(result = "# Findings\n\n- one\n- two\n- three\n- four")), onOpen = {}) }
        val node = rule.onNodeWithText("Findings\none\ntwo", useUnmergedTree = true)
        node.assertExists()
        assertEquals(3, node.textMaxLines())
        assertEquals(HN.inkMuted, node.textColor())
    }

    @Test fun agentCardNestedRows() {
        val opened = mutableListOf<String>()
        val nested = listOf(
            agent(id = "n1", label = "child", depth = 1),
            agent(id = "n2", label = "grandchild", depth = 2),
        )
        rule.setContent { AgentCard(Item.AgentCard("c", agent(), nested), onOpen = { opened += it }) }
        rule.onNodeWithText("child", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("grandchild", useUnmergedTree = true).assertExists()
        assertEquals(2, countText("└"))
        val left1 = rule.onNodeWithText("└", useUnmergedTree = true).let { rule.onAllNodesWithText("└", useUnmergedTree = true) }
        val x0 = left1[0].fetchSemanticsNode().boundsInRoot.left
        val x1 = left1[1].fetchSemanticsNode().boundsInRoot.left
        val density = rule.density
        assertEquals(with(density) { 14.dp.toPx() }, x1 - x0, 0.5f)
        rule.onNode(hasContentDescription("Explore agent. grandchild. Done")).performClick()
        assertEquals(listOf("n2"), opened)
    }

    // ─── Agent row ───────────────────────────────────────────────────

    @Test fun agentRowSentenceAndClick() {
        val opened = mutableListOf<String>()
        rule.setContent { AgentRow(agent(id = "r"), onOpen = { opened += it }) }
        val node = rule.onNode(hasContentDescription("Explore agent. Review the parser. Done"))
        node.assertExists()
        assertEquals("Open agent", node.fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label)
        assertEquals(androidx.compose.ui.semantics.Role.Button, node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        node.performClick()
        assertEquals(listOf("r"), opened)
        assertEquals(0, countText("└"))
    }

    @Test fun agentRowTrails() {
        rule.setContent {
            Column {
                AgentRow(agent(id = "1", label = "runA", state = AgentState.Running, activity = "Grep foo"), onOpen = {})
                AgentRow(agent(id = "2", label = "runB", state = AgentState.Running, activity = null).copy(endedAt = 15_000), onOpen = {})
                AgentRow(agent(id = "3", label = "failC", state = AgentState.Failed), onOpen = {})
                AgentRow(agent(id = "4", label = "stopD", state = AgentState.Stopped), onOpen = {})
                AgentRow(agent(id = "5", label = "doneE"), onOpen = {})
                AgentRow(agent(id = "6", label = "askF", state = AgentState.Running, activity = "Bash", asking = true), onOpen = {})
            }
        }
        assertEquals(HN.inkDim, rule.onNodeWithText("Grep foo", useUnmergedTree = true).textColor())
        rule.onNodeWithText("14s", useUnmergedTree = true).assertExists()
        assertEquals(HN.danger.copy(alpha = 0.85f), rule.onNodeWithText("failed", useUnmergedTree = true).textColor())
        rule.onNodeWithText("stopped", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("4m 0s", useUnmergedTree = true).assertExists()
        assertEquals(HN.amber, rule.onNodeWithText("Bash", useUnmergedTree = true).textColor())
        assertEquals(HN.ink, rule.onNodeWithText("runA", useUnmergedTree = true).textColor())
        assertEquals(HN.inkMuted, rule.onNodeWithText("doneE", useUnmergedTree = true).textColor())
        rule.onNode(hasContentDescription("Explore agent. runA. Working: Grep foo")).assertExists()
        rule.onNode(hasContentDescription("Explore agent. askF. Waiting for your answer")).assertExists()
        rule.onNode(hasContentDescription("Explore agent. failC. Failed.")).assertExists()
        rule.onNode(hasContentDescription("Explore agent. stopD. Stopped before it finished.")).assertExists()
    }

    @Test fun agentRowPhaseLabels() {
        rule.setContent {
            Column {
                AgentRow(agent(id = "1", label = "survey: parser "), onOpen = {}, phase = "survey")
                AgentRow(agent(id = "2", label = "two words: x"), onOpen = {}, phase = "survey")
                AgentRow(agent(id = "3", label = "fix:   "), onOpen = {}, phase = "fix")
                AgentRow(agent(id = "4", label = "keep:this"), onOpen = {})
                AgentRow(agent(id = "5", label = ":lead"), onOpen = {}, phase = "p")
            }
        }
        rule.onNodeWithText("parser", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("two words: x", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("fix:   ", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("keep:this", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(":lead", useUnmergedTree = true).assertExists()
    }

    @Test fun agentRowMarkByIndentOrDepth() {
        rule.setContent {
            Column {
                AgentRow(agent(id = "1", label = "a"), onOpen = {}, indent = 14)
                AgentRow(agent(id = "2", label = "b", depth = 1), onOpen = {})
                AgentRow(agent(id = "3", label = "c"), onOpen = {})
            }
        }
        assertEquals(2, countText("└"))
    }

    // ─── Workflow card ───────────────────────────────────────────────

    private fun wf(
        state: AgentState = AgentState.Done,
        phases: List<PhaseView>,
        running: Int = 0,
        loose: List<AgentView> = emptyList(),
        tokens: Long? = 171_900,
    ) = WorkflowView(
        "w", "parser-survey", "Survey the parser, then fix it", state, startedAt = 0, endedAt = 240_000, tokens = tokens,
        agentCount = phases.sumOf { it.agents.size } + loose.size, running = running, phases = phases, loose = loose,
    )

    @Test fun workflowDoneOnePhase() {
        val phases = listOf(
            PhaseView("survey", null, listOf(agent(id = "p", label = "survey:parser")), done = 1, state = PhaseState.Done),
            PhaseView("implement", null, emptyList(), done = 0, state = PhaseState.Waiting),
        )
        rule.setContent { WorkflowCard(Item.WorkflowCard("k", wf(phases = phases, tokens = null)), onOpen = {}) }
        rule.onNode(hasContentDescription("1 agent, Ran for 4m 0s"), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("WORKFLOW", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("parser-survey", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Survey the parser, then fix it", useUnmergedTree = true).assertExists()
        assertEquals(HN.accent, rule.onNodeWithText("SURVEY 1/1", useUnmergedTree = true).textColor())
        assertEquals(HN.inkGhost, rule.onNodeWithText("IMPLEMENT", useUnmergedTree = true).textColor())
        // Not grouped: no heading, the agent is shown, its label shortened.
        assertEquals(0, countText("SURVEY"))
        rule.onNodeWithText("parser", useUnmergedTree = true).assertExists()
        assertEquals(0, rule.onAllNodes(hasClickLabel("show all")).fetchSemanticsNodes().size)
    }

    @Test fun workflowTrailWithTokens() {
        val phases = listOf(PhaseView("a", null, listOf(agent(id = "1"), agent(id = "2")), done = 2, state = PhaseState.Done))
        rule.setContent { WorkflowCard(Item.WorkflowCard("k", wf(phases = phases)), onOpen = {}) }
        rule.onNode(hasContentDescription("2 agents, 171k tokens, Ran for 4m 0s"), useUnmergedTree = true).assertExists()
    }

    @Test fun workflowRunningTrail() {
        val phases = listOf(
            PhaseView("a", null, listOf(agent(id = "1", state = AgentState.Running), agent(id = "2"), agent(id = "3")), done = 2, state = PhaseState.Live),
        )
        rule.setContent { WorkflowCard(Item.WorkflowCard("k", wf(state = AgentState.Running, phases = phases, running = 1)), onOpen = {}) }
        rule.onNode(hasContentDescription("1 of 3 running, Ran for 4m 0s"), useUnmergedTree = true).assertExists()
        assertEquals(HN.ink, rule.onNodeWithText("A 2/3", useUnmergedTree = true).textColor())
    }

    @Test fun workflowGroupedFolding() {
        val opened = mutableListOf<String>()
        val phases = listOf(
            PhaseView("survey", null, listOf(agent(id = "s1", label = "survey:alpha"), agent(id = "s2", label = "survey:beta")), done = 2, state = PhaseState.Done),
            PhaseView("fix", null, listOf(agent(id = "f1", label = "fix:gamma", state = AgentState.Running)), done = 0, state = PhaseState.Live),
        )
        rule.setContent {
            WorkflowCard(Item.WorkflowCard("k", wf(state = AgentState.Running, phases = phases, running = 1, loose = listOf(agent(id = "l1", label = "stray")))), onOpen = { opened += it })
        }
        // Headings.
        rule.onNodeWithText("SURVEY", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("FIX", useUnmergedTree = true).assertExists()
        // The done phase is folded: chip, no rows.
        rule.onNodeWithText("+2 done", useUnmergedTree = true).assertExists()
        assertEquals(0, countText("alpha"))
        rule.onNodeWithText("gamma", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("stray", useUnmergedTree = true).assertExists()
        // Only the done heading is a tap.
        assertEquals(0, rule.onAllNodes(hasClickLabel("collapse")).fetchSemanticsNodes().size)
        rule.onNode(hasClickLabel("show all") and hasButtonRole()).performClick()
        rule.onNodeWithText("alpha", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("beta", useUnmergedTree = true).assertExists()
        assertEquals(0, countText("+2 done"))
        rule.onNode(hasClickLabel("collapse")).performClick()
        assertEquals(0, countText("alpha"))
        rule.onNode(hasClickLabel("show all")).assertExists()
        rule.onNode(hasContentDescription("Explore agent. stray. Done")).performClick()
        assertEquals(listOf("l1"), opened)
    }

    @Test fun workflowAskingAndFailedColours() {
        val phases = listOf(PhaseView("p", null, listOf(agent(id = "x", state = AgentState.Running, asking = true)), done = 0, state = PhaseState.Failed))
        rule.setContent { WorkflowCard(Item.WorkflowCard("k", wf(state = AgentState.Failed, phases = phases)), onOpen = {}) }
        rule.waitForIdle()
        assertEquals(HN.danger, rule.onNodeWithText("P 0/1", useUnmergedTree = true).textColor())
    }
}

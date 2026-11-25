package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.SlashCommand
import com.prudnikweb.hypernova.ui.session.CommandSuggestions
import com.prudnikweb.hypernova.ui.session.CommandsState
import com.prudnikweb.hypernova.ui.session.SessionScreen
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Skills from MCP servers in the box's "/" list (ui/session/Commands.kt): grouped under their server's name, at the
 * owner's small text, and a tap puts `/server:skill` in the box as Claude Code expects it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h900dp")
class SlashMcpSkillsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private val list = listOf(
        SlashCommand("review", "Review the branch", "", emptyList(), builtin = false),
        SlashCommand("issue_tracker:triage", "Sorts the open issues by how urgent they are", "", emptyList(), builtin = false, connector = "issue tracker"),
        SlashCommand("issue_tracker:file-bug", "Files a bug from what you describe", "[summary]", emptyList(), builtin = false, connector = "issue tracker"),
        SlashCommand("docs_v2:search", "Searches the team's design documents", "<words>", emptyList(), builtin = false, connector = "docs.v2"),
        SlashCommand("issue tracker:digest (MCP)", "A summary of this week's issues", "", emptyList(), builtin = false),
        SlashCommand("compact", "Fold the conversation into a summary", "", emptyList(), builtin = true),
    )

    /** What the picture shows: one of the owner's, and two servers' skills (no prompt or Claude Code's, to fit 300 dp). */
    private val shown = list.filter { it.connector != null || it.name == "review" }

    private fun heading(server: String) = context.getString(R.string.commands_connector, server)

    @Test fun theListGroupsAServersSkillsUnderItsNameAtSmallText() {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                    Box(Modifier.padding(12.dp)) { CommandSuggestions(CommandsState(shown, null), "", onPick = {}) }
                }
            }
        }
        rule.waitForIdle()
        // The owner's own, then each server's skills under its heading (servers by name).
        val order = listOf(str(R.string.commands_yours), "/review", heading("docs.v2"), "/docs_v2:search", heading("issue tracker"), "/issue_tracker:file-bug", "/issue_tracker:triage")
        for (words in order) rule.onNodeWithText(words).assertExists()
        val tops = order.map { rule.topOf(it) }
        assertEquals(tops.sorted(), tops)
        rule.snap("slash_mcp_skills_small")
    }

    @Test fun pickingAServersSkillPutsItsFullNameInTheBox() {
        val hub = FakeHub().apply { slashCommands = list }
        rule.setContent { Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }, gitOf = { Result.failure(Exception("no git here")) }) } }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("/tri")
        rule.waitForIdle()
        rule.onNodeWithText("/issue_tracker:triage").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("/issue_tracker:triage", substring = true)).assertExists()
    }
}

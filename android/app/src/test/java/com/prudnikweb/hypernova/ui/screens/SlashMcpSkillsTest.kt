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
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.ui.session.ShortcutSuggestions
import com.prudnikweb.hypernova.ui.session.ShortcutsState
import com.prudnikweb.hypernova.ui.session.ChatScreen
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Skills and prompts from MCP servers in the box's "/" list (ui/session/Shortcuts.kt): grouped under their server's
 * name, a prompt by its own name, at the owner's small text; a tap puts `/server:skill`, or a prompt's full name
 * (`/mcp__server__prompt`), in the box as Claude Code expects it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h900dp")
class SlashMcpSkillsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private val list = listOf(
        Shortcut("review", "Review the branch", "", emptyList(), stock = false),
        Shortcut("issue_tracker:triage", "Sorts the open issues by how urgent they are", "", emptyList(), stock = false, connector = "issue tracker"),
        Shortcut("issue_tracker:file-bug", "Files a bug from what you describe", "[summary]", emptyList(), stock = false, connector = "issue tracker"),
        Shortcut("docs_v2:search", "Searches the team's design documents", "<words>", emptyList(), stock = false, connector = "docs.v2"),
        Shortcut("mcp__issue_tracker__digest", "A summary of this week's issues", "", emptyList(), stock = false, connector = "issue tracker", connectorPrompt = "digest"),
        Shortcut("compact", "Fold the conversation into a summary", "", emptyList(), stock = true),
    )

    /** What the picture shows: one of the owner's, and two servers' skills and a prompt (not all, to fit 300 dp). */
    private val shown = list.filter { it.name in setOf("review", "docs_v2:search", "issue_tracker:triage", "mcp__issue_tracker__digest") }

    private fun heading(server: String) = context.getString(R.string.commands_connector, server)

    @Test fun theListGroupsAServersSkillsUnderItsNameAtSmallText() {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                    Box(Modifier.padding(12.dp)) { ShortcutSuggestions(ShortcutsState(shown, null), "", onPick = {}) }
                }
            }
        }
        rule.waitForIdle()
        // The owner's own, then each server's skills and prompts under its heading (servers by name, then by full
        // name); a prompt reads as its own name.
        val order = listOf(str(R.string.shortcuts_yours), "/review", heading("docs.v2"), "/docs_v2:search", heading("issue tracker"), "/issue_tracker:triage", "digest")
        for (words in order) rule.onNodeWithText(words).assertExists()
        val tops = order.map { rule.topOf(it) }
        assertEquals(tops.sorted(), tops)
        rule.snap("slash_mcp_skills_small")
    }

    @Test fun pickingAServersSkillPutsItsFullNameInTheBox() {
        val hub = DemoStation().apply { slashCommands = list }
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }, gitOf = { Result.failure(Exception("no git here")) }) } }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("/tri")
        rule.waitForIdle()
        rule.onNodeWithText("/issue_tracker:triage").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("/issue_tracker:triage", substring = true)).assertExists()
    }

    @Test fun pickingAServersPromptPutsItsFullNameInTheBox() {
        val hub = DemoStation().apply { slashCommands = list }
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }, gitOf = { Result.failure(Exception("no git here")) }) } }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("/dig")
        rule.waitForIdle()
        rule.onNodeWithText("digest").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("/mcp__issue_tracker__digest", substring = true)).assertExists()
    }
}

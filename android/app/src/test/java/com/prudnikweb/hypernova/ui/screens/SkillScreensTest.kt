package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.ui.settings.SkillsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val SKILLS = """{"engine":"claude","directory":"home","conditions":["enabled","name-only","user-invocable-only","inactive"],"directories":[{"ref":"home","handle":"~"},{"ref":"f1","handle":"parser"}],
 "abilities":[{"handle":"mine","about":"One of mine.","comesFrom":"user","condition":"enabled","units":5},{"handle":"own","about":"Of this folder.","comesFrom":"project","condition":"inactive","units":8},{"handle":"hello:greet","shownName":"greet","about":"Says hello.","comesFrom":"plugin","condition":"enabled","units":4,"lockedBy":"plugin"}]}"""
private const val CODEX_SKILLS = """{"engine":"codex","directory":"home","conditions":["enabled","inactive"],"directories":[{"ref":"home","handle":"~"}],"abilities":[{"handle":"imagegen","shownName":"Image Gen","about":"Makes images.","comesFrom":"built-in","condition":"enabled"}]}"""

/** Agents & providers › an agent's settings › Skills (ui/settings/SkillScreens.kt). */
@RunWith(RobolectricTestRunner::class)
class SkillScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = ExtHub()

    @Before fun setUp() = resetPrefs()

    private fun open(agent: String = "claude") {
        rule.setContent { Harness(spy) { SkillsScreen(hub, agent, onBack = {}) } }
        rule.waitForIdle()
    }
    private fun seen(text: String) = rule.onNodeWithText(text, substring = true).performScrollTo().assertExists()
    private fun tap(text: String) { rule.onNodeWithText(text).performScrollTo().performClick(); rule.waitForIdle() }
    private fun sent() = hub.calls.last { it.first == "POST" }.third!!

    @Config(qualifiers = "+h1800dp")
    @Test fun eachSkillSaysWhereItsFromItsDescriptionAndHowItsListed() {
        hub.on("GET /api/engines/abilities", SKILLS)
        open()
        seen("mine")
        seen("One of mine.")
        seen("Of this folder.")
        seen("greet")
        seen(str(R.string.sk_off))
        rule.onRoot().snap("skills_list")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aSkillOpensToItsFourStatesEachSaidAndPickingOneSendsIt() {
        hub.on("GET /api/engines/abilities", SKILLS)
        hub.on("POST /api/engines/abilities", """{"success":true}""")
        open()
        tap("mine")
        rule.onNodeWithText(str(R.string.sk_name_only_body)).assertExists()
        rule.onNodeWithText(str(R.string.sk_user_only_body)).assertExists()
        rule.onNodeWithText(str(R.string.sk_off_body)).assertExists()
        rule.onNodeWithText(str(R.string.sk_tokens, 5)).assertExists()
        rule.onAllNodes(isRoot()).onLast().snap("skill_sheet")
        rule.onNodeWithText(str(R.string.sk_user_only)).performClick()
        rule.waitForIdle()
        val b = sent()
        assertEquals("mine", b.getString("handle"))
        assertEquals("user-invocable-only", b.getString("condition"))
        assertEquals("home", b.getString("directory"))
        assertEquals(0, spy.confirms.size)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aLockedSkillSaysWhoHoldsItAndHasNoStates() {
        hub.on("GET /api/engines/abilities", SKILLS)
        open()
        tap("greet")
        rule.onNodeWithText(str(R.string.sk_lock_plugin)).assertExists()
        rule.onNodeWithText(str(R.string.sk_off_body)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aRefusalIsSaidAndAChosenFolderIsAsked() {
        hub.on("GET /api/engines/abilities", SKILLS)
        hub.fails("POST /api/engines/abilities", AgentSettingRefused("cli_failed", "Claude Code didn't change that skill."))
        open()
        tap("mine")
        rule.onNodeWithText(str(R.string.sk_off_body)).performClick()
        rule.waitForIdle()
        seen("Claude Code didn't change that skill.")
        tap(str(R.string.mcp_folder))
        rule.onNodeWithText("parser").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.any { it.second.contains("/abilities") && it.second.contains("directory=f1") })
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexHasOnAndOffAndNoFolder() {
        hub.on("GET /api/engines/abilities", CODEX_SKILLS)
        hub.on("POST /api/engines/abilities", """{"success":true}""")
        open("codex")
        rule.onNodeWithText(str(R.string.mcp_folder)).assertDoesNotExist()
        seen("Image Gen")
        tap("Image Gen")
        rule.onNodeWithText(str(R.string.sk_name_only)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.sk_off)).performClick()
        rule.waitForIdle()
        assertEquals("inactive", sent().getString("condition"))
        assertFalse(sent().has("directory"))
    }
}

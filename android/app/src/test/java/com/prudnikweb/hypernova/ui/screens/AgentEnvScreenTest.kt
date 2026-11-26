package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.ui.settings.AgentEnvScreen
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val ENV = """{"engine":"claude","directory":"home","directories":[{"ref":"home","handle":"~"},{"ref":"f1","handle":"parser"}],"notShown":1,"undo":null,
 "documents":[{"reach":"user","place":"~/.claude/settings.json","condition":"fine","digest":"h-user"},{"reach":"local","place":"~/.claude/settings.local.json","condition":"absent","digest":null},{"reach":"project","place":"parser/.claude/settings.json","condition":"points_elsewhere","digest":null}],
 "vars":[{"handle":"DISABLE_TELEMETRY","reach":"user","isHidden":false,"setTo":"1","isToggle":true,"effective":true,"guarded":false,"blockedName":false},
 {"handle":"BASH_MAX_OUTPUT_LENGTH","reach":"user","isHidden":false,"setTo":"30000","effective":false,"overriddenBy":"local","guarded":false,"blockedName":false},
 {"handle":"BASH_MAX_OUTPUT_LENGTH","reach":"local","isHidden":false,"setTo":"40000","effective":true,"guarded":false,"blockedName":false},
 {"handle":"API_TOKEN","reach":"user","isHidden":true,"effective":true,"guarded":false,"blockedName":false},
 {"handle":"PATH","reach":"user","isHidden":false,"setTo":"/opt/bin","effective":true,"guarded":true,"blockedName":false},
 {"handle":"IS_SANDBOX","reach":"user","isHidden":false,"setTo":"1","isToggle":true,"effective":true,"guarded":false,"blockedName":true}]}"""

/** Agents & providers › an agent's settings › Environment variables (ui/settings/EnvScreens.kt). */
@RunWith(RobolectricTestRunner::class)
class AgentEnvScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = ExtHub()

    @Before fun setUp() = resetPrefs()

    private fun open(agent: String = "claude") {
        rule.setContent { Harness(spy) { AgentEnvScreen(hub, agent, onBack = {}) } }
        rule.waitForIdle()
    }
    private fun seen(text: String) = rule.onNodeWithText(text, substring = true).performScrollTo().assertExists()
    private fun field(label: String) = rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(label)))
    private fun posts(path: String) = hub.calls.filter { it.first == "POST" && it.second == path }.map { it.third!! }
    private fun ok() = Result.success(JSONObject("""{"success":true}"""))

    @Config(qualifiers = "+h1800dp")
    @Test fun eachRowSaysItsNameValueAndWhereItsFromAndASecretIsNeverShown() {
        hub.on("GET /api/engines/env-vars", ENV)
        open()
        seen(str(R.string.env_when_claude))
        seen("DISABLE_TELEMETRY")
        seen("30000")
        seen(str(R.string.env_overridden, str(R.string.mcp_scope_local)))
        seen("40000")
        seen(str(R.string.env_hidden_value))
        seen(str(R.string.env_guarded))
        seen(str(R.string.env_refused))
        seen(str(R.string.env_file_trouble, "parser/.claude/settings.json"))
        rule.onRoot().snap("agent_env")
    }

    /** The server's own environment sets it (overriddenBy "process_env", the wire rename's batch wire-last). */
    @Test fun aValueTheServersOwnEnvironmentSetsSaysSo() {
        hub.on("GET /api/engines/env-vars", ENV.replace("\"overriddenBy\":\"local\"", "\"overriddenBy\":\"process_env\""))
        open()
        seen(str(R.string.env_overridden, str(R.string.env_scope_system)))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun theSwitchFlipsWithoutSayingAValueAndSendsTheFilesHash() {
        hub.on("GET /api/engines/env-vars", ENV)
        hub.on("POST /api/engines/env-vars", """{"success":true}""")
        open()
        rule.onNode(hasContentDescription(str(R.string.env_switch, "DISABLE_TELEMETRY"))).performScrollTo().performClick()
        rule.waitForIdle()
        val b = posts("/api/engines/env-vars").single()
        assertTrue(b.getBoolean("flip"))
        assertFalse(b.has("setTo"))
        assertEquals("h-user", b.getString("expected"))
        assertEquals("user", b.getString("reach"))
        assertEquals(0, spy.confirms.size)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aRefusedOneHasNoSwitchAndNoEditOnlyDelete() {
        hub.on("GET /api/engines/env-vars", ENV)
        hub.on("POST /api/engines/env-vars/drop", """{"success":true}""")
        open()
        rule.onNode(hasContentDescription(str(R.string.env_switch, "IS_SANDBOX"))).assertDoesNotExist()
        rule.onNodeWithText("IS_SANDBOX").performScrollTo().performClick()
        rule.waitForIdle()
        field(str(R.string.env_new_value)).assertDoesNotExist()
        rule.onNode(hasContentDescription(str(R.string.env_delete, "IS_SANDBOX"))).performScrollTo().performClick()
        rule.waitForIdle()
        spy.confirms.single().onConfirm()
        rule.waitForIdle()
        assertEquals("IS_SANDBOX", posts("/api/engines/env-vars/drop").single().getString("handle"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun tappingAValueEditsItAndAMaskedOneStartsEmptyAndHidesWhatsTyped() {
        hub.on("GET /api/engines/env-vars", ENV)
        hub.on("POST /api/engines/env-vars", """{"success":true}""")
        open()
        rule.onNodeWithText("API_TOKEN").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.env_new_value_body)).assertExists()
        rule.onNodeWithText(str(R.string.env_save)).performClick()
        rule.waitForIdle()
        assertTrue("an empty secret isn't sent", posts("/api/engines/env-vars").isEmpty())
        field(str(R.string.env_new_value)).performTextInput("the-new-secret")
        rule.onNodeWithText(str(R.string.env_save)).performClick()
        rule.waitForIdle()
        assertEquals("the-new-secret", posts("/api/engines/env-vars").single().getString("setTo"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun addingWithNoValueMeansOnAndGoesToTheChosenScope() {
        hub.on("GET /api/engines/env-vars", ENV)
        hub.on("POST /api/engines/env-vars", """{"success":true}""")
        open()
        seen(str(R.string.env_add_hint))
        field(str(R.string.env_add_name)).performScrollTo().performTextInput("MY_FLAG")
        rule.onNodeWithText(str(R.string.env_add)).performScrollTo().performClick()
        rule.waitForIdle()
        val b = posts("/api/engines/env-vars").single()
        assertEquals("MY_FLAG", b.getString("handle"))
        assertEquals("1", b.getString("setTo"))
        assertEquals("user", b.getString("reach"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun whenTheServerWantsTheCheckItsWordsGoOnTheConfirmThenItSaysSo() {
        hub.on("GET /api/engines/env-vars", ENV)
        hub.handler = { m, path, body ->
            if (m == "POST" && path == "/api/engines/env-vars") {
                if (body!!.optBoolean("confirmRun")) ok() else Result.failure(AgentSettingRefused("confirm_run", "LD_PRELOAD: (not set) → /tmp/x.so changes what runs or where data goes."))
            } else null
        }
        open()
        field(str(R.string.env_add_name)).performScrollTo().performTextInput("LD_PRELOAD")
        field(str(R.string.env_add_value)).performScrollTo().performTextInput("/tmp/x.so")
        rule.onNodeWithText(str(R.string.env_add)).performScrollTo().performClick()
        rule.waitForIdle()
        val ask = spy.confirms.single()
        assertTrue(ask.body, ask.body.contains("LD_PRELOAD: (not set) → /tmp/x.so"))
        assertTrue(ask.danger)
        assertEquals(1, posts("/api/engines/env-vars").size)
        assertFalse(posts("/api/engines/env-vars").single().optBoolean("confirmRun"))
        ask.onConfirm()
        rule.waitForIdle()
        assertTrue(posts("/api/engines/env-vars").last().getBoolean("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aConfirmNotPressedChangesNothing() {
        hub.on("GET /api/engines/env-vars", ENV)
        hub.handler = { m, path, _ -> if (m == "POST" && path == "/api/engines/env-vars/drop") Result.failure(AgentSettingRefused("confirm_run", "Taking PATH away changes what runs.")) else null }
        open()
        rule.onNode(hasContentDescription(str(R.string.env_delete, "PATH"))).performScrollTo().performClick()
        rule.waitForIdle()
        spy.confirms[0].onConfirm()
        rule.waitForIdle()
        // The server's confirm is up, and nobody pressed it: only the first try went, without the flag.
        assertEquals(2, spy.confirms.size)
        assertFalse(posts("/api/engines/env-vars/drop").single().optBoolean("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aRefusalIsSaidAndTheListIsReadAgain() {
        hub.on("GET /api/engines/env-vars", ENV)
        hub.fails("POST /api/engines/env-vars", AgentSettingRefused("file_changed", "That file changed on the server since this was read."))
        open()
        val reads = hub.calls.count { it.first == "GET" }
        rule.onNode(hasContentDescription(str(R.string.env_switch, "DISABLE_TELEMETRY"))).performScrollTo().performClick()
        rule.waitForIdle()
        seen("That file changed on the server")
        assertTrue(hub.calls.count { it.first == "GET" } > reads)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun undoSaysWhatItWouldDoAndAsksWhereItMust() {
        hub.on("GET /api/engines/env-vars", ENV.replace("\"undo\":null", "\"undo\":{\"handle\":\"PATH\",\"reach\":\"user\",\"directory\":null,\"needsCheck\":true,\"edit\":\"PATH: /opt/bin → (not set)\"}"))
        hub.handler = { m, path, body -> if (m == "POST" && path == "/api/engines/env-vars/revert") { if (body!!.optBoolean("confirmRun")) ok() else Result.failure(AgentSettingRefused("confirm_run", "Putting this back changes what runs.")) } else null }
        open()
        seen("PATH: /opt/bin → (not set)")
        rule.onNodeWithText("PATH: /opt/bin → (not set)").performClick()
        rule.waitForIdle()
        spy.confirms.single().onConfirm()
        rule.waitForIdle()
        assertTrue(posts("/api/engines/env-vars/revert").last().getBoolean("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aFolderIsAskedForAndCodexHasNoFolderOrScopes() {
        hub.on("GET /api/engines/env-vars", ENV)
        open()
        rule.onNodeWithText(str(R.string.mcp_folder)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("parser").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.any { it.second.contains("directory=f1") })
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexSaysWhatItsTableReachesAndHasNoFolderOrScopes() {
        hub.on("GET /api/engines/env-vars", """{"engine":"codex","directory":"home","directories":[{"ref":"home","handle":"~"}],"notShown":0,"undo":null,"documents":[{"reach":"user","place":"~/.codex/config.toml","condition":"fine","digest":"sha256:a"}],"vars":[{"handle":"HN_FLAG","reach":"user","isHidden":false,"setTo":"true","isToggle":true,"effective":true,"guarded":false,"blockedName":false}]}""")
        hub.on("POST /api/engines/env-vars", """{"success":true}""")
        open("codex")
        seen(str(R.string.env_when_codex))
        rule.onNodeWithText(str(R.string.mcp_folder)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.mcp_scope_user)).assertDoesNotExist()
        rule.onNode(hasContentDescription(str(R.string.env_switch, "HN_FLAG"))).performClick()
        rule.waitForIdle()
        assertEquals("sha256:a", posts("/api/engines/env-vars").single().getString("expected"))
    }
}

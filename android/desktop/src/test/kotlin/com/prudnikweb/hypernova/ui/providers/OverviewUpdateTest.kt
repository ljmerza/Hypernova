package com.prudnikweb.hypernova.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.providers.AgentUpdate
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.data.providers.CodexSignIn
import com.prudnikweb.hypernova.data.providers.OverviewFacts
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** Change 4: a newer version of an agent, in that agent's block. */
class OverviewUpdateTest {
    @get:Rule
    val rule = createComposeRule()

    private val paper = Color.White
    private val cantWords = "This one can't be updated from here. Agent settings says why."

    private fun show(f: OverviewFacts, width: Dp = 400.dp, rec: OverviewRecorder = OverviewRecorder()): OverviewRecorder {
        rule.setContent {
            Box(Modifier.background(paper)) {
                AgentsAndBackendsPage(f, TestLook, rec.host(), 1_000_000L, Modifier.requiredWidth(width).then(Tall))
            }
        }
        rule.waitForIdle()
        return rec
    }

    private fun canUpdate(latest: String = "2.2.0") = AgentUpdate(latest, canUpdate = true, command = null, updating = false)
    private fun updating(latest: String = "2.2.0") = AgentUpdate(latest, canUpdate = true, command = "x", updating = true)
    private fun byCommand(command: String, latest: String = "2.2.0") = AgentUpdate(latest, canUpdate = false, command = command, updating = false)
    private fun cant(latest: String = "2.2.0", command: String? = null) = AgentUpdate(latest, canUpdate = false, command = command, updating = false)

    private fun buttons(text: String) = rule.onAllNodes(
        hasText(text) and hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button),
    )

    private fun node(text: String, nth: Int = 0): SemanticsNode =
        rule.allNodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }
            .getOrNull(nth) ?: fail("No \"$text\" #$nth among ${rule.texts()}")

    private fun indexOf(text: String, from: Int = 0): Int {
        val all = rule.texts()
        val i = (from until all.size).firstOrNull { all[it] == text }
        return i ?: fail("No \"$text\" after $from in $all")
    }

    private fun noUpdateWords() {
        val all = rule.texts()
        assertFalse(all.any { it.startsWith("Version ") && it.endsWith(" is available.") }, "update part shown: $all")
        assertFalse(all.any { it.startsWith("Updating to ") }, "updating shown: $all")
        assertFalse(all.any { it.startsWith("Update to ") }, "update button shown: $all")
        assertFalse(cantWords in all)
    }

    // ---- Nothing when nothing newer is known ----

    @Test
    fun noUpdatePartWhenNullForEitherAgent() {
        val rec = show(facts(claude = claude(background = true), codex = codexFacts()))
        noUpdateWords()
        assertFalse("To update" in rule.texts())
        assertTrue(rec.updates.isEmpty())
    }

    // ---- Claude Code: the four cases ----

    @Test
    fun claudeCanUpdate() {
        val rec = show(facts(claude = claude(update = canUpdate()), codex = null))
        assertEquals("accent", rule.colourOf("Version 2.2.0 is available."))
        assertEquals("accent", rule.colourOf("Update to 2.2.0"))
        val button = buttons("Update to 2.2.0").fetchSemanticsNodes()
        assertEquals(1, button.size)
        assertTrue(button.single().boundsInRoot.height >= with(rule.density) { 48.dp.toPx() } - 1)
        assertFalse("Updating to 2.2.0…" in rule.texts())
        assertFalse(cantWords in rule.texts())
        assertTrue(rec.updates.isEmpty(), "nothing called before a tap")
        buttons("Update to 2.2.0")[0].tap()
        rule.waitForIdle()
        assertEquals(listOf(AgentId.Claude), rec.updates)
        buttons("Update to 2.2.0")[0].tap()
        rule.waitForIdle()
        assertEquals(listOf(AgentId.Claude, AgentId.Claude), rec.updates, "once per tap")
        assertTrue(rec.settings.isEmpty() && rec.said.isEmpty() && rec.copied.isEmpty(), "the page does nothing else")
        rule.assertPlainText()
    }

    @Test
    fun claudeUpdating() {
        val rec = show(facts(claude = claude(update = updating()), codex = null))
        assertEquals("accent", rule.colourOf("Version 2.2.0 is available."))
        assertEquals("muted", rule.colourOf("Updating to 2.2.0…"))
        assertEquals(0, buttons("Update to 2.2.0").fetchSemanticsNodes().size, "no button while updating")
        assertFalse("Update to 2.2.0" in rule.texts())
        assertFalse("To update" in rule.texts())
        assertTrue(rec.updates.isEmpty())
    }

    @Test
    fun claudeByCommand() {
        val rec = show(facts(claude = claude(update = byCommand("npm i -g @anthropic-ai/claude-code")), codex = null))
        assertEquals("accent", rule.colourOf("Version 2.2.0 is available."))
        assertEquals("muted", rule.colourOf("To update"))
        assertEquals("ink", rule.colourOf("npm i -g @anthropic-ai/claude-code"))
        assertFalse("Update to 2.2.0" in rule.texts())
        assertFalse(cantWords in rule.texts())
        buttons("Copy")[0].tap()
        rule.waitForIdle()
        assertEquals(listOf("npm i -g @anthropic-ai/claude-code"), rec.copied)
        assertEquals(listOf("Copied."), rec.said)
        assertTrue(rec.updates.isEmpty())
    }

    @Test
    fun claudeCantUpdateHere() {
        val rec = show(facts(claude = claude(update = cant(command = null)), codex = null))
        assertEquals("accent", rule.colourOf("Version 2.2.0 is available."))
        assertEquals("muted", rule.colourOf(cantWords))
        assertFalse("To update" in rule.texts())
        assertFalse("Update to 2.2.0" in rule.texts())
        assertTrue(rec.updates.isEmpty())
    }

    @Test
    fun claudeCantUpdateHereWithBlankCommand() {
        show(facts(claude = claude(update = cant(command = "  ")), codex = null))
        assertEquals("muted", rule.colourOf(cantWords))
        assertFalse("To update" in rule.texts())
    }

    @Test
    fun claudeUpdatingWinsOverCommand() {
        show(facts(claude = claude(update = AgentUpdate("2.2.0", canUpdate = false, command = "do it", updating = true)), codex = null))
        assertTrue("Updating to 2.2.0…" in rule.texts())
        assertFalse("To update" in rule.texts())
        assertFalse(cantWords in rule.texts())
    }

    @Test
    fun claudeCanUpdateWinsOverCommand() {
        show(facts(claude = claude(update = AgentUpdate("2.2.0", canUpdate = true, command = "do it", updating = false)), codex = null))
        assertEquals(1, buttons("Update to 2.2.0").fetchSemanticsNodes().size)
        assertFalse("To update" in rule.texts())
    }

    @Test
    fun claudeNotInstalledShowsNoUpdate() {
        val rec = show(facts(claude = claude(installed = false, update = canUpdate()), codex = null))
        noUpdateWords()
        assertTrue(rec.updates.isEmpty())
    }

    // ---- Codex: the four cases ----

    @Test
    fun codexCanUpdate() {
        val rec = show(facts(claude = claude(), codex = codexFacts(update = canUpdate("0.200.0"))))
        assertEquals("accent", rule.colourOf("Version 0.200.0 is available."))
        assertEquals("accent", rule.colourOf("Update to 0.200.0"))
        assertEquals(1, buttons("Update to 0.200.0").fetchSemanticsNodes().size)
        buttons("Update to 0.200.0")[0].tap()
        rule.waitForIdle()
        assertEquals(listOf(AgentId.Codex), rec.updates)
        buttons("Update to 0.200.0")[0].tap()
        buttons("Update to 0.200.0")[0].tap()
        rule.waitForIdle()
        assertEquals(List(3) { AgentId.Codex }, rec.updates, "once per tap")
        assertTrue(rec.settings.isEmpty() && rec.said.isEmpty())
        rule.assertPlainText()
    }

    @Test
    fun codexUpdating() {
        val rec = show(facts(codex = codexFacts(update = updating("0.200.0"))))
        assertEquals("accent", rule.colourOf("Version 0.200.0 is available."))
        assertEquals("muted", rule.colourOf("Updating to 0.200.0…"))
        assertEquals(0, buttons("Update to 0.200.0").fetchSemanticsNodes().size)
        assertTrue(rec.updates.isEmpty())
    }

    @Test
    fun codexByCommand() {
        val rec = show(facts(codex = codexFacts(update = byCommand("brew upgrade codex", "0.200.0"))))
        assertEquals("accent", rule.colourOf("Version 0.200.0 is available."))
        assertEquals("muted", rule.colourOf("To update"))
        assertEquals("ink", rule.colourOf("brew upgrade codex"))
        buttons("Copy")[0].tap()
        rule.waitForIdle()
        assertEquals(listOf("brew upgrade codex"), rec.copied)
    }

    @Test
    fun codexCantUpdateHere() {
        show(facts(codex = codexFacts(update = cant("0.200.0"))))
        assertEquals("accent", rule.colourOf("Version 0.200.0 is available."))
        assertEquals("muted", rule.colourOf(cantWords))
        assertFalse("To update" in rule.texts())
    }

    @Test
    fun codexTooOldShowsNoUpdatePartEvenWithOne() {
        val rec = show(facts(codex = codexFacts(usable = false, version = "0.50.0", oldest = "0.100.0", update = canUpdate("0.200.0"))))
        noUpdateWords()
        assertTrue("This is version 0.50.0. It needs 0.100.0 or newer to work here." in rule.texts())
        assertEquals(1, rule.texts().count { it == "To update" }, "only the too-old command")
        assertTrue("codex update" in rule.texts())
        assertTrue(rec.updates.isEmpty())
    }

    @Test
    fun codexNullShowsNothingNew() {
        show(facts(codex = null))
        noUpdateWords()
    }

    // ---- Where it goes ----

    /** The y of the first row at or below [from] holding the divider colour. */
    private fun firstRuleBelow(from: Int): Int {
        val map = rule.onRoot().captureToImage().toPixelMap()
        return (from until map.height).firstOrNull { y -> (0 until map.width).any { map[it, y] == TestLook.rule } }
            ?: fail("no divider below $from")
    }

    private fun bottomOf(r: Rect) = r.bottom.roundToInt()

    @Test
    fun claudePartSitsAfterTheAccountLineBeforeTheFirstDivider() {
        show(facts(claude = claude(background = true, update = canUpdate()), codex = null))
        // Order in the text: account line, then the part, then the rest of the block unchanged.
        val account = indexOf("Using Claude Max.")
        assertEquals(account + 1, indexOf("Version 2.2.0 is available."), "directly after the account line")
        assertEquals(account + 2, indexOf("Update to 2.2.0"))
        assertEquals(account + 3, indexOf("Account on the web"))
        val accountBox = node("Using Claude Max.").boundsInRoot
        val versionBox = node("Version 2.2.0 is available.").boundsInRoot
        val buttonBox = buttons("Update to 2.2.0").fetchSemanticsNodes().single().boundsInRoot
        val webBox = node("Account on the web").boundsInRoot
        assertTrue(accountBox.bottom <= versionBox.top, "after the account line")
        assertTrue(versionBox.bottom <= buttonBox.top)
        val firstRule = firstRuleBelow(bottomOf(accountBox))
        assertTrue(bottomOf(buttonBox) <= firstRule, "before the first divider: button ends ${buttonBox.bottom}, divider at $firstRule")
        assertTrue(firstRule < webBox.top, "the first divider still sits before Account on the web")
        rule.assertPlainText()
    }

    @Test
    fun claudeAccountLineStaysPutWithoutUpdate() {
        show(facts(claude = claude(background = true), codex = null))
        val account = indexOf("Using Claude Max.")
        assertEquals(account + 1, indexOf("Account on the web"))
    }

    @Test
    fun codexPartSitsAfterTheStatusBeforeAccountOnTheWeb() {
        show(facts(codex = codexFacts(update = byCommand("brew upgrade codex", "0.200.0"))))
        val codexBand = indexOf("Codex")
        val status = indexOf("Using ChatGPT Plus.", codexBand)
        assertEquals(status + 1, indexOf("Version 0.200.0 is available.", codexBand))
        assertEquals(status + 2, indexOf("To update", codexBand))
        assertEquals(status + 3, indexOf("brew upgrade codex", codexBand))
        assertEquals(status + 4, indexOf("Copy", codexBand))
        assertEquals(status + 5, indexOf("Account on the web", codexBand))
        val copyBox = buttons("Copy").fetchSemanticsNodes().single().boundsInRoot
        val webBox = node("Account on the web", 1).boundsInRoot
        val ruleY = firstRuleBelow(bottomOf(copyBox))
        assertTrue(ruleY < webBox.top, "the divider before Account on the web is still there, after the part")
    }

    @Test
    fun codexPartAfterTheProblemOrReachingLine() {
        show(facts(codex = codexFacts(reached = false, update = cant("0.200.0"))))
        val codexBand = indexOf("Codex")
        val reaching = indexOf(BackendWords.codexReaching("studio"), codexBand)
        assertEquals(reaching + 1, indexOf("Version 0.200.0 is available.", codexBand))
        assertEquals(reaching + 2, indexOf(cantWords, codexBand))
        assertEquals(reaching + 3, indexOf("Account on the web", codexBand))
    }

    @Test
    fun codexPartAfterAProblem() {
        show(facts(codex = codexFacts(problem = "Codex stopped answering.", signIn = CodexSignIn(true, true, null), update = updating("0.200.0"))))
        val codexBand = indexOf("Codex")
        val problem = indexOf("Codex stopped answering.", codexBand)
        assertEquals(problem + 1, indexOf("Version 0.200.0 is available.", codexBand))
        assertEquals(problem + 2, indexOf("Updating to 0.200.0…", codexBand))
        assertEquals(problem + 3, indexOf("Account on the web", codexBand))
    }

    @Test
    fun codexPartWhenOff() {
        show(facts(codex = codexFacts(inUse = false, update = canUpdate("0.200.0"))))
        val codexBand = indexOf("Codex")
        val off = indexOf(BackendWords.codexOff, codexBand)
        assertEquals(off + 1, indexOf("Version 0.200.0 is available.", codexBand))
        assertEquals(off + 2, indexOf("Update to 0.200.0", codexBand))
    }

    // ---- Wrapping ----

    @Test
    fun aLongVersionWrapsInANarrowPage() {
        val long = "2.2.0-preview.20261109.build.123456789+abcdef0123456789"
        show(facts(claude = claude(update = canUpdate(long)), codex = codexFacts(update = updating(long))), width = 160.dp)
        listOf(BackendWords.versionAvailable(long), BackendWords.updateTo(long), BackendWords.updatingTo(long)).forEach { words ->
            val n = node(words)
            val layout = n.layout() ?: fail("no layout for $words")
            assertTrue(layout.lineCount > 1, "\"$words\" wraps, had ${layout.lineCount} line(s)")
            assertFalse(layout.hasVisualOverflow, "\"$words\" not cut off")
            assertTrue(n.boundsInRoot.right <= with(rule.density) { 160.dp.toPx() } + 1, "\"$words\" inside the page")
        }
        val button = buttons(BackendWords.updateTo(long)).fetchSemanticsNodes().single()
        assertTrue(button.boundsInRoot.height >= with(rule.density) { 48.dp.toPx() } - 1)
        rule.assertPlainText()
    }
}

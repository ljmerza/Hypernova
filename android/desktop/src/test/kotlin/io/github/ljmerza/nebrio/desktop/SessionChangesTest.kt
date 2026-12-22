package io.github.ljmerza.nebrio.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.changes.ChangesWords
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.SHEET_TAG
import io.github.ljmerza.nebrio.desktop.ui.SidePane
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * What changed in a session's project, beside its chat, through the real screen over [FakeDaemon] on real mutual TLS:
 * where it opens from, where it stands, how wide, how it's laid out, the keys, and which session's it shows.
 */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class SessionChangesTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val mine = "Stream invoice exports"
    private val other = "Fix tax rounding"
    private fun word(key: Str) = DesktopStrings.getString(key)
    private val windowPrefs get() = DesktopRig.platform.storage.prefs("window")

    private fun file(path: String, standing: String, plus: Int, minus: Int) =
        JSONObject().put("location", path).put("standing", standing).put("plusLines", plus).put("minusLines", minus).put("editedHere", true)

    private fun changes(vararg files: JSONObject) = JSONObject().put(
        "gitStatus",
        JSONObject().put("isRepo", true).put("headName", "main").put("reach", "chat").put("documents", JSONArray(files.toList()))
            .put("plusTotal", 54).put("minusTotal", 4).put("uncommitted", files.size),
    )

    private val patches = mapOf(
        "src/invoice.ts" to "@@ -1,3 +1,4 @@\n import { rows } from './rows'\n-const old = 1\n+const fresh = 2\n+const fresher = 3\n export {}\n",
        "src/export.ts" to "@@ -0,0 +1,2 @@\n+export const run = () => 1\n+export const stop = () => 2\n",
        "README.md" to "@@ -1,1 +1,2 @@\n # Invoices\n+Streams them out.\n",
        "src/tax.ts" to "@@ -1,1 +1,2 @@\n const rate = 0.2\n+const floor = Math.floor\n",
        "src/round.ts" to "@@ -1,1 +1,1 @@\n-round(x)\n+Math.round(x)\n",
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = mine) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("llm", "claude-opus") },
                session("s2", state = "resting", title = other) { put("workspaceName", "billing").put("workFolder", "/home/dev/billing").put("llm", "claude-opus") },
            ),
        )
        for (id in listOf("s1", "s2")) {
            d.ok("GET", "/api/chats/$id/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
            d.on("GET", "/api/chats/$id/git-status/patch") { r ->
                val wanted = java.net.URLDecoder.decode(r.query.substringAfter("location="), "UTF-8")
                json(200, JSONObject().put("patch", patches[wanted].orEmpty()))
            }
        }
        d.ok("GET", "/api/chats/s1/git-status", changes(file("src/invoice.ts", "M", 12, 3), file("src/export.ts", "A", 40, 0), file("README.md", "M", 2, 1)))
        d.ok("GET", "/api/chats/s2/git-status", changes(file("src/tax.ts", "M", 1, 0), file("src/round.ts", "M", 1, 1)))
        // The shell is one for the class: the width and the pane a test left are not for the next.
        windowPrefs.edit().remove("sidePaneDp").apply()
        DesktopRig.main {
            shell.side.set(SideWidth.DEFAULT)
            SidePane.close()
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(clipboard: Clipboard? = null) {
        setContent {
            if (clipboard == null) RootScreen(shell, reduced = true)
            else CompositionLocalProvider(LocalClipboard provides clipboard) { RootScreen(shell, reduced = true) }
        }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        waitForIdle()
        choose(mine)
        waitForIdle()
    }

    private fun ComposeUiTest.opens(text: String) = until("$text is on screen") { runCatching { onNodeWithText(text).assertIsDisplayed() }.isSuccess }

    /** The session sheet's Git part, and the line to What changed in it: a click, as a person does. */
    private fun ComposeUiTest.openChangesFromTheSheet(byKey: Boolean = false) {
        val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
        if (byKey) {
            // The window is too narrow for the usage strip: Ctrl+I is the keyboard's way to the sheet.
            onRoot().performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.I); keyUp(Key.CtrlLeft) }
        } else {
            until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
            onNode(hasContentDescription(said, substring = true)).performClick()
        }
        waitForIdle()
        onNodeWithText(word(Str.session_sheet_title)).performClick()
        waitForIdle()
        until("the line to What changed") { onAllNodes(hasText("3 files touched")).fetchSemanticsNodes().isNotEmpty() }
        onNode(hasText("3 files touched")).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.chat() = onNodeWithText(word(Str.request_cue), substring = true)
    private fun ComposeUiTest.chatIsThere(): Boolean {
        waitForIdle()
        return onAllNodes(hasText(word(Str.request_cue), substring = true)).fetchSemanticsNodes().isNotEmpty()
    }
    private fun ComposeUiTest.there(text: String): Boolean {
        waitForIdle()
        return onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }
    private fun ComposeUiTest.handle() = onNodeWithContentDescription("Drag to change the width")
    private fun ComposeUiTest.key(k: Key) {
        onRoot().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.x() = getBoundsInRoot().left.value

    private fun ComposeUiTest.dragHandle(by: Float) {
        handle().performMouseInput {
            val from = center
            moveTo(from)
            press()
            moveTo(Offset(from.x + by, from.y))
            release()
        }
        waitForIdle()
    }

    // 1. Every place that opens it on the phone opens it here.

    @Test fun theSheetsGitLineOpensItAndTheSheetGoesAway() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        assertTrue(there("export.ts") && there("README.md"))
        assertEquals("nothing is said of the phone", null, shell.toast)
        assertFalse("the sheet went when it came", there(word(Str.session_sheet_tab_overview)))
        assertTrue("the chat is still here", chatIsThere())
    }

    // 2. A side pane beside the chat; narrower, it takes the chat's place; never over it.

    @Test fun inAWideWindowTheChangesStandToTheRightOfTheChat() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        assertTrue("the chat ends where the pane begins", chat().getBoundsInRoot().right <= onNodeWithText("invoice.ts").getBoundsInRoot().left)
        assertFalse("the sheet's card isn't over it", there(word(Str.session_sheet_tab_overview)))
    }

    @Test fun inAnOrdinaryWindowTheyTakeTheChatsPlaceWithAWayBack() = runDesktopComposeUiTest(1200, 800) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        assertFalse("no chat under them", chatIsThere())
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        assertFalse(there("invoice.ts"))
        assertTrue("the way back is the chat", chatIsThere())
    }

    @Test fun inANarrowWindowItIsTheSame() = runDesktopComposeUiTest(600, 700) {
        up()
        // One pane: the list is gone from the window once a session is chosen, so the chat is the pane's.
        openChangesFromTheSheet(byKey = true)
        opens("invoice.ts")
        assertFalse(chatIsThere())
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        assertTrue(chatIsThere())
    }

    // 3. The line can be dragged, within limits, and is kept; the sheet and the changes share the pane.

    @Test fun theLineIsDraggedWithinLimitsAndKept() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        val before = handle().x()
        dragHandle(-100f)
        assertTrue("wider by what it was dragged: ${before - handle().x()}", abs((before - handle().x()) - 100f) < 2f)
        val kept = windowPrefs.getInt("sidePaneDp", 0)
        assertTrue("kept on this computer: $kept", kept in 670..690)
        // Too far to the left: the chat keeps its 480.
        dragHandle(-2000f)
        val widest = windowPrefs.getInt("sidePaneDp", 0)
        assertTrue("the chat keeps its room: 1700 - 460 for the list - 480 = 760, not $widest", widest in 758..762)
        // Too far to the right: the pane keeps a width it can be read in.
        dragHandle(2000f)
        assertTrue("narrowest: ${windowPrefs.getInt("sidePaneDp", 0)}", windowPrefs.getInt("sidePaneDp", 0) in 430..450)
    }

    @Test fun theSheetAndTheChangesShareOnePane() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        dragHandle(-60f)
        val at = handle().x()
        // Ctrl+I opens the sheet, which puts the changes away; it stands in the same place.
        onRoot().performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.I); keyUp(Key.CtrlLeft) }
        waitForIdle()
        opens(word(Str.session_sheet_tab_overview))
        assertFalse("the changes went when it came", there("invoice.ts"))
        assertTrue("the same line: ${handle().x()} and $at", abs(handle().x() - at) < 2f)
        onNode(hasText(word(Str.session_sheet_title)) and hasAnyAncestor(hasTestTag(SHEET_TAG))).performClick()
        waitForIdle()
        until("the Git part has loaded") { there("3 files touched") }
        onNode(hasText("3 files touched")).performScrollTo().performClick()
        waitForIdle()
        opens("invoice.ts")
        assertFalse(there(word(Str.session_sheet_tab_overview)))
    }

    // 4. With room, the list on the left and the file's lines on the right; else one after the other.

    @Test fun aPaneOf900AndMoreHasTheListBesideTheLines() = runDesktopComposeUiTest(2100, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        // The line follows the pointer one for one now (the pane has all the room beside the list, nothing is centered); it took 330 when the block was centered and the pane grew twice as far.
        dragHandle(-480f)
        assertTrue("wide enough: ${windowPrefs.getInt("sidePaneDp", 0)}", windowPrefs.getInt("sidePaneDp", 0) >= 900)
        onNodeWithText("invoice.ts").performClick()
        opens("const fresh = 2")
        assertTrue("the list is still there", there("export.ts") && there("README.md"))
        assertTrue("on the left of the lines", onNodeWithText("export.ts").getBoundsInRoot().right <= onNodeWithText("const fresh = 2", substring = true).getBoundsInRoot().left)
    }

    @Test fun aNarrowerPaneHasThemOneAfterTheOther() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        onNodeWithText("invoice.ts").performClick()
        opens("const fresh = 2")
        assertFalse("the list gave way", there("export.ts"))
    }

    // 5. Keys.

    @Test fun escapeGoesBackAStepThenClosesThenDoesWhatItDid() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        onNodeWithText("README.md").performClick()
        opens("Streams them out.")
        key(Key.Escape)
        assertFalse("a step back: the lines went", there("Streams them out."))
        assertTrue("to the list", there("invoice.ts"))
        key(Key.Escape)
        assertFalse("the pane closed", there("invoice.ts"))
        assertTrue(chatIsThere())
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
        key(Key.Escape)
        assertEquals("then what it did before: the session is put away", null, shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun theArrowsWalkTheFiles() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        onNodeWithText("invoice.ts").performClick()
        opens("const fresh = 2")
        key(Key.DirectionDown)
        opens("export const run = () => 1")
        key(Key.DirectionDown)
        opens("Streams them out.")
        key(Key.DirectionUp)
        opens("export const run = () => 1")
        assertEquals("they didn't move the list's choice", "s1", shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun ctrlCCopiesTheSelectedLines() = runDesktopComposeUiTest(1700, 1100) {
        val clip = StandClipboard()
        up(clip)
        openChangesFromTheSheet()
        opens("invoice.ts")
        onNodeWithText("invoice.ts").performClick()
        opens("const fresh = 2")
        val line = onNodeWithText("const fresh = 2", substring = true)
        line.performMouseInput {
            moveTo(Offset(2f, center.y))
            press()
            moveTo(Offset(width - 2f, center.y))
            release()
        }
        waitForIdle()
        onRoot().performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.C); keyUp(Key.CtrlLeft) }
        until("the copy") { clip.text.contains("const fresh = 2") }
    }

    // 6. Another session shows its own changes, and nothing of the first while they load.

    @Test fun anotherSessionShowsItsOwnChangesAndNothingOfTheFirstWhileTheyLoad() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openChangesFromTheSheet()
        opens("invoice.ts")
        val hold = CountDownLatch(1)
        d.on("GET", "/api/chats/s2/git-status") { _ ->
            hold.await(20, TimeUnit.SECONDS)
            json(200, changes(file("src/tax.ts", "M", 1, 0), file("src/round.ts", "M", 1, 1)))
        }
        choose(other)
        until("the second's words") { there(ChangesWords.loading) }
        assertFalse("nothing of the first", there("invoice.ts") || there("export.ts") || there("README.md"))
        hold.countDown()
        opens("tax.ts")
        assertTrue(there("round.ts"))
        assertFalse(there("invoice.ts"))
    }

    @Test fun theWordsAboutThePhoneAreGone() {
        val said = Ui.entries.map { it.name }
        assertFalse(said.contains("desk_changes_on_phone"))
    }

    /** A clipboard a test can read, as a window has none headless. */
    private class StandClipboard : Clipboard {
        @Volatile var text: String = ""
        override suspend fun getClipEntry(): ClipEntry? = null
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            text = (clipEntry?.nativeClipEntry as? java.awt.datatransfer.Transferable)?.let { runCatching { it.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor) as String }.getOrNull() }.orEmpty()
        }
    }
}

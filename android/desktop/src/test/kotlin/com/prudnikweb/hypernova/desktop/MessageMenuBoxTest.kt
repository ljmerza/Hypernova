package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.ChatDrafts
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.ui.components.IsMenuBox
import com.prudnikweb.hypernova.ui.components.MenuAnchor
import com.prudnikweb.hypernova.ui.components.MenuPointer
import com.prudnikweb.hypernova.ui.theme.Hue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * A message's menu and a waiting message's menu as a box at the pointer (docs/DESIGN.md, "Menu box"), through the real screen over [FakeDaemon]
 * on real mutual TLS: the other mouse button opens it where the pointer was and the menu key under the row, its rows are the phone's actions
 * and do what the phone's do, a click outside or Escape puts it away, and it stays inside the window. The phone's own sheet is ChatMoreTest's.
 */
@OptIn(ExperimentalTestApi::class)
class MessageMenuBoxTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private fun word(key: Str) = DesktopStrings.getString(key)
    private val at = 1_780_000_000_000L

    private fun event(id: String, kind: String, text: String, ts: Long) = JSONObject().put("ref", id).put("category", kind).put("stamp", ts).put("content", text)

    private fun history() {
        d.ok(
            "GET", "/api/chats/s1/posts",
            JSONObject().put(
                "posts",
                JSONArray()
                    .put(event("u1", "user", "The first question", at))
                    .put(event("r1", "assistant", "The first answer", at + 1_000))
                    .put(event("u2", "user", "The second question", at + 2_000))
                    .put(event("r2", "assistant", "The second answer", at + 3_000)),
            ),
        )
    }

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        MenuPointer.set(null)
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }))
        history()
        DesktopRig.main {
            ChatDrafts.set("s1", "")
            EncloseDrafts.reclaim("s1")
            shell.settings = false
        }
    }

    @After fun tearDown() {
        MenuPointer.set(null)
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        until("its history") { Kernel.running?.fetchingPosts("s1") == false && d.count("GET", "/api/chats/s1/posts") > 0 }
        waitForIdle()
    }

    /** A chat whose first message waits in the queue, as ChatTest's does. */
    private fun ComposeUiTest.upWithAWaitingMessage() {
        val q = JSONArray().put(JSONObject().put("ref", "q:1").put("content", "And the docs").put("moment", 1L).put("sendRef", JSONObject.NULL))
        val term = JSONObject().put("ref", "t").put("computerCols", 0).put("handsetCols", 0)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "busy", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices"); put("upcoming", q); put("waitingCount", 1); put("upcomingEdit", true); put("tty", term) }))
        up()
        until("queued") { Kernel.running?.posts("s1")?.any { it is Post.Mine && it.queueId == "q:1" } == true }
        waitForIdle()
    }

    private val isBox = SemanticsMatcher.keyIsDefined(IsMenuBox)
    private fun ComposeUiTest.boxes() = onAllNodes(isBox)
    private fun ComposeUiTest.noBox() = boxes().assertCountEquals(0)

    /** The box's place in the window, in pixels. */
    private fun ComposeUiTest.box(): Rect = boxes().onFirst().fetchSemanticsNode().boundsInWindow

    /** The words' place in the window, in pixels. */
    private fun ComposeUiTest.words(text: String): Rect = inPane(text).fetchSemanticsNode().boundsInWindow

    /** A button of the menu that's open (a row of the box), never the pane's own of the same word. */
    private fun ComposeUiTest.item(key: Str): SemanticsNodeInteraction = onNode(hasText(word(key)) and hasClickAction() and hasAnyAncestor(isBox))

    /** The pane's right edge less [by], as an x on [words] (the press is on the message's row, which reaches that far). */
    private fun ComposeUiTest.nearRight(words: String, by: Float = 30f): Float =
        onNode(hasTestTag(PANE_TAG)).fetchSemanticsNode().boundsInWindow.right - by - words(words).left

    private fun ComposeUiTest.menuOn(words: String, x: Float? = null, y: Float? = null) {
        inPane(words).performMouseInput { rightClick(if (x != null && y != null) Offset(x, y) else center) }
        waitForIdle()
    }

    private fun ComposeUiTest.key(k: Key) {
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    private fun ComposeUiTest.picture(name: String) {
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val out = roots.onFirst().captureToImage().toAwtImage().let { under ->
            java.awt.image.BufferedImage(under.width, under.height, java.awt.image.BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().drawImage(under, 0, 0, null) }
        }
        if (roots.fetchSemanticsNodes().size > 1) {
            val over = roots.onLast()
            val where = over.fetchSemanticsNode().boundsInWindow.topLeft.let { if (it.isValid()) it else Offset.Zero }
            out.createGraphics().drawImage(over.captureToImage().toAwtImage(), where.x.toInt(), where.y.toInt(), null)
        }
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(out, "png", File(dir, "$name.png"))
    }

    /** How many pixels of the node are the alarm colour. */
    private fun red(n: SemanticsNodeInteraction): Int {
        val img = n.captureToImage().toAwtImage()
        val a = Hue.alarm
        var count = 0
        for (x in 0 until img.width) for (y in 0 until img.height) {
            val p = img.getRGB(x, y)
            val dr = ((p shr 16) and 255) - (a.red * 255).toInt()
            val dg = ((p shr 8) and 255) - (a.green * 255).toInt()
            val db = (p and 255) - (a.blue * 255).toInt()
            if (dr * dr + dg * dg + db * db < 40 * 40) count++
        }
        return count
    }

    // ─── 1. The other button ───

    @Test fun theOtherButtonOpensABoxWhereThePointerWasAndNotASheet() = runDesktopComposeUiTest(1200, 900) {
        up()
        val w = words("The first answer")
        menuOn("The first answer", 6f, 4f)
        boxes().assertCountEquals(1)
        val b = box()
        assertEquals("starts at the pointer's x", w.left + 6f, b.left, 3f)
        assertEquals("starts at the pointer's y", w.top + 4f, b.top, 3f)
        assertTrue("a box, not a sheet across the window: ${b.width}", b.width <= 300f)
    }

    @Test fun itsActionsArePhonesActionsAsRowsOfTheBox() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The second question")
        // The phone's actions, as the box's own rows (MessageActionsBody in a box): one under another, in the phone's order, each a 32 dp row across the box.
        val b = box()
        val keys = listOf(Str.thread_clip, Str.thread_cite, Str.thread_backtrack)
        val at = keys.map { item(it).fetchSemanticsNode().boundsInWindow }
        for ((k, r) in keys.zip(at)) assertTrue("$k is inside the box $b: $r", r.left >= b.left - 1f && r.right <= b.right + 1f && r.top >= b.top - 1f && r.bottom <= b.bottom + 1f)
        for (i in 1 until at.size) assertTrue("in order, one under another, at $i: ${at[i - 1]}, ${at[i]}", at[i].top >= at[i - 1].bottom - 1f)
        for ((k, r) in keys.zip(at)) assertEquals("$k is a row of 32: $r", 32f, r.height, 2f)
        // Not here: a page to select in, as a mouse selects the words where they are.
        onNodeWithText(word(Str.thread_mark)).assertDoesNotExist()
        // Its exact time and who wrote it are the box's head.
        onNode(hasText("You") and hasAnyAncestor(isBox)).assertExists()
    }

    @Test fun aReplyHasNoRewindAndTheFirstMessageHasNone() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first answer")
        item(Str.thread_clip).assertExists()
        item(Str.thread_backtrack).assertDoesNotExist()
        key(Key.Escape)
        menuOn("The first question")
        item(Str.thread_cite).assertExists()
        item(Str.thread_backtrack).assertDoesNotExist()
    }

    @Test fun copyDoesWhatThePhonesDoesAndPutsTheBoxAway() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first answer")
        item(Str.thread_clip).performClick()
        waitForIdle()
        until("it says so") { shell.toast == word(Str.thread_clipped) }
        noBox()
    }

    @Test fun quoteGoesToTheHeadOfTheBoxAndPutsTheBoxAway() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first answer")
        item(Str.thread_cite).performClick()
        waitForIdle()
        assertEquals("> The first answer\n\n", ChatDrafts.of("s1"))
        onNode(hasTestTag(BOX_TAG) and hasSetTextAction()).assertTextContains("The first answer", substring = true)
        noBox()
    }

    @Test fun rewindAsksFirstAsTheSheetAndGoesBackOnlyWhenSaidSo() = runDesktopComposeUiTest(1200, 900) {
        // The session a rewind makes is on the list, so the window can go to it as soon as the server has answered.
        val own = session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }
        d.snapshot = snapshot("vega", sessions = listOf(own, session("s2", state = "resting", title = "After the rewind")))
        up()
        d.ok("POST", "/api/chats/s1/go-back", JSONObject().put("chat", session("s2", state = "resting", title = name)).put("content", "The second question"))
        menuOn("The second question")
        item(Str.thread_backtrack).performClick()
        waitForIdle()
        // The question is the phone's own, as before; nothing has gone back.
        onNodeWithText(word(Str.thread_backtrack_documents)).assertIsDisplayed()
        assertEquals(0, d.count("POST", "/api/chats/s1/go-back"))
        onNodeWithText(word(Str.abort)).performClick()
        waitForIdle()
        assertEquals("nothing rewound", 0, d.count("POST", "/api/chats/s1/go-back"))
        menuOn("The second question")
        item(Str.thread_backtrack).performClick()
        waitForIdle()
        onNodeWithText(word(Str.thread_backtrack_go)).performClick()
        until("rewound") { d.count("POST", "/api/chats/s1/go-back") == 1 }
        assertEquals("u2", d.calls("POST", "/api/chats/s1/go-back").last().json.getString("postRef"))
        // To its end: a rewind goes on after this screen is gone, and left running it moves the next test's window.
        until("on the new session") { shell.chosen(Kernel.activeId.orEmpty()) == "s2" }
    }

    @Test fun aClickOutsideAndEscapePutItAway() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn("The first answer")
        boxes().assertCountEquals(1)
        key(Key.Escape)
        noBox()
        menuOn("The first answer")
        boxes().assertCountEquals(1)
        onAllNodes(isRoot()).onLast().performMouseInput { click(Offset(3f, 3f)) }
        waitForIdle()
        noBox()
        // The chat is as it was: nothing was done by the click.
        assertEquals("", ChatDrafts.of("s1"))
    }

    @Test fun itStaysInsideTheWindowNearAnEdgeAndTurnsToTheOtherSideOfThePointer() = runDesktopComposeUiTest(600, 700) {
        up()
        val w = words("The second answer")
        // The far corner of the last row that's on the screen: no room to the right, and little below.
        menuOn("The second answer", nearRight("The second answer"), w.height - 1f)
        val p = (MenuPointer.anchor as MenuAnchor.Point).at
        val b = box()
        assertTrue("inside the window: $b", b.left >= 0f && b.top >= 0f && b.right <= 600f && b.bottom <= 700f)
        if (p.x + b.width > 600f - 8f) assertTrue("turned to the left of the pointer $p: $b", b.right <= p.x + 1f)
        if (p.y + b.height > 700f - 8f) assertTrue("turned above the pointer $p: $b", b.bottom <= p.y + 1f)
        key(Key.Escape)
        // The same near the top left.
        val f = words("The first question")
        menuOn("The first question", 1f, 1f)
        val c = box()
        assertTrue("inside the window: $c", c.left >= 0f && c.top >= 0f && c.right <= 600f && c.bottom <= 700f)
        assertEquals(f.left + 1f, c.left, 3f)
    }

    // ─── 2. The keyboard ───

    @Test fun theMenuKeyOpensItUnderTheRowWithTheFocusInItAndEscapePutsItAway() = runDesktopComposeUiTest(1200, 900) {
        up()
        val w = words("The first answer")
        inPane("The first answer").performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        key(Key.Menu)
        boxes().assertCountEquals(1)
        val b = box()
        assertTrue("starts where the row does, which holds its words: $b, $w", b.left <= w.left + 1f && b.left >= w.left - 40f)
        assertTrue("under the row (or above it where there's no room): $b, $w", kotlin.math.abs(b.top - w.bottom) < 40f || kotlin.math.abs(b.bottom - w.top) < 40f)
        // The keys are in the box: the first row has them, the arrows walk it, Enter picks.
        item(Str.thread_clip).assertIsFocused()
        key(Key.DirectionDown)
        item(Str.thread_cite).assertIsFocused()
        key(Key.Escape)
        noBox()
        inPane("The first answer").performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        key(Key.Menu)
        key(Key.DirectionDown)
        key(Key.Enter)
        assertEquals("Enter on Quote", "> The first answer\n\n", ChatDrafts.of("s1"))
        noBox()
    }

    // ─── 3. A waiting message ───

    @Test fun aWaitingMessagesMenuIsABoxAtThePointerWithChangeCopyAndDiscard() = runDesktopComposeUiTest(1200, 900) {
        history()
        upWithAWaitingMessage()
        val w = words("And the docs")
        menuOn("And the docs", 5f, 3f)
        boxes().assertCountEquals(1)
        val b = box()
        assertEquals(w.left + 5f, b.left, 3f)
        assertEquals(w.top + 3f, b.top, 3f)
        val keys = listOf(Str.pending_amend, Str.thread_clip, Str.pending_drop)
        val at = keys.map { item(it).fetchSemanticsNode().boundsInWindow }
        for ((k, r) in keys.zip(at)) assertTrue("$k is a row of about 32: ${r.height}", r.height in 28f..40f)
        for (i in 1 until at.size) assertTrue("one under the other", at[i].top >= at[i - 1].bottom - 1f)
        assertTrue("Discard is red", red(item(Str.pending_drop)) > 8)
        key(Key.Escape)
        noBox()
    }

    @Test fun aWaitingMessagesChangeCopyAndTheMenuKeyDoWhatThePhonesDo() = runDesktopComposeUiTest(1200, 900) {
        history()
        upWithAWaitingMessage()
        d.ok("POST", "/api/chats/s1/upcoming/q:1/reopen", JSONObject().put("chat", session("s1", state = "busy", title = name) { put("parked", JSONArray().put(JSONObject().put("ref", "h1").put("content", "And the docs").put("moment", 1L).put("openForChange", true))); put("upcomingEdit", true) }).put("parkedRef", "h1").put("content", "And the docs"))
        // Copy.
        menuOn("And the docs")
        item(Str.thread_clip).performClick()
        waitForIdle()
        until("it says so") { shell.toast == word(Str.thread_clipped) }
        noBox()
        // The menu key, from the words once they have the keys: under the row.
        val w = words("And the docs")
        inPane("And the docs").performMouseInput { click(Offset(3f, 3f)) }
        waitForIdle()
        key(Key.Menu)
        boxes().assertCountEquals(1)
        assertTrue("under the row, which holds its words: ${box()}, $w", box().left <= w.left + 1f && box().left >= w.left - 40f)
        item(Str.pending_amend).assertIsFocused()
        // Change.
        item(Str.pending_amend).performClick()
        until("taken out") { d.count("POST", "/api/chats/s1/upcoming/q:1/reopen") == 1 }
        noBox()
    }

    // ─── 4. Pictures ───

    /** Whether the last reply's words are in the pane exactly once. When not, says what is there, so a failure on a slow runner shows it. */
    private fun ComposeUiTest.lastReplyOnce(): Boolean {
        val found = onAllNodes(hasText("The second answer") and hasAnyAncestor(hasTestTag(PANE_TAG))).fetchSemanticsNodes()
        if (found.size != 1) {
            val pane = onAllNodes(hasAnyAncestor(hasTestTag(PANE_TAG))).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("|") }
            System.err.println("the last reply ${found.size} times; posts=${Kernel.running?.posts("s1")?.size} reach=${Kernel.running?.reach?.condition} pane=$pane")
        }
        return found.size == 1
    }

    private fun drawn(name: String, w: Int, h: Int, near: Boolean = false) = runDesktopComposeUiTest(w, h) {
        up()
        if (near) {
            // Exactly one, as the place it's read from below needs: on a slow runner the list can still be settling (none yet,
            // or the row and its fading copy both there for a frame).
            until("the last reply is in the list, once") { lastReplyOnce() }
            waitForIdle()
            menuOn("The second answer", nearRight("The second answer"), 4f)
        } else {
            menuOn("The first answer", 6f, 4f)
        }
        // On a loaded machine the box comes after the press has been handled.
        until("the menu") { boxes().fetchSemanticsNodes().isNotEmpty() }
        boxes().assertCountEquals(1)
        val b = box()
        assertTrue("inside: $b", b.left >= 0f && b.top >= 0f && b.right <= w && b.bottom <= h)
        if (near) assertTrue("turned to the left of the pointer: $b, ${(MenuPointer.anchor as MenuAnchor.Point).at}", b.right <= (MenuPointer.anchor as MenuAnchor.Point).at.x + 1f)
        picture(name)
    }

    private fun drawnWaiting(name: String, w: Int, h: Int) = runDesktopComposeUiTest(w, h) {
        upWithAWaitingMessage()
        until("the waiting words are in the list") { onAllNodes(hasText("And the docs") and hasAnyAncestor(hasTestTag(PANE_TAG))).fetchSemanticsNodes().isNotEmpty() }
        menuOn("And the docs", 5f, 3f)
        boxes().assertCountEquals(1)
        val b = box()
        assertTrue("inside: $b", b.left >= 0f && b.top >= 0f && b.right <= w && b.bottom <= h)
        picture(name)
    }

    @Test fun drawnWaitingWide() = drawnWaiting("message-menu-box-waiting-1600x900", 1600, 900)
    @Test fun drawnWaitingOrdinary() = drawnWaiting("message-menu-box-waiting-1200x800", 1200, 800)
    @Test fun drawnWaitingNarrow() = drawnWaiting("message-menu-box-waiting-600x700", 600, 700)
    @Test fun drawnWide() = drawn("message-menu-box-1600x900", 1600, 900)
    @Test fun drawnOrdinary() = drawn("message-menu-box-1200x800", 1200, 800)
    @Test fun drawnNarrow() = drawn("message-menu-box-600x700", 600, 700)
    @Test fun drawnNearTheEdgeWide() = drawn("message-menu-box-edge-1600x900", 1600, 900, near = true)
    @Test fun drawnNearTheEdgeOrdinary() = drawn("message-menu-box-edge-1200x800", 1200, 800, near = true)
    @Test fun drawnNearTheEdgeNarrow() = drawn("message-menu-box-edge-600x700", 600, 700, near = true)
}

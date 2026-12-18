package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.ChatDrafts
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.ui.components.MenuAnchor
import com.prudnikweb.hypernova.ui.components.MenuPointer
import androidx.compose.ui.graphics.toAwtImage
import java.io.File
import javax.imageio.ImageIO
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Where a message's menu should stand ([MenuPointer]), set by the desktop's gesture just before it opens the menu: the other mouse button
 * at the pointer, the menu key (or Shift+F10) under the row. Through the real screen over [FakeDaemon] on real mutual TLS. Nothing reads it yet.
 */
@OptIn(ExperimentalTestApi::class)
class MessageMenuPointerTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private val at = 1_780_000_000_000L

    private fun event(id: String, kind: String, text: String, ts: Long) = JSONObject().put("ref", id).put("category", kind).put("stamp", ts).put("content", text)

    @Before fun fresh() {
        DesktopRig.reset()
        MenuPointer.set(null)
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }))
        d.ok(
            "GET", "/api/chats/s1/posts",
            JSONObject().put(
                "posts",
                JSONArray()
                    .put(event("u1", "user", "The first question", at))
                    .put(event("r1", "assistant", "The first answer", at + 1_000))
                    .put(event("u2", "user", "The second question", at + 2_000)),
            ),
        )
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

    private fun ComposeUiTest.key(k: Key, shift: Boolean = false) {
        onAllNodes(isRoot()).onLast().performKeyInput { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(k) } else pressKey(k) }
        waitForIdle()
    }

    /** The words' place in the window, in pixels. */
    private fun ComposeUiTest.words(text: String): Rect = inPane(text).fetchSemanticsNode().boundsInWindow

    @Test fun nothingIsSetUntilAMenuIsAsked() = runDesktopComposeUiTest(1200, 900) {
        up()
        assertNull(MenuPointer.anchor)
    }

    @Test fun theOtherButtonSetsAPointWhereThePointerWasInWindowPixels() = runDesktopComposeUiTest(1200, 900) {
        up()
        val w = words("The first answer")
        inPane("The first answer").performMouseInput { rightClick(Offset(6f, 4f)) }
        waitForIdle()
        val a = MenuPointer.anchor
        assertTrue("a Point, not $a", a is MenuAnchor.Point)
        a as MenuAnchor.Point
        assertEquals("x", w.left + 6f, a.at.x, 2f)
        assertEquals("y", w.top + 4f, a.at.y, 2f)
    }

    @Test fun anotherPlaceOnTheSameMessageSetsAnotherPoint() = runDesktopComposeUiTest(1200, 900) {
        up()
        val w = words("The second question")
        inPane("The second question").performMouseInput { rightClick(Offset(30f, 9f)) }
        waitForIdle()
        val a = MenuPointer.anchor as MenuAnchor.Point
        assertEquals(w.left + 30f, a.at.x, 2f)
        assertEquals(w.top + 9f, a.at.y, 2f)
    }

    @Test fun theMenuKeyAndShiftF10SetUnderTheRowOfTheMessageTheKeysAreOn() = runDesktopComposeUiTest(1200, 900) {
        up()
        val w = words("The first answer")
        // The words have the keys once they're clicked (a selection starts in them).
        inPane("The first answer").performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        MenuPointer.set(null)
        key(Key.Menu)
        var a = MenuPointer.anchor
        assertTrue("Under the row, not $a", a is MenuAnchor.Under)
        var r = (a as MenuAnchor.Under).rect
        assertTrue("the row $r holds its words $w", r.left <= w.left + 1f && r.top <= w.top + 1f && r.right >= w.right - 1f && r.bottom >= w.bottom - 1f)
        assertTrue("it is the one row, not the whole chat: $r", r.height < 400f)
        // The menu is up and has the keys: put it away, and give them to the words again.
        key(Key.Escape)
        inPane("The first answer").performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        MenuPointer.set(null)
        key(Key.F10, shift = true)
        a = MenuPointer.anchor
        assertTrue("Shift+F10 too: $a", a is MenuAnchor.Under)
        r = (a as MenuAnchor.Under).rect
        assertTrue("$r holds $w", r.left <= w.left + 1f && r.bottom >= w.bottom - 1f)
    }

    @Test fun theMenuKeyWithNoMessageUnderTheKeysSetsNothing() = runDesktopComposeUiTest(1200, 900) {
        up()
        key(Key.Menu)
        assertNull(MenuPointer.anchor)
    }

    /** The chat after the other button, as a person sees it, in build/renders: the menu is still the phone's sheet (nothing reads the place yet). */
    private fun ComposeUiTest.picture(name: String) {
        waitForIdle()
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    private fun drawn(name: String, w: Int, h: Int) = runDesktopComposeUiTest(w, h) {
        up()
        inPane("The first answer").performMouseInput { rightClick(Offset(6f, 4f)) }
        waitForIdle()
        assertTrue(MenuPointer.anchor is MenuAnchor.Point)
        picture(name)
    }

    @Test fun drawnWide() = drawn("menu-pointer-1600x900", 1600, 900)
    @Test fun drawnOrdinary() = drawn("menu-pointer-1200x800", 1200, 800)
    @Test fun drawnNarrow() = drawn("menu-pointer-600x700", 600, 700)
}

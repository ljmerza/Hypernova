package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.ChatDrafts
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.startFilesSlot
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The New session form's files and "/" list (ui/StartBox.kt, NewSessionPane.kt), through the real screen over [FakeDaemon] on real mutual TLS:
 * the same rules as a session's box, the keys that walk the list, and what the start carries. It also draws them, in desktop/build/renders as
 * `newform-*`, at 1600x900, 1200x800 and 600x700.
 */
@OptIn(ExperimentalTestApi::class)
class NewSessionBoxTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val path = "/home/dev/invoices"
    private val folder: File = Files.createTempDirectory("hn-newform").toFile()
    private var picked: List<File> = emptyList()
    private var pasted: File? = null
    private lateinit var deskBefore: DeskActions
    private fun word(key: Str) = DesktopStrings.getString(key)

    private inner class Picks : DeskActions {
        override fun openFolder(folder: File) = false
        override fun copy(text: String) {}
        override fun pickFiles(title: String) = picked
        override fun clipboardImage() = pasted
    }

    private fun command(name: String, about: String, source: String) = JSONObject().put("handle", name).put("about", about).put("source", source)

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        ChatDefaults.typed = ""
        DesktopRig.platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one"))) {
            put("workspaces", JSONArray().put(JSONObject().put("location", path).put("handle", "invoices").put("recentTime", 2_000).put("chatCount", 1)))
            put("workspacesBase", "/home/dev")
            put("backends", JSONArray().put(JSONObject().put("ref", "anthropic").put("handle", "Anthropic").put("category", "subscription").put("shipped", true)))
        }
        d.ok("POST", "/api/chats", JSONObject().put("chat", session("n1", state = "busy", title = "New one") { put("workspaceName", "invoices") }))
        d.ok("GET", "/api/shortcuts", JSONObject().put("shortcuts", JSONArray()
            .put(command("release-notes", "Write the notes", "user")).put(command("review", "Look the change over", "user")).put(command("compact", "Compact the conversation", "stock").put("argHint", "[instructions]"))))
        uploads()
        deskBefore = shell.desk
        DesktopRig.main { shell.desk = Picks(); shell.settings = false }
    }

    @After fun tearDown() {
        DesktopRig.main {
            shell.desk = deskBefore
            for (s in Kernel.servers) EncloseDrafts.claim(startFilesSlot(s.id))
        }
        DesktopRig.reset()
        d.close()
        folder.deleteRecursively()
    }

    private fun uploads() = d.ok("POST", "/api/uploads", JSONObject().put("upload", JSONObject().put("location", "/srv/up/one.txt").put("handle", "one.txt").put("mediaType", "text/plain").put("byteCount", 3)))
    private fun file(name: String) = File(folder, name).apply { writeText("abc") }

    private fun ComposeUiTest.open() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
        onNodeWithText(Ui.fresh_chat.text()).performClick()
        waitForIdle()
        until("the box") { runCatching { box().assertIsFocused() }.isSuccess }
    }
    private fun ComposeUiTest.box() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(PANE_TAG)) and !hasTestTag(BOX_TAG))
    private fun ComposeUiTest.press(word: String) {
        onNode(hasText(word) and hasAnyAncestor(hasTestTag(PANE_TAG))).performClick()
        waitForIdle()
    }
    private fun ComposeUiTest.key(k: Key) {
        box().performKeyInput { pressKey(k) }
        waitForIdle()
    }
    private fun ComposeUiTest.typed() = box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun ComposeUiTest.row(name: String) = onNode(hasText("/$name", substring = true) and hasAnyAncestor(hasTestTag(PANE_TAG)) and !hasSetTextAction())
    private fun ComposeUiTest.list() = until("the list") { runCatching { row("review").assertIsDisplayed() }.isSuccess }
    private fun ComposeUiTest.attach() {
        onNode(hasContentDescription(word(Str.enclose)) and hasClickAction() and hasAnyAncestor(hasTestTag(PANE_TAG))).performClick()
        waitForIdle()
    }
    private fun slot() = startFilesSlot(Kernel.activeId!!)
    private fun ComposeUiTest.up(n: Int = 1) = until("the files are up") { EncloseDrafts.forKey(slot()).let { f -> f.size == n && f.all { it.upload != null } } }
    private fun starts() = d.calls("POST", "/api/chats")

    @Test fun theArrowsWalkTheListAndEnterPutsOneInWithoutStarting() = runDesktopComposeUiTest(1400, 1000) {
        open()
        box().performTextInput("/re")
        list()
        row("release-notes").assertIsSelected()
        key(Key.DirectionDown)
        row("review").assertIsSelected()
        key(Key.Enter)
        assertEquals("/review ", typed())
        box().assertIsFocused()
        assertEquals("nothing started", 0, starts().size)
        box().performTextInput("the parser")
        key(Key.Enter)
        until("it starts") { starts().size == 1 }
        assertEquals("/review the parser", starts().single().json.getString("prompt"))
    }

    @Test fun escapeShutsTheListAloneAndAClickPicks() = runDesktopComposeUiTest(1400, 1000) {
        open()
        box().performTextInput("/re")
        list()
        key(Key.Escape)
        row("review").assertDoesNotExist()
        assertEquals("/re", typed())
        assertTrue("the form is still up", shell.newSession)
        box().performTextInput("v")
        list()
        row("review").performClick()
        waitForIdle()
        assertEquals("/review ", typed())
        box().assertIsFocused()
    }

    @Test fun aFileAloneStartsASessionAndGoesWithIt() = runDesktopComposeUiTest(1400, 1000) {
        picked = listOf(file("one.txt"))
        open()
        attach()
        up()
        press(Ui.begin.text())
        until("it starts") { starts().size == 1 }
        assertEquals(listOf("/srv/up/one.txt"), starts().single().json.getJSONArray("uploads").let { a -> List(a.length()) { a.getString(it) } })
        until("the box is empty") { EncloseDrafts.forKey(slot()).isEmpty() }
    }

    @Test fun aRefusedStartPutsTheFileAndTheWordsBack() = runDesktopComposeUiTest(1400, 1000) {
        d.on("POST", "/api/chats") { FakeDaemon.refusal(500, "boom", "It didn\u2019t start.") }
        picked = listOf(file("one.txt"))
        open()
        box().performTextInput("Look at this")
        attach()
        up()
        press(Ui.begin.text())
        until("why") { runCatching { inPane("It didn\u2019t start.", substring = true).assertIsDisplayed() }.isSuccess }
        assertEquals("Look at this", typed())
        assertEquals(1, EncloseDrafts.forKey(slot()).size)
    }

    @Test fun aPastedPictureIsAttached() = runDesktopComposeUiTest(1400, 1000) {
        pasted = File(folder, "shot.png").apply { writeBytes(Surface.makeRasterN32Premul(40, 30).makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        open()
        box().performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.V); keyUp(Key.CtrlLeft) }
        waitForIdle()
        up()
        assertEquals("", typed())
    }

    private fun drawn(size: String, w: Int, h: Int) = runDesktopComposeUiTest(w, h) {
        picked = listOf(file("one.txt"))
        open()
        attach()
        up()
        render("newform-files-$size")
        box().performTextInput("/re")
        list()
        render("newform-slash-$size")
    }
    @Test fun drawnWide() = drawn("1600x900", 1600, 900)
    @Test fun drawnOrdinary() = drawn("1200x800", 1200, 800)
    @Test fun drawnNarrow() = drawn("600x700", 600, 700)
}

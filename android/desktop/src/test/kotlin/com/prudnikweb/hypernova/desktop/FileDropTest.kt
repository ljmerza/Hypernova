package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.DROP_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.SidePane
import com.prudnikweb.hypernova.desktop.ui.startFilesSlot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * Files dropped on the window, through the real screen over [FakeDaemon] on real mutual TLS. The drag is a fake one: a real
 * [DragAndDropEvent] carrying a [Transferable], put to the scene as AWT's listener puts its own.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class FileDropTest {
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private val path = "/home/dev/invoices"
    private val folder: File = Files.createTempDirectory("hn-drop").toFile()

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        ChatDefaults.typed = ""
        DesktopRig.platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", path) })) {
            put("workspaces", JSONArray().put(JSONObject().put("location", path).put("handle", "invoices").put("recentTime", 2_000).put("chatCount", 1)))
            put("workspacesBase", "/home/dev")
        }
        val ready = JSONObject(File("../../protocol/fixtures/rest-isolated-setup.json").readText()).put("isReady", true)
        ready.remove("obstacle")
        ready.remove("guidance")
        d.on("GET", IsolatedCalls.SETUP) { json(200, ready) }
        d.ok("POST", "/api/uploads", JSONObject().put("upload", JSONObject().put("location", "/srv/up/one.txt").put("handle", "one.txt").put("mediaType", "text/plain").put("byteCount", 3)))
        main { EncloseDrafts.claim("s1"); shell.settings = false; shell.dismissToast() }
    }

    @After fun tearDown() {
        main {
            EncloseDrafts.claim("s1")
            for (s in Kernel.servers) EncloseDrafts.claim(startFilesSlot(s.id))
        }
        DesktopRig.reset()
        d.close()
        folder.deleteRecursively()
    }

    private fun file(name: String, size: Long = 3) = File(folder, name).also { f -> RandomAccessFile(f, "rw").use { it.setLength(size) } }

    private class Files_(val files: List<File>) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
        override fun getTransferData(flavor: DataFlavor): Any = files
    }

    /** The event as Compose makes it from AWT's, at [x], [y] of the window. Its constructor is Compose's own. */
    private fun event(what: Transferable, x: Float, y: Float): DragAndDropEvent {
        val make = DragAndDropEvent::class.java.declaredConstructors.first { it.parameterCount == 4 }
        make.isAccessible = true
        val at = (x.toRawBits().toLong() shl 32) or (y.toRawBits().toLong() and 0xffffffffL)
        return make.newInstance(DragAndDropTransferAction.Copy, what, at, null) as DragAndDropEvent
    }

    private class Drag(val test: ComposeUiTest, val event: DragAndDropEvent) {
        private val node get() = (test as SkikoComposeUiTest).scene.rootDragAndDropNode
        fun hold() = test.run { runOnUiThread { node.acceptDragAndDropTransfer(event); node.onEntered(event); node.onMoved(event) }; waitForIdle() }
        fun leave() = test.run { runOnUiThread { node.onExited(event); node.onEnded(event) }; waitForIdle() }
        fun drop() = test.run { runOnUiThread { node.onDrop(event); node.onEnded(event) }; waitForIdle() }
    }

    /** A drag of [what] held over the middle of [over]. */
    private fun ComposeUiTest.drag(what: Transferable, over: SemanticsNodeInteraction): Drag {
        val b = over.fetchSemanticsNode().boundsInRoot
        return Drag(this, event(what, b.center.x, b.center.y)).also { it.hold() }
    }

    private fun ComposeUiTest.framed() = onAllNodes(hasTestTag(DROP_TAG)).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.session() {
        up()
        choose(name)
        waitForIdle()
    }

    private fun ComposeUiTest.form() {
        up()
        onNodeWithText(Ui.fresh_chat.text()).performClick()
        waitForIdle()
        until("the server's readiness") { d.count("GET", IsolatedCalls.SETUP) > 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.pane() = onNodeWithTag(PANE_TAG)
    private fun ComposeUiTest.formBox() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(PANE_TAG)) and !hasTestTag(BOX_TAG))
    private fun slot() = startFilesSlot(Kernel.activeId!!)
    private fun drafts(key: String) = EncloseDrafts.forKey(key).map { it.name }

    @Test fun filesDroppedOnASessionsBoxOrItsPaneAreAttachedAsByTheButton() = runDesktopComposeUiTest(1200, 800) {
        session()
        val onBox = drag(Files_(listOf(file("one.txt"))), onNode(hasTestTag(BOX_TAG)))
        assertTrue("the frame while held", framed())
        onBox.drop()
        assertTrue("and gone after", !framed())
        until("it's up") { EncloseDrafts.forKey("s1").singleOrNull()?.upload != null }
        assertEquals(listOf("one.txt"), drafts("s1"))
        // The top of the pane, far from the box.
        val b = pane().fetchSemanticsNode().boundsInRoot
        val top = Drag(this, event(Files_(listOf(file("two.txt"))), b.center.x, b.top + 40f))
        top.hold()
        assertTrue(framed())
        top.drop()
        until("both") { EncloseDrafts.forKey("s1").size == 2 }
    }

    @Test fun aDragThatLeavesOrIsntFilesDoesNothing() = runDesktopComposeUiTest(1200, 800) {
        session()
        val away = drag(Files_(listOf(file("one.txt"))), pane())
        assertTrue(framed())
        away.leave()
        assertTrue(!framed())
        val words = drag(StringSelection("just words"), pane())
        assertTrue("words aren't files", !framed())
        words.drop()
        assertTrue(drafts("s1").isEmpty())
    }

    @Test fun aFolderOrSomethingTooLargeSaysSoAndTheRestGo() = runDesktopComposeUiTest(1200, 800) {
        session()
        val sub = File(folder, "sub").apply { mkdir() }
        drag(Files_(listOf(sub)), pane()).drop()
        assertEquals(Ui.desk_drop_folder.text().format("sub"), shell.toast)
        assertTrue(drafts("s1").isEmpty())
        drag(Files_(listOf(file("huge.bin", DeskAttach.MAX_BYTES + 1), file("fine.txt"))), pane()).drop()
        assertEquals(DesktopStrings.getString(Str.enclose_too_big_titled, "huge.bin"), shell.toast)
        assertEquals(listOf("fine.txt"), drafts("s1"))
    }

    @Test fun aDropWhileASideViewHasTheChatsPlaceBringsTheBoxBack() = runDesktopComposeUiTest(600, 700) {
        session()
        main { SidePane.openBoard() }
        waitForIdle()
        onNode(hasTestTag(BOX_TAG)).assertDoesNotExist()
        drag(Files_(listOf(file("one.txt"))), pane()).drop()
        onNode(hasTestTag(BOX_TAG)).assertExists()
        assertEquals(listOf("one.txt"), drafts("s1"))
    }

    @Test fun nothingChosenTakesNothing() = runDesktopComposeUiTest(1200, 800) {
        up()
        drag(Files_(listOf(file("one.txt"))), pane()).drop()
        assertTrue(!framed())
        assertTrue(drafts("s1").isEmpty())
    }

    @Test fun filesDroppedOnTheNewSessionFormGoToItsBox() = runDesktopComposeUiTest(1200, 800) {
        form()
        val over = drag(Files_(listOf(file("one.txt"))), formBox())
        assertTrue(framed())
        over.drop()
        until("it's up") { EncloseDrafts.forKey(slot()).singleOrNull()?.upload != null }
        onNodeWithText("one.txt", substring = true).assertExists()
    }

    @Test fun anIsolatedStartTakesNoDrop() = runDesktopComposeUiTest(1200, 1000) {
        form()
        formBox().performTextInput("[Hypernova test] Fix the export")
        onNode(hasText(DesktopStrings.text(Str.iso_switch)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).performClick()
        waitForIdle()
        val over = drag(Files_(listOf(file("one.txt"))), formBox())
        assertTrue(!framed())
        over.drop()
        assertTrue(drafts(slot()).isEmpty())
    }

    private fun picture(width: Int, height: Int, form: Boolean) = runDesktopComposeUiTest(width, height) {
        if (form) form() else session()
        drag(Files_(listOf(file("one.txt"))), pane())
        assertTrue(framed())
        render("drop-${if (form) "form" else "session"}-${width}x$height")
    }

    @Test fun picturesSessionWide() = picture(1600, 900, false)
    @Test fun picturesSessionOrdinary() = picture(1200, 800, false)
    @Test fun picturesSessionNarrow() = picture(600, 700, false)
    @Test fun picturesFormWide() = picture(1600, 900, true)
    @Test fun picturesFormOrdinary() = picture(1200, 800, true)
    @Test fun picturesFormNarrow() = picture(600, 700, true)
}

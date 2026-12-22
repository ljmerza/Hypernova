package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.unit.Density
import javax.imageio.ImageIO
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.ChatDrafts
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** The box's "/" list and its attachments, with the phone's rules, through the real screen over [FakeDaemon] on real mutual TLS. */
@OptIn(ExperimentalTestApi::class)
class ChatBoxExtrasTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private val prompt = "/api/chats/s1/say"
    private val upload = "/api/uploads"
    private val folder: File = Files.createTempDirectory("hn-attach").toFile()
    private fun word(key: Str) = DesktopStrings.getString(key)

    /** Stands in for the file dialog and the clipboard, which a test scene hasn't got. */
    private class Picks(val files: List<File> = emptyList(), val pasted: File? = null) : DeskActions {
        override fun openFolder(folder: File) = false
        override fun copy(text: String) {}
        override fun pickFiles(title: String) = files
        override fun clipboardImage() = pasted
    }

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices") }))
        d.ok("POST", prompt, JSONObject().put("chat", session("s1", state = "busy", title = name)))
        d.ok(
            "GET", "/api/shortcuts",
            JSONObject().put(
                "shortcuts",
                JSONArray()
                    .put(JSONObject().put("handle", "compact").put("about", "Compact the conversation").put("source", "stock").put("argHint", "[instructions]"))
                    .put(JSONObject().put("handle", "clear").put("about", "Start the conversation again").put("source", "stock"))
                    .put(JSONObject().put("handle", "release-notes").put("about", "Write the notes").put("source", "user")),
            ),
        )
        DesktopRig.main {
            ChatDrafts.set("s1", "")
            EncloseDrafts.claim("s1")
            EncloseDrafts.reclaim("s1")
            shell.settings = false
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
        folder.deleteRecursively()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    private fun ComposeUiTest.box() = onNode(hasTestTag(BOX_TAG))
    private fun ComposeUiTest.clip() = onNode(hasContentDescription(word(Str.enclose)) and hasClickAction())

    private fun uploads(answer: String = "/srv/attachments/one.txt") = d.ok(
        "POST", upload, JSONObject().put("upload", JSONObject().put("location", answer).put("handle", "one.txt").put("mediaType", "text/plain").put("byteCount", 3)),
    )

    private fun withDesk(desk: DeskActions, block: () -> Unit) {
        val before = shell.desk
        shell.desk = desk
        try {
            block()
        } finally {
            shell.desk = before
        }
    }

    private fun png(width: Int, height: Int, file: File): File {
        val surface = Surface.makeRasterN32Premul(width, height)
        file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        return file
    }

    // ─── The "/" list ───

    @Test fun aSlashListsTheCommandsAndAClickPutsOneIn() = runDesktopComposeUiTest(1400, 1000) {
        up()
        box().performTextInput("/")
        until("the list") { runCatching { inPane("/release-notes", substring = true).assertIsDisplayed() }.isSuccess }
        inPane("/release-notes", substring = true).performClick()
        waitForIdle()
        assertEquals("/release-notes ", ChatDrafts.of("s1"))
    }

    @Test fun clearInTheListSendsAtOnceAndLeavesTheBoxEmpty() = runDesktopComposeUiTest(1400, 1000) {
        up()
        box().performTextInput("/cl")
        until("the list") { runCatching { inPane("/clear", substring = true).assertIsDisplayed() }.isSuccess }
        inPane("/clear", substring = true).performClick()
        until("it's sent") { d.count("POST", prompt) == 1 }
        assertEquals("/clear", d.calls("POST", prompt).last().json.getString("content"))
        assertEquals("", ChatDrafts.of("s1"))
    }

    @Test fun tabPutsTheBestMatchIn() = runDesktopComposeUiTest(1400, 1000) {
        up()
        box().performTextInput("/comp")
        until("the list") { runCatching { inPane("/compact", substring = true).assertIsDisplayed() }.isSuccess }
        box().performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertEquals("/compact ", ChatDrafts.of("s1"))
    }

    @Test fun aServersSkillsShowUnderItsNameAndAClickPutsTheFullNameIn() = runDesktopComposeUiTest(1400, 1000) {
        d.ok(
            "GET", "/api/shortcuts",
            JSONObject().put(
                "shortcuts",
                JSONArray()
                    .put(JSONObject().put("handle", "compact").put("about", "Compact the conversation").put("stock", true).put("argHint", "[instructions]"))
                    .put(JSONObject().put("handle", "release-notes").put("about", "Write the notes").put("stock", false))
                    .put(JSONObject().put("handle", "issue_tracker:triage").put("about", "Sorts the open issues by how urgent they are").put("stock", false).put("connector", "issue tracker"))
                    .put(JSONObject().put("handle", "mcp__issue_tracker__digest").put("about", "A summary of this week's issues").put("stock", false).put("connector", "issue tracker").put("connectorPrompt", "digest"))
                    .put(JSONObject().put("handle", "docs_v2:search").put("about", "Searches the team's design documents").put("argHint", "<words>").put("stock", false).put("connector", "docs.v2")),
            ),
        )
        // The owner's small text.
        setContent {
            val dens = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(dens.density, 0.85f)) { RootScreen(shell, reduced = true) }
        }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        waitForIdle()
        box().performTextInput("/")
        until("the list") { runCatching { inPane("/issue_tracker:triage").assertIsDisplayed() }.isSuccess }
        val issues = DesktopStrings.getString(Str.commands_connector, "issue tracker")
        val docs = DesktopStrings.getString(Str.commands_connector, "docs.v2")
        // A server's prompt is in its group, after its skill by full name, and reads as its own name.
        val order = listOf(word(Str.shortcuts_yours), "/release-notes", docs, "/docs_v2:search", issues, "/issue_tracker:triage", "digest")
        val tops = order.map { inPane(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(dir, "slash-mcp-skills-small.png"))
        inPane("/issue_tracker:triage").performClick()
        waitForIdle()
        assertEquals("/issue_tracker:triage ", ChatDrafts.of("s1"))
        // Picking the prompt puts its full name in, which is what Claude Code runs.
        box().performTextClearance()
        box().performTextInput("/dig")
        until("the prompt") { runCatching { inPane("digest").assertIsDisplayed() }.isSuccess }
        inPane("digest").performClick()
        waitForIdle()
        assertEquals("/mcp__issue_tracker__digest ", ChatDrafts.of("s1"))
    }

    @Test fun aCodexSessionHasNoList() = runDesktopComposeUiTest(1400, 1000) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("engine", "codex") }))
        up()
        box().performTextInput("/")
        waitForIdle()
        assertEquals(0, d.count("GET", "/api/shortcuts"))
    }

    // ─── Attachments ───

    @Test fun aChosenFileUploadsAndGoesWithThePrompt() = runDesktopComposeUiTest(1400, 1000) {
        uploads()
        val file = File(folder, "one.txt").apply { writeText("abc") }
        up()
        withDesk(Picks(files = listOf(file))) {
            clip().performClick()
            until("uploaded") { d.count("POST", upload) == 1 && EncloseDrafts.forKey("s1").singleOrNull()?.upload != null }
            box().performTextInput("see this")
            box().performKeyInput { pressKey(Key.Enter) }
            until("the prompt") { d.count("POST", prompt) == 1 }
        }
        val sent = d.calls("POST", prompt).single().json
        assertEquals("/srv/attachments/one.txt", sent.getJSONArray("uploads").getString(0))
        assertTrue("the box's files went with it", EncloseDrafts.forKey("s1").isEmpty())
    }

    @Test fun aFailedUploadStaysAndStopsTheSendTillItGoes() = runDesktopComposeUiTest(1400, 1000) {
        d.on("POST", upload) { FakeDaemon.refusal(500, "nope", "The disk is full") }
        val file = File(folder, "one.txt").apply { writeText("abc") }
        up()
        withDesk(Picks(files = listOf(file))) {
            clip().performClick()
            until("it failed") { EncloseDrafts.forKey("s1").singleOrNull()?.broke != null }
            until("it says which") { shell.toast?.contains("one.txt") == true }
            box().performTextInput("see this")
            box().performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals("nothing goes without it", 0, d.count("POST", prompt))
            assertEquals("see this", ChatDrafts.of("s1"))
        }
    }

    @Test fun aPictureOnTheClipboardAttachesAndItsCopyGoes() = runDesktopComposeUiTest(1400, 1000) {
        uploads("/srv/attachments/pasted.png")
        val pasted = png(40, 30, File(folder, "pasted.png"))
        up()
        withDesk(Picks(pasted = pasted)) {
            box().performClick()
            waitForIdle()
            box().performKeyInput {
                keyDown(Key.CtrlLeft)
                pressKey(Key.V)
                keyUp(Key.CtrlLeft)
            }
            until("uploaded") { EncloseDrafts.forKey("s1").singleOrNull()?.upload != null }
        }
        until("our copy's gone") { !pasted.exists() }
        assertTrue(EncloseDrafts.forKey("s1").single().picture)
    }

    @Test fun pasteWithNoPictureIsTheBoxsOwn() = runDesktopComposeUiTest(1400, 1000) {
        up()
        withDesk(Picks()) {
            box().performClick()
            waitForIdle()
            box().performKeyInput {
                keyDown(Key.CtrlLeft)
                pressKey(Key.V)
                keyUp(Key.CtrlLeft)
            }
            waitForIdle()
            assertTrue(EncloseDrafts.forKey("s1").isEmpty())
        }
    }

    // ─── The phone's rules ───

    @Test fun aBigPhotoGoesAt2048AndASmallPngAsItIs() = runBlocking {
        val big = png(4000, 1000, File(folder, "big.png"))
        val small = png(100, 100, File(folder, "small.png"))
        val out = ByteArrayOutputStream()
        val scaled = DeskAttach.read(big)
        scaled.pour(out)
        val image = org.jetbrains.skia.Image.makeFromEncoded(out.toByteArray())
        assertEquals(2048, image.width)
        assertEquals(512, image.height)
        assertEquals("big.png", scaled.name)
        val asIs = DeskAttach.read(small)
        val again = ByteArrayOutputStream()
        asIs.pour(again)
        assertTrue(again.toByteArray().contentEquals(small.readBytes()))
    }

    @Test fun anotherFileMustFit() {
        assertTrue(DeskAttach.fits(image = false, size = DeskAttach.MAX_BYTES))
        assertFalse(DeskAttach.fits(image = false, size = DeskAttach.MAX_BYTES + 1))
        assertTrue("a photo is made smaller", DeskAttach.fits(image = true, size = DeskAttach.MAX_BYTES + 1))
    }
}

package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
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
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.files.FilesWords
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.FILES_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.SidePane
import com.prudnikweb.hypernova.ui.files.PictureTag
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * A session's project files, beside its chat, through the real screen over [FakeDaemon] on real mutual TLS: where they open from,
 * how they're laid out, what a picture, a PDF and a refusal look like, what Save and Open with do, the keys and the preview that stays
 * on the phone.
 */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class SessionFilesTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val mine = "Stream invoice exports"
    private val root = "/home/dev/invoices"
    private fun word(key: Str) = DesktopStrings.getString(key)
    private val windowPrefs get() = DesktopRig.platform.storage.prefs("window")

    private fun entry(path: String, dir: Boolean = false, size: Long = 120, lock: String? = null) =
        JSONObject().put("handle", path.substringAfterLast('/')).put("location", path).put("category", if (dir) "directory" else "document")
            .put("byteCount", size).put("modifiedTime", 1_700_000_000_000L).apply { if (lock != null) put("guardedBy", lock) }

    private val png: ByteArray = ByteArrayOutputStream().also { out ->
        ImageIO.write(BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until 40) for (y in 0 until 30) setRGB(x, y, 0xC03030) }, "png", out)
    }.toByteArray()

    private val invoiceLines = (1..80).joinToString("\n") { if (it == 60) "export const total = 60" else "// line $it of the invoice" }

    private val tree: Map<String, List<JSONObject>> = mapOf(
        root to listOf(
            entry("$root/src", dir = true), entry("$root/README.md"), entry("$root/logo.png", size = png.size.toLong()), entry("$root/manual.pdf"),
            entry("$root/run.sh"), entry("$root/index.html"), entry("$root/big.log", size = 300_000), entry("$root/.env", lock = "private"),
        ),
        "$root/src" to listOf(entry("$root/src/invoice.ts"), entry("$root/src/export.ts")),
    )

    private val contents: Map<String, Pair<String, ByteArray>> = mapOf(
        "$root/README.md" to ("text/markdown" to "# Invoices\nStreams them out.\n".toByteArray()),
        "$root/logo.png" to ("image/png" to png),
        "$root/run.sh" to ("text/x-shellscript" to "echo hello from the script\n".toByteArray()),
        "$root/index.html" to ("text/html" to "<h1>Hello page</h1>\n".toByteArray()),
        "$root/big.log" to ("text/plain" to ByteArray(300_000) { 'a'.code.toByte() }),
        "$root/src/invoice.ts" to ("text/plain" to invoiceLines.toByteArray()),
        "$root/src/export.ts" to ("text/plain" to "export const run = () => 1\n".toByteArray()),
        "$root/manual.pdf" to ("application/pdf" to "%PDF-1.4 not really".toByteArray()),
    )

    private val secretSentence = "This file holds keys, so it stays on the server."
    private val oddSentence = "The disk is being replaced."

    private fun tool(id: String, handle: String, path: String, more: JSONObject.() -> Unit = {}) =
        JSONObject().put("ref", id).put("category", "call").put("stamp", System.currentTimeMillis()).put("callRef", id).put("handle", handle)
            .put("gist", path).put("location", path).put("toolArgs", JSONObject().put("file_path", path).apply(more)).put("status", "finished")

    private fun history(vararg e: JSONObject) = d.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray(e.toList())))

    @Before fun fresh() {
        DesktopRig.allowSlowCpu()
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = mine) { put("workspaceName", "invoices").put("workFolder", root).put("llm", "claude-opus") }))
        d.ok("GET", "/api/chats/s1/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
        d.on("GET", "/api/listing") { r ->
            val at = URLDecoder.decode(r.query.substringAfter("location=").substringBefore('&'), "UTF-8")
            val rows = tree[at]
            if (rows == null) json(404, JSONObject().put("refusal", JSONObject().put("cause", "nothing_there").put("sentence", "No such folder.")))
            // A real server takes a moment: answered at once, a folder's answer can land before the composition that asked has been applied.
            else json(200, JSONObject().put("location", at).put("listing", JSONArray(rows)).put("cutShort", false).put("count", rows.size)).setHeadersDelay(120, TimeUnit.MILLISECONDS)
        }
        d.on("GET", "/api/document") { r ->
            val at = URLDecoder.decode(r.query.substringAfter("location=").substringBefore('&'), "UTF-8")
            val found = contents[at]
            when {
                at.endsWith(".env") -> json(403, JSONObject().put("refusal", JSONObject().put("cause", "private_file").put("sentence", secretSentence)))
                at.endsWith("odd.txt") -> json(400, JSONObject().put("refusal", JSONObject().put("cause", "something_new").put("sentence", oddSentence)))
                found == null -> json(404, JSONObject().put("refusal", JSONObject().put("cause", "nothing_there").put("sentence", "Nothing there.")))
                else -> MockResponse().setResponseCode(200).setHeader("Content-Type", found.first).setBody(Buffer().write(found.second)).also {
                    if (r.query.contains("asFile=1") && at.endsWith("big.log")) it.throttleBody(40_000, 250, TimeUnit.MILLISECONDS)
                }
            }
        }
        history()
        windowPrefs.edit().remove("sidePaneDp").apply()
        DesktopRig.main {
            shell.side.set(SideWidth.DEFAULT)
            SidePane.close()
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        shell.desk = RealDesk
        d.close()
    }

    /** The computer's own actions, written down: where the dialog was told to save, and what was opened or shown. */
    private class StandDesk(var saveTo: File? = null) : DeskActions {
        val asked = CopyOnWriteArrayList<String>()
        val opened = CopyOnWriteArrayList<File>()
        val shown = CopyOnWriteArrayList<File>()
        override fun openFolder(folder: File) = true
        override fun copy(text: String) {}
        override fun saveAs(title: String, name: String): File? { asked += name; return saveTo }
        override fun openFile(file: File): Boolean { opened += file; return true }
        override fun showFile(file: File): Boolean { shown += file; return true }
    }

    private fun ComposeUiTest.up(desk: DeskActions? = null) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        if (desk != null) shell.desk = desk
        choose(mine)
        waitForIdle()
    }

    private fun ComposeUiTest.opens(text: String) = until("$text is on screen") { runCatching { onNodeWithText(text).assertIsDisplayed() }.isSuccess }
    private fun ComposeUiTest.there(text: String): Boolean {
        waitForIdle()
        return onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }
    /** The browser dims its rows (and won't take a click on one) while a folder or file is opening: waited out before the next click or key. */
    private fun ComposeUiTest.settle() = until("nothing is opening") { !there(FilesWords.opening) }
    private fun ComposeUiTest.chatIsThere(): Boolean {
        waitForIdle()
        return onAllNodes(hasText(word(Str.request_cue), substring = true)).fetchSemanticsNodes().isNotEmpty()
    }
    private fun ComposeUiTest.key(k: Key) {
        onRoot().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    /** The sheet's Session tab, and Project files in it: a click, as a person does. */
    private fun ComposeUiTest.openFilesFromTheSheet() {
        onRoot().performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.I); keyUp(Key.CtrlLeft) }
        waitForIdle()
        until("the sheet") { there(word(Str.session_sheet_title)) }
        onNodeWithText(word(Str.session_sheet_title)).performClick()
        waitForIdle()
        until("the line to Project files") { there(word(Str.documents)) }
        onNodeWithText(word(Str.documents)).performScrollTo().performClick()
        waitForIdle()
        opens("README.md")
        settle()
    }

    private fun ComposeUiTest.inPane(text: String): SemanticsNodeInteraction = onNode(hasText(text) and hasAnyAncestor(hasTestTag(FILES_TAG)))
    private fun ComposeUiTest.opensInPane(text: String) = until("$text is in the pane") { runCatching { inPane(text).assertIsDisplayed() }.isSuccess }
    private fun ComposeUiTest.inChat(text: String): SemanticsNodeInteraction = onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(FILES_TAG)).not())
    private fun SemanticsNodeInteraction.left() = getBoundsInRoot().left.value
    private fun SemanticsNodeInteraction.right() = getBoundsInRoot().right.value

    private fun ComposeUiTest.widen() {
        val handle = onNodeWithContentDescription("Drag to change the width")
        handle.performMouseInput {
            val from = center
            moveTo(from)
            press()
            moveTo(Offset(from.x - 700f, from.y))
            release()
        }
        waitForIdle()
    }

    // 1. Project files opens in the side pane, and so does a file named in the chat, a changed file and a sent one, at the line when one is named.

    @Test fun projectFilesFromTheSheetOpensInThePaneAndTheWordsAreGone() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openFilesFromTheSheet()
        opens("README.md")
        assertTrue("the folders are listed", there("src/") && there("logo.png"))
        assertNull("nothing is said of the phone", shell.toast)
        assertFalse(there("Files open on your phone."))
        assertTrue("the chat is still beside it", chatIsThere())
        assertTrue("the chat ends where the pane begins", onNodeWithText(word(Str.request_cue), substring = true).right() <= onNodeWithText("README.md").left())
    }

    @Test fun aFileNamedInTheChatOpensInThePane() = runDesktopComposeUiTest(1700, 1100) {
        history(tool("t1", "Read", "$root/src/invoice.ts"))
        up()
        until("the call row") { onAllNodes(hasText("invoice.ts", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        inChat("invoice.ts").performClick()
        opens("// line 1 of the invoice")
        assertNull(shell.toast)
    }

    @Test fun aChangedFilesOpenOpensInThePane() = runDesktopComposeUiTest(1700, 1100) {
        history(
            tool("t2", "Edit", "$root/src/export.ts") { put("old_string", "run").put("new_string", "start") }.put(
                "patch",
                JSONObject().put("location", "$root/src/export.ts").put("linesIn", 1).put("linesOut", 1).put(
                    "chunks",
                    JSONArray().put(JSONObject().put("beforeFrom", 1).put("beforeLength", 1).put("afterFrom", 1).put("afterLength", 1).put("textRows", JSONArray(listOf("-export const run = () => 1", "+export const start = () => 1")))),
                ),
            ),
        )
        up()
        until("the edit card") { onAllNodes(hasText("export.ts", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        inChat("export.ts").performClick()
        // The card shows the change's lines too, so it's the pane's own that's waited for.
        opensInPane("export const run = () => 1")
    }

    @Test fun aSentAttachmentOpensInThePane() = runDesktopComposeUiTest(1700, 1100) {
        val sent = JSONObject().put("ref", "u1").put("category", "user").put("stamp", System.currentTimeMillis()).put("content", "Have a look")
            .put("documents", JSONArray().put(JSONObject().put("location", "$root/README.md").put("handle", "README.md").put("mediaType", "text/markdown").put("byteCount", 30)))
        history(sent)
        up()
        until("the sent file") { onAllNodes(hasText("README.md", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        inChat("README.md").performClick()
        opens("Streams them out.")
    }

    @Test fun aFileNamedWithALineOpensAtThatLine() = runDesktopComposeUiTest(1700, 1100) {
        history(tool("t3", "Read", "$root/src/invoice.ts:60"))
        up()
        until("the call row") { onAllNodes(hasText("invoice.ts", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        inChat("invoice.ts").performClick()
        opens("export const total = 60")
        assertFalse("it is at the line: the lines before it are scrolled away", there("// line 1 of the invoice"))
    }

    // 2. With room the folder is on the left and the file on the right; else one after the other.

    @Test fun aWidePaneHasTheFolderLeftOfTheFile() = runDesktopComposeUiTest(2100, 1100) {
        up()
        openFilesFromTheSheet()
        opens("README.md")
        widen()
        assertTrue("wide enough: ${windowPrefs.getInt("sidePaneDp", 0)}", windowPrefs.getInt("sidePaneDp", 0) >= 900)
        inPane("README.md").performClick()
        opens("Streams them out.")
        assertTrue("the folder is still there", there("logo.png") && there("src/"))
        assertTrue("on the left of the file", inPane("logo.png").right() <= onNodeWithText("Streams them out.", substring = true).left())
    }

    @Test fun aNarrowerPaneHasThemOneAfterTheOther() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openFilesFromTheSheet()
        opens("README.md")
        inPane("README.md").performClick()
        opens("Streams them out.")
        assertFalse("the folder gave way", there("logo.png"))
        key(Key.Escape)
        opens("logo.png")
        assertFalse("and the file did", there("Streams them out."))
    }

    @Test fun inANarrowWindowItTakesTheChatsPlaceWithAWayBack() = runDesktopComposeUiTest(600, 700) {
        up()
        openFilesFromTheSheet()
        opens("README.md")
        assertFalse("no chat under it", chatIsThere())
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        assertFalse(there("README.md"))
        assertTrue(chatIsThere())
    }

    // 3. Pictures show; what can't be shown says so and offers Save.

    @Test fun aPictureShowsAsAPicture() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openFilesFromTheSheet()
        opens("logo.png")
        inPane("logo.png").performClick()
        until("the picture") { onAllNodes(hasTestTag(PictureTag)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(FilesWords.saveACopy).assertIsDisplayed()
    }

    @Test fun aPdfSaysItCantBeShownAndOffersSave() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openFilesFromTheSheet()
        opens("manual.pdf")
        inPane("manual.pdf").performClick()
        opens(FilesWords.noPreviewHeading)
        onNodeWithText(FilesWords.saveACopy).assertIsDisplayed()
    }

    // 4. Save, with the system's dialog, the bar and Cancel; Open with only for harmless kinds; Show in folder for the rest.

    @Test fun saveAsksWhereAndPutsTheFileThere() = runDesktopComposeUiTest(1700, 1100) {
        val target = File(Files.createTempDirectory("hn-save").toFile(), "README-copy.md")
        val desk = StandDesk(saveTo = target)
        up(desk)
        openFilesFromTheSheet()
        opens("README.md")
        inPane("README.md").performClick()
        opens("Streams them out.")
        onNodeWithText(FilesWords.saveACopy).performClick()
        until("the file is where it was told") { target.isFile && target.length() > 0 }
        assertEquals(listOf("README.md"), desk.asked.toList())
        assertArrayEquals(contents["$root/README.md"]!!.second, target.readBytes())
        opens(FilesWords.copySaved)
    }

    @Test fun puttingTheDialogAwaySavesNothing() = runDesktopComposeUiTest(1700, 1100) {
        val desk = StandDesk(saveTo = null)
        up(desk)
        openFilesFromTheSheet()
        opens("README.md")
        inPane("README.md").performClick()
        opens("Streams them out.")
        onNodeWithText(FilesWords.saveACopy).performClick()
        until("the dialog was asked") { desk.asked.isNotEmpty() }
        waitForIdle()
        assertFalse("no word of a saved copy", there(FilesWords.copySaved))
        assertFalse("none of a failure either", there(FilesWords.saveFailed))
    }

    @Test fun theBarShowsTheFileComingAndStopCancelsIt() = runDesktopComposeUiTest(1700, 1100) {
        val target = File(Files.createTempDirectory("hn-save").toFile(), "big-copy.log")
        val desk = StandDesk(saveTo = target)
        up(desk)
        openFilesFromTheSheet()
        opens("big.log")
        inPane("big.log").performClick()
        until("the file") { there(FilesWords.saveACopy) }
        onNodeWithText(FilesWords.saveACopy).performClick()
        until("the bar says it's coming") { there(FilesWords.stop) }
        onNodeWithText(FilesWords.stop).performClick()
        waitForIdle()
        Thread.sleep(1500)
        waitForIdle()
        assertTrue("the dialog was never asked: nothing came", desk.asked.isEmpty())
        assertFalse(target.exists())
    }

    @Test fun openWithHandsOnAPictureToTheComputersOwnProgram() = runDesktopComposeUiTest(1700, 1100) {
        val desk = StandDesk()
        up(desk)
        openFilesFromTheSheet()
        opens("logo.png")
        inPane("logo.png").performClick()
        until("the picture") { onAllNodes(hasTestTag(PictureTag)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(FilesWords.openIn).performClick()
        until("it was opened") { desk.opened.isNotEmpty() }
        assertEquals("logo.png", desk.opened.single().name)
        assertArrayEquals(png, desk.opened.single().readBytes())
        assertTrue(desk.shown.isEmpty())
    }

    @Test fun aScriptIsNeverHandedToAProgramItIsShownInItsFolder() = runDesktopComposeUiTest(1700, 1100) {
        val desk = StandDesk()
        up(desk)
        openFilesFromTheSheet()
        opens("run.sh")
        inPane("run.sh").performClick()
        opens("echo hello from the script")
        onNodeWithText(FilesWords.openIn).performClick()
        until("it was shown") { desk.shown.isNotEmpty() }
        assertEquals("nothing was opened", emptyList<File>(), desk.opened.toList())
        assertEquals("run.sh", desk.shown.single().name)
    }

    // 5. What the server refuses says so in the server's words.

    @Test fun aPrivateFileSaysSoAsOnThePhone() = runDesktopComposeUiTest(1700, 1100) {
        history(tool("t4", "Read", "$root/.env"))
        up()
        until("the call row") { onAllNodes(hasText(".env", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        inChat(".env").performClick()
        opensInPane("Kept private")
        assertTrue("and nothing of its content", !there("TOKEN"))
    }

    @Test fun aRefusalWithItsOwnSentenceShowsTheServersWords() = runDesktopComposeUiTest(1700, 1100) {
        history(tool("t5", "Read", "$root/odd.txt"))
        up()
        until("the call row") { onAllNodes(hasText("odd.txt", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        inChat("odd.txt").performClick()
        opensInPane(oddSentence)
    }

    // 6. Keys.

    @Test fun theArrowsWalkTheFolderEnterOpensAndBackspaceGoesUp() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openFilesFromTheSheet()
        opens("README.md")
        // Folders first: src/ is the first row. The first arrow goes into the folder, Enter opens the row.
        key(Key.DirectionDown)
        key(Key.Enter)
        opens("invoice.ts")
        settle()
        assertFalse("it went into src", there("README.md"))
        // Its rows are export.ts, then invoice.ts: down, down, up is export.ts again.
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        key(Key.DirectionUp)
        key(Key.Enter)
        opens("export const run = () => 1")
        // With the folder hidden behind the file, a step up is back to it; the next one is to the folder above.
        key(Key.Backspace)
        opens("invoice.ts")
        assertFalse(there("export const run = () => 1"))
        key(Key.Backspace)
        opens("README.md")
        settle()
    }

    @Test fun escapeGoesBackAStepThenClosesThePaneThenDoesWhatItDid() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openFilesFromTheSheet()
        opens("README.md")
        inPane("README.md").performClick()
        opens("Streams them out.")
        key(Key.Escape)
        assertFalse("a step back: the file went", there("Streams them out."))
        assertTrue("to the folder", there("README.md"))
        key(Key.Escape)
        assertFalse("the pane closed", there("README.md"))
        assertTrue(chatIsThere())
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
        key(Key.Escape)
        assertEquals("then what it did before: the session is put away", null, shell.chosen(Kernel.activeId.orEmpty()))
    }

    // 7. A web page the session serves stays on the phone, in the words it has.

    @Test fun aWebPageStaysOnThePhone() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openFilesFromTheSheet()
        opens("index.html")
        inPane("index.html").performClick()
        opens(FilesWords.viewAsWebPage)
        // The toast clears itself after Shell.TOAST_MS on the main dispatcher's own timer, in real time: no test clock holds it.
        // The click puts it up before it returns, so it is read then, with no frames drawn after the click. Polling for it
        // (as this test did) waits for something a slow run can start looking for after it has gone.
        mainClock.autoAdvance = false
        onNodeWithText(FilesWords.viewAsWebPage).performClick()
        assertEquals(Ui.desk_preview_on_phone.text(), shell.toast)
    }

    // Pictures of it, at three window sizes, in desktop/build/renders (files-*.png), for someone to look at. The data is invented.

    private fun ComposeUiTest.drawAt(size: String) {
        up(StandDesk(saveTo = File(Files.createTempDirectory("hn-render").toFile(), "copy.md")))
        openFilesFromTheSheet()
        opens("README.md")
        render("files-$size-folder")
        inPane("src/").performClick()
        opens("invoice.ts")
        settle()
        inPane("invoice.ts").performClick()
        opensInPane("// line 1 of the invoice")
        settle()
        assertTrue(render("files-$size-code").length() > 0)
        // A step back from the file to its folder, then a step up.
        key(Key.Escape)
        key(Key.Backspace)
        opens("README.md")
        settle()
        inPane("logo.png").performClick()
        until("the picture") { onAllNodes(hasTestTag(PictureTag)).fetchSemanticsNodes().isNotEmpty() }
        settle()
        render("files-$size-picture")
        key(Key.Escape)
        settle()
        inPane("manual.pdf").performClick()
        opens(FilesWords.noPreviewHeading)
        settle()
        render("files-$size-pdf")
        key(Key.Escape)
        settle()
        inPane("README.md").performClick()
        opensInPane("Streams them out.")
        settle()
        onNodeWithText(FilesWords.saveACopy).performClick()
        opens(FilesWords.copySaved)
        render("files-$size-saved")
    }

    @Test fun drawnWide() = runDesktopComposeUiTest(1600, 900) { drawAt("wide") }

    @Test fun drawnOrdinary() = runDesktopComposeUiTest(1200, 800) { drawAt("ordinary") }

    @Test fun drawnNarrow() = runDesktopComposeUiTest(600, 700) { drawAt("narrow") }

    @Test fun drawnWithTheFolderBesideTheFile() = runDesktopComposeUiTest(2100, 1100) {
        up()
        openFilesFromTheSheet()
        opens("README.md")
        widen()
        inPane("README.md").performClick()
        opensInPane("Streams them out.")
        render("files-beside-readme")
        inPane("logo.png").performClick()
        until("the picture") { onAllNodes(hasTestTag(PictureTag)).fetchSemanticsNodes().isNotEmpty() }
        render("files-beside-picture")
    }
}

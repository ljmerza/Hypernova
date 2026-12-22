package io.github.ljmerza.nebrio.ui.files

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.ljmerza.nebrio.data.files.FetchResult
import io.github.ljmerza.nebrio.data.files.FileTransfer
import io.github.ljmerza.nebrio.data.files.OpenedFile
import io.github.ljmerza.nebrio.data.files.ReadyFile
import io.github.ljmerza.nebrio.data.files.TransferState
import org.junit.Rule
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileViewTest {
    @get:Rule
    val rule = createComposeRule()

    private val folder = Files.createTempDirectory("fileview").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var fetches = 0

    private fun transferFor(name: String) = FileTransfer(scope, name, null, folder, { target, _, _, onProgress ->
        fetches++
        target.writeText("copy")
        onProgress(4, 4)
        Result.success(FetchResult(4, null))
    })

    private lateinit var state: FileViewState
    private lateinit var transfer: FileTransfer
    private var reads = 0
    private val handed = mutableListOf<Pair<HandOff, ReadyFile>>()
    private val openedOther = mutableListOf<String>()
    private var pageOpened = 0

    private fun show(
        path: String,
        read: suspend (String) -> Result<OpenedFile>,
        decode: suspend (ByteArray) -> ImageBitmap? = { null },
        onOpenAsPage: (() -> Unit)? = null,
        onOpenOther: ((String) -> Unit)? = { openedOther += it },
        prepare: (String) -> (androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = { text ->
            { items(100) { i -> BasicText("Reading item $i of ${text.length}") } }
        },
    ) {
        transfer = transferFor(path.substringAfterLast('/'))
        rule.setContent {
            state = rememberFileViewState(path, { reads++; read(it) }, decode, prepare, transfer)
            FileView(
                state, transfer, testLook, TroubleSteps(), null,
                onHandOff = { k, f -> handed += k to f },
                onOpenSaved = {}, onClearNote = {},
                onOpenAsPage = onOpenAsPage, onOpenOther = onOpenOther,
                modifier = Modifier.size(400.dp, 600.dp),
            )
        }
        rule.waitUntil(5_000) { state.content !is FileContent.Opening }
        rule.waitForIdle()
    }

    private fun text(s: String, type: String? = "text/plain", viewOnly: Boolean = false) =
        Result.success(OpenedFile(s.toByteArray(), type, viewOnly))

    @Test
    fun nothingFetchedWithoutAPreview() {
        show("/p/report.pdf", { error("must not read") })
        assertEquals(0, reads)
        rule.onNodeWithText("No preview for this file").assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Use the options below to send it on, save a copy or open it in another app.").assertExists()
        rule.onNodeWithText("Send to…").assertExists()
        rule.onNodeWithText("Save a copy").assertExists()
        rule.onNodeWithText("Open in…").assertExists()
    }

    @Test
    fun aPicture() {
        show("/p/photo.png", { Result.success(OpenedFile(byteArrayOf(1, 2, 3), "image/png", false)) }, decode = { ImageBitmap(20, 10) })
        rule.onNodeWithContentDescription("photo.png").assertExists()
        rule.onNodeWithText("Pinch to zoom. Double-tap to fit.").assertExists()
        assertEquals("image/png", transfer.servedType)
    }

    @Test
    fun pinchZoomsAndDoubleTapFits() {
        show("/p/photo.jpg", { Result.success(OpenedFile(byteArrayOf(1), null, false)) }, decode = { ImageBitmap(40, 40) })
        val picture = rule.onNodeWithTag(PictureTag, useUnmergedTree = true)
        picture.performTouchInput {
            pinch(center - Offset(10f, 0f), center - Offset(150f, 0f), center + Offset(10f, 0f), center + Offset(150f, 0f))
        }
        rule.waitForIdle()
        assertTrue(state.zoom > 1.5f, "pinching out zooms in, was ${state.zoom}")
        assertTrue(state.zoom <= 8f)
        // A drag moves it, but no further than the zoomed picture reaches.
        picture.performTouchInput { swipe(center, center + Offset(5000f, 0f)) }
        rule.waitForIdle()
        val box = picture.getBoundsInRoot()
        val side = minOf(box.right - box.left, box.bottom - box.top).value * 1f
        assertTrue(state.pan.x > 0f)
        assertTrue(state.pan.x <= (side * state.zoom - (box.right - box.left).value) / 2f + 1f)
        // Zoom never passes 8x.
        repeat(4) {
            picture.performTouchInput {
                pinch(center - Offset(5f, 0f), center - Offset(150f, 0f), center + Offset(5f, 0f), center + Offset(150f, 0f))
            }
        }
        rule.waitForIdle()
        assertEquals(8f, state.zoom)
        picture.performTouchInput { doubleClick() }
        rule.waitForIdle()
        assertEquals(1f, state.zoom)
        assertEquals(Offset.Zero, state.pan)
    }

    @Test
    fun openingWhileReading() {
        val gate = kotlinx.coroutines.CompletableDeferred<Result<OpenedFile>>()
        transfer = transferFor("a.txt")
        rule.setContent {
            state = rememberFileViewState("/p/a.txt", { gate.await() }, { null }, { { } }, transfer)
            FileView(state, transfer, testLook, TroubleSteps(), null, { _, _ -> }, {}, {}, null, null, Modifier.size(400.dp, 600.dp))
        }
        rule.onNodeWithText("Opening…").assertExists()
        gate.complete(text("ready"))
        rule.waitUntil(5_000) { state.content is FileContent.Text }
        rule.onNodeWithText("Opening…").assertDoesNotExist()
        rule.onNodeWithText("ready").assertExists()
    }

    @Test
    fun aPictureThatWontDecodeFallsToText() {
        show("/p/odd.PNG", { Result.success(OpenedFile("not really a picture".toByteArray(), null, false)) }, decode = { null })
        rule.onNodeWithText("not really a picture").assertExists()
    }

    @Test
    fun aZeroByteMeansNoPreview() {
        show("/p/blob", { Result.success(OpenedFile(byteArrayOf(65, 0, 66), "application/octet-stream", false)) })
        assertEquals(1, reads)
        rule.onNodeWithText("No preview for this file").assertExists()
    }

    @Test
    fun plainTextWithNumbersTabsAndWrapping() {
        val long = "word ".repeat(80).trim()
        show("/p/notes.txt", { text("first\n\tindented\n\n$long\n") })
        rule.onNodeWithText("1").assertExists()
        rule.onNodeWithText("4").assertExists()
        rule.onNodeWithText("5").assertDoesNotExist()
        rule.onNodeWithText("first").assertExists()
        rule.onNodeWithText("    indented").assertExists()
        val one = rule.onNodeWithText("first").getBoundsInRoot()
        val wrapped = rule.onNodeWithText(long).getBoundsInRoot()
        assertTrue(wrapped.bottom - wrapped.top > (one.bottom - one.top) * 2, "a long line wraps")
        // Numbers line up on the right edge.
        val n1 = rule.onNodeWithText("1").getBoundsInRoot()
        val n4 = rule.onNodeWithText("4").getBoundsInRoot()
        assertEquals(n1.right, n4.right)
        // The empty line still has its height.
        val n3 = rule.onNodeWithText("3").getBoundsInRoot()
        assertTrue(n3.bottom - n3.top > 0.dp)
        rule.onNodeWithText("Only the first 512 KB is shown.").assertDoesNotExist()
    }

    @Test
    fun cutOff() {
        val line = "x".repeat(999) + "\n"
        val body = line.repeat(600) // 600,000 bytes
        show("/p/big.log", { text(body) })
        val preview = (state.content as FileContent.Text).preview
        assertTrue(preview.cutOff)
        rule.onNodeWithTag(SourceListTag).performScrollToIndex(preview.lines.size)
        rule.onNodeWithText("Only the first 512 KB is shown.").assertExists()
    }

    private fun markdownOpensOnSourceAndSwitches(path: String) {
        val body = (1..200).joinToString("\n") { "Line $it" }
        show(path, { text(body, "text/markdown") })
        rule.onNodeWithText("Source").assertIsSelected().assert(hasRole(Role.Tab))
        rule.onNodeWithText("Reading").assertIsNotSelected().assert(hasRole(Role.Tab))
        rule.onNodeWithText("Line 1").assertExists()
        rule.onNodeWithTag(SourceListTag).performScrollToIndex(120)
        rule.waitForIdle()
        rule.onNodeWithText("Reading").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Reading").assertIsSelected()
        rule.onNodeWithText("Reading item 0", substring = true).assertExists()
        rule.onNodeWithTag(ReadingListTag).performScrollToIndex(40)
        rule.waitForIdle()
        rule.onNodeWithText("Source").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Line 121").assertExists()
        assertEquals(120, state.sourceList.firstVisibleItemIndex)
        rule.onNodeWithText("Reading").performClick()
        rule.waitForIdle()
        assertEquals(40, state.readingList.firstVisibleItemIndex)
        rule.onNodeWithText("Reading item 40", substring = true).assertExists()
    }

    @Test
    fun markdownLowerCase() = markdownOpensOnSourceAndSwitches("/p/notes.md")

    @Test
    fun markdownLongUpperCase() = markdownOpensOnSourceAndSwitches("/p/NOTES.MarkDown")

    @Test
    fun plainTextHasNoSwitch() {
        show("/p/a.txt", { text("hello") })
        rule.onNodeWithText("Source").assertDoesNotExist()
        rule.onNodeWithText("Reading").assertDoesNotExist()
    }

    @Test
    fun viewOnlyHasNoBar() {
        show("/p/plan.md", { text("# Plan", viewOnly = true) })
        rule.onNodeWithText("Written by an agent. You can read it here, but it can't be copied or sent.").assertExists()
        rule.onNodeWithText("Send to…").assertDoesNotExist()
        rule.onNodeWithText("Save a copy").assertDoesNotExist()
    }

    // Change 1: the bar waits until the file has opened.

    private fun showGated(path: String): kotlinx.coroutines.CompletableDeferred<Result<OpenedFile>> {
        val gate = kotlinx.coroutines.CompletableDeferred<Result<OpenedFile>>()
        transfer = transferFor(path.substringAfterLast('/'))
        rule.setContent {
            state = rememberFileViewState(path, { reads++; gate.await() }, { null }, { { } }, transfer)
            FileView(state, transfer, testLook, TroubleSteps(), null, { _, _ -> }, {}, {}, null, null, Modifier.size(400.dp, 600.dp))
        }
        rule.waitForIdle()
        return gate
    }

    private fun assertNoBar() {
        rule.onNodeWithTag(BarRuleTag, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Send to…").assertDoesNotExist()
        rule.onNodeWithText("Save a copy").assertDoesNotExist()
        rule.onNodeWithText("Open in…").assertDoesNotExist()
    }

    @Test
    fun noBarWhileAnOrdinaryFileOpensThenTheBarAppears() {
        val gate = showGated("/p/a.txt")
        rule.onNodeWithText("Opening…").assertExists()
        assertTrue(state.content is FileContent.Opening)
        assertNoBar()
        gate.complete(text("ready"))
        rule.waitUntil(5_000) { state.content is FileContent.Text }
        rule.waitForIdle()
        rule.onNodeWithTag(BarRuleTag, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Send to…").assertExists()
        rule.onNodeWithText("Save a copy").assertExists()
        rule.onNodeWithText("Open in…").assertExists()
    }

    @Test
    fun noBarWhileAViewOnlyFileOpensNorAfter() {
        val gate = showGated("/p/plan.md")
        rule.onNodeWithText("Opening…").assertExists()
        assertNoBar()
        gate.complete(text("# Plan", viewOnly = true))
        rule.waitUntil(5_000) { state.content is FileContent.Text }
        rule.waitForIdle()
        rule.onNodeWithText("Written by an agent. You can read it here, but it can't be copied or sent.").assertExists()
        assertNoBar()
    }

    @Test
    fun noBarWhileReopeningOnRetry() {
        var first = true
        val gate = kotlinx.coroutines.CompletableDeferred<Result<OpenedFile>>()
        transfer = transferFor("a.txt")
        rule.setContent {
            state = rememberFileViewState("/p/a.txt", {
                if (first) { first = false; Result.failure(refused(null, 0, reached = false, message = "Timed out")) } else gate.await()
            }, { null }, { { } }, transfer)
            FileView(state, transfer, testLook, TroubleSteps(), null, { _, _ -> }, {}, {}, null, null, Modifier.size(400.dp, 600.dp))
        }
        rule.waitUntil(5_000) { state.content is FileContent.Problem }
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(5_000) { state.content is FileContent.Opening }
        rule.waitForIdle()
        assertNoBar()
        gate.complete(text("back again"))
        rule.waitUntil(5_000) { state.content is FileContent.Text }
        rule.waitForIdle()
        rule.onNodeWithText("Send to…").assertExists()
    }

    @Test
    fun tooBigWithDownloadIt() {
        show("/p/huge.txt", { Result.failure(refused("oversized", 413, size = 50L shl 20, max = 10L shl 20)) })
        rule.onNodeWithText("This file is too big to open here").assertExists()
        rule.onNodeWithText("It's 50.0 MB. Files up to 10.0 MB open here.").assertExists()
        // No bar while there's a problem and nothing is downloading.
        rule.onNodeWithText("Send to…").assertDoesNotExist()
        rule.onNodeWithText("Download it").assert(hasRole(Role.Button)).performClick()
        rule.waitUntil(5_000) { transfer.state is TransferState.Done }
        rule.waitForIdle()
        assertEquals(1, fetches)
        rule.onNodeWithText("4 B downloaded").assertExists()
        rule.onNodeWithText("Send to…").assertExists()
    }

    @Test
    fun tooBigWithoutDownloadItWhenViewOnly() {
        show("/p/huge.txt", { Result.failure(refused("oversized", 413, size = 50L shl 20, max = 10L shl 20, viewOnly = true)) })
        rule.onNodeWithText("This file is too big to open here").assertExists()
        rule.onNodeWithText("Download it").assertDoesNotExist()
    }

    @Test
    fun tooBigForDownloadsToo() {
        show("/p/huge.txt", { Result.failure(refused("oversized", 413, size = 3L shl 30, max = 2L shl 30)) })
        rule.onNodeWithText("This file can't be downloaded").assertExists()
        rule.onNodeWithText("It's 3.0 GB, and downloads stop at 2.0 GB.").assertExists()
        rule.onNodeWithText("Download it").assertDoesNotExist()
    }

    @Test
    fun tooBigWithoutNumbers() {
        show("/p/huge.txt", { Result.failure(refused("oversized", 413)) })
        rule.onNodeWithText("This file is too big to open here").assertExists()
        rule.onNodeWithText("It's more than this app can open.").assertExists()
        rule.onNodeWithText("Download it").assertExists()
    }

    @Test
    fun retry() {
        var first = true
        show("/p/a.txt", {
            if (first) { first = false; Result.failure(refused(null, 0, reached = false, message = "Timed out")) } else text("back again")
        })
        rule.onNodeWithText("The server didn't answer").assertExists()
        rule.onNodeWithText("Timed out").assertExists()
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(5_000) { state.content is FileContent.Text }
        rule.onNodeWithText("back again").assertExists()
        assertEquals(2, reads)
    }

    @Test
    fun goneFileHasNoBackUp() {
        show("/p/a.txt", { Result.failure(refused("nothing_there", 404)) })
        rule.onNodeWithText("This file is no longer there").assertExists()
        rule.onNodeWithText("Back up one level").assertDoesNotExist()
        rule.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test
    fun reallyAFolder() {
        show("/p/src", { Result.failure(refused("folder_not_file")) })
        rule.onNodeWithText("This turned out to be a folder").assertExists()
        rule.onNodeWithText("View as folder").performClick()
        assertEquals(listOf("/p/src"), openedOther)
    }

    @Test
    fun reallyAFolderWithNoWayToOpenIt() {
        show("/p/src", { Result.failure(refused("folder_not_file")) }, onOpenOther = null)
        rule.onNodeWithText("View as folder").assertDoesNotExist()
    }

    @Test
    fun oldFolderCodeIsUnknown() {
        show("/p/src", { Result.failure(refused("is_dir", 400, message = "Old folder kind")) })
        rule.onNodeWithText("This turned out to be a folder").assertDoesNotExist()
        rule.onNodeWithText("View as folder").assertDoesNotExist()
        rule.onNodeWithText("Old folder kind").assertExists()
    }

    @Test
    fun newCodesInTheViewer() {
        show("/p/.env", { Result.failure(refused("opening_refused", 403)) })
        rule.onNodeWithText("No permission to read this").assertExists()
    }

    @Test
    fun webPageButton() {
        show("/p/index.html", { text("<html></html>", "text/html") }, onOpenAsPage = { pageOpened++ })
        val button = rule.onNodeWithText("View as a web page")
        button.assert(hasRole(Role.Button))
        val top = button.getBoundsInRoot().top
        assertTrue(top <= rule.onNodeWithText("<html></html>").getBoundsInRoot().top)
        button.performClick()
        assertEquals(1, pageOpened)
    }

    @Test
    fun noWebPageButtonOtherwise() {
        show("/p/index.html", { text("<html></html>", "text/html") })
        rule.onNodeWithText("View as a web page").assertDoesNotExist()
    }

    @Test
    fun handOffFromTheBar() {
        show("/p/a.txt", { text("hello") })
        rule.onNodeWithText("Save a copy").performClick()
        rule.waitUntil(5_000) { handed.isNotEmpty() }
        assertEquals(HandOff.Save, handed.single().first)
        assertEquals("a.txt", handed.single().second.name)
        assertEquals("text/plain", handed.single().second.type)
    }
}

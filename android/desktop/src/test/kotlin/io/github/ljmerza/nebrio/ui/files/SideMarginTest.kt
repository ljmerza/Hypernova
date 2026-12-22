package io.github.ljmerza.nebrio.ui.files

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.ljmerza.nebrio.data.files.FetchResult
import io.github.ljmerza.nebrio.data.files.FileTransfer
import io.github.ljmerza.nebrio.data.files.FolderPage
import io.github.ljmerza.nebrio.data.files.FolderRow
import io.github.ljmerza.nebrio.data.files.OpenedFile
import io.github.ljmerza.nebrio.data.files.TransferState
import org.junit.Rule
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** Change 3: the room at the sides of the screen is the host's `look.side`, not a fixed 16 dp. */
class SideMarginTest {
    @get:Rule
    val rule = createComposeRule()

    private val sides = listOf(12.dp, 24.dp)
    private var look by mutableStateOf(testLook)

    private val folder = Files.createTempDirectory("side").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun near(expected: Dp, actual: Dp, what: String) =
        assertTrue(abs(expected.value - actual.value) < 0.6f, "$what: expected $expected, was $actual")

    /** Runs [check] once for each side margin, changing the host's look in place. */
    private fun forEachSide(check: (Dp) -> Unit) {
        for (side in sides) {
            look = testLook.copy(side = side)
            rule.waitForIdle()
            check(side)
        }
    }

    private fun showFolder(list: suspend (String) -> Result<FolderPage>) {
        rule.setContent {
            val state = rememberFolderState("/home", "/home", list)
            FilesBrowser(state, look, 0L, TroubleSteps(), {}, Modifier.size(400.dp, 800.dp))
        }
        rule.waitForIdle()
    }

    @Test
    fun aFolderRowsNameStartsAtTheSideAndItsTouchTargetSpansTheWidth() {
        val page = FolderPage("/home", listOf(FolderRow("src", "/home/src", true, 0, 0, null, null)), false, 1)
        showFolder { Result.success(page) }
        forEachSide { side ->
            near(side, rule.onNodeWithText("src/", useUnmergedTree = true).getBoundsInRoot().left, "name at $side")
            val row = rule.onNodeWithContentDescription("Folder src").getBoundsInRoot()
            near(0.dp, row.left, "row's left at $side")
            near(400.dp, row.right, "row's right at $side")
        }
    }

    @Test
    fun aProblemsHeadingStartsAtTheSide() {
        showFolder { Result.failure(refused(null, 502, message = "Bad gateway")) }
        forEachSide { side ->
            near(side, rule.onNodeWithText("The server didn't answer").getBoundsInRoot().left, "heading at $side")
            near(side, rule.onNodeWithText("Bad gateway").getBoundsInRoot().left, "reason at $side")
        }
    }

    private fun showFile(path: String, body: String, onOpenAsPage: (() -> Unit)? = null) {
        val transfer = FileTransfer(scope, path.substringAfterLast('/'), null, folder, { target, _, _, onProgress ->
            target.writeText("copy"); onProgress(4, 4); Result.success(FetchResult(4, null))
        })
        lateinit var state: FileViewState
        rule.setContent {
            state = rememberFileViewState(
                path, { Result.success(OpenedFile(body.toByteArray(), "text/plain", false)) }, { null },
                { { item { BasicText("Reading") } } }, transfer,
            )
            FileView(
                state, transfer, look, TroubleSteps(), null,
                onHandOff = { _, _ -> }, onOpenSaved = {}, onClearNote = {},
                onOpenAsPage = onOpenAsPage, onOpenOther = null,
                modifier = Modifier.size(400.dp, 600.dp),
            )
        }
        rule.waitUntil(5_000) { state.content !is FileContent.Opening }
        rule.waitForIdle()
    }

    @Test
    fun aSourceLinesNumberStartsAtTheSideAndItsCodeEndsAtTheSide() {
        showFile("/p/notes.txt", "hello")
        forEachSide { side ->
            near(side, rule.onNodeWithText("1", useUnmergedTree = true).getBoundsInRoot().left, "number at $side")
            near(400.dp - side, rule.onNodeWithText("hello", useUnmergedTree = true).getBoundsInRoot().right, "code's end at $side")
        }
    }

    @Test
    fun theSwitchAndThePageButtonLineUpWithTheSide() {
        showFile("/p/read.md", "# Hi", onOpenAsPage = {})
        forEachSide { side ->
            near(side, rule.onNodeWithText("Source", useUnmergedTree = true).getBoundsInRoot().left, "Source tab's words at $side")
            near(side, rule.onNodeWithText("View as a web page", useUnmergedTree = true).getBoundsInRoot().left, "page button's words at $side")
        }
    }

    @Test
    fun aSideSmallerThanAButtonsInnerSpacePutsTheButtonAtTheEdge() {
        showFile("/p/read.md", "# Hi", onOpenAsPage = {})
        for (side in listOf(0.dp, 4.dp)) {
            look = testLook.copy(side = side)
            rule.waitForIdle()
            near(0.dp, rule.onNodeWithText("View as a web page").getBoundsInRoot().left, "page button at $side")
            near(12.dp, rule.onNodeWithText("Source", useUnmergedTree = true).getBoundsInRoot().left, "Source tab's words at $side")
            near(side, rule.onNodeWithText("1", useUnmergedTree = true).getBoundsInRoot().left, "number at $side")
        }
    }

    @Test
    fun theTransferBarsWordsStartAtTheSide() {
        val transfer = FileTransfer(scope, "report.txt", "text/plain", folder, { target, _, _, onProgress ->
            target.writeBytes(ByteArray(2048)); onProgress(2048, 2048); Result.success(FetchResult(2048, null))
        })
        rule.setContent {
            TransferBar(transfer, look, null, HandOff.entries.toSet(), { _, _ -> }, {}, {}, Modifier.width(360.dp))
        }
        transfer.start()
        rule.waitUntil(5_000) { transfer.state is TransferState.Done }
        rule.waitForIdle()
        forEachSide { side ->
            near(side, rule.onNodeWithText("2.0 KB downloaded").getBoundsInRoot().left, "bar's words at $side")
        }
    }
}

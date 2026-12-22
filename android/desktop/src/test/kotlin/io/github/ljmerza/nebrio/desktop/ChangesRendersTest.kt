package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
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
import androidx.compose.ui.input.key.Key
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.SidePane
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What changed in the side pane, drawn at three window sizes in desktop/build/renders (changes-*.png), for someone to look at. The data is invented. */
@OptIn(ExperimentalTestApi::class)
class ChangesRendersTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val mine = "Stream invoice exports instead of buffering"

    private fun file(path: String, standing: String, plus: Int, minus: Int) =
        JSONObject().put("location", path).put("standing", standing).put("plusLines", plus).put("minusLines", minus).put("editedHere", true)

    private val longName = "src/billing/invoices/exports/stream/InvoiceExportStreamWriterWithBackpressure.kt"
    private val patch = """
        @@ -41,9 +41,14 @@ class InvoiceExporter(private val rows: RowSource) {
             private val out: Sink = Sink.open()
        -    fun export(all: List<Invoice>): ByteArray {
        -        val buffer = ByteArrayOutputStream()
        -        all.forEach { buffer.write(render(it)) }
        -        return buffer.toByteArray()
        +    suspend fun export(all: Flow<Invoice>) {
        +        // Written as they arrive, so a month of invoices is never in memory at once, and a slow reader holds the producer back instead of the heap growing.
        +        all.collect { invoice ->
        +            out.write(render(invoice))
        +            if (out.pending > HIGH_WATER) out.drain()
        +        }
        +        out.close()
             }
        @@ -88,3 +93,3 @@ class InvoiceExporter(private val rows: RowSource) {
             companion object {
        -        const val HIGH_WATER = 1 shl 20
        +        const val HIGH_WATER = 4 shl 20
             }
    """.trimIndent() + "\n"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(session("s1", state = "resting", title = mine) { put("workspaceName", "ledgerline").put("workFolder", "/home/dev/ledgerline").put("llm", "claude-opus") }),
        )
        d.ok("GET", "/api/chats/s1/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
        d.ok(
            "GET", "/api/chats/s1/git-status",
            JSONObject().put(
                "gitStatus",
                JSONObject().put("isRepo", true).put("headName", "feature/stream-exports").put("reach", "chat").put("plusTotal", 187).put("minusTotal", 41).put("uncommitted", 5)
                    .put(
                        "documents",
                        JSONArray(
                            listOf(
                                file(longName, "M", 120, 31), file("src/billing/invoices/InvoiceExporter.kt", "M", 38, 6),
                                file("src/billing/invoices/exports/Sink.kt", "A", 21, 0), file("README.md", "M", 6, 4), file("docs/exports.md", "D", 0, 12),
                            ),
                        ),
                    ),
            ),
        )
        d.on("GET", "/api/chats/s1/git-status/patch") { json(200, JSONObject().put("patch", patch)) }
        DesktopRig.main {
            shell.side.set(SideWidth.DEFAULT)
            SidePane.close()
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(byKey: Boolean = false) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(mine)
        waitForIdle()
        if (byKey) {
            onRoot().performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.I); keyUp(Key.CtrlLeft) }
        } else {
            val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
            until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
            onNode(hasContentDescription(said, substring = true)).performClick()
        }
        waitForIdle()
        onNodeWithText(DesktopStrings.getString(Str.session_sheet_title)).performClick()
        waitForIdle()
        until("the line to What changed") { onAllNodes(hasText("5 files touched")).fetchSemanticsNodes().isNotEmpty() }
        onNode(hasText("5 files touched")).performScrollTo().performClick()
        waitForIdle()
        until("the files") { onAllNodes(hasText("InvoiceExporter.kt")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.pick() {
        onNodeWithText("InvoiceExporter.kt").performClick()
        until("its lines") { onAllNodes(hasText("out.close()", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun wide() = runDesktopComposeUiTest(1600, 900) {
        up()
        render("changes-wide-list")
        pick()
        val file = render("changes-wide-lines")
        assertTrue(file.length() > 0)
    }

    @Test fun wideWithTheSheetInTheSamePane() = runDesktopComposeUiTest(1600, 900) {
        val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(mine)
        until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(said, substring = true)).performClick()
        waitForIdle()
        render("changes-wide-sheet")
    }

    @Test fun ordinary() = runDesktopComposeUiTest(1200, 800) {
        up()
        render("changes-ordinary-list")
        pick()
        render("changes-ordinary-lines")
    }

    @Test fun narrow() = runDesktopComposeUiTest(600, 700) {
        up(byKey = true)
        render("changes-narrow-list")
        pick()
        render("changes-narrow-lines")
    }

    @Test fun theListBesideTheLinesInABigWindow() = runDesktopComposeUiTest(2100, 900) {
        up()
        onNodeWithContentDescription("Drag to change the width").performMouseInput {
            val from = center
            moveTo(from)
            press()
            moveTo(Offset(from.x - 330f, from.y))
            release()
        }
        waitForIdle()
        pick()
        render("changes-twopanes-2100")
    }
}

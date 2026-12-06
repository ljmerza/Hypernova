package com.prudnikweb.hypernova.ui.screens

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.FileRefused
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.files.FilesWords
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.FolderRow
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.files.Refusal
import com.prudnikweb.hypernova.data.files.RowLock
import com.prudnikweb.hypernova.ui.files.DocumentViewer
import com.prudnikweb.hypernova.ui.files.DocumentsScreen
import com.prudnikweb.hypernova.ui.session.TranscriptPost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The phone's frame around the shared folder browser and file view (ui/files/FilesHost.kt) over a scripted hub: into a folder and
 * back up, a file opened, and what's the phone's own: its pictures, the share sheet, the Settings and project links. What the views
 * do by themselves is tested in :desktop (data/files, ui/files).
 */
@RunWith(RobolectricTestRunner::class)
class FilesScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private var backs = 0

    private companion object {
        const val ROOT = "/home/owner/projects/hypernova"
    }

    @Before fun setUp() = resetPrefs()

    private fun row(name: String, dir: Boolean = false, size: Long = 0, lock: RowLock? = null, agoMin: Long = 3) =
        FolderRow(name, "$ROOT/$name", dir, size, Samples.NOW - agoMin * 60_000L, if (dir) null else "text/plain", lock)

    private fun refused(status: Int, code: String, message: String, projectsRoot: String? = null, setting: String? = null, size: Long? = null, max: Long? = null, viewOnly: Boolean = false, reached: Boolean = true) =
        FileRefused(Refusal(message, status, code, reached, size, max, projectsRoot, setting, viewOnly))

    private fun hub(): FeatureHub = FeatureHub().apply {
        listings = { path ->
            when (path) {
                ROOT -> Result.success(FolderPage(ROOT, listOf(row("src", dir = true), row(".env", size = 23, lock = RowLock.Secret), row("README.md", size = 1_250), row("notes.txt", size = 8, agoMin = 90)), cutShort = true, total = 120))
                "$ROOT/src" -> Result.success(FolderPage(path, listOf(FolderRow("parser.ts", "$ROOT/src/parser.ts", false, 512, Samples.NOW - 60_000L, "text/plain")), false, 1))
                else -> Result.failure(refused(403, "beyond_workspaces", "That folder is outside your projects.", projectsRoot = "/home/owner/projects", setting = "openBeyondWorkspaces"))
            }
        }
    }

    private fun files(hub: FeatureHub, root: String = ROOT) {
        rule.setContent { Harness(spy) { DocumentsScreen(hub, Screen.Documents(root, "hypernova"), onBack = { backs++ }) } }
        rule.waitForIdle()
    }

    @Test fun aFoldersRowsAndHowManyMore() {
        val hub = hub()
        files(hub)
        assertEquals(listOf("files($ROOT)"), hub.calls)
        rule.onNodeWithText("README.md", useUnmergedTree = true).assertExists()
        rule.onNode(hasContentDescription("Folder src")).assertExists()
        rule.onNode(hasContentDescription("File .env, private")).assertExists()
        rule.onNodeWithText(FilesWords.cutShort(4, 120)).assertExists()
        rule.snap("files_folder")
    }

    @Test fun intoAFolderAndBackUpThenAFileOpens() {
        val hub = hub()
        files(hub)
        rule.onNode(hasContentDescription("Folder src")).performClick()
        rule.waitForIdle()
        assertEquals("files($ROOT/src)", hub.calls.last())
        rule.onNodeWithText("parser.ts", useUnmergedTree = true).assertExists()
        rule.onNode(hasContentDescription(str(R.string.parent_folder))).performClick()
        rule.waitForIdle()
        assertEquals("files($ROOT)", hub.calls.last())
        rule.onNode(hasContentDescription(str(R.string.parent_folder))).assertDoesNotExist()
        rule.onNodeWithText("README.md", useUnmergedTree = true).performClick()
        assertEquals(listOf("file:$ROOT/README.md"), spy.opened)
        assertEquals(0, backs)
    }

    @Test fun aKeyFilesRowSaysWhyItWontOpen() {
        files(hub())
        rule.onNode(hasContentDescription("File .env, private")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(FilesWords.lockExplanation(RowLock.Secret)).assertExists()
        assertTrue("nothing opened", spy.opened.isEmpty())
    }

    @Test fun aFolderOutsideTheProjectsOffersTheSetting() {
        val hub = hub()
        hub.base.macState = hub.base.macState.copy(browseOutsideWorkspaces = false)
        files(hub, root = "/etc")
        rule.onNodeWithText(FilesWords.allowInSettings).performClick()
        assertEquals(listOf("settings:${com.prudnikweb.hypernova.ui.settings.SettingsLink.DOCUMENTS}"), spy.opened)
    }

    // ─── A file ───

    private fun viewer(hub: FeatureHub, path: String) {
        rule.setContent { Harness(spy) { DocumentViewer(hub, path, onBack = { backs++ }) } }
        rule.waitForIdle()
    }

    /** The viewer reads and decodes off the main thread, which waitForIdle doesn't wait for. */
    private fun waitForText(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aTextFileInMonoWithItsLineNumbers() {
        val hub = FeatureHub()
        hub.fileAnswer = { Result.success(OpenedFile("export const parse = (s: string) =>\n\ts.trim()\n".toByteArray(), "text/plain", false)) }
        viewer(hub, "$ROOT/src/parser.ts")
        waitForText("export const parse = (s: string) =>")
        assertEquals(listOf("file($ROOT/src/parser.ts)"), hub.calls)
        rule.onNodeWithText("    s.trim()").assertExists()
        rule.onNodeWithText(FilesWords.sendTo).assertExists()
        rule.snap("file_text")
    }

    @Test fun aFileTheServerWontShowSaysWhyWithRetry() {
        val hub = FeatureHub()
        var n = 0
        hub.fileAnswer = { if (n++ == 0) Result.failure(FileRefused(Refusal("The server isn’t answering.", 0, null, reached = false))) else Result.success(OpenedFile("back\n".toByteArray(), "text/plain", false)) }
        viewer(hub, "$ROOT/notes.txt")
        waitForText(FilesWords.retry)
        rule.onNodeWithText(FilesWords.retry).performClick()
        waitForText("back")
        assertEquals(2, hub.calls.count { it.startsWith("file(") })
    }

    @Test fun aFileWithNoPreviewIsDownloadedThenSent() {
        val hub = FeatureHub()
        hub.downloadBytes = "%PDF-1.7 not really".toByteArray()
        viewer(hub, "$ROOT/report.pdf")
        waitForText(FilesWords.noPreviewHeading)
        // Not asked for to show: there's no preview of it.
        assertTrue(hub.calls.none { it.startsWith("file(") })
        rule.snap("file_no_preview")
        rule.onNodeWithText(FilesWords.sendTo).performClick()
        rule.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); shadowOf(context as Application).peekNextStartedActivity() != null }
        assertEquals(listOf("download($ROOT/report.pdf)"), hub.calls)
        val chooser = shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/pdf", send.type)
        // Sent again: the file that's here, not downloaded twice.
        rule.onNodeWithText(FilesWords.sendTo).performClick()
        rule.waitForIdle()
        assertEquals(1, hub.calls.count { it.startsWith("download(") })
    }

    // ─── Markdown: source first, with the switch to reading ───

    private val MD = "# Handoff\n\nWhere **things** stand.\n\n- First step\n- Second step\n\n| Step | Who |\n|---|---|\n| Build | Codex |\n\n```\nnpm test\n```\n"

    private fun markdown(hub: FeatureHub = FeatureHub(), viewOnly: Boolean = false, text: String = MD) =
        hub.apply { fileAnswer = { Result.success(OpenedFile(text.toByteArray(), "text/markdown", viewOnly)) } }

    @Test fun markdownOpensOnSourceAndSwitchesToReadingAndBack() {
        viewer(markdown(), "$ROOT/PLAN.md")
        waitForText("# Handoff")
        rule.onNodeWithText("- First step").assertExists()
        rule.onNodeWithText(FilesWords.sourceTab).assertIsSelected()
        rule.onNodeWithText(FilesWords.readingTab).assertIsNotSelected()
        rule.onNodeWithText(FilesWords.sendTo).assertExists()
        rule.snap("file_markdown_raw")
        // Reading: the chat's own drawing, the marks gone.
        rule.onNodeWithText(FilesWords.readingTab).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Handoff").assertExists()
        rule.onNodeWithText("First step").assertExists()
        rule.onNodeWithText("npm test").assertExists()
        assertEquals(0, rule.onAllNodesWithText("# Handoff").fetchSemanticsNodes().size)
        rule.onNodeWithText(FilesWords.readingTab).assertIsSelected()
        rule.snap("file_markdown_formatted")
        rule.onNodeWithText(FilesWords.sourceTab).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("# Handoff").assertExists()
    }

    @Test fun openingMarkdownAgainStartsOnSourceWhateverWasChosenBefore() {
        val hub = markdown()
        var opening by mutableIntStateOf(0)
        rule.setContent { Harness(spy) { key(opening) { DocumentViewer(hub, "$ROOT/PLAN.md", onBack = {}) } } }
        waitForText("# Handoff")
        rule.onNodeWithText(FilesWords.readingTab).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(FilesWords.readingTab).assertIsSelected()
        opening++
        rule.waitForIdle()
        waitForText("# Handoff")
        rule.onNodeWithText(FilesWords.sourceTab).assertIsSelected()
    }

    @Test fun aLongDocumentScrollsToItsEndInBothViewsAndDrawsOnlyWhatsInView() {
        val long = (1..4000).joinToString("\n\n") { "## Part $it\n\nWhat part $it says." }
        viewer(markdown(text = long), "$ROOT/LONG.md")
        waitForText("## Part 1")
        // A list, not one long column: the far end isn't drawn until it's scrolled to.
        rule.onNodeWithText(FilesWords.readingTab).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Part 1").assertExists()
        assertEquals(0, rule.onAllNodesWithText("Part 4000").fetchSemanticsNodes().size)
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Part 4000"))
        rule.onNodeWithText("Part 4000").assertExists()
        assertEquals(0, rule.onAllNodesWithText("Part 1").fetchSemanticsNodes().size)
        // The other view keeps its own place, at the top; back here is still at the end.
        rule.onNodeWithText(FilesWords.sourceTab).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("## Part 1").assertExists()
        rule.onNodeWithText(FilesWords.readingTab).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Part 4000").assertExists()
    }

    @Test fun anAgentsPlanIsForReadingOnly() {
        val hub = markdown(viewOnly = true)
        viewer(hub, "/home/owner/.codex/plans/handoff.md")
        waitForText("# Handoff")
        rule.onNodeWithText(FilesWords.sourceTab).assertIsSelected()
        rule.onNodeWithText(FilesWords.viewOnlyNote).assertExists()
        for (s in listOf(FilesWords.sendTo, FilesWords.saveACopy, FilesWords.openIn)) assertEquals(0, rule.onAllNodesWithText(s).fetchSemanticsNodes().size)
        rule.snap("file_agent_plan")
        rule.onNodeWithText(FilesWords.readingTab).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Handoff").assertExists()
        assertEquals(0, rule.onAllNodesWithText(FilesWords.sendTo).fetchSemanticsNodes().size)
        assertTrue(hub.calls.none { it.startsWith("download(") })
    }

    @Test fun aPlanTooLargeToShowOffersNoDownload() {
        val hub = FeatureHub()
        hub.fileAnswer = { Result.failure(refused(413, "too_large", "Too large.", size = 30_000_000, max = 20_971_520, viewOnly = true)) }
        viewer(hub, "/home/owner/.codex/plans/huge.md")
        waitForText("This file is too big to open here")
        assertEquals(0, rule.onAllNodesWithText(FilesWords.downloadIt).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText(FilesWords.sourceTab).fetchSemanticsNodes().size)
    }

    @Test fun aFileTooLargeToShowStillOffersADownload() {
        val hub = FeatureHub()
        hub.fileAnswer = { Result.failure(refused(413, "too_large", "Too large.", size = 30_000_000, max = 20_971_520)) }
        viewer(hub, "$ROOT/huge.md")
        waitForText(FilesWords.downloadIt)
    }

    @Test fun aPlansRowOpensFromASessionWhoseFolderIsClosed() {
        val closed = Samples.session("s-closed", "Outside", com.prudnikweb.hypernova.data.ChatState.Resting, 0).copy(canOpenFolder = false)
        val hub = DemoStation(sessions = listOf(closed), approvals = emptyMap(), transcripts = emptyMap())
        val plan = Post.Call("t1", "Read", "handoff.md", location = "/home/owner/.codex/plans/handoff.md")
        val other = Post.Call("t2", "Read", "main.ts", location = "/home/owner/work/main.ts")
        rule.setContent {
            Harness(spy) {
                androidx.compose.foundation.layout.Column {
                    TranscriptPost(hub, "s-closed", plan, Modifier)
                    TranscriptPost(hub, "s-closed", other, Modifier)
                }
            }
        }
        rule.waitForIdle()
        // A tool row's words are one line, "Read(main.ts)".
        rule.onNodeWithText("Read(main.ts)", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), spy.opened)
        rule.onNodeWithText("Read(handoff.md)", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("file:/home/owner/.codex/plans/handoff.md"), spy.opened)
    }
}

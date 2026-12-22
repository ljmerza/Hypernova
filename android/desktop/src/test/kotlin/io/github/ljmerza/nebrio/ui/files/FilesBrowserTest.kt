package io.github.ljmerza.nebrio.ui.files

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import io.github.ljmerza.nebrio.data.files.FilesWords
import io.github.ljmerza.nebrio.data.files.FolderPage
import io.github.ljmerza.nebrio.data.files.FolderRow
import io.github.ljmerza.nebrio.data.files.FolderState
import io.github.ljmerza.nebrio.data.files.RowLock
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilesBrowserTest {
    @get:Rule
    val rule = createComposeRule()

    private val now = 1_700_000_000_000L

    private fun row(path: String, folder: Boolean = false, size: Long = 0, changedAt: Long = 0, lock: RowLock? = null) =
        FolderRow(path.substringAfterLast('/'), path, folder, size, changedAt, null, lock)

    private val home = FolderPage(
        "/home",
        listOf(
            row("/home/src", folder = true),
            row("/home/keys", folder = true, lock = RowLock.KeyFolder),
            row("/home/out", folder = true, lock = RowLock.LeadsOutside),
            row("/home/a.txt", size = 12_700, changedAt = now - 3 * 60_000),
            row("/home/b.bin", size = 512),
            row("/home/.env", lock = RowLock.Secret),
        ),
        cutShort = false,
        total = 6,
    )

    /** Answers by path; a path in [hanging] waits for its deferred. */
    private inner class Server {
        val pages = mutableMapOf<String, Result<FolderPage>>()
        val hanging = mutableMapOf<String, CompletableDeferred<Result<FolderPage>>>()
        val asked = mutableListOf<String>()
        suspend fun list(path: String): Result<FolderPage> {
            asked += path
            hanging[path]?.let { return it.await() }
            return pages[path] ?: Result.success(FolderPage(path, emptyList(), false, 0))
        }
    }

    private lateinit var state: FolderState
    private val opened = mutableListOf<String>()

    private fun show(server: Server, root: String = "/home", start: String = "/home", steps: TroubleSteps = TroubleSteps()) {
        rule.setContent {
            state = rememberFolderState(root, start) { server.list(it) }
            FilesBrowser(state, testLook, now, steps, { opened += it }, Modifier.size(400.dp, 800.dp))
        }
        rule.waitForIdle()
    }

    @Test
    fun rowsInOrderWithLinesAndDescriptions() {
        val server = Server().apply { pages["/home"] = Result.success(home) }
        show(server)
        val descriptions = listOf(
            "Folder src",
            "Folder keys, private",
            "Folder out, link to outside",
            "File a.txt, 12.4 KB, changed 3 min ago",
            "File b.bin, 512 B",
            "File .env, private",
        )
        var lastTop = -1f
        for (d in descriptions) {
            val node = rule.onNodeWithContentDescription(d)
            node.assertExists().assertHasClickAction().assert(hasRole(Role.Button))
            val top = node.getBoundsInRoot().top.value
            assertTrue(top > lastTop, "$d should come after the row before it")
            lastTop = top
        }
        for (d in descriptions) rule.onNodeWithContentDescription(d).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("src/").assertExists()
        rule.onNodeWithText("keys/").assertExists()
        rule.onNodeWithText("a.txt").assertExists()
        rule.onNodeWithText("12.4 KB, 3 min ago").assertExists()
        rule.onNodeWithText("512 B").assertExists()
        rule.onNodeWithText("Link to outside").assertExists()
        // An unlocked folder has no line.
        rule.onNodeWithText("Folder src").assertDoesNotExist()
        rule.onNodeWithText(FilesWords.opening).assertDoesNotExist()
    }

    @Test
    fun firstLoadShowsOpening() {
        val server = Server().apply { hanging["/home"] = CompletableDeferred() }
        show(server)
        rule.onNodeWithText("Opening…").assertExists()
        server.hanging["/home"]!!.complete(Result.success(home))
        rule.waitForIdle()
        rule.onNodeWithText("Opening…").assertDoesNotExist()
        rule.onNodeWithText("src/").assertExists()
    }

    @Test
    fun tappingEachKindOfRow() {
        val server = Server().apply { pages["/home"] = Result.success(home) }
        show(server)
        rule.onNodeWithContentDescription("File a.txt, 12.4 KB, changed 3 min ago").performClick()
        assertEquals(listOf("/home/a.txt"), opened)
        rule.onNodeWithContentDescription("File .env, private").performClick()
        rule.onNodeWithText(FilesWords.holdsSecretsLine).assertExists()
        assertEquals(listOf("/home/a.txt"), opened)
        rule.onNodeWithContentDescription("Folder src").performClick()
        rule.waitForIdle()
        assertEquals(listOf("/home", "/home/src"), server.asked)
        assertEquals("/home/src", state.path)
        assertTrue(!state.atRoot)
    }

    @Test
    fun lockedExplanationOpensMovesAndCloses() {
        val server = Server().apply { pages["/home"] = Result.success(home) }
        show(server)
        val keyLine = "This folder holds sign-in details or private data, so it can't be opened here."
        val outsideLine = "This link goes somewhere this app doesn't open."
        rule.onNodeWithContentDescription("Folder keys, private").performClick()
        rule.onNodeWithText(keyLine).assertExists()
        // Directly under its row.
        val rowBottom = rule.onNodeWithContentDescription("Folder keys, private").getBoundsInRoot().bottom
        val lineTop = rule.onNodeWithText(keyLine).getBoundsInRoot().top
        assertTrue(lineTop >= rowBottom)
        assertTrue(lineTop < rule.onNodeWithContentDescription("Folder out, link to outside").getBoundsInRoot().top)
        // A second tap closes it.
        rule.onNodeWithContentDescription("Folder keys, private").performClick()
        rule.onNodeWithText(keyLine).assertDoesNotExist()
        // Moves to another locked row.
        rule.onNodeWithContentDescription("Folder keys, private").performClick()
        rule.onNodeWithContentDescription("Folder out, link to outside").performClick()
        rule.onNodeWithText(keyLine).assertDoesNotExist()
        rule.onNodeWithText(outsideLine).assertExists()
        // Closes when the folder changes.
        rule.runOnIdle { state.open("/home/src") }
        rule.waitForIdle()
        rule.onNodeWithText(outsideLine).assertDoesNotExist()
    }

    @Test
    fun oldRowsDimmedAndUntappableWhileANewFolderLoads() {
        val server = Server().apply {
            pages["/home"] = Result.success(home)
            hanging["/home/src"] = CompletableDeferred()
        }
        show(server)
        rule.onNodeWithContentDescription("File a.txt, 12.4 KB, changed 3 min ago").assertIsEnabled()
        rule.onNodeWithContentDescription("Folder src").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Opening…").assertExists()
        val file = rule.onNodeWithContentDescription("File a.txt, 12.4 KB, changed 3 min ago")
        file.assertIsNotEnabled()
        file.performClick()
        assertTrue(opened.isEmpty())
        assertTrue(rule.onNodeWithText("Opening…").getBoundsInRoot().top < file.getBoundsInRoot().top)
        server.hanging["/home/src"]!!.complete(Result.success(FolderPage("/home/src", listOf(row("/home/src/main.kt")), false, 1)))
        rule.waitForIdle()
        rule.onNodeWithText("Opening…").assertDoesNotExist()
        rule.onNodeWithText("a.txt").assertDoesNotExist()
        rule.onNodeWithText("main.kt").assertExists()
        rule.onNodeWithContentDescription("File main.kt, 0 B").assertIsEnabled()
    }

    @Test
    fun abandonedLoadIsIgnored() {
        val slow = CompletableDeferred<Result<FolderPage>>()
        val server = Server().apply {
            pages["/home"] = Result.success(home)
            hanging["/home/slow"] = slow
            pages["/home/fast"] = Result.success(FolderPage("/home/fast", listOf(row("/home/fast/quick.txt")), false, 1))
        }
        show(server)
        rule.runOnIdle { state.open("/home/slow") }
        rule.waitForIdle()
        rule.runOnIdle { state.open("/home/fast") }
        rule.waitForIdle()
        rule.onNodeWithText("quick.txt").assertExists()
        slow.complete(Result.success(FolderPage("/home/slow", listOf(row("/home/slow/late.txt")), false, 1)))
        rule.waitForIdle()
        rule.onNodeWithText("late.txt").assertDoesNotExist()
        rule.onNodeWithText("quick.txt").assertExists()
        assertEquals("/home/fast", state.path)
    }

    @Test
    fun emptyFolder() {
        val server = Server()
        show(server)
        rule.onNodeWithText("Nothing here.").assertExists()
    }

    @Test
    fun cutShort() {
        val rows = (1..3).map { row("/home/f$it") }
        val server = Server().apply { pages["/home"] = Result.success(FolderPage("/home", rows, true, 51_234)) }
        show(server)
        rule.onNodeWithText("Showing 3 of 51,234. The rest are further in.").assertExists()
    }

    @Test
    fun atRootIgnoresTrailingSlash() {
        val server = Server()
        show(server, root = "/home/", start = "/home")
        rule.runOnIdle { assertTrue(state.atRoot) }
        rule.runOnIdle { state.open("/home/x/") }
        rule.runOnIdle { assertTrue(!state.atRoot) }
        rule.runOnIdle { state.up() }
        rule.runOnIdle {
            assertEquals("/home", state.path)
            assertTrue(state.atRoot)
        }
    }

    /** Every problem, its words and its buttons. Recreates the browser for each case. */
    @Test
    fun everyProblemWithItsButtons() {
        data class Case(
            val error: Throwable,
            val heading: String,
            val line: String?,
            val buttons: List<String>,
            val absent: List<String> = emptyList(),
            val start: String = "/home/x",
            val steps: TroubleSteps = TroubleSteps(),
        )
        val projectsOpened = mutableListOf<String>()
        var turnedOn = 0
        val allSteps = TroubleSteps(
            projectsRoot = "/Users/me/Projects",
            shortenPath = { it.replace("/Users/me", "~") },
            openProjects = { projectsOpened += it },
            turnOnBrowsing = { turnedOn++ },
        )
        val all = listOf("Go to projects", "Allow in Settings", "Download it", "Back up one level", "View as folder", "View as file", "Retry")
        val cases = listOf(
            Case(refused("beyond_workspaces", projectsRoot = "/Users/me/Code", setting = "openBeyondWorkspaces"),
                "This folder isn't available", "Only folders inside ~/Code can be opened here.",
                listOf("Go to projects", "Allow in Settings"), steps = allSteps),
            Case(refused("no_dir"), "This folder isn't available", "Only folders inside ~/Projects can be opened here.",
                listOf("Go to projects"), steps = allSteps),
            Case(refused("beyond_workspaces", setting = "openBeyondWorkspaces"), "This folder isn't available",
                "Only your projects folder and the folders your sessions run in can be opened here.", emptyList()),
            Case(refused("beyond_workspaces", projectsRoot = "/r", setting = "openBeyondWorkspaces"), "This folder isn't available",
                "Only folders inside /r can be opened here.", emptyList()),
            Case(refused("private_file"), "Kept private", FilesWords.holdsSecretsLine, emptyList()),
            Case(refused("folder_shut"), "Kept private", FilesWords.keyPlaceLine, emptyList()),
            Case(refused("nothing_there", 404), "This folder is no longer there", "It may have been moved or deleted.", listOf("Back up one level")),
            Case(refused("nothing_there", 404), "This folder is no longer there", "It may have been moved or deleted.", emptyList(), start = "/home"),
            Case(refused("upload_missing", 410), "This attachment has expired",
                "Attachments are deleted after 30 days. Send the file again if you still need it.", emptyList()),
            Case(refused("computer_privacy"), "macOS blocked this", "Give the service access, then try opening it again.", emptyList()),
            Case(refused("opening_refused"), "No permission to read this", "The server's account can't open it.", emptyList()),
            Case(refused("file_not_folder"), "This turned out to be a file", "Open it as what it is.", listOf("View as file")),
            Case(refused(null, 0, reached = false, message = "Timed out"), "The server didn't answer", "Timed out", listOf("Retry")),
            Case(refused(null, 502, message = "Bad gateway"), "The server didn't answer", "Bad gateway", listOf("Retry")),
            Case(refused(null, 403, message = "Forbidden"), "Something went wrong opening this", "Forbidden", emptyList()),
            Case(IllegalStateException("Oops"), "Something went wrong opening this", "Oops", listOf("Retry")),
            Case(refused("oversized", 413, size = 50_000_000, max = 10_000_000), "This file is too big to open here", null, emptyList()),
            // The old codes are unknown codes now: only the HTTP status counts.
            Case(refused("outside_projects", 403, message = "Old outside", projectsRoot = "/Users/me/Code", setting = "openBeyondWorkspaces"),
                "Something went wrong opening this", "Old outside", emptyList(), steps = allSteps),
            Case(refused("secret_file", 403, message = "Old secret"), "Something went wrong opening this", "Old secret", emptyList()),
            Case(refused("locked_folder", 403, message = "Old folder"), "Something went wrong opening this", "Old folder", emptyList()),
            Case(refused("not_found", 400, message = "Old missing"), "Something went wrong opening this", "Old missing", emptyList()),
            Case(refused("attachment_gone", 400, message = "Old attachment"), "Something went wrong opening this", "Old attachment", emptyList()),
            Case(refused("mac_privacy", 403, message = "Old mac"), "Something went wrong opening this", "Old mac", emptyList()),
            Case(refused("beyond_workspaces", projectsRoot = "/Users/me/Code", setting = "browseOutsideProjects"),
                "This folder isn't available", "Only folders inside ~/Code can be opened here.",
                listOf("Go to projects"), steps = allSteps),
            Case(refused("mac_privacy", 502,message = "Old mac, bad gateway"), "The server didn't answer", "Old mac, bad gateway", listOf("Retry")),
            // Change 7: the four codes in their old names are unknown codes too.
            Case(refused("secret", 403, message = "Old private"), "Something went wrong opening this", "Old private", emptyList()),
            Case(refused("unreadable", 403, message = "Old refused"), "Something went wrong opening this", "Old refused", emptyList()),
            Case(refused("not_a_dir", 400, message = "Old file"), "Something went wrong opening this", "Old file", emptyList()),
            Case(refused("is_dir", 400, message = "Old folder kind"), "Something went wrong opening this", "Old folder kind", emptyList()),
            Case(refused("is_dir", 404), "This folder is no longer there", "It may have been moved or deleted.", listOf("Back up one level")),
            Case(refused("folder_not_file"), "This turned out to be a folder", null, emptyList()),
            Case(refused("not_found", 404), "This folder is no longer there", "It may have been moved or deleted.", listOf("Back up one level")),
        )
        var index by mutableIntStateOf(0)
        val server = Server()
        fun go(i: Int) {
            server.pages.clear()
            server.pages[cases[i].start] = Result.failure(cases[i].error)
            rule.runOnIdle { index = i }
            rule.waitForIdle()
        }
        server.pages[cases[0].start] = Result.failure(cases[0].error)
        rule.setContent {
            val case = cases[index]
            key(index) {
                state = rememberFolderState("/home", case.start) { server.list(it) }
                FilesBrowser(state, testLook, now, case.steps, { opened += it }, Modifier.size(400.dp, 800.dp))
            }
        }
        for ((i, case) in cases.withIndex()) {
            go(i)
            rule.onNodeWithText(case.heading).assertExists()
            rule.onNodeWithText(case.heading).assert(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Heading))
            case.line?.let { rule.onNodeWithText(it).assertExists() }
            for (b in case.buttons) rule.onNodeWithText(b).assertExists().assert(hasRole(Role.Button)).assertHeightIsAtLeast(48.dp)
            for (b in all - case.buttons.toSet()) rule.onNodeWithText(b).assertDoesNotExist()
            if (case.heading == "macOS blocked this") {
                rule.onNodeWithText("On the Mac, open System Settings, then Privacy & Security, and allow node under Files and Folders or Full Disk Access.").assertExists()
            }
        }

        // The buttons do their jobs.
        go(0)
        rule.onNodeWithText("Go to projects").performClick()
        assertEquals(listOf("/Users/me/Code"), projectsOpened)
        rule.onNodeWithText("Allow in Settings").performClick()
        assertEquals(1, turnedOn)

        go(cases.indexOfFirst { it.heading == "This turned out to be a file" })
        rule.onNodeWithText("View as file").performClick()
        assertEquals(listOf("/home/x"), opened)

        go(cases.indexOfFirst { it.heading == "This folder is no longer there" && it.buttons.isNotEmpty() })
        rule.onNodeWithText("Back up one level").performClick()
        rule.waitForIdle()
        assertEquals("/home", state.path)

        go(cases.indexOfFirst { it.line == "Timed out" })
        server.pages["/home/x"] = Result.success(FolderPage("/home/x", listOf(row("/home/x/back.txt")), false, 1))
        val before = server.asked.size
        rule.onNodeWithText("Retry").performClick()
        rule.waitForIdle()
        assertEquals(before + 1, server.asked.size)
        rule.onNodeWithText("back.txt").assertExists()
    }
}

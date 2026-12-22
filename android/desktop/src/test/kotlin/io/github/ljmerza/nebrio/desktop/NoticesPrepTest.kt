package io.github.ljmerza.nebrio.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.IdentityText
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.ui.fx.durationWords
import io.github.ljmerza.nebrio.ui.platform.Browser
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The groundwork for the notices above Home's list (the phone's ui/home/HomeNotices.kt): what the phone's own helpers stand for
 * is there on the desktop through the shared seams. The notices themselves are drawn and held by [NoticesTest]; the report of what
 * each sealed file had to change went when the files moved.
 */
@OptIn(ExperimentalTestApi::class)
class NoticesPrepTest {
    private class StandDesk : DeskActions {
        val browsed = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun openFolder(folder: File) = true
        override fun copy(text: String) = Unit
        override fun browse(url: String): Boolean { browsed += url; return true }
    }

    private fun str(name: String): Str = Str.entries.first { it.name == name }

    /**
     * What `durationWords(context.resources, …)`, `context.strings` and `browseTo(context, url)` do in the phone's notices, a
     * shared piece does on the desktop: `durationWords(Strings, …)`, `wordsNow()` and the platform's `browser()`.
     */
    @Test fun theCountdownTheWordsAndTheBrowserTheNoticesNeedAreThereOnTheDesktop() = runDesktopComposeUiTest(900, 700) {
        val shell = DesktopRig.shell
        val desk = StandDesk()
        val before = shell.desk
        shell.desk = desk
        try {
            var said = ""
            var browser: Browser? = null
            setContent {
                CompositionLocalProvider(LocalShell provides shell) {
                    val words = wordsNow()
                    said = words.getString(str("clears_in"), durationWords(words, 90_000))
                    browser = SharedUi.platform.device.browser()
                }
            }
            waitForIdle()
            assertEquals("1:30 to reset", said)
            browser!!.open(IdentityText.ALLOWANCE_URL, {})
            until("the browser") { desk.browsed.isNotEmpty() }
            assertEquals(IdentityText.ALLOWANCE_URL, desk.browsed.single())
        } finally {
            shell.desk = before
        }
    }

    private fun platforms(): String {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "docs/PLATFORMS.md").isFile) dir = dir.parentFile
        return File(checkNotNull(dir) { "no docs/PLATFORMS.md above ${File("").absolutePath}" }, "docs/PLATFORMS.md").readText()
    }

    // ─── Quick prompts ───

    @Test fun quickPromptsAreNoGapOfTheDesktopsChat() {
        val doc = platforms()
        assertFalse("the \"doesn't have yet\" list names them", doc.lines().filter { it.contains("doesn't have yet") }.any { it.contains("quick prompts") })
        assertFalse("the chat row says there are none", doc.contains("No quick prompts"))
        val row = doc.lines().first { it.startsWith("| Chat (transcript") }
        assertTrue(row, row.contains("CannedChips") && row.contains("no phone screen"))
    }
}

package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.platform.Browser
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.wordsNow
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The groundwork for the notices above Home's list (the phone's ui/home/HomeNotices.kt): what the phone's own helpers stand for
 * is there on the desktop through the shared seams, and docs/PLATFORMS.md, "Notices above the list: what's left", says what each
 * sealed file must change. No notice is drawn yet.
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

    // ─── The report ───

    private fun platforms(): String {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "docs/PLATFORMS.md").isFile) dir = dir.parentFile
        return File(checkNotNull(dir) { "no docs/PLATFORMS.md above ${File("").absolutePath}" }, "docs/PLATFORMS.md").readText()
    }

    private fun report(): String {
        val doc = platforms()
        val at = doc.indexOf("## Notices above the list: what's left")
        assertTrue("PLATFORMS.md has the section \"Notices above the list: what's left\"", at >= 0)
        return doc.substring(at).substringAfter("\n").substringBefore("\n## ")
    }

    /** One bullet of the report, from its bold file name to the next. */
    private fun entry(file: String): String {
        val r = report()
        val at = r.indexOf("**`$file`**")
        assertTrue("the report has an entry for $file", at >= 0)
        return r.substring(at + 1).substringBefore("**`")
    }

    @Test fun theReportHasAnEntryForEveryFileTheNoticesNeedChanged() {
        for (f in listOf(
            "HomeNotices.kt", "HomeNoticeRules.kt", "CalloutCard.kt", "Clipboard.kt", "AndroidPlatform.kt", "AppUpgrader.kt",
            "DialLogScreen.kt", "RouteChip.kt", "CountdownWords.kt",
        )) assertTrue("$f says what it must change", entry(f).trim().length > 40)
    }

    @Test fun theReportSaysWhatTheDesktopDoesntNeedAtAll() {
        assertTrue(entry("AppUpgrader.kt"), entry("AppUpgrader.kt").contains("Not meant to be"))
    }

    @Test fun theReportNamesWhatEachSealedFileWouldReadInstead() {
        assertTrue(entry("HomeNotices.kt").contains("wordsNow()"))
        assertTrue(entry("HomeNotices.kt").contains("browser()"))
        assertTrue(entry("HomeNotices.kt").contains("durationWords(wordsNow()"))
        assertTrue(entry("CalloutCard.kt").contains("callout_putaway"))
        assertTrue(entry("DialLogScreen.kt").contains("LaneTriedRow"))
        assertTrue(entry("AndroidPlatform.kt").contains("browser()"))
        assertTrue(entry("HomeNotices.kt").contains("UiDevice.appUpdate()"))
        assertTrue(entry("Clipboard.kt").contains("pasted()"))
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

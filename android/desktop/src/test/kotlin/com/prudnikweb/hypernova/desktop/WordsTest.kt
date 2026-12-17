package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.XmlStrings
import com.prudnikweb.hypernova.data.issueText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** The words and the tokens: this app's table against the phone's own files, every key. */
class WordsTest {
    @Test fun everyStrHasItsText() {
        for (k in Str.entries) assertTrue(k.name, DesktopStrings.text(k).isNotEmpty())
        assertTrue("the table's all there: the seam's ${Str.entries.size} keys", Str.entries.size > 250)
    }

    @Test fun everyPluralHasItsText() {
        for (k in Plural.entries) {
            assertTrue(k.name, DesktopStrings.quantityText(k, 1).isNotEmpty())
            assertTrue(k.name, DesktopStrings.quantityText(k, 2).isNotEmpty())
        }
    }

    /** StringsTableTest holds XmlStrings to Android's Resources, so this holds the table to what a phone shows. */
    @Test fun theyAreThePhonesWordsExceptWhereTheySayPhone() {
        for (k in Str.entries) assertEquals(k.name, DesktopStrings.forDesktop(XmlStrings.text(k)), DesktopStrings.text(k))
        for (k in Plural.entries) assertEquals(k.name, DesktopStrings.forDesktop(XmlStrings.quantityText(k, 2)), DesktopStrings.quantityText(k, 2))
    }

    @Test fun everyWordOfTheScreensHasItsText() {
        for (u in Ui.entries) assertTrue("${u.name} is in res/values or strings_desktop.xml", DesktopStrings.has(u.name))
    }

    /** By name, as they aren't in [Plural]: a rename of the phone's fails here rather than in a pane. */
    @Test fun thePanesPluralsAreThere() {
        for (n in listOf("facts_since_minutes", "facts_since_hours", "facts_since_days", "filter_waiting_hidden")) assertTrue(n, DesktopStrings.hasPlural(n))
    }

    /** By name, as the phone's switch-agent sheet (EngineMoveSheet.kt) reads them: a key missing from [Str] fails here, not in the sheet when it moves. */
    @Test fun theSwitchAgentSheetsWordsAreThere() {
        val strs = listOf(
            "engine_bring", "engine_bring_all", "engine_bring_blank", "engine_bring_lately", "engine_bring_none", "engine_bulk",
            "engine_halt_and_move", "engine_halt_expiry", "engine_halt_first", "engine_llm_reasoning_spoken", "engine_looking",
            "engine_move", "engine_move_note", "engine_moving", "engine_proceeded_from", "engine_proceeded_in", "engine_starts_with",
            "engine_too_lengthy", "starter_level_spoken", "starter_llm_spoken",
        )
        for (n in strs) {
            val k = Str.entries.firstOrNull { it.name == n }
            assertTrue("$n is in Str", k != null)
            assertEquals(n, DesktopStrings.forDesktop(XmlStrings.text(k!!)), DesktopStrings.text(k))
        }
        val messages = Plural.entries.firstOrNull { it.name == "engine_messages" }
        assertTrue("engine_messages is in Plural", messages != null)
        assertEquals("1 message", DesktopStrings.quantityText(messages!!, 1).format(1))
        assertEquals("3 messages", DesktopStrings.quantityText(messages, 3).format(3))
    }

    @Test fun anAgentsOwnPagesWordsAreThere() {
        for (n in listOf("worker_blank", "worker_byline_spoken", "worker_condition_broke", "worker_condition_complete", "worker_condition_halted", "worker_task")) {
            val k = Str.entries.firstOrNull { it.name == n }
            assertTrue("$n is in Str", k != null)
            assertEquals(n, DesktopStrings.forDesktop(XmlStrings.text(k!!)), DesktopStrings.text(k))
        }
    }

    @Test fun thisAppsOwnWordsDontSayTheNameItIsAboutToLose() {
        val own = DesktopStrings::class.java.classLoader.getResourceAsStream("desktop/strings_desktop.xml")!!.bufferedReader().readText()
        assertFalse("the name is in AppName.kt", own.contains(APP_NAME))
    }

    /** Only the phone's words get reworded. This app's mean the phone when they say it: it's where a question is answered. */
    @Test fun thisAppsOwnWordsKeepThePhoneTheyMean() {
        assertTrue(Ui.desk_preview_on_phone.text().endsWith("on your phone."))
        assertTrue(Ui.desk_agent_on_phone.text().endsWith("on your phone."))
        assertTrue(Ui.desk_not_whole.text().endsWith("on your phone."))
        assertTrue(Ui.desk_pane_phone_only.text().contains("on your phone"))
    }

    @Test fun thisComputerIsntAPhoneAndScansNothing() {
        assertEquals("This computer is offline.", DesktopStrings.forDesktop("This phone is offline."))
        assertEquals("check that this computer's on it", DesktopStrings.forDesktop("check that this phone's on it"))
        assertEquals("run it and paste the link.", DesktopStrings.forDesktop("run it and scan the code."))
        assertEquals("and paste the new link.", DesktopStrings.forDesktop("and scan the new code."))
        // What the offline card and the pairing screen can say, on a server's words.
        val server = HostWords.wordedFor(DesktopStrings, com.prudnikweb.hypernova.data.Computer.LINUX)
        for (p in Issue.entries) {
            val words = issueText(server, p)
            assertFalse("$p: $words", Regex("""\b[Pp]hone\b""").containsMatchIn(words))
            assertFalse("$p: $words", words.contains("scan"))
            assertFalse("$p: $words", Regex("""\bMac\b""").containsMatchIn(words))
        }
    }

    @Test fun formattingAndClockAreThePlatformsOwn() {
        assertEquals("Can’t reach vega", Ui.unable_contact.format("vega"))
        assertTrue(DesktopStrings.timePattern(false).isNotBlank())
        assertTrue(DesktopStrings.timePattern(true).startsWith("EEE "))
        assertEquals(Locale.getDefault(), DesktopStrings.locale)
    }

    @Test fun theFontsAndTheMarksComeFromTheApp() {
        val cl = WordsTest::class.java.classLoader
        assertTrue(cl.getResource("fonts/plus_jakarta_sans.ttf") != null)
        assertTrue(cl.getResource("fonts/jetbrains_mono.ttf") != null)
        // The Font setting's third choice: Noto Sans, Regular and Bold.
        assertTrue(cl.getResource("fonts/noto_sans_regular.ttf") != null)
        assertTrue(cl.getResource("fonts/noto_sans_bold.ttf") != null)
        // Compiled from the app's own file, not a copy of it.
        Class.forName("com.prudnikweb.hypernova.ui.components.MarksKt")
    }
}

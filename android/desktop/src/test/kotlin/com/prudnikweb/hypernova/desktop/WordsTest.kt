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

    /** By name, as the phone's notices above Home's list (ui/home/HomeNotices.kt) read them: a key missing from [Str] or [Plural] fails here, not in the notices when they move. */
    @Test fun theNoticesAboveTheListsWordsAreThere() {
        val strs = """
            backend_dropped_heading backend_no_reset backend_panel_capped_detail backend_panel_invalid_secret backend_panel_invalid_secret_detail
            backend_panel_no_funds_detail backend_put_funds backend_repair backend_repair_secret backend_unresponsive_note blank_calm_detail
            blank_calm_heading blank_detail blank_detail_both blank_detail_codex blank_detail_codex_off blank_heading blank_view_past clears_in
            dialing_to diallog_view identity_allowance_tether identity_breather_detail identity_breather_detail_auto identity_breather_heading
            identity_comes_in identity_fresh_on identity_funds_cap_detail identity_funds_detail identity_funds_detail_cap
            identity_funds_detail_client identity_funds_heading identity_llm_detail identity_llm_heading identity_llm_heading_bare
            identity_log_in identity_log_in_again identity_log_in_computer identity_logged_out_detail identity_logged_out_heading
            identity_logged_out_lapsed identity_logged_out_rejected identity_logged_out_revoked identity_move_llm identity_no_plan_concluded
            identity_no_plan_cover identity_no_plan_detail identity_no_plan_maybe identity_no_plan_org identity_on_freeze_detail
            identity_on_freeze_heading identity_on_funds_detail identity_on_funds_heading identity_proceed_on identity_proceed_subscription
            identity_put_backend identity_put_money identity_renew identity_renew_brief identity_see_details identity_sevenday_detail
            identity_sevenday_heading identity_unclear_heading identity_verify logon_booting logon_broke logon_finishing logon_insert
            logon_nothing_to_insert logon_on_computer logon_passcode_cue logon_steps logon_view_page pending_stray_heading
            reader_identity_allowance_tether reattempting_in reattempting_now redo_now signin_choice_title signin_console signin_console_detail
            signin_subscription signin_subscription_detail unable_contact view_chat_brief
        """.trim().split(Regex("\\s+"))
        assertEquals("the phone's notices read 85 words", 85, strs.size)
        for (n in strs) {
            val k = Str.entries.firstOrNull { it.name == n }
            assertTrue("$n is in Str", k != null)
            assertEquals(n, DesktopStrings.forDesktop(XmlStrings.text(k!!)), DesktopStrings.text(k))
        }
        for (n in listOf("backend_dropped_note", "backend_panel_suspended")) {
            val k = Plural.entries.firstOrNull { it.name == n }
            assertTrue("$n is in Plural", k != null)
            for (count in listOf(1, 3)) assertEquals("$n $count", DesktopStrings.forDesktop(XmlStrings.quantityText(k!!, count)), DesktopStrings.quantityText(k, count))
        }
        val dropped = Plural.entries.first { it.name == "backend_dropped_note" }
        assertEquals("1 session is waiting. Switch it to another provider to carry on.", DesktopStrings.quantityText(dropped, 1).format(1))
        assertEquals("3 sessions are waiting. Switch them to another provider to carry on.", DesktopStrings.quantityText(dropped, 3).format(3))
        assertEquals("Change to Opus", Str.entries.first { it.name == "identity_move_llm" }.let { DesktopStrings.text(it).format("Opus") })
    }

    /**
     * By name, as the sealed parts that will move to the shared drawing read them (ui/components/CalloutCard.kt; LaneTriedRow and LaneTag in
     * ui/settings/DialLogScreen.kt): a key missing from [Str] fails here, not in the card when it moves.
     */
    @Test fun theCalloutCardsAndTheLaneTagsWordsAreThere() {
        val said = mapOf(
            "callout_putaway" to "Put away", "callout_hidden" to "Put away", "callout_revert" to "Bring back",
            "diallog_lane_nearby" to "LAN", "diallog_lane_base" to "Remote address",
            "diallog_outcome_ok" to "Worked", "diallog_outcome_declined" to "Rejected", "diallog_outcome_expiry" to "Timed out",
            "diallog_outcome_silent" to "No route", "diallog_outcome_no_naming" to "Name not found",
            "diallog_outcome_anchor_wrong" to "Different certificate", "diallog_outcome_anchor_lapsed" to "Outdated certificate",
            "diallog_outcome_tls" to "TLS error", "diallog_outcome_http" to "Bad reply", "diallog_outcome_shut" to "Shut",
            "diallog_outcome_broke" to "Didn\u2019t work", "diallog_outcome_skipped" to "Not attempted",
            "lane_tried_spoken" to "Attempted: %1\$s.",
        )
        assertEquals("a line each for the 3 + 2 + 12 + 1 words", 18, said.size)
        for ((n, text) in said) {
            val k = Str.entries.firstOrNull { it.name == n }
            assertTrue("$n is in Str", k != null)
            assertEquals(n, DesktopStrings.forDesktop(XmlStrings.text(k!!)), DesktopStrings.text(k))
            assertEquals("$n, as the phone says it", text, XmlStrings.text(k))
        }
    }

    /**
     * By name, as the four cards that join the notices above Home's list read them (the login-expiry, Claude Code status, outdated-jobs and
     * tips cards): a key missing from [Str] or [Plural] fails here, held to what the phone says, not in a card.
     */
    @Test fun theLoginExpiryStatusOutdatedJobsAndTipsWordsAreThere() {
        val said = mapOf(
            "login_expiry_title_on" to "Claude Code's sign-in on %1\$s ends on %2\$s",
            "login_expiry_body" to "Sign in again before then so its sessions keep replying.",
            "login_expiry_until" to "Signed in until %1\$s",
            "login_expiry_ended" to "Sign-in ended on %1\$s",
            "ccs_notice_line" to "From its own /status. Each is listed on the server's page.",
            "ccs_notice_open" to "Show",
            "jobs_outdated_line" to "%1\$s is installed.",
            "jobs_restart_all" to "Restart all",
            "jobs_release_notes" to "What's new in %1\$s",
            "jobs_restart_body" to "Claude Code restarts each one on the version installed now. Any that are working are interrupted.",
            "tips_note_title" to "Hidden gestures",
            "tips_note_open" to "Show the tips",
        )
        for ((n, text) in said) {
            val k = Str.entries.firstOrNull { it.name == n }
            assertTrue("$n is in Str", k != null)
            assertEquals(n, DesktopStrings.forDesktop(XmlStrings.text(k!!)), DesktopStrings.text(k))
            assertEquals("$n, as the phone says it", text, XmlStrings.text(k))
        }
        val plurals = listOf(
            "login_expiry_title_hours", "login_expiry_until_hours", "ccs_notice_title", "jobs_outdated_title", "jobs_restart_q",
            "jobs_restart_refused", "tips_note_line",
        )
        for (n in plurals) {
            val k = Plural.entries.firstOrNull { it.name == n }
            assertTrue("$n is in Plural", k != null)
            for (count in listOf(1, 3)) assertEquals("$n $count", DesktopStrings.forDesktop(XmlStrings.quantityText(k!!, count)), DesktopStrings.quantityText(k, count))
        }
        assertEquals("3 new tips about holds, swipes and pinches you might not find.", DesktopStrings.quantityText(Plural.entries.first { it.name == "tips_note_line" }, 3).format(3))
        assertEquals("Claude Code on vega reports 1 problem", DesktopStrings.quantityText(Plural.entries.first { it.name == "ccs_notice_title" }, 1).format(1, "vega"))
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

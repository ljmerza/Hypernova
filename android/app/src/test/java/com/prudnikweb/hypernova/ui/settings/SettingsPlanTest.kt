package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.settings.SettingsPlan.PhonePage
import com.prudnikweb.hypernova.ui.settings.SettingsPlan.ServerFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings' parts (ui/settings/SettingsPlan.kt): one tab, a row per server, and each server's own page. */
class SettingsPlanTest {
    private val z2 = ServerFacts("z2", ReachState.Open, files = true)
    private val shed = ServerFacts("shed", ReachState.Open, files = true)

    private fun tab(servers: List<String>, testing: Boolean = false) = SettingsPlan.parts(servers, testing).map { it.key }
    private fun page(s: ServerFacts, all: Boolean = false, testing: Boolean = false) = SettingsPlan.serverParts(s, all, testing).map { it.key }

    @Test fun theTabIsTheServersThenThePhone() {
        assertEquals(listOf("servers", "statistics", "scheduled", "phone", "display", "about"), tab(listOf("z2")))
        // The Terminal engine trial only once the testing tools are unlocked, just before About.
        assertEquals(listOf("servers", "statistics", "scheduled", "phone", "display", "termEngine", "about"), tab(listOf("z2"), testing = true))
    }

    @Test fun statisticsAreOnTheTabForWhatsOnScreenAndNeedAServer() {
        // The same row with one server and with All servers, not on a server's page: it follows the choice on screen.
        assertEquals(listOf("servers", "statistics", "scheduled", "phone", "display", "about"), tab(listOf("z2", "shed")))
        assertEquals(listOf("mac", "providers", "files"), page(shed))
        // Nothing paired: nothing to count.
        assertEquals(listOf("servers", "phone", "display", "about"), tab(emptyList()))
    }

    @Test fun aRowPerServerInTheOrderGiven() {
        val rows = SettingsPlan.parts(listOf("z2", "shed", "gym"), false).filterIsInstance<SettingsPlan.Servers>().single()
        assertEquals(listOf("z2", "shed", "gym"), rows.ids)
    }

    @Test fun oneServerIsTheSameTabWithOneRow() {
        assertEquals(tab(listOf("z2", "shed")), tab(listOf("z2")))
    }

    @Test fun thePhonesSubPages() {
        fun pages(servers: List<String>) = SettingsPlan.parts(servers, false).filterIsInstance<SettingsPlan.Phone>().single().pages
        assertEquals(listOf(PhonePage.Notifications, PhonePage.TopBar, PhonePage.CardSwipes, PhonePage.TypingAndVoice, PhonePage.Tips, PhonePage.Logs), pages(listOf("z2")))
        // No server paired: no Notifications to have, as before.
        assertEquals(listOf(PhonePage.TopBar, PhonePage.CardSwipes, PhonePage.TypingAndVoice, PhonePage.Tips, PhonePage.Logs), pages(emptyList()))
        assertEquals(emptyList<String>(), SettingsPlan.parts(emptyList(), false).filterIsInstance<SettingsPlan.Servers>().single().ids)
    }

    @Test fun aServersPageHoldsItsOwnParts() {
        assertEquals(listOf("mac", "providers", "files", "qa"), page(z2, testing = true))
        // No Files without the setting, no checklist until it's unlocked.
        assertEquals(listOf("mac", "providers", "files"), page(shed))
        assertEquals(listOf("mac", "providers"), page(shed.copy(files = false)))
        // The page is the same whichever way it was opened, for a server that's connected.
        assertEquals(page(z2, all = false, testing = true), page(z2, all = true, testing = true))
    }

    @Test fun claudeCodesStatusFollowsTheCardWhereItsInstalled() {
        val withClaude = z2.copy(claude = true)
        assertEquals(listOf("mac", SettingsLink.CLAUDE_CODE, "providers", "files", "qa"), page(withClaude, testing = true))
        assertEquals(SettingsPlan.ClaudeCode("z2"), SettingsPlan.serverParts(withClaude, all = false, testing = false)[1])
        // Not installed: no part. Waiting with All servers: the card alone, as for every other part.
        assertEquals(listOf("mac", "providers", "files"), page(z2))
        assertEquals(listOf("mac"), page(withClaude.copy(link = ReachState.Cut), all = true))
        // Home's notice opens it: a jump's part.
        assertTrue(SettingsLink.CLAUDE_CODE in page(withClaude))
    }

    // Isolated sessions' own page (owner, 2026-12-09): its row follows Claude Code, on a server that offers them.
    @Test fun isolatedSessionsRowIsBesideClaudeCodeWhereTheServerOffersThem() {
        val offers = z2.copy(claude = true, isolated = true)
        assertEquals(listOf("mac", SettingsLink.CLAUDE_CODE, "isolated", "providers", "files"), page(offers))
        assertEquals(SettingsPlan.Isolated("z2"), SettingsPlan.serverParts(offers, all = false, testing = false)[2])
        // Without Claude Code it still follows the card; an older server has no row; waiting, the card alone.
        assertEquals(listOf("mac", "isolated", "providers", "files"), page(offers.copy(claude = false)))
        assertEquals(listOf("mac", SettingsLink.CLAUDE_CODE, "providers", "files"), page(offers.copy(isolated = false)))
        assertEquals(listOf("mac"), page(offers.copy(link = ReachState.Cut), all = true))
    }

    @Test fun everyPartOfAPageIsBoundToItsServer() {
        val parts = SettingsPlan.serverParts(z2, all = true, testing = true)
        for (p in parts) assertEquals(p.key, "z2", p.server)
        assertEquals(parts.size, parts.map { it.key }.toSet().size)
    }

    @Test fun withAllServersOneThatIsntConnectedShowsItsCardAloneAndSaysSo() {
        for (state in listOf(ReachState.Cut, ReachState.Reopening, ReachState.Opening, ReachState.Unenrolled)) {
            assertEquals(listOf(SettingsPlan.Server("shed", waiting = true)), SettingsPlan.serverParts(shed.copy(link = state), all = true, testing = true))
        }
        assertEquals(SettingsPlan.Server("z2", waiting = false), SettingsPlan.serverParts(z2, all = true, testing = true).first())
    }

    @Test fun theOneServerOnScreenKeepsItsPartsWhileItCantBeReached() {
        assertEquals(page(z2), page(z2.copy(link = ReachState.Cut)))
        assertEquals(SettingsPlan.Server("z2", waiting = false), SettingsPlan.serverParts(z2.copy(link = ReachState.Cut), all = false, testing = false).first())
    }

    @Test fun whatAJumpAsksForIsAPartOfAServersPage() {
        assertTrue(SettingsLink.DOCUMENTS in page(z2))
        assertTrue(SettingsLink.SERVER in page(z2))
        assertTrue("a server that isn't connected still has its card", SettingsLink.SERVER in page(z2.copy(link = ReachState.Cut), all = true))
    }
}

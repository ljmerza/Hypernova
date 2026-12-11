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
    private val vega = ServerFacts("vega", ReachState.Open, files = true)
    private val pico = ServerFacts("pico", ReachState.Open, files = true)

    private fun tab(servers: List<String>, testing: Boolean = false) = SettingsPlan.parts(servers, testing).map { it.key }
    private fun page(s: ServerFacts, all: Boolean = false, testing: Boolean = false) = SettingsPlan.serverParts(s, all, testing).map { it.key }

    @Test fun theTabIsTheServersThenThePhone() {
        assertEquals(listOf("servers", "statistics", "scheduled", "phone", "display", "about"), tab(listOf("vega")))
        // The Terminal engine trial only once the testing tools are unlocked, just before About.
        assertEquals(listOf("servers", "statistics", "scheduled", "phone", "display", "termEngine", "about"), tab(listOf("vega"), testing = true))
    }

    @Test fun statisticsAreOnTheTabForWhatsOnScreenAndNeedAServer() {
        // The same row with one server and with All servers, not on a server's page: it follows the choice on screen.
        assertEquals(listOf("servers", "statistics", "scheduled", "phone", "display", "about"), tab(listOf("vega", "pico")))
        assertEquals(listOf("mac", "providers", "files"), page(pico))
        // Nothing paired: nothing to count.
        assertEquals(listOf("servers", "phone", "display", "about"), tab(emptyList()))
    }

    @Test fun aRowPerServerInTheOrderGiven() {
        val rows = SettingsPlan.parts(listOf("vega", "pico", "atlas"), false).filterIsInstance<SettingsPlan.Servers>().single()
        assertEquals(listOf("vega", "pico", "atlas"), rows.ids)
    }

    @Test fun oneServerIsTheSameTabWithOneRow() {
        assertEquals(tab(listOf("vega", "pico")), tab(listOf("vega")))
    }

    @Test fun thePhonesSubPages() {
        fun pages(servers: List<String>) = SettingsPlan.parts(servers, false).filterIsInstance<SettingsPlan.Phone>().single().pages
        assertEquals(listOf(PhonePage.Notifications, PhonePage.TopBar, PhonePage.CardSwipes, PhonePage.TypingAndVoice, PhonePage.Tips, PhonePage.Logs), pages(listOf("vega")))
        // No server paired: no Notifications to have, as before.
        assertEquals(listOf(PhonePage.TopBar, PhonePage.CardSwipes, PhonePage.TypingAndVoice, PhonePage.Tips, PhonePage.Logs), pages(emptyList()))
        assertEquals(emptyList<String>(), SettingsPlan.parts(emptyList(), false).filterIsInstance<SettingsPlan.Servers>().single().ids)
    }

    @Test fun aServersPageHoldsItsOwnParts() {
        assertEquals(listOf("mac", "providers", "files", "qa"), page(vega, testing = true))
        // No Files without the setting, no checklist until it's unlocked.
        assertEquals(listOf("mac", "providers", "files"), page(pico))
        assertEquals(listOf("mac", "providers"), page(pico.copy(files = false)))
        // The page is the same whichever way it was opened, for a server that's connected.
        assertEquals(page(vega, all = false, testing = true), page(vega, all = true, testing = true))
    }

    @Test fun claudeCodesStatusFollowsTheCardWhereItsInstalled() {
        val withClaude = vega.copy(claude = true)
        assertEquals(listOf("mac", SettingsLink.CLAUDE_CODE, "providers", "files", "qa"), page(withClaude, testing = true))
        assertEquals(SettingsPlan.ClaudeCode("vega"), SettingsPlan.serverParts(withClaude, all = false, testing = false)[1])
        // Not installed: no part. Waiting with All servers: the card alone, as for every other part.
        assertEquals(listOf("mac", "providers", "files"), page(vega))
        assertEquals(listOf("mac"), page(withClaude.copy(link = ReachState.Cut), all = true))
        // Home's notice opens it: a jump's part.
        assertTrue(SettingsLink.CLAUDE_CODE in page(withClaude))
    }

    // Isolated sessions' own page (owner, 2026-12-09): its row follows Claude Code, on a server that offers them.
    @Test fun isolatedSessionsRowIsBesideClaudeCodeWhereTheServerOffersThem() {
        val offers = vega.copy(claude = true, isolated = true)
        assertEquals(listOf("mac", SettingsLink.CLAUDE_CODE, "isolated", "providers", "files"), page(offers))
        assertEquals(SettingsPlan.Isolated("vega"), SettingsPlan.serverParts(offers, all = false, testing = false)[2])
        // Without Claude Code it still follows the card; an older server has no row; waiting, the card alone.
        assertEquals(listOf("mac", "isolated", "providers", "files"), page(offers.copy(claude = false)))
        assertEquals(listOf("mac", SettingsLink.CLAUDE_CODE, "providers", "files"), page(offers.copy(isolated = false)))
        assertEquals(listOf("mac"), page(offers.copy(link = ReachState.Cut), all = true))
    }

    @Test fun everyPartOfAPageIsBoundToItsServer() {
        val parts = SettingsPlan.serverParts(vega, all = true, testing = true)
        for (p in parts) assertEquals(p.key, "vega", p.server)
        assertEquals(parts.size, parts.map { it.key }.toSet().size)
    }

    @Test fun withAllServersOneThatIsntConnectedShowsItsCardAloneAndSaysSo() {
        for (state in listOf(ReachState.Cut, ReachState.Reopening, ReachState.Opening, ReachState.Unenrolled)) {
            assertEquals(listOf(SettingsPlan.Server("pico", waiting = true)), SettingsPlan.serverParts(pico.copy(link = state), all = true, testing = true))
        }
        assertEquals(SettingsPlan.Server("vega", waiting = false), SettingsPlan.serverParts(vega, all = true, testing = true).first())
    }

    @Test fun theOneServerOnScreenKeepsItsPartsWhileItCantBeReached() {
        assertEquals(page(vega), page(vega.copy(link = ReachState.Cut)))
        assertEquals(SettingsPlan.Server("vega", waiting = false), SettingsPlan.serverParts(vega.copy(link = ReachState.Cut), all = false, testing = false).first())
    }

    @Test fun whatAJumpAsksForIsAPartOfAServersPage() {
        assertTrue(SettingsLink.DOCUMENTS in page(vega))
        assertTrue(SettingsLink.SERVER in page(vega))
        assertTrue("a server that isn't connected still has its card", SettingsLink.SERVER in page(vega.copy(link = ReachState.Cut), all = true))
    }
}

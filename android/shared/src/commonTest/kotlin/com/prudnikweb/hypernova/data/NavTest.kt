package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Opening a session: never a session over another session, so Back lands on Home (owner, 2026-10-30). */
class NavTest {
    private val home = Screen.Front
    private fun s(id: String) = Screen.Chat(id)

    private fun switched(from: List<Screen>, to: String): List<Screen> {
        val nav = Navigator()
        nav.screens.clear()
        nav.screens.addAll(from)
        nav.switchSession(to)
        return nav.screens.toList()
    }

    @Test fun aSessionThatWentOnAsAnotherSwapsIfStillOnIt() {
        assertEquals(listOf(home, s("b")), switched(listOf(home, s("a")), "b"))
    }

    @Test fun andFromWhatThatSessionOpened() {
        assertEquals(listOf(home, s("b")), switched(listOf(home, s("a"), Screen.Documents("/p", "p")), "b"))
    }

    @Test fun backOnTheListItLeavesYouThere() {
        assertEquals(listOf(home), switched(listOf(home), "b"))
    }

    @Test fun onASettingsPageReachedFromTheListItLeavesYouThere() {
        assertEquals(listOf(home, Screen.Backends), switched(listOf(home, Screen.Backends), "b"))
    }

    @Test fun fromHomeItGoesOnTop() {
        assertEquals(listOf(home, s("a")), sessionStack(listOf(home), "a"))
    }

    @Test fun aSessionOverAnotherLeavesHomeAndTheNewOne() {
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a")), "b"))
    }

    @Test fun anAgentsScreenThenANotificationForAnother() {
        val stack = listOf(home, s("a"), Screen.Worker("a", "x"))
        assertEquals(listOf(home, s("b")), sessionStack(stack, "b"))
        assertEquals(listOf(home, s("b")), sessionStack(stack, "b", fresh = true))
    }

    @Test fun overWhatASessionOpenedToo() {
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a"), Screen.Tty("a")), "b"))
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a"), Screen.Documents("/p", "p"), Screen.Document("/p/f")), "b"))
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a"), Screen.Page("http://127.0.0.1:3000", "dev")), "b"))
    }

    @Test fun theSameSessionStaysAsItIs() {
        val stack = listOf(home, s("a"))
        assertSame(stack, sessionStack(stack, "a"))
        assertSame(stack, sessionStack(stack, "a", fresh = true))
    }

    @Test fun itsOwnSessionFromItsAgentGoesBackToIt() {
        assertEquals(listOf(home, s("a")), sessionStack(listOf(home, s("a"), Screen.Worker("a", "x")), "a"))
    }

    @Test fun elsewhereItGoesOnTopUnlessFromOutside() {
        val runs = listOf(home, Screen.Statistics)
        assertEquals(runs + s("a"), sessionStack(runs, "a"))
        assertEquals(listOf(home, s("a")), sessionStack(runs, "a", fresh = true))
    }

    @Test fun withinASessionBackReturnsToIt() {
        val nav = Navigator()
        nav.openSession("a")
        nav.open(Screen.Worker("a", "x"))
        assertEquals(listOf(home, s("a"), Screen.Worker("a", "x")), nav.screens.toList())
        nav.back()
        assertEquals(listOf(home, s("a")), nav.screens.toList())
        nav.open(Screen.Tty("a"))
        nav.back()
        assertEquals(s("a"), nav.current)
    }

    @Test fun backFromTheSecondSessionLandsOnHome() {
        val nav = Navigator()
        nav.openSession("a")
        nav.open(Screen.Worker("a", "x"))
        nav.openSession("b")
        assertEquals(listOf(home, s("b")), nav.screens.toList())
        nav.back()
        assertEquals(listOf<Screen>(home), nav.screens.toList())
        nav.openSession("b")
        nav.openSession("b")
        assertEquals(2, nav.count)
    }

    // Settings' pages keep the tabs (owner, 2026-11-03).
    @Test fun settingsPagesOverHomeAreInSettingsHoweverDeep() {
        assertEquals(false, inSettings(listOf(home)))
        assertEquals(true, inSettings(listOf(home, Screen.ServerSettings("vega"))))
        assertEquals(true, inSettings(listOf(home, Screen.ServerSettings("vega"), Screen.Backends, Screen.AgentSettings("claude"), Screen.McpServers("claude"), Screen.McpEdit("claude", null, null, null))))
        assertEquals(true, inSettings(listOf(home, Screen.DialLog)))
    }

    @Test fun statisticsIsAPageOfSettings() {
        assertEquals(true, inSettings(listOf(home, Screen.Statistics)))
    }

    @Test fun aWebPageIsInSettingsOnlyOverOne() {
        val page = Screen.Page("http://127.0.0.1:47322/qa", "Checklist")
        assertEquals(true, inSettings(listOf(home, Screen.ServerSettings("vega"), page)))
        assertEquals(false, inSettings(listOf(home, page)))
    }

    @Test fun aSettingsPageOverASessionIsNot() {
        assertEquals(false, inSettings(listOf(home, s("a"))))
        assertEquals(false, inSettings(listOf(home, s("a"), Screen.Backends)))
        assertEquals(false, inSettings(listOf(home, Screen.ServerSettings("vega"), s("a"))))
        assertEquals(false, inSettings(listOf(home, Screen.Documents("/p", "p"))))
    }
}

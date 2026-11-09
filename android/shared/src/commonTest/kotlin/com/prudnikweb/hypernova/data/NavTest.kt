package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Opening a session: never a session over another session, so Back lands on Home (owner, 2026-10-30). */
class NavTest {
    private val home = Route.Home
    private fun s(id: String) = Route.Session(id)

    private fun switched(from: List<Route>, to: String): List<Route> {
        val nav = Nav()
        nav.stack.clear()
        nav.stack.addAll(from)
        nav.switchSession(to)
        return nav.stack.toList()
    }

    @Test fun aSessionThatWentOnAsAnotherSwapsIfStillOnIt() {
        assertEquals(listOf(home, s("b")), switched(listOf(home, s("a")), "b"))
    }

    @Test fun andFromWhatThatSessionOpened() {
        assertEquals(listOf(home, s("b")), switched(listOf(home, s("a"), Route.Files("/p", "p")), "b"))
    }

    @Test fun backOnTheListItLeavesYouThere() {
        assertEquals(listOf(home), switched(listOf(home), "b"))
    }

    @Test fun onASettingsPageReachedFromTheListItLeavesYouThere() {
        assertEquals(listOf(home, Route.Providers), switched(listOf(home, Route.Providers), "b"))
    }

    @Test fun fromHomeItGoesOnTop() {
        assertEquals(listOf(home, s("a")), sessionStack(listOf(home), "a"))
    }

    @Test fun aSessionOverAnotherLeavesHomeAndTheNewOne() {
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a")), "b"))
    }

    @Test fun anAgentsScreenThenANotificationForAnother() {
        val stack = listOf(home, s("a"), Route.Agent("a", "x"))
        assertEquals(listOf(home, s("b")), sessionStack(stack, "b"))
        assertEquals(listOf(home, s("b")), sessionStack(stack, "b", fresh = true))
    }

    @Test fun overWhatASessionOpenedToo() {
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a"), Route.Terminal("a")), "b"))
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a"), Route.Files("/p", "p"), Route.FileView("/p/f")), "b"))
        assertEquals(listOf(home, s("b")), sessionStack(listOf(home, s("a"), Route.Web("http://127.0.0.1:3000", "dev")), "b"))
    }

    @Test fun theSameSessionStaysAsItIs() {
        val stack = listOf(home, s("a"))
        assertSame(stack, sessionStack(stack, "a"))
        assertSame(stack, sessionStack(stack, "a", fresh = true))
    }

    @Test fun itsOwnSessionFromItsAgentGoesBackToIt() {
        assertEquals(listOf(home, s("a")), sessionStack(listOf(home, s("a"), Route.Agent("a", "x")), "a"))
    }

    @Test fun elsewhereItGoesOnTopUnlessFromOutside() {
        val runs = listOf(home, Route.Statistics)
        assertEquals(runs + s("a"), sessionStack(runs, "a"))
        assertEquals(listOf(home, s("a")), sessionStack(runs, "a", fresh = true))
    }

    @Test fun withinASessionBackReturnsToIt() {
        val nav = Nav()
        nav.openSession("a")
        nav.push(Route.Agent("a", "x"))
        assertEquals(listOf(home, s("a"), Route.Agent("a", "x")), nav.stack.toList())
        nav.pop()
        assertEquals(listOf(home, s("a")), nav.stack.toList())
        nav.push(Route.Terminal("a"))
        nav.pop()
        assertEquals(s("a"), nav.top)
    }

    @Test fun backFromTheSecondSessionLandsOnHome() {
        val nav = Nav()
        nav.openSession("a")
        nav.push(Route.Agent("a", "x"))
        nav.openSession("b")
        assertEquals(listOf(home, s("b")), nav.stack.toList())
        nav.pop()
        assertEquals(listOf<Route>(home), nav.stack.toList())
        nav.openSession("b")
        nav.openSession("b")
        assertEquals(2, nav.depth)
    }

    // Settings' pages keep the tabs (owner, 2026-11-03).
    @Test fun settingsPagesOverHomeAreInSettingsHoweverDeep() {
        assertEquals(false, inSettings(listOf(home)))
        assertEquals(true, inSettings(listOf(home, Route.ServerSettings("z2"))))
        assertEquals(true, inSettings(listOf(home, Route.ServerSettings("z2"), Route.Providers, Route.AgentSettings("claude"), Route.McpServers("claude"), Route.McpEdit("claude", null, null, null))))
        assertEquals(true, inSettings(listOf(home, Route.ConnectionLog)))
    }

    @Test fun statisticsIsAPageOfSettings() {
        assertEquals(true, inSettings(listOf(home, Route.Statistics)))
    }

    @Test fun aWebPageIsInSettingsOnlyOverOne() {
        val page = Route.Web("http://127.0.0.1:47322/qa", "Checklist")
        assertEquals(true, inSettings(listOf(home, Route.ServerSettings("z2"), page)))
        assertEquals(false, inSettings(listOf(home, page)))
    }

    @Test fun aSettingsPageOverASessionIsNot() {
        assertEquals(false, inSettings(listOf(home, s("a"))))
        assertEquals(false, inSettings(listOf(home, s("a"), Route.Providers)))
        assertEquals(false, inSettings(listOf(home, Route.ServerSettings("z2"), s("a"))))
        assertEquals(false, inSettings(listOf(home, Route.Files("/p", "p"))))
    }
}

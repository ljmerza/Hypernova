package com.prudnikweb.hypernova.data

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenStackRouteKeyTest {
    private fun key(r: Route, expected: String) = assertEquals(expected, r.key)

    @Test fun objectKeys() {
        key(Route.Home, "home")
        key(Route.Statistics, "statistics")
        key(Route.Scheduled, "scheduled")
        key(Route.Providers, "providers")
        key(Route.ConnectionLog, "connection-log")
        key(Route.NotificationSettings, "settings-notifications")
        key(Route.TopBarSettings, "settings-top-bar")
        key(Route.CardSwipeSettings, "settings-card-swipes")
        key(Route.TypingVoiceSettings, "settings-typing-voice")
        key(Route.LogSettings, "settings-logs")
        key(Route.Tips, "tips")
    }

    @Test fun sessionScreens() {
        key(Route.Session("s1"), "session:s1")
        key(Route.Terminal("s1"), "terminal:s1")
        key(Route.Agent("s1", "a7"), "agent:s1:a7")
    }

    @Test fun filesKeyAndDefaults() {
        val f = Route.Files("/srv", "Server")
        assertEquals("/srv", f.start)
        assertNull(f.pickFor)
        key(f, "files:/srv")
        key(Route.Files("/srv", "Server", start = "/srv/app"), "files:/srv")
        key(Route.Files("/srv", "Server", pickFor = "box1"), "files-pick:box1:/srv")
        key(Route.Files("/srv", "Server", "/srv/x", "box1"), "files-pick:box1:/srv")
    }

    @Test fun fileAndWeb() {
        key(Route.FileView("/a/b.txt"), "file:/a/b.txt")
        val w = Route.Web("https://x.dev/p", "X")
        assertFalse(w.preview)
        assertNull(w.port)
        key(w, "web:https://x.dev/p")
        key(Route.Web("http://localhost:3000", "Dev", preview = true, port = 3000), "web:http://localhost:3000")
    }

    @Test fun agentPages() {
        key(Route.AgentSettings("claude"), "agent-settings:claude")
        key(Route.McpServers("claude"), "mcp:claude")
        key(Route.Plugins("claude"), "plugins:claude")
        key(Route.Skills("claude"), "skills:claude")
        key(Route.AgentEnv("claude"), "agent-env:claude")
        key(Route.AgentRules("claude"), "agent-rules:claude")
        key(Route.AgentRaw("claude"), "agent-raw:claude")
        key(Route.AgentForm("claude"), "agent-form:claude")
        key(Route.ServerSettings("box"), "settings-server:box")
    }

    @Test fun mcpKeysWithNulls() {
        key(Route.McpServerPage("c", "gh", "user", "/p"), "mcp:c:user:/p:gh")
        key(Route.McpServerPage("c", "gh", "user", null), "mcp:c:user:null:gh")
        key(Route.McpEdit("c", "gh", "project", "/p"), "mcp-edit:c:project:/p:gh")
        key(Route.McpEdit("c", null, null, null), "mcp-edit:c:null:null:null")
    }

    @Test fun pluginKeysWithNulls() {
        key(Route.PluginPage("c", "lint@m", "user", "/p", true), "plugin:c:user:/p:lint@m")
        key(Route.PluginPage("c", "lint@m", "user", null, false), "plugin:c:user:null:lint@m")
        key(Route.PluginBrowse("c", "/p"), "plugin-browse:c:/p")
        key(Route.PluginBrowse("c", null), "plugin-browse:c:null")
    }

    @Test fun providerEdit() {
        key(Route.ProviderEdit("p1", "gateway"), "provider:p1")
        key(Route.ProviderEdit(null, "gateway"), "provider:new-gateway")
    }

    @Test fun equalRoutesAreEqualWithEqualKeys() {
        val pairs = listOf(
            Route.Session("a") to Route.Session("a"),
            Route.Files("/r", "R") to Route.Files("/r", "R", "/r", null),
            Route.Web("u", "t") to Route.Web("u", "t", false, null),
            Route.McpEdit("c", null, null, null) to Route.McpEdit("c", null, null, null),
            Route.ProviderEdit(null, "k") to Route.ProviderEdit(null, "k"),
            Route.Home to Route.Home,
        )
        for ((a, b) in pairs) {
            assertEquals(a, b)
            assertEquals(a.hashCode(), b.hashCode())
            assertEquals(a.key, b.key)
        }
        assertNotEquals(Route.Session("a"), Route.Session("b"))
        // Same key, different parameters: still different routes.
        assertNotEquals(Route.Files("/r", "R"), Route.Files("/r", "R", start = "/r/x"))
    }
}

class ScreenStackNavTest {
    private val a = Route.Session("a")
    private val b = Route.Session("b")

    private fun nav(vararg rs: Route) = Nav().also { n -> rs.forEach { n.push(it) } }

    @Test fun startsAtHome() {
        val n = Nav()
        assertEquals(listOf<Route>(Route.Home), n.stack.toList())
        assertEquals(Route.Home, n.top)
        assertEquals(1, n.depth)
    }

    @Test fun pushTwiceOfEqualRoute() {
        val n = Nav()
        n.push(Route.FileView("/x"))
        n.push(Route.FileView("/x"))
        assertEquals(listOf(Route.Home, Route.FileView("/x")), n.stack.toList())
        assertEquals(2, n.depth)
        n.push(Route.Home)
        assertEquals(3, n.depth)
    }

    @Test fun popAtBottomAndAbove() {
        val n = Nav()
        assertFalse(n.pop())
        assertEquals(listOf<Route>(Route.Home), n.stack.toList())
        n.push(Route.Providers)
        assertTrue(n.pop())
        assertEquals(listOf<Route>(Route.Home), n.stack.toList())
    }

    @Test fun replaceTopWithOneEntryPushes() {
        val n = Nav()
        n.replaceTop(Route.Providers)
        assertEquals(listOf(Route.Home, Route.Providers), n.stack.toList())
        val m = Nav()
        m.replaceTop(Route.Home)
        assertEquals(listOf<Route>(Route.Home), m.stack.toList())
    }

    @Test fun replaceTopWithSeveral() {
        val n = nav(Route.Providers, Route.ProviderEdit(null, "g"))
        n.replaceTop(Route.ProviderEdit("p1", "g"))
        assertEquals(listOf(Route.Home, Route.Providers, Route.ProviderEdit("p1", "g")), n.stack.toList())
    }

    @Test fun resetGoesHomeKeepingTheList() {
        val n = nav(a, Route.Files("/r", "R"))
        val list = n.stack
        n.reset()
        assertSame(list, n.stack)
        assertEquals(listOf<Route>(Route.Home), n.stack.toList())
    }

    @Test fun openSessionFromHome() {
        val n = Nav()
        val list = n.stack
        n.openSession("a")
        assertSame(list, n.stack)
        assertEquals(listOf(Route.Home, a), n.stack.toList())
    }

    @Test fun openSessionOverSessionScreens() {
        val n = nav(a, Route.Files("/r", "R"))
        val list = n.stack
        n.openSession("b")
        assertSame(list, n.stack)
        assertEquals(listOf(Route.Home, b), n.stack.toList())
    }

    @Test fun openSessionAboveSettings() {
        val n = nav(Route.Providers)
        n.openSession("b")
        assertEquals(listOf(Route.Home, Route.Providers, b), n.stack.toList())
    }

    @Test fun openSessionFresh() {
        val n = nav(Route.Providers)
        n.openSession("b", fresh = true)
        assertEquals(listOf(Route.Home, b), n.stack.toList())
    }

    @Test fun openSessionAlreadyOnTopWritesNothing() {
        val n = nav(b)
        val list = n.stack
        val changed = mutableListOf<Set<Any>>()
        val handle = Snapshot.registerApplyObserver { set, _ ->
            if (set.any { it === list }) changed.add(set)
        }
        try {
            n.openSession("b")
            n.openSession("b", fresh = true)
            Snapshot.sendApplyNotifications()
            assertTrue(changed.isEmpty())
            assertSame(list, n.stack)
            assertEquals(listOf(Route.Home, b), n.stack.toList())

            // A real change is seen by the same observer.
            n.openSession("a")
            Snapshot.sendApplyNotifications()
            assertFalse(changed.isEmpty())
        } finally {
            handle.dispose()
        }
    }

    @Test fun switchSessionWithSessionInStack() {
        val n = nav(a, Route.FileView("/x"))
        n.switchSession("b")
        assertEquals(listOf(Route.Home, b), n.stack.toList())
    }

    @Test fun switchSessionWithAgentOrTerminalAlone() {
        val n = nav(Route.Agent("a", "x"))
        n.switchSession("b")
        assertEquals(listOf(Route.Home, b), n.stack.toList())
        val m = nav(Route.Terminal("a"))
        m.switchSession("b")
        assertEquals(listOf(Route.Home, b), m.stack.toList())
    }

    @Test fun switchSessionWithoutSessionChangesNothing() {
        val n = nav(Route.Providers)
        n.switchSession("b")
        assertEquals(listOf(Route.Home, Route.Providers), n.stack.toList())
        val m = Nav()
        m.switchSession("b")
        assertEquals(listOf<Route>(Route.Home), m.stack.toList())
    }
}

class ScreenStackSessionRuleTest {
    private val a = Route.Session("a")
    private val b = Route.Session("b")

    @Test fun examples() {
        assertEquals(listOf(Route.Home, b), sessionStack(listOf(Route.Home), "b"))
        assertEquals(listOf(Route.Home, b), sessionStack(listOf(Route.Home, a, Route.Files("/r", "R")), "b"))
        assertEquals(listOf(Route.Home, Route.Providers, b), sessionStack(listOf(Route.Home, Route.Providers), "b"))
        assertEquals(listOf(Route.Home, b), sessionStack(listOf(Route.Home, Route.Providers), "b", fresh = true))
        val same = listOf(Route.Home, b)
        assertSame(same, sessionStack(same, "b"))
    }

    @Test fun agentOrTerminalEntry() {
        assertEquals(listOf(Route.Home, b), sessionStack(listOf(Route.Home, Route.Agent("a", "x")), "b"))
        assertEquals(listOf(Route.Home, b), sessionStack(listOf(Route.Home, Route.Terminal("a"), Route.Web("u", "t")), "b"))
    }

    @Test fun freshWithSessionAlreadyOnTop() {
        val s = listOf(Route.Home, Route.Providers, b)
        assertSame(s, sessionStack(s, "b", fresh = true))
    }

    @Test fun givenListIsNotChanged() {
        val s = mutableListOf<Route>(Route.Home)
        val r = sessionStack(s, "a")
        assertNotSame(s, r)
        assertEquals(listOf<Route>(Route.Home), s)
    }
}

class ScreenStackSettingsTest {
    private val settings = listOf(
        Route.Statistics, Route.Scheduled, Route.Providers, Route.ProviderEdit(null, "g"),
        Route.ProviderEdit("p", "g"), Route.AgentSettings("c"), Route.McpServers("c"),
        Route.McpServerPage("c", "n", "s", null), Route.McpEdit("c", null, null, null),
        Route.Plugins("c"), Route.PluginPage("c", "i", "s", null, true), Route.PluginBrowse("c", null),
        Route.Skills("c"), Route.AgentEnv("c"), Route.AgentRaw("c"), Route.AgentRules("c"),
        Route.AgentForm("c"), Route.ConnectionLog, Route.ServerSettings("m"),
        Route.NotificationSettings, Route.TopBarSettings, Route.CardSwipeSettings,
        Route.TypingVoiceSettings, Route.LogSettings, Route.Tips,
    )
    private val others = listOf(
        Route.Home, Route.Session("a"), Route.Files("/r", "R"), Route.FileView("/f"),
        Route.Web("u", "t"), Route.Terminal("a"), Route.Agent("a", "x"),
    )

    @Test fun everyRoute() {
        for (r in settings) assertTrue(r.key, r.isSettingsPage)
        for (r in others) assertFalse(r.key, r.isSettingsPage)
        assertEquals(31, (settings + others).map { it::class }.toSet().size)
    }

    @Test fun inSettingsTable() {
        val web = Route.Web("https://x/check", "Checklist")
        assertFalse(inSettings(listOf(Route.Home)))
        assertTrue(inSettings(listOf(Route.Home, Route.Providers)))
        assertTrue(inSettings(listOf(Route.Home, Route.Providers, Route.ProviderEdit(null, "gateway"))))
        assertTrue(inSettings(listOf(Route.Home, Route.ConnectionLog, web)))
        assertFalse(inSettings(listOf(Route.Home, web, Route.Providers)))
        assertFalse(inSettings(listOf(Route.Home, Route.Session("a"), Route.Providers)))
        assertFalse(inSettings(listOf(Route.Home, Route.Providers, Route.FileView("/f"))))
    }

    @Test fun emptyAndOddBottoms() {
        assertFalse(inSettings(emptyList()))
        assertFalse(inSettings(listOf(Route.Providers)))
        // The bottom entry is left out of the rule whatever it is.
        assertTrue(inSettings(listOf(Route.Providers, Route.Tips)))
        assertTrue(inSettings(listOf(Route.Session("a"), Route.Providers)))
        assertFalse(inSettings(listOf(Route.Providers, Route.Session("a"))))
    }
}

class ScreenStackSharedTypesTest {
    private fun pairing(name: String) = Pairing("https://h", "t", name, null, null)
    private fun link(name: String) = PairLink("https://h", "123456", name)

    @Test fun replacesAnother() {
        assertFalse(replacesAnother(pairing("studio"), link("studio")))
        assertFalse(replacesAnother(pairing("Studio"), link("STUDIO")))
        assertTrue(replacesAnother(pairing("studio"), link("laptop")))
    }

    @Test fun failedDefaults() {
        val f = PairFlow.Failed(null, Problem.Unreachable, null)
        assertNull(f.link)
        assertEquals(Problem.Unreachable, f.problem)
        assertNull(f.message)
        assertNull(f.code)
        assertEquals(0, f.retryAfterSeconds)
        assertEquals(f, PairFlow.Failed(null, Problem.Unreachable, null, null, 0))
        val g = PairFlow.Failed(link("m"), null, "slow down", "rate_limited", 30)
        assertEquals(30, g.retryAfterSeconds)
        assertEquals("rate_limited", g.code)
    }

    @Test fun otherFlows() {
        assertEquals(PairFlow.Working(link("m")), PairFlow.Working(link("m")))
        assertEquals("m", PairFlow.Done("m").macName)
    }

    @Test fun toasts() {
        assertEquals(Toast(1, "Saved"), Toast(1, "Saved"))
        assertNotEquals(Toast(1, "Saved"), Toast(2, "Saved"))
    }

    @Test fun confirmRunsAction() {
        var ran = 0
        val c = Confirm("Forget?", "Gone for good.", "Forget", true) { ran++ }
        assertEquals("Forget?", c.title)
        assertEquals("Gone for good.", c.body)
        assertEquals("Forget", c.action)
        assertTrue(c.danger)
        c.onConfirm()
        assertEquals(1, ran)
    }
}

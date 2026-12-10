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
    private fun key(r: Screen, expected: String) = assertEquals(expected, r.slot)

    @Test fun objectKeys() {
        key(Screen.Front, "home")
        key(Screen.Statistics, "statistics")
        key(Screen.Scheduled, "scheduled")
        key(Screen.Backends, "providers")
        key(Screen.DialLog, "connection-log")
        key(Screen.NotificationSettings, "settings-notifications")
        key(Screen.TopBarSettings, "settings-top-bar")
        key(Screen.CardSwipeSettings, "settings-card-swipes")
        key(Screen.TypingVoiceSettings, "settings-typing-voice")
        key(Screen.LogSettings, "settings-logs")
        key(Screen.Tips, "tips")
    }

    @Test fun sessionScreens() {
        key(Screen.Chat("s1"), "session:s1")
        key(Screen.Tty("s1"), "terminal:s1")
        key(Screen.Worker("s1", "a7"), "agent:s1:a7")
    }

    @Test fun filesKeyAndDefaults() {
        val f = Screen.Documents("/srv", "Server")
        assertEquals("/srv", f.openAt)
        assertNull(f.pickFor)
        key(f, "files:/srv")
        key(Screen.Documents("/srv", "Server", openAt = "/srv/app"), "files:/srv")
        key(Screen.Documents("/srv", "Server", pickFor = "box1"), "files-pick:box1:/srv")
        key(Screen.Documents("/srv", "Server", "/srv/x", "box1"), "files-pick:box1:/srv")
    }

    @Test fun fileAndWeb() {
        key(Screen.Document("/a/b.txt"), "file:/a/b.txt")
        val w = Screen.Page("https://x.dev/p", "X")
        assertFalse(w.preview)
        assertNull(w.port)
        key(w, "web:https://x.dev/p")
        key(Screen.Page("http://localhost:3000", "Dev", preview = true, port = 3000), "web:http://localhost:3000")
    }

    @Test fun agentPages() {
        key(Screen.AgentSettings("claude"), "agent-settings:claude")
        key(Screen.McpServers("claude"), "mcp:claude")
        key(Screen.Plugins("claude"), "plugins:claude")
        key(Screen.Skills("claude"), "skills:claude")
        key(Screen.AgentEnv("claude"), "agent-env:claude")
        key(Screen.AgentRules("claude"), "agent-rules:claude")
        key(Screen.AgentRaw("claude"), "agent-raw:claude")
        key(Screen.AgentForm("claude"), "agent-form:claude")
        key(Screen.ServerSettings("box"), "settings-server:box")
    }

    @Test fun mcpKeysWithNulls() {
        key(Screen.McpServerPage("c", "gh", "user", "/p"), "mcp:c:user:/p:gh")
        key(Screen.McpServerPage("c", "gh", "user", null), "mcp:c:user:null:gh")
        key(Screen.McpEdit("c", "gh", "project", "/p"), "mcp-edit:c:project:/p:gh")
        key(Screen.McpEdit("c", null, null, null), "mcp-edit:c:null:null:null")
    }

    @Test fun pluginKeysWithNulls() {
        key(Screen.PluginPage("c", "lint@m", "user", "/p", true), "plugin:c:user:/p:lint@m")
        key(Screen.PluginPage("c", "lint@m", "user", null, false), "plugin:c:user:null:lint@m")
        key(Screen.PluginBrowse("c", "/p"), "plugin-browse:c:/p")
        key(Screen.PluginBrowse("c", null), "plugin-browse:c:null")
    }

    @Test fun providerEdit() {
        key(Screen.BackendEdit("p1", "gateway"), "provider:p1")
        key(Screen.BackendEdit(null, "gateway"), "provider:new-gateway")
    }

    @Test fun equalRoutesAreEqualWithEqualKeys() {
        val pairs = listOf(
            Screen.Chat("a") to Screen.Chat("a"),
            Screen.Documents("/r", "R") to Screen.Documents("/r", "R", "/r", null),
            Screen.Page("u", "t") to Screen.Page("u", "t", false, null),
            Screen.McpEdit("c", null, null, null) to Screen.McpEdit("c", null, null, null),
            Screen.BackendEdit(null, "k") to Screen.BackendEdit(null, "k"),
            Screen.Front to Screen.Front,
        )
        for ((a, b) in pairs) {
            assertEquals(a, b)
            assertEquals(a.hashCode(), b.hashCode())
            assertEquals(a.slot, b.slot)
        }
        assertNotEquals(Screen.Chat("a"), Screen.Chat("b"))
        // Same key, different parameters: still different routes.
        assertNotEquals(Screen.Documents("/r", "R"), Screen.Documents("/r", "R", openAt = "/r/x"))
    }
}

class ScreenStackNavTest {
    private val a = Screen.Chat("a")
    private val b = Screen.Chat("b")

    private fun nav(vararg rs: Screen) = Navigator().also { n -> rs.forEach { n.open(it) } }

    @Test fun startsAtHome() {
        val n = Navigator()
        assertEquals(listOf<Screen>(Screen.Front), n.screens.toList())
        assertEquals(Screen.Front, n.current)
        assertEquals(1, n.count)
    }

    @Test fun pushTwiceOfEqualRoute() {
        val n = Navigator()
        n.open(Screen.Document("/x"))
        n.open(Screen.Document("/x"))
        assertEquals(listOf(Screen.Front, Screen.Document("/x")), n.screens.toList())
        assertEquals(2, n.count)
        n.open(Screen.Front)
        assertEquals(3, n.count)
    }

    @Test fun popAtBottomAndAbove() {
        val n = Navigator()
        assertFalse(n.back())
        assertEquals(listOf<Screen>(Screen.Front), n.screens.toList())
        n.open(Screen.Backends)
        assertTrue(n.back())
        assertEquals(listOf<Screen>(Screen.Front), n.screens.toList())
    }

    @Test fun replaceTopWithOneEntryPushes() {
        val n = Navigator()
        n.swapTop(Screen.Backends)
        assertEquals(listOf(Screen.Front, Screen.Backends), n.screens.toList())
        val m = Navigator()
        m.swapTop(Screen.Front)
        assertEquals(listOf<Screen>(Screen.Front), m.screens.toList())
    }

    @Test fun replaceTopWithSeveral() {
        val n = nav(Screen.Backends, Screen.BackendEdit(null, "g"))
        n.swapTop(Screen.BackendEdit("p1", "g"))
        assertEquals(listOf(Screen.Front, Screen.Backends, Screen.BackendEdit("p1", "g")), n.screens.toList())
    }

    @Test fun resetGoesHomeKeepingTheList() {
        val n = nav(a, Screen.Documents("/r", "R"))
        val list = n.screens
        n.home()
        assertSame(list, n.screens)
        assertEquals(listOf<Screen>(Screen.Front), n.screens.toList())
    }

    @Test fun openSessionFromHome() {
        val n = Navigator()
        val list = n.screens
        n.openSession("a")
        assertSame(list, n.screens)
        assertEquals(listOf(Screen.Front, a), n.screens.toList())
    }

    @Test fun openSessionOverSessionScreens() {
        val n = nav(a, Screen.Documents("/r", "R"))
        val list = n.screens
        n.openSession("b")
        assertSame(list, n.screens)
        assertEquals(listOf(Screen.Front, b), n.screens.toList())
    }

    @Test fun openSessionAboveSettings() {
        val n = nav(Screen.Backends)
        n.openSession("b")
        assertEquals(listOf(Screen.Front, Screen.Backends, b), n.screens.toList())
    }

    @Test fun openSessionFresh() {
        val n = nav(Screen.Backends)
        n.openSession("b", fresh = true)
        assertEquals(listOf(Screen.Front, b), n.screens.toList())
    }

    @Test fun openSessionAlreadyOnTopWritesNothing() {
        val n = nav(b)
        val list = n.screens
        val changed = mutableListOf<Set<Any>>()
        val handle = Snapshot.registerApplyObserver { set, _ ->
            if (set.any { it === list }) changed.add(set)
        }
        try {
            n.openSession("b")
            n.openSession("b", fresh = true)
            Snapshot.sendApplyNotifications()
            assertTrue(changed.isEmpty())
            assertSame(list, n.screens)
            assertEquals(listOf(Screen.Front, b), n.screens.toList())

            // A real change is seen by the same observer.
            n.openSession("a")
            Snapshot.sendApplyNotifications()
            assertFalse(changed.isEmpty())
        } finally {
            handle.dispose()
        }
    }

    @Test fun switchSessionWithSessionInStack() {
        val n = nav(a, Screen.Document("/x"))
        n.switchSession("b")
        assertEquals(listOf(Screen.Front, b), n.screens.toList())
    }

    @Test fun switchSessionWithAgentOrTerminalAlone() {
        val n = nav(Screen.Worker("a", "x"))
        n.switchSession("b")
        assertEquals(listOf(Screen.Front, b), n.screens.toList())
        val m = nav(Screen.Tty("a"))
        m.switchSession("b")
        assertEquals(listOf(Screen.Front, b), m.screens.toList())
    }

    @Test fun switchSessionWithoutSessionChangesNothing() {
        val n = nav(Screen.Backends)
        n.switchSession("b")
        assertEquals(listOf(Screen.Front, Screen.Backends), n.screens.toList())
        val m = Navigator()
        m.switchSession("b")
        assertEquals(listOf<Screen>(Screen.Front), m.screens.toList())
    }
}

class ScreenStackSessionRuleTest {
    private val a = Screen.Chat("a")
    private val b = Screen.Chat("b")

    @Test fun examples() {
        assertEquals(listOf(Screen.Front, b), sessionStack(listOf(Screen.Front), "b"))
        assertEquals(listOf(Screen.Front, b), sessionStack(listOf(Screen.Front, a, Screen.Documents("/r", "R")), "b"))
        assertEquals(listOf(Screen.Front, Screen.Backends, b), sessionStack(listOf(Screen.Front, Screen.Backends), "b"))
        assertEquals(listOf(Screen.Front, b), sessionStack(listOf(Screen.Front, Screen.Backends), "b", fresh = true))
        val same = listOf(Screen.Front, b)
        assertSame(same, sessionStack(same, "b"))
    }

    @Test fun agentOrTerminalEntry() {
        assertEquals(listOf(Screen.Front, b), sessionStack(listOf(Screen.Front, Screen.Worker("a", "x")), "b"))
        assertEquals(listOf(Screen.Front, b), sessionStack(listOf(Screen.Front, Screen.Tty("a"), Screen.Page("u", "t")), "b"))
    }

    @Test fun freshWithSessionAlreadyOnTop() {
        val s = listOf(Screen.Front, Screen.Backends, b)
        assertSame(s, sessionStack(s, "b", fresh = true))
    }

    @Test fun givenListIsNotChanged() {
        val s = mutableListOf<Screen>(Screen.Front)
        val r = sessionStack(s, "a")
        assertNotSame(s, r)
        assertEquals(listOf<Screen>(Screen.Front), s)
    }
}

class ScreenStackSettingsTest {
    private val settings = listOf(
        Screen.Statistics, Screen.Scheduled, Screen.Backends, Screen.BackendEdit(null, "g"),
        Screen.BackendEdit("p", "g"), Screen.AgentSettings("c"), Screen.McpServers("c"),
        Screen.McpServerPage("c", "n", "s", null), Screen.McpEdit("c", null, null, null),
        Screen.Plugins("c"), Screen.PluginPage("c", "i", "s", null, true), Screen.PluginBrowse("c", null),
        Screen.Skills("c"), Screen.AgentEnv("c"), Screen.AgentRaw("c"), Screen.AgentRules("c"),
        Screen.AgentForm("c"), Screen.DialLog, Screen.ServerSettings("m"), Screen.IsolatedSettings("m"),
        Screen.NotificationSettings, Screen.TopBarSettings, Screen.CardSwipeSettings,
        Screen.TypingVoiceSettings, Screen.LogSettings, Screen.Tips,
    )
    private val others = listOf(
        Screen.Front, Screen.Chat("a"), Screen.Documents("/r", "R"), Screen.Document("/f"),
        Screen.Page("u", "t"), Screen.Tty("a"), Screen.Worker("a", "x"),
    )

    @Test fun everyRoute() {
        for (r in settings) assertTrue(r.slot, r.isSettingsPage)
        for (r in others) assertFalse(r.slot, r.isSettingsPage)
        assertEquals(32, (settings + others).map { it::class }.toSet().size)
    }

    @Test fun inSettingsTable() {
        val web = Screen.Page("https://x/check", "Checklist")
        assertFalse(inSettings(listOf(Screen.Front)))
        assertTrue(inSettings(listOf(Screen.Front, Screen.Backends)))
        assertTrue(inSettings(listOf(Screen.Front, Screen.Backends, Screen.BackendEdit(null, "gateway"))))
        assertTrue(inSettings(listOf(Screen.Front, Screen.DialLog, web)))
        assertFalse(inSettings(listOf(Screen.Front, web, Screen.Backends)))
        assertFalse(inSettings(listOf(Screen.Front, Screen.Chat("a"), Screen.Backends)))
        assertFalse(inSettings(listOf(Screen.Front, Screen.Backends, Screen.Document("/f"))))
    }

    @Test fun emptyAndOddBottoms() {
        assertFalse(inSettings(emptyList()))
        assertFalse(inSettings(listOf(Screen.Backends)))
        // The bottom entry is left out of the rule whatever it is.
        assertTrue(inSettings(listOf(Screen.Backends, Screen.Tips)))
        assertTrue(inSettings(listOf(Screen.Chat("a"), Screen.Backends)))
        assertFalse(inSettings(listOf(Screen.Backends, Screen.Chat("a"))))
    }
}

class ScreenStackSharedTypesTest {
    private fun pairing(name: String) = Enrolment("https://h", "t", name, null, null)
    private fun link(name: String) = EnrolUrl("https://h", "123456", name)

    @Test fun replacesAnother() {
        assertFalse(swapsComputer(pairing("studio"), link("studio")))
        assertFalse(swapsComputer(pairing("Studio"), link("STUDIO")))
        assertTrue(swapsComputer(pairing("studio"), link("laptop")))
    }

    @Test fun failedDefaults() {
        val f = EnrolSteps.Broke(null, Issue.NoRoute, null)
        assertNull(f.url)
        assertEquals(Issue.NoRoute, f.issue)
        assertNull(f.sentence)
        assertNull(f.cause)
        assertEquals(0, f.waitSeconds)
        assertEquals(f, EnrolSteps.Broke(null, Issue.NoRoute, null, null, 0))
        val g = EnrolSteps.Broke(link("m"), null, "slow down", "rate_limited", 30)
        assertEquals(30, g.waitSeconds)
        assertEquals("rate_limited", g.cause)
    }

    @Test fun otherFlows() {
        assertEquals(EnrolSteps.Busy(link("m")), EnrolSteps.Busy(link("m")))
        assertEquals("m", EnrolSteps.Finished("m").computerName)
    }

    @Test fun toasts() {
        assertEquals(Flash(1, "Saved"), Flash(1, "Saved"))
        assertNotEquals(Flash(1, "Saved"), Flash(2, "Saved"))
    }

    @Test fun confirmRunsAction() {
        var ran = 0
        val c = AreYouSure("Forget?", "Gone for good.", "Forget", true) { ran++ }
        assertEquals("Forget?", c.heading)
        assertEquals("Gone for good.", c.mainText)
        assertEquals("Forget", c.intent)
        assertTrue(c.risky)
        c.onYes()
        assertEquals(1, ran)
    }
}

class ScreenStackIsolatedSettingsTest {
    @Test fun `change 5 - its slot is settings-isolated and the server id`() {
        assertEquals("settings-isolated:box", Screen.IsolatedSettings("box").slot)
        assertEquals(Screen.IsolatedSettings("box"), Screen.IsolatedSettings("box"))
        assertNotEquals(Screen.IsolatedSettings("box").slot, Screen.IsolatedSettings("laptop").slot)
        assertNotEquals(Screen.ServerSettings("box").slot, Screen.IsolatedSettings("box").slot)
    }

    @Test fun `change 5 - it is a settings page and a walk through it is in Settings`() {
        assertTrue(Screen.IsolatedSettings("box").isSettingsPage)
        assertTrue(inSettings(listOf(Screen.Front, Screen.ServerSettings("box"), Screen.IsolatedSettings("box"))))
        assertTrue(inSettings(listOf(Screen.Front, Screen.IsolatedSettings("box"))))
        assertFalse(inSettings(listOf(Screen.Front, Screen.IsolatedSettings("box"), Screen.Chat("a"))))
        assertFalse(inSettings(listOf(Screen.Front, Screen.Chat("a"), Screen.IsolatedSettings("box"))))
    }

    @Test fun `change 5 - the navigator opens it over what is open and Back leaves it`() {
        val n = Navigator()
        n.open(Screen.ServerSettings("box"))
        n.open(Screen.IsolatedSettings("box"))
        assertEquals(listOf(Screen.Front, Screen.ServerSettings("box"), Screen.IsolatedSettings("box")), n.screens.toList())
        assertEquals(Screen.IsolatedSettings("box"), n.current)
        assertTrue(n.back())
        assertEquals(listOf(Screen.Front, Screen.ServerSettings("box")), n.screens.toList())

        val m = Navigator()
        m.openSession("a")
        m.open(Screen.IsolatedSettings("box"))
        assertEquals(listOf(Screen.Front, Screen.Chat("a"), Screen.IsolatedSettings("box")), m.screens.toList())
        assertTrue(m.back())
        assertEquals(listOf(Screen.Front, Screen.Chat("a")), m.screens.toList())
    }
}

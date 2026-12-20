package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentFoldState
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.HomeFolds
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.IsolatedFolder
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HomeFilter
import com.prudnikweb.hypernova.ui.home.HomeFilterPref
import com.prudnikweb.hypernova.ui.home.HomeGroup
import com.prudnikweb.hypernova.ui.home.ServerChoice
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.session.SessionSheet
import com.prudnikweb.hypernova.ui.theme.TextSize
import com.prudnikweb.hypernova.ui.fx.AtlasBackground
import com.prudnikweb.hypernova.ui.fx.AtlasChart
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * An isolated session under the session that started it (owner, 2026-12-15): on Home, joined to it, or by itself with
 * whose it is while it needs the owner or its starter isn't in view; and in both sessions' sheets. Which row goes where
 * is data/Family.kt's, tested there (FamilyTest). At the owner's width (378dp) and his small text size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1100dp")
class StartedSessionsTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val daemons = mutableListOf<FakeDaemon>()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
    }

    @After fun tearDown() {
        // No row stays open from a test to the next: the fold is one state per server for the whole run (data/AgentFold.kt).
        for (scope in listOf(HomeFolds.ONE, HomeFolds.ALL, "vega", "pico") + Kernel.servers.map { it.id }) {
            AgentFoldState.of(Kernel.platform.storage, scope).let { fold -> fold.open.toList().forEach { fold.set(it, false) } }
        }
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        Kernel.holdReach(true)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    private val main = "Release notes"
    private val links = "Check the links"
    private val shots = "Retake the screenshots"

    private fun isolated(by: String?) = Isolation(Isolation.INTERNET, listOf(IsolatedFolder("/home/owner/projects/hypernova", true)), startedBy = by)

    private fun starter(state: ChatState = ChatState.Resting) =
        Samples.session("s-main", main, state, 6, activity = "Started two isolated sessions to check it")

    private fun kid(id: String, name: String, state: ChatState, activity: String, by: String? = "s-main") =
        Samples.session(id, name, state, 1, activity = activity, mode = "bypassPermissions").copy(isolation = isolated(by))

    private fun kids(first: ChatState = ChatState.Busy, second: ChatState = ChatState.Resting) = listOf(
        kid("s-links", links, first, if (first == ChatState.YourTurn) "Should I also check the old wiki?" else "Bash: npm run links"),
        kid("s-shots", shots, second, "All 12 are retaken"),
    )

    private val others = listOf(
        Samples.session("s-alpha", "Alpha release", ChatState.Resting, 60, activity = "Tagged v0.9.0"),
        Samples.session("s-tidy", "Tidy the parser", ChatState.Busy, 0, activity = "Edit: Parser.kt"),
        Samples.session("s-zeta", "Zeta cleanup", ChatState.Resting, 20, activity = "Done: removed the old flags"),
    )

    private fun station(vararg chats: Chat) = DemoStation(sessions = chats.toList(), approvals = emptyMap())
    // [second] Busy where a test needs both under their starter: only those that work or wait for the person are listed there (data/AgentFold.kt).
    private fun family(first: ChatState = ChatState.Busy, second: ChatState = ChatState.Resting) =
        DemoStation(sessions = others + starter() + kids(first, second), approvals = emptyMap())

    private fun home(hub: Station, everywhere: Everywhere? = null, servers: ServerChoice? = null, chart: Boolean = false) {
        rule.setContent {
            Harness(spy) {
                // One moment for the chart's turn, as ConsoleShotsTest has it.
                if (chart) AtlasBackground(0.2f, Modifier.fillMaxSize(), chart = AtlasChart(), clock = { 1_794_000_000_000L })
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, TextSize.SMALL)) {
                    StartScreen(
                        hub, project = null, onClearProject = {}, onOpen = { spy.opened += "session:$it" }, onNewSession = {},
                        settings = {}, servers = servers, everywhere = everywhere,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun heading(label: Int, n: Int) =
        str(label).let { str(R.string.group_said, it, context.resources.getQuantityString(R.plurals.chats_count, n, n)) }

    /** A card by its name, not the search box with the same words in it. */
    private fun card(name: String) = hasText(name) and !hasSetTextAction()
    private fun bounds(text: String) = rule.onNode(card(text)).fetchSemanticsNode().boundsInRoot
    private fun said(text: String): List<String> =
        rule.onNode(card(text)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    /** The list from the top: each heading with its count, then its cards, a child's two spaces in. */
    private fun reads(): List<String> {
        val names = (others.map { it.name } + main + links + shots)
        val cards = names.flatMap { n -> rule.onAllNodes(card(n)).fetchSemanticsNodes().map { n to it.boundsInRoot } }
        val left = cards.minOf { it.second.left }
        val heads = listOf(R.string.group_review, R.string.group_needs, R.string.group_working, R.string.group_done).flatMap { g ->
            (1..9).flatMap { n -> rule.onAllNodes(hasContentDescription(heading(g, n))).fetchSemanticsNodes().map { "${str(g)} $n" to it.boundsInRoot } }
        }
        return (heads + cards.map { (n, b) -> (if (b.left > left) "  $n" else n) to b }).sortedBy { it.second.top }.map { it.first }
    }

    private val needs get() = str(R.string.group_needs)
    private val working get() = str(R.string.group_working)
    private val done get() = str(R.string.group_done)
    private fun startedBy(name: String = main) = str(R.string.iso_started_by, name)

    /**
     * [starter]'s agents mark tapped, as a person opens its row: the isolated sessions under a session are shut behind the
     * mark until then. The mark on that card, by where it is, since two servers can each have one.
     */
    private fun openFold(starter: String) {
        val card = bounds(starter)
        val mark = hasAnyMark()
        val at = rule.onAllNodes(mark).fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.center.y in card.top..card.bottom }
        assertTrue("no agents mark on $starter's card", at >= 0)
        rule.onAllNodes(mark)[at].performClick()
        rule.waitForIdle()
    }

    private fun hasAnyMark() = hasContentDescription(", show", substring = true)

    private fun tap(said: String) {
        rule.onNodeWithContentDescription(said).performClick()
        rule.waitForIdle()
    }

    // ─── In the list ───

    @Test fun theySitUnderTheirStarterInItsGroupInTheListsOrder() {
        home(family(second = ChatState.Busy))
        openFold(main)
        assertEquals(
            listOf("$working 1", "Tidy the parser", "$done 5", "Alpha release", main, "  $links", "  $shots", "Zeta cleanup"),
            reads(),
        )
        // Slightly in, to the same end, and as wide as that leaves.
        assertEquals(16f * rule.density.density, bounds(links).left - bounds(main).left, 1f)
        assertEquals(bounds(main).right, bounds(links).right, 0.5f)
        // No "from" line: the place says it. A screen reader hears whose each is, once, and the starter is no one's.
        for (child in listOf(links, shots)) assertEquals(said(child).toString(), 1, said(child).count { startedBy() in it })
        assertTrue(said(main).none { startedBy("") in it })
        rule.onNode(hasText(links)).performClick()
        assertEquals(listOf("session:s-links"), spy.opened)
        rule.snap("home_started_under")
    }

    @Test fun theLineIsntLostAmongTheStarChartsOwn() {
        home(family(second = ChatState.Busy), chart = true)
        openFold(main)
        rule.snap("home_started_over_chart")
    }

    @Test fun aWorkingOneUnderACompletedOneIsStillAWorkingOne() {
        // Smart's swipe ends a finished job and leaves a working one alone: each by its own state, not by the group it's drawn in.
        // The finished one to compare with is its starter: an isolated session that finished isn't listed under it any more.
        val job = { c: Chat -> c.copy(agentJob = "j-${c.ref}", agentRunning = true) }
        home(DemoStation(sessions = others + job(starter()) + kids().take(1).map(job), approvals = emptyMap()))
        openFold(main)
        assertEquals(emptyList<String>(), rule.onNode(hasText(links)).customActions())
        assertEquals(listOf(str(R.string.session_stop)), rule.onNode(hasText(main)).customActions())
    }

    private fun isolatedMark(n: Int, show: Boolean) =
        hasContentDescription(str(if (show) R.string.agents_fold_show_said else R.string.agents_fold_hide_said, context.resources.getQuantityString(R.plurals.agents_fold_isolated, n, n)))

    private fun listed(name: String) = rule.onAllNodes(card(name)).fetchSemanticsNodes().isNotEmpty()

    @Test fun anIsolatedSessionWhoseTurnFinishedIsNeitherListedNorCountedUnderItsStarter() {
        // Owner, 2026-12-20: only those that work or wait for the person. Resting is "finished, ready for a new prompt".
        home(family(second = ChatState.Resting))
        rule.onNode(isolatedMark(1, show = true)).assertExists()
        openFold(main)
        rule.onNode(isolatedMark(1, show = false)).assertExists()
        assertTrue("the one going on is listed", listed(links))
        assertFalse("the finished one is not", listed(shots))
    }

    @Test fun aStarterWhoseIsolatedSessionsAllFinishedHasNoMark() {
        home(DemoStation(sessions = others + starter() + kids(ChatState.Resting), approvals = emptyMap()))
        assertTrue(listed(main))
        assertEquals("no mark on any card", 0, rule.onAllNodes(hasAnyMark() or hasContentDescription(", hide", substring = true)).fetchSemanticsNodes().size)
        assertFalse(listed(links))
        assertFalse(listed(shots))
    }

    @Test fun oneThatNeedsTheOwnerStandsInNeedsInputWithWhoseItIsAndGoesBack() {
        val hub = family(ChatState.YourTurn, ChatState.Busy)
        home(hub)
        openFold(main)
        assertEquals(
            listOf("$needs 1", links, "$working 1", "Tidy the parser", "$done 4", "Alpha release", main, "  $shots", "Zeta cleanup"),
            reads(),
        )
        assertEquals(1, said(links).count { it == startedBy() + "." })
        rule.snap("home_started_needs_input")
        hub.sessionList = others + starter() + kids(ChatState.Busy, ChatState.Busy)
        rule.waitForIdle()
        assertEquals("  $links", reads()[5])
        assertEquals("$done 5", reads()[2])
    }

    @Test fun aQuestionIsSeenWhileTheStartersGroupIsFolded() {
        home(family(ChatState.YourTurn))
        // Its other isolated session finished, so Completed counts the three it shows (the heading counts what it shows).
        tap(heading(R.string.group_done, 3))
        assertEquals(listOf("$needs 1", links, "$working 1", "Tidy the parser", "$done 3"), reads())
        assertEquals(1, said(links).count { it == startedBy() + "." })
    }

    @Test fun withTheStartersGroupFoldedAWorkingOneStandsInItsOwn() {
        home(family(second = ChatState.Busy))
        openFold(main)
        tap(heading(R.string.group_done, 5))
        // Both go on, so both stand in Working; the starter is folded away in its own group.
        assertEquals(listOf("$working 3", links, shots, "Tidy the parser", "$done 3"), reads())
        assertEquals(1, said(links).count { it == startedBy() + "." })
        rule.snap("home_started_starter_folded")
        tap(heading(R.string.group_done, 3))
        assertEquals(listOf("$working 1", "Tidy the parser", "$done 5", "Alpha release", main, "  $links", "  $shots", "Zeta cleanup"), reads())
        // The other way round: its own group folded, it's under its starter all the same.
        tap(heading(R.string.group_working, 1))
        assertEquals("  $links", reads()[4])
    }

    @Test fun aFilterHidesOneWithoutTheOther() {
        home(family(second = ChatState.Busy))
        openFold(main)
        HomeFilterPref.set(context, HomeFilter(groups = setOf(HomeGroup.Working)))
        rule.waitForIdle()
        assertEquals(listOf("$working 3", links, shots, "Tidy the parser"), reads())
        assertEquals(1, said(links).count { it == startedBy() + "." })
        HomeFilterPref.set(context, HomeFilter(groups = setOf(HomeGroup.Completed)))
        rule.waitForIdle()
        assertEquals(listOf("$done 3", "Alpha release", main, "Zeta cleanup"), reads())
    }

    @Test fun theSearchFindsOneWithoutTheOther() {
        home(family())
        rule.onNodeWithContentDescription(str(R.string.home_search)).performClick()
        rule.waitForIdle()
        fun look(words: String): List<String> {
            rule.onNode(hasSetTextAction()).performTextReplacement(words)
            rule.waitForIdle()
            return reads()
        }
        assertEquals(listOf("$working 1", links), look(links))
        assertEquals(1, said(links).count { it == startedBy() + "." })
        assertEquals(listOf("$done 1", main), look(main))
    }

    @Test fun aStarterThatEndsOrIsRemovedLeavesItBehindInItsOwnGroup() {
        val hub = family()
        home(hub)
        hub.sessionList = others + starter().copy(stage = ChatStage.Over) + kids()
        rule.waitForIdle()
        assertEquals(listOf("$working 2", links, "Tidy the parser", "$done 3", "Alpha release", shots, "Zeta cleanup"), reads())
        assertEquals(1, said(links).count { it == startedBy() + "." })
        rule.snap("home_started_starter_ended")
        // Gone from the server: whose it was isn't known any more, and nothing is said of it.
        hub.sessionList = others + kids()
        rule.waitForIdle()
        assertEquals(listOf("$working 2", links, "Tidy the parser", "$done 3", "Alpha release", shots, "Zeta cleanup"), reads())
        assertTrue(said(links).none { startedBy("") in it })
    }

    @Test fun anUnknownIdOrItsOwnSaysNothing() {
        home(station(starter(), kid("s-links", links, ChatState.Resting, "", by = "s-nobody"), kid("s-shots", shots, ChatState.Resting, "", by = "s-shots")))
        assertEquals(listOf("$done 3", links, main, shots), reads())
        for (n in listOf(links, shots)) assertTrue(said(n).none { startedBy("") in it })
    }

    @Test fun onTwoServersWithTheSameIdsEachSitsUnderItsOwn() {
        val vega = station(starter(), kid("s-links", links, ChatState.Busy, "Bash: npm run links"))
        val pico = station(starter().copy(name = "Zeta cleanup"), kid("s-links", shots, ChatState.Busy, "Read: docs/shots.md"))
        val e = Everywhere(
            servers = listOf(
                ServerStatus("vega", "vega", ReachState.Open, needsYou = 0, active = true) to vega,
                ServerStatus("pico", "pico", ReachState.Open, needsYou = 0, active = false) to pico,
            ),
            pickedName = "vega", onOpen = { server, id -> spy.opened += "$server:$id" }, onNewSession = {},
        )
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        openFold(main)
        openFold("Zeta cleanup")
        assertEquals(listOf("$done 4", main, "  $links", "Zeta cleanup", "  $shots"), reads())
        assertTrue(said(shots).any { startedBy("Zeta cleanup") in it })
        rule.onNode(hasText(shots)).performClick()
        assertEquals(listOf("pico:s-links"), spy.opened)
        rule.snap("home_started_all_servers")
    }

    @Test fun fromTheServersOwnWords() {
        // Through the real hub, from a FakeDaemon over mutual TLS: the field as the server sends it.
        fun iso(by: String) = JSONObject().put("network", "internet").put("startedBy", by)
            .put("directories", JSONArray().put(JSONObject().put("location", "/srv/dev/app").put("isWritable", true)))
        val d = FakeDaemon("vega").also(daemons::add)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s-main", state = "resting", title = main),
                session("s-links", state = "busy", title = links) { put("isolation", iso("s-main")) },
            ),
        )
        Kernel.enrolled(Enrolment(d.base, "tok-vega", "vega", "m-vega", "dev-vega"))
        val deadline = System.nanoTime() + 10_000_000_000
        while (Kernel.allHubs.isEmpty() || Kernel.allHubs.any { it.reach.condition != ReachState.Open || !it.synced }) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > deadline) fail("not linked: ${Kernel.statuses}")
            Thread.sleep(3)
        }
        val hub = Kernel.allHubs.single()
        assertEquals("s-main", hub.chat("s-links")!!.isolation!!.startedBy)
        home(hub)
        openFold(main)
        assertEquals(listOf("$done 2", main, "  $links"), reads())
    }

    // ─── In the sessions' sheets ───

    private fun sheet(hub: Station, id: String, tab: Int) {
        rule.setContent {
            Harness(spy) { SessionSheet(hub, hub.chat(id)!!, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { spy.opened += "closed" }) }
        }
        rule.waitForIdle()
        rule.onNode(hasText(str(tab)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        rule.waitForIdle()
    }

    @Test fun theStartersAgentsTabListsThemWithTheirStateAndOpensThem() {
        val ended = kid("s-old", "Count the words", ChatState.Resting, "").copy(stage = ChatStage.Over, madeTime = 1)
        sheet(DemoStation(sessions = others + starter() + ended + kids() + kid("s-asks", "Compare the prices", ChatState.YourTurn, "Which shop?"), approvals = emptyMap()), "s-main", R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.iso_started)).assertExists()
        val state = mapOf(
            links to R.string.condition_active, shots to R.string.condition_resting,
            "Compare the prices" to R.string.condition_wants_you, "Count the words" to R.string.condition_concluded,
        )
        for ((name, word) in state) rule.onNode(hasText(name) and hasText(str(word))).assertExists()
        // What's open first; the ended one last, though it was started first.
        assertTrue(state.keys.filter { it != "Count the words" }.all { bounds(it).top < bounds("Count the words").top })
        rule.onAllNodes(hasText("Tidy the parser")).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        rule.snap("session_sheet_started")
        rule.onNode(hasText(links)).performScrollTo().performClick()
        assertEquals(listOf("closed", "session:s-links"), spy.opened)
    }

    @Test fun aSessionThatStartedNoneHasNoSuchPart() {
        sheet(family(), "s-zeta", R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.iso_started)).assertDoesNotExist()
    }

    @Test fun theChildsDetailsSayWhoStartedItAndOpenThat() {
        sheet(family(), "s-links", R.string.session_sheet_title)
        rule.onNodeWithText(startedBy()).performScrollTo().assertExists()
        rule.snap("session_sheet_started_by")
        rule.onNodeWithText(startedBy()).performClick()
        assertEquals(listOf("closed", "session:s-main"), spy.opened)
    }

    @Test fun aChildWhoseStarterIsntKnownSaysNothingOfIt() {
        sheet(station(*kids().toTypedArray()), "s-links", R.string.session_sheet_title)
        rule.onNode(hasText(startedBy(""), substring = true)).assertDoesNotExist()
        rule.onAllNodes(hasText(str(R.string.iso_runs_container), substring = true), useUnmergedTree = true).onFirst().assertExists()
    }
}

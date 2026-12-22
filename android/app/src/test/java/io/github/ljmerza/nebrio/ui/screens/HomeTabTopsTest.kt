package io.github.ljmerza.nebrio.ui.screens

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.AndroidCore
import io.github.ljmerza.nebrio.data.HostWords
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.StationViewModel
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.Enrolment
import io.github.ljmerza.nebrio.data.ChatStage
import io.github.ljmerza.nebrio.data.ServerStatus
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.ChatState
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.data.storage
import io.github.ljmerza.nebrio.ui.console.ConsoleHeadingNameTag
import io.github.ljmerza.nebrio.ui.home.Everywhere
import io.github.ljmerza.nebrio.ui.home.StartScreen
import io.github.ljmerza.nebrio.ui.home.Pane
import io.github.ljmerza.nebrio.ui.settings.OptionsTab
import io.github.ljmerza.nebrio.ui.theme.FontChoice
import io.github.ljmerza.nebrio.ui.theme.FontPref
import io.github.ljmerza.nebrio.ui.theme.TextSize
import kotlin.math.abs
import org.junit.After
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
 * Home with its bar over each tab, as RootScreen.kt draws it (the owner's screenshot, 2026-11-25: on Settings the bar covered
 * "Servers" and the top of the first server's card). Every tab's first heading starts below the bar, where Sessions'
 * does; the lists still scroll under the blurred bar. At the owner's width (378dp), his small text size (0.85) and his
 * font (Plus Jakarta Sans).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h900dp")
class HomeTabTopsTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val daemons = mutableListOf<FakeDaemon>()
    private val tab = mutableStateOf(Pane.Chats)
    /** The screen's own context: its words, as the tabs draw them. */
    private var ui: android.content.Context? = null

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
        FontPref.set(context, FontChoice.Original)
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        Kernel.holdReach(true)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
        TextSize.set(context, TextSize.SMALL)
        FontPref.set(context, FontChoice.Console)
    }

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    /** Pairs a scripted server called [name]; the last one paired is on screen. */
    private fun pair(name: String) {
        val d = FakeDaemon(name).also(daemons::add)
        d.snapshot = snapshot(name)
        Kernel.enrolled(Enrolment(d.base, "tok-$name", name, "m-$name", "dev-$name"))
    }

    private fun linked() = until("every server linked") { Kernel.allHubs.isNotEmpty() && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }

    private fun ended(id: String, name: String, agoMin: Long): Chat =
        Samples.session(id, name, ChatState.Resting, agoMin).copy(stage = ChatStage.Over)

    private fun sessions() = Samples.sessions() + listOf(ended("h-today", "Tidy the README", 1), ended("h-yday", "Port the plugin", 24 * 60))

    /** Home over [hub] (or [everywhere]) at the small text size, Settings drawn by the app's own tab over [vm]. */
    private fun home(hub: Station, vm: StationViewModel, everywhere: Everywhere? = null) {
        rule.setContent {
            ui = androidx.compose.ui.platform.LocalContext.current
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, TextSize.SMALL)) {
                    StartScreen(
                        hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {},
                        settings = { top -> OptionsTab(vm, top) },
                        everywhere = everywhere,
                        tabState = tab,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun show(t: Pane) {
        tab.value = t
        rule.waitForIdle()
    }

    /** The bar's lowest edge: its mark and every key it shows on this tab. */
    private fun barBottom(): Float {
        val labels = listOf(R.string.home_mark_label, R.string.servers_chip_label, R.string.fresh_chat, R.string.allowance).map { str(it) }
        val bottoms = labels.flatMap { l ->
            rule.onAllNodes(hasContentDescription(l, substring = true)).fetchSemanticsNodes().map { it.boundsInRoot.bottom }
        }
        assertTrue("the bar's mark is drawn", bottoms.isNotEmpty())
        return bottoms.max()
    }

    /**
     * The first heading down the screen: its words, and where its drawn words start. A folding heading (Sessions') is a
     * row whose node starts above its words, so its name's own part is measured; a plain one's node is its words.
     */
    private fun firstHeading(): Pair<String, Float> {
        val folding = rule.onAllNodes(hasTestTag(ConsoleHeadingNameTag), useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced }.map { "" to it.boundsInRoot.top }
        val plain = rule.onAllNodes(isHeading() and !hasClickAction()).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.map { n ->
            val words = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
            words to n.boundsInRoot.top
        }
        return (folding + plain).minBy { it.second }
    }

    /** Each tab's first heading is below the bar, where Sessions' first heading is. Every tab is checked before failing. */
    private fun checkTabs(settingsHeading: String) {
        val wrong = mutableListOf<String>()
        show(Pane.Chats)
        val (_, sessionsTop) = firstHeading()
        val sessionsBar = barBottom()
        if (sessionsTop < sessionsBar) wrong += "Sessions' heading (top $sessionsTop) is above the bar's bottom ($sessionsBar)"

        fun check(t: Pane, heading: String) {
            show(t)
            val (words, top) = firstHeading()
            val bar = barBottom()
            if (!words.startsWith(heading)) wrong += "$t's first heading is '$words', not '$heading'"
            if (top < bar) wrong += "$t's heading (top $top) is above the bar's bottom ($bar)"
            if (abs(top - sessionsTop) > 1f) wrong += "$t's heading starts at $top, Sessions' at $sessionsTop"
        }
        check(Pane.Past, str(R.string.past))
        check(Pane.Options, settingsHeading)
        if (wrong.isNotEmpty()) fail(wrong.joinToString("; "))
    }

    @Test fun oneServerEveryTabStartsBelowTheBar() {
        pair("vega")
        linked()
        val vm = StationViewModel(AndroidCore.app)
        home(DemoStation(sessions = sessions()), vm)
        checkTabs(ui!!.getString(R.string.computer))
        rule.snap("home_tab_top_settings_one_server")
        show(Pane.Past)
        rule.snap("home_tab_top_history")
    }

    /** Scrolled to its end, Settings' last row is whole above the tabs, with the tabs' blur clear of it too. */
    @Test fun settingsLastRowEndsAboveTheTabs() {
        pair("vega")
        linked()
        home(DemoStation(sessions = sessions()), StationViewModel(AndroidCore.app))
        show(Pane.Options)
        val last = hasText(str(R.string.about_github), substring = true) or hasContentDescription(str(R.string.about_github), substring = true)
        val list = rule.onAllNodes(hasScrollToIndexAction()).onFirst()
        list.performScrollToNode(hasAnyDescendant(last) or last)
        repeat(4) { list.performTouchInput { swipeUp(durationMillis = 400) } }
        rule.waitForIdle()
        val row = rule.onAllNodes(last).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        val tabs = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().minOf { it.boundsInRoot.top }
        val blur = with(rule.density) { 14.dp.toPx() }
        assertTrue("the last row ends at $row, the tabs start at $tabs and their blur $blur above", row <= tabs - blur)
    }

    @Test fun allServersEveryTabStartsBelowTheBar() {
        pair("vega")
        pair("pico")
        linked()
        Kernel.showAll()
        val vm = StationViewModel(AndroidCore.app)
        val vega = DemoStation(sessions = sessions())
        val pico = DemoStation(sessions = listOf(ended("h-pico", "Rotate the backups", 5)))
        val e = Everywhere(
            servers = listOf(
                ServerStatus("vega", "vega", ReachState.Open, needsYou = 0, active = true) to vega,
                ServerStatus("pico", "pico", ReachState.Open, needsYou = 0, active = false) to pico,
            ),
            pickedName = "vega", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(vega, vm, e)
        checkTabs(str(R.string.st_servers))
        rule.snap("home_tab_top_settings_all_servers")
        show(Pane.Past)
        rule.snap("home_tab_top_history_all_servers")
    }
}

package io.github.ljmerza.nebrio.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.StationException
import io.github.ljmerza.nebrio.data.Computer
import io.github.ljmerza.nebrio.data.ServerDebug
import io.github.ljmerza.nebrio.data.ServerUpdate
import io.github.ljmerza.nebrio.data.strings
import io.github.ljmerza.nebrio.ui.settings.AutoUpdateRow
import io.github.ljmerza.nebrio.ui.settings.ServerDebugRow
import io.github.ljmerza.nebrio.ui.settings.autoUpdateLine
import io.github.ljmerza.nebrio.ui.term.TtyScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [DemoStation] with the server's own settings answered and recorded: the auto-update switch, Open on the Mac. */
class ServerHub(val base: DemoStation = DemoStation()) : Station by base {
    val calls = mutableListOf<String>()
    var refusal: String? = null
    private fun <T> answer(call: String, ok: T): Result<T> {
        calls += call
        return refusal?.let { Result.failure(StationException(it)) } ?: Result.success(ok)
    }
    override suspend fun setAutoUpdate(on: Boolean): Result<Unit> = answer("setAutoUpdate($on)", Unit)
    override suspend fun setServerDebug(on: Boolean): Result<Unit> = answer("setServerDebug($on)", Unit)
    override suspend fun openOnComputer(sessionId: String): Result<Pair<String, Boolean>> = answer("openOnMac($sessionId)", "iTerm" to false)
}

/**
 * The Mac-only features on the phone's screens (docs/PROTOCOL.md, "Mac-only features"): the
 * terminal's Open on the Mac (a Mac only: a Linux server has no screen for it), and the server
 * section's Update this server automatically.
 */
@RunWith(RobolectricTestRunner::class)
class MacOnlyScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    // ─── Open on the Mac, in the terminal's top bar ───

    private fun terminal(platform: String, unavailable: Map<String, String>): ServerHub {
        val hub = ServerHub(DemoStation(mac = Samples.mac().copy(os = platform, missingFeatures = unavailable)))
        rule.setContent { Harness(spy) { TtyScreen(hub, Samples.DEPLOY, onBack = {}) } }
        rule.waitForIdle()
        return hub
    }

    @Test fun aMacsTerminalOpensInAWindowThere() {
        val hub = terminal(Computer.DARWIN, emptyMap())
        rule.onNode(hasContentDescription(str(R.string.view_on_computer))).performClick()
        rule.waitForIdle()
        assertEquals(listOf("openOnMac(${Samples.DEPLOY})"), hub.calls)
        assertTrue(spy.toasts.toString(), str(R.string.opened_on_computer, "iTerm") in spy.toasts)
    }

    @Test fun aLinuxServerHasNoWindowToOpen() {
        terminal(Computer.LINUX, mapOf(Computer.FEATURE_RAISE_WINDOW to "There's no display on this server to open a window on."))
        rule.onNode(hasContentDescription(str(R.string.view_on_computer))).assertDoesNotExist()
    }

    // ─── Update this server automatically ───

    private fun isSwitch() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    private fun autoUpdate(hub: Station, u: ServerUpdate) {
        rule.setContent { Harness(spy) { Column(Modifier.padding(16.dp)) { AutoUpdateRow(hub, u) } } }
        rule.waitForIdle()
    }

    @Test fun theServersOwnUpdateIsTurnedOnFromThePhone() {
        val hub = ServerHub()
        autoUpdate(hub, ServerUpdate(auto = false, available = true))
        rule.onNodeWithText(str(R.string.su_desc), substring = true).assertExists()
        rule.snap("settings_auto_update")
        rule.onNode(isSwitch()).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setAutoUpdate(true)"), hub.calls)
    }

    // ─── Server debug log ───

    @Test fun theServersDebugLogIsTurnedOnFromThePhone() {
        val hub = ServerHub()
        rule.setContent { Harness(spy) { Column(Modifier.padding(16.dp)) { ServerDebugRow(hub, ServerDebug(false)) } } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.sd_title)).assertExists()
        rule.onNodeWithText(str(R.string.sd_off)).assertExists()
        rule.onNode(isSwitch()).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setServerDebug(true)"), hub.calls)
    }

    @Test fun theServersDebugLogSaysWhenItEnds() {
        val until = System.currentTimeMillis() + 3_600_000
        rule.setContent { Harness(spy) { Column(Modifier.padding(16.dp)) { ServerDebugRow(ServerHub(), ServerDebug(true, until)) } } }
        rule.waitForIdle()
        val time = android.text.format.DateUtils.formatDateTime(context, until, android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY or android.text.format.DateUtils.FORMAT_ABBREV_WEEKDAY or android.text.format.DateUtils.FORMAT_SHOW_TIME)
        rule.onNodeWithText(str(R.string.sd_on, time)).assertExists()
    }

    @Test fun theServersOwnUpdateSaysWhyNotAndWhatItIsDoing() {
        assertEquals(str(R.string.su_unavailable, "a git checkout"), autoUpdateLine(context.resources.strings, { "an hour ago" }, ServerUpdate(auto = false, available = false, reason = "a git checkout")))
        assertEquals(str(R.string.su_installing, "v0.43.0"), autoUpdateLine(context.resources.strings, { "an hour ago" }, ServerUpdate(auto = true, available = true, state = ServerUpdate.INSTALLING, target = "v0.43.0")))
        // A daemon from before it stopped waiting.
        assertEquals(str(R.string.su_waiting, "v0.43.0"), autoUpdateLine(context.resources.strings, { "an hour ago" }, ServerUpdate(auto = true, available = true, state = ServerUpdate.WAITING, target = "v0.43.0")))
        val failed = autoUpdateLine(context.resources.strings, { "an hour ago" }, ServerUpdate(auto = true, available = true, failure = ServerUpdate.Failure("v0.43.0", "the install stopped", 1L, 2L)))
        assertEquals(str(R.string.su_failed_why, "0.43.0", "the install stopped") + " " + str(R.string.su_failed_again), failed)
        val gaveUp = autoUpdateLine(context.resources.strings, { "an hour ago" }, ServerUpdate(auto = true, available = true, failure = ServerUpdate.Failure("v0.43.0", null, 1L, null)))
        assertEquals(str(R.string.su_failed, "0.43.0") + " " + str(R.string.su_failed_final), gaveUp)
        val last = autoUpdateLine(context.resources.strings, { "an hour ago" }, ServerUpdate(auto = true, available = true, last = ServerUpdate.Last("v0.42.0", "v0.43.0", System.currentTimeMillis() - 3_600_000)))
        assertTrue(last, last.startsWith(str(R.string.su_desc) + "\n") && "v0.43.0" in last && "v0.42.0" in last && "an hour ago" in last)
    }

    @Test fun aFailedUpdateIsOnTheRow() {
        autoUpdate(ServerHub(), ServerUpdate(auto = true, available = true, failure = ServerUpdate.Failure("v0.43.0", "the new daemon didn’t answer, so the old one is back; still 0.42.0", 1L, 2L)))
        rule.onNodeWithText(str(R.string.su_failed_again), substring = true).assertExists()
        rule.snap("settings_auto_update_failed")
    }

    @Test fun aRefusedSwitchIsSaid() {
        val hub = ServerHub().apply { refusal = "This install can't update itself." }
        autoUpdate(hub, ServerUpdate(auto = false, available = true))
        rule.onNode(isSwitch()).performClick()
        rule.waitForIdle()
        assertEquals(listOf("This install can't update itself."), spy.toasts)
    }
}

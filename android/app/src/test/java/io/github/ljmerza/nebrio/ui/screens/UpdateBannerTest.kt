package io.github.ljmerza.nebrio.ui.screens

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.AndroidCore
import io.github.ljmerza.nebrio.data.AppOffer
import io.github.ljmerza.nebrio.data.AppUpgrader
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.UpgradeTrouble
import io.github.ljmerza.nebrio.data.UpgradeState
import io.github.ljmerza.nebrio.ui.update.UpgradeBannerHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The update's banner (ui/update): the step it's at, in its words and colour, with the one button that step has. Two
 * steps reached with no server at all: Android's permission still to give, and a download with nowhere to come from.
 */
@RunWith(RobolectricTestRunner::class)
class UpdateBannerTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val offer = AppOffer("9.9.9", 2_000_000_000, "")

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(app)
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
    }

    @After fun tearDown() {
        AppUpgrader.setAside(app)
        AppUpgrader.sweep(app)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun until(what: String, cond: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${AppUpgrader.step})")
            Thread.sleep(3)
        }
    }

    private fun banner(covered: Boolean = false) {
        rule.setContent { Harness(spy) { UpgradeBannerHost(covered = covered) } }
        rule.waitForIdle()
    }

    @Test fun thePermissionStepAsksForItWithAllow() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        AppUpgrader.begin(app, offer)
        assertEquals(UpgradeState.AwaitingLeave(offer.build), AppUpgrader.step)
        banner()
        rule.onNodeWithText(str(R.string.upgrade_permission)).assertExists()
        rule.onNodeWithText(str(R.string.upgrade_let)).assertExists()
        rule.onNodeWithText("9.9.9").assertExists()
        rule.snap("update_banner_permission")
    }

    @Test fun aFailureSaysWhatStoppedItWithTryAgain() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        AppUpgrader.begin(app, offer)
        until("the download fails") { AppUpgrader.step is UpgradeState.Broke }
        assertEquals(UpgradeTrouble.Offline, (AppUpgrader.step as UpgradeState.Broke).trouble)
        banner()
        rule.onNodeWithText(str(R.string.upgrade_broke)).assertExists()
        rule.onNodeWithText(str(R.string.upgrade_snag_signal)).assertExists()
        rule.onNodeWithText(str(R.string.redo_attempt)).assertExists()
        rule.snap("update_banner_failed")
    }

    @Test fun aNoticeCoversIt() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        AppUpgrader.begin(app, offer)
        banner(covered = true)
        rule.onNodeWithText(str(R.string.upgrade_permission)).assertDoesNotExist()
    }
}

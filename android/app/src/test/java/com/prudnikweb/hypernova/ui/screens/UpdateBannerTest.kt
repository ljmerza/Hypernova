package com.prudnikweb.hypernova.ui.screens

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.AppUpdate
import com.prudnikweb.hypernova.data.AppUpdater
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.data.UpdateFailure
import com.prudnikweb.hypernova.data.UpdateState
import com.prudnikweb.hypernova.ui.update.UpdateBannerHost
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
    private val offer = AppUpdate("9.9.9", 2_000_000_000, "")

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(app)
        for (s in Core.servers.toList()) Core.forget(s.id)
    }

    @After fun tearDown() {
        AppUpdater.dismiss(app)
        AppUpdater.cleanUp(app)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun until(what: String, cond: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${AppUpdater.state})")
            Thread.sleep(3)
        }
    }

    private fun banner(covered: Boolean = false) {
        rule.setContent { Harness(spy) { UpdateBannerHost(covered = covered) } }
        rule.waitForIdle()
    }

    @Test fun thePermissionStepAsksForItWithAllow() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        AppUpdater.start(app, offer)
        assertEquals(UpdateState.NeedsPermission(offer.versionCode), AppUpdater.state)
        banner()
        rule.onNodeWithText(str(R.string.update_permission)).assertExists()
        rule.onNodeWithText(str(R.string.update_allow)).assertExists()
        rule.onNodeWithText("9.9.9").assertExists()
        rule.snap("update_banner_permission")
    }

    @Test fun aFailureSaysWhatStoppedItWithTryAgain() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        AppUpdater.start(app, offer)
        until("the download fails") { AppUpdater.state is UpdateState.Failed }
        assertEquals(UpdateFailure.Network, (AppUpdater.state as UpdateState.Failed).failure)
        banner()
        rule.onNodeWithText(str(R.string.update_failed).uppercase()).assertExists()
        rule.onNodeWithText(str(R.string.update_fail_network)).assertExists()
        rule.onNodeWithText(str(R.string.try_again)).assertExists()
        rule.snap("update_banner_failed")
    }

    @Test fun aNoticeCoversIt() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        AppUpdater.start(app, offer)
        banner(covered = true)
        rule.onNodeWithText(str(R.string.update_permission)).assertDoesNotExist()
    }
}

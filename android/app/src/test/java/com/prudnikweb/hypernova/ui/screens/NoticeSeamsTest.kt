package com.prudnikweb.hypernova.ui.screens

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.UpgradeState
import com.prudnikweb.hypernova.ui.AndroidUiPlatform
import com.prudnikweb.hypernova.ui.platform.AppUpdate
import com.prudnikweb.hypernova.ui.platform.Copier
import com.prudnikweb.hypernova.ui.platform.SharedUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The two seams the notices above Home's list will read (docs/PLATFORMS.md, "Notices above the list: what's left"), as the phone
 * answers them: the clipboard's text for Paste ([Copier.pasted], by `pasteboardText`), and the update it can start
 * ([com.prudnikweb.hypernova.ui.platform.UiDevice.appUpdate], by `AppUpgrader.begin`).
 */
@RunWith(RobolectricTestRunner::class)
class NoticeSeamsTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val offer = AppOffer("9.9.9", 2_000_000_000, "")

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(app)
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        SharedUi.install(AndroidUiPlatform)
    }

    @After fun tearDown() {
        AppUpgrader.setAside(app)
        AppUpgrader.sweep(app)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun copier(): Copier {
        var found: Copier? = null
        rule.setContent { found = SharedUi.platform.device.copier() }
        rule.waitForIdle()
        return checkNotNull(found)
    }

    private fun board() = app.getSystemService(ClipboardManager::class.java)

    @Test fun anEmptyClipboardHasNothingToPaste() {
        board().clearPrimaryClip()
        assertNull(copier().pasted())
    }

    @Test fun aClipboardWithTextPastesIt() {
        board().setPrimaryClip(ClipData.newPlainText("code", "ABCD-2345"))
        assertEquals("ABCD-2345", copier().pasted())
    }

    @Test fun whatTheAppCopiesIsWhatItPastes() {
        val c = copier()
        c.copy("a code", "WXYZ-6789")
        assertEquals("WXYZ-6789", c.pasted())
    }

    @Test fun emptyTextIsNothingToPaste() {
        board().setPrimaryClip(ClipData.newPlainText("code", ""))
        assertNull(copier().pasted())
    }

    @Test fun theUpdateStartsAnUpgradeAndHasNoStepToSay() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        var update: AppUpdate? = null
        rule.setContent { update = SharedUi.platform.device.appUpdate() }
        rule.waitForIdle()
        assertNotNull(update)
        assertNull("the phone installs its own update, so it has no command to say", update!!.step)
        val begin = checkNotNull(update!!.begin)
        begin(offer)
        assertEquals("it's AppUpgrader.begin", UpgradeState.AwaitingLeave(offer.build), AppUpgrader.step)
        assertEquals(offer, AppUpgrader.offer)
    }
}

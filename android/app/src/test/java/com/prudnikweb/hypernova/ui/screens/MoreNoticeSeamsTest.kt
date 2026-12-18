package com.prudnikweb.hypernova.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.TipIds
import com.prudnikweb.hypernova.ui.AndroidUiPlatform
import com.prudnikweb.hypernova.ui.home.phoneDate
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.TipsLedger
import com.prudnikweb.hypernova.ui.tips.Tips
import com.prudnikweb.hypernova.ui.tips.TipsSeen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The two seams the login-expiry and tips cards read, as the phone answers them: its own date format (`phoneDate`) and the tips it has
 * seen (`TipsSeen`, a set in its preferences). And the tips' ids that the desktop's ledger counts from are the page's, in its order.
 */
@RunWith(RobolectricTestRunner::class)
class MoreNoticeSeamsTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(app)
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        SharedUi.install(AndroidUiPlatform)
    }

    @Test fun aDateIsThePhonesOwn() {
        var date: ((Long) -> String)? = null
        rule.setContent { date = SharedUi.platform.clock.mediumDate() }
        rule.waitForIdle()
        val at = 1_800_000_000_000L
        assertEquals(phoneDate(app, at), date!!(at))
        assertEquals("Jan 15, 2027", date!!(at))
    }

    @Test fun theTipsLedgerIsTipsSeen() {
        TipsSeen.set(app, setOf("home-menu"))
        var ledger: TipsLedger? = null
        rule.setContent { ledger = SharedUi.platform.device.tipsLedger() }
        rule.waitForIdle()
        assertNotNull(ledger)
        assertEquals(TipsSeen.unseen(app), ledger!!.unseen())
        ledger!!.see(listOf("home-fold"))
        assertEquals(setOf("home-menu", "home-fold"), TipsSeen.seen(app))
        TipsSeen.set(app, Tips.ids)
    }

    @Test fun theSharedIdsAreThePagesInItsOrder() {
        assertEquals(Tips.all.map { it.id }, TipIds.all)
    }
}

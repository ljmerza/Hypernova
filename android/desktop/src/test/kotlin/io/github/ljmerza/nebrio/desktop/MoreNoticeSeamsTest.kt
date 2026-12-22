package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.TipIds
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.data.TipsLedger
import java.text.DateFormat
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * The two seams the login-expiry and tips cards read, as the desktop answers them: a date in this computer's own medium format
 * ([io.github.ljmerza.nebrio.ui.platform.UiClock.mediumDate]) and what this install has seen of the tips
 * ([io.github.ljmerza.nebrio.ui.platform.UiDevice.tipsLedger]), kept in its own prefs file.
 */
@OptIn(ExperimentalTestApi::class)
class MoreNoticeSeamsTest {
    @Test fun aDateIsInThisComputersMediumFormat() = runDesktopComposeUiTest(600, 400) {
        DesktopRig.shell
        var date: ((Long) -> String)? = null
        setContent { date = SharedUi.platform.clock.mediumDate() }
        waitForIdle()
        val at = 1_800_000_000_000L
        assertEquals(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at)), date!!(at))
    }

    @Test fun theTipsLedgerStartsWithEveryTipUnseenAndKeepsWhatItSees() = runDesktopComposeUiTest(600, 400) {
        DesktopRig.reset()
        DesktopRig.unseeTips()
        DesktopRig.shell
        var ledger: TipsLedger? = null
        setContent { ledger = SharedUi.platform.device.tipsLedger() }
        waitForIdle()
        assertNotNull(ledger)
        assertEquals(TipIds.all, ledger!!.unseen())
        ledger!!.see(TipIds.all.take(2))
        assertEquals(TipIds.all.drop(2), ledger!!.unseen())
        // A ledger made again over the same files finds the same.
        var again: TipsLedger? = null
        setContent { again = SharedUi.platform.device.tipsLedger() }
        waitForIdle()
        assertEquals(TipIds.all.drop(2), again!!.unseen())
        DesktopRig.reset()
    }
}

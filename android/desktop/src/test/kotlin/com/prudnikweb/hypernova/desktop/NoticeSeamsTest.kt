package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.ui.platform.AppUpdate
import com.prudnikweb.hypernova.ui.platform.Copier
import com.prudnikweb.hypernova.ui.platform.SharedUi
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two seams the notices above Home's list will read (docs/PLATFORMS.md, "Notices above the list: what's left"): what the clipboard
 * holds for Paste ([Copier.pasted]) and what this app can do about its own newer version ([com.prudnikweb.hypernova.ui.platform.UiDevice.appUpdate]).
 * The clipboard is a test one, never the system's.
 */
@OptIn(ExperimentalTestApi::class)
class NoticeSeamsTest {
    private fun copierOver(board: Clipboard?): Copier = AwtCopier { board }

    @Test fun anEmptyClipboardHasNothingToPaste() {
        assertNull(copierOver(Clipboard("test")).pasted())
    }

    @Test fun aClipboardWithTextPastesIt() {
        val board = Clipboard("test").apply { setContents(StringSelection("ABCD-2345"), null) }
        assertEquals("ABCD-2345", copierOver(board).pasted())
    }

    @Test fun whatTheAppCopiesIsWhatItPastes() {
        val copier = copierOver(Clipboard("test"))
        copier.copy("a code", "WXYZ-6789")
        assertEquals("WXYZ-6789", copier.pasted())
    }

    @Test fun emptyTextIsNothingToPaste() {
        assertNull(copierOver(Clipboard("test").apply { setContents(StringSelection(""), null) }).pasted())
    }

    @Test fun aClipboardOfSomethingThatIsntTextHasNothingToPaste() {
        val picture = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
            override fun getTransferData(flavor: DataFlavor): Any = throw UnsupportedFlavorException(flavor)
        }
        assertNull(copierOver(Clipboard("test").apply { setContents(picture, null) }).pasted())
    }

    @Test fun aClipboardThatRefusesIsNothingToPasteAndNeverThrows() {
        val refusing = object : Clipboard("refusing") {
            override fun isDataFlavorAvailable(flavor: DataFlavor): Boolean = throw IllegalStateException("clipboard unavailable")
            override fun getContents(requestor: Any?): Transferable = throw IllegalStateException("clipboard unavailable")
        }
        assertNull(copierOver(refusing).pasted())
    }

    @Test fun noClipboardAtAllIsNothingToPasteAndNothingToCopyTo() {
        val copier = copierOver(null)
        assertNull(copier.pasted())
        copier.copy("a code", "x")
    }

    @Test fun theWindowsOwnCopierIsOneThatPastes() = runDesktopComposeUiTest(600, 400) {
        DesktopRig.shell
        var copier: Copier? = null
        setContent { copier = SharedUi.platform.device.copier() }
        waitForIdle()
        assertTrue(copier is AwtCopier)
    }

    @Test fun thereIsNoUpdateToStartHereAndTheStepIsGetClient() = runDesktopComposeUiTest(600, 400) {
        DesktopRig.shell
        var update: AppUpdate? = null
        setContent { update = SharedUi.platform.device.appUpdate() }
        waitForIdle()
        assertNotNull(update)
        assertNull("this app isn't installed over itself", update!!.begin)
        assertEquals("Update this app with get-client.sh.", update!!.step)
        assertEquals(Ui.desk_gap_app_step.text(), update!!.step)
    }
}

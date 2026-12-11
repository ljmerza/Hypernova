package com.prudnikweb.hypernova.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.ui.test.assertIsEnabled
import org.robolectric.Shadows.shadowOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.EnrolSteps
import com.prudnikweb.hypernova.data.EnrolUrl
import com.prudnikweb.hypernova.data.EnrolUrls
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.ui.onboarding.OfferScreen
import com.prudnikweb.hypernova.ui.onboarding.Welcome
import com.prudnikweb.hypernova.ui.onboarding.EnrolScreen
import com.prudnikweb.hypernova.ui.onboarding.ScanCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pairing on the phone (ui/onboarding): the steps with Paste, which takes a link off the clipboard
 * or opens a field for one; adding a server with Cancel; then "Pairing with…", done, and each
 * failure with what the owner can do (Try again only where it can help). The pairing itself:
 * data/live/PairTest.
 */
@RunWith(RobolectricTestRunner::class)
class PairingScreensTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val spy = AppSpy()
    private val pasted = mutableListOf<String>()
    private val link = "https://192.168.1.20:47323/pair?c=c0de-1234&n=vega"

    @Before fun setUp() {
        resetPrefs()
        clipboard(null)
    }

    private fun clipboard(text: String?) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        if (text == null) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("link", text))
    }

    // ─── Stand-ins: the camera (none under Robolectric) and Android's "Allow the camera?" ───

    private var cameraOn = 0
    private var cameraStops = 0
    private var scanned: ((String) -> Unit)? = null
    private var cameraFails: (() -> Unit)? = null

    private fun camera(present: Boolean = true) = ScanCamera(
        present = { present },
        viewfinder = { modifier, onCode, onFailed ->
            scanned = onCode
            cameraFails = onFailed
            DisposableEffect(Unit) {
                cameraOn++
                onDispose { cameraStops++ }
            }
            Box(modifier)
        },
    )

    private val asked = mutableListOf<String>()
    private var answer = false
    private val permissions = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += input as String
                dispatchResult(requestCode, answer)
            }
        }
    }

    private fun allowCamera(allowed: Boolean) {
        val app = shadowOf(context as android.app.Application)
        if (allowed) app.grantPermissions(Manifest.permission.CAMERA) else app.denyPermissions(Manifest.permission.CAMERA)
    }

    private fun onboarding(onClose: (() -> Unit)? = null, cam: ScanCamera = camera()) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides permissions) {
                    Welcome(onPaste = { pasted += it }, onClose = onClose, camera = cam)
                }
            }
        }
        rule.waitForIdle()
    }

    private fun tapScan() {
        rule.onNodeWithText(str(R.string.onb_scan)).performClick()
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h1300dp")
    @Test fun theStepsAsAFreshInstallShowsThem() {
        onboarding()
        rule.onNodeWithText(str(R.string.welcome_heading)).assertExists()
        for (s in listOf(R.string.welcome_step1_heading, R.string.welcome_step2_heading, R.string.welcome_step3_heading)) rule.onNodeWithText(str(s)).assertExists()
        // No Cancel: there is nothing to go back to.
        rule.onNodeWithText(str(R.string.abort)).assertDoesNotExist()
        rule.snap("onboarding")
    }

    @Test fun pasteTakesALinkOffTheClipboard() {
        clipboard("from the server: $link thanks")
        onboarding()
        rule.onNodeWithText(str(R.string.welcome_insert)).performScrollTo().performClick()
        assertEquals(listOf("from the server: $link thanks"), pasted)
        assertEquals("c0de-1234", EnrolUrls.read(pasted.single())!!.passcode)
    }

    @Test fun withoutALinkOnTheClipboardAFieldTakesOne() {
        clipboard("not a link")
        onboarding()
        rule.onNodeWithText(str(R.string.welcome_insert)).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(pasted.isEmpty())
        rule.onNodeWithText(str(R.string.welcome_insert_help)).assertExists()
        // Pair waits for words.
        rule.onNodeWithText(str(R.string.welcome_enrol)).performScrollTo().assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput(link)
        rule.onNodeWithText(str(R.string.welcome_enrol)).performScrollTo().performClick()
        assertEquals(listOf(link), pasted)
    }

    @Config(qualifiers = "+h1300dp")
    @Test fun addingAServerSaysSoAndCanBeCancelled() {
        var closed = 0
        onboarding(onClose = { closed++ })
        rule.onNodeWithText(str(R.string.onb_title_add)).assertExists()
        rule.onNodeWithText(str(R.string.onb_intro_add)).assertExists()
        rule.onNodeWithText(str(R.string.abort)).performClick()
        assertEquals(1, closed)
        rule.snap("onboarding_add")
    }

    // ─── Scan ───

    @Test fun scanWithTheCameraAllowedOpensAtOnceAndAsksNothing() {
        allowCamera(true)
        onboarding()
        rule.onNodeWithText(str(R.string.scan_title)).assertDoesNotExist()
        tapScan()
        assertTrue("asked for nothing", asked.isEmpty())
        rule.onNodeWithText(str(R.string.scan_title)).assertExists()
        assertEquals(1, cameraOn)
    }

    @Config(qualifiers = "+h900dp")
    @Test fun whatItReadsGoesStraightOnWithNoTapAndTheCameraStops() {
        allowCamera(true)
        onboarding()
        tapScan()
        rule.snap("scan")
        val code = "https://192.168.1.20:47323/pair?c=c0de-1234&n=vega"
        rule.runOnIdle { scanned!!(code) }
        rule.waitForIdle()
        assertEquals(listOf(code), pasted)
        assertEquals("the camera stops as the screen goes", 1, cameraStops)
        rule.onNodeWithText(str(R.string.scan_title)).assertDoesNotExist()
    }

    /** It's the pairing screen that refuses it, in its own words (anUnreadableLinkSaysItIsntOne): the camera isn't left running over it. */
    @Test fun aCodeThatIsntALinkLeavesTheCameraToo() {
        allowCamera(true)
        onboarding()
        tapScan()
        rule.runOnIdle { scanned!!("https://example.com/menu") }
        rule.waitForIdle()
        assertEquals(listOf("https://example.com/menu"), pasted)
        assertEquals(1, cameraStops)
        assertEquals(null, EnrolUrls.read(pasted.single()))
    }

    @Test fun cancelAndBackStopTheCamera() {
        allowCamera(true)
        onboarding()
        tapScan()
        rule.onNodeWithText(str(R.string.abort)).performClick()
        rule.waitForIdle()
        assertEquals(1, cameraStops)
        tapScan()
        assertEquals(2, cameraOn)
        systemBack()
        assertEquals(2, cameraStops)
        rule.onNodeWithText(str(R.string.onb_scan)).assertExists()
        assertTrue(pasted.isEmpty())
    }

    @Test fun theCameraIsAskedForOnlyOnTheTapAndOpensWhenAllowed() {
        allowCamera(false)
        answer = true
        onboarding()
        assertTrue("nothing asked on the way in", asked.isEmpty())
        tapScan()
        assertEquals(listOf(Manifest.permission.CAMERA), asked)
        rule.onNodeWithText(str(R.string.scan_title)).assertExists()
    }

    @Config(qualifiers = "+h900dp")
    @Test fun refusedSaysSoOffersPasteAndDoesntAskAgainByItself() {
        allowCamera(false)
        answer = false
        clipboard(link)
        onboarding()
        tapScan()
        assertEquals("once", 1, asked.size)
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        assertEquals("not in a loop", 1, asked.size)
        rule.onNodeWithText(str(R.string.onb_scan_refused)).assertExists()
        rule.onNodeWithText(str(R.string.scan_title)).assertDoesNotExist()
        assertEquals(0, cameraOn)
        rule.snap("scan_refused")
        // Scan stays, for when it's allowed in Android's settings: another tap, another ask.
        tapScan()
        assertEquals(2, asked.size)
        rule.onNodeWithText(str(R.string.welcome_insert)).performClick()
        assertEquals(listOf(link), pasted)
    }

    @Test fun aCameraThatWontStartSaysSoAndOffersPaste() {
        allowCamera(true)
        clipboard(link)
        onboarding()
        tapScan()
        rule.runOnIdle { cameraFails!!() }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.scan_failed)).assertExists()
        assertEquals(1, cameraStops)
        rule.onNodeWithText(str(R.string.welcome_insert)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(link), pasted)
        rule.onNodeWithText(str(R.string.scan_title)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1300dp")
    @Test fun aPhoneWithNoCameraHasOnlyPaste() {
        onboarding(cam = camera(present = false))
        rule.onNodeWithText(str(R.string.onb_scan)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.onb_step3_title_paste)).assertExists()
        rule.onNodeWithText(str(R.string.welcome_insert)).assertExists()
    }

    // ─── "Add this server?": a link from outside the app ───

    private val offered = EnrolUrls.read(
        "hypernova://pair?v=1&u=https%3A%2F%2F203.0.113.9%3A47323&c=c0de-1234&n=vega&fp=${"a".repeat(64)}&lan=192.168.1.20,192.168.1.21&lp=47323",
    )!!
    private var adds = 0

    private fun offer(l: EnrolUrl = offered) {
        rule.setContent { Harness(spy) { OfferScreen(l, onAdd = { adds++ }, onCancel = { closes++ }) } }
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h900dp")
    @Test fun itNamesTheServerAndEveryAddressTheCodeWouldGoTo() {
        offer()
        rule.onNodeWithText(str(R.string.pair_offer_title)).assertExists()
        rule.onNodeWithText(str(R.string.pair_offer_body)).assertExists()
        rule.onNodeWithText("vega").assertExists()
        // The listeners it would try, and `u` after them: a link can't show one and use another.
        for (place in listOf("192.168.1.20:47323", "192.168.1.21:47323", "203.0.113.9:47323")) rule.onNodeWithText(place).assertExists()
        rule.snap("pair_offer")
    }

    @Test fun manyAddressesAreCounted() {
        offer(offered.copy(localNet = List(9) { "10.0.0.$it" }))
        rule.onNodeWithText("10.0.0.3:47323").assertExists()
        rule.onNodeWithText("10.0.0.4:47323").assertDoesNotExist()
        rule.onNodeWithText(str(R.string.pair_offer_more, 6)).assertExists()
    }

    @Test fun addIsTheOneTapButNotInTheFirstMoment() {
        rule.mainClock.autoAdvance = false
        offer()
        rule.mainClock.advanceTimeByFrame()
        // A tap meant for what was on screen when the link arrived.
        rule.onNodeWithText(str(R.string.pair_offer_add)).assertIsNotEnabled().performClick()
        assertEquals(0, adds)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText(str(R.string.pair_offer_add)).assertIsEnabled().performClick()
        rule.mainClock.advanceTimeByFrame()
        assertEquals(1, adds)
    }

    @Test fun cancelAndBackAddNothing() {
        offer()
        rule.onNodeWithText(str(R.string.abort)).performClick()
        assertEquals(1, closes)
        systemBack()
        assertEquals(2, closes)
        assertEquals(0, adds)
    }

    // ─── The pairing's own screen ───

    private val pairLink = EnrolUrl("https://192.168.1.20:47323", "c0de-1234", "vega")
    private val retried = mutableListOf<EnrolUrl>()
    private var closes = 0
    private var dones = 0

    private fun pairScreen(flow: EnrolSteps) {
        var f by mutableStateOf(flow)
        rule.setContent { Harness(spy) { EnrolScreen(f, onRetry = { retried += it }, onClose = { closes++ }, onDone = { dones++ }) } }
        rule.waitForIdle()
    }

    @Test fun pairingSaysWhichComputerAndCanBeCancelled() {
        pairScreen(EnrolSteps.Busy(pairLink))
        rule.onNodeWithText(str(R.string.enrol_active, "vega")).assertExists()
        rule.onNodeWithText(str(R.string.abort)).performClick()
        assertEquals(1, closes)
    }

    @Test fun pairedSaysSoAndOpensTheApp() {
        AndroidCore.init(context as android.app.Application)
        pairScreen(EnrolSteps.Finished("vega"))
        rule.onNodeWithText(str(R.string.enrol_complete, "vega")).assertExists()
        rule.onNodeWithText(str(R.string.enrol_view)).performClick()
        assertEquals(1, dones)
    }

    @Test fun anExpiredCodeOffersNoTryAgain() {
        pairScreen(EnrolSteps.Broke(pairLink, Issue.CodeSpent, null))
        rule.onNodeWithText(str(R.string.enrol_lapsed)).assertExists()
        rule.onNodeWithText(str(R.string.redo_attempt)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.enrol_return)).performClick()
        assertEquals(1, closes)
    }

    @Test fun noCodeShownAndTooManyTriesSayWhatToDo() {
        pairScreen(EnrolSteps.Broke(pairLink, Issue.CodeSpent, null, cause = "linking_off"))
        rule.onNodeWithText(str(R.string.enrol_shut)).assertExists()
        rule.onNodeWithText(str(R.string.enrol_shut_detail)).assertExists()
    }

    @Test fun tooManyWrongCodesSaysHowLongToWait() {
        pairScreen(EnrolSteps.Broke(pairLink, Issue.CodeSpent, null, cause = "attempts_used_up", waitSeconds = 420))
        rule.onNodeWithText(str(R.string.enrol_too_several)).assertExists()
        // 420 s: 7 minutes.
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.enrol_too_several_detail, 7, 7)).assertExists()
    }

    @Test fun anUnreadableLinkSaysItIsntOne() {
        pairScreen(EnrolSteps.Broke(null, null, null))
        rule.onNodeWithText(str(R.string.enrol_invalid_tether)).assertExists()
        rule.onNodeWithText(str(R.string.enrol_invalid_tether_detail)).assertExists()
        rule.onNodeWithText(str(R.string.redo_attempt)).assertDoesNotExist()
    }

    @Test fun nobodyAnsweringOffersTryAgainWithTheSameLink() {
        pairScreen(EnrolSteps.Broke(pairLink, Issue.NoRoute, null))
        rule.onNodeWithText(str(R.string.enrol_broke, "vega")).assertExists()
        rule.onNodeWithText(str(R.string.redo_attempt)).performClick()
        assertEquals(listOf(pairLink), retried)
        rule.snap("pair_failed")
    }

    @Test fun theServersOwnWordsWhenItSaysWhatWentWrong() {
        pairScreen(EnrolSteps.Broke(pairLink, Issue.HostFault, "The pairing store is full."))
        rule.onNodeWithText("The pairing store is full.").assertExists()
    }

    private fun systemBack() {
        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()
    }
}

package com.prudnikweb.hypernova.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.EnrolSteps
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.RootScreen
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.MotionChoices
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A pairing link from outside the app (MainActivity's intent; HubViewModel.offerLink), the hostile
 * one above all: it does nothing until the tap, Cancel leaves nothing, and even after the tap it
 * neither replaces nor disconnects a server paired already. Through the real [Kernel], hubs and scripted
 * daemons; the screen itself: PairingScreensTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h900dp")
class OfferLinkTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val daemons = mutableListOf<FakeDaemon>()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    private fun until(what: String, cond: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!cond()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    private fun vega(): FakeDaemon {
        val d = FakeDaemon("vega").also(daemons::add)
        d.snapshot = snapshot("vega")
        Kernel.enrolled(Enrolment(d.base, "tok-vega", "vega", "m-vega", "dev-vega", certHash = "a".repeat(64)))
        linked("vega")
        return d
    }

    private fun linked(name: String) = until("$name linked") { Kernel.allHubs.isNotEmpty() && Kernel.everyHub.first { it.first.name == name }.second.reach.condition == ReachState.Open }

    /** A listener of its own, its own certificate, and an answer that says it is vega, its id included. */
    private fun impostor(): FakeDaemon {
        val d = FakeDaemon("vega", lan = true).also(daemons::add)
        d.snapshot = snapshot("vega")
        d.ok("POST", "/api/link-phone", JSONObject().put("secret", "tok-evil").put("phoneRef", "dev-evil").put("computer", JSONObject().put("ref", "m-vega").put("handle", "vega")))
        return d
    }

    private fun hostileLink(d: FakeDaemon) =
        "hypernova://pair?v=1&u=https%3A%2F%2F127.0.0.1%3A${d.lanPort}&c=stolen-code&n=vega&fp=${d.fingerprint}&lan=127.0.0.1&lp=${d.lanPort}"

    private fun FakeDaemon.pairCalls() = calls("POST", "/api/link-phone").size

    @Test fun aHostileLinkDoesNothingUntilTheTapAndCancelLeavesNothing() {
        vega()
        val evil = impostor()
        val vm = StationViewModel(AndroidCore.app)
        val id = Kernel.activeId
        val before = Kernel.servers.toList()
        vm.navigator.open(Screen.Backends)
        vm.addServer(true)

        vm.offerLink(hostileLink(evil))
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals("the screen", "vega", vm.offeredLink!!.computerName)
        assertEquals("nothing sent", 0, evil.pairCalls())
        assertNull(vm.enrolSteps)
        assertEquals(before, Kernel.servers)
        assertEquals(id, Kernel.activeId)
        assertEquals(Screen.Backends, vm.navigator.current)
        assertTrue(vm.addingServer)

        vm.declineOffer()
        assertNull(vm.offeredLink)
        assertEquals(0, evil.pairCalls())
        assertEquals(before, Kernel.servers)
        assertEquals(Screen.Backends, vm.navigator.current)
        assertTrue("where it was", vm.addingServer)
        assertEquals(ReachState.Open, Kernel.running!!.reach.condition)
    }

    /** Cancel spent nothing: the very same code still pairs when the owner means it. */
    @Test fun aCodeCancelledIsntSpent() {
        val d = impostor()
        val vm = StationViewModel(AndroidCore.app)
        vm.offerLink(hostileLink(d))
        vm.declineOffer()
        assertEquals(0, d.pairCalls())
        vm.offerLink(hostileLink(d))
        vm.acceptOffer()
        until("paired") { vm.enrolSteps is EnrolSteps.Finished }
        assertEquals(1, d.pairCalls())
        assertEquals("stolen-code", d.calls("POST", "/api/link-phone").single().json.getString("passcode"))
    }

    @Test fun afterTheTapItNeitherReplacesNorDisconnectsAServerPaired() {
        val real = vega()
        val evil = impostor()
        val vm = StationViewModel(AndroidCore.app)
        val realId = Kernel.activeId!!
        val realHub = Kernel.running!!

        vm.offerLink(hostileLink(evil))
        vm.acceptOffer()
        until("paired") { vm.enrolSteps is EnrolSteps.Finished }

        // Beside it, under an id of its own, whatever its answer claimed.
        assertEquals(2, Kernel.servers.size)
        val kept = Kernel.servers.first { it.id == realId }.pairing
        assertEquals("tok-vega", kept.secret)
        assertEquals(real.base, kept.address)
        assertEquals("a".repeat(64), kept.certHash)
        val added = Kernel.servers.first { it.id != realId }.pairing
        assertEquals("tok-evil", added.secret)
        assertTrue(added.address != kept.address)
        // The result names what was added, and the real one is still linked, on the same hub.
        assertEquals("vega", (vm.enrolSteps as EnrolSteps.Finished).computerName)
        assertEquals(ReachState.Open, realHub.reach.condition)
        assertTrue(realHub === Kernel.everyHub.first { it.first.id == realId }.second)
        assertEquals(0, real.calls("POST", "/api/link-phone").size)
    }

    @Test fun anIntentAsksFirstAndItsExtrasChooseNothing() {
        val a = vega()
        val aId = Kernel.activeId!!
        val b = FakeDaemon("mini").also(daemons::add)
        b.snapshot = snapshot("mini")
        Kernel.enrolled(Enrolment(b.base, "tok-mini", "mini", "m-mini", "dev-mini"))
        val bId = Kernel.activeId!!
        assertTrue(aId != bId)
        val evil = impostor()
        // As a web page can word it: intent://pair?…#Intent;scheme=hypernova;S.server=<id>;end
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(hostileLink(evil)), AndroidCore.app, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SERVER, aId)
        val made = Robolectric.buildActivity(MainActivity::class.java, intent).create()
        try {
            val vm = ViewModelProvider(made.get())[StationViewModel::class.java]
            assertEquals("vega", vm.offeredLink!!.computerName)
            assertEquals("the server on screen stays", bId, Kernel.activeId)
            assertEquals(0, evil.pairCalls())
            assertEquals(ReachState.Open, Kernel.everyHub.first { it.first.id == aId }.second.reach.condition)
            assertNull("handled once", made.get().intent.data)
            assertEquals("vega", a.name)
        } finally {
            made.destroy()
        }
        // A notification's own tap still chooses its server.
        val note = MainActivity.command(AndroidCore.app).setAction(MainActivity.ACTION_OPEN_CHAT)
            .putExtra(MainActivity.EXTRA_SERVER, aId).putExtra(MainActivity.EXTRA_CHAT, "s")
        Robolectric.buildActivity(MainActivity::class.java, note).create().destroy()
        assertEquals(aId, Kernel.activeId)
    }

    @Test fun aLinkOfOursThatCantBeReadSaysSoButNeverOverAPairingUnderWay() {
        val vm = StationViewModel(AndroidCore.app)
        vm.offerLink("hypernova://pair?v=1&c=no-address")
        assertTrue(vm.enrolSteps is EnrolSteps.Broke)
        vm.closeEnrolSteps()

        val slow = FakeDaemon("box").also(daemons::add)
        val gate = java.util.concurrent.CountDownLatch(1)
        slow.on("POST", "/api/link-phone") {
            gate.await()
            FakeDaemon.json(200, JSONObject().put("secret", "t").put("phoneRef", "d").put("computer", JSONObject().put("ref", "m-box").put("handle", "box")))
        }
        slow.snapshot = snapshot("box")
        vm.takeLink("hypernova://pair?v=1&u=${slow.base}&c=c&n=box")
        val working = vm.enrolSteps
        assertTrue(working is EnrolSteps.Busy)
        vm.offerLink("hypernova://pair?v=1&c=no-address")
        assertEquals(working, vm.enrolSteps)
        // A readable one asks, and Cancel leaves the pairing to finish.
        vm.offerLink("hypernova://pair?v=1&u=https%3A%2F%2F192.0.2.1%3A47323&c=other&n=evil")
        assertEquals(working, vm.enrolSteps)
        vm.declineOffer()
        gate.countDown()
        until("paired") { vm.enrolSteps is EnrolSteps.Finished }
        assertEquals("box", (vm.enrolSteps as EnrolSteps.Finished).computerName)
    }

    @Test fun inTheAppItCoversTheScreenAndCancelLeavesItAsItWas() {
        vega()
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent { CompositionLocalProvider(LocalMovement provides MotionChoices(subdued = true)) { RootScreen(vm) {} } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.pair_offer_title)).assertDoesNotExist()
        val evil = impostor()
        rule.runOnIdle { vm.offerLink(hostileLink(evil)) }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.pair_offer_title)).assertExists()
        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()
        assertNull("Back is Cancel", vm.offeredLink)
        assertEquals(Screen.Front, vm.navigator.current)
        assertEquals(0, evil.pairCalls())

        rule.runOnIdle { vm.offerLink(hostileLink(evil)) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText(str(R.string.pair_offer_add)).performClick()
        rule.waitForIdle()
        until("paired") { vm.enrolSteps is EnrolSteps.Finished }
        assertEquals(1, evil.pairCalls())
        assertNull(vm.offeredLink)
    }

    /** With no server yet the steps aren't behind the question, so the camera can't be running under it. */
    @Test fun nothingPairedTheStepsGiveWayToTheQuestion() {
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent { CompositionLocalProvider(LocalMovement provides MotionChoices(subdued = true)) { RootScreen(vm) {} } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.welcome_heading)).assertExists()
        rule.runOnIdle { vm.offerLink("hypernova://pair?v=1&u=https%3A%2F%2F192.0.2.1%3A47323&c=c&n=box") }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.welcome_heading)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.pair_offer_title)).assertExists()
        rule.onNodeWithText(str(R.string.abort)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.welcome_heading)).assertExists()
    }
}

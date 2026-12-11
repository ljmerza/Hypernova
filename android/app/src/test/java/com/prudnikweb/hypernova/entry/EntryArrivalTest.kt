package com.prudnikweb.hypernova.entry

import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.EnrolUrls
import com.prudnikweb.hypernova.data.UpgradeState
import com.prudnikweb.hypernova.entry.ArrivalStep.ClearPendingServer
import com.prudnikweb.hypernova.entry.ArrivalStep.HandOverShare
import com.prudnikweb.hypernova.entry.ArrivalStep.OfferLink
import com.prudnikweb.hypernova.entry.ArrivalStep.OpenServerSettings
import com.prudnikweb.hypernova.entry.ArrivalStep.OpenSession
import com.prudnikweb.hypernova.entry.ArrivalStep.SetPendingServer
import com.prudnikweb.hypernova.entry.ArrivalStep.StartUpdate
import com.prudnikweb.hypernova.entry.ArrivalStep.SwitchServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryArrivalTest {
    private val pairUri = "hypernova://pair?host=vega&code=1234"
    private val update = AppOffer("2.0", 20, "https://vega/app.apk")

    /** Only [pairUri] is a pairing link here (the host's stand-in knows none). */
    private val kinds: (String?) -> EnrolUrls.Sort? = { if (it == pairUri) EnrolUrls.Sort.Enrol else null }

    private fun command(action: String?, session: String? = null, server: String? = null, data: String? = null, view: Boolean = false) =
        IntentForm(action = action, dataString = data, isView = view, fromHistory = false, isCommand = true, session = session, server = server)

    private fun plan(
        intent: IntentForm,
        all: Boolean = false,
        share: Boolean = false,
        offer: AppOffer? = null,
    ): ArrivalPlan = Arrival.plan(intent, allServers = all, sharedOwns = { share }, updateOffer = { offer }, linkKind = kinds)

    // Outside intents

    @Test
    fun anOutsideIntentWithExtrasChangesNothingAndIsNotConsumed() {
        val outside = command(EntryNames.ACTION_OPEN_SESSION, session = "s1", server = "srv").copy(isCommand = false)
        val p = plan(outside, all = true, share = true, offer = update)
        assertEquals(emptyList<ArrivalStep>(), p.steps)
        assertFalse(p.consumed)
    }

    @Test
    fun anOutsideServerUpdateOrUpdateIsIgnored() {
        for (a in listOf(EntryNames.ACTION_UPDATE, EntryNames.ACTION_SERVER_UPDATE, "other")) {
            val p = plan(command(a, server = "srv").copy(isCommand = false), offer = update)
            assertEquals(emptyList<ArrivalStep>(), p.steps)
            assertFalse(p.consumed)
        }
    }

    @Test
    fun anOutsideShareIsNotHandedOver() {
        val p = plan(command("android.intent.action.SEND").copy(isCommand = false), share = true)
        assertEquals(emptyList<ArrivalStep>(), p.steps)
        assertFalse(p.consumed)
    }

    // Pairing links

    @Test
    fun aPairingLinkFromOutsideIsOfferedAndItsExtrasChooseNothing() {
        val link = IntentForm("android.intent.action.VIEW", pairUri, isView = true, fromHistory = false, isCommand = false, session = "s1", server = "srv")
        val p = plan(link, all = true)
        assertEquals(listOf(OfferLink(pairUri)), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun aPairingLinkAsACommandIsOfferedAndItsExtrasChooseNothing() {
        val link = command("android.intent.action.VIEW", session = "s1", server = "srv", data = pairUri, view = true)
        assertEquals(ArrivalPlan(listOf(OfferLink(pairUri)), true), plan(link))
        assertEquals(ArrivalPlan(listOf(OfferLink(pairUri)), true), plan(link, all = true))
    }

    @Test
    fun aViewOfAnotherLinkIsNotAPairingLink() {
        val other = IntentForm("android.intent.action.VIEW", "https://example.com", isView = true, fromHistory = false, isCommand = false, session = null, server = null)
        assertEquals(ArrivalPlan(emptyList(), false), plan(other))
    }

    @Test
    fun aPairingUriWithoutTheViewActionIsNotALink() {
        val notView = IntentForm("other", pairUri, isView = false, fromHistory = false, isCommand = false, session = null, server = null)
        assertEquals(ArrivalPlan(emptyList(), false), plan(notView))
    }

    // Open session

    @Test
    fun openSessionWithoutAllServersClearsPendingThenSwitchesThenOpens() {
        val p = plan(command(EntryNames.ACTION_OPEN_SESSION, session = "s1", server = "srv"))
        assertEquals(listOf(ClearPendingServer, SwitchServer("srv"), OpenSession("s1")), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun openSessionWithAllServersSetsThePendingServerAndDoesNotSwitch() {
        val p = plan(command(EntryNames.ACTION_OPEN_SESSION, session = "s1", server = "srv"), all = true)
        assertEquals(listOf(ClearPendingServer, SetPendingServer("srv"), OpenSession("s1")), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun openSessionWithoutAServerOnlyClearsThePendingServer() {
        for (all in listOf(true, false)) {
            val p = plan(command(EntryNames.ACTION_OPEN_SESSION, session = "s1"), all = all)
            assertEquals(listOf(ClearPendingServer, OpenSession("s1")), p.steps)
            assertTrue(p.consumed)
        }
    }

    // Server update

    @Test
    fun serverUpdateWithAllServersDoesNotSwitch() {
        val p = plan(command(EntryNames.ACTION_SERVER_UPDATE, server = "srv"), all = true)
        assertEquals(listOf(OpenServerSettings("srv")), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun serverUpdateWithoutAllServersSwitchesThenOpensSettings() {
        val p = plan(command(EntryNames.ACTION_SERVER_UPDATE, server = "srv"))
        assertEquals(listOf(SwitchServer("srv"), OpenServerSettings("srv")), p.steps)
        assertTrue(p.consumed)
    }

    // Update

    @Test
    fun updateWithAnOfferStartsIt() {
        val p = plan(command(EntryNames.ACTION_UPDATE), offer = update)
        assertEquals(listOf(StartUpdate(update)), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun updateWithoutAnOfferDoesNothingButIsConsumed() {
        val p = plan(command(EntryNames.ACTION_UPDATE), offer = null)
        assertEquals(emptyList<ArrivalStep>(), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun updateWithAServerSwitchesFirst() {
        for (all in listOf(true, false)) {
            val p = plan(command(EntryNames.ACTION_UPDATE, server = "srv"), all = all, offer = update)
            assertEquals(listOf(SwitchServer("srv"), StartUpdate(update)), p.steps)
        }
    }

    // Share

    @Test
    fun aShareIsHandedOver() {
        val p = plan(command("android.intent.action.SEND"), share = true)
        assertEquals(listOf(HandOverShare), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun theShareCheckComesAfterOpenSession() {
        val p = plan(command(EntryNames.ACTION_OPEN_SESSION, session = "s1"), share = true)
        assertEquals(listOf(ClearPendingServer, OpenSession("s1")), p.steps)
    }

    @Test
    fun theShareCheckComesBeforeUpdate() {
        val p = plan(command(EntryNames.ACTION_UPDATE), share = true, offer = update)
        assertEquals(listOf(HandOverShare), p.steps)
        assertTrue(p.consumed)
    }

    @Test
    fun theShareCheckIsOnlyAskedForCommands() {
        var asked = false
        Arrival.plan(command("x").copy(isCommand = false), allServers = false, sharedOwns = { asked = true; true }, updateOffer = { null }, linkKind = kinds)
        assertFalse(asked)
    }

    // Unknown

    @Test
    fun anUnknownCommandIsNotConsumed() {
        val p = plan(command("com.prudnikweb.hypernova.SOMETHING"))
        assertEquals(emptyList<ArrivalStep>(), p.steps)
        assertFalse(p.consumed)
    }

    @Test
    fun anUnknownCommandWithAServerStillSwitches() {
        val p = plan(command(null, server = "srv"))
        assertEquals(listOf(SwitchServer("srv")), p.steps)
        assertFalse(p.consumed)
    }

    // Recents

    @Test
    fun fromRecentsNothingHappens() {
        val again = command(EntryNames.ACTION_OPEN_SESSION, session = "s1", server = "srv").copy(fromHistory = true)
        assertEquals(ArrivalPlan(emptyList(), false), plan(again, share = true, offer = update))
        val link = IntentForm("android.intent.action.VIEW", pairUri, isView = true, fromHistory = true, isCommand = false, session = null, server = null)
        assertEquals(ArrivalPlan(emptyList(), false), plan(link))
    }

    // Consuming

    @Test
    fun consumingLeavesNoDataTheMainActionAndNoExtras() {
        val before = command(EntryNames.ACTION_OPEN_SESSION, session = "s1", server = "srv", data = pairUri, view = true)
        val left = Arrival.consume(before, mainAction = "android.intent.action.MAIN")
        assertNull(left.dataString)
        assertEquals("android.intent.action.MAIN", left.action)
        assertNull(left.session)
        assertNull(left.server)
        assertFalse(left.isView)
        // A consumed intent, handed to the rules again, asks for nothing.
        assertEquals(ArrivalPlan(emptyList(), false), plan(left, share = false, offer = update))
    }

    // First creation

    @Test
    fun anOldUpdateIsCleanedUpOnlyWhenNoneIsUnderWay() {
        assertTrue(Arrival.cleansUpOldUpdate(UpgradeState.Quiet))
        // Every state but Quiet means an update is under way: no clean-up.
        assertFalse(Arrival.cleansUpOldUpdate(UpgradeState.AwaitingLeave(42)))
        assertFalse(Arrival.cleansUpOldUpdate(UpgradeState.Fetching(42, 1024L, 4096L)))
        assertFalse(Arrival.cleansUpOldUpdate(UpgradeState.Verifying(42)))
        assertFalse(Arrival.cleansUpOldUpdate(UpgradeState.AskingOwner(42, onScreen = false)))
        assertFalse(Arrival.cleansUpOldUpdate(UpgradeState.AskingOwner(42, onScreen = true)))
    }
}

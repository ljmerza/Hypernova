package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class UpdateFlowAboutTest {
    private val offer = AppOffer("0.6.0", 60, "https://hypernova.example.com/download/android")
    private val older = AppOffer("0.5.0", 50, "https://hypernova.example.com/download/android")

    // --- Fetching.share ---

    @Test fun fractionAQuarter() {
        assertEquals(0.25f, UpgradeState.Fetching(60, 25, 100).share!!, 0f)
    }

    @Test fun fractionMoreThanAllIsOne() {
        assertEquals(1f, UpgradeState.Fetching(60, 150, 100).share!!, 0f)
    }

    @Test fun fractionUnknownSizeIsNull() {
        assertNull(UpgradeState.Fetching(60, 25, -1).share)
    }

    @Test fun fractionTotalZeroIsNull() {
        assertNull(UpgradeState.Fetching(60, 0, 0).share)
    }

    @Test fun fractionNeverBelowZero() {
        assertEquals(0f, UpgradeState.Fetching(60, -5, 100).share!!, 0f)
        assertEquals(0f, UpgradeState.Fetching(60, 0, 100).share!!, 0f)
    }

    // --- action and versionName ---

    @Test fun actionForEachStep() {
        assertEquals(AboutUpdate.Action.Update, AboutUpdate(offer, AboutUpdate.Step.Offered).action)
        assertEquals(AboutUpdate.Action.Allow, AboutUpdate(offer, AboutUpdate.Step.NeedsPermission).action)
        assertNull(AboutUpdate(offer, AboutUpdate.Step.Downloading).action)
        assertNull(AboutUpdate(offer, AboutUpdate.Step.Checking).action)
        assertEquals(AboutUpdate.Action.Install, AboutUpdate(offer, AboutUpdate.Step.Confirming).action)
        assertEquals(AboutUpdate.Action.TryAgain, AboutUpdate(offer, AboutUpdate.Step.Failed).action)
    }

    @Test fun versionNameOrNullWhenBlank() {
        assertEquals("0.6.0", AboutUpdate(offer, AboutUpdate.Step.Offered).versionName)
        assertNull(AboutUpdate(offer.copy(release = ""), AboutUpdate.Step.Offered).versionName)
        assertNull(AboutUpdate(offer.copy(release = "   "), AboutUpdate.Step.Offered).versionName)
    }

    @Test fun defaultsAreNull() {
        val row = AboutUpdate(offer, AboutUpdate.Step.Offered)
        assertNull(row.fraction)
        assertNull(row.failure)
    }

    // --- newest ---

    @Test fun newestOfNothing() {
        assertNull(AboutUpdate.newest(emptyList()))
        assertNull(AboutUpdate.newest(listOf(null, null)))
    }

    @Test fun newestLaterInTheList() {
        assertSame(offer, AboutUpdate.newest(listOf(older, null, offer)))
        assertSame(offer, AboutUpdate.newest(listOf(null, offer, older)))
    }

    @Test fun newestTieTakesTheFirst() {
        val a = AppOffer("0.6.0", 60, "https://a.example.com", server = "a")
        val b = AppOffer("0.6.0-b", 60, "https://b.example.com", server = "b")
        assertSame(a, AboutUpdate.newest(listOf(null, a, b)))
        assertSame(b, AboutUpdate.newest(listOf(b, older, a)))
    }

    // --- of ---

    @Test fun ofNullOfferIsNull() {
        assertNull(AboutUpdate.of(null, UpgradeState.Fetching(60, 10, 100), offer))
        assertNull(AboutUpdate.of(null, UpgradeState.Quiet, null))
    }

    @Test fun ofEachStateWithAMatchingTarget() {
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpgradeState.Quiet, offer))
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.NeedsPermission), AboutUpdate.of(offer, UpgradeState.AwaitingLeave(60), offer))
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Downloading, fraction = 0.25f),
            AboutUpdate.of(offer, UpgradeState.Fetching(60, 25, 100), offer),
        )
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Downloading, fraction = null),
            AboutUpdate.of(offer, UpgradeState.Fetching(60, 25, -1), offer),
        )
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.Checking, fraction = 1f), AboutUpdate.of(offer, UpgradeState.Verifying(60), offer))
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.Confirming), AboutUpdate.of(offer, UpgradeState.AskingOwner(60, true), offer))
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.Confirming), AboutUpdate.of(offer, UpgradeState.AskingOwner(60, false), offer))
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Failed, failure = UpgradeTrouble.NoRoom),
            AboutUpdate.of(offer, UpgradeState.Broke(60, UpgradeTrouble.NoRoom, "detail"), offer),
        )
    }

    @Test fun ofTargetMatchesByVersionCodeOnly() {
        val sameVersionElsewhere = offer.copy(server = "other", link = "https://other.example.com")
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Checking, fraction = 1f),
            AboutUpdate.of(offer, UpgradeState.Verifying(60), sameVersionElsewhere),
        )
    }

    @Test fun ofTargetOfAnotherVersionStartsAfresh() {
        val fresh = AboutUpdate(offer, AboutUpdate.Step.Offered)
        assertEquals(fresh, AboutUpdate.of(offer, UpgradeState.Broke(50, UpgradeTrouble.Offline), older))
        assertEquals(fresh, AboutUpdate.of(offer, UpgradeState.Fetching(50, 25, 100), older))
        assertEquals(fresh, AboutUpdate.of(offer, UpgradeState.Verifying(50), older))
        val row = AboutUpdate.of(offer, UpgradeState.Broke(50, UpgradeTrouble.Offline), older)!!
        assertNull(row.failure)
        assertNull(row.fraction)
        assertSame(offer, row.update)
    }

    @Test fun ofNullTargetStartsAfresh() {
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpgradeState.Fetching(60, 25, 100), null))
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpgradeState.Broke(60, UpgradeTrouble.SetupBroke), null))
    }
}

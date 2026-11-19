package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class InAppUpdateAboutTest {
    private val offer = AppUpdate("2.1", 21, "https://a.example/x.apk", "a")
    private val other = AppUpdate("2.0", 20, "https://b.example/x.apk", "b")

    private fun row(step: AboutUpdate.Step, fraction: Float? = null, failure: UpdateFailure? = null) =
        AboutUpdate(offer, step, fraction, failure)

    @Test fun actionPerStep() {
        assertEquals(AboutUpdate.Action.Update, row(AboutUpdate.Step.Offered).action)
        assertEquals(AboutUpdate.Action.Allow, row(AboutUpdate.Step.NeedsPermission).action)
        assertNull(row(AboutUpdate.Step.Downloading).action)
        assertNull(row(AboutUpdate.Step.Checking).action)
        assertEquals(AboutUpdate.Action.Install, row(AboutUpdate.Step.Confirming).action)
        assertEquals(AboutUpdate.Action.TryAgain, row(AboutUpdate.Step.Failed).action)
    }

    @Test fun versionNameBlankIsNull() {
        assertEquals("2.1", row(AboutUpdate.Step.Offered).versionName)
        assertNull(AboutUpdate(offer.copy(versionName = ""), AboutUpdate.Step.Offered).versionName)
        assertNull(AboutUpdate(offer.copy(versionName = "  \t"), AboutUpdate.Step.Offered).versionName)
    }

    @Test fun defaults() {
        val r = AboutUpdate(offer, AboutUpdate.Step.Offered)
        assertNull(r.fraction)
        assertNull(r.failure)
    }

    // newest

    @Test fun newestEmptyAndNulls() {
        assertNull(AboutUpdate.newest(emptyList()))
        assertNull(AboutUpdate.newest(listOf(null, null)))
    }

    @Test fun newestPicksHighest() {
        assertSame(offer, AboutUpdate.newest(listOf(other, null, offer)))
        assertSame(offer, AboutUpdate.newest(listOf(offer, other)))
        assertSame(offer, AboutUpdate.newest(listOf(null, offer)))
    }

    @Test fun newestEqualCodesTakesEarliest() {
        val twin = AppUpdate("2.1-b", 21, "https://c.example/x.apk", "c")
        assertSame(offer, AboutUpdate.newest(listOf(null, offer, twin)))
        assertSame(twin, AboutUpdate.newest(listOf(twin, offer)))
        assertSame(twin, AboutUpdate.newest(listOf(other, twin, offer)))
    }

    // of

    @Test fun ofNullOffer() {
        assertNull(AboutUpdate.of(null, UpdateState.Idle, null))
        assertNull(AboutUpdate.of(null, UpdateState.Checking(21), offer))
    }

    @Test fun ofEveryStateWithMatchingTarget() {
        assertEquals(row(AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpdateState.Idle, offer))
        assertEquals(row(AboutUpdate.Step.NeedsPermission), AboutUpdate.of(offer, UpdateState.NeedsPermission(21), offer))
        assertEquals(
            row(AboutUpdate.Step.Downloading, fraction = 0.25f),
            AboutUpdate.of(offer, UpdateState.Downloading(21, 300, 1200), offer),
        )
        assertEquals(
            row(AboutUpdate.Step.Downloading, fraction = null),
            AboutUpdate.of(offer, UpdateState.Downloading(21, 300, -1), offer),
        )
        assertEquals(row(AboutUpdate.Step.Checking, fraction = 1f), AboutUpdate.of(offer, UpdateState.Checking(21), offer))
        assertEquals(row(AboutUpdate.Step.Confirming), AboutUpdate.of(offer, UpdateState.Confirming(21, true), offer))
        assertEquals(row(AboutUpdate.Step.Confirming), AboutUpdate.of(offer, UpdateState.Confirming(21, false), offer))
        assertEquals(
            row(AboutUpdate.Step.Failed, failure = UpdateFailure.Storage),
            AboutUpdate.of(offer, UpdateState.Failed(21, UpdateFailure.Storage, "no room"), offer),
        )
    }

    @Test fun ofTargetWithSameCodeButOtherServerApplies() {
        val sameCode = offer.copy(server = "elsewhere", url = "https://z/x.apk")
        assertEquals(row(AboutUpdate.Step.Checking, fraction = 1f), AboutUpdate.of(offer, UpdateState.Checking(21), sameCode))
    }

    @Test fun ofOtherTargetIsFreshRow() {
        assertEquals(row(AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpdateState.Checking(20), other))
        assertEquals(
            row(AboutUpdate.Step.Offered),
            AboutUpdate.of(offer, UpdateState.Failed(20, UpdateFailure.Network), other),
        )
    }

    @Test fun ofNullTargetIsFreshRow() {
        assertEquals(row(AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpdateState.Downloading(21, 5, 10), null))
        assertEquals(row(AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpdateState.Idle, null))
    }
}

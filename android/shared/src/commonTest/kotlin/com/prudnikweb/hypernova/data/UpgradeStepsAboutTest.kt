package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class UpgradeStepsAboutTest {
    private val offer = AppOffer("2.4.0", 40, "https://a/x.apk", "server-a")
    private val sameBuildElsewhere = AppOffer("2.4.0-b", 40, "https://b/y.apk", "server-b")
    private val otherBuild = AppOffer("2.3.0", 39, "https://a/x.apk", "server-a")

    // ---- share

    @Test
    fun shareSpecRows() {
        assertEquals(0.25f, UpgradeState.Fetching(1, 250, 1_000).share!!, 0f)
        assertEquals(1.0f, UpgradeState.Fetching(1, 1_000, 1_000).share!!, 0f)
        assertEquals(1.0f, UpgradeState.Fetching(1, 3_000, 1_000).share!!, 0f)
        assertEquals(0.0f, UpgradeState.Fetching(1, -5, 1_000).share!!, 0f)
        assertNull(UpgradeState.Fetching(1, 40, 0).share)
        assertNull(UpgradeState.Fetching(1, 40, -1).share)
    }

    @Test
    fun shareEdges() {
        assertEquals(0f, UpgradeState.Fetching(1, 0, 1).share!!, 0f)
        assertEquals(1f, UpgradeState.Fetching(1, 1, 1).share!!, 0f)
        assertEquals(1f, UpgradeState.Fetching(1, 2, 1).share!!, 0f)
        assertEquals(0.999f, UpgradeState.Fetching(1, 999, 1_000).share!!, 1e-6f)
        assertEquals(0.001f, UpgradeState.Fetching(1, 1, 1_000).share!!, 1e-6f)
        assertEquals(0f, UpgradeState.Fetching(1, Long.MIN_VALUE, Long.MAX_VALUE).share!!, 0f)
        assertEquals(1f, UpgradeState.Fetching(1, Long.MAX_VALUE, Long.MAX_VALUE).share!!, 0f)
        assertEquals(1f, UpgradeState.Fetching(1, Long.MAX_VALUE, 1).share!!, 0f)
        val nearlyAll = UpgradeState.Fetching(1, Long.MAX_VALUE - 1, Long.MAX_VALUE).share!!
        assertEquals(true, nearlyAll in 0f..1f)
        assertNull(UpgradeState.Fetching(1, 0, Long.MIN_VALUE).share)
        assertNull(UpgradeState.Fetching(1, 0, 0).share)
    }

    // ---- action and versionName

    @Test
    fun actionPerStep() {
        val expected = mapOf(
            AboutUpdate.Step.Offered to AboutUpdate.Action.Update,
            AboutUpdate.Step.NeedsPermission to AboutUpdate.Action.Allow,
            AboutUpdate.Step.Downloading to null,
            AboutUpdate.Step.Checking to null,
            AboutUpdate.Step.Confirming to AboutUpdate.Action.Install,
            AboutUpdate.Step.Failed to AboutUpdate.Action.TryAgain,
        )
        for (step in AboutUpdate.Step.entries) {
            assertEquals(step.name, expected.getValue(step), AboutUpdate(offer, step).action)
        }
    }

    @Test
    fun versionName() {
        assertEquals("2.4.0", AboutUpdate(offer, AboutUpdate.Step.Offered).versionName)
        assertNull(AboutUpdate(offer.copy(release = ""), AboutUpdate.Step.Offered).versionName)
        assertNull(AboutUpdate(offer.copy(release = "  \t"), AboutUpdate.Step.Offered).versionName)
        assertEquals(" 2.4 ", AboutUpdate(offer.copy(release = " 2.4 "), AboutUpdate.Step.Offered).versionName)
    }

    // ---- newest

    @Test
    fun newestOfNothing() {
        assertNull(AboutUpdate.newest(emptyList()))
        assertNull(AboutUpdate.newest(listOf(null, null)))
    }

    @Test
    fun newestLast() {
        assertSame(offer, AboutUpdate.newest(listOf(otherBuild, null, offer)))
    }

    @Test
    fun newestFirst() {
        assertSame(offer, AboutUpdate.newest(listOf(offer, otherBuild)))
    }

    @Test
    fun newestTieGoesToTheFirst() {
        assertSame(offer, AboutUpdate.newest(listOf(otherBuild, offer, sameBuildElsewhere)))
        assertSame(sameBuildElsewhere, AboutUpdate.newest(listOf(null, sameBuildElsewhere, offer, otherBuild)))
    }

    @Test
    fun newestWithNegativeBuilds() {
        val low = AppOffer("", Int.MIN_VALUE, "")
        assertSame(low, AboutUpdate.newest(listOf(null, low)))
    }

    // ---- of

    @Test
    fun ofNullOffer() {
        assertNull(AboutUpdate.of(null, UpgradeState.Verifying(40), offer))
        assertNull(AboutUpdate.of(null, UpgradeState.Quiet, null))
    }

    @Test
    fun ofEachStateTable() {
        assertEquals(AboutUpdate(offer, AboutUpdate.Step.Offered), AboutUpdate.of(offer, UpgradeState.Quiet, offer))
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.NeedsPermission),
            AboutUpdate.of(offer, UpgradeState.AwaitingLeave(40), offer),
        )
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Downloading, 0.25f),
            AboutUpdate.of(offer, UpgradeState.Fetching(40, 25, 100), offer),
        )
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Downloading, null),
            AboutUpdate.of(offer, UpgradeState.Fetching(40, 25, -1), offer),
        )
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Checking, 1f),
            AboutUpdate.of(offer, UpgradeState.Verifying(40), offer),
        )
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Confirming),
            AboutUpdate.of(offer, UpgradeState.AskingOwner(40, true), offer),
        )
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Confirming),
            AboutUpdate.of(offer, UpgradeState.AskingOwner(40, false), offer),
        )
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Failed, null, UpgradeTrouble.NoRoom),
            AboutUpdate.of(offer, UpgradeState.Broke(40, UpgradeTrouble.NoRoom, "full"), offer),
        )
    }

    @Test
    fun ofSameBuildFromAnotherServerCounts() {
        val row = AboutUpdate.of(offer, UpgradeState.Fetching(40, 1, 4), sameBuildElsewhere)!!
        assertSame(offer, row.update)
        assertEquals(AboutUpdate.Step.Downloading, row.step)
        assertEquals(0.25f, row.fraction!!, 0f)
    }

    @Test
    fun ofAnotherBuildIsFresh() {
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Offered),
            AboutUpdate.of(offer, UpgradeState.Broke(39, UpgradeTrouble.Offline), otherBuild),
        )
    }

    @Test
    fun ofNullTargetIsFresh() {
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Offered),
            AboutUpdate.of(offer, UpgradeState.Verifying(40), null),
        )
    }

    @Test
    fun ofComparesTargetBuildNotStateBuild() {
        // the target decides; the build inside the state is not consulted
        assertEquals(
            AboutUpdate(offer, AboutUpdate.Step.Checking, 1f),
            AboutUpdate.of(offer, UpgradeState.Verifying(7), sameBuildElsewhere),
        )
    }
}

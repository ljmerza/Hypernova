package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Settings → About's update row (data/UpgradeSteps.kt [AboutUpdate]): there only while the computer
 * offers a newer app, following the in-app update's steps for that version; and `{t:"app"}`
 * replacing the snapshot's offer (docs/PROTOCOL.md, "The app update").
 */
class AboutUpdateTest {
    private val offer = AppOffer("0.6.0", 500_000, "https://192.168.0.149:47323/download/android")

    @Test fun noOfferNoRow() {
        assertNull(AboutUpdate.of(null, UpgradeState.Quiet, null))
        // A flow left over for a version no longer offered doesn't bring the row back.
        assertNull(AboutUpdate.of(null, UpgradeState.Fetching(500_000, 10, 100), offer))
    }

    @Test fun offeredSaysUpdate() {
        val row = AboutUpdate.of(offer, UpgradeState.Quiet, null)!!
        assertEquals(AboutUpdate.Step.Offered, row.step)
        assertEquals(AboutUpdate.Action.Update, row.action)
        assertEquals("0.6.0", row.versionName)
        assertEquals(offer, row.update)
    }

    @Test fun followsTheFlowForThatVersion() {
        fun at(s: UpgradeState) = AboutUpdate.of(offer, s, offer)!!
        at(UpgradeState.AwaitingLeave(500_000)).let {
            assertEquals(AboutUpdate.Step.NeedsPermission, it.step)
            assertEquals(AboutUpdate.Action.Allow, it.action)
        }
        at(UpgradeState.Fetching(500_000, 25, 100)).let {
            assertEquals(AboutUpdate.Step.Downloading, it.step)
            assertNull(it.action)
            assertEquals(0.25f, it.fraction!!, 0.0001f)
        }
        // The size not known yet: no fraction, the bar shows only its track.
        assertNull(at(UpgradeState.Fetching(500_000, 25, -1)).fraction)
        at(UpgradeState.Verifying(500_000)).let {
            assertEquals(AboutUpdate.Step.Checking, it.step)
            assertNull(it.action)
        }
        at(UpgradeState.AskingOwner(500_000, onScreen = false)).let {
            assertEquals(AboutUpdate.Step.Confirming, it.step)
            assertEquals(AboutUpdate.Action.Install, it.action)
        }
        assertEquals(AboutUpdate.Action.Install, at(UpgradeState.AskingOwner(500_000, onScreen = true)).action)
        at(UpgradeState.Broke(500_000, UpgradeTrouble.Offline)).let {
            assertEquals(AboutUpdate.Step.Failed, it.step)
            assertEquals(AboutUpdate.Action.TryAgain, it.action)
            assertEquals(UpgradeTrouble.Offline, it.failure)
        }
    }

    @Test fun aFlowForAnotherVersionStartsAfresh() {
        val older = AppOffer("0.5.9", 499_000, offer.link)
        val row = AboutUpdate.of(offer, UpgradeState.Broke(499_000, UpgradeTrouble.ForeignKey), older)!!
        assertEquals(AboutUpdate.Step.Offered, row.step)
        assertEquals(AboutUpdate.Action.Update, row.action)
        assertNull(row.failure)
    }

    @Test fun aVersionWithoutANameIsNamedByItsBuild() {
        assertNull(AboutUpdate.of(AppOffer(" ", 500_000, offer.link), UpgradeState.Quiet, null)!!.versionName)
    }

    @Test fun theAppMessageReplacesTheOffer() {
        val mac = ComputerFacts(ref = "m", name = "vega", release = "0.6.0", claudeRelease = null, workspacesBase = null, appBuild = 100, appRelease = "0.5.0")
        Decode.withApp(mac, JSONObject("""{"build":500000,"release":"0.6.0"}""")).let {
            assertEquals(500_000, it.appBuild)
            assertEquals("0.6.0", it.appRelease)
            assertEquals("vega", it.name)
        }
        // None any more (the APK taken away): no offer.
        Decode.withApp(mac, null).let {
            assertNull(it.appBuild)
            assertNull(it.appRelease)
        }
        assertNull(Decode.withApp(mac, JSONObject("""{"release":"0.6.0"}""")).appBuild)
    }

    @Test fun allServersOffersTheNewestOfAny() {
        val older = AppOffer("0.5.9", 499_000, offer.link, server = "vega")
        val newer = AppOffer("0.6.0", 500_000, "https://192.168.0.50:47323/download/android", server = "pico")
        assertNull(AboutUpdate.newest(emptyList()))
        assertNull(AboutUpdate.newest(listOf(null, null)))
        // Not the one picked first's when another server has a newer one.
        assertEquals(newer, AboutUpdate.newest(listOf(older, null, newer)))
        assertEquals(newer, AboutUpdate.newest(listOf(newer, older)))
        // The same version on two: the first's (the one picked).
        val same = newer.copy(server = "vega")
        assertEquals(same, AboutUpdate.newest(listOf(same, newer)))
    }
}

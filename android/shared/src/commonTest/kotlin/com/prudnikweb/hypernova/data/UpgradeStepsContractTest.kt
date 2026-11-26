package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UpgradeStepsContractTest {
    @Test
    fun troubleOrder() {
        assertEquals(
            listOf("Offline", "Absent", "Corrupt", "ForeignApp", "NotLater", "NoRoom", "ForeignKey", "Forbidden", "SetupBroke"),
            UpgradeTrouble.entries.map { it.name },
        )
    }

    @Test
    fun packageCheckOrder() {
        assertEquals(listOf("Fine", "Garbled", "ForeignApp", "NotLater"), PackageCheck.entries.map { it.name })
    }

    @Test
    fun stepOrder() {
        assertEquals(
            listOf("Offered", "NeedsPermission", "Downloading", "Checking", "Confirming", "Failed"),
            AboutUpdate.Step.entries.map { it.name },
        )
    }

    @Test
    fun actionOrder() {
        assertEquals(listOf("Update", "Allow", "Install", "TryAgain"), AboutUpdate.Action.entries.map { it.name })
    }

    @Test
    fun constants() {
        assertEquals("/download/android/Hypernova.apk", UpgradeRules.DOWNLOAD_FILE)
        assertEquals("/download/android", UpgradeRules.DOWNLOAD_PAGE)
        assertEquals(-1, UpgradeRules.ASKS_OWNER)
        assertEquals(0, UpgradeRules.INSTALL_OK)
        assertEquals(2, UpgradeRules.INSTALL_FORBIDDEN)
        assertEquals(3, UpgradeRules.INSTALL_ABANDONED)
        assertEquals(4, UpgradeRules.INSTALL_UNUSABLE)
        assertEquals(5, UpgradeRules.INSTALL_CLASH)
        assertEquals(6, UpgradeRules.INSTALL_NO_ROOM)
        assertEquals(7, UpgradeRules.INSTALL_UNFIT)
    }

    @Test
    fun defaultsAndPositionalConstructors() {
        val broke = UpgradeState.Broke(3, UpgradeTrouble.Absent)
        assertEquals(null, broke.subline)
        assertEquals(UpgradeState.Broke(3, UpgradeTrouble.Absent, null), broke)
        assertEquals(null, UpgradeSteps.Signal.Broke(UpgradeTrouble.Offline).subline)
        val row = AboutUpdate(AppOffer("1.0", 1, "l"), AboutUpdate.Step.Offered)
        assertEquals(null, row.fraction)
        assertEquals(null, row.failure)
        val f = UpgradeState.Fetching(1, 2L, 3L)
        assertEquals(1, f.build)
        assertEquals(2L, f.got)
        assertEquals(3L, f.count)
        assertEquals("Fetching", f::class.simpleName)
        assertEquals("Quiet", UpgradeState.Quiet::class.simpleName)
    }
}

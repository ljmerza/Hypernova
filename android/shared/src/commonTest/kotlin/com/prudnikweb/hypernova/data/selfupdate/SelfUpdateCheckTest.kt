package com.prudnikweb.hypernova.data.selfupdate

import com.prudnikweb.hypernova.data.PackageCheck
import com.prudnikweb.hypernova.data.UpgradeState
import com.prudnikweb.hypernova.data.UpgradeSteps
import com.prudnikweb.hypernova.data.UpgradeTrouble
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rule 4: only a checked file is installed. */
class SelfUpdateCheckTest {
    private val rig = SelfUpdateRigTest()

    @After
    fun tearDown() = rig.close()

    private fun checked(): PackageCheck =
        rig.events.filterIsInstance<UpgradeSteps.Signal.Vetted>().single().finding

    private fun assertRejected(verdict: PackageCheck, failure: UpgradeTrouble) {
        rig.downloadToConfirming()
        assertEquals(verdict, checked())
        assertEquals(UpgradeState.Broke(101, failure), rig.state)
        assertFalse("the file is deleted", rig.apk.exists())
        assertTrue("no installer session", rig.installer.specs.isEmpty())
        assertFalse(rig.log.any { it.startsWith("create") || it.startsWith("commit") })
    }

    @Test
    fun rule4_okLeadsToTheInstaller() {
        rig.archive = ArchiveFacts(SelfUpdateRigTest.PKG, 101)
        rig.downloadToConfirming()
        assertEquals(PackageCheck.Fine, checked())
        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
        assertTrue(rig.apk.isFile)
        assertEquals(1, rig.installer.specs.size)
        assertTrue(rig.log.contains("commit 1"))
    }

    @Test
    fun rule4_anUnreadableArchiveIsDamaged() {
        rig.archive = null
        assertRejected(PackageCheck.Garbled, UpgradeTrouble.Corrupt)
    }

    @Test
    fun rule4_anArchiveWithoutAVersionIsUnreadable() {
        rig.archive = ArchiveFacts(SelfUpdateRigTest.PKG, null)
        assertRejected(PackageCheck.Garbled, UpgradeTrouble.Corrupt)
    }

    @Test
    fun rule4_aReaderThatThrowsCountsAsUnreadable() {
        rig.archiveThrows = RuntimeException("Android choked")
        assertRejected(PackageCheck.Garbled, UpgradeTrouble.Corrupt)
    }

    @Test
    fun rule4_anotherAppsPackageIsOtherApp() {
        rig.archive = ArchiveFacts("com.evil.app", 999)
        assertRejected(PackageCheck.ForeignApp, UpgradeTrouble.ForeignApp)
    }

    @Test
    fun rule4_aVersionNotNewerIsNotNewer() {
        rig.installed = 150
        rig.archive = ArchiveFacts(SelfUpdateRigTest.PKG, 150)
        assertRejected(PackageCheck.NotLater, UpgradeTrouble.NotLater)
    }

    @Test
    fun rule4_theInstalledVersionUnreadableUsesTheBuildsNumber_notNewer() {
        rig.installed = null
        rig.archive = ArchiveFacts(SelfUpdateRigTest.PKG, SelfUpdateRigTest.BUILD.toLong())
        assertRejected(PackageCheck.NotLater, UpgradeTrouble.NotLater)
    }

    @Test
    fun rule4_theInstalledVersionUnreadableUsesTheBuildsNumber_newer() {
        rig.installed = null
        rig.archive = ArchiveFacts(SelfUpdateRigTest.PKG, SelfUpdateRigTest.BUILD + 1L)
        rig.downloadToConfirming()
        assertEquals(PackageCheck.Fine, checked())
        assertEquals(UpgradeState.AskingOwner(101, onScreen = false), rig.state)
    }
}

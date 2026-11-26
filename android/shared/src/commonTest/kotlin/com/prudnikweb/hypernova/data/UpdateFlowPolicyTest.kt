package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFlowPolicyTest {
    // --- constants ---

    @Test fun pathsAndStatusesHaveTheirValues() {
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

    @Test fun enumEntriesAreInOrder() {
        assertEquals(
            listOf("Offline", "Absent", "Corrupt", "ForeignApp", "NotLater", "NoRoom", "ForeignKey", "Forbidden", "SetupBroke"),
            UpgradeTrouble.values().map { it.name },
        )
        assertEquals(listOf("Fine", "Garbled", "ForeignApp", "NotLater"), PackageCheck.values().map { it.name })
    }

    // --- fetchAddress ---

    @Test fun apkUrlOnAnAddress() {
        assertEquals("https://192.168.0.149:47323/download/android/Hypernova.apk", UpgradeRules.fetchAddress("https://192.168.0.149:47323"))
    }

    @Test fun apkUrlDropsATrailingSlash() {
        assertEquals("https://hypernova.example.com/download/android/Hypernova.apk", UpgradeRules.fetchAddress("https://hypernova.example.com/"))
    }

    @Test fun apkUrlDropsSeveralTrailingSlashes() {
        assertEquals("https://hypernova.example.com/download/android/Hypernova.apk", UpgradeRules.fetchAddress("https://hypernova.example.com///"))
    }

    // --- pageForBrowser ---

    @Test fun browserPageIsNullOnAnIpv4Address() {
        assertNull(UpgradeRules.pageForBrowser("https://192.168.0.149:47323"))
    }

    @Test fun browserPageIsNullOnAnIpv6AddressInBrackets() {
        assertNull(UpgradeRules.pageForBrowser("https://[fd00::5]:47323"))
    }

    @Test fun browserPageIsNullOnPlainHttpName() {
        assertNull(UpgradeRules.pageForBrowser("http://hypernova.example.com"))
    }

    @Test fun browserPageIsNullOnPlainHttpAddress() {
        assertNull(UpgradeRules.pageForBrowser("http://10.0.2.2:47321"))
    }

    @Test fun browserPageWithATrailingSlash() {
        assertEquals("https://hypernova.example.com/download/android", UpgradeRules.pageForBrowser("https://hypernova.example.com/"))
    }

    @Test fun browserPageWithSeveralTrailingSlashes() {
        assertEquals("https://hypernova.example.com/download/android", UpgradeRules.pageForBrowser("https://hypernova.example.com///"))
    }

    @Test fun browserPageOnANameWithAPort() {
        assertEquals("https://hypernova.example.com:8443/download/android", UpgradeRules.pageForBrowser("https://hypernova.example.com:8443"))
    }

    @Test fun browserPageIsNullOnTextThatIsNotAUrl() {
        assertNull(UpgradeRules.pageForBrowser("not a url"))
        assertNull(UpgradeRules.pageForBrowser(""))
    }

    // --- isIp ---

    @Test fun isAddressCases() {
        assertFalse(UpgradeRules.isIp(""))
        assertTrue(UpgradeRules.isIp("10.0.0.1"))
        assertTrue(UpgradeRules.isIp("fd00::5"))
        assertFalse(UpgradeRules.isIp("hypernova.example.com"))
        assertFalse(UpgradeRules.isIp("host1"))
        assertTrue(UpgradeRules.isIp("1.2.3.4.5")) // looks like one
    }

    // --- vet ---

    private val me = "app.hypernova"

    @Test fun verifyEqualVersionIsNotNewer() {
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet(me, 10, me, 10))
    }

    @Test fun verifyLowerVersionIsNotNewer() {
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet(me, 9, me, 10))
    }

    @Test fun verifyHigherVersionIsOk() {
        assertEquals(PackageCheck.Fine, UpgradeRules.vet(me, 11, me, 10))
    }

    @Test fun verifyAnotherPackage() {
        assertEquals(PackageCheck.ForeignApp, UpgradeRules.vet("com.other", 11, me, 10))
        // Another package wins over an old version.
        assertEquals(PackageCheck.ForeignApp, UpgradeRules.vet("com.other", 1, me, 10))
    }

    @Test fun verifyNullPackageOrVersionIsUnreadable() {
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet(null, 11, me, 10))
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet(me, null, me, 10))
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet(null, null, me, 10))
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet("com.other", null, me, 10))
    }

    // --- setupTrouble ---

    @Test fun installFailureExamples() {
        assertEquals(
            UpgradeTrouble.ForeignKey,
            UpgradeRules.setupTrouble(5, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package x signatures do not match newer version; ignoring!"),
        )
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(5, "INSTALL_FAILED_CONFLICTING_PROVIDER"))
        assertEquals(UpgradeTrouble.NoRoom, UpgradeRules.setupTrouble(6, null))
        assertEquals(UpgradeTrouble.Corrupt, UpgradeRules.setupTrouble(4, "INSTALL_PARSE_FAILED_NOT_APK"))
        assertEquals(UpgradeTrouble.Forbidden, UpgradeRules.setupTrouble(2, null))
        assertEquals(UpgradeTrouble.NotLater, UpgradeRules.setupTrouble(7, "INSTALL_FAILED_VERSION_DOWNGRADE"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(7, "something else"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(1, null))
    }

    @Test fun installFailureSignatureWinsWhateverTheStatusAndCase() {
        assertEquals(UpgradeTrouble.ForeignKey, UpgradeRules.setupTrouble(6, "Signature mismatch"))
        assertEquals(UpgradeTrouble.ForeignKey, UpgradeRules.setupTrouble(4, "update_incompatible"))
        assertEquals(UpgradeTrouble.ForeignKey, UpgradeRules.setupTrouble(2, "SIGNATURES differ"))
        assertEquals(UpgradeTrouble.ForeignKey, UpgradeRules.setupTrouble(7, "downgrade with bad signature"))
    }

    @Test fun installFailureStatusRows() {
        assertEquals(UpgradeTrouble.NoRoom, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_NO_ROOM, "no room"))
        assertEquals(UpgradeTrouble.Corrupt, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_UNUSABLE, null))
        assertEquals(UpgradeTrouble.Forbidden, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_FORBIDDEN, "policy"))
        assertEquals(UpgradeTrouble.NotLater, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_UNFIT, "version downgrade"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_UNFIT, null))
        // DOWNGRADE decides only with the incompatible status.
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_CLASH, "DOWNGRADE"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_ABANDONED, null))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(UpgradeRules.INSTALL_CLASH, null))
    }

    // --- httpTrouble ---

    @Test fun httpFailureCases() {
        assertNull(UpgradeRules.httpTrouble(200))
        assertNull(UpgradeRules.httpTrouble(206))
        assertNull(UpgradeRules.httpTrouble(299))
        assertEquals(UpgradeTrouble.Absent, UpgradeRules.httpTrouble(404))
        assertEquals(UpgradeTrouble.Offline, UpgradeRules.httpTrouble(401))
        assertEquals(UpgradeTrouble.Offline, UpgradeRules.httpTrouble(502))
        assertEquals(UpgradeTrouble.Offline, UpgradeRules.httpTrouble(301))
        assertEquals(UpgradeTrouble.Offline, UpgradeRules.httpTrouble(199))
        assertEquals(UpgradeTrouble.Offline, UpgradeRules.httpTrouble(300))
    }

    // --- worthRedraw ---

    private val total = 40L * 1024 * 1024

    @Test fun progressExamples() {
        assertFalse(UpgradeRules.worthRedraw(0, 64L * 1024, total))
        assertTrue(UpgradeRules.worthRedraw(0, total / 100 + 1, total))
        assertFalse(UpgradeRules.worthRedraw(total / 100 + 1, total / 100 + 64L * 1024, total))
        assertTrue(UpgradeRules.worthRedraw(total - 1, total, total))
        assertFalse(UpgradeRules.worthRedraw(0, 128L * 1024, -1))
        assertTrue(UpgradeRules.worthRedraw(0, 256L * 1024, -1))
    }

    @Test fun progressAroundAWholePercent() {
        // 1 % of 40 MiB is 419 430.4 bytes: 419 430 is still 0 %, 419 431 is 1 %.
        val onePercent = (total + 99) / 100 // first byte count at 1 %
        assertFalse(UpgradeRules.worthRedraw(0, onePercent - 1, total))
        assertTrue(UpgradeRules.worthRedraw(0, onePercent, total))
        // Exact whole percents with a total of 10 000.
        assertFalse(UpgradeRules.worthRedraw(100, 199, 10_000))
        assertTrue(UpgradeRules.worthRedraw(100, 200, 10_000))
        assertFalse(UpgradeRules.worthRedraw(5_000, 5_099, 10_000))
        assertTrue(UpgradeRules.worthRedraw(5_099, 5_100, 10_000))
    }

    @Test fun progressWithUnknownSizeAroundTheStep() {
        val step = 256L * 1024
        assertFalse(UpgradeRules.worthRedraw(1_000, 1_000 + step - 1, -1))
        assertTrue(UpgradeRules.worthRedraw(1_000, 1_000 + step, -1))
        assertTrue(UpgradeRules.worthRedraw(0, step, 0)) // total 0 is unknown too
        assertFalse(UpgradeRules.worthRedraw(0, step - 1, 0))
    }

    @Test fun progressAlwaysShowsTheEnd() {
        assertTrue(UpgradeRules.worthRedraw(total, total, total))
        assertTrue(UpgradeRules.worthRedraw(total - 1, total + 5, total))
        assertTrue(UpgradeRules.worthRedraw(0, 7, 7))
        assertFalse(UpgradeRules.worthRedraw(total - 2, total - 1, total))
    }

    @Test fun progressDoesNotOverflow() {
        val huge = Long.MAX_VALUE - 1
        assertFalse(UpgradeRules.worthRedraw(huge / 2, huge / 2 + 1, huge))
        assertTrue(UpgradeRules.worthRedraw(0, huge / 2, huge))
        assertFalse(UpgradeRules.worthRedraw(Long.MAX_VALUE, Long.MAX_VALUE, -1))
    }
}

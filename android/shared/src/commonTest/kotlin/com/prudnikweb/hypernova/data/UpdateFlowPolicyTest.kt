package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFlowPolicyTest {
    // --- constants ---

    @Test fun pathsAndStatusesHaveTheirValues() {
        assertEquals("/download/android/Hypernova.apk", UpdatePolicy.APK_PATH)
        assertEquals("/download/android", UpdatePolicy.PAGE_PATH)
        assertEquals(-1, UpdatePolicy.STATUS_PENDING_USER_ACTION)
        assertEquals(0, UpdatePolicy.STATUS_SUCCESS)
        assertEquals(2, UpdatePolicy.STATUS_FAILURE_BLOCKED)
        assertEquals(3, UpdatePolicy.STATUS_FAILURE_ABORTED)
        assertEquals(4, UpdatePolicy.STATUS_FAILURE_INVALID)
        assertEquals(5, UpdatePolicy.STATUS_FAILURE_CONFLICT)
        assertEquals(6, UpdatePolicy.STATUS_FAILURE_STORAGE)
        assertEquals(7, UpdatePolicy.STATUS_FAILURE_INCOMPATIBLE)
    }

    @Test fun enumEntriesAreInOrder() {
        assertEquals(
            listOf("Network", "Missing", "Damaged", "OtherApp", "NotNewer", "Storage", "OtherKey", "Blocked", "Install"),
            UpdateFailure.values().map { it.name },
        )
        assertEquals(listOf("Ok", "Unreadable", "OtherApp", "NotNewer"), ArchiveVerdict.values().map { it.name })
    }

    // --- apkUrl ---

    @Test fun apkUrlOnAnAddress() {
        assertEquals("https://192.168.0.149:47323/download/android/Hypernova.apk", UpdatePolicy.apkUrl("https://192.168.0.149:47323"))
    }

    @Test fun apkUrlDropsATrailingSlash() {
        assertEquals("https://hypernova.example.com/download/android/Hypernova.apk", UpdatePolicy.apkUrl("https://hypernova.example.com/"))
    }

    @Test fun apkUrlDropsSeveralTrailingSlashes() {
        assertEquals("https://hypernova.example.com/download/android/Hypernova.apk", UpdatePolicy.apkUrl("https://hypernova.example.com///"))
    }

    // --- browserPage ---

    @Test fun browserPageIsNullOnAnIpv4Address() {
        assertNull(UpdatePolicy.browserPage("https://192.168.0.149:47323"))
    }

    @Test fun browserPageIsNullOnAnIpv6AddressInBrackets() {
        assertNull(UpdatePolicy.browserPage("https://[fd00::5]:47323"))
    }

    @Test fun browserPageIsNullOnPlainHttpName() {
        assertNull(UpdatePolicy.browserPage("http://hypernova.example.com"))
    }

    @Test fun browserPageIsNullOnPlainHttpAddress() {
        assertNull(UpdatePolicy.browserPage("http://10.0.2.2:47321"))
    }

    @Test fun browserPageWithATrailingSlash() {
        assertEquals("https://hypernova.example.com/download/android", UpdatePolicy.browserPage("https://hypernova.example.com/"))
    }

    @Test fun browserPageWithSeveralTrailingSlashes() {
        assertEquals("https://hypernova.example.com/download/android", UpdatePolicy.browserPage("https://hypernova.example.com///"))
    }

    @Test fun browserPageOnANameWithAPort() {
        assertEquals("https://hypernova.example.com:8443/download/android", UpdatePolicy.browserPage("https://hypernova.example.com:8443"))
    }

    @Test fun browserPageIsNullOnTextThatIsNotAUrl() {
        assertNull(UpdatePolicy.browserPage("not a url"))
        assertNull(UpdatePolicy.browserPage(""))
    }

    // --- isAddress ---

    @Test fun isAddressCases() {
        assertFalse(UpdatePolicy.isAddress(""))
        assertTrue(UpdatePolicy.isAddress("10.0.0.1"))
        assertTrue(UpdatePolicy.isAddress("fd00::5"))
        assertFalse(UpdatePolicy.isAddress("hypernova.example.com"))
        assertFalse(UpdatePolicy.isAddress("host1"))
        assertTrue(UpdatePolicy.isAddress("1.2.3.4.5")) // looks like one
    }

    // --- verify ---

    private val me = "app.hypernova"

    @Test fun verifyEqualVersionIsNotNewer() {
        assertEquals(ArchiveVerdict.NotNewer, UpdatePolicy.verify(me, 10, me, 10))
    }

    @Test fun verifyLowerVersionIsNotNewer() {
        assertEquals(ArchiveVerdict.NotNewer, UpdatePolicy.verify(me, 9, me, 10))
    }

    @Test fun verifyHigherVersionIsOk() {
        assertEquals(ArchiveVerdict.Ok, UpdatePolicy.verify(me, 11, me, 10))
    }

    @Test fun verifyAnotherPackage() {
        assertEquals(ArchiveVerdict.OtherApp, UpdatePolicy.verify("com.other", 11, me, 10))
        // Another package wins over an old version.
        assertEquals(ArchiveVerdict.OtherApp, UpdatePolicy.verify("com.other", 1, me, 10))
    }

    @Test fun verifyNullPackageOrVersionIsUnreadable() {
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify(null, 11, me, 10))
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify(me, null, me, 10))
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify(null, null, me, 10))
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify("com.other", null, me, 10))
    }

    // --- installFailure ---

    @Test fun installFailureExamples() {
        assertEquals(
            UpdateFailure.OtherKey,
            UpdatePolicy.installFailure(5, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package x signatures do not match newer version; ignoring!"),
        )
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(5, "INSTALL_FAILED_CONFLICTING_PROVIDER"))
        assertEquals(UpdateFailure.Storage, UpdatePolicy.installFailure(6, null))
        assertEquals(UpdateFailure.Damaged, UpdatePolicy.installFailure(4, "INSTALL_PARSE_FAILED_NOT_APK"))
        assertEquals(UpdateFailure.Blocked, UpdatePolicy.installFailure(2, null))
        assertEquals(UpdateFailure.NotNewer, UpdatePolicy.installFailure(7, "INSTALL_FAILED_VERSION_DOWNGRADE"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(7, "something else"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(1, null))
    }

    @Test fun installFailureSignatureWinsWhateverTheStatusAndCase() {
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(6, "Signature mismatch"))
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(4, "update_incompatible"))
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(2, "SIGNATURES differ"))
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(7, "downgrade with bad signature"))
    }

    @Test fun installFailureStatusRows() {
        assertEquals(UpdateFailure.Storage, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_STORAGE, "no room"))
        assertEquals(UpdateFailure.Damaged, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_INVALID, null))
        assertEquals(UpdateFailure.Blocked, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_BLOCKED, "policy"))
        assertEquals(UpdateFailure.NotNewer, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_INCOMPATIBLE, "version downgrade"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_INCOMPATIBLE, null))
        // DOWNGRADE decides only with the incompatible status.
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_CONFLICT, "DOWNGRADE"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_ABORTED, null))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(UpdatePolicy.STATUS_FAILURE_CONFLICT, null))
    }

    // --- httpFailure ---

    @Test fun httpFailureCases() {
        assertNull(UpdatePolicy.httpFailure(200))
        assertNull(UpdatePolicy.httpFailure(206))
        assertNull(UpdatePolicy.httpFailure(299))
        assertEquals(UpdateFailure.Missing, UpdatePolicy.httpFailure(404))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(401))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(502))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(301))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(199))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(300))
    }

    // --- progressWorthShowing ---

    private val total = 40L * 1024 * 1024

    @Test fun progressExamples() {
        assertFalse(UpdatePolicy.progressWorthShowing(0, 64L * 1024, total))
        assertTrue(UpdatePolicy.progressWorthShowing(0, total / 100 + 1, total))
        assertFalse(UpdatePolicy.progressWorthShowing(total / 100 + 1, total / 100 + 64L * 1024, total))
        assertTrue(UpdatePolicy.progressWorthShowing(total - 1, total, total))
        assertFalse(UpdatePolicy.progressWorthShowing(0, 128L * 1024, -1))
        assertTrue(UpdatePolicy.progressWorthShowing(0, 256L * 1024, -1))
    }

    @Test fun progressAroundAWholePercent() {
        // 1 % of 40 MiB is 419 430.4 bytes: 419 430 is still 0 %, 419 431 is 1 %.
        val onePercent = (total + 99) / 100 // first byte count at 1 %
        assertFalse(UpdatePolicy.progressWorthShowing(0, onePercent - 1, total))
        assertTrue(UpdatePolicy.progressWorthShowing(0, onePercent, total))
        // Exact whole percents with a total of 10 000.
        assertFalse(UpdatePolicy.progressWorthShowing(100, 199, 10_000))
        assertTrue(UpdatePolicy.progressWorthShowing(100, 200, 10_000))
        assertFalse(UpdatePolicy.progressWorthShowing(5_000, 5_099, 10_000))
        assertTrue(UpdatePolicy.progressWorthShowing(5_099, 5_100, 10_000))
    }

    @Test fun progressWithUnknownSizeAroundTheStep() {
        val step = 256L * 1024
        assertFalse(UpdatePolicy.progressWorthShowing(1_000, 1_000 + step - 1, -1))
        assertTrue(UpdatePolicy.progressWorthShowing(1_000, 1_000 + step, -1))
        assertTrue(UpdatePolicy.progressWorthShowing(0, step, 0)) // total 0 is unknown too
        assertFalse(UpdatePolicy.progressWorthShowing(0, step - 1, 0))
    }

    @Test fun progressAlwaysShowsTheEnd() {
        assertTrue(UpdatePolicy.progressWorthShowing(total, total, total))
        assertTrue(UpdatePolicy.progressWorthShowing(total - 1, total + 5, total))
        assertTrue(UpdatePolicy.progressWorthShowing(0, 7, 7))
        assertFalse(UpdatePolicy.progressWorthShowing(total - 2, total - 1, total))
    }

    @Test fun progressDoesNotOverflow() {
        val huge = Long.MAX_VALUE - 1
        assertFalse(UpdatePolicy.progressWorthShowing(huge / 2, huge / 2 + 1, huge))
        assertTrue(UpdatePolicy.progressWorthShowing(0, huge / 2, huge))
        assertFalse(UpdatePolicy.progressWorthShowing(Long.MAX_VALUE, Long.MAX_VALUE, -1))
    }
}

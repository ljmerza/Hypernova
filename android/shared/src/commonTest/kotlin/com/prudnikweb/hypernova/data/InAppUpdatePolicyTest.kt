package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppUpdatePolicyTest {

    // fraction

    @Test fun fractionTableRows() {
        assertEquals(0.25f, UpdateState.Downloading(1, 300, 1200).fraction!!, 0f)
        assertEquals(1.0f, UpdateState.Downloading(1, 5000, 1200).fraction!!, 0f)
        assertEquals(0.0f, UpdateState.Downloading(1, -10, 1200).fraction!!, 0f)
        assertNull(UpdateState.Downloading(1, 700, -1).fraction)
        assertNull(UpdateState.Downloading(1, 700, 0).fraction)
    }

    @Test fun fractionBoundaries() {
        assertEquals(0f, UpdateState.Downloading(1, 0, 1).fraction!!, 0f)
        assertEquals(1f, UpdateState.Downloading(1, 1, 1).fraction!!, 0f)
        assertEquals(1f, UpdateState.Downloading(1, 1200, 1200).fraction!!, 0f)
        assertEquals(1f, UpdateState.Downloading(1, Long.MAX_VALUE, 1).fraction!!, 0f)
        assertEquals(0f, UpdateState.Downloading(1, Long.MIN_VALUE, 1).fraction!!, 0f)
        assertEquals(0.5f, UpdateState.Downloading(1, Long.MAX_VALUE / 2, Long.MAX_VALUE).fraction!!, 1e-6f)
        assertNull(UpdateState.Downloading(1, 0, 0).fraction)
        assertNull(UpdateState.Downloading(1, 0, Long.MIN_VALUE).fraction)
    }

    // apkUrl

    @Test fun apkUrlStripsTrailingSlashes() {
        assertEquals("https://10.1.2.3:47323/download/android/Hypernova.apk", UpdatePolicy.apkUrl("https://10.1.2.3:47323//"))
        assertEquals("https://10.1.2.3:47323/download/android/Hypernova.apk", UpdatePolicy.apkUrl("https://10.1.2.3:47323/"))
        assertEquals("https://10.1.2.3:47323/download/android/Hypernova.apk", UpdatePolicy.apkUrl("https://10.1.2.3:47323"))
        assertEquals("https://h.example/base/download/android/Hypernova.apk", UpdatePolicy.apkUrl("https://h.example/base///"))
    }

    @Test fun constants() {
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

    // browserPage

    @Test fun browserPageTable() {
        assertEquals("https://build.example.org/download/android", UpdatePolicy.browserPage("https://build.example.org"))
        assertEquals("https://build.example.org:8443/download/android", UpdatePolicy.browserPage("https://build.example.org:8443//"))
        assertEquals("https://build.example.org/download/android", UpdatePolicy.browserPage("  https://build.example.org/  "))
        assertNull(UpdatePolicy.browserPage("https://10.1.2.3:47323"))
        assertNull(UpdatePolicy.browserPage("https://[fd12::7]:47323"))
        assertNull(UpdatePolicy.browserPage("http://build.example.org"))
        assertNull(UpdatePolicy.browserPage("build.example.org"))
    }

    @Test fun browserPageOddInputs() {
        assertNull(UpdatePolicy.browserPage(""))
        assertNull(UpdatePolicy.browserPage("   "))
        assertNull(UpdatePolicy.browserPage("not a url"))
        assertEquals("HTTPS://Build.Example.org/download/android", UpdatePolicy.browserPage("HTTPS://Build.Example.org"))
    }

    // isAddress

    @Test fun isAddressExamples() {
        assertTrue(UpdatePolicy.isAddress("10.1.2.3"))
        assertTrue(UpdatePolicy.isAddress("fd12::7"))
        assertTrue(UpdatePolicy.isAddress("::1"))
        assertTrue(UpdatePolicy.isAddress("1.2"))
        assertTrue(UpdatePolicy.isAddress("127"))
        assertFalse(UpdatePolicy.isAddress(""))
        assertFalse(UpdatePolicy.isAddress("build.example.org"))
        assertFalse(UpdatePolicy.isAddress("host7"))
        assertFalse(UpdatePolicy.isAddress("7host"))
        assertFalse(UpdatePolicy.isAddress("１２３")) // non-ASCII digits
    }

    // verify

    @Test fun verifyTable() {
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify(null, 10, "app", 5))
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify("app", null, "app", 5))
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify(null, null, "app", 5))
        assertEquals(ArchiveVerdict.OtherApp, UpdatePolicy.verify("other", 10, "app", 5))
        assertEquals(ArchiveVerdict.NotNewer, UpdatePolicy.verify("app", 5, "app", 5))
        assertEquals(ArchiveVerdict.NotNewer, UpdatePolicy.verify("app", 4, "app", 5))
        assertEquals(ArchiveVerdict.Ok, UpdatePolicy.verify("app", 6, "app", 5))
    }

    @Test fun verifyPrecedence() {
        // Other app wins over not newer.
        assertEquals(ArchiveVerdict.OtherApp, UpdatePolicy.verify("other", 1, "app", 5))
        // Unknown version wins over other app.
        assertEquals(ArchiveVerdict.Unreadable, UpdatePolicy.verify("other", null, "app", 5))
        // Package match is exact.
        assertEquals(ArchiveVerdict.OtherApp, UpdatePolicy.verify("App", 6, "app", 5))
    }

    // installFailure

    @Test fun installFailureTable() {
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(5, "Package mismatch: SIGNATURE differs"))
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(1, "failed: update_incompatible"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(5, "another app holds the provider"))
        assertEquals(UpdateFailure.Storage, UpdatePolicy.installFailure(6, "no room"))
        assertEquals(UpdateFailure.Damaged, UpdatePolicy.installFailure(4, null))
        assertEquals(UpdateFailure.Blocked, UpdatePolicy.installFailure(2, "policy"))
        assertEquals(UpdateFailure.NotNewer, UpdatePolicy.installFailure(7, "version downgrade refused"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(7, "abi"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(3, null))
    }

    @Test fun installFailurePrecedence() {
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(6, "signature"))
        assertEquals(UpdateFailure.OtherKey, UpdatePolicy.installFailure(7, "DOWNGRADE; INSTALL_FAILED_UPDATE_INCOMPATIBLE"))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(7, null))
        assertEquals(UpdateFailure.Install, UpdatePolicy.installFailure(4 + 100, "downgrade"))
        assertEquals(UpdateFailure.Storage, UpdatePolicy.installFailure(6, "downgrade"))
    }

    // httpFailure

    @Test fun httpFailureCodes() {
        assertNull(UpdatePolicy.httpFailure(200))
        assertNull(UpdatePolicy.httpFailure(204))
        assertNull(UpdatePolicy.httpFailure(299))
        assertEquals(UpdateFailure.Missing, UpdatePolicy.httpFailure(404))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(403))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(500))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(304))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(199))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(300))
        assertEquals(UpdateFailure.Network, UpdatePolicy.httpFailure(-1))
    }

    // progressWorthShowing

    @Test fun progressTable() {
        assertFalse(UpdatePolicy.progressWorthShowing(0, 999, 100_000))
        assertTrue(UpdatePolicy.progressWorthShowing(0, 1_000, 100_000))
        assertFalse(UpdatePolicy.progressWorthShowing(1_000, 1_999, 100_000))
        assertTrue(UpdatePolicy.progressWorthShowing(1_999, 2_000, 100_000))
        assertTrue(UpdatePolicy.progressWorthShowing(99_000, 100_000, 100_000))
        assertFalse(UpdatePolicy.progressWorthShowing(10, 262_153, -1))
        assertTrue(UpdatePolicy.progressWorthShowing(10, 262_154, -1))
    }

    @Test fun progressEdges() {
        assertTrue(UpdatePolicy.progressWorthShowing(0, 262_144, 0))
        assertFalse(UpdatePolicy.progressWorthShowing(0, 262_143, 0))
        assertTrue(UpdatePolicy.progressWorthShowing(100_000, 100_000, 100_000)) // at total
        assertTrue(UpdatePolicy.progressWorthShowing(0, 200_000, 100_000)) // beyond total
        assertFalse(UpdatePolicy.progressWorthShowing(5_000, 4_000, 100_000)) // went backwards
        assertFalse(UpdatePolicy.progressWorthShowing(500, 100, -1))
        assertTrue(UpdatePolicy.progressWorthShowing(0, 1, 100)) // 1 percent of a 100-byte file
        assertFalse(UpdatePolicy.progressWorthShowing(0, 1, 101))
    }

    @Test fun progressNearLongMax() {
        val max = Long.MAX_VALUE
        // total near max
        assertFalse(UpdatePolicy.progressWorthShowing(0, max / 100 - 1, max))
        assertTrue(UpdatePolicy.progressWorthShowing(0, max / 100 + 1, max))
        assertFalse(UpdatePolicy.progressWorthShowing(max - 2, max - 1, max))
        assertTrue(UpdatePolicy.progressWorthShowing(max - 1, max, max))
        assertFalse(UpdatePolicy.progressWorthShowing(max / 2 - 10, max / 2, max)) // both 49%
        assertTrue(UpdatePolicy.progressWorthShowing(max / 2, max / 2 + 1, max)) // (max + 1) / 2 is exactly 50%
        assertTrue(UpdatePolicy.progressWorthShowing(max / 2, max / 2 + max / 50, max - 1))
        // read near max
        assertTrue(UpdatePolicy.progressWorthShowing(0, max, 100_000))
        assertTrue(UpdatePolicy.progressWorthShowing(0, max, -1))
        assertTrue(UpdatePolicy.progressWorthShowing(0, max - 1, max))
        // lastShown near max
        assertFalse(UpdatePolicy.progressWorthShowing(max, 50_000, 100_000))
        assertFalse(UpdatePolicy.progressWorthShowing(max, 1_000_000, -1))
        assertFalse(UpdatePolicy.progressWorthShowing(max - 1, max, -1))
        assertTrue(UpdatePolicy.progressWorthShowing(max, max, max))
        // extremes on the negative side
        assertTrue(UpdatePolicy.progressWorthShowing(Long.MIN_VALUE, max, -1))
        assertFalse(UpdatePolicy.progressWorthShowing(Long.MIN_VALUE, 0, max))
        assertTrue(UpdatePolicy.progressWorthShowing(Long.MIN_VALUE, max, Long.MIN_VALUE))
    }

    @Test fun progressEveryPercentStepOnce() {
        val total = 123_457L
        var last = 0L
        var shown = 0
        var read = 0L
        while (read < total) {
            read = minOf(total, read + 97)
            if (UpdatePolicy.progressWorthShowing(last, read, total)) {
                shown++
                last = read
            }
        }
        assertEquals(100, shown)
    }
}

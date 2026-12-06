package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFlowPolicyTest {
    // --- constants ---

    @Test fun pathsAndStatusesHaveTheirValues() {
        // The values SPEC.md fixes, as a table: (what, actual, expected).
        val texts = listOf(
            Triple("DOWNLOAD_FILE", UpgradeRules.DOWNLOAD_FILE, "/download/android/Hypernova.apk"),
            Triple("DOWNLOAD_PAGE", UpgradeRules.DOWNLOAD_PAGE, "/download/android"),
        )
        for ((name, actual, expected) in texts) assertEquals(name, expected, actual)

        val statuses = mapOf(
            "ASKS_OWNER" to (UpgradeRules.ASKS_OWNER to -1),
            "INSTALL_OK" to (UpgradeRules.INSTALL_OK to 0),
            "INSTALL_FORBIDDEN" to (UpgradeRules.INSTALL_FORBIDDEN to 2),
            "INSTALL_ABANDONED" to (UpgradeRules.INSTALL_ABANDONED to 3),
            "INSTALL_UNUSABLE" to (UpgradeRules.INSTALL_UNUSABLE to 4),
            "INSTALL_CLASH" to (UpgradeRules.INSTALL_CLASH to 5),
            "INSTALL_NO_ROOM" to (UpgradeRules.INSTALL_NO_ROOM to 6),
            "INSTALL_UNFIT" to (UpgradeRules.INSTALL_UNFIT to 7),
        )
        for ((name, pair) in statuses) assertEquals(name, pair.second, pair.first)
        // The installer statuses run one after another from ASKS_OWNER, skipping only 1.
        assertEquals(listOf(-1, 0, 2, 3, 4, 5, 6, 7), statuses.values.map { it.first })
    }

    @Test fun enumEntriesAreInOrder() {
        val troubles = "Offline Absent Corrupt ForeignApp NotLater NoRoom ForeignKey Forbidden SetupBroke".split(' ')
        UpgradeTrouble.values().forEachIndexed { i, t -> assertEquals("UpgradeTrouble #$i", troubles[i], t.name) }
        assertEquals(troubles.size, UpgradeTrouble.values().size)

        val checks = "Fine Garbled ForeignApp NotLater".split(' ')
        PackageCheck.values().forEachIndexed { i, c -> assertEquals("PackageCheck #$i", checks[i], c.name) }
        assertEquals(checks.size, PackageCheck.values().size)
    }

    // --- fetchAddress ---

    @Test fun apkUrlOnAnAddress() {
        assertEquals(
            "https://172.20.4.31:51834/download/android/Hypernova.apk",
            UpgradeRules.fetchAddress("https://172.20.4.31:51834"),
        )
    }

    @Test fun apkUrlDropsATrailingSlash() {
        assertEquals(
            "https://relay.quillmoor.test/download/android/Hypernova.apk",
            UpgradeRules.fetchAddress("https://relay.quillmoor.test/"),
        )
    }

    @Test fun apkUrlDropsSeveralTrailingSlashes() {
        assertEquals(
            "https://relay.quillmoor.test:6210/download/android/Hypernova.apk",
            UpgradeRules.fetchAddress("https://relay.quillmoor.test:6210////"),
        )
    }

    // --- pageForBrowser ---

    @Test fun browserPageIsNullOnAnIpv4Address() {
        assertNull(UpgradeRules.pageForBrowser("https://10.77.3.200:39001"))
    }

    @Test fun browserPageIsNullOnAnIpv6AddressInBrackets() {
        assertNull(UpgradeRules.pageForBrowser("https://[fd12:3456::a1]:39001"))
    }

    @Test fun browserPageIsNullOnPlainHttpName() {
        assertNull(UpgradeRules.pageForBrowser("http://builds.orchardline.test"))
    }

    @Test fun browserPageIsNullOnPlainHttpAddress() {
        assertNull(UpgradeRules.pageForBrowser("http://192.0.2.15:8080"))
    }

    @Test fun browserPageWithATrailingSlash() {
        assertEquals(
            "https://builds.orchardline.test/download/android",
            UpgradeRules.pageForBrowser("https://builds.orchardline.test/"),
        )
    }

    @Test fun browserPageWithSeveralTrailingSlashes() {
        assertEquals(
            "https://mirror.orchardline.test/download/android",
            UpgradeRules.pageForBrowser("https://mirror.orchardline.test//"),
        )
    }

    @Test fun browserPageOnANameWithAPort() {
        assertEquals(
            "https://builds.orchardline.test:9643/download/android",
            UpgradeRules.pageForBrowser("https://builds.orchardline.test:9643"),
        )
    }

    @Test fun browserPageIsNullOnTextThatIsNotAUrl() {
        for (text in listOf("plainly no link here", "relay.quillmoor.test", "")) {
            assertNull("\"$text\"", UpgradeRules.pageForBrowser(text))
        }
    }

    // --- isIp ---

    @Test fun isAddressCases() {
        val cases = listOf(
            "" to false, // empty
            "172.31.255.7" to true, // IPv4
            "2001:db8::17" to true, // IPv6
            "builds.orchardline.test" to false, // a name with letters and dots
            "relay7" to false, // letters and a digit
            "9.8.7.6.5.4" to true, // not valid IPv4, but looks like one
        )
        for ((host, expected) in cases) assertEquals("\"$host\"", expected, UpgradeRules.isIp(host))
    }

    // --- vet ---

    private val mine = "dev.quillmoor.remote"
    private val other = "org.sample.viewer"
    private val installed = 4_210L

    @Test fun verifyEqualVersionIsNotNewer() {
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet(mine, installed, mine, installed))
    }

    @Test fun verifyLowerVersionIsNotNewer() {
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet(mine, installed - 1, mine, installed))
    }

    @Test fun verifyHigherVersionIsOk() {
        assertEquals(PackageCheck.Fine, UpgradeRules.vet(mine, installed + 1, mine, installed))
    }

    @Test fun verifyAnotherPackage() {
        assertEquals(PackageCheck.ForeignApp, UpgradeRules.vet(other, installed + 37, mine, installed))
        // The package is checked before the version.
        assertEquals(PackageCheck.ForeignApp, UpgradeRules.vet(other, 3L, mine, installed))
    }

    @Test fun verifyNullPackageOrVersionIsUnreadable() {
        val unreadable = listOf<Pair<String?, Long?>>(
            null to installed + 37,
            mine to null,
            null to null,
            other to null,
        )
        for ((pkg, version) in unreadable) {
            assertEquals("$pkg / $version", PackageCheck.Garbled, UpgradeRules.vet(pkg, version, mine, installed))
        }
    }

    // --- setupTrouble ---

    private fun troubleCase(status: Int, message: String?, expected: UpgradeTrouble) =
        assertEquals("($status, $message)", expected, UpgradeRules.setupTrouble(status, message))

    @Test fun installFailureExamples() {
        // One case per row of SPEC.md's table, in its order, with fresh messages and statuses.
        troubleCase(
            UpgradeRules.INSTALL_CLASH,
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package dev.quillmoor.remote signatures do not match previously installed version",
            UpgradeTrouble.ForeignKey,
        )
        troubleCase(UpgradeRules.INSTALL_CLASH, "INSTALL_FAILED_DUPLICATE_PERMISSION", UpgradeTrouble.SetupBroke)
        troubleCase(UpgradeRules.INSTALL_NO_ROOM, "INSTALL_FAILED_INSUFFICIENT_STORAGE", UpgradeTrouble.NoRoom)
        troubleCase(UpgradeRules.INSTALL_UNUSABLE, "INSTALL_PARSE_FAILED_NO_CERTIFICATES", UpgradeTrouble.Corrupt)
        troubleCase(UpgradeRules.INSTALL_FORBIDDEN, "INSTALL_FAILED_USER_RESTRICTED", UpgradeTrouble.Forbidden)
        troubleCase(UpgradeRules.INSTALL_UNFIT, "Failure [INSTALL_FAILED_VERSION_DOWNGRADE: 4209 < 4210]", UpgradeTrouble.NotLater)
        troubleCase(UpgradeRules.INSTALL_UNFIT, "INSTALL_FAILED_OLDER_SDK", UpgradeTrouble.SetupBroke)
        troubleCase(11, null, UpgradeTrouble.SetupBroke)
    }

    @Test fun installFailureSignatureWinsWhateverTheStatusAndCase() {
        troubleCase(UpgradeRules.INSTALL_OK, "apk SiGnAtUrE could not be verified", UpgradeTrouble.ForeignKey)
        troubleCase(UpgradeRules.INSTALL_ABANDONED, "Update_Incompatible with the installed copy", UpgradeTrouble.ForeignKey)
        troubleCase(UpgradeRules.INSTALL_NO_ROOM, "no space left; also SIGNATURE changed", UpgradeTrouble.ForeignKey)
        troubleCase(UpgradeRules.ASKS_OWNER, "uPdAtE_iNcOmPaTiBlE", UpgradeTrouble.ForeignKey)
        // Signature is checked before the downgrade row.
        troubleCase(UpgradeRules.INSTALL_UNFIT, "Downgrade refused: new signature", UpgradeTrouble.ForeignKey)
    }

    @Test fun installFailureStatusRows() {
        troubleCase(UpgradeRules.INSTALL_NO_ROOM, null, UpgradeTrouble.NoRoom)
        troubleCase(UpgradeRules.INSTALL_UNUSABLE, "archive truncated at byte 88", UpgradeTrouble.Corrupt)
        troubleCase(UpgradeRules.INSTALL_FORBIDDEN, "blocked by work profile", UpgradeTrouble.Forbidden)
        troubleCase(UpgradeRules.INSTALL_UNFIT, "refusing a downGRADE", UpgradeTrouble.NotLater)
        troubleCase(UpgradeRules.INSTALL_UNFIT, null, UpgradeTrouble.SetupBroke)
        // A downgrade message decides only with INSTALL_UNFIT.
        troubleCase(UpgradeRules.INSTALL_CLASH, "VERSION_DOWNGRADE detected", UpgradeTrouble.SetupBroke)
        troubleCase(UpgradeRules.INSTALL_FORBIDDEN, "a downgrade, not an update", UpgradeTrouble.Forbidden)
        troubleCase(UpgradeRules.INSTALL_ABANDONED, "session abandoned", UpgradeTrouble.SetupBroke)
        troubleCase(UpgradeRules.INSTALL_CLASH, "", UpgradeTrouble.SetupBroke)
    }

    // --- httpTrouble ---

    @Test fun httpFailureCases() {
        // 200 to 299 (both ends fixed by SPEC.md) are fine; 404 is Absent; everything else is Offline.
        for (code in listOf(200, 204, 251, 299)) assertNull("$code", UpgradeRules.httpTrouble(code))
        assertEquals(UpgradeTrouble.Absent, UpgradeRules.httpTrouble(404))
        for (code in listOf(199, 300, 302, 403, 405, 418, 500, 503, 0, -2)) {
            assertEquals("$code", UpgradeTrouble.Offline, UpgradeRules.httpTrouble(code))
        }
    }

    // --- worthRedraw ---

    /** 30 MiB plus a little, so that 1 % isn't a whole number of bytes: 314 576.07. */
    private val total = 30L * 1024 * 1024 + 7
    private val step = 256L * 1024 // fixed by SPEC.md

    @Test fun progressExamples() {
        // The same shapes as SPEC.md's examples, with this class's own total and counts.
        assertFalse(UpgradeRules.worthRedraw(0, 90_000, total)) // still 0 %
        assertTrue(UpgradeRules.worthRedraw(0, total / 100 + 1, total)) // reaches 1 %
        assertFalse(UpgradeRules.worthRedraw(total / 100 + 1, total / 100 + 150_000, total)) // still 1 %
        assertTrue(UpgradeRules.worthRedraw(total - 1, total, total)) // the end
        assertFalse(UpgradeRules.worthRedraw(0, 200_000, -6)) // unknown size, short of the step
        assertTrue(UpgradeRules.worthRedraw(0, step, -6)) // unknown size, exactly the step
    }

    @Test fun progressAroundAWholePercent() {
        // First byte count at 1 %: ceil(total / 100).
        val onePercent = (total + 99) / 100
        assertFalse(UpgradeRules.worthRedraw(0, onePercent - 1, total))
        assertTrue(UpgradeRules.worthRedraw(0, onePercent, total))
        // A total where every percent is a whole number of bytes: 1 % = 2 750.
        val even = 275_000L
        val cases = listOf(
            Triple(2_750L, 5_499L, false), // one below 2 %
            Triple(2_750L, 5_500L, true), // exactly 2 %
            Triple(156_750L, 159_499L, false), // 57 %, one below 58 %
            Triple(159_499L, 159_500L, true), // from just below 58 % to exactly 58 %
        )
        for ((last, read, expected) in cases) {
            assertEquals("($last, $read)", expected, UpgradeRules.worthRedraw(last, read, even))
        }
    }

    @Test fun progressWithUnknownSizeAroundTheStep() {
        val last = 7_777L
        assertFalse(UpgradeRules.worthRedraw(last, last + step - 1, -42))
        assertTrue(UpgradeRules.worthRedraw(last, last + step, -42))
        // total 0 is unknown size too (the "0 or less" edge).
        assertTrue(UpgradeRules.worthRedraw(31_000, 31_000 + step, 0))
        assertFalse(UpgradeRules.worthRedraw(31_000, 31_000 + step - 1, 0))
    }

    @Test fun progressAlwaysShowsTheEnd() {
        assertTrue(UpgradeRules.worthRedraw(total, total, total)) // at the end, even with nothing new
        assertTrue(UpgradeRules.worthRedraw(total - 3, total + 11, total)) // past the end
        assertTrue(UpgradeRules.worthRedraw(0, 13, 13)) // tiny file, all at once
        assertFalse(UpgradeRules.worthRedraw(total - 2, total - 1, total)) // 99 % both: not the end yet
    }

    @Test fun progressDoesNotOverflow() {
        val huge = Long.MAX_VALUE - 1_000
        assertFalse(UpgradeRules.worthRedraw(huge / 3, huge / 3 + 1, huge)) // 33 % both
        assertTrue(UpgradeRules.worthRedraw(0, huge / 3, huge)) // 0 % to 33 %
        assertFalse(UpgradeRules.worthRedraw(Long.MAX_VALUE - 5, Long.MAX_VALUE, -9)) // only 5 bytes past
    }
}

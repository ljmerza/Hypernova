package com.prudnikweb.hypernova.data

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpgradeStepsRulesTest {
    private val max = Long.MAX_VALUE
    private val min = Long.MIN_VALUE

    // ---- fetchAddress

    @Test
    fun fetchAddressWithoutTrailingSlash() {
        assertEquals(
            "https://192.168.7.20:47323/download/android/Hypernova.apk",
            UpgradeRules.fetchAddress("https://192.168.7.20:47323"),
        )
    }

    @Test
    fun fetchAddressWithOneTrailingSlash() {
        assertEquals(
            "https://192.168.7.20:47323/download/android/Hypernova.apk",
            UpgradeRules.fetchAddress("https://192.168.7.20:47323/"),
        )
    }

    @Test
    fun fetchAddressWithSeveralTrailingSlashes() {
        assertEquals(
            "https://192.168.7.20:47323/download/android/Hypernova.apk",
            UpgradeRules.fetchAddress("https://192.168.7.20:47323///"),
        )
        assertEquals("http://h/base/download/android/Hypernova.apk", UpgradeRules.fetchAddress("http://h/base//"))
    }

    @Test
    fun fetchAddressOfOddInputsNeverThrows() {
        assertEquals("/download/android/Hypernova.apk", UpgradeRules.fetchAddress(""))
        assertEquals("/download/android/Hypernova.apk", UpgradeRules.fetchAddress("////"))
    }

    // ---- pageForBrowser

    @Test
    fun pageForBrowserSpecExamples() {
        assertEquals("https://box.example.net/download/android", UpgradeRules.pageForBrowser("https://box.example.net"))
        assertEquals(
            "https://box.example.net:9443/download/android",
            UpgradeRules.pageForBrowser("https://box.example.net:9443/"),
        )
        assertEquals(
            "https://box.example.net/download/android",
            UpgradeRules.pageForBrowser("  https://box.example.net//  "),
        )
        assertEquals("HTTPS://Box.Example.net/download/android", UpgradeRules.pageForBrowser("HTTPS://Box.Example.net"))
        assertNull(UpgradeRules.pageForBrowser("https://172.16.4.9:47323"))
        assertNull(UpgradeRules.pageForBrowser("https://[fd00:ab::3]:47323"))
        assertNull(UpgradeRules.pageForBrowser("http://box.example.net"))
        assertNull(UpgradeRules.pageForBrowser("box.example.net"))
        assertNull(UpgradeRules.pageForBrowser(""))
        assertNull(UpgradeRules.pageForBrowser("   "))
    }

    @Test
    fun pageForBrowserMoreCases() {
        assertNull(UpgradeRules.pageForBrowser("ftp://box.example.net"))
        assertNull(UpgradeRules.pageForBrowser("https://10.0.0.1"))
        assertNull(UpgradeRules.pageForBrowser("https://[::1]/"))
        assertNull(UpgradeRules.pageForBrowser("https://"))
        assertNull(UpgradeRules.pageForBrowser("not a url at all"))
        assertNull(UpgradeRules.pageForBrowser("https://bad host/"))
        assertEquals("https://node4/download/android", UpgradeRules.pageForBrowser("https://node4"))
        assertEquals("https://box.example.net/sub/download/android", UpgradeRules.pageForBrowser("https://box.example.net/sub/"))
        assertEquals("hTTps://Box/download/android", UpgradeRules.pageForBrowser("\thTTps://Box///\n"))
    }

    // ---- isIp

    @Test
    fun isIpSpecExamples() {
        assertTrue(UpgradeRules.isIp("8"))
        assertTrue(UpgradeRules.isIp("3.4"))
        assertTrue(UpgradeRules.isIp("1.2.3.4.5"))
        assertTrue(UpgradeRules.isIp("172.16.4.9"))
        assertTrue(UpgradeRules.isIp("fd00:ab::3"))
        assertFalse(UpgradeRules.isIp(""))
        assertFalse(UpgradeRules.isIp("box.example.net"))
        assertFalse(UpgradeRules.isIp("node4"))
        assertFalse(UpgradeRules.isIp("4node"))
        assertFalse(UpgradeRules.isIp("١٢٣")) // Arabic-Indic digits
        assertFalse(UpgradeRules.isIp("１.２")) // full-width digits
    }

    @Test
    fun isIpMoreCases() {
        assertTrue(UpgradeRules.isIp("::"))
        assertTrue(UpgradeRules.isIp(":"))
        assertTrue(UpgradeRules.isIp("name:with:colons"))
        assertTrue(UpgradeRules.isIp("."))
        assertTrue(UpgradeRules.isIp("999.999.999.999"))
        assertFalse(UpgradeRules.isIp(" 1.2.3.4"))
        assertFalse(UpgradeRules.isIp("1.2.3.4a"))
        assertFalse(UpgradeRules.isIp("-1"))
    }

    // ---- vet

    @Test
    fun vetRows() {
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet(null, 5L, "app", 3L))
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet("app", null, "app", 3L))
        assertEquals(PackageCheck.ForeignApp, UpgradeRules.vet("other", 5L, "app", 3L))
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet("app", 3L, "app", 3L))
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet("app", 2L, "app", 3L))
        assertEquals(PackageCheck.Fine, UpgradeRules.vet("app", 4L, "app", 3L))
    }

    @Test
    fun vetFirstRowWins() {
        // unreadable beats foreign and old
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet(null, null, "app", 3L))
        assertEquals(PackageCheck.Garbled, UpgradeRules.vet("other", null, "app", 3L))
        // foreign beats old
        assertEquals(PackageCheck.ForeignApp, UpgradeRules.vet("other", 1L, "app", 3L))
        // package names compare exactly
        assertEquals(PackageCheck.ForeignApp, UpgradeRules.vet("App", 9L, "app", 3L))
    }

    @Test
    fun vetExtremes() {
        assertEquals(PackageCheck.Fine, UpgradeRules.vet("app", max, "app", max - 1))
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet("app", max, "app", max))
        assertEquals(PackageCheck.NotLater, UpgradeRules.vet("app", min, "app", min))
        assertEquals(PackageCheck.Fine, UpgradeRules.vet("", 1L, "", 0L))
    }

    // ---- setupTrouble

    @Test
    fun setupTroubleSpecExamples() {
        assertEquals(UpgradeTrouble.ForeignKey, UpgradeRules.setupTrouble(6, "Signatures differ from the installed app"))
        assertEquals(UpgradeTrouble.ForeignKey, UpgradeRules.setupTrouble(3, "install_failed_update_incompatible"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(5, "a provider is already held"))
        assertEquals(UpgradeTrouble.NoRoom, UpgradeRules.setupTrouble(6, null))
        assertEquals(UpgradeTrouble.Corrupt, UpgradeRules.setupTrouble(4, "unreadable"))
        assertEquals(UpgradeTrouble.Forbidden, UpgradeRules.setupTrouble(2, null))
        assertEquals(UpgradeTrouble.NotLater, UpgradeRules.setupTrouble(7, "Downgrade refused"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(7, "missing native code"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(1, null))
    }

    @Test
    fun keyMismatchWinsOverEveryStatusInAnyCase() {
        val messages = listOf(
            "UPDATE_INCOMPATIBLE", "update_incompatible", "Update_InCompatible",
            "SIGNATURE", "signature", "SiGnAtUrE", "INSTALL_FAILED_UPDATE_INCOMPATIBLE: DOWNGRADE",
        )
        val statuses = listOf(
            Int.MIN_VALUE, -1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 100, Int.MAX_VALUE,
        )
        for (m in messages) for (s in statuses) {
            assertEquals("$s / $m", UpgradeTrouble.ForeignKey, UpgradeRules.setupTrouble(s, m))
        }
    }

    @Test
    fun setupTroubleOtherCases() {
        assertEquals(UpgradeTrouble.NotLater, UpgradeRules.setupTrouble(7, "INSTALL_FAILED_VERSION_DOWNGRADE"))
        assertEquals(UpgradeTrouble.NotLater, UpgradeRules.setupTrouble(7, "downgrade"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(7, null))
        // downgrade only matters under INSTALL_UNFIT
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(5, "downgrade"))
        assertEquals(UpgradeTrouble.NoRoom, UpgradeRules.setupTrouble(6, "downgrade"))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(3, null))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(0, ""))
        assertEquals(UpgradeTrouble.SetupBroke, UpgradeRules.setupTrouble(-1, "sign at ure"))
        assertEquals(UpgradeTrouble.Corrupt, UpgradeRules.setupTrouble(4, "signatur"))
    }

    // ---- httpTrouble

    @Test
    fun httpTroubleCodes() {
        for (c in listOf(200, 201, 204, 206, 250, 299)) assertNull("$c", UpgradeRules.httpTrouble(c))
        assertEquals(UpgradeTrouble.Absent, UpgradeRules.httpTrouble(404))
        for (c in listOf(199, 300, 301, 304, 401, 403, 405, 500, 503, 0, -1, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals("$c", UpgradeTrouble.Offline, UpgradeRules.httpTrouble(c))
        }
    }

    // ---- worthRedraw

    @Test
    fun worthRedrawSpecRows() {
        assertFalse(UpgradeRules.worthRedraw(0, 199, 20_000))
        assertTrue(UpgradeRules.worthRedraw(0, 200, 20_000))
        assertFalse(UpgradeRules.worthRedraw(200, 399, 20_000))
        assertTrue(UpgradeRules.worthRedraw(399, 400, 20_000))
        assertFalse(UpgradeRules.worthRedraw(600, 300, 20_000))
        assertTrue(UpgradeRules.worthRedraw(19_999, 20_000, 20_000))
        assertTrue(UpgradeRules.worthRedraw(5, 30_000, 20_000))
        assertTrue(UpgradeRules.worthRedraw(0, 1, 100))
        assertFalse(UpgradeRules.worthRedraw(0, 1, 101))
        assertFalse(UpgradeRules.worthRedraw(50, 262_193, -1))
        assertTrue(UpgradeRules.worthRedraw(50, 262_194, -1))
        assertTrue(UpgradeRules.worthRedraw(0, 262_144, 0))
        assertFalse(UpgradeRules.worthRedraw(max, max, -1))
    }

    @Test
    fun worthRedrawUnknownSize() {
        assertFalse(UpgradeRules.worthRedraw(0, 262_143, 0))
        assertFalse(UpgradeRules.worthRedraw(1_000_000, 0, -1))
        assertTrue(UpgradeRules.worthRedraw(-262_144, 0, min))
    }

    @Test
    fun worthRedrawNearLongMax() {
        // total at the top
        assertTrue(UpgradeRules.worthRedraw(0, max - 1, max))
        assertFalse(UpgradeRules.worthRedraw(max - 2, max - 1, max))
        assertTrue(UpgradeRules.worthRedraw(max / 2, max / 2 + 1, max)) // 49% -> 50%
        assertFalse(UpgradeRules.worthRedraw(max / 2 - 1, max / 2, max))
        assertTrue(UpgradeRules.worthRedraw(max - 1, max, max))
        assertFalse(UpgradeRules.worthRedraw(max, 5, max))
        assertTrue(UpgradeRules.worthRedraw(min, 0, max))
        // read at the top
        assertTrue(UpgradeRules.worthRedraw(0, max, 1))
        assertTrue(UpgradeRules.worthRedraw(max, max, 7))
        assertTrue(UpgradeRules.worthRedraw(min, max, -1))
        assertTrue(UpgradeRules.worthRedraw(max - 262_144, max, -1))
        assertFalse(UpgradeRules.worthRedraw(max - 262_143, max, -1))
        // lastShown at the top
        assertFalse(UpgradeRules.worthRedraw(max, 0, 100))
        assertFalse(UpgradeRules.worthRedraw(max, max - 1, 0))
        assertFalse(UpgradeRules.worthRedraw(max, min, 0))
        // the bottom too
        assertFalse(UpgradeRules.worthRedraw(min, min, -1))
        assertTrue(UpgradeRules.worthRedraw(min, min + 262_144, 0))
        assertFalse(UpgradeRules.worthRedraw(min, min + 262_143, 0))
        assertFalse(UpgradeRules.worthRedraw(0, min, -5))
    }

    @Test
    fun worthRedrawMatchesExactArithmeticOnEdgeValues() {
        val edges = listOf(
            min, min + 1, min + 262_144, -262_145, -262_144, -101, -100, -1, 0, 1, 99, 100, 101, 199, 200,
            262_143, 262_144, 20_000, max / 100 - 1, max / 100, max / 100 + 1, max / 2, max / 2 + 1,
            max - 262_144, max - 100, max - 2, max - 1, max,
        )
        for (t in edges) for (r in edges) for (l in edges) {
            assertEquals("last=$l read=$r total=$t", reference(l, r, t), UpgradeRules.worthRedraw(l, r, t))
        }
    }

    @Test
    fun wholeFetchMovesTheBarOncePerPercent() {
        for (total in listOf(20_001L, 12_345L, 999L, 150L)) {
            var lastShown = 0L
            val shownPercents = mutableListOf<Long>()
            var read = 0L
            while (read < total) {
                read = minOf(total, read + 1)
                if (UpgradeRules.worthRedraw(lastShown, read, total)) {
                    lastShown = read
                    shownPercents += read * 100 / total
                }
            }
            assertEquals("total=$total", (1L..100L).toList(), shownPercents)
        }
    }

    @Test
    fun wholeFetchInChunksNeverRedrawsTheSamePercentTwice() {
        val total = 1_234_567L
        var lastShown = 0L
        var read = 0L
        val shown = mutableListOf<Long>()
        while (read < total) {
            read = minOf(total, read + 4_096)
            if (UpgradeRules.worthRedraw(lastShown, read, total)) {
                lastShown = read
                shown += read * 100 / total
            }
        }
        assertEquals((1L..100L).toList(), shown)
    }

    private fun reference(lastShown: Long, read: Long, total: Long): Boolean {
        val l = BigInteger.valueOf(lastShown)
        val r = BigInteger.valueOf(read)
        val t = BigInteger.valueOf(total)
        if (total <= 0) return r.subtract(l) >= BigInteger.valueOf(262_144)
        if (read >= total) return true
        val hundred = BigInteger.valueOf(100)
        fun pct(x: BigInteger): BigInteger {
            val qr = x.multiply(hundred).divideAndRemainder(t)
            return if (qr[1].signum() < 0) qr[0].subtract(BigInteger.ONE) else qr[0]
        }
        return pct(r) > pct(l)
    }
}

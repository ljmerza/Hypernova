package com.prudnikweb.hypernova.data

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ses(id: String, project: String, at: Long = 0L) = Chat(
    tag = "#000000", ref = id, name = "n", workspace = project, condition = ChatState.Resting,
    llm = "m", permissionLevel = "default", busyWith = "", touchedTime = at,
)

private fun inProjects(vararg p: String) = p.mapIndexed { i, name -> ses("s$i", name) }

class HistoryFindProjectsTest {
    @Test fun noSessions() {
        assertTrue(PastSearch.workspaces(emptyList()).isEmpty())
    }

    @Test fun oneProjectGivesNone() {
        assertTrue(PastSearch.workspaces(inProjects("core", "core", "core")).isEmpty())
    }

    @Test fun twoProjects() {
        assertEquals(listOf("web", "core"), PastSearch.workspaces(inProjects("core", "web", "web")))
    }

    @Test fun tiesBrokenByName() {
        // b: 3; a: 2; Z: 2; c: 1. Plain text order puts "Z" before "a".
        assertEquals(listOf("b", "Z", "a", "c"), PastSearch.workspaces(inProjects("c", "b", "a", "b", "Z", "Z", "a", "b")))
        assertEquals(listOf("alpha", "beta", "gamma"), PastSearch.workspaces(inProjects("gamma", "beta", "alpha")))
    }

    @Test fun max() {
        val ps = inProjects("a", "b", "c", "d", "e", "f", "g", "h", "i", "j")
        assertEquals(8, PastSearch.workspaces(ps).size)
        assertEquals(listOf("a", "b", "c", "d", "e", "f", "g", "h"), PastSearch.workspaces(ps))
        assertEquals(listOf("a", "b", "c"), PastSearch.workspaces(ps, max = 3))
        assertTrue(PastSearch.workspaces(ps, max = 0).isEmpty())
        assertTrue(PastSearch.workspaces(ps, max = -1).isEmpty())
        assertEquals(10, PastSearch.workspaces(ps, max = 50).size)
    }

    @Test fun maxCutsAfterSorting() {
        val ps = inProjects("x", "y", "y", "z", "z", "z")
        assertEquals(listOf("z", "y"), PastSearch.workspaces(ps, max = 2))
    }
}

class HistoryFindDaysTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val tokyo = ZoneId.of("Asia/Tokyo")

    private fun ms(z: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, z).toInstant().toEpochMilli()

    @Test fun acrossMidnightInParis() {
        assertEquals(LocalDate.of(2026, 6, 4), PastSearch.dateOf(ms(paris, 2026, 6, 4, 23, 59), paris))
        assertEquals(LocalDate.of(2026, 6, 5), PastSearch.dateOf(ms(paris, 2026, 6, 5, 0, 0), paris))
    }

    @Test fun acrossMidnightInTokyo() {
        assertEquals(LocalDate.of(2026, 12, 31), PastSearch.dateOf(ms(tokyo, 2026, 12, 31, 23, 59), tokyo))
        assertEquals(LocalDate.of(2027, 1, 1), PastSearch.dateOf(ms(tokyo, 2027, 1, 1, 0, 1), tokyo))
    }

    @Test fun sameMomentTwoZones() {
        // 2026-06-04 21:30 UTC: 5 June 06:30 in Tokyo, 4 June 23:30 in Paris, 17:30 in New York.
        val t = ms(ZoneId.of("UTC"), 2026, 6, 4, 21, 30)
        assertEquals(LocalDate.of(2026, 6, 5), PastSearch.dateOf(t, tokyo))
        assertEquals(LocalDate.of(2026, 6, 4), PastSearch.dateOf(t, paris))
        assertEquals(LocalDate.of(2026, 6, 4), PastSearch.dateOf(t, ZoneId.of("America/New_York")))
    }

    @Test fun epochZero() {
        assertEquals(LocalDate.of(1970, 1, 1), PastSearch.dateOf(0L, ZoneId.of("UTC")))
        assertEquals(LocalDate.of(1969, 12, 31), PastSearch.dateOf(0L, ZoneId.of("America/New_York")))
    }

    private val now = LocalDate.of(2026, 6, 7) // a Sunday

    private fun label(d: LocalDate, locale: Locale = Locale.UK) = PastSearch.dayCaption(d, now, "Today", "Yesterday", locale)

    @Test fun today() {
        assertEquals("Today", label(now))
    }

    @Test fun yesterday() {
        assertEquals("Yesterday", label(LocalDate.of(2026, 6, 6)))
    }

    @Test fun yesterdayAcrossTheYear() {
        assertEquals("Yesterday", PastSearch.dayCaption(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 1), "Today", "Yesterday", Locale.UK))
    }

    @Test fun twoDaysAgo() {
        assertEquals("Fri 5 Jun", label(LocalDate.of(2026, 6, 5)))
    }

    @Test fun sameYear() {
        assertEquals("Thu 15 Jan", label(LocalDate.of(2026, 1, 15)))
    }

    @Test fun anotherYear() {
        assertEquals("Mon 29 Dec 2025", label(LocalDate.of(2025, 12, 29)))
        assertEquals("Mon 7 Jun 2027", label(LocalDate.of(2027, 6, 7)))
    }

    @Test fun tomorrowIsADate() {
        assertEquals("Mon 8 Jun", label(LocalDate.of(2026, 6, 8)))
    }

    @Test fun usesTheGivenWords() {
        assertEquals("Aujourd’hui", PastSearch.dayCaption(now, now, "Aujourd’hui", "Hier", Locale.FRANCE))
        assertEquals("Hier", PastSearch.dayCaption(LocalDate.of(2026, 6, 6), now, "Aujourd’hui", "Hier", Locale.FRANCE))
    }

    @Test fun twoLocales() {
        val d = LocalDate.of(2025, 3, 3) // a Monday
        assertEquals("Mon 3 Mar 2025", label(d, Locale.US))
        val de = label(d, Locale.GERMANY)
        // Built from the locale's own short names, whatever their exact form in this JDK.
        val wd = java.time.format.DateTimeFormatter.ofPattern("EEE", Locale.GERMANY).format(d)
        val mo = java.time.format.DateTimeFormatter.ofPattern("MMM", Locale.GERMANY).format(d)
        assertEquals("$wd 3 $mo 2025", de)
        assertTrue(de != label(d, Locale.US))
    }
}

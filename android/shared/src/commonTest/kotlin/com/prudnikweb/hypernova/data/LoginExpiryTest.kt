package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the Claude sign-in ends (docs/DECISIONS.md, "When the Claude sign-in ends"): the wire field and the rules. */
class LoginExpiryTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val now = 1_800_000_000_000L

    private fun ok(at: Long?) = Identity(loginExpiresAt = at)
    /** An account whose earliest end ([LoginExpiry.earliest]) is [at]: Claude Code reports 3 days later. */
    private fun early(at: Long) = Identity(loginExpiresAt = at + LoginExpiry.EARLY_MS)

    @Test fun theWireFieldIsReadAndNullWhenAbsentOrNull() {
        val at = 1_802_000_000_000L
        assertEquals(at, Decode.identity(JSONObject("""{"condition":"fine","accessLapseTime":$at}""")).loginExpiresAt)
        // An older server sends none; a server that knows none sends null.
        assertNull(Decode.identity(JSONObject("""{"condition":"fine"}""")).loginExpiresAt)
        assertNull(Decode.identity(JSONObject("""{"condition":"fine","accessLapseTime":null}""")).loginExpiresAt)
        assertNull(Decode.identity(JSONObject("""{"condition":"fine","accessLapseTime":0}""")).loginExpiresAt)
        assertNull(Decode.identity(JSONObject("""{"condition":"fine","accessLapseTime":"soon"}""")).loginExpiresAt)
    }

    @Test fun theWordsCountHoursInTheLast48HoursADateBeforeAndPastAfter() {
        assertEquals(LoginExpiry.Ends.Date(now + 3 * day), LoginExpiry.ends(now + 3 * day, now))
        assertEquals(LoginExpiry.Ends.Date(now + 48 * hour + 1), LoginExpiry.ends(now + 48 * hour + 1, now))
        assertEquals(LoginExpiry.Ends.Hours(48), LoginExpiry.ends(now + 48 * hour, now))
        assertEquals(LoginExpiry.Ends.Hours(5), LoginExpiry.ends(now + 5 * hour, now))
        // Part of an hour counts as one more, never "in 0 hours".
        assertEquals(LoginExpiry.Ends.Hours(5), LoginExpiry.ends(now + 4 * hour + 1, now))
        assertEquals(LoginExpiry.Ends.Hours(1), LoginExpiry.ends(now + 60_000, now))
        assertEquals(LoginExpiry.Ends.Past(now), LoginExpiry.ends(now, now))
        assertEquals(LoginExpiry.Ends.Past(now - day), LoginExpiry.ends(now - day, now))
        // Settings says nothing when the end isn't known.
        assertNull(LoginExpiry.line(ok(null), now))
        assertEquals(LoginExpiry.Ends.Date(now + 20 * day), LoginExpiry.line(early(now + 20 * day), now))
    }

    /** Owner, 2026-11-12, "1": Claude Code says the sign-in "ends between <date - 3d> and <date>"; the phone shows the earliest. */
    @Test fun theLineAndTheNoticeCountFromThreeDaysBeforeTheReportedEnd() {
        assertEquals(now + 17 * day, LoginExpiry.earliest(ok(now + 20 * day)))
        assertNull(LoginExpiry.earliest(ok(null)))
        assertEquals(LoginExpiry.Ends.Date(now + 17 * day), LoginExpiry.line(ok(now + 20 * day), now))
        // Reported 12 days off: 9 days by the earliest, so Home already warns; reported 4 days off: amber.
        assertEquals(LoginExpiry.Tone.Calm, LoginExpiry.notice(ok(now + 12 * day), now))
        assertEquals(LoginExpiry.Tone.Amber, LoginExpiry.notice(ok(now + 4 * day), now))
        // Reported 2 days off: the earliest has passed, so the account's own card speaks instead.
        assertNull(LoginExpiry.notice(ok(now + 2 * day), now))
        assertEquals(LoginExpiry.Ends.Past(now - day), LoginExpiry.line(ok(now + 2 * day), now))
    }

    @Test fun homesNoticeOnlyWithin10DaysAmberInTheLast2() {
        assertNull(LoginExpiry.notice(ok(null), now))
        assertNull(LoginExpiry.notice(early(now + 10 * day + 1), now))
        assertEquals(LoginExpiry.Tone.Calm, LoginExpiry.notice(early(now + 10 * day), now))
        assertEquals(LoginExpiry.Tone.Calm, LoginExpiry.notice(early(now + 2 * day + 1), now))
        assertEquals(LoginExpiry.Tone.Amber, LoginExpiry.notice(early(now + 2 * day), now))
        assertEquals(LoginExpiry.Tone.Amber, LoginExpiry.notice(early(now + hour), now))
        // Past the end, and signed out, no plan or on hold: the account's own card, not this.
        assertNull(LoginExpiry.notice(early(now), now))
        assertNull(LoginExpiry.notice(early(now - hour), now))
        for (s in listOf(Identity.SIGNED_OUT, Identity.PLAN_ABSENT, Identity.PAUSED_NOW)) {
            assertNull(s, LoginExpiry.notice(Identity(condition = s, loginExpiresAt = now + day), now))
        }
        // At a limit the sign-in still ends: both say so.
        assertEquals(LoginExpiry.Tone.Amber, LoginExpiry.notice(Identity(condition = Identity.CAPPED, loginExpiresAt = now + day + LoginExpiry.EARLY_MS), now))
    }

    @Test fun aDismissalLastsUntilTheNextDayAnotherDateOrTheAmberDays() {
        val at = now + 5 * day
        val gone = Callout.wave(emptyMap(), "login-expiry:a", LoginExpiry.attention(at, LoginExpiry.Tone.Calm, 100), now)
        val later = now + Callout.REVERT_MS + 1
        assertEquals(Callout.Display.Blank, Callout.display(gone, "login-expiry:a", LoginExpiry.attention(at, LoginExpiry.Tone.Calm, 100), later))
        assertEquals(Callout.Display.Panel, Callout.display(gone, "login-expiry:a", LoginExpiry.attention(at, LoginExpiry.Tone.Calm, 101), later))
        assertEquals(Callout.Display.Panel, Callout.display(gone, "login-expiry:a", LoginExpiry.attention(at + day, LoginExpiry.Tone.Calm, 100), later))
        assertEquals(Callout.Display.Panel, Callout.display(gone, "login-expiry:a", LoginExpiry.attention(at, LoginExpiry.Tone.Amber, 100), later))
        // Another server's notice isn't the one swiped.
        assertEquals(Callout.Display.Panel, Callout.display(gone, "login-expiry:b", LoginExpiry.attention(at, LoginExpiry.Tone.Calm, 100), later))
        assertNotEquals(LoginExpiry.attention(at, LoginExpiry.Tone.Calm, 100), LoginExpiry.attention(at, LoginExpiry.Tone.Calm, 101))
    }
}

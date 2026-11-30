package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Change 7: how many pull requests wait for review ([Chat.reviewPrs]) is carried through as it is, and nothing else reads it. */
class StateReviewPrsTest {
    /** [s] alone in a snapshot, on a fresh harness: its Chat. */
    private fun one(s: JSONObject, h: StateHarness = StateHarness()): Chat {
        h.snap(snapshot(listOf(s)))
        return h.state.session(s.getString("ref"))!!
    }

    /** The count as the host's reader reads it from [s]: what the app's session must carry. */
    private fun count(s: JSONObject): Int = Decode.chat(s).reviewPrs

    @Test fun aRestingSessionCarriesItsCount() {
        val sent = session("s", "resting", "latestWords" to "Opened 2 PRs", "reviewPrCount" to 2)
        val with = one(sent)
        val withoutSent = session("s", "resting", "latestWords" to "Opened 2 PRs")
        val without = one(withoutSent)
        assertNotEquals(0, count(sent))
        assertEquals(count(sent), with.reviewPrs)
        assertEquals(count(withoutSent), without.reviewPrs)
        assertEquals(0, without.reviewPrs)
        // The two differ only in the count.
        assertNotEquals(without, with)
        assertEquals(without, with.copy(reviewPrs = count(withoutSent)))
    }

    @Test fun aLiveChangeOfOnlyTheCountIsFollowed() {
        val h = StateHarness()
        val other = session("o", "busy", "recentTime" to StateKit.BASE - 5000)
        val base = session("s", "resting", "latestWords" to "done", "reviewPrCount" to 2)
        h.snap(snapshot(listOf(base, other)))
        val first = h.state.session("s")!!
        assertEquals(count(base), first.reviewPrs)
        val order = h.state.sessions.map { it.ref }
        val noticesBefore = h.events.notices.size
        val bannersBefore = h.banners().size

        val fiveSent = session("s", "resting", "latestWords" to "done", "reviewPrCount" to 5)
        h.msg("""{"topic":"chat.changed","chat":$fiveSent}""")
        val five = h.state.session("s")!!
        assertNotEquals(count(base), count(fiveSent))
        assertEquals(count(fiveSent), five.reviewPrs)
        assertEquals(first.copy(reviewPrs = count(fiveSent)), five)

        val goneSent = session("s", "resting", "latestWords" to "done")
        h.msg("""{"topic":"chat.changed","chat":$goneSent}""")
        val gone = h.state.session("s")!!
        assertEquals(count(goneSent), gone.reviewPrs)
        assertEquals(0, gone.reviewPrs)
        assertEquals(first.copy(reviewPrs = count(goneSent)), gone)

        // The order, the other session and what the owner is told are untouched.
        h.advance(5_000)
        assertEquals(order, h.state.sessions.map { it.ref })
        assertEquals(noticesBefore, h.events.notices.size)
        assertEquals(bannersBefore, h.banners().size)
        assertTrue(h.events.updated.all { (old, new) -> old.copy(reviewPrs = 0) == new.copy(reviewPrs = 0) })
    }

    @Test fun aRepeatedCountKeepsTheSameList() {
        val h = StateHarness()
        val s = session("s", "resting", "reviewPrCount" to 3)
        h.snap(snapshot(listOf(s)))
        val list = h.state.sessions
        h.msg("""{"topic":"chat.changed","chat":$s}""")
        assertSame(list, h.state.sessions)
    }

    @Test fun busyYourTurnAndEndedSessionsCarryTheirCountAsItIs() {
        for ((condition, extra) in listOf(
            "busy" to ("busyWith" to "Bash: npm test"),
            "your_turn" to ("inquiryWords" to "Which?"),
            "over" to ("latestWords" to "bye"),
        )) {
            val sent = session("s", condition, extra, "reviewPrCount" to 4)
            val got = one(sent)
            assertNotEquals(condition, 0, count(sent))
            assertEquals(condition, count(sent), got.reviewPrs)
            assertEquals(condition, one(session("s", condition, extra)), got.copy(reviewPrs = 0))
        }
    }
}

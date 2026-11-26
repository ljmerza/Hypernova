package com.prudnikweb.hypernova.data.later

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

fun newItem(
    whenToSend: SendWhen = SendWhen.At(nov(3, 21)),
    status: LaterStatus = LaterStatus.Waiting,
    why: LaterWhy? = null,
    title: String? = null,
    folder: String = "/home/me/code/dashboard",
    nextAt: Long? = null,
    lastSessionId: String? = null,
    id: String = "n1",
    createdAt: Long = 1L,
    lastSentAt: Long? = null,
) = WaitingItem(
    id = id, sessionId = null, text = "Look over the open issues", whenToSend = whenToSend,
    status = status, why = why, createdAt = createdAt, updatedAt = 2L, nextAt = nextAt, lastSentAt = lastSentAt,
    newSession = NewSession(folder, LaterAgent.Claude, null, title), lastSessionId = lastSessionId,
)

class Change1ParseTest {
    @Test
    fun parsesANewSessionItem() {
        val json = """[{"ref":"n","chatRef":null,"content":"Go","schedule":{"category":"weekly","weekPattern":[1,2,3,4,5],"clock":"09:00"},
            "progress":"queued_up","because":null,"madeTime":1,"revisedTime":2,"dueTime":3,"deliveredTime":null,"timesSent":2,
            "failuresInARow":0,"lastChatRef":"s7",
            "startChat":{"directory":"/w/dashboard","engine":"codex","askMode":"plan","heading":"Morning sweep"}}]"""
        val it = parseWaitingItems(json).single()
        assertNull(it.sessionId)
        assertEquals(NewSession("/w/dashboard", LaterAgent.Codex, "plan", "Morning sweep"), it.newSession)
        assertEquals("s7", it.lastSessionId)
        assertTrue(it.isNewSession)
    }

    @Test
    fun missingNewFieldsAreNull() {
        val json = """[{"ref":"a","chatRef":"s","content":"t","schedule":{"category":"resting"},"progress":"queued_up"},
            {"ref":"b","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":{"directory":"/x","engine":"claude"}}]"""
        val (a, b) = parseWaitingItems(json)
        assertNull(a.newSession); assertNull(a.lastSessionId)
        assertNull(b.sessionId)
        assertEquals(NewSession("/x", LaterAgent.Claude, null, null), b.newSession)
    }

    @Test
    fun parsesFolderGoneAndLimited() {
        val json = """[{"ref":"a","content":"t","schedule":{"category":"resting"},"progress":"broke","because":"folder_gone","startChat":{"directory":"/x","engine":"claude"}},
            {"ref":"b","content":"t","schedule":{"category":"cap_hit"},"progress":"stalled","because":"capped","startChat":{"directory":"/x","engine":"claude"}}]"""
        assertEquals(listOf(LaterWhy.FolderGone, LaterWhy.Limited), parseWaitingItems(json).map { it.why })
    }

    @Test
    fun skipsItemsWithNowhereToGoOrABadNewSession() {
        val json = """[
            {"ref":"a","chatRef":null,"content":"t","schedule":{"category":"resting"},"progress":"queued_up"},
            {"ref":"b","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":{"directory":"/x","engine":"gpt"}},
            {"ref":"c","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":{"engine":"claude"}},
            {"ref":"d","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":"oops"},
            {"ref":"e","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":{"directory":"/x","engine":"claude","heading":5}},
            {"ref":"ok","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":{"directory":"/x","engine":"claude"}}]"""
        assertEquals(listOf("ok"), parseWaitingItems(json).map { it.id })
    }

    @Test
    fun folderName() {
        assertEquals("dashboard", NewSession("/home/me/dashboard", LaterAgent.Claude).folderName)
        assertEquals("dashboard", NewSession("/home/me/dashboard/", LaterAgent.Claude).folderName)
        assertEquals("proj", NewSession("C:\\code\\proj", LaterAgent.Claude).folderName)
        assertEquals("/", NewSession("/", LaterAgent.Claude).folderName)
    }
}

class Change1WordsTest {
    @Test
    fun folderGoneIsDanger() {
        val i = newItem(status = LaterStatus.Failed, why = LaterWhy.FolderGone)
        assertEquals("That folder is gone", whenLine(i, MON_10AM, UTC))
        assertEquals(LaterTone.Danger, whenTone(i))
        assertEquals(LaterTone.Danger, whenTone(i.copy(status = LaterStatus.Held)))
        assertFalse(canSendNow(i))
    }

    @Test
    fun limitedNewSession() {
        val i = newItem(status = LaterStatus.Held, why = LaterWhy.Limited)
        assertEquals("Waiting for your limit to reset", whenLine(i, MON_10AM, UTC))
        assertEquals(LaterTone.Warning, whenTone(i))
        assertTrue(canSendNow(i))
    }

    @Test
    fun newSessionWordsSayStart() {
        assertEquals("Missed its time. Start it or cancel it?", whenLine(newItem(status = LaterStatus.Held, why = LaterWhy.Missed), MON_10AM, UTC))
        assertEquals("Couldn't start it", whenLine(newItem(status = LaterStatus.Failed, why = LaterWhy.DeliveryFailed), MON_10AM, UTC))
        assertEquals("Started 2 minutes ago", whenLine(newItem(status = LaterStatus.Sent, lastSentAt = MON_10AM - 120_000), MON_10AM, UTC))
    }

    @Test
    fun placeAndWhen() {
        assertEquals("dashboard, weekdays at 9:00 AM", LaterWords.placeAndWhen("dashboard", "Weekdays at 9:00 AM"))
        assertEquals("dashboard, today at 9:00 PM", LaterWords.placeAndWhen("dashboard", "Today at 9:00 PM"))
        assertEquals("api, Mon and Thu at 9:00 AM", LaterWords.placeAndWhen("api", "Mon and Thu at 9:00 AM"))
        assertEquals("api, Tue 4 Nov at 9:00 AM", LaterWords.placeAndWhen("api", "Tue 4 Nov at 9:00 AM"))
    }

    @Test
    fun placeAndTitle() {
        assertEquals("dashboard", placeWords(newItem()) { "never" })
        assertEquals("Fixing login", placeWords(item()) { if (it == "s1") "Fixing login" else null })
        assertEquals("A session", placeWords(item()) { null })
        assertEquals("Morning sweep", rowTitle(newItem(title = "Morning sweep")))
        assertEquals("Look over the open issues", rowTitle(newItem()))
        assertEquals("Run the tests again", rowTitle(item()))
    }
}

class GroupScheduledTest {
    private fun w(id: String, wh: SendWhen, status: LaterStatus = LaterStatus.Waiting, nextAt: Long? = null, createdAt: Long = 0) =
        item(wh, status, nextAt = nextAt).copy(id = id, createdAt = createdAt)

    @Test
    fun groupsAndOrders() {
        val items = listOf(
            w("idle", SendWhen.WhenFinished),
            w("sent", SendWhen.At(nov(3, 9)), LaterStatus.Sent),
            w("held-new", SendWhen.WhenFinished, LaterStatus.Held, createdAt = 50),
            w("failed-old", SendWhen.At(nov(3, 9)), LaterStatus.Failed, createdAt = 10),
            w("rep-late", SendWhen.Repeat(EVERY_DAY, 9, 0), nextAt = nov(5, 9)),
            w("rep-soon", SendWhen.Repeat(WEEKDAYS, 9, 0), nextAt = nov(4, 9)),
            w("at-late", SendWhen.At(nov(6, 9))),
            w("limit-none", SendWhen.WhenLimitResets),
            w("limit-time", SendWhen.WhenLimitResets, nextAt = nov(3, 16)),
            w("at-soon", SendWhen.At(nov(3, 12))),
            w("ready", SendWhen.At(nov(9, 9)), LaterStatus.Ready),
        )
        val g = groupScheduled(items)
        assertEquals(listOf("failed-old", "held-new"), g.needsYou.map { it.id })
        assertEquals(listOf("rep-soon", "rep-late"), g.repeating.map { it.id })
        assertEquals(listOf("ready", "at-soon", "limit-time", "at-late", "idle", "limit-none"), g.once.map { it.id })
        assertFalse(g.isEmpty)
        assertTrue(groupScheduled(listOf(w("s", SendWhen.WhenFinished, LaterStatus.Sent))).isEmpty)
    }
}

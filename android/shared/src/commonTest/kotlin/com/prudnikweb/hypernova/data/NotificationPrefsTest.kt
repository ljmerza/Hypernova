package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which notifications this phone posts (data/NotificationPrefs.kt): the rule, the map of kinds, the confirm's test, what's kept. */
class NotificationPrefsTest {
    private class Mem : KeyValue {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String?) {
            if (value == null) m.remove(key) else m[key] = value
        }
    }

    private val every = Notice.Kind.entries

    @Test fun everythingIsOnByDefault() {
        val p = NotificationPrefs()
        for (k in every) assertTrue("$k", p.allows(k))
    }

    @Test fun eachKindIsInTheGroupTheOwnerChose() {
        val want = mapOf(
            Notice.Kind.Approval to NotifyGroup.Answers,
            Notice.Kind.Question to NotifyGroup.Answers,
            Notice.Kind.Plan to NotifyGroup.Answers,
            Notice.Kind.Finished to NotifyGroup.Finished,
            Notice.Kind.Waiting to NotifyGroup.Waiting,
            Notice.Kind.Error to NotifyGroup.Errors,
            Notice.Kind.Limit to NotifyGroup.Limits,
            Notice.Kind.Account to NotifyGroup.Limits,
            Notice.Kind.Power to NotifyGroup.Limits,
            Notice.Kind.Backpack to NotifyGroup.Limits,
            Notice.Kind.Later to NotifyGroup.Later,
            Notice.Kind.Update to NotifyGroup.Updates,
            Notice.Kind.ServerUpdateFailed to NotifyGroup.Updates,
        )
        assertEquals("every kind is mapped here", every.toSet(), want.keys)
        for ((k, g) in want) assertEquals("$k", g, NotifyGroup.of(k))
    }

    @Test fun aSwitchTurnedOffSilencesItsKindsAlone() {
        val p = NotificationPrefs().withDefault(NotifyGroup.Updates, on = false)
        assertFalse(p.allows(Notice.Kind.Update))
        assertFalse(p.allows(Notice.Kind.ServerUpdateFailed))
        assertTrue(p.allows(Notice.Kind.Finished))
        assertTrue("back on", p.withDefault(NotifyGroup.Updates, on = true).allows(Notice.Kind.Update))
    }

    @Test fun masterOffIsNothingAtAll() {
        val on = NotificationPrefs()
        val p = on.copy(master = false)
        for (k in every) assertFalse("$k", p.allows(k))
        assertTrue("and back", on.allows(Notice.Kind.Approval))
    }

    @Test fun whatTheConfirmAsksAbout() {
        val on = NotificationPrefs()
        assertFalse("nothing changed", on.silencesAnswers(on))
        // Each way a prompt goes silent.
        assertTrue("the switch", on.silencesAnswers(on.withDefault(NotifyGroup.Answers, on = false)))
        assertTrue("the master", on.silencesAnswers(on.copy(master = false)))
        // Other groups don't reach a prompt.
        assertFalse(on.silencesAnswers(on.withDefault(NotifyGroup.Finished, on = false)))
        // Already silent: not asked again.
        val off = on.withDefault(NotifyGroup.Answers, on = false)
        assertFalse(off.silencesAnswers(off.copy(master = false)))
        // Under a master that's off, it would stay silent once the master is back.
        val quiet = on.copy(master = false)
        assertTrue(quiet.silencesAnswers(quiet.withDefault(NotifyGroup.Answers, on = false)))
        assertFalse("the master coming back silences nothing", quiet.silencesAnswers(on))
    }

    @Test fun whatsChosenIsKept() {
        val kv = Mem()
        assertEquals(NotificationPrefs(), NotificationPrefs.load(kv))
        val p = NotificationPrefs(master = false)
            .withDefault(NotifyGroup.Finished, on = false)
            .withDefault(NotifyGroup.Limits, on = false)
        p.save(kv)
        assertEquals(p, NotificationPrefs.load(kv))
        NotificationPrefs().save(kv)
        assertTrue("the defaults keep nothing", kv.m.isEmpty())
    }

    @Test fun whatAnotherBuildKeptIsReadAsFarAsItMeansAnything() {
        val kv = Mem()
        kv.put("notifyOff", "finished,gone,")
        assertEquals(setOf(NotifyGroup.Finished), NotificationPrefs.load(kv).off)
    }

    @Test fun aSavedPerServerChoiceIsIgnoredAndCleared() {
        val kv = Mem()
        kv.put("notifyOff", "finished")
        kv.put("notifyServers", "z2:off\nabc:custom:errors\ngym:same:updates")
        val p = NotificationPrefs.load(kv)
        // Each kind is whatever the all-servers switches say, Off and Custom or not.
        for (k in every) assertEquals("$k", NotifyGroup.of(k) != NotifyGroup.Finished, p.allows(k))
        assertNull(kv.get("notifyServers"))
    }
}

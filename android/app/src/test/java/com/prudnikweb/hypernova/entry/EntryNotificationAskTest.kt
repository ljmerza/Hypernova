package com.prudnikweb.hypernova.entry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EntryNotificationAskTest {
    private fun ask(sdk: Int, granted: Boolean = false, asked: Boolean = false, rationale: Boolean = false) =
        NotificationAsking.decide(sdk, granted = { granted }, askedBefore = asked, rationale = { rationale })

    @Test
    fun belowApi33NothingAndNothingIsChecked() {
        var checked = false
        val r = NotificationAsking.decide(32, granted = { checked = true; false }, askedBefore = false, rationale = { checked = true; true })
        assertEquals(NotificationAsk.Nothing, r)
        assertFalse(checked)
        assertEquals(NotificationAsk.Nothing, ask(29, asked = true))
    }

    @Test
    fun alreadyGrantedNothing() {
        assertEquals(NotificationAsk.Nothing, ask(33, granted = true))
        assertEquals(NotificationAsk.Nothing, ask(35, granted = true, asked = true, rationale = true))
    }

    @Test
    fun notAskedBeforeAsks() {
        assertEquals(NotificationAsk.Ask, ask(33, asked = false))
        assertEquals(NotificationAsk.Ask, ask(34, asked = false, rationale = false))
    }

    @Test
    fun aRationaleAsksAgain() {
        assertEquals(NotificationAsk.Ask, ask(33, asked = true, rationale = true))
    }

    @Test
    fun askedAndRefusedOpensTheSettingsPage() {
        assertEquals(NotificationAsk.OpenSettings, ask(33, asked = true, rationale = false))
        assertEquals(NotificationAsk.OpenSettings, ask(36, asked = true, rationale = false))
    }
}

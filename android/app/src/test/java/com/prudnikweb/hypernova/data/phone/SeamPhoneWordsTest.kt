package com.prudnikweb.hypernova.data.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class SeamDeviceWordsTest {
    @Test fun setNameWins() = assertEquals("Lu's phone", DeviceWords.name("Lu's phone", "nothing", "A059"))
    @Test fun blankNameFallsBackToMaker() = assertEquals("Nothing A059", DeviceWords.name("  ", "nothing", "A059"))
    @Test fun missingNameFallsBackToMaker() = assertEquals("Nothing A059", DeviceWords.name(null, "nothing", "A059"))
    @Test fun capitalisedMakerUntouched() = assertEquals("Google Pixel 9", DeviceWords.name(null, "Google", "Pixel 9"))
    @Test fun emptyMaker() = assertEquals("A059", DeviceWords.name(null, "", "A059"))
    @Test fun model() = assertEquals("nothing A059", DeviceWords.model("nothing", "A059"))
    @Test fun modelEmptyMaker() = assertEquals("A059", DeviceWords.model("", "A059"))
    @Test fun os() = assertEquals("Android 15 (SDK 35)", DeviceWords.os("15", 35))
    @Test fun buildWords() {
        assertEquals("debug build", DeviceWords.build("debug"))
        assertEquals("release build", DeviceWords.build("release"))
    }
}

class SeamTimePatternTest {
    @Test fun twentyFourHour() = assertEquals("Hm", TimeSkeleton.of(true, false))
    @Test fun twelveHour() = assertEquals("hm", TimeSkeleton.of(false, false))
    @Test fun withDayFirst() {
        assertEquals("EEEHm", TimeSkeleton.of(true, true))
        assertEquals("EEEhm", TimeSkeleton.of(false, true))
    }
    @Test fun noContextThrows() {
        assertThrows(IllegalStateException::class.java) { TimeSkeleton.of(null, false) }
    }
}

class SeamAlarmTest {
    @Test fun triggerIsWaitFromNow() = assertEquals(1500L, AlarmRules.at(1000L, 500L))
    @Test fun negativeWaitIsNow() = assertEquals(1000L, AlarmRules.at(1000L, -5L))
    @Test fun tagDoesNotNameNebrio() {
        assertTrue(AlarmRules.TAG.isNotBlank())
        assertFalse(AlarmRules.TAG.contains("nebrio", ignoreCase = true))
    }
    @Test fun latestFireIsCalled() {
        val alarm = LatestFire()
        val heard = mutableListOf<String>()
        alarm.set { heard += "a" }
        alarm.set { heard += "b" }
        alarm.fire()
        alarm.fire()
        assertEquals(listOf("b"), heard)
    }
    @Test fun cancelledFiresNothing() {
        val alarm = LatestFire()
        var n = 0
        alarm.set { n++ }
        alarm.clear()
        alarm.fire()
        assertEquals(0, n)
    }
}

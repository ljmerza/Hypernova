package com.prudnikweb.hypernova.entry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryBootTest {
    private fun boot(b: Broadcast, wanted: Boolean): List<String> {
        val calls = mutableListOf<String>()
        BootRules.onBroadcast(
            b,
            startCore = { calls += "core" },
            wantsService = { calls += "wants?"; wanted },
            startService = { calls += "service" },
        )
        return calls
    }

    @Test
    fun bootStartsTheCoreThenTheServiceWhenWanted() {
        assertEquals(listOf("core", "wants?", "service"), boot(Broadcast.BootCompleted, true))
        assertEquals(listOf("core", "wants?"), boot(Broadcast.BootCompleted, false))
    }

    @Test
    fun anUpdateStartsTheCoreThenTheServiceWhenWanted() {
        assertEquals(listOf("core", "wants?", "service"), boot(Broadcast.PackageReplaced, true))
        assertEquals(listOf("core", "wants?"), boot(Broadcast.PackageReplaced, false))
    }

    @Test
    fun anyOtherBroadcastDoesNothingAtAll() {
        assertEquals(emptyList<String>(), boot(Broadcast.Other, true))
        assertEquals(emptyList<String>(), boot(Broadcast.Other, false))
    }

    @Test
    fun broadcastsAreReadByTheirAction() {
        val boot = "android.intent.action.BOOT_COMPLETED"
        val replaced = "android.intent.action.MY_PACKAGE_REPLACED"
        assertEquals(Broadcast.BootCompleted, BootRules.broadcast(boot, boot, replaced))
        assertEquals(Broadcast.PackageReplaced, BootRules.broadcast(replaced, boot, replaced))
        assertEquals(Broadcast.Other, BootRules.broadcast("android.intent.action.LOCKED_BOOT_COMPLETED", boot, replaced))
        assertEquals(Broadcast.Other, BootRules.broadcast(null, boot, replaced))
        assertTrue(Broadcast.Other != Broadcast.BootCompleted)
    }
}

package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.Alert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Change 6: `Notice.Kind` became `Alert.Sort` with new entry names, but a posted notification's extras (under
 * [KindTag.KEY]) keep today's word for each entry, written and read back, so a switch still finds notifications
 * posted before and after the upgrade. One test per renamed entry.
 */
class ShadeKindWordTest {
    /** [sort] is stored under [word], and [word] reads back as [sort]; a notification carrying it is found by kind. */
    private fun keptAsData(sort: Alert.Sort, word: String) {
        assertEquals(word, KindTag.name(sort))
        assertEquals(sort, KindTag.kindOf(word))
        // A notification already in the shade with the stored word is taken away when its kind is switched off.
        val t = Desking(FakeEnv(allowed = Alert.Sort.values().toSet() - sort))
        t.tray.shade = listOf(InShade(null, 41, word), InShade(null, 42, sort.name.takeIf { it != word } ?: "NoSuchKind"))
        t.desk.cancelSilenced()
        assertEquals(listOf(41), t.tray.cancelled)
    }

    @Test fun permitIsStoredAsApproval() = keptAsData(Alert.Sort.Permit, "Approval")

    @Test fun inquiryIsStoredAsQuestion() = keptAsData(Alert.Sort.Inquiry, "Question")

    @Test fun proposalIsStoredAsPlan() = keptAsData(Alert.Sort.Proposal, "Plan")

    @Test fun pendingIsStoredAsWaiting() = keptAsData(Alert.Sort.Pending, "Waiting")

    @Test fun doneIsStoredAsFinished() = keptAsData(Alert.Sort.Done, "Finished")

    @Test fun brokeIsStoredAsError() = keptAsData(Alert.Sort.Broke, "Error")

    @Test fun upgradeIsStoredAsUpdate() = keptAsData(Alert.Sort.Upgrade, "Update")

    @Test fun capIsStoredAsLimit() = keptAsData(Alert.Sort.Cap, "Limit")

    @Test fun identityIsStoredAsAccount() = keptAsData(Alert.Sort.Identity, "Account")

    @Test fun unrenamedEntriesKeepTheirWordAndNewNamesAreNotStoredWords() {
        for (s in listOf(Alert.Sort.Power, Alert.Sort.Later, Alert.Sort.ServerUpdateFailed)) {
            assertEquals(s.name, KindTag.name(s))
            assertEquals(s, KindTag.kindOf(s.name))
        }
        for (s in Alert.Sort.values()) assertEquals(s, KindTag.kindOf(KindTag.name(s)))
        assertEquals(12, Alert.Sort.values().map { KindTag.name(it) }.toSet().size)
        assertNull(KindTag.kindOf("Permit"))
    }

    @Test fun aPostedCardCarriesTheStoredWord() {
        val t = Desking()
        t.desk.approval(anAsk(), aSession(), false, null)
        assertEquals("Approval", KindTag.name(t.tray.posted.single().kind!!))
    }
}

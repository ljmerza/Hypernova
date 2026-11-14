package com.prudnikweb.hypernova.data.selfupdate

import com.prudnikweb.hypernova.data.UpdateFailure
import com.prudnikweb.hypernova.data.UpdateFlow
import com.prudnikweb.hypernova.data.UpdatePolicy
import com.prudnikweb.hypernova.data.UpdateState
import com.prudnikweb.hypernova.data.selfupdate.SelfUpdateRigTest.Companion.apkBytes
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Rules 5 to 7, the hand-over's table and the installer's answers. */
class SelfUpdateInstallerTest {
    private val rig = SelfUpdateRigTest()

    @After
    fun tearDown() = rig.close()

    // ---- Rule 5 ----

    @Test
    fun rule5_theSessionIsAFullInstallOfThisAppSizedAsTheFileForTheUser() {
        val bytes = apkBytes(12_345)
        rig.downloadToConfirming(bytes = bytes)
        val spec = rig.installer.specs.single()
        assertEquals(SessionMode.FullInstall, spec.mode)
        assertEquals(SelfUpdateRigTest.PKG, spec.appPackage)
        assertEquals(12_345L, spec.size)
        assertEquals(InstallReason.User, spec.reason)
    }

    @Test
    fun rule5_theBytesWrittenIntoTheSessionAreTheFilesAndAreSynced() {
        val bytes = apkBytes(77_777)
        rig.downloadToConfirming(bytes = bytes)
        assertArrayEquals(bytes, rig.installer.written[1])
        assertTrue(rig.log.contains("write 1 Hypernova.apk 77777"))
        assertTrue(rig.log.indexOf("sync 1") < rig.log.indexOf("commit 1"))
    }

    @Test
    fun rule5_nothingCanAskToSkipTheUsersConfirmation() {
        // Neither the session's description nor the installer interface has any way to say "no user action".
        val names = SessionSpec::class.java.declaredFields.map { it.name } +
            InstallerSessions::class.java.methods.map { it.name }
        assertFalse(names.any { it.contains("UserAction", ignoreCase = true) || it.contains("skip", ignoreCase = true) })
        assertEquals(setOf("FullInstall"), SessionMode.values().map { it.name }.toSet())
        assertEquals(setOf("User"), InstallReason.values().map { it.name }.toSet())
    }

    // ---- Rule 6 ----

    @Test
    fun rule6_olderSessionsAreAbandonedBeforeANewOneSoOneAtMost() {
        rig.installer.open += listOf(41, 42)
        rig.installer.nextId = 50
        rig.downloadToConfirming()
        val firstCreate = rig.log.indexOf("create 50")
        assertTrue(rig.log.indexOf("abandon 41") in 0 until firstCreate)
        assertTrue(rig.log.indexOf("abandon 42") in 0 until firstCreate)
        assertEquals(setOf(50), rig.installer.open)
    }

    @Test
    fun rule6_aMissingFileFailsAsInstallWithNoSession() {
        rig.downloadToConfirming()
        assertEquals(1, rig.installer.specs.size)
        rig.apk.delete()

        rig.onMain { start(rig.offer()) } // Install again, nothing held: a fresh session from the file, which isn't there
        rig.settle()

        val s = rig.state as UpdateState.Failed
        assertEquals(UpdateFailure.Install, s.failure)
        assertEquals(1, rig.installer.specs.size)
        assertTrue(rig.installer.open.isEmpty())
    }

    @Test
    fun rule6_aFailureWhileWritingAbandonsThatSession() {
        rig.installer.writeThrows = IOException("pipe broke")
        rig.downloadToConfirming()
        assertEquals(UpdateState.Failed(101, UpdateFailure.Install, "pipe broke"), rig.state)
        assertTrue(rig.log.contains("abandon 1"))
        assertTrue(rig.installer.open.isEmpty())
        assertFalse(rig.log.any { it.startsWith("commit") })
    }

    @Test
    fun rule6_aFailureWhileCommittingAbandonsThatSession() {
        rig.installer.commitThrows = SecurityException("not allowed")
        rig.downloadToConfirming()
        assertEquals(UpdateState.Failed(101, UpdateFailure.Install, "not allowed"), rig.state)
        assertTrue(rig.log.contains("abandon 1"))
        assertTrue(rig.installer.open.isEmpty())
    }

    @Test
    fun rule6_cleanUpDeletesTheFolderAndAbandonsSessions() {
        rig.downloadToConfirming()
        rig.installer.open += 77
        rig.onMain { cleanUp() }
        rig.settle()
        assertFalse(rig.updateDir.exists())
        assertTrue(rig.installer.open.isEmpty())
        assertNull(rig.target)
        assertEquals(UpdateState.Idle, rig.state)
    }

    // ---- Rule 7 ----

    @Test
    fun rule7_theConfirmationIsShownWhileOnScreen() {
        rig.downloadToConfirming()
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        assertEquals(1, c.starts)
        assertEquals(UpdateState.Confirming(101, shown = true), rig.state)
    }

    @Test
    fun rule7_offScreenItWaitsAndResumedShowsIt() {
        rig.downloadToConfirming()
        rig.visible = false
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        assertEquals(0, c.starts)
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)

        rig.visible = true
        rig.onMain { resumed() }
        assertEquals(1, c.starts)
        assertEquals(UpdateState.Confirming(101, shown = true), rig.state)
    }

    @Test
    fun rule7_aStartThatThrowsGivesConfirmWaitingAndStaysHeld() {
        rig.downloadToConfirming()
        val c = rig.FakeConfirmation(throws = true)
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        assertEquals(UpdateFlow.Event.ConfirmWaiting, rig.events.last())

        c.throws = false
        rig.onMain { resumed() }
        assertEquals(1, c.starts)
        assertEquals(UpdateState.Confirming(101, shown = true), rig.state)
    }

    // ---- The hand-over's table ----

    @Test
    fun handOver_storesSelfUpdateFromBeforeTheCommit() {
        rig.downloadToConfirming()
        assertEquals(SelfUpdateRigTest.BUILD, rig.stored)
        val store = rig.log.indexOf("store ${SelfUpdateRigTest.BUILD}")
        assertTrue(store >= 0)
        assertTrue(store > rig.log.indexOf("sync 1"))
        assertTrue(store < rig.log.indexOf("commit 1"))
    }

    @Test
    fun handOver_anEnospcErrorIsStorageWithItsMessage() {
        rig.installer.writeThrows = IOException("write failed: ENOSPC (No space left on device)")
        rig.downloadToConfirming()
        assertEquals(
            UpdateState.Failed(101, UpdateFailure.Storage, "write failed: ENOSPC (No space left on device)"),
            rig.state,
        )
    }

    @Test
    fun handOver_anythingElseIsInstallWithItsMessage() {
        rig.installer.createThrows = IllegalStateException("installer refused")
        rig.downloadToConfirming()
        assertEquals(UpdateState.Failed(101, UpdateFailure.Install, "installer refused"), rig.state)
        assertTrue(rig.installer.open.isEmpty())
    }

    // ---- The installer's answers ----

    @Test
    fun answer_pendingWithoutAConfirmationFailsAsInstall() {
        rig.downloadToConfirming()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, "no intent", null) }
        assertEquals(UpdateState.Failed(101, UpdateFailure.Install, "no intent"), rig.state)
    }

    @Test
    fun answer_successIsInstalledAndPutsEverythingAway() {
        rig.downloadToConfirming()
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        rig.onMain { answer(UpdatePolicy.STATUS_SUCCESS, null, null) }
        rig.settle()
        assertEquals(UpdateState.Idle, rig.state)
        assertNull(rig.target)
        assertFalse(rig.updateDir.exists())
        assertTrue(rig.installer.open.isEmpty())
        // nothing held any more
        rig.onMain { resumed() }
        assertEquals(1, c.starts)
    }

    @Test
    fun answer_abortedIsDeclined_theFileStays_andStartMakesAFreshSessionWithNoSecondDownload() {
        val server = rig.downloadToConfirming()
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        rig.onMain { answer(UpdatePolicy.STATUS_FAILURE_ABORTED, "user said no", null) }
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
        assertTrue(rig.apk.isFile)

        rig.onMain { start(rig.offer()) }
        rig.settle()
        assertEquals(1, server.requestCount)
        assertEquals(1, c.starts) // the declined confirmation isn't held any more
        assertEquals(2, rig.installer.specs.size)
        assertEquals(setOf(2), rig.installer.open)
        assertTrue(rig.log.indexOf("abandon 1") < rig.log.indexOf("create 2"))
        assertEquals(UpdateState.Confirming(101, shown = false), rig.state)
    }

    @Test
    fun answer_anyOtherStatusIsInstallFailedAndDeletesTheFile() {
        rig.downloadToConfirming()
        val c = rig.FakeConfirmation()
        rig.onMain { answer(UpdatePolicy.STATUS_PENDING_USER_ACTION, null, c) }
        rig.onMain { answer(UpdatePolicy.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match", null) }
        rig.settle()
        val s = rig.state as UpdateState.Failed
        assertEquals(UpdateFailure.OtherKey, s.failure)
        assertFalse(rig.apk.exists())
        rig.onMain { resumed() }
        assertEquals("nothing held", 1, c.starts)
    }

    @Test
    fun answer_aGenericFailureIsInstall() {
        rig.downloadToConfirming()
        rig.onMain { answer(1, null, null) }
        rig.settle()
        assertEquals(UpdateState.Failed(101, UpdateFailure.Install, null), rig.state)
        assertFalse(rig.apk.exists())
    }
}

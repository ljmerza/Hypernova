package com.prudnikweb.hypernova.data.live

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.UpgradeTrouble
import com.prudnikweb.hypernova.data.UpgradeRules
import com.prudnikweb.hypernova.data.UpgradeState
import com.prudnikweb.hypernova.data.UpdateStatusReceiver
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowPackageInstaller
import java.io.File

/**
 * The in-app update after the download (data/AppUpgrader.kt): Android's own reading of the archive
 * (Robolectric's PackageManager, told what the file is), the hand-off to PackageInstaller (a real
 * session for this package, committed with UpdateStatusReceiver as its
 * answer), and each answer PackageInstaller gives: "Update this app?" shown now or once the app is
 * back, declined and asked again, failed, installed, and the next start's "updated" note.
 *
 * What stays out of reach on the JVM: Android's own dialog and the replacement itself (the
 * system's, not the app's); here PackageInstaller's answers are the broadcasts it would send.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [HeldSession::class])
class AppUpdaterTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val vega = FakeDaemon("vega")
    private val bytes = ByteArray(200_000) { (it % 251).toByte() }
    private val newer = AppOffer("9.9.9", BuildConfig.VERSION_CODE + 1, "")
    private val installer get() = app.packageManager.packageInstaller
    private val apk get() = File(File(app.cacheDir, "update"), "Hypernova.apk")

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${AppUpgrader.step})")
            Thread.sleep(3)
        }
    }

    @Before fun pair() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AndroidCore.init(app)
        vega.snapshot = snapshot("vega")
        vega.on("GET", UpgradeRules.DOWNLOAD_FILE) { MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)) }
        Kernel.enrolled(Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-1"))
        until("linked") { Kernel.running?.reach?.condition == ReachState.Open }
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        Kernel.markInView(true)
        // Sessions an earlier test left (the package manager is the sandbox's).
        for (s in installer.mySessions) installer.abandonSession(s.sessionId)
        HeldSession.receivers.clear()
    }

    @After fun forget() {
        HeldSession.receivers.clear()
        Kernel.markInView(false)
        // AppUpdater is the process's: the flow put away (a new process starts Idle), and its file.
        AppUpgrader.setAside(app)
        AppUpgrader.sweep(app)
        // The cleaning runs off the main thread: done before the next test downloads into the same folder.
        until("cleaned up") { !apk.parentFile!!.exists() }
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        vega.close()
    }

    /** What Android reads in the downloaded file. */
    private fun archive(pkg: String = app.packageName, version: Long = newer.build.toLong()) =
        shadowOf(app.packageManager).setPackageArchiveInfo(apk.path, PackageInfo().apply { packageName = pkg; longVersionCode = version })

    /** PackageInstaller's word, through the status receiver the last session was committed with. */
    private fun answer(status: Int, prompt: Intent? = null, message: String? = null) {
        val fill = Intent().putExtra(PackageInstaller.EXTRA_STATUS, status)
            .apply { if (prompt != null) putExtra(Intent.EXTRA_INTENT, prompt) }
            .apply { if (message != null) putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, message) }
        HeldSession.receivers.last().sendIntent(app, 0, fill, null, null)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val confirm = Intent("android.content.pm.action.CONFIRM_INSTALL")

    /**
     * Committed, waiting for PackageInstaller's word, which the test then gives through the
     * session's own status receiver (the app's PendingIntent), as Android would.
     */
    private fun committed(): PackageInstaller.SessionInfo {
        until("handed to PackageInstaller") { AppUpgrader.step is UpgradeState.AskingOwner && HeldSession.receivers.isNotEmpty() }
        return installer.mySessions.last()
    }

    private fun start(u: AppOffer = newer) = AppUpgrader.begin(app, u)

    @Test fun aCheckedArchiveIsHandedToPackageInstallerAndItsDialogShown() {
        archive()
        start()
        val s = committed()
        assertEquals(app.packageName, s.appPackageName)
        // (Robolectric's session keeps no size or bytes: the download's own length is checked.)
        assertEquals(bytes.size.toLong(), apk.length())
        assertEquals(UpgradeState.AskingOwner(newer.build, onScreen = false), AppUpgrader.step)

        // PackageInstaller asks the user: the app on screen shows its dialog at once.
        shadowOf(app).clearNextStartedActivities()
        answer(UpgradeRules.ASKS_OWNER, confirm)
        assertEquals(confirm.action, shadowOf(app).nextStartedActivity?.action)
        assertEquals(UpgradeState.AskingOwner(newer.build, onScreen = true), AppUpgrader.step)

        // Installed: the flow is done and the file goes.
        answer(UpgradeRules.INSTALL_OK)
        assertEquals(UpgradeState.Quiet, AppUpgrader.step)
        until("the file gone") { !apk.exists() }
    }

    @Test fun withTheAppAwayTheDialogWaitsForItsReturn() {
        archive()
        Kernel.markInView(false)
        start()
        committed()
        shadowOf(app).clearNextStartedActivities()
        answer(UpgradeRules.ASKS_OWNER, confirm)
        assertNull("no start from the background", shadowOf(app).nextStartedActivity)
        assertEquals(UpgradeState.AskingOwner(newer.build, onScreen = false), AppUpgrader.step)

        Kernel.markInView(true)
        AppUpgrader.cameBack(app)
        assertEquals(confirm.action, shadowOf(app).nextStartedActivity?.action)
        assertEquals(UpgradeState.AskingOwner(newer.build, onScreen = true), AppUpgrader.step)
    }

    @Test fun declinedThenAskedAgainCommitsAFreshSessionWithoutDownloadingAgain() {
        archive()
        start()
        val first = committed()
        answer(UpgradeRules.ASKS_OWNER, confirm)
        answer(UpgradeRules.INSTALL_ABANDONED)
        assertEquals(UpgradeState.AskingOwner(newer.build, onScreen = false), AppUpgrader.step)
        assertTrue("the file waits for another try", apk.exists())

        start()
        until("a second session") { installer.mySessions.singleOrNull()?.sessionId.let { it != null && it != first.sessionId } }
        assertEquals("one download", 1, vega.count("GET", UpgradeRules.DOWNLOAD_FILE))
    }

    @Test fun aFailureFromPackageInstallerIsSaidAndTheFileGoes() {
        archive()
        start()
        committed()
        answer(UpgradeRules.INSTALL_CLASH, message = "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        val s = AppUpgrader.step as UpgradeState.Broke
        assertEquals(newer.build, s.build)
        assertTrue(s.trouble != UpgradeTrouble.Offline)
        until("the file gone") { !apk.exists() }
        AppUpgrader.setAside(app)
        assertEquals(UpgradeState.Quiet, AppUpgrader.step)
    }

    @Test fun anotherAppsArchiveOrAnOlderOneIsNeverHandedOver() {
        for ((pkg, version, failure) in listOf(
            Triple("com.example.other", newer.build.toLong(), UpgradeTrouble.ForeignApp),
            Triple(app.packageName, BuildConfig.VERSION_CODE.toLong(), UpgradeTrouble.NotLater),
        )) {
            archive(pkg, version)
            AppUpgrader.begin(app, newer)
            until("checked") { AppUpgrader.step is UpgradeState.Broke }
            assertEquals(failure, (AppUpgrader.step as UpgradeState.Broke).trouble)
            assertTrue("nothing handed to PackageInstaller", installer.mySessions.isEmpty())
            AppUpgrader.setAside(app)
        }
    }

    @Test fun theStartAfterItsOwnUpdateSaysItIsDone() {
        val prefs = app.getSharedPreferences("hypernova", android.content.Context.MODE_PRIVATE)
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        // Replaced by someone else's install (no update handed over): nothing said.
        app.sendBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED).setPackage(app.packageName))
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(nm.getNotification(4733))

        prefs.edit().putInt("selfUpdateFrom", BuildConfig.VERSION_CODE - 1).apply()
        app.sendBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED).setPackage(app.packageName))
        shadowOf(Looper.getMainLooper()).idle()
        val n = nm.getNotification(4733)
        assertEquals(app.getString(R.string.upgrade_complete_heading), n?.extras?.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        assertFalse("said once", prefs.contains("selfUpdateFrom"))
    }
}

/**
 * A PackageInstaller session that, committed, waits for the system's answer as a real one does.
 * (Robolectric's own "succeeds" at once and tells the receiver with no status at all, which a real
 * PackageInstaller never sends.) The status receiver is kept for the test to answer through.
 */
@Implements(PackageInstaller.Session::class)
class HeldSession : ShadowPackageInstaller.ShadowSession() {
    @Implementation
    override fun commit(statusReceiver: android.content.IntentSender) {
        receivers += statusReceiver
    }

    companion object {
        val receivers = java.util.concurrent.CopyOnWriteArrayList<android.content.IntentSender>()
    }
}

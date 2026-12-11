package com.prudnikweb.hypernova.data.live

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.prudnikweb.hypernova.BootReceiver
import com.prudnikweb.hypernova.ConnectionService
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.AndroidNotifier
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Sayings
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * "Stay connected in the background" (ConnectionService, BootReceiver): the service's permanent
 * notification says what the computer is doing and follows it, Disconnect closes the link until the
 * app opens, and the service starts again after a restart or an update only while a computer is
 * paired and the switch is on. Through [Kernel], against [FakeDaemon].
 */
@RunWith(RobolectricTestRunner::class)
class ConnectionServiceTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val vega = FakeDaemon("vega")
    private val nm get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${text()})")
            Thread.sleep(3)
        }
    }

    private fun text() = nm.getNotification(AndroidNotifier.CONNECTION_ID)?.extras?.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()
    private fun title() = nm.getNotification(AndroidNotifier.CONNECTION_ID)?.extras?.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()

    @Before fun pair() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // A Wi-Fi network with the internet, so a dropped link is tried again (HubRig.online).
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
        cm.activeNetwork?.let { net ->
            shadowOf(cm).setNetworkCapabilities(net, org.robolectric.shadows.ShadowNetworkCapabilities.newInstance().also {
                shadowOf(it).addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                shadowOf(it).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                shadowOf(it).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            })
        }
        AndroidCore.init(app)
        HostWords.reset(app.storage)
        Kernel.holdReach(true)
        vega.snapshot = snapshot(
            "vega",
            sessions = listOf(session("s1", state = "busy"), session("s2", state = "busy"), session("s3", state = "resting")),
            approvals = listOf(approval("a1", "s3")),
        )
        Kernel.enrolled(Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-1"))
        until("linked") { Kernel.running?.reach?.condition == ReachState.Open && Kernel.running!!.chats.size == 3 }
        shadowOf(app).clearStartedServices()
    }

    @After fun forget() {
        Kernel.holdReach(true)
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        nm.allNotifications.clear()
        vega.close()
    }

    private fun counts(working: Int, needs: Int): String {
        val r = app.resources
        return Sayings.joined(
            listOf(r.getQuantityString(R.plurals.shade_active, working, working), r.getQuantityString(R.plurals.shade_wants_you, needs, needs)),
            app.getString(R.string.join_word),
        )
    }

    @Test fun itsNotificationSaysWhatTheComputerIsDoingAndFollowsIt() {
        val c = Robolectric.buildService(ConnectionService::class.java).create()
        val service = c.get()
        assertTrue(ConnectionService.alive)
        assertEquals(AndroidNotifier.CONNECTION_ID, shadowOf(service).lastForegroundNotificationId)
        until("the counts") { text() == counts(2, 1) }
        assertEquals("vega", title())
        val n = nm.getNotification(AndroidNotifier.CONNECTION_ID)!!
        assertTrue("ongoing", n.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(app.getString(R.string.shade_disconnect), n.actions.single().title.toString())

        // The approval answered elsewhere and one turn over: it follows.
        vega.push(FakeDaemon.msg("permit.settled") { put("ref", "a1").put("chatRef", "s3").put("verdict", "grant").put("actor", "handset") })
        vega.push(FakeDaemon.msg("chat.changed") { put("chat", session("s1", state = "resting")) })
        until("one working") { text() == app.resources.getQuantityString(R.plurals.shade_active, 1, 1) }

        vega.push(FakeDaemon.msg("chat.changed") { put("chat", session("s2", state = "resting")) })
        until("quiet") { text() == app.getString(R.string.shade_calm) }
        c.destroy()
        assertFalse(ConnectionService.alive)
    }

    @Test fun disconnectClosesTheLinkUntilTheAppOpensAndStopsTheService() {
        val c = Robolectric.buildService(ConnectionService::class.java).create()
        until("the counts") { text() == counts(2, 1) }
        val disconnect = shadowOf(nm.getNotification(AndroidNotifier.CONNECTION_ID)!!.actions.single().actionIntent).savedIntent
        assertEquals(ConnectionService.ACTION_HANG_UP, disconnect.action)

        c.withIntent(disconnect).startCommand(0, 2)
        until("paused") { Kernel.running?.reach?.condition == ReachState.Cut }
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertFalse(Kernel.needsService())

        // The app opens: linked again, and the service is wanted again.
        val opened = vega.opened.get()
        Kernel.markInView(true)
        until("linked again") { Kernel.running?.reach?.condition == ReachState.Open && vega.opened.get() > opened }
        assertTrue(Kernel.needsService())
        Kernel.markInView(false)
    }

    @Test fun aComputerThatForgotThisPhoneStopsIt() {
        val c = Robolectric.buildService(ConnectionService::class.java).create()
        until("the counts") { text() == counts(2, 1) }
        vega.unauthorized = true
        vega.closeSocket()
        until("unpaired") { Kernel.running?.reach?.condition == ReachState.Unenrolled }
        until("stopped") { shadowOf(c.get()).isStoppedBySelf }
    }

    @Test fun startedWithNothingToHoldItStops() {
        Kernel.holdReach(false)
        val c = Robolectric.buildService(ConnectionService::class.java).create().startCommand(0, 1)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
    }

    private fun started(): String? = shadowOf(app).nextStartedService?.component?.className

    @Test fun afterARestartOrAnUpdateItStartsAgainWhilePairedAndOn() {
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            BootReceiver().onReceive(app, Intent(action))
            assertEquals(action, ConnectionService::class.java.name, started())
        }
        // Anything else is not its business.
        BootReceiver().onReceive(app, Intent(Intent.ACTION_USER_PRESENT))
        assertNull(started())
    }

    @Test fun afterARestartItStaysOffWhenTheSwitchIsOffOrNothingIsPaired() {
        Kernel.holdReach(false)
        shadowOf(app).clearStartedServices()
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(started())

        Kernel.holdReach(true)
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(app).clearStartedServices()
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(started())
    }
}

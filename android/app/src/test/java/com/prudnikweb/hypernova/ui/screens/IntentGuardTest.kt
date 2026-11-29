package com.prudnikweb.hypernova.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.ViewModelProvider
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.NoteNotifications
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.UpgradeRules
import com.prudnikweb.hypernova.data.UpgradeState
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import com.prudnikweb.hypernova.data.share.ShortcutFolder
import com.prudnikweb.hypernova.ui.share.HomeShortcuts
import com.prudnikweb.hypernova.ui.share.ShareStart
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * MainActivity is exported, for the launcher and pairing links, so any app on the phone can send it
 * any intent. A command (open a session, switch server, start an update, "+2 h", ...) counts only
 * through the non-exported alias AppCommands (docs/DECISIONS.md, "Commands only from the app itself").
 * Through the real activity, [Kernel], hubs and scripted daemons. The same outside path is what a
 * notification posted before the update takes: it opens the app and does nothing else.
 *
 * Robolectric doesn't refuse a non-exported target, so that Android does is the manifest test here
 * plus the emulator (the same decision records it). Here: what the activity does with each.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h900dp")
class IntentGuardTest {
    private val app get() = AndroidCore.app
    private val daemons = mutableListOf<FakeDaemon>()
    private lateinit var z2: FakeDaemon
    private lateinit var mini: FakeDaemon
    private lateinit var z2Id: String
    private lateinit var miniId: String

    private val apk = ByteArray(1_000) { (it % 251).toByte() }

    private fun until(what: String, cond: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!cond()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    /** A moment for anything an intent wrongly set off to reach the daemon. */
    private fun settle() {
        val until = System.nanoTime() + 300_000_000
        while (System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** A paired daemon that has a newer app on offer, so the update command has something to start. */
    private fun daemon(name: String): FakeDaemon {
        val d = FakeDaemon(name).also(daemons::add)
        d.snapshot = snapshot(name, sessions = listOf(session("s-$name", state = "resting", title = "Fix the parser"))).apply {
            getJSONObject("computer").put("latestApk", org.json.JSONObject().put("build", BuildConfig.VERSION_CODE + 1).put("release", "9.9.9"))
        }
        d.on("GET", UpgradeRules.DOWNLOAD_FILE) { MockResponse().setResponseCode(200).setBody(Buffer().write(apk)) }
        return d
    }

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(app.storage)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        z2 = daemon("z2")
        Kernel.enrolled(Enrolment(z2.base, "tok-z2", "z2", "m-z2", "dev-z2"))
        z2Id = Kernel.activeId!!
        mini = daemon("mini")
        Kernel.enrolled(Enrolment(mini.base, "tok-mini", "mini", "m-mini", "dev-mini"))
        miniId = Kernel.activeId!!
        assertNotEquals(z2Id, miniId)
        until("both linked") { Kernel.everyHub.size == 2 && Kernel.everyHub.all { it.second.reach.condition == ReachState.Connected } }
        until("the update on offer") { Kernel.running?.appUpgrade != null }
        ShareStart.newSession = null
        SettingsLink.shown()
    }

    @After fun tearDown() {
        AppUpgrader.dismiss(app)
        AppUpgrader.cleanUp(app)
        ShareStart.newSession = null
        SettingsLink.shown()
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    /** What any app can address: the exported activity itself. Also what an older build's PendingIntents name. */
    private fun outside() = Intent(app, MainActivity::class.java)

    /** The app's own way in: the alias, as Android keeps it on the intent it delivers (seen on an emulator, docs/DECISIONS.md). */
    private fun own() = MainActivity.command(app).also { assertEquals(ALIAS, it.component?.className) }

    /** Each command, on [Intent] of either kind, with the extras a hostile app would choose. */
    private fun commands(): List<Pair<String, Intent.() -> Intent>> = listOf(
        "open a session" to { setAction(MainActivity.ACTION_OPEN_SESSION).putExtra(MainActivity.EXTRA_SERVER, z2Id).putExtra(MainActivity.EXTRA_SESSION, "s-z2") },
        "start the update" to { setAction(MainActivity.ACTION_UPDATE) },
        "a server's settings" to { setAction(MainActivity.ACTION_SERVER_UPDATE).putExtra(MainActivity.EXTRA_SERVER, z2Id) },
        "the new-session sheet" to { setAction(ShareStart.ACTION_NEW_SESSION).putExtra(ShareStart.EXTRA_PROJECT, "/somewhere/chosen") },
        "switch server, no action at all" to { putExtra(MainActivity.EXTRA_SERVER, z2Id) },
        "switch server, on a link that isn't a pairing link" to { setAction(Intent.ACTION_VIEW).setData(Uri.parse("https://example.com/")).putExtra(MainActivity.EXTRA_SERVER, z2Id) },
        "switch server, on the launcher's own action" to { setAction(Intent.ACTION_MAIN).putExtra(MainActivity.EXTRA_SERVER, z2Id) },
    )

    private fun assertNothingHappened(what: String, vm: StationViewModel) {
        settle()
        assertEquals("$what: the server on screen stays", miniId, Kernel.activeId)
        assertNull("$what: no session opens", vm.pendingOpen)
        assertNull("$what: no other server's session opens", vm.pendingServer)
        assertNull("$what: no new-session sheet", ShareStart.newSession)
        assertNull("$what: Settings doesn't jump", SettingsLink.asked)
        assertEquals("$what: no update starts", UpgradeState.Quiet, AppUpgrader.state)
        assertEquals("$what: nothing is downloaded", 0, daemons.sumOf { it.count("GET", UpgradeRules.DOWNLOAD_FILE) })
    }

    @Test fun anOutsideIntentStartingTheAppDoesNothingButOpenIt() {
        for ((what, build) in commands()) {
            val made = Robolectric.buildActivity(MainActivity::class.java, outside().build()).create()
            try {
                assertNothingHappened(what, ViewModelProvider(made.get())[StationViewModel::class.java])
            } finally {
                made.destroy()
            }
        }
    }

    /** singleTask: with the app already open, a start from anywhere arrives here instead. */
    @Test fun anOutsideIntentReachingTheOpenAppDoesNothing() {
        val made = Robolectric.buildActivity(MainActivity::class.java, outside().setAction(Intent.ACTION_MAIN)).create()
        try {
            val vm = ViewModelProvider(made.get())[StationViewModel::class.java]
            for ((what, build) in commands()) {
                made.newIntent(outside().build())
                assertNothingHappened(what, vm)
            }
        } finally {
            made.destroy()
        }
    }

    @Test fun thePairingLinkStaysOpenAndAsks() {
        val link = "hypernova://pair?v=1&u=https%3A%2F%2F192.0.2.1%3A47323&c=code&n=box"
        val made = Robolectric.buildActivity(MainActivity::class.java, outside().setAction(Intent.ACTION_VIEW).setData(Uri.parse(link)).putExtra(MainActivity.EXTRA_SERVER, z2Id)).create()
        try {
            val vm = ViewModelProvider(made.get())[StationViewModel::class.java]
            assertEquals("box", vm.offeredLink!!.computerName)
            assertEquals(miniId, Kernel.activeId)
        } finally {
            made.destroy()
        }
    }

    @Test fun theAppsOwnIntentsStillDoEachThing() {
        fun run(build: Intent.() -> Intent, check: (StationViewModel) -> Unit) {
            val made = Robolectric.buildActivity(MainActivity::class.java, own().build()).create()
            try {
                check(ViewModelProvider(made.get())[StationViewModel::class.java])
            } finally {
                made.destroy()
            }
        }
        run({ setAction(MainActivity.ACTION_OPEN_SESSION).putExtra(MainActivity.EXTRA_SERVER, z2Id).putExtra(MainActivity.EXTRA_SESSION, "s-z2") }) { vm ->
            assertEquals(z2Id, Kernel.activeId)
            assertEquals("s-z2", vm.pendingOpen)
            vm.pendingOpen = null
        }
        Kernel.switchTo(miniId)
        run({ setAction(MainActivity.ACTION_SERVER_UPDATE).putExtra(MainActivity.EXTRA_SERVER, z2Id) }) {
            assertEquals(z2Id, Kernel.activeId)
            assertEquals(SettingsLink.SERVER, SettingsLink.asked)
            assertEquals(z2Id, SettingsLink.server)
        }
        Kernel.switchTo(miniId)
        run({ putExtra(MainActivity.EXTRA_SERVER, z2Id) }) { assertEquals("a widget's computer name", z2Id, Kernel.activeId) }
        Kernel.switchTo(miniId)
        run({ setAction(ShareStart.ACTION_NEW_SESSION).putExtra(ShareStart.EXTRA_PROJECT, "/p/app") }) {
            assertEquals("/p/app", ShareStart.newSession?.workspacePath)
        }
        run({ setAction(MainActivity.ACTION_UPDATE) }) {
            until("the update started") { AppUpgrader.state != UpgradeState.Quiet }
        }
    }

    @Test fun anOwnIntentReachingTheOpenAppWorksToo() {
        val made = Robolectric.buildActivity(MainActivity::class.java, outside().setAction(Intent.ACTION_MAIN)).create()
        try {
            val vm = ViewModelProvider(made.get())[StationViewModel::class.java]
            made.newIntent(own().setAction(MainActivity.ACTION_OPEN_SESSION).putExtra(MainActivity.EXTRA_SERVER, z2Id).putExtra(MainActivity.EXTRA_SESSION, "s-z2"))
            assertEquals(z2Id, Kernel.activeId)
            assertEquals("s-z2", vm.pendingOpen)
        } finally {
            made.destroy()
        }
    }

    // ─── Everything the app builds names the alias, and nothing it builds is mutable ───

    private fun assertOwn(what: String, pending: android.app.PendingIntent?) {
        assertNotNull(what, pending)
        val shadow = shadowOf(pending)
        assertEquals("$what targets the alias", ALIAS, shadow.savedIntent.component?.className)
        assertTrue("$what is immutable", shadow.isImmutable)
    }

    @Test fun everyCommandNotificationTargetsTheAlias() {
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        // The hubs post notes of their own meanwhile, so each is found by its text.
        fun shown(text: String) = nm.allNotifications.first { it.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString() == text }
        fun notice(n: Alert) = Kernel.alerts.alert(n, server = z2Id).let { shown(n.content) }

        assertOwn("a session's tap", notice(Alert("n1", Alert.Sort.Finished, "s-z2", "z2", "Done.")).contentIntent)
        val update = notice(Alert("n2", Alert.Sort.Update, null, "z2", "9.9.9 is ready.")).contentIntent
        assertOwn("the update's tap", update)
        assertEquals(MainActivity.ACTION_UPDATE, shadowOf(update).savedIntent.action)
        assertOwn("a failed server update's tap", notice(Alert("n3", Alert.Sort.ServerUpdateFailed, null, "z2", "Couldn't update.")).contentIntent)

        NoteNotifications(app, z2Id).post("k1", "Waiting message", "It needs you.")
        assertOwn("a server's note", shown("It needs you.").contentIntent)
    }

    @Test fun theLaunchersShortcutsTargetTheAlias() {
        HomeShortcuts.publish(app, listOf(ShortcutFolder("/p/app", "app")))
        val dynamic = ShortcutManagerCompat.getShortcuts(app, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC).single()
        assertEquals(ALIAS, dynamic.intent.component?.className)

        val xml = app.resources.getXml(R.xml.shortcuts)
        val targets = mutableListOf<String>()
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG && xml.name == "intent") targets += xml.getAttributeValue(ANDROID, "targetClass")
        }
        assertEquals(listOf(ALIAS), targets)
    }

    /** Anything new that sends a command through the exported name is caught here, whichever file it's in. */
    @Test fun nothingInTheAppSendsACommandThroughTheExportedName() {
        val commandWords = Regex("""ACTION_OPEN_SESSION|ACTION_UPDATE|ACTION_SERVER_UPDATE|ACTION_OPEN\b|ACTION_NEW_SESSION|EXTRA_SERVER|EXTRA_SESSION|EXTRA_PROJECT""")
        val offenders = File("src/main/java").walkTopDown().filter { it.extension == "kt" && it.name != "MainActivity.kt" }.flatMap { f ->
            val lines = f.readLines()
            lines.indices.filter { "MainActivity::class.java" in lines[it] }
                // The line and the few after it, where a builder or an `if (...) i.putExtra` goes on.
                .filter { i -> lines.subList(i, minOf(i + 4, lines.size)).any(commandWords::containsMatchIn) }
                .map { "${f.name}:${it + 1}" }
        }.toList()
        assertEquals(emptyList<String>(), offenders)
    }

    // ─── The manifest ───

    private fun manifest(file: File): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    private fun Element.children(name: String): List<Element> {
        val out = mutableListOf<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.takeIf { it.tagName == name }?.let(out::add)
        return out
    }

    private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

    /** Fails if a command target, or anything else, becomes exported. A new exported component is a decision: docs/SECURITY-MODEL.md lists them. */
    @Test fun theManifestExportsOnlyTheLauncherAndShareEntries() {
        val application = manifest(File("src/main/AndroidManifest.xml")).children("application").single()
        val exported = listOf("activity", "activity-alias", "receiver", "service", "provider").flatMap { application.children(it) }.filter { it.android("exported") != "false" }.map { it.android("name") }
        assertEquals(listOf(".MainActivity", ".ui.share.ShareActivity"), exported)

        val alias = application.children("activity-alias").single()
        assertEquals(ALIAS.removePrefix("com.prudnikweb.hypernova"), alias.android("name"))
        assertEquals("false", alias.android("exported"))
        assertEquals(".MainActivity", alias.android("targetActivity"))
        assertTrue("a filter would make it reachable by what the filter matches", alias.children("intent-filter").isEmpty())
    }

    /** MainActivity's filters stay what a stranger may send: the launcher, and the pairing link that asks. */
    @Test fun mainActivitysFiltersAreTheLauncherAndThePairingLink() {
        val application = manifest(File("src/main/AndroidManifest.xml")).children("application").single()
        val main = application.children("activity").single { it.android("name") == ".MainActivity" }
        val filters = main.children("intent-filter").map { f ->
            Triple(f.children("action").map { it.android("name") }, f.children("data").map { it.android("scheme") + "://" + it.android("host") }, f.children("category").map { it.android("name") })
        }
        assertEquals(
            listOf(
                Triple(listOf(Intent.ACTION_MAIN), emptyList(), listOf(Intent.CATEGORY_LAUNCHER)),
                Triple(listOf(Intent.ACTION_VIEW), listOf("hypernova://pair"), listOf(Intent.CATEGORY_DEFAULT, Intent.CATEGORY_BROWSABLE)),
            ),
            filters,
        )
    }

    /**
     * What the build actually merged, libraries included. ProfileInstallReceiver stays behind the DUMP
     * permission, which only the shell and the system hold; the debug build alone adds Compose's
     * preview and test activities (debugImplementation, not in a release).
     */
    @Test fun theMergedManifestAddsNothingUnexpected() {
        val info = app.packageManager.getPackageInfo(
            app.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS,
        )
        val all = (info.activities.orEmpty().toList() + info.receivers.orEmpty() + info.services.orEmpty() + info.providers.orEmpty())
        val exported = all.filter { it.exported }.map { it.name }.toSortedSet()
        val expected = sortedSetOf(
            MainActivity::class.java.name,
            "com.prudnikweb.hypernova.ui.share.ShareActivity",
            "androidx.profileinstaller.ProfileInstallReceiver",
        )
        if (BuildConfig.DEBUG) {
            expected += "androidx.compose.ui.tooling.PreviewActivity"
            expected += "androidx.activity.ComponentActivity"
        }
        assertEquals(expected, exported)
        val alias = app.packageManager.getActivityInfo(ComponentName(app.packageName, ALIAS), 0)
        assertFalse("the alias isn't exported", alias.exported)
        assertEquals(MainActivity::class.java.name, alias.targetActivity)
    }

    private companion object {
        const val ALIAS = "com.prudnikweb.hypernova.AppCommands"
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}

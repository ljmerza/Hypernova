// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.selfupdate.ArchiveFacts
import com.prudnikweb.hypernova.data.selfupdate.ArchiveReader
import com.prudnikweb.hypernova.data.selfupdate.Confirmation
import com.prudnikweb.hypernova.data.selfupdate.HandOverMark
import com.prudnikweb.hypernova.data.selfupdate.HostPairedServers
import com.prudnikweb.hypernova.data.selfupdate.InstallPermission
import com.prudnikweb.hypernova.data.selfupdate.InstallReason
import com.prudnikweb.hypernova.data.selfupdate.InstallerSessions
import com.prudnikweb.hypernova.data.selfupdate.Screen
import com.prudnikweb.hypernova.data.selfupdate.SelfUpdateNames
import com.prudnikweb.hypernova.data.selfupdate.SelfUpdater
import com.prudnikweb.hypernova.data.selfupdate.SessionMode
import com.prudnikweb.hypernova.data.selfupdate.SessionSpec
import com.prudnikweb.hypernova.data.selfupdate.ThisApp
import com.prudnikweb.hypernova.data.selfupdate.UpdatedNotice
import com.prudnikweb.hypernova.data.selfupdate.announceReplacement
import java.io.File
import java.io.OutputStream

// The update's Android side: each piece a thin translation into or out of nebrio.update.flow, which decides everything.

object AppUpgrader {
    /** Where the update stands. Compose state: screens read it and recompose; it changes on the main thread. Starts Quiet. */
    val state: UpgradeState get() = updater.state

    /** The offer the update is for, or null. Compose state, like [state]. */
    val target: AppOffer? get() = updater.target

    fun canInstall(c: Context): Boolean {
        bind(c)
        return updater.canInstall()
    }

    fun start(c: Context, u: AppOffer) {
        bind(c)
        updater.start(u)
    }

    fun allowInstalls(c: Context) {
        bind(c)
        val data = Uri.parse("package:" + c.packageName)
        try {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            try {
                c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                // No settings page at all: nothing to open.
            }
        } catch (_: Exception) {
            // Android refused: nothing to open.
        }
    }

    fun resumed(c: Context) {
        bind(c)
        updater.resumed()
    }

    fun dismiss(c: Context) {
        bind(c)
        updater.dismiss()
    }

    fun cleanUp(c: Context) {
        bind(c)
        updater.cleanUp()
    }
}

class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        bind(context)
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> announceReplacement(AndroidMark, AndroidNotice, BuildConfig.VERSION_CODE)
            ACTION -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                val confirm = confirmationIn(intent)
                updater.answer(status, message, confirm?.let { AndroidConfirmation(it) })
            }
        }
    }

    companion object { const val ACTION = "com.prudnikweb.hypernova.UPDATE_STATUS" }
}

// ---------------------------------------------------------------- everything below is private

/** The application context, from the latest call. */
@Volatile
private var appContext: Context? = null

private fun bind(c: Context) {
    appContext = c.applicationContext ?: c
}

private val app: Context get() = checkNotNull(appContext) { "AppUpdater used before any call gave it a Context" }

private val updater: SelfUpdater by lazy {
    SelfUpdater(
        scope = Kernel.jobs,
        io = Dispatchers.IO,
        cacheDir = { app.cacheDir },
        servers = HostPairedServers,
        permission = AndroidPermission,
        app = AndroidApp,
        archives = AndroidArchives,
        installer = AndroidInstaller,
        screen = Screen { Kernel.inView },
        mark = AndroidMark,
        buildVersion = BuildConfig.VERSION_CODE,
        log = { line -> if (BuildConfig.DEBUG) Log.d(SelfUpdateNames.LOG_TAG, line) },
    )
}

@Suppress("DEPRECATION")
private fun confirmationIn(intent: Intent): Intent? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
    } else {
        intent.getParcelableExtra(Intent.EXTRA_INTENT)
    }

private class AndroidConfirmation(private val intent: Intent) : Confirmation {
    override fun start() {
        app.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private object AndroidPermission : InstallPermission {
    override fun granted(): Boolean = app.packageManager.canRequestPackageInstalls()
}

private object AndroidApp : ThisApp {
    override val packageName: String get() = app.packageName

    override fun installedVersion(): Long? = try {
        app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
    } catch (_: Exception) {
        null
    }
}

private object AndroidArchives : ArchiveReader {
    override fun read(apk: File): ArchiveFacts? = try {
        app.packageManager.getPackageArchiveInfo(apk.path, 0)?.let { ArchiveFacts(it.packageName, it.longVersionCode) }
    } catch (_: Exception) {
        null
    }
}

private object AndroidInstaller : InstallerSessions {
    private val installer: PackageInstaller get() = app.packageManager.packageInstaller

    override fun mine(): List<Int> = installer.mySessions.map { it.sessionId }

    override fun abandon(id: Int) = installer.abandonSession(id)

    override fun create(spec: SessionSpec): Int {
        val mode = when (spec.mode) {
            SessionMode.FullInstall -> PackageInstaller.SessionParams.MODE_FULL_INSTALL
        }
        val params = PackageInstaller.SessionParams(mode)
        params.setAppPackageName(spec.appPackage)
        params.setSize(spec.size)
        params.setInstallReason(
            when (spec.reason) {
                InstallReason.User -> PackageManager.INSTALL_REASON_USER
            },
        )
        return installer.createSession(params)
    }

    override fun write(id: Int, name: String, size: Long, body: (OutputStream) -> Unit) {
        installer.openSession(id).use { session ->
            session.openWrite(name, 0, size).use { out ->
                body(out)
                session.fsync(out)
            }
        }
    }

    override fun commit(id: Int) {
        installer.openSession(id).use { it.commit(statusSender()) }
    }

    private fun statusSender(): IntentSender {
        val intent = Intent(app, UpdateStatusReceiver::class.java).setAction(UpdateStatusReceiver.ACTION)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender
    }
}

private object AndroidMark : HandOverMark {
    private val prefs get() = app.getSharedPreferences(SelfUpdateNames.PREFS, Context.MODE_PRIVATE)

    override fun store(versionCode: Int) {
        prefs.edit().putInt(SelfUpdateNames.HANDED_OVER_KEY, versionCode).commit()
    }

    override fun take(): Int? {
        val p = prefs
        val value = if (p.contains(SelfUpdateNames.HANDED_OVER_KEY)) p.getInt(SelfUpdateNames.HANDED_OVER_KEY, 0) else null
        p.edit().remove(SelfUpdateNames.HANDED_OVER_KEY).commit()
        return value
    }
}

private object AndroidNotice : UpdatedNotice {
    override fun canPost(): Boolean = Kernel.alerts.mayAlert()

    override fun allowed(): Boolean = NotificationPrefsStore.get(app.storage).allows(Alert.Sort.Upgrade)

    override fun post() {
        val c = app
        val open = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(c, 9, open, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(c, AndroidNotifier.SESSIONS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF6FE0C2.toInt())
            .setContentTitle(c.getString(R.string.update_done_title))
            .setContentText(c.getString(R.string.update_done_body, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .addExtras(AndroidNotifier.silenceable(Alert.Sort.Upgrade))
            .build()
        c.getSystemService(NotificationManager::class.java)?.notify(SelfUpdateNames.UPDATED_NOTICE_ID, notification)
    }
}

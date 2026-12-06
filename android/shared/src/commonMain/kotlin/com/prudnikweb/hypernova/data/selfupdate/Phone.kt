package com.prudnikweb.hypernova.data.selfupdate

import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.HttpLane
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.OpenLanes
import com.prudnikweb.hypernova.data.Server
import java.io.File
import java.io.OutputStream

// The update's view of the phone: small interfaces that AppUpgrader.kt implements with Android and the tests with fakes.
// Each does one thing and decides nothing.

/** The fixed names the update uses on the phone. */
object SelfUpdateNames {
    /** The folder in the app's cache that holds the download. */
    const val UPDATE_DIR = "update"

    /** The downloaded APK's name in [UPDATE_DIR]: only a file that arrived whole is ever under it. */
    const val APK_NAME = "Hypernova.apk"

    /** The prefix of a download still arriving, in [UPDATE_DIR]. */
    const val PART_PREFIX = "Hypernova-"

    /** The suffix of a download still arriving. */
    const val PART_SUFFIX = ".part"

    /** The private preferences file holding [HANDED_OVER_KEY]. */
    const val PREFS = "hypernova"

    /** "This app handed Android an update": the app's own version code at the time. */
    const val HANDED_OVER_KEY = "selfUpdateFrom"

    /** The "updated" notification's id. */
    const val UPDATED_NOTICE_ID = 4733

    /** The tag of the debug log. */
    const val LOG_TAG = "Hypernova"
}

/** The paired servers, and the route to one of them. */
interface PairedServers {
    /** Every paired server. */
    fun servers(): List<Server>

    /** The pairing of the server on screen, or null when nothing is paired. */
    fun onScreen(): Enrolment?

    /** The route to the server paired at [baseUrl] (its [Enrolment.address]). */
    fun route(baseUrl: String): HttpLane
}

/** Whether Android lets this app install packages. */
fun interface InstallPermission {
    fun granted(): Boolean
}

/** This app, as Android knows it. */
interface ThisApp {
    /** The app's own package name. */
    val packageName: String

    /** The installed version code, or null when Android can't say. */
    fun installedVersion(): Long?
}

/** What Android reads in an archive: either may be null when it couldn't read it. */
data class ArchiveFacts(val packageName: String?, val versionCode: Long?)

/** Android's own reading of an APK file. */
fun interface ArchiveReader {
    /** The archive's package and version as Android reads them, or null when it can't read the file at all. */
    fun read(apk: File): ArchiveFacts?
}

/** The kind of installer session. Only a full install is ever asked for. */
enum class SessionMode { FullInstall }

/** Why the install happens. Only the user's reason is ever given. */
enum class InstallReason { User }

/** An installer session to create: it names [appPackage] (only this app can be updated by it) and its [size] in bytes. */
data class SessionSpec(
    val appPackage: String,
    val size: Long,
    val mode: SessionMode = SessionMode.FullInstall,
    val reason: InstallReason = InstallReason.User,
)

/** Android's package installer, for this app's own sessions. */
interface InstallerSessions {
    /** The ids of every session this app has in the installer. */
    fun mine(): List<Int>

    /** Abandons session [id]. */
    fun abandon(id: Int)

    /** Creates a session as [spec] says; its id. */
    fun create(spec: SessionSpec): Int

    /** Opens an entry [name] of [size] bytes in session [id], lets [body] write it, then syncs it to disk. */
    fun write(id: Int, name: String, size: Long, body: (OutputStream) -> Unit)

    /** Commits session [id]: the installer answers through the app's status receiver. */
    fun commit(id: Int)
}

/** Android's confirmation ("Update this app?") as the installer handed it over. */
fun interface Confirmation {
    /** Starts the confirmation on screen; throws when Android won't. */
    fun start()
}

/** Whether the app is on screen. */
fun interface Screen {
    fun visible(): Boolean
}

/** The note "this app handed Android an update", kept across the app's replacement. */
interface HandOverMark {
    /** Stores [versionCode], the app's own version code at the hand-over. */
    fun store(versionCode: Int)

    /** The stored version code (null when none), removing it. */
    fun take(): Int?
}

/** The "updated" notification and what may stop it. */
interface UpdatedNotice {
    /** The system lets the app post notifications. */
    fun canPost(): Boolean

    /** The owner's switches let an update notification through. */
    fun allowed(): Boolean

    /** Posts it; may throw. */
    fun post()
}

/** The host's paired servers ([Kernel]) and routes ([OpenLanes]). */
object HostPairedServers : PairedServers {
    override fun servers(): List<Server> = Kernel.servers

    override fun onScreen(): Enrolment? = Kernel.enrolment

    override fun route(baseUrl: String): HttpLane = OpenLanes.lane(baseUrl)
}

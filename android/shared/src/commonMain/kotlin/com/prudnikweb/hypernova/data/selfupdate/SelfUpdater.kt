package com.prudnikweb.hypernova.data.selfupdate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.PackageCheck
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.UpgradeTrouble
import com.prudnikweb.hypernova.data.UpgradeSteps
import com.prudnikweb.hypernova.data.UpgradeSteps.Signal
import com.prudnikweb.hypernova.data.UpgradeRules
import com.prudnikweb.hypernova.data.UpgradeState

/**
 * The app's self-update: downloads the APK from a paired server, checks it, hands it to the installer and follows its answers.
 *
 * Every public function is called on the main thread ([scope]'s dispatcher); every event is applied there too, through
 * [UpgradeSteps.next]. Network, file and installer work runs on [io]. Deleting runs on [io] too, one deletion after another,
 * and any work (a download or a hand-over) starts only once every deletion asked for before it has finished.
 *
 * @param scope the app's main-thread scope.
 * @param io where the network, file and installer work runs.
 * @param cacheDir the app's cache folder; the update lives in its [SelfUpdateNames.UPDATE_DIR] folder.
 * @param buildVersion this build's version code: stored at the hand-over, and the installed version when Android can't say.
 * @param log a short debug line (never a token, never a progress step).
 * @param onEvent told of every event applied, with the state it gave (on the main thread).
 */
class SelfUpdater(
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
    private val cacheDir: () -> File,
    private val servers: PairedServers,
    private val permission: InstallPermission,
    private val app: ThisApp,
    private val archives: ArchiveReader,
    private val installer: InstallerSessions,
    private val screen: Screen,
    private val mark: HandOverMark,
    private val buildVersion: Int,
    private val log: (String) -> Unit = {},
    private val onEvent: (Signal, UpgradeState) -> Unit = { _, _ -> },
) {
    /** Where the update stands (Compose state). */
    var state: UpgradeState by mutableStateOf(UpgradeState.Quiet)
        private set

    /** The offer the update is for, or null (Compose state). */
    var target: AppOffer? by mutableStateOf(null)
        private set

    /** Android's confirmation, held until an answer other than "pending" arrives or the update is put away. */
    private var held: Confirmation? = null

    /** The running download or hand-over, and the HTTP call it may have open. */
    private var work: Job? = null
    private var workCall: CallSlot? = null

    /** The last deletion asked for: each waits for the one before, and work waits for the last. */
    private var chores: Job? = null

    private val main: CoroutineContext = scope.coroutineContext[ContinuationInterceptor] ?: io

    private val updateDir: File get() = File(cacheDir(), SelfUpdateNames.UPDATE_DIR)
    private val apk: File get() = File(updateDir, SelfUpdateNames.APK_NAME)

    // ---------------------------------------------------------------- the six calls

    /** Android lets this app install packages. */
    fun canInstall(): Boolean = permission.granted()

    /** "Get the update", Install, Try again. */
    fun start(u: AppOffer) {
        val s = state
        if (s is UpgradeState.AskingOwner && s.build == u.build) {
            installAgain()
            return
        }
        if (UpgradeSteps.working(s)) return
        if (s is UpgradeState.AskingOwner) {
            apply(Signal.Wave)
            putAway()
        }
        target = u
        apply(Signal.Begin(u.build, canInstall()))
        if (state is UpgradeState.Fetching) download(u.server)
    }

    /** The app is on screen again. */
    fun resumed() {
        val s = state
        val h = held
        when {
            s is UpgradeState.AwaitingLeave && canInstall() -> {
                apply(Signal.Permitted)
                if (state is UpgradeState.Fetching) download(target?.server)
            }
            s is UpgradeState.AskingOwner && !s.onScreen && h != null -> show(h)
        }
    }

    /** The person put the update away. */
    fun dismiss() {
        if (UpgradeSteps.working(state)) return
        apply(Signal.Wave)
        if (state == UpgradeState.Quiet) putAway()
    }

    /**
     * Puts everything away whatever the state, and leaves the state [UpgradeState.Quiet]. When the update is busy, its
     * cancelled work ends as `Broke(Offline)` and is then dismissed, both applied here before returning; otherwise it
     * is dismissed as [dismiss] would. Nothing from the cancelled work changes the state afterwards.
     */
    fun cleanUp() {
        cancelWork()
        if (UpgradeSteps.working(state)) apply(Signal.Broke(UpgradeTrouble.Offline))
        apply(Signal.Wave)
        putAway()
    }

    /**
     * The installer's answer: its [status] (one of [UpgradeRules]' installer status numbers, or another of Android's), its [message]
     * and, while it waits for the person, its [confirmation].
     */
    fun answer(status: Int, message: String?, confirmation: Confirmation?) {
        when (status) {
            UpgradeRules.ASKS_OWNER ->
                if (confirmation != null) {
                    // A confirmation for an update already put away belongs to an abandoned session: not shown.
                    if (state is UpgradeState.AskingOwner) {
                        held = confirmation
                        show(confirmation)
                    }
                } else {
                    held = null
                    apply(Signal.Broke(UpgradeTrouble.SetupBroke, message))
                }
            UpgradeRules.INSTALL_OK -> {
                apply(Signal.SetUp)
                putAway()
            }
            UpgradeRules.INSTALL_ABANDONED -> {
                held = null
                apply(Signal.Refused)
            }
            else -> {
                held = null
                apply(Signal.SetupBroke(status, message))
                chore { apk.delete() }
            }
        }
    }

    /** Waits until no work and no deletion is running (for tests). */
    internal suspend fun settle() {
        while (true) {
            val (w, c) = withContext(main) { work to chores }
            w?.join()
            c?.join()
            val same = withContext(main) { work === w && chores === c }
            if (same) return
        }
    }

    // ---------------------------------------------------------------- state

    private fun apply(e: Signal) {
        val before = state
        val after = UpgradeSteps.next(before, e)
        state = after
        if (after != before && e !is Signal.Advance) {
            val failure = (after as? UpgradeState.Broke)?.let { " (${it.trouble}${it.subline?.let { d -> ": $d" } ?: ""})" } ?: ""
            log("update: ${before.name()} -> ${after.name()}$failure")
        }
        onEvent(e, after)
    }

    private fun UpgradeState.name(): String = this::class.simpleName ?: toString()

    /**
     * Applies [e] on the main thread, from work running elsewhere; nothing when the work was cancelled. The check is made
     * on the main thread, where cancelling happens too, so a cancel can't slip in between the check and the change.
     */
    private suspend fun post(e: Signal) = withContext(main) {
        coroutineContext.ensureActive()
        apply(e)
    }

    // ---------------------------------------------------------------- the confirmation

    private fun show(h: Confirmation) {
        if (!screen.visible()) {
            apply(Signal.AskPending)
            return
        }
        val started = try {
            h.start()
            true
        } catch (e: Exception) {
            log("update: confirmation couldn't start: ${e.javaClass.simpleName}")
            false
        }
        apply(if (started) Signal.AskShown else Signal.AskPending)
    }

    /** Install again for the version already AskingOwner: the held confirmation, or a fresh session from the file. */
    private fun installAgain() {
        val h = held
        if (h != null) show(h) else launchWork { handOver() }
    }

    // ---------------------------------------------------------------- putting away

    private fun putAway() {
        val cancelled = work
        cancelWork()
        held = null
        target = null
        chore(after = cancelled) {
            abandonMine()
            updateDir.deleteRecursively()
        }
    }

    /** Runs [block] on [io] after every deletion asked for before it (and after the cancelled work [after] has stopped). */
    private fun chore(after: Job? = null, block: () -> Unit) {
        val before = chores
        chores = scope.launch(io) {
            after?.join()
            before?.join()
            try {
                block()
            } catch (e: Exception) {
                log("update: cleaning failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun abandonMine() {
        val ids = try {
            installer.mine()
        } catch (e: Exception) {
            emptyList()
        }
        for (id in ids) {
            try {
                installer.abandon(id)
            } catch (_: Exception) {
                // Not ours any more, or already gone.
            }
        }
    }

    // ---------------------------------------------------------------- work

    private fun cancelWork() {
        work?.cancel()
        workCall?.cancel()
        work = null
        workCall = null
    }

    /** Cancels the work before, then runs [block] on [io] once that work has stopped and every earlier deletion is done. */
    private fun launchWork(block: suspend (CallSlot) -> Unit) {
        val previous = work
        cancelWork()
        val choresBefore = chores
        val slot = CallSlot()
        workCall = slot
        work = scope.launch(io) {
            previous?.join()
            choresBefore?.join()
            block(slot)
        }
    }

    /** The one HTTP call a piece of work has open: cancelling it stops the call at once, even mid-read. */
    private class CallSlot {
        @Volatile private var call: Call? = null
        @Volatile private var cancelled = false

        fun hold(c: Call) {
            call = c
            if (cancelled) c.cancel()
        }

        fun cancel() {
            cancelled = true
            call?.cancel()
        }
    }

    /** The server the APK comes from: the offer's server while it is paired, else the one on screen. */
    private fun pairingFor(serverId: String?): Enrolment? {
        val named = serverId?.let { id -> servers.servers().firstOrNull { it.id == id } }
        return named?.pairing ?: servers.onScreen()
    }

    private fun download(serverId: String?) {
        val pairing = pairingFor(serverId)
        if (pairing == null) {
            log("update: no paired server to fetch from")
            apply(Signal.Broke(UpgradeTrouble.Offline))
            return
        }
        launchWork { slot ->
            if (!fetch(pairing, slot)) return@launchWork
            post(Signal.Fetched)
            val verdict = check(apk)
            if (verdict != PackageCheck.Fine) apk.delete()
            post(Signal.Vetted(verdict))
            if (verdict == PackageCheck.Fine) handOver()
        }
    }

    /** Downloads the APK into [apk]: true when the whole file is there; otherwise the failure is posted and nothing kept. */
    private suspend fun fetch(pairing: Enrolment, slot: CallSlot): Boolean {
        val dir = updateDir
        var part: File? = null
        try {
            val route = servers.route(pairing.address)
            // A plain GET of the route's own URL, through the route's client for big transfers: nothing else is added.
            val request = Request.Builder().url(UpgradeRules.fetchAddress(route.root)).get().build()
            val call = route.transfers.newCall(request)
            slot.hold(call)
            coroutineContext.ensureActive()
            call.execute().use { response ->
                UpgradeRules.httpTrouble(response.code)?.let { failure ->
                    log("update: server answered ${response.code}")
                    post(Signal.Broke(failure, "HTTP ${response.code}"))
                    return false
                }
                val body = response.body
                val size = body?.contentLength() ?: 0L
                if (body == null || size == 0L || response.code == 204 || response.code == 205) {
                    post(Signal.Broke(UpgradeTrouble.Offline, "No file in the answer"))
                    return false
                }
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Can't make ${dir.name}")
                // An older APK goes before new bytes arrive: whatever is kept afterwards is this download's.
                apk.takeIf { it.isFile }?.delete()
                part = File.createTempFile(SelfUpdateNames.PART_PREFIX, SelfUpdateNames.PART_SUFFIX, dir)
                var read = 0L
                var shown = 0L
                body.byteStream().use { input ->
                    part!!.outputStream().use { out ->
                        val buffer = ByteArray(BUFFER)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            read += n
                            if (size >= 0 && read > size) break
                            if (UpgradeRules.worthRedraw(shown, read, size)) {
                                shown = read
                                post(Signal.Advance(read, size))
                            }
                        }
                        out.flush()
                        out.fd.sync()
                    }
                }
                coroutineContext.ensureActive()
                if (read == 0L) {
                    post(Signal.Broke(UpgradeTrouble.Offline, "No file in the answer"))
                    return false
                }
                if (size >= 0 && read != size) {
                    log("update: got $read of $size bytes")
                    post(Signal.Broke(UpgradeTrouble.Offline, "Got $read of $size bytes"))
                    return false
                }
                val target = apk
                if (target.exists() && !target.delete() || !part!!.renameTo(target)) {
                    post(Signal.Broke(UpgradeTrouble.NoRoom, "Can't keep the download"))
                    return false
                }
                log("update: downloaded $read bytes over the ${route.category} route")
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            val failure = if (mentionsNoSpace(e)) UpgradeTrouble.NoRoom else UpgradeTrouble.Offline
            log("update: download failed: ${e.javaClass.simpleName}")
            post(Signal.Broke(failure, e.message))
            return false
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            log("update: download failed: ${e.javaClass.simpleName}")
            post(Signal.Broke(UpgradeTrouble.Offline, e.message))
            return false
        } finally {
            part?.delete()
        }
    }

    /** Android's reading of the archive against this app. */
    private fun check(file: File): PackageCheck {
        val facts = try {
            archives.read(file)
        } catch (e: Exception) {
            null
        }
        val installed = try {
            app.installedVersion()
        } catch (e: Exception) {
            null
        } ?: buildVersion.toLong()
        return UpgradeRules.vet(facts?.packageName, facts?.versionCode, app.packageName, installed)
    }

    /** Hands the downloaded file to the installer: one fresh session, written whole, synced, marked, committed. */
    private suspend fun handOver() {
        abandonMine()
        val file = apk
        if (!file.isFile) {
            post(Signal.Broke(UpgradeTrouble.SetupBroke, "The downloaded update is gone"))
            return
        }
        var id: Int? = null
        try {
            val size = file.length()
            val session = installer.create(SessionSpec(appPackage = app.packageName, size = size))
            id = session
            installer.write(session, SelfUpdateNames.APK_NAME, size) { out -> file.inputStream().use { it.copyTo(out, BUFFER) } }
            coroutineContext.ensureActive()
            mark.store(buildVersion)
            installer.commit(session)
            log("update: handed to the installer")
        } catch (e: CancellationException) {
            id?.let { abandonQuietly(it) }
            throw e
        } catch (e: Exception) {
            id?.let { abandonQuietly(it) }
            val failure = if (e is IOException && e.mentions("ENOSPC")) UpgradeTrouble.NoRoom else UpgradeTrouble.SetupBroke
            log("update: hand-over failed: ${e.javaClass.simpleName}")
            post(Signal.Broke(failure, e.message))
        }
    }

    private fun abandonQuietly(id: Int) {
        try {
            installer.abandon(id)
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val BUFFER = 64 * 1024

        fun Throwable.mentions(text: String): Boolean {
            var t: Throwable? = this
            var depth = 0
            while (t != null && depth < 8) {
                if (t.message?.contains(text, ignoreCase = true) == true) return true
                t = t.cause
                depth++
            }
            return false
        }

        fun mentionsNoSpace(e: IOException): Boolean = e.mentions("ENOSPC") || e.mentions("no space")
    }
}

/**
 * After the app was replaced: takes (reads and removes) the hand-over [mark], and posts the "updated" [notice] only when a
 * value was stored, it is below [buildVersion], the app can post and the owner's switches let it through. True when posted.
 */
fun announceReplacement(mark: HandOverMark, notice: UpdatedNotice, buildVersion: Int): Boolean {
    val from = mark.take() ?: return false
    if (from >= buildVersion) return false
    if (!notice.canPost()) return false
    if (!notice.allowed()) return false
    return try {
        notice.post()
        true
    } catch (_: Exception) {
        false
    }
}

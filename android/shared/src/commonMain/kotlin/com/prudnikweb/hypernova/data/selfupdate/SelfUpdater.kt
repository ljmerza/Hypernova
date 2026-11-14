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
import com.prudnikweb.hypernova.data.AppUpdate
import com.prudnikweb.hypernova.data.ArchiveVerdict
import com.prudnikweb.hypernova.data.Pairing
import com.prudnikweb.hypernova.data.UpdateFailure
import com.prudnikweb.hypernova.data.UpdateFlow
import com.prudnikweb.hypernova.data.UpdateFlow.Event
import com.prudnikweb.hypernova.data.UpdatePolicy
import com.prudnikweb.hypernova.data.UpdateState
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * The app's self-update: downloads the APK from a paired server, checks it, hands it to the installer and follows its answers.
 *
 * Every public function is called on the main thread ([scope]'s dispatcher); every event is applied there too, through
 * [UpdateFlow.next]. Network, file and installer work runs on [io]. Deleting runs on [io] too, one deletion after another,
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
    private val onEvent: (Event, UpdateState) -> Unit = { _, _ -> },
) {
    /** Where the update stands (Compose state). */
    var state: UpdateState by mutableStateOf(UpdateState.Idle)
        private set

    /** The offer the update is for, or null (Compose state). */
    var target: AppUpdate? by mutableStateOf(null)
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
    fun start(u: AppUpdate) {
        val s = state
        if (s is UpdateState.Confirming && s.versionCode == u.versionCode) {
            installAgain()
            return
        }
        if (UpdateFlow.busy(s)) return
        if (s is UpdateState.Confirming) {
            apply(Event.Dismiss)
            putAway()
        }
        target = u
        apply(Event.Start(u.versionCode, canInstall()))
        if (state is UpdateState.Downloading) download(u.server)
    }

    /** The app is on screen again. */
    fun resumed() {
        val s = state
        val h = held
        when {
            s is UpdateState.NeedsPermission && canInstall() -> {
                apply(Event.Allowed)
                if (state is UpdateState.Downloading) download(target?.server)
            }
            s is UpdateState.Confirming && !s.shown && h != null -> show(h)
        }
    }

    /** The person put the update away. */
    fun dismiss() {
        if (UpdateFlow.busy(state)) return
        apply(Event.Dismiss)
        if (state == UpdateState.Idle) putAway()
    }

    /**
     * Puts everything away whatever the state, and leaves the state [UpdateState.Idle]. When the update is busy, its
     * cancelled work ends as `Failed(Network)` and is then dismissed, both applied here before returning; otherwise it
     * is dismissed as [dismiss] would. Nothing from the cancelled work changes the state afterwards.
     */
    fun cleanUp() {
        cancelWork()
        if (UpdateFlow.busy(state)) apply(Event.Failed(UpdateFailure.Network))
        apply(Event.Dismiss)
        putAway()
    }

    /**
     * The installer's answer: its [status] (one of [UpdatePolicy]'s `STATUS_*`, or another of Android's), its [message]
     * and, while it waits for the person, its [confirmation].
     */
    fun answer(status: Int, message: String?, confirmation: Confirmation?) {
        when (status) {
            UpdatePolicy.STATUS_PENDING_USER_ACTION ->
                if (confirmation != null) {
                    // A confirmation for an update already put away belongs to an abandoned session: not shown.
                    if (state is UpdateState.Confirming) {
                        held = confirmation
                        show(confirmation)
                    }
                } else {
                    held = null
                    apply(Event.Failed(UpdateFailure.Install, message))
                }
            UpdatePolicy.STATUS_SUCCESS -> {
                apply(Event.Installed)
                putAway()
            }
            UpdatePolicy.STATUS_FAILURE_ABORTED -> {
                held = null
                apply(Event.Declined)
            }
            else -> {
                held = null
                apply(Event.InstallFailed(status, message))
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

    private fun apply(e: Event) {
        val before = state
        val after = UpdateFlow.next(before, e)
        state = after
        if (after != before && e !is Event.Progress) {
            val failure = (after as? UpdateState.Failed)?.let { " (${it.failure}${it.detail?.let { d -> ": $d" } ?: ""})" } ?: ""
            log("update: ${before.name()} -> ${after.name()}$failure")
        }
        onEvent(e, after)
    }

    private fun UpdateState.name(): String = this::class.simpleName ?: toString()

    /**
     * Applies [e] on the main thread, from work running elsewhere; nothing when the work was cancelled. The check is made
     * on the main thread, where cancelling happens too, so a cancel can't slip in between the check and the change.
     */
    private suspend fun post(e: Event) = withContext(main) {
        coroutineContext.ensureActive()
        apply(e)
    }

    // ---------------------------------------------------------------- the confirmation

    private fun show(h: Confirmation) {
        if (!screen.visible()) {
            apply(Event.ConfirmWaiting)
            return
        }
        val started = try {
            h.start()
            true
        } catch (e: Exception) {
            log("update: confirmation couldn't start: ${e.javaClass.simpleName}")
            false
        }
        apply(if (started) Event.ConfirmShown else Event.ConfirmWaiting)
    }

    /** Install again for the version already Confirming: the held confirmation, or a fresh session from the file. */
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
    private fun pairingFor(serverId: String?): Pairing? {
        val named = serverId?.let { id -> servers.servers().firstOrNull { it.id == id } }
        return named?.pairing ?: servers.onScreen()
    }

    private fun download(serverId: String?) {
        val pairing = pairingFor(serverId)
        if (pairing == null) {
            log("update: no paired server to fetch from")
            apply(Event.Failed(UpdateFailure.Network))
            return
        }
        launchWork { slot ->
            if (!fetch(pairing, slot)) return@launchWork
            post(Event.Downloaded)
            val verdict = check(apk)
            if (verdict != ArchiveVerdict.Ok) apk.delete()
            post(Event.Checked(verdict))
            if (verdict == ArchiveVerdict.Ok) handOver()
        }
    }

    /** Downloads the APK into [apk]: true when the whole file is there; otherwise the failure is posted and nothing kept. */
    private suspend fun fetch(pairing: Pairing, slot: CallSlot): Boolean {
        val dir = updateDir
        var part: File? = null
        try {
            val route = servers.route(pairing.baseUrl)
            // A plain GET of the route's own URL, through the route's client for big transfers: nothing else is added.
            val request = Request.Builder().url(UpdatePolicy.apkUrl(route.base)).get().build()
            val call = route.uploads.newCall(request)
            slot.hold(call)
            coroutineContext.ensureActive()
            call.execute().use { response ->
                UpdatePolicy.httpFailure(response.code)?.let { failure ->
                    log("update: server answered ${response.code}")
                    post(Event.Failed(failure, "HTTP ${response.code}"))
                    return false
                }
                val body = response.body
                val size = body?.contentLength() ?: 0L
                if (body == null || size == 0L || response.code == 204 || response.code == 205) {
                    post(Event.Failed(UpdateFailure.Network, "No file in the answer"))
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
                            if (UpdatePolicy.progressWorthShowing(shown, read, size)) {
                                shown = read
                                post(Event.Progress(read, size))
                            }
                        }
                        out.flush()
                        out.fd.sync()
                    }
                }
                coroutineContext.ensureActive()
                if (read == 0L) {
                    post(Event.Failed(UpdateFailure.Network, "No file in the answer"))
                    return false
                }
                if (size >= 0 && read != size) {
                    log("update: got $read of $size bytes")
                    post(Event.Failed(UpdateFailure.Network, "Got $read of $size bytes"))
                    return false
                }
                val target = apk
                if (target.exists() && !target.delete() || !part!!.renameTo(target)) {
                    post(Event.Failed(UpdateFailure.Storage, "Can't keep the download"))
                    return false
                }
                log("update: downloaded $read bytes over the ${route.kind} route")
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            val failure = if (mentionsNoSpace(e)) UpdateFailure.Storage else UpdateFailure.Network
            log("update: download failed: ${e.javaClass.simpleName}")
            post(Event.Failed(failure, e.message))
            return false
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            log("update: download failed: ${e.javaClass.simpleName}")
            post(Event.Failed(UpdateFailure.Network, e.message))
            return false
        } finally {
            part?.delete()
        }
    }

    /** Android's reading of the archive against this app. */
    private fun check(file: File): ArchiveVerdict {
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
        return UpdatePolicy.verify(facts?.packageName, facts?.versionCode, app.packageName, installed)
    }

    /** Hands the downloaded file to the installer: one fresh session, written whole, synced, marked, committed. */
    private suspend fun handOver() {
        abandonMine()
        val file = apk
        if (!file.isFile) {
            post(Event.Failed(UpdateFailure.Install, "The downloaded update is gone"))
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
            val failure = if (e is IOException && e.mentions("ENOSPC")) UpdateFailure.Storage else UpdateFailure.Install
            log("update: hand-over failed: ${e.javaClass.simpleName}")
            post(Event.Failed(failure, e.message))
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

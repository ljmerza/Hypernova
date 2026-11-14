// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import java.math.BigInteger

// The phone app's own update, with nothing of Android in it.
//
// Layout of this file:
//  1. UpdateState      — where the in-app update is right now.
//  2. UpdateFailure    — why it stopped, as a reason the app can explain.
//  3. ArchiveVerdict   — what the downloaded archive turned out to be.
//  4. UpdatePolicy     — the pure rules: download URLs, the archive check, Android's installer
//                        statuses, HTTP answers and when a progress step is worth redrawing.
//  5. AboutUpdate      — the row Settings → About shows while a paired server offers a newer app.
//  6. UpdateFlow       — the update's steps as a pure state machine (`next`).
//
// The host's Android code downloads and installs; it calls into this file at every step.

/** Where the in-app update is. Every state but [Idle] carries the `versionCode` it is for. */
@Immutable
sealed interface UpdateState {
    /** Nothing under way. */
    data object Idle : UpdateState

    /** Android must first let the app install apps ("Install unknown apps"); the person is asked once. */
    data class NeedsPermission(val versionCode: Int) : UpdateState

    /** [read] of [total] bytes so far; [total] is -1 while the server hasn't said the size. */
    data class Downloading(val versionCode: Int, val read: Long, val total: Long) : UpdateState {
        /** `read / total` kept within 0..1 when the size is known (`total` > 0); null otherwise. */
        val fraction: Float?
            get() = if (total > 0) (read.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat() else null
    }

    /** The archive is downloaded and is being checked: is it this app, and newer? */
    data class Checking(val versionCode: Int) : UpdateState

    /** Checked and handed to Android: its "Update this app?" dialog is up ([shown]) or waits for a tap on Install. */
    data class Confirming(val versionCode: Int, val shown: Boolean) : UpdateState

    /** Stopped with a [failure] the app can explain; [detail] is Android's own message where there is one. */
    data class Failed(val versionCode: Int, val failure: UpdateFailure, val detail: String? = null) : UpdateState
}

/** Why an update stopped. */
enum class UpdateFailure {
    /** The download broke off, or the server answered with an error. */
    Network,

    /** The server has no APK to hand out (HTTP 404). */
    Missing,

    /** Not an APK Android can read. */
    Damaged,

    /** An APK, but another app's. */
    OtherApp,

    /** This app, but not newer than the one installed. */
    NotNewer,

    /** Not enough room on the phone. */
    Storage,

    /** Signed with another key than the installed app: Android refuses it (the update's integrity check). */
    OtherKey,

    /** Android, or a policy on the phone, blocked the install. */
    Blocked,

    /** Android couldn't install it for another reason. */
    Install,
}

/** What a downloaded archive is, before it is handed to Android. */
enum class ArchiveVerdict { Ok, Unreadable, OtherApp, NotNewer }

/** The update's pure rules. */
object UpdatePolicy {
    /** Where a server hands out the APK. */
    const val APK_PATH = "/download/android/Hypernova.apk"

    /** The server's download page, for a browser. */
    const val PAGE_PATH = "/download/android"

    /** The APK on the route the app uses right now: [routeBase] without trailing `/`, then [APK_PATH]. */
    fun apkUrl(routeBase: String): String = routeBase.trimEnd('/') + APK_PATH

    /**
     * The server's download page where a browser outside the app could open it: only an `https` URL whose
     * host is a name (a browser checks a real certificate there). An address host carries the server's own
     * certificate, which only the app pins; plain `http` and non-URLs give null too.
     */
    fun browserPage(pairedBase: String): String? {
        val origin = RoutePolicy.originOf(pairedBase) ?: return null
        if (origin.scheme != "https") return null
        if (isAddress(origin.host)) return null
        // originOf ignores surrounding whitespace, so the page is built from the same trimmed text.
        return pairedBase.trim().trimEnd('/') + PAGE_PATH
    }

    /**
     * True when [host] is not empty and is either only ASCII digits and `.` (an IPv4 literal, or anything
     * that looks like one) or contains a `:` (an IPv6 literal, without brackets).
     */
    fun isAddress(host: String): Boolean {
        if (host.isEmpty()) return false
        if (host.contains(':')) return true
        return host.all { it in '0'..'9' || it == '.' }
    }

    /**
     * What the downloaded archive is: [Unreadable][ArchiveVerdict.Unreadable] when Android couldn't read its
     * package or version, [OtherApp][ArchiveVerdict.OtherApp] when it isn't [mine],
     * [NotNewer][ArchiveVerdict.NotNewer] when its version isn't above [installed], else [Ok][ArchiveVerdict.Ok].
     * A different signing key isn't checked here: Android refuses it at install time.
     */
    fun verify(archivePackage: String?, archiveVersion: Long?, mine: String, installed: Long): ArchiveVerdict = when {
        archivePackage == null || archiveVersion == null -> ArchiveVerdict.Unreadable
        archivePackage != mine -> ArchiveVerdict.OtherApp
        archiveVersion <= installed -> ArchiveVerdict.NotNewer
        else -> ArchiveVerdict.Ok
    }

    // Android's PackageInstaller statuses, as plain numbers so this file runs on a JVM.
    const val STATUS_PENDING_USER_ACTION = -1
    const val STATUS_SUCCESS = 0
    const val STATUS_FAILURE_BLOCKED = 2
    const val STATUS_FAILURE_ABORTED = 3
    const val STATUS_FAILURE_INVALID = 4
    const val STATUS_FAILURE_CONFLICT = 5
    const val STATUS_FAILURE_STORAGE = 6
    const val STATUS_FAILURE_INCOMPATIBLE = 7

    /**
     * Android's failed install as a reason. A signature mismatch arrives as a conflict, so the message
     * decides that one (ignoring case, a null message read as empty).
     */
    fun installFailure(status: Int, message: String?): UpdateFailure {
        val text = message ?: ""
        return when {
            text.contains("UPDATE_INCOMPATIBLE", ignoreCase = true) ||
                text.contains("signature", ignoreCase = true) -> UpdateFailure.OtherKey
            status == STATUS_FAILURE_STORAGE -> UpdateFailure.Storage
            status == STATUS_FAILURE_INVALID -> UpdateFailure.Damaged
            status == STATUS_FAILURE_BLOCKED -> UpdateFailure.Blocked
            status == STATUS_FAILURE_INCOMPATIBLE && text.contains("DOWNGRADE", ignoreCase = true) -> UpdateFailure.NotNewer
            else -> UpdateFailure.Install
        }
    }

    /** An HTTP status as a reason: null for 2xx, [Missing][UpdateFailure.Missing] for 404, else [Network][UpdateFailure.Network]. */
    fun httpFailure(code: Int): UpdateFailure? = when (code) {
        in 200..299 -> null
        404 -> UpdateFailure.Missing
        else -> UpdateFailure.Network
    }

    private const val UNKNOWN_SIZE_STEP = 256L * 1024L

    /**
     * Whether a download's progress is worth redrawing, [lastShown] being the byte count last drawn:
     * with the size unknown, every 256 KiB; at or past the end, always; otherwise when the whole
     * percentage (rounded down, in whole numbers) has grown.
     */
    fun progressWorthShowing(lastShown: Long, read: Long, total: Long): Boolean {
        if (total <= 0) {
            // read - lastShown >= 256 KiB, written so that nothing overflows.
            if (lastShown > Long.MAX_VALUE - UNKNOWN_SIZE_STEP) return false
            return read >= lastShown + UNKNOWN_SIZE_STEP
        }
        if (read >= total) return true
        return percentOf(read, total) > percentOf(lastShown, total)
    }

    /** floor(bytes * 100 / total) for total > 0, without overflow (clamped to Long's range at the extremes). */
    private fun percentOf(bytes: Long, total: Long): Long {
        val limit = Long.MAX_VALUE / 100
        return if (bytes in -limit..limit) {
            Math.floorDiv(bytes * 100, total)
        } else {
            val big = BigInteger.valueOf(bytes).multiply(BigInteger.valueOf(100))
            val (q, r) = big.divideAndRemainder(BigInteger.valueOf(total)).let { it[0] to it[1] }
            // BigInteger division truncates toward zero; round down for negatives.
            val floored = if (r.signum() < 0) q.subtract(BigInteger.ONE) else q
            // Only order matters to the caller; clamping to Long keeps it for every real input.
            floored.max(BigInteger.valueOf(Long.MIN_VALUE)).min(BigInteger.valueOf(Long.MAX_VALUE)).toLong()
        }
    }
}

/**
 * Settings → About's update row: there only while a paired server offers a newer app ([update]), and
 * following the update's steps for that version.
 */
@Immutable
data class AboutUpdate(
    val update: AppUpdate,
    val step: Step,
    val fraction: Float? = null,
    val failure: UpdateFailure? = null,
) {
    enum class Step { Offered, NeedsPermission, Downloading, Checking, Confirming, Failed }
    enum class Action { Update, Allow, Install, TryAgain }

    /** What the row's one button does; null while a bar shows how far (downloading, checking). */
    val action: Action?
        get() = when (step) {
            Step.Offered -> Action.Update
            Step.NeedsPermission -> Action.Allow
            Step.Downloading, Step.Checking -> null
            Step.Confirming -> Action.Install
            Step.Failed -> Action.TryAgain
        }

    /** The offer's version name, or null when it is blank (the row then names the build instead). */
    val versionName: String?
        get() = update.versionName.takeIf { it.isNotBlank() }

    companion object {
        /** Of the non-null [offers], the one with the highest versionCode; the first of them on a tie. */
        fun newest(offers: List<AppUpdate?>): AppUpdate? {
            var best: AppUpdate? = null
            for (offer in offers) {
                if (offer == null) continue
                if (best == null || offer.versionCode > best.versionCode) best = offer
            }
            return best
        }

        /**
         * The row for [offer] (null when there is none). [state] counts only when [target], the offer it is
         * for, has [offer]'s versionCode; a state for another version reads as Idle, so the row starts afresh.
         */
        fun of(offer: AppUpdate?, state: UpdateState, target: AppUpdate?): AboutUpdate? {
            if (offer == null) return null
            val effective = if (target != null && target.versionCode == offer.versionCode) state else UpdateState.Idle
            return when (effective) {
                UpdateState.Idle -> AboutUpdate(offer, Step.Offered)
                is UpdateState.NeedsPermission -> AboutUpdate(offer, Step.NeedsPermission)
                is UpdateState.Downloading -> AboutUpdate(offer, Step.Downloading, fraction = effective.fraction)
                is UpdateState.Checking -> AboutUpdate(offer, Step.Checking, fraction = 1f)
                is UpdateState.Confirming -> AboutUpdate(offer, Step.Confirming)
                is UpdateState.Failed -> AboutUpdate(offer, Step.Failed, failure = effective.failure)
            }
        }
    }
}

/** The update's steps as a pure function of state and event. */
object UpdateFlow {
    sealed interface Event {
        /** "Get the update", Install or Try again for version [versionCode]; [canInstall]: installs already allowed. */
        data class Start(val versionCode: Int, val canInstall: Boolean) : Event

        /** Back from Android's settings page with installs allowed. */
        data object Allowed : Event

        /** Bytes so far. */
        data class Progress(val read: Long, val total: Long) : Event

        /** The whole file is here. */
        data object Downloaded : Event

        /** The archive was read. */
        data class Checked(val verdict: ArchiveVerdict) : Event

        /** Android's dialog is on screen. */
        data object ConfirmShown : Event

        /** Android's dialog couldn't show (the app wasn't on screen): it waits for a tap on Install. */
        data object ConfirmWaiting : Event

        /** The person said no in Android's dialog: the file stays, and Install asks again. */
        data object Declined : Event

        /** Android's installer reported a failure. */
        data class InstallFailed(val status: Int, val message: String?) : Event

        /** Done. */
        data object Installed : Event

        /** Something broke along the way. */
        data class Failed(val failure: UpdateFailure, val detail: String? = null) : Event

        /** The person put it away. */
        data object Dismiss : Event
    }

    /** True while downloading or checking: a second Start does nothing then, and it can't be dismissed. */
    fun busy(s: UpdateState): Boolean = s is UpdateState.Downloading || s is UpdateState.Checking

    /** The state after [e] in [s]; wherever nothing changes the result is [s] itself. */
    fun next(s: UpdateState, e: UpdateFlow.Event): UpdateState = when (e) {
        is Event.Start -> when (s) {
            is UpdateState.Downloading, is UpdateState.Checking, is UpdateState.Confirming -> s
            UpdateState.Idle, is UpdateState.NeedsPermission, is UpdateState.Failed ->
                if (e.canInstall) UpdateState.Downloading(e.versionCode, 0, -1) else UpdateState.NeedsPermission(e.versionCode)
        }

        Event.Allowed ->
            if (s is UpdateState.NeedsPermission) UpdateState.Downloading(s.versionCode, 0, -1) else s

        is Event.Progress ->
            if (s is UpdateState.Downloading) UpdateState.Downloading(s.versionCode, e.read, e.total) else s

        Event.Downloaded ->
            if (s is UpdateState.Downloading) UpdateState.Checking(s.versionCode) else s

        is Event.Checked ->
            if (s is UpdateState.Checking) {
                when (e.verdict) {
                    ArchiveVerdict.Ok -> UpdateState.Confirming(s.versionCode, shown = false)
                    ArchiveVerdict.Unreadable -> UpdateState.Failed(s.versionCode, UpdateFailure.Damaged)
                    ArchiveVerdict.OtherApp -> UpdateState.Failed(s.versionCode, UpdateFailure.OtherApp)
                    ArchiveVerdict.NotNewer -> UpdateState.Failed(s.versionCode, UpdateFailure.NotNewer)
                }
            } else {
                s
            }

        Event.ConfirmShown ->
            if (s is UpdateState.Confirming) UpdateState.Confirming(s.versionCode, shown = true) else s

        Event.ConfirmWaiting, Event.Declined ->
            if (s is UpdateState.Confirming) UpdateState.Confirming(s.versionCode, shown = false) else s

        is Event.InstallFailed ->
            if (s is UpdateState.Confirming) {
                UpdateState.Failed(s.versionCode, UpdatePolicy.installFailure(e.status, e.message), e.message)
            } else {
                s
            }

        Event.Installed -> UpdateState.Idle

        is Event.Failed -> when (s) {
            is UpdateState.NeedsPermission -> UpdateState.Failed(s.versionCode, e.failure, e.detail)
            is UpdateState.Downloading -> UpdateState.Failed(s.versionCode, e.failure, e.detail)
            is UpdateState.Checking -> UpdateState.Failed(s.versionCode, e.failure, e.detail)
            is UpdateState.Confirming -> UpdateState.Failed(s.versionCode, e.failure, e.detail)
            UpdateState.Idle, is UpdateState.Failed -> s
        }

        Event.Dismiss ->
            if (busy(s)) s else UpdateState.Idle
    }
}

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import java.math.BigInteger

// Where a self-update is: the download, the check of the file, and Android's install dialog.
@Immutable
sealed interface UpdateState {
    data object Idle : UpdateState
    data class NeedsPermission(val versionCode: Int) : UpdateState
    data class Downloading(val versionCode: Int, val read: Long, val total: Long) : UpdateState {
        val fraction: Float?
            get() = if (total > 0) (read.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat() else null
    }
    data class Checking(val versionCode: Int) : UpdateState
    data class Confirming(val versionCode: Int, val shown: Boolean) : UpdateState
    data class Failed(val versionCode: Int, val failure: UpdateFailure, val detail: String? = null) : UpdateState
}

enum class UpdateFailure { Network, Missing, Damaged, OtherApp, NotNewer, Storage, OtherKey, Blocked, Install }

enum class ArchiveVerdict { Ok, Unreadable, OtherApp, NotNewer }

object UpdatePolicy {
    const val APK_PATH = "/download/android/Hypernova.apk"
    const val PAGE_PATH = "/download/android"

    private const val UNKNOWN_SIZE_STEP = 256L * 1024L

    fun apkUrl(routeBase: String): String = routeBase.trimEnd('/') + APK_PATH

    fun browserPage(pairedBase: String): String? {
        val origin = RoutePolicy.originOf(pairedBase) ?: return null
        if (origin.scheme != "https" || isAddress(origin.host)) return null
        return pairedBase.trim().trimEnd('/') + PAGE_PATH
    }

    fun isAddress(host: String): Boolean =
        host.isNotEmpty() && (':' in host || host.all { it == '.' || it in '0'..'9' })

    fun verify(archivePackage: String?, archiveVersion: Long?, mine: String, installed: Long): ArchiveVerdict = when {
        archivePackage == null || archiveVersion == null -> ArchiveVerdict.Unreadable
        archivePackage != mine -> ArchiveVerdict.OtherApp
        archiveVersion <= installed -> ArchiveVerdict.NotNewer
        else -> ArchiveVerdict.Ok
    }

    const val STATUS_PENDING_USER_ACTION = -1
    const val STATUS_SUCCESS = 0
    const val STATUS_FAILURE_BLOCKED = 2
    const val STATUS_FAILURE_ABORTED = 3
    const val STATUS_FAILURE_INVALID = 4
    const val STATUS_FAILURE_CONFLICT = 5
    const val STATUS_FAILURE_STORAGE = 6
    const val STATUS_FAILURE_INCOMPATIBLE = 7

    fun installFailure(status: Int, message: String?): UpdateFailure {
        val text = message.orEmpty().lowercase()
        return when {
            "update_incompatible" in text || "signature" in text -> UpdateFailure.OtherKey
            status == STATUS_FAILURE_STORAGE -> UpdateFailure.Storage
            status == STATUS_FAILURE_INVALID -> UpdateFailure.Damaged
            status == STATUS_FAILURE_BLOCKED -> UpdateFailure.Blocked
            status == STATUS_FAILURE_INCOMPATIBLE && "downgrade" in text -> UpdateFailure.NotNewer
            else -> UpdateFailure.Install
        }
    }

    fun httpFailure(code: Int): UpdateFailure? = when (code) {
        in 200..299 -> null
        404 -> UpdateFailure.Missing
        else -> UpdateFailure.Network
    }

    fun progressWorthShowing(lastShown: Long, read: Long, total: Long): Boolean {
        // Negative byte counts are read as nothing yet, so both counts are 0..Long.MAX_VALUE from here on.
        val last = lastShown.coerceAtLeast(0)
        val now = read.coerceAtLeast(0)
        if (total <= 0) return now >= last && now - last >= UNKNOWN_SIZE_STEP
        if (read >= total) return true
        return percent(now, total) > percent(last, total)
    }

    // Whole percent of total that bytes makes, rounded down; bytes and total are not negative, total above 0.
    private fun percent(bytes: Long, total: Long): Long {
        if (bytes >= total) return 100
        // bytes < total, so 100 * bytes fits whenever 100 * total does.
        if (total <= Long.MAX_VALUE / 100) return bytes * 100 / total
        return BigInteger.valueOf(bytes).multiply(HUNDRED).divide(BigInteger.valueOf(total)).toLong()
    }

    private val HUNDRED: BigInteger = BigInteger.valueOf(100)
}

@Immutable
data class AboutUpdate(
    val update: AppUpdate,
    val step: Step,
    val fraction: Float? = null,
    val failure: UpdateFailure? = null,
) {
    enum class Step { Offered, NeedsPermission, Downloading, Checking, Confirming, Failed }
    enum class Action { Update, Allow, Install, TryAgain }

    val action: Action?
        get() = when (step) {
            Step.Offered -> Action.Update
            Step.NeedsPermission -> Action.Allow
            Step.Downloading, Step.Checking -> null
            Step.Confirming -> Action.Install
            Step.Failed -> Action.TryAgain
        }

    val versionName: String? get() = update.versionName.takeIf { it.isNotBlank() }

    companion object {
        fun newest(offers: List<AppUpdate?>): AppUpdate? {
            var best: AppUpdate? = null
            for (offer in offers) {
                if (offer != null && (best == null || offer.versionCode > best.versionCode)) best = offer
            }
            return best
        }

        fun of(offer: AppUpdate?, state: UpdateState, target: AppUpdate?): AboutUpdate? {
            if (offer == null) return null
            val applying = if (target != null && target.versionCode == offer.versionCode) state else UpdateState.Idle
            return when (applying) {
                UpdateState.Idle -> AboutUpdate(offer, Step.Offered)
                is UpdateState.NeedsPermission -> AboutUpdate(offer, Step.NeedsPermission)
                is UpdateState.Downloading -> AboutUpdate(offer, Step.Downloading, fraction = applying.fraction)
                is UpdateState.Checking -> AboutUpdate(offer, Step.Checking, fraction = 1f)
                is UpdateState.Confirming -> AboutUpdate(offer, Step.Confirming)
                is UpdateState.Failed -> AboutUpdate(offer, Step.Failed, failure = applying.failure)
            }
        }
    }
}

object UpdateFlow {
    sealed interface Event {
        data class Start(val versionCode: Int, val canInstall: Boolean) : Event
        data object Allowed : Event
        data class Progress(val read: Long, val total: Long) : Event
        data object Downloaded : Event
        data class Checked(val verdict: ArchiveVerdict) : Event
        data object ConfirmShown : Event
        data object ConfirmWaiting : Event
        data object Declined : Event
        data class InstallFailed(val status: Int, val message: String?) : Event
        data object Installed : Event
        data class Failed(val failure: UpdateFailure, val detail: String? = null) : Event
        data object Dismiss : Event
    }

    fun busy(s: UpdateState): Boolean = s is UpdateState.Downloading || s is UpdateState.Checking

    fun next(s: UpdateState, e: UpdateFlow.Event): UpdateState = when (e) {
        is Event.Start -> when (s) {
            UpdateState.Idle, is UpdateState.NeedsPermission, is UpdateState.Failed ->
                if (e.canInstall) UpdateState.Downloading(e.versionCode, 0, -1) else UpdateState.NeedsPermission(e.versionCode)
            is UpdateState.Downloading, is UpdateState.Checking, is UpdateState.Confirming -> s
        }
        Event.Allowed -> if (s is UpdateState.NeedsPermission) UpdateState.Downloading(s.versionCode, 0, -1) else s
        is Event.Progress -> if (s is UpdateState.Downloading) UpdateState.Downloading(s.versionCode, e.read, e.total) else s
        Event.Downloaded -> if (s is UpdateState.Downloading) UpdateState.Checking(s.versionCode) else s
        is Event.Checked -> if (s is UpdateState.Checking) checked(s.versionCode, e.verdict) else s
        Event.ConfirmShown -> if (s is UpdateState.Confirming) UpdateState.Confirming(s.versionCode, true) else s
        Event.ConfirmWaiting, Event.Declined ->
            if (s is UpdateState.Confirming) UpdateState.Confirming(s.versionCode, false) else s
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
        Event.Dismiss -> if (busy(s)) s else UpdateState.Idle
    }

    private fun checked(v: Int, verdict: ArchiveVerdict): UpdateState = when (verdict) {
        ArchiveVerdict.Ok -> UpdateState.Confirming(v, false)
        ArchiveVerdict.Unreadable -> UpdateState.Failed(v, UpdateFailure.Damaged)
        ArchiveVerdict.OtherApp -> UpdateState.Failed(v, UpdateFailure.OtherApp)
        ArchiveVerdict.NotNewer -> UpdateState.Failed(v, UpdateFailure.NotNewer)
    }
}

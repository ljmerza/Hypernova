// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable

/** Where a self-upgrade currently stands. */
@Immutable
sealed interface UpgradeState {
    data object Quiet : UpgradeState

    data class AwaitingLeave(val build: Int) : UpgradeState

    data class Fetching(val build: Int, val got: Long, val count: Long) : UpgradeState {
        /** Fraction arrived in 0..1, or null while the size is unknown. */
        val share: Float?
            get() {
                if (count <= 0L) return null
                val clamped = got.coerceIn(0L, count)
                return (clamped.toDouble() / count.toDouble()).toFloat().coerceIn(0f, 1f)
            }
    }

    data class Verifying(val build: Int) : UpgradeState

    data class AskingOwner(val build: Int, val onScreen: Boolean) : UpgradeState

    data class Broke(val build: Int, val trouble: UpgradeTrouble, val subline: String? = null) : UpgradeState
}

enum class UpgradeTrouble { Offline, Absent, Corrupt, ForeignApp, NotLater, NoRoom, ForeignKey, Forbidden, SetupBroke }

enum class PackageCheck { Fine, Garbled, ForeignApp, NotLater }

object UpgradeRules {
    const val DOWNLOAD_FILE: String = "/download/android/Hypernova.apk"
    const val DOWNLOAD_PAGE: String = "/download/android"

    const val ASKS_OWNER: Int = -1
    const val INSTALL_OK: Int = 0
    const val INSTALL_FORBIDDEN: Int = 2
    const val INSTALL_ABANDONED: Int = 3
    const val INSTALL_UNUSABLE: Int = 4
    const val INSTALL_CLASH: Int = 5
    const val INSTALL_NO_ROOM: Int = 6
    const val INSTALL_UNFIT: Int = 7

    // Without a known size the bar moves once per this many bytes.
    private const val UNSIZED_STEP: Long = 262_144L

    fun fetchAddress(routeBase: String): String = routeBase.trimEnd('/') + DOWNLOAD_FILE

    fun pageForBrowser(pairedBase: String): String? {
        val site = LaneRules.siteOf(pairedBase) ?: return null
        if (site.protocol != "https") return null
        if (isIp(site.hostname)) return null
        return pairedBase.trim().trimEnd('/') + DOWNLOAD_PAGE
    }

    fun isIp(host: String): Boolean {
        if (host.isEmpty()) return false
        if (host.indexOf(':') >= 0) return true
        return host.all { it in '0'..'9' || it == '.' }
    }

    fun vet(archivePackage: String?, archiveVersion: Long?, mine: String, installed: Long): PackageCheck = when {
        archivePackage == null || archiveVersion == null -> PackageCheck.Garbled
        archivePackage != mine -> PackageCheck.ForeignApp
        archiveVersion <= installed -> PackageCheck.NotLater
        else -> PackageCheck.Fine
    }

    fun setupTrouble(status: Int, message: String?): UpgradeTrouble {
        val text = message ?: ""
        return when {
            text.contains("UPDATE_INCOMPATIBLE", ignoreCase = true) ||
                text.contains("signature", ignoreCase = true) -> UpgradeTrouble.ForeignKey
            status == INSTALL_NO_ROOM -> UpgradeTrouble.NoRoom
            status == INSTALL_UNUSABLE -> UpgradeTrouble.Corrupt
            status == INSTALL_FORBIDDEN -> UpgradeTrouble.Forbidden
            status == INSTALL_UNFIT && text.contains("DOWNGRADE", ignoreCase = true) -> UpgradeTrouble.NotLater
            else -> UpgradeTrouble.SetupBroke
        }
    }

    fun httpTrouble(code: Int): UpgradeTrouble? = when (code) {
        in 200..299 -> null
        404 -> UpgradeTrouble.Absent
        else -> UpgradeTrouble.Offline
    }

    fun worthRedraw(lastShown: Long, read: Long, total: Long): Boolean {
        if (total <= 0L) {
            // read - lastShown >= step, written so nothing can overflow.
            if (read < Long.MIN_VALUE + UNSIZED_STEP) return false
            return read - UNSIZED_STEP >= lastShown
        }
        if (read >= total) return true
        // Whole percent of x is 100 * floorDiv(x, total) + hundredths(floorMod(x, total)); the second part is in
        // 0..99, so comparing (quotient, hundredths) pairs orders the percentages without ever forming them.
        val readWhole = Math.floorDiv(read, total)
        val lastWhole = Math.floorDiv(lastShown, total)
        if (readWhole != lastWhole) return readWhole > lastWhole
        return hundredths(Math.floorMod(read, total), total) > hundredths(Math.floorMod(lastShown, total), total)
    }

    // floor(rest * 100 / total) for 0 <= rest < total, without overflow.
    private fun hundredths(rest: Long, total: Long): Long {
        if (rest <= Long.MAX_VALUE / 100L) return rest * 100L / total
        var quotient = 0L
        var remainder = 0L
        val gap = total - rest
        repeat(100) {
            if (remainder >= gap) {
                remainder -= gap
                quotient++
            } else {
                remainder += rest
            }
        }
        return quotient
    }
}

/** The upgrade row in Settings → About. */
@Immutable
data class AboutUpdate(
    val update: AppOffer,
    val step: Step,
    val fraction: Float? = null,
    val failure: UpgradeTrouble? = null,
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

    val versionName: String?
        get() = update.release.takeUnless { it.isBlank() }

    companion object {
        fun newest(offers: List<AppOffer?>): AppOffer? {
            var best: AppOffer? = null
            for (offer in offers) {
                if (offer == null) continue
                if (best == null || offer.build > best.build) best = offer
            }
            return best
        }

        fun of(offer: AppOffer?, state: UpgradeState, target: AppOffer?): AboutUpdate? {
            if (offer == null) return null
            val counted = if (target != null && target.build == offer.build) state else UpgradeState.Quiet
            return when (counted) {
                UpgradeState.Quiet -> AboutUpdate(offer, Step.Offered)
                is UpgradeState.AwaitingLeave -> AboutUpdate(offer, Step.NeedsPermission)
                is UpgradeState.Fetching -> AboutUpdate(offer, Step.Downloading, fraction = counted.share)
                is UpgradeState.Verifying -> AboutUpdate(offer, Step.Checking, fraction = 1f)
                is UpgradeState.AskingOwner -> AboutUpdate(offer, Step.Confirming)
                is UpgradeState.Broke -> AboutUpdate(offer, Step.Failed, failure = counted.trouble)
            }
        }
    }
}

/** The upgrade's steps: a pure transition from a state and a signal. */
object UpgradeSteps {
    sealed interface Signal {
        data class Begin(val build: Int, val maySetUp: Boolean) : Signal
        data object Permitted : Signal
        data class Advance(val got: Long, val count: Long) : Signal
        data object Fetched : Signal
        data class Vetted(val finding: PackageCheck) : Signal
        data object AskShown : Signal
        data object AskPending : Signal
        data object Refused : Signal
        data class SetupBroke(val code: Int, val sentence: String?) : Signal
        data object SetUp : Signal
        data class Broke(val trouble: UpgradeTrouble, val subline: String? = null) : Signal
        data object Wave : Signal
    }

    fun working(s: UpgradeState): Boolean = s is UpgradeState.Fetching || s is UpgradeState.Verifying

    fun next(s: UpgradeState, e: Signal): UpgradeState = when (e) {
        is Signal.Begin ->
            if (working(s) || s is UpgradeState.AskingOwner) s
            else if (e.maySetUp) UpgradeState.Fetching(e.build, 0L, -1L)
            else UpgradeState.AwaitingLeave(e.build)
        Signal.Permitted ->
            if (s is UpgradeState.AwaitingLeave) UpgradeState.Fetching(s.build, 0L, -1L) else s
        is Signal.Advance ->
            if (s is UpgradeState.Fetching) UpgradeState.Fetching(s.build, e.got, e.count) else s
        Signal.Fetched ->
            if (s is UpgradeState.Fetching) UpgradeState.Verifying(s.build) else s
        is Signal.Vetted ->
            if (s is UpgradeState.Verifying) vetted(s.build, e.finding) else s
        Signal.AskShown ->
            if (s is UpgradeState.AskingOwner) UpgradeState.AskingOwner(s.build, true) else s
        Signal.AskPending, Signal.Refused ->
            if (s is UpgradeState.AskingOwner) UpgradeState.AskingOwner(s.build, false) else s
        is Signal.SetupBroke ->
            if (s is UpgradeState.AskingOwner) {
                UpgradeState.Broke(s.build, UpgradeRules.setupTrouble(e.code, e.sentence), e.sentence)
            } else s
        Signal.SetUp -> UpgradeState.Quiet
        is Signal.Broke -> {
            val b = buildOf(s)
            if (b == null || s is UpgradeState.Broke) s else UpgradeState.Broke(b, e.trouble, e.subline)
        }
        Signal.Wave -> if (working(s)) s else UpgradeState.Quiet
    }

    private fun vetted(build: Int, finding: PackageCheck): UpgradeState = when (finding) {
        PackageCheck.Fine -> UpgradeState.AskingOwner(build, false)
        PackageCheck.Garbled -> UpgradeState.Broke(build, UpgradeTrouble.Corrupt)
        PackageCheck.ForeignApp -> UpgradeState.Broke(build, UpgradeTrouble.ForeignApp)
        PackageCheck.NotLater -> UpgradeState.Broke(build, UpgradeTrouble.NotLater)
    }

    private fun buildOf(s: UpgradeState): Int? = when (s) {
        UpgradeState.Quiet -> null
        is UpgradeState.AwaitingLeave -> s.build
        is UpgradeState.Fetching -> s.build
        is UpgradeState.Verifying -> s.build
        is UpgradeState.AskingOwner -> s.build
        is UpgradeState.Broke -> s.build
    }
}

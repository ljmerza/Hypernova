package com.prudnikweb.hypernova.entry

/** The broadcasts the boot receiver hears. */
enum class Broadcast { BootCompleted, PackageReplaced, Other }

/** Whether the receiver brings the service back. */
object BootRules {
    /** Which broadcast [action] is, given Android's two actions ([bootCompleted], [packageReplaced]). */
    fun broadcast(action: String?, bootCompleted: String, packageReplaced: String): Broadcast = when (action) {
        null -> Broadcast.Other
        bootCompleted -> Broadcast.BootCompleted
        packageReplaced -> Broadcast.PackageReplaced
        else -> Broadcast.Other
    }

    /**
     * For a boot or an update: start the core, then the service only when [wantsService] (asked after the core has
     * started). Any other broadcast does nothing at all.
     */
    fun onBroadcast(b: Broadcast, startCore: () -> Unit, wantsService: () -> Boolean, startService: () -> Unit) {
        if (b == Broadcast.Other) return
        startCore()
        if (wantsService()) startService()
    }
}

package com.prudnikweb.hypernova.data.phone

import java.util.Locale

/** How the phone names itself to a server, and its build. */
object DeviceWords {
    /** The owner's own name for the phone when it isn't blank; otherwise `Maker Model`, the maker capitalised. */
    fun name(setName: String?, maker: String?, model: String?): String {
        if (!setName.isNullOrBlank()) return setName
        val capitalised = maker.orEmpty().replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        return join(capitalised, model)
    }

    /** The maker as it is and the model: `nothing A059`. */
    fun model(maker: String?, model: String?): String = join(maker, model)

    fun os(release: String?, sdk: Int): String = "Android ${release.orEmpty()} (SDK $sdk)"

    fun build(type: String): String = "$type build"

    /** The two parts with a space between; a blank part is left out rather than leaving a stray space. */
    private fun join(a: String?, b: String?): String =
        listOf(a.orEmpty().trim(), b.orEmpty().trim()).filter { it.isNotEmpty() }.joinToString(" ")
}

/** The skeleton handed to Android's `DateFormat.getBestDateTimePattern`. */
object TimeSkeleton {
    /** [is24Hour] null: there is no context to say how the phone writes the time. */
    fun of(is24Hour: Boolean?, withDay: Boolean): String {
        checkNotNull(is24Hour) { "Whether the phone uses a 24-hour clock needs a Context: these Strings were made from Resources alone" }
        return (if (withDay) "EEE" else "") + (if (is24Hour) "Hm" else "hm")
    }
}

/** The retry alarm's timing and tag. */
object AlarmRules {
    const val TAG = "hn.retry"

    /** When, in elapsed real time, an alarm set at [now] for [waitMs] goes off; a negative wait is now. */
    fun at(now: Long, waitMs: Long): Long = now + waitMs.coerceAtLeast(0)
}

/** Holds the latest action an alarm should run; one alarm, the latest `fire`. */
class LatestFire {
    private var action: (() -> Unit)? = null

    @Synchronized fun set(action: () -> Unit) { this.action = action }
    @Synchronized fun clear() { action = null }

    /** Runs the latest action once; the alarm has gone off, so it is forgotten. */
    fun fire() {
        val a = synchronized(this) { action.also { action = null } }
        a?.invoke()
    }
}

/** Where the phone's own key lives. The alias is the host's `DeviceIdentity.ALIAS`; neither it nor the key's kind may change. */
object DeviceKeyRules {
    const val STORE = "AndroidKeyStore"
    const val CURVE = "secp256r1"
}

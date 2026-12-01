package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.R

/** The small icon's colour, by role. */
enum class Tint(val argb: Int) {
    /** Something needs the owner (and every lock-screen version). */
    Ask(0xFFFFA63C.toInt()),
    /** News, the connection. */
    Live(0xFF6FE0C2.toInt()),
    /** An error, a failed update, a failed reply. */
    Stop(0xFFEE4468.toInt()),
}

/** A channel's importance. */
enum class Loudness { Low, Default, High }

/** A notification's channel: its fixed id, its words, its importance and whether it shows a badge. */
enum class Lane(val id: String, val label: Int, val description: Int, val loudness: Loudness, val badge: Boolean = true) {
    Approvals("approvals", R.string.notif_channel, R.string.notif_channel_desc, Loudness.High),
    Sessions("sessions", R.string.notif_sessions_channel, R.string.notif_sessions_channel_desc, Loudness.Default),
    Connection("connection", R.string.notif_connection_channel, R.string.notif_connection_channel_desc, Loudness.Low, badge = false),
    Notes("notes", R.string.later_channel, R.string.later_channel_desc, Loudness.Default);

    companion object {
        /** The notifier's own channels, made when it's constructed. */
        val notifier: List<Lane> = listOf(Approvals, Sessions, Connection)
        /** The channel an older copy of the app made for a feature that's gone. */
        const val GONE = "automations"
    }
}

/** A notification's category. */
enum class Sort { Message, Status, Service }

/** A notification's priority (before Android 8's channels). */
enum class Urgency { Low, Default, High }

/** The extra naming the kind of notice a notification was posted for, so a switch can take it away later. */
object KindTag {
    /** Fixed: notifications posted by an older process carry it. */
    const val KEY = "hypernova.kind"

    /**
     * The word stored for [kind]: the entry's name from before Change 6 renamed `Notice.Kind` to `Alert.Sort`, kept as
     * data, so notifications posted before and after the upgrade carry the same word.
     */
    fun name(kind: Alert.Sort): String = when (kind) {
        Alert.Sort.Permit -> "Approval"
        Alert.Sort.Inquiry -> "Question"
        Alert.Sort.Proposal -> "Plan"
        Alert.Sort.Pending -> "Waiting"
        Alert.Sort.Done -> "Finished"
        Alert.Sort.Broke -> "Error"
        Alert.Sort.Upgrade -> "Update"
        Alert.Sort.Cap -> "Limit"
        Alert.Sort.Identity -> "Account"
        Alert.Sort.Power -> "Power"
        Alert.Sort.Later -> "Later"
        Alert.Sort.ServerUpdateFailed -> "ServerUpdateFailed"
    }

    /** The kind the stored word [name] names, or null (none, or one this copy doesn't know). */
    fun kindOf(name: String?): Alert.Sort? = Alert.Sort.values().firstOrNull { this.name(it) == name }
}

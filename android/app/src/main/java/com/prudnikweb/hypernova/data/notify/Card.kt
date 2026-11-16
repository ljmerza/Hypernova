package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.Notice

/** Everything a notification is, as plain data; the Android side only builds it. */
data class Card(
    val id: Int,
    val lane: Lane,
    val hue: Hue,
    val title: Say,
    val text: Say,
    /** The expanded text; null: none. */
    val big: Say? = null,
    val sub: Say? = null,
    val tap: Opening,
    val tapCode: Int,
    val acts: List<Act> = emptyList(),
    /** Set: private visibility, with this public version. */
    val locked: Locked? = null,
    val sort: Sort,
    val urgency: Urgency = Urgency.Default,
    val alertOnce: Boolean = false,
    val autoCancel: Boolean = true,
    /** The kind of notice it's posted for (its `silenceable` extras); null: none, a switch never takes it. */
    val kind: Notice.Kind? = null,
    val ongoing: Boolean = false,
    val silent: Boolean = false,
    val showTime: Boolean = true,
    /** Shown at once when a foreground service posts it. */
    val immediate: Boolean = false,
)

/** The lock screen's version: who asks, not what. */
data class Locked(val lane: Lane, val hue: Hue, val title: Say, val text: Say)

/**
 * Opening the app through its command entrance (single top) at [door], with its session extra [session] and its
 * server extra [server], each only when not null.
 */
data class Opening(val door: Door, val session: String?, val server: String?)

/** Where a tap opens the app: just the app, a session, the app's update, a computer's settings for its update. */
enum class Door { App, Session, AppUpdate, ServerUpdate }

/** A button on a notification: its words, its own request code, what it sends; no icon. */
data class Act(val words: Say, val code: Int, val fire: Fire, val unlock: Boolean = true, val typed: Typed? = null)

/** What a button sends. */
sealed interface Fire {
    /** Opens the app (an activity `PendingIntent`). */
    data class Open(val to: Opening) : Fire
    /** A broadcast to the receiver, with these extras (String, Boolean, Int or Long). */
    data class Broadcast(val action: String, val extras: Map<String, Any>, val mutable: Boolean = false) : Fire
    /** The `PendingIntent` the caller gave. */
    data object Given : Fire
}

/** A typed answer on a button (a reply): its result key and its hint; no generated replies, the reply semantic. */
data class Typed(val key: String, val label: Say)

/** What to do in the shade. */
sealed interface Move {
    data class Show(val card: Card) : Move
    data class Drop(val id: Int) : Move
    data object Skip : Move
}

/** Whether the app may post at all, and what the owner's switches let through. */
data class Gate(val canPost: Boolean, val allows: (Notice.Kind) -> Boolean)

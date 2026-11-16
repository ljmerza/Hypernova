package com.prudnikweb.hypernova.entry

/**
 * The fixed names the entry points share with the manifest, notifications, widgets and shortcuts already on
 * phones. The Android classes' constants are these values.
 */
object EntryNames {
    const val ACTION_OPEN_SESSION = "com.prudnikweb.hypernova.OPEN_SESSION"
    const val ACTION_UPDATE = "com.prudnikweb.hypernova.UPDATE"
    const val ACTION_SERVER_UPDATE = "com.prudnikweb.hypernova.SERVER_UPDATE"
    const val ACTION_DISCONNECT = "com.prudnikweb.hypernova.DISCONNECT"
    const val EXTRA_SESSION = "session"
    const val EXTRA_SERVER = "server"
}

/** A plain form of an intent's component (Android's ComponentName). */
data class ComponentForm(val packageName: String, val className: String)

/** The app's own command entrance: the manifest's non-exported activity-alias. */
object Commands {
    /** The alias's class name; Android keeps it as the delivered intent's component. */
    const val ALIAS = "com.prudnikweb.hypernova.AppCommands"

    /** Whether an intent with [component] came through the alias in [packageName]; only those are obeyed. */
    fun isCommand(component: ComponentForm?, packageName: String): Boolean =
        component != null && component.packageName == packageName && component.className == ALIAS
}

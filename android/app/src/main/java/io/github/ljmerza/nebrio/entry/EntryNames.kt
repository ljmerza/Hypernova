package io.github.ljmerza.nebrio.entry

/**
 * The fixed names the entry points share with the manifest, notifications, widgets and shortcuts already on
 * phones. The Android classes' constants are these values.
 */
object EntryNames {
    const val ACTION_OPEN_SESSION = "io.github.ljmerza.nebrio.OPEN_SESSION"
    const val ACTION_UPDATE = "io.github.ljmerza.nebrio.UPDATE"
    const val ACTION_SERVER_UPDATE = "io.github.ljmerza.nebrio.SERVER_UPDATE"
    const val ACTION_DISCONNECT = "io.github.ljmerza.nebrio.DISCONNECT"
    const val EXTRA_SESSION = "session"
    const val EXTRA_SERVER = "server"
}

/** A plain form of an intent's component (Android's ComponentName). */
data class ComponentForm(val packageName: String, val className: String)

/** The app's own command entrance: the manifest's non-exported activity-alias. */
object Commands {
    /** The alias's class name; Android keeps it as the delivered intent's component. */
    const val ALIAS = "io.github.ljmerza.nebrio.AppCommands"

    /** Whether an intent with [component] came through the alias in [packageName]; only those are obeyed. */
    fun isCommand(component: ComponentForm?, packageName: String): Boolean =
        component != null && component.packageName == packageName && component.className == ALIAS
}

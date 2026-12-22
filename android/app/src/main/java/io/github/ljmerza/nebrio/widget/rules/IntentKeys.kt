package io.github.ljmerza.nebrio.widget.rules

/**
 * The names intents and alarms carry. Installed copies have set alarms and intents with exactly these, so they
 * never change; the contract's constants (`WidgetActions`, `WidgetTap`) are these.
 */
object IntentKeys {
    const val ALLOW_ACTION = "io.github.ljmerza.nebrio.widget.ALLOW"
    const val DENY_ACTION = "io.github.ljmerza.nebrio.widget.DENY"
    const val TICK_ACTION = "io.github.ljmerza.nebrio.widget.TICK"

    const val APPROVAL = "approval"
    const val SERVER = "server"
    const val SESSION = "session"
    const val MENU = "menu"
    const val CHOICE = "choice"

    const val DO = "do"
    const val DO_OPEN_VALUE = "open"
    const val DO_ALLOW_VALUE = "allow"
    const val DO_DENY_VALUE = "deny"

    /** The app's main activity, by class name in the context's package. */
    const val MAIN_ACTIVITY = "io.github.ljmerza.nebrio.MainActivity"

    /** The request codes of the alarm, the open-the-app tap and the list's template. */
    const val ALARM_REQUEST = 0
    const val OPEN_REQUEST = 1
    const val TEMPLATE_REQUEST = 2

    /** The preferences file, its keys. */
    const val PREFS = "widget"
    const val PREF_MODEL = "needs"
    const val PREF_OLD_MODEL = "model"
    const val PREF_SECRETS_CHECKED = "secretsChecked"
    const val LOG_TAG = "NebrioSecrets"
}

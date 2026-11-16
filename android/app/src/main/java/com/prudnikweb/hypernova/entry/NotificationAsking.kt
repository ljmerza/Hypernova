package com.prudnikweb.hypernova.entry

/** What asking for notifications does. */
enum class NotificationAsk {
    /** No runtime permission there, or it's granted already. */
    Nothing,
    /** `vm.askedNotifications = true`, then Android's own question. */
    Ask,
    /** Asked before and refused: the app's notification settings page. */
    OpenSettings,
}

object NotificationAsking {
    /** The API level that has the POST_NOTIFICATIONS runtime permission (Android 13). */
    const val FIRST_API = 33

    /**
     * [sdk] is the phone's API level; [granted] (`checkSelfPermission`) and [rationale]
     * (`shouldShowRequestPermissionRationale`) are asked only when needed; [askedBefore] is `vm.askedNotifications`.
     */
    fun decide(sdk: Int, granted: () -> Boolean, askedBefore: Boolean, rationale: () -> Boolean): NotificationAsk = when {
        sdk < FIRST_API -> NotificationAsk.Nothing
        granted() -> NotificationAsk.Nothing
        !askedBefore || rationale() -> NotificationAsk.Ask
        else -> NotificationAsk.OpenSettings
    }
}

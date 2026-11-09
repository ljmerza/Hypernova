package com.prudnikweb.hypernova.data.voice

object TalkLimits {
    const val HOLD_THRESHOLD_MS = 350L
    const val SEND_HOLD_MS = 400L
    const val LAST_WORDS_MS = 1_500L
    const val BOX_WAIT_MS = 3_500L
    const val LIMIT_MS = 120_000L
    const val COUNTDOWN_FROM_MS = 105_000L
    const val DROP_DISTANCE_DP = 80f
    const val UNDROP_DISTANCE_DP = 64f
    const val QUICK_SESSION_MS = 1_000L
    const val QUICK_SESSIONS_MAX = 5
}

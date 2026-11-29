// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A one-shot "go to this part of Settings": another screen asks, Home switches to the Settings tab, the tab opens
 * the server's page, and the page scrolls to the part once ([shown]). An ask is fresh for 10 seconds.
 */
object SettingsLink {
    const val FILES = "files"
    const val SERVER = "mac"
    /** A server's page › Claude Code, its /status (Home's notice opens it). */
    const val CLAUDE_CODE = "claude-code"

    private const val FRESH_MS = 10_000L

    /** The part asked for; null once shown (or never asked). */
    var asked: String? by mutableStateOf(null)
        private set

    /** The server the ask is for; null: the server on screen. Kept after [shown]. */
    var server: String? by mutableStateOf(null)
        private set

    private var askedAt: Long by mutableStateOf(0L)

    fun show(key: String, server: String? = null, now: Long = System.currentTimeMillis()) {
        askedAt = now
        this.server = server
        asked = key
    }

    fun wanted(now: Long = System.currentTimeMillis()): String? {
        val key = asked ?: return null
        val age = now - askedAt
        return if (age in 0L..FRESH_MS) key else null
    }

    fun shown() {
        asked = null
    }
}

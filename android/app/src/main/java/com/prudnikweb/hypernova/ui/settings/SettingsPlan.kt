package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.data.ReachState

/**
 * What Settings shows and where. The tab is the same
 * with one server and with "All servers": a row for each server listed, opening that server's own
 * page, then what this phone keeps, the longer parts behind rows of their own. A server's page holds
 * everything of that server, bound to it alone, whichever way it was opened. Pure, so it's tested
 * (SettingsPlanTest).
 */
object SettingsPlan {
    /** What Settings needs to know about a paired server. */
    data class ServerFacts(
        val id: String,
        val link: ReachState,
        /** It has the Browse outside projects setting (`hub.mac.browseOutsideProjects`). */
        val files: Boolean,
        /** Claude Code is installed there (`hub.claudeAvailable`): its page has a Claude Code part. */
        val claude: Boolean = false,
        /** It offers isolated sessions (it answered their settings: `IsolatedReadiness.offered`): its page has their row. */
        val isolated: Boolean = false,
    )

    sealed interface Part {
        /** The list item's key: unique in its list, and what SettingsJump scrolls to on a server's page. */
        val key: String
    }

    // ─── The tab ───

    sealed interface TabPart : Part

    /** A row for each of [ids], in order; none: not paired. */
    data class Servers(val ids: List<String>) : TabPart { override val key = "servers" }
    /** The row that opens Statistics: of what's on screen, one server or All servers, so not on a server's own page. */
    data object Statistics : TabPart { override val key = "statistics" }
    /** The row that opens Scheduled, beside Statistics: everything waiting to go, of what's on screen. */
    data object Scheduled : TabPart { override val key = "scheduled" }
    /** "This phone": the heading, and the rows of [pages]. */
    data class Phone(val pages: List<PhonePage>) : TabPart { override val key = "phone" }
    data object Display : TabPart { override val key = "display" }
    /** Terminal engine: xterm.js or the Ghostty trial (ui/term/TermEngine.kt), this phone's; testing only. */
    data object TerminalEngine : TabPart { override val key = "termEngine" }
    data object About : TabPart { override val key = "about" }

    /** The phone's sub pages, in their order on the tab. [Tips]: Hidden gestures, the tips page, listed always. */
    enum class PhonePage { Notifications, TopBar, CardSwipes, TypingAndVoice, Tips, Logs }

    // ─── A server's page ───

    /** A part that reads and writes one server's hub, [server]'s, and no other. */
    sealed interface ServerPart : Part {
        val server: String
    }

    /**
     * The server's card: its link, address, versions, battery, Retry, Forget. [waiting]
     * says it isn't connected: its other settings are left out until it is.
     */
    data class Server(override val server: String, val waiting: Boolean = false) : ServerPart { override val key = SettingsLink.SERVER }
    /** What Claude Code's own /status says there: its problems first, then its facts (ClaudeCodeSection). */
    data class ClaudeCode(override val server: String) : ServerPart { override val key = SettingsLink.CLAUDE_CODE }
    /** The row that opens the server's own Isolated sessions page, saying their state (IsolatedSettingsRow; owner, 2026-12-09). */
    data class Isolated(override val server: String) : ServerPart { override val key = "isolated" }
    data class Providers(override val server: String) : ServerPart { override val key = "providers" }
    data class Files(override val server: String) : ServerPart { override val key = SettingsLink.DOCUMENTS }
    data class Checklist(override val server: String) : ServerPart { override val key = "qa" }

    /**
     * The tab's parts in order. [servers]: every paired one with All servers, in the order they were
     * paired, otherwise the one on screen (empty: none paired, so no Notifications either).
     * [testing]: the testing tools are unlocked (a debug build, or seven taps on the build): the
     * Terminal engine trial, just before About.
     */
    fun parts(servers: List<String>, testing: Boolean): List<TabPart> = buildList {
        add(Servers(servers))
        if (servers.isNotEmpty()) add(Statistics)
        if (servers.isNotEmpty()) add(Scheduled)
        add(Phone(PhonePage.entries.filter { it != PhonePage.Notifications || servers.isNotEmpty() }))
        add(Display)
        if (testing) add(TerminalEngine)
        add(About)
    }

    /**
     * Server [s]'s page in order. With All servers ([all]), a server that isn't connected shows its
     * card alone, so no controls from its last snapshot; the one server on screen keeps its parts
     * while it can't be reached, as it always has. Claude Code's status follows the card where it's
     * installed, then Isolated sessions' row where the server offers them. [testing]: its testing checklist too.
     */
    fun serverParts(s: ServerFacts, all: Boolean, testing: Boolean): List<ServerPart> = buildList {
        val waiting = all && s.link != ReachState.Open
        add(Server(s.id, waiting))
        if (waiting) return@buildList
        if (s.claude) add(ClaudeCode(s.id))
        if (s.isolated) add(Isolated(s.id))
        add(Providers(s.id))
        if (s.files) add(Files(s.id))
        if (testing) add(Checklist(s.id))
    }
}

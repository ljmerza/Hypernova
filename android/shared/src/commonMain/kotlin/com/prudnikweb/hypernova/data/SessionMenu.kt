package com.prudnikweb.hypernova.data

/*
 * What a session's menu offers and does (docs/PROTOCOL.md, "Session menu"), without the screen: the phone's
 * ui/home/SessionMenu.kt and the desktop's pane draw it.
 */

/** The Mac keeps a name to 80 characters (daemon/src/http.ts, "Session menu"). */
const val SESSION_NAME_MAX = 80

/**
 * What the menu's Remove from list does to a [Chat], and so what its confirm says (DECISIONS,
 * "Delete takes a session off Home, History brings it back", 2026-11-02). A job and a Codex session on
 * Home have it always. Any other session has it once it's at rest (Home's Completed, one a restart cut
 * short too): at work or waiting on the owner it has none. A session already in History has none.
 */
enum class DeleteKind {
    /** Already in History; or at work or waiting on the owner, and neither a job nor a Codex session: not offered. */
    None,
    /** A job with no process: `claude rm`. */
    Job,
    /** A job whose process still runs: `claude rm` stops it, and a terminal open on it closes. */
    RunningJob,
    /** A Codex session: a turn running stops, a terminal closes, and the thread stays in Codex. */
    Codex,
    /** At rest in a terminal Hypernova holds: the terminal closes, and it goes to History. */
    Terminal,
    /** Nothing runs: it goes to History. */
    Forget,
    /** Idle in a terminal Hypernova doesn't hold, on an older server: it can't close that one, and the dialog says so. */
    OpenElsewhere,
    /**
     * Idle in a terminal Hypernova doesn't hold, on a server that leaves it open ([Chat.removeLeavesOpen]): it goes
     * to History, that terminal and its claude run on untouched, and it comes back when that claude works again
     * (owner, 2026-11-10).
     */
    LeaveOpen;

    companion object {
        fun of(s: Chat): DeleteKind = when {
            s.agentJob == null && s.stage == ChatStage.Over && !s.endedByRestart -> None
            s.codex -> Codex
            s.agentJob != null -> if (s.agentRunning == true && s.stage != ChatStage.Over) RunningJob else Job
            s.condition == ChatState.YourTurn || s.occupied -> None
            s.tty != null -> Terminal
            s.startedIn == "tty" && s.stage != ChatStage.Over -> if (s.removeLeavesOpen) LeaveOpen else OpenElsewhere
            else -> Forget
        }
    }
}

/**
 * What the menu's Restart session does to a [Chat] (DECISIONS, "Restart session", 2026-11-01): a
 * new claude on the same conversation, so its MCP servers and settings load afresh. Where something
 * runs that Hypernova can restart; nothing running needs none, its next prompt loads them.
 */
enum class RestartKind {
    /** Nothing to restart: ended, no process, or a Codex session. */
    None,
    /** A `claude agents` job whose process runs: `claude respawn`. */
    Job,
    /** A shared terminal Hypernova holds: it closes and the conversation resumes in a new one. */
    Terminal,
    /** A terminal Hypernova doesn't hold: it can't restart that one, and the dialog says so. */
    OpenElsewhere;

    companion object {
        fun of(s: Chat): RestartKind = when {
            s.codex || s.stage == ChatStage.Over -> None
            s.agentJob != null -> if (s.agentOutdated != null || s.condition != ChatState.Resting || s.agentRunning == true) Job else None
            s.tty != null -> Terminal
            s.startedIn == "tty" -> OpenElsewhere
            else -> None
        }

        /**
         * Whether it asks first: a turn at work, agents or a Monitor running or an approval waiting would stop, and
         * a terminal open on it on the server would close. At rest and unwatched it just goes.
         */
        fun asksFirst(s: Chat): Boolean = s.condition != ChatState.Resting || s.goesOn || (s.tty?.computerCols ?: 0) > 0
    }
}

/**
 * What a Home card's long-press menu offers for [Chat] (docs/PROTOCOL.md, "Session menu"): Rename
 * for any session; Remove from list as [DeleteKind] says, Restart session as [RestartKind] does; Stop for a `claude agents` job ([Chat.agentJob]) or
 * a Codex session (its turn's interrupt; 2026-10-31). Stop while it works or waits on the owner,
 * or, for a job, idles with its process still running ([Chat.agentRunning]; owner, 2026-10-30:
 * idle jobs couldn't be stopped). Not for one stopped or done already, nor, from an older Mac that
 * doesn't say, for an idle one. MCP servers for a Claude session with a folder (owner, 2026-11-01):
 * Codex keeps a project's in its repository's own file, which this doesn't read.
 */
data class MenuOffer(val rename: Boolean, val stop: Boolean, val delete: Boolean, val restart: Boolean = false, val mcp: Boolean = false) {
    val any: Boolean get() = rename || stop || delete || restart || mcp

    companion object {
        fun of(s: Chat): MenuOffer {
            val job = s.agentJob != null
            val live = s.stage != ChatStage.Over && (s.condition != ChatState.Resting || s.agentRunning == true)
            return MenuOffer(rename = true, stop = (job || s.codex) && live, delete = DeleteKind.of(s) != DeleteKind.None, restart = RestartKind.of(s) != RestartKind.None, mcp = !s.codex && !s.workFolder.isNullOrBlank())
        }
    }
}

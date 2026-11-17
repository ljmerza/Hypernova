package com.prudnikweb.hypernova.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.data.Hub

/*
 * What a screen asks of the app round it, on either system. The phone's App.kt and the desktop's provide them. What a window has no screen
 * for yet says so through its Opener, rather than doing nothing (docs/PLATFORMS.md, "The shared drawing").
 */

/** Show a short message over everything (errors, confirmations). */
val LocalToast = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Ask before doing something irreversible. */
val LocalConfirm = staticCompositionLocalOf<(com.prudnikweb.hypernova.data.Confirm) -> Unit> { {} }

/** What screens can ask the app to do: open things, which may need the Mac first. */
class Opener(
    val session: (String) -> Unit,
    /** Swap the current session screen for another (a terminal session that forked); the same rule as [session]. */
    val switchSession: (String) -> Unit,
    val files: (root: String, title: String) -> Unit,
    val file: (String) -> Unit,
    /** Ask the Mac for a signed preview URL ([path] of an HTML file, or a dev server [port]), then open it. */
    val preview: (path: String?, port: Int?, title: String) -> Unit,
    val web: (url: String, title: String) -> Unit,
    /** A session's live terminal (sessions running in a shared terminal). */
    val terminal: (sessionId: String) -> Unit = {},
    /** One of a session's agents, read-only. */
    val agent: (sessionId: String, agentId: String) -> Unit = { _, _ -> },
    /** Settings › Providers, over whatever is open (the new-session sheet closes first). */
    val providers: () -> Unit = {},
    /** One provider's settings (its key, its models): the way to fix its trouble. */
    val provider: (id: String, kind: String) -> Unit = { _, _ -> },
    /** Settings › Logs › Connection log: what the app tried to reach the Mac (the offline card links to it). */
    val connectionLog: () -> Unit = {},
    /** The Settings tab, scrolled to one part ([com.prudnikweb.hypernova.ui.settings.SettingsJump]): "Turn on in Settings". */
    val settings: (key: String) -> Unit = {},
    /** Signing Claude Code in, over whatever is open (ui/home/SignInSheet.kt): a /login, or Sign in here. */
    val signIn: () -> Unit = {},
    /** An agent's MCP servers in Settings, over whatever is open: where they're added and removed. */
    val mcpServers: (agent: String) -> Unit = {},
    /** Whether [file] opens anything on this system: where it doesn't, a read row or a diff has nothing to open. */
    val opensFiles: Boolean = true,
    /** The server's folder browser at [root], to tick files there for the message box [key] (a session's id); nothing where there's no browser. */
    val pickFiles: (root: String, title: String, key: String) -> Unit = { _, _, _ -> },
    /** Settings › Hidden gestures, the phone's tips page (Home's note opens it); nothing where there's no such page. */
    val tips: () -> Unit = {},
)

val LocalOpener = staticCompositionLocalOf<Opener> { error("No Opener") }

/** A scope that outlives screens: a prompt being sent finishes even if you leave the session. */
val LocalAppScope = staticCompositionLocalOf<kotlinx.coroutines.CoroutineScope> { error("No app scope") }

/**
 * Voice typing into a shared text box, where the system has it: the phone's (its ui/voice), as its own screens have it. The
 * desktop has no microphone, so none ([LocalVoiceTyping] null) and the box is typed in only. The session sheet's BTW tab is
 * its first shared box (owner, 2026-11-12).
 */
interface VoiceTyping {
    /** Voice for one box: [text] reads what's in it, [setText] puts the words heard there. */
    @Composable
    fun rememberBox(hub: Hub, text: () -> String, setText: (String) -> Unit): VoiceTypingBox
}

/** One box's voice parts, drawn where the box puts them. */
interface VoiceTypingBox {
    /** The note above the box: why listening stopped, a tip, the microphone's permission. */
    @Composable
    fun Note()

    /** [field] (the box, given the modifier its input needs: voice's Edit focuses it), with the listening panel over it. */
    @Composable
    fun Over(field: @Composable (Modifier) -> Unit)

    /** The microphone's key. */
    @Composable
    fun Key()
}

/** The system's voice typing: null where there's none (the desktop). */
val LocalVoiceTyping = staticCompositionLocalOf<VoiceTyping?> { null }

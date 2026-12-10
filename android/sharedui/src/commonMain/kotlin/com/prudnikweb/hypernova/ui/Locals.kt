package com.prudnikweb.hypernova.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Station

/** Shows a short message over everything (an error, a "done"). Does nothing where the app provides none. */
val LocalFlash: ProvidableCompositionLocal<(String) -> Unit> = staticCompositionLocalOf { {} }

/** Asks the owner before something that can't be undone, as the [AreYouSure] describes. Does nothing by default. */
val LocalAffirm: ProvidableCompositionLocal<(AreYouSure) -> Unit> = staticCompositionLocalOf { {} }

/**
 * Everything a screen can open, supplied by the app on each system. The members with defaults do nothing (or, for
 * [opensFiles], say yes) where a system has no such screen.
 */
class Launcher(
    /** Opens a session's screen, by its id. */
    val chat: (String) -> Unit,
    /** Shows another session in place of the one on screen (it carried on as a new one), as [chat] would. */
    val moveChat: (String) -> Unit,
    /** Browses a folder on the server, at `root`, under `title`. */
    val documents: (root: String, title: String) -> Unit,
    /** Opens one file on the server, by its path. */
    val document: (String) -> Unit,
    /** Previews an HTML file on the server (`path`) or a development server there (`port`) in the app's browser. */
    val peek: (path: String?, port: Int?, title: String) -> Unit,
    /** Opens a web page. */
    val browse: (url: String, title: String) -> Unit,
    /** Opens a session's live shared terminal. */
    val tty: (sessionId: String) -> Unit = {},
    /** Opens one of a session's helper agents, to read. */
    val agent: (sessionId: String, agentId: String) -> Unit = { _, _ -> },
    /** Opens Settings' list of model providers over whatever is open. */
    val providers: () -> Unit = {},
    /** Opens one provider's own settings, where its trouble is fixed. */
    val provider: (id: String, kind: String) -> Unit = { _, _ -> },
    /** Opens the log of the app's attempts to reach a server. */
    val connectionLog: () -> Unit = {},
    /** Opens the Settings tab scrolled to the part named by `key`. */
    val settings: (key: String) -> Unit = {},
    /** Opens signing the agent in on the server, over whatever is open. */
    val signIn: () -> Unit = {},
    /** Opens an agent's MCP servers in Settings, over whatever is open. */
    val mcpServers: (agent: String) -> Unit = {},
    /** Whether [document] opens anything on this system. */
    val opensFiles: Boolean = true,
    /** Opens the server's folder browser at `root` to tick files for the message box `key`. */
    val pickFiles: (root: String, title: String, key: String) -> Unit = { _, _, _ -> },
    /** Opens the page of hidden gestures. */
    val tips: () -> Unit = {},
    /** Opens the Isolated sessions settings page of the server behind `hub`, over whatever is open. */
    val isolatedSettings: (hub: Station) -> Unit = {},
)

/** The app's [Launcher]. Reading it where none is provided fails with "No Opener". */
val LocalLauncher: ProvidableCompositionLocal<Launcher> = staticCompositionLocalOf { error("No Opener") }

/**
 * A coroutine scope as long-lived as the app, for work that must finish after the owner leaves a screen. Reading it
 * where none is provided fails with "No app scope".
 */
val LocalLifeScope: ProvidableCompositionLocal<CoroutineScope> = staticCompositionLocalOf { error("No app scope") }

/** Voice typing into a shared text box, on a system with a microphone. */
interface VoiceTyping {
    /**
     * Gives one text box its voice parts. [text] reads what is in the box and [setText] puts heard words in it;
     * [hub] is the app's link to its servers.
     */
    @Composable
    fun rememberBox(hub: Station, text: () -> String, setText: (String) -> Unit): VoiceTypingBox
}

/** One text box's voice parts, each placed by the box itself. */
interface VoiceTypingBox {
    /** The line above the box: why listening stopped, a tip, or the microphone's permission. */
    @Composable
    fun Note()

    /** Draws the box through [field], given the modifier its input needs, with the listening panel over it. */
    @Composable
    fun Over(field: @Composable (Modifier) -> Unit)

    /** The microphone's key. */
    @Composable
    fun Key()
}

/** Voice typing where the system has it; null where a box is only typed into. */
val LocalVoiceTyping: ProvidableCompositionLocal<VoiceTyping?> = staticCompositionLocalOf { null }

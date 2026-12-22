package com.prudnikweb.hypernova.desktop.ui

import com.prudnikweb.hypernova.data.files.splitLine
import com.prudnikweb.hypernova.ui.Launcher

/**
 * This window's [Launcher] for one session, with its files and its agents opening in the side pane ([SidePane]) where the window's own says
 * they're on the phone: the folder of the project ([documents]), one file ([document]) and one of its agents ([agent]). A file is named as its path, or as
 * `path:12` for its line. [project] is the session's folder and [title] its project's name, the file's own folder being the
 * top of what's shown when the file lies outside it. Everything else is the window's.
 */
internal fun Launcher.withFilesInPane(project: () -> String?, title: () -> String): Launcher = Launcher(
    chat = chat,
    moveChat = moveChat,
    documents = { root, name -> SidePane.openFiles(root, name) },
    document = { named ->
        val (path, line) = splitLine(named)
        val folder = path.substringBeforeLast('/', "").ifEmpty { "/" }
        val home = project()?.trimEnd('/')
        val root = if (home != null && path.startsWith("$home/")) home else folder
        SidePane.openFiles(root, title(), start = folder, openAt = path, line = line)
    },
    peek = peek,
    browse = browse,
    tty = tty,
    agent = { session, agent -> SidePane.openAgent(session, agent) },
    providers = providers,
    provider = provider,
    connectionLog = connectionLog,
    settings = settings,
    signIn = signIn,
    mcpServers = mcpServers,
    opensFiles = true,
    pickFiles = pickFiles,
    tips = tips,
    isolatedSettings = isolatedSettings,
)

/** This window's [Launcher] with a session's live terminal opened by [open], where the window's own says it's on the phone. */
internal fun Launcher.withTerminal(open: (session: String) -> Unit): Launcher = Launcher(
    chat = chat,
    moveChat = moveChat,
    documents = documents,
    document = document,
    peek = peek,
    browse = browse,
    tty = open,
    agent = agent,
    providers = providers,
    provider = provider,
    connectionLog = connectionLog,
    settings = settings,
    signIn = signIn,
    mcpServers = mcpServers,
    opensFiles = opensFiles,
    pickFiles = pickFiles,
    tips = tips,
    isolatedSettings = isolatedSettings,
)

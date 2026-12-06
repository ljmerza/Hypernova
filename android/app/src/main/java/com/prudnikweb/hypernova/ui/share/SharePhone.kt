package com.prudnikweb.hypernova.ui.share

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.core.content.FileProvider
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.MainActivity
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chosen
import com.prudnikweb.hypernova.data.Workspace
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.share.ShareCopier
import com.prudnikweb.hypernova.data.share.ShareProject
import com.prudnikweb.hypernova.data.share.ShareSession
import com.prudnikweb.hypernova.data.share.ShareSource
import com.prudnikweb.hypernova.data.share.ShareStaged
import com.prudnikweb.hypernova.data.share.ShortcutFolder
import com.prudnikweb.hypernova.data.share.ShortcutProject
import com.prudnikweb.hypernova.data.share.ShortcutSession
import com.prudnikweb.hypernova.data.share.followShortcutFolders
import com.prudnikweb.hypernova.data.share.shareChoices
import com.prudnikweb.hypernova.data.share.shortcutFolders
import com.prudnikweb.hypernova.ui.components.byEngines
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.heading
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.console.tag
import com.prudnikweb.hypernova.ui.home.StageChip
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The phone's side of the share part (data/share in :shared, ui/share in :sharedui, ShareLaunch,
// sharedContentOf and ShortcutPublisher here): its look, its words, and the app's own calls it asks for.

/** The share screen in the kit's console look. */
@Composable
internal fun phoneShareLook(): ShareLook {
    val c = kitLook()
    return ShareLook(
        ground = c.ground, panel = c.panel, line = c.line, ink = c.ink, muted = c.muted, dim = c.dim, accent = Hue.highlight,
        title = c.heading, body = c.body, small = c.tag.copy(fontWeight = FontWeight.Normal), strong = c.strong,
        side = Spacing.side,
    )
}

/** The screen's words, from the app's strings; the title names the agent in use. */
@Composable
internal fun phoneShareWords(hub: Station?): ShareWords {
    val res = LocalContext.current.resources
    return ShareWords(
        title = stringResource(byEngines(hub?.claude, hub?.codex, R.string.handoff_heading, R.string.handoff_heading_codex, R.string.handoff_heading_both)),
        nothing = stringResource(R.string.handoff_nothing),
        notPaired = stringResource(R.string.handoff_not_enrolled),
        openApp = stringResource(R.string.app_name),
        cancel = stringResource(R.string.handoff_abort),
        reading = stringResource(R.string.handoff_looking),
        newSession = stringResource(R.string.handoff_fresh_chat),
        newSessionDetail = stringResource(R.string.handoff_fresh_chat_detail),
        recent = stringResource(R.string.handoff_lately),
        projects = stringResource(R.string.handoff_workspaces),
        noSessions = stringResource(R.string.handoff_no_chats),
        files = { n -> res.getString(R.string.handoff_documents_caption, n) },
        sessions = { n -> res.getQuantityString(R.plurals.chats_count, n, n) },
    )
}

internal fun Chat.forShare() = ShareSession(ref, name, workspace, touchedTime, ended = stage == ChatStage.Over)

internal fun Workspace.forShare() = ShareProject(location, name, recentTime, chatCount)

/** The share part's list for the app's sessions and projects, each session's state chip at its end. */
@Composable
internal fun Destinations(sessions: List<Chat>, projects: List<Workspace>, onSession: (String) -> Unit, onProject: (String?) -> Unit, bottom: Dp) {
    val choices = remember(sessions, projects) { shareChoices(sessions.map { it.forShare() }, projects.map { it.forShare() }) }
    ShareDestinations(
        phoneShareLook(), phoneShareWords(Kernel.running), choices, onSession, onProject,
        sessionBadge = { s -> sessions.firstOrNull { it.ref == s.id }?.let { StageChip(it) } },
        bottom = bottom,
    )
}

/** What a share hands over, with this app's own files refused (a debug or preview build's id starts with the release's). */
internal fun readShared(intent: Intent): SharedContent = sharedContentOf(intent, BuildConfig.APPLICATION_ID)

/** The shared files' own copies, in the app's cache under `shared/` (res/xml/file_paths.xml), handed on as this app's content. */
object HandOffStage {
    private fun folder(context: Context) = File(context.cacheDir, "shared")

    fun tidy(context: Context) = ShareCopier.sweep(folder(context), System.currentTimeMillis())

    suspend fun copyIn(context: Context, sources: List<Uri>): ShareStaged<Uri> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val lent = sources.map { uri ->
            val (name, size) = Chosen.nameAndSize(app, uri)
            val picture = Chosen.mediaType(app, uri)?.startsWith("image/") == true
            ShareSource(name, size, picture) { app.contentResolver.openInputStream(uri) }
        }
        val copies = ShareCopier.copy(folder(app), lent, Chosen.BYTE_CAP)
        ShareStaged(copies.files.map { FileProvider.getUriForFile(app, "${app.packageName}.files", it) }, copies.failed, copies.tooBig)
    }
}

/** The launcher's recent folders: followed from the active server's sessions and projects while the app runs. */
object HomeShortcuts {
    private var following = false

    fun watch(app: Application) {
        if (following) return
        following = true
        Kernel.jobs.launch {
            followShortcutFolders(
                read = {
                    val hub = Kernel.running
                    if (hub == null) emptyList()
                    else shortcutFolders(
                        hub.chats.map { ShortcutSession(it.workFolder, it.workspace, it.touchedTime) },
                        hub.workspaces.map { ShortcutProject(it.location, it.name, it.recentTime ?: 0L) },
                    )
                },
                publish = { pin(app, it) },
            )
        }
    }

    /** Each folder opens the New session sheet on it, through the app's own way in. */
    fun pin(context: Context, folders: List<ShortcutFolder>) = ShortcutPublisher.publish(
        context, folders,
        intentFor = { f -> MainActivity.command(context).setAction(ShareStart.ACTION_NEW_CHAT).putExtra(ShareStart.EXTRA_WORKSPACE, f.path) },
        longLabel = { name -> context.getString(R.string.launcher_workspace_lengthy, name) },
        ground = Hue.ground.toArgb(), mark = Hue.highlight.toArgb(),
    )
}

package com.prudnikweb.hypernova.ui.share

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp

/** The host's "console" colours and text styles. */
@Immutable
data class ShareLook(
    val ground: Color,   // the screen's background
    val panel: Color,    // a box's fill
    val line: Color,     // outlines and thin rules
    val ink: Color,      // main words
    val muted: Color,    // secondary words
    val dim: Color,      // quiet words
    val accent: Color,   // the New session row's mark and outline
    val title: TextStyle,
    val body: TextStyle,
    val small: TextStyle,
    val strong: TextStyle, // a row's main words, headings
    val side: Dp,        // the screen's side margin
)

/** Every word the screen shows, from the host. [files]: "3 files"; [sessions]: "1 session", "4 sessions". */
@Immutable
class ShareWords(
    val title: String, val nothing: String, val notPaired: String, val openApp: String, val cancel: String,
    val reading: String, val newSession: String, val newSessionDetail: String, val recent: String,
    val projects: String, val noSessions: String, val files: (Int) -> String, val sessions: (Int) -> String,
)

/** What's being shared: its text, every file's name in order, and thumbnails of the first pictures (at most 4). */
@Immutable
class ShareShown(val text: String?, val fileNames: List<String>, val thumbnails: List<ImageBitmap>)

/** Test tags of the share screen's parts. */
object ShareTags {
    const val PAGE = "share.page"
    const val TITLE = "share.title"
    const val NOTHING = "share.nothing"
    const val NOT_PAIRED = "share.notPaired"
    const val OPEN_APP = "share.openApp"
    const val CANCEL = "share.cancel"
    const val PREVIEW = "share.preview"
    const val THUMBNAIL = "share.thumbnail"
    const val FILE_COUNT = "share.fileCount"
    const val FILE_NAME = "share.fileName"
    const val MORE_FILES = "share.moreFiles"
    const val TEXT = "share.text"
    const val READING = "share.reading"
    const val DESTINATIONS = "share.destinations"
    const val NEW_SESSION = "share.newSession"
    const val RECENT_HEADING = "share.recentHeading"
    const val PROJECTS_HEADING = "share.projectsHeading"
    const val NO_SESSIONS = "share.noSessions"
    const val PLUS_GLYPH = "share.glyph.plus"
    const val FILE_GLYPH = "share.glyph.file"
    const val FOLDER_GLYPH = "share.glyph.folder"

    fun session(id: String) = "share.session.$id"
    fun project(path: String) = "share.project.$path"
}

/** Under this many characters the shared text is shown in `body`, otherwise in `small`. */
internal const val SHARE_LONG_TEXT = 200

/** Thumbnails shown at most. */
internal const val SHARE_MAX_THUMBNAILS = 4

/** File names listed at most when there are no thumbnails. */
internal const val SHARE_MAX_NAMES = 3

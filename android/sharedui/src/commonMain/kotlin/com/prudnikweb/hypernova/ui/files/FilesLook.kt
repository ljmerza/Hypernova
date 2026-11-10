package com.prudnikweb.hypernova.ui.files

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp

/** The colours, type and side margin the files screens draw with. All text sizes come from these styles. */
@Immutable
data class FilesLook(
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val warning: Color,
    val danger: Color,
    val rule: Color,
    val heading: TextStyle,
    val body: TextStyle,
    val small: TextStyle,
    /** Monospaced. */
    val code: TextStyle,
    /** The screen's side margin, supplied by the host: the room at each side wherever these screens meet the edge. */
    val side: Dp,
)

/** What a problem can offer. Null means the host can't do it, so nothing is shown for it. */
class TroubleSteps(
    /** Fallback when the refusal carries none. */
    val projectsRoot: String? = null,
    /** For showing a path in words. */
    val shortenPath: (String) -> String = { it },
    val openProjects: ((String) -> Unit)? = null,
    /** Given only when the relevant setting is currently off. */
    val turnOnBrowsing: (() -> Unit)? = null,
)

enum class HandOff { Send, Save, OpenWith }

sealed interface HandOffNote {
    data class Saved(val ref: Any?) : HandOffNote
    data object SaveFailed : HandOffNote
    data object NoAppForIt : HandOffNote
}

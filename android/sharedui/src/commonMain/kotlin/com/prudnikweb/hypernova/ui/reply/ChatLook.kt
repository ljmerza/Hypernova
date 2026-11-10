package com.prudnikweb.hypernova.ui.reply

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp

/** Everything the drawing takes from the host. No defaults: the host supplies each. */
@Immutable
data class ChatLook(
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val link: Color,
    val ownerMark: Color,
    val danger: Color,
    val rule: Color,
    val ruleSoft: Color,
    val ownerBand: Color,
    val codeFill: Color,
    val headerFill: Color,
    val text: TextStyle,
    val small: TextStyle,
    val heading: TextStyle,
    /** Code, commands, paths and tool rows; always monospaced. text, small and heading are the words: any face. */
    val code: TextStyle,
    val side: Dp,
    val still: Boolean,
)

/** What the drawing asks of the host. */
class ChatCalls(
    /** A tap on a web address or a development server's address (Target.Web or Target.Local); never called for anything else. */
    val openLink: (url: String) -> Unit,
    /** A tap on a picture's path (LinkRules.picturePath); the host opens its viewer. */
    val openFile: (path: String) -> Unit,
    /** Copy text; label names it ("Copy code", "Copy table"). */
    val copy: (text: String, label: String) -> Unit,
    /** The host's long press that copies a code box whole. */
    val longPressCopies: (modifier: Modifier, key: Any, copy: () -> Unit) -> Modifier,
    /** Draws a closed ```mermaid block; null: the block is drawn as a code box. */
    val diagram: (@Composable (source: String) -> Unit)? = null,
)

enum class ToolState { Running, Done, Failed }
enum class NoteTone { Quiet, Danger }

/** Every word the drawing shows or says on its own. */
object ReplyWords {
    val copyCode: String = "Copy code"
    val copyTable: String = "Copy table"
    fun cell(name: String, value: String): String = "$name: $value"
}

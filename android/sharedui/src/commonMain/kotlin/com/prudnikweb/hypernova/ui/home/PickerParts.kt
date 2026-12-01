package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.SearchInput

/** Room above a part's heading (it separates the part from the one before). */
private val TITLE_ABOVE = 18.dp

/** Room below a part's heading. */
private val TITLE_BELOW = 6.dp

/** The gap between the heading's pieces. */
private val TITLE_GAP = 8.dp

/** The widest the label may be in the older look, about a phone's third. */
private val OLD_LABEL_MAX = 140.dp

/** The hairline's thickness in the older look. */
private val HAIRLINE = 1.dp

/** The count's letter spacing, tighter than the caption's own. */
private val TRAIL_SPACING = 0.04.em

/** The room a picker's list leaves under its last row. */
private val LIST_FOOT = 12.dp

/**
 * A picker's search box: the kit's own search input, given exactly [value], [onChange], [placeholder], [modifier],
 * [onClose] and [closeLabel], with no frame, padding or words of its own.
 */
@Composable
internal fun FindBox(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    closeLabel: String? = null,
) {
    SearchInput(
        value = value,
        onValueChange = onChange,
        placeholder = placeholder,
        modifier = modifier,
        onClose = onClose,
        closeLabel = closeLabel,
    )
}

/**
 * The heading of one part of a picker's list, [label] (a folder's path when [mono], cut in the middle so its start
 * and end both stay), with an optional quiet count, [trail] in [trailColor], that is never cut. Its words are drawn
 * by the kit's [Prose]. In the Console look the label reads as given, the count follows it after a gap and the label
 * gives way to it; in the older look the label is upper-cased and capped in width, and a hairline fills the room up
 * to the count at the row's end. TalkBack treats the whole row as one heading.
 */
@Composable
internal fun PartTitle(
    label: String,
    mono: Boolean = false,
    trail: String? = null,
    trailColor: Color = Hue.textDim,
    modifier: Modifier = Modifier,
) {
    val console = LocalConsole.current != null
    Row(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { heading() }
            .padding(top = TITLE_ABOVE, bottom = TITLE_BELOW),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (console) {
            // Weighted without filling: the count is measured first (so it always shows whole), the label takes
            // only the width it needs of the rest, and the count follows it; the row's remainder stays empty.
            PartLabel(label, mono, Modifier.weight(1f, fill = false))
            if (trail != null) {
                Spacer(Modifier.width(TITLE_GAP))
                PartCount(trail, trailColor)
            }
        } else {
            // The label's side is weighted, so the count is measured first and always shows whole at the end.
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                PartLabel(label.uppercase(), mono, Modifier.widthIn(max = OLD_LABEL_MAX))
                Spacer(Modifier.width(TITLE_GAP))
                Box(Modifier.weight(1f).height(HAIRLINE).background(Hue.rule))
            }
            if (trail != null) {
                Spacer(Modifier.width(TITLE_GAP))
                PartCount(trail, trailColor)
            }
        }
    }
}

/** A heading's label in its look's lettering: a path cut in the middle, else words cut at the end. */
@Composable
private fun PartLabel(text: String, mono: Boolean, modifier: Modifier) {
    Prose(
        text,
        modifier,
        style = if (mono) Lettering.codeSmall else Lettering.caption,
        color = Hue.textMuted,
        maxLines = 1,
        overflow = if (mono) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
    )
}

/** A heading's count: caption lettering a little tighter than its own, never cut. */
@Composable
private fun PartCount(text: String, color: Color) {
    Prose(
        text,
        style = Lettering.caption.copy(letterSpacing = TRAIL_SPACING),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Visible,
    )
}

/** The padding a picker's scrolling list gives its content: a little room under the last row, none elsewhere. */
@Composable
internal fun listFoot(): PaddingValues = PaddingValues(bottom = LIST_FOOT)

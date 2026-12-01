package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.SearchInput
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import androidx.compose.ui.graphics.RectangleShape
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

// ─── Shared parts of the pickers ───

/**
 * A picker's search box, the kit's: a lens before the words, a cross to clear them.
 * [onClose]: the cross always shows and closes the search instead (Home's, [closeLabel] for TalkBack).
 */
@Composable
internal fun FindBox(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, onClose: (() -> Unit)? = null, closeLabel: String? = null) {
    // The kit's search box (docs/DESIGN.md, "The kit").
    SearchInput(value, onChange, placeholder, modifier, onClose = onClose, closeLabel = closeLabel)
}

/** A part of a picker's list: its name (tracked caps, or a folder in mono), a hairline, a count. */
@Composable
internal fun PartTitle(label: String, mono: Boolean = false, trail: String? = null, trailColor: Color = Hue.textDim, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp).semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
        val most = Modifier.widthIn(max = 240.dp)
        val console = LocalConsole.current
        if (mono) Prose(label, style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = if (console != null) Modifier.weight(1f, fill = false) else most)
        else Prose(if (console != null) label else label.uppercase(), style = Lettering.caption, color = Hue.textMuted, maxLines = 1, modifier = if (console != null) Modifier.weight(1f, fill = false) else most)
        Spacer(Modifier.width(10.dp))
        // The Console look's headings have no rule.
        if (console != null) Spacer(Modifier.weight(0.001f)) else Box(Modifier.weight(1f).height(1.dp).background(Hue.rule))
        if (trail != null) {
            Spacer(Modifier.width(10.dp))
            Prose(trail, style = Lettering.caption.copy(letterSpacing = Lettering.caption.letterSpacing * 0.5f), color = trailColor, maxLines = 1)
        }
    }
}

/** The nav bar's height, below a picker's list. */
@Composable
internal fun listFoot(): androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(bottom = 14.dp)

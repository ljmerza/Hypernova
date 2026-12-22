package io.github.ljmerza.nebrio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.theme.Hue

/**
 * A small pill that is a control (owner, 2026-12-20; docs/DESIGN.md, "The kit"): [content] side by side inside a rounded
 * outline and a faint fill, both in [tint], the whole pill the target, at least [minWidth] by [minHeight]. Its fill is
 * lighter while a pointer is over it, and it is lit ([lit]: the outline in full and the fill in [tint]) while what it
 * stands for is on. A reader hears it as a button saying [said], also its click label. It is no more than a target
 * and its words: the reach past it for a finger, and what a pointer is owed beyond the fill (the hand), are its host's.
 */
@Composable
fun PillKey(
    said: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = Hue.textDim, lit: Boolean = false,
    minWidth: Dp = 48.dp, minHeight: Dp = 32.dp, content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val shape = RoundedCornerShape(minHeight / 2)
    val fill = when {
        hovered -> Hue.text.copy(alpha = 0.16f)
        lit -> tint.copy(alpha = 0.12f)
        else -> Hue.text.copy(alpha = 0.05f)
    }
    val outline = if (lit || hovered) tint else tint.copy(alpha = 0.55f)
    Row(
        modifier
            .defaultMinSize(minWidth, minHeight)
            .background(fill, shape)
            .border(1.dp, outline, shape)
            .hoverable(source)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = said, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

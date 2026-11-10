package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Dp
import com.prudnikweb.hypernova.ui.theme.LocalConsole

/* What the kit's parts change in the Console look (docs/DESIGN.md, "The Console look"), where a pop-up provides it. */

/** A label's words: Atlas's tracked capitals, or as given (sentence case) in the Console look. */
@Composable
fun consoleCase(words: String): String = if (LocalConsole.current != null) words else words.uppercase()

/** A box's corners: Atlas's rounding ([radius]; null is a circle), or square in the Console look. */
@Composable
fun Modifier.choiceShape(radius: Dp?): Modifier = clip(
    when {
        LocalConsole.current != null -> RectangleShape
        radius == null -> CircleShape
        else -> RoundedCornerShape(radius)
    },
)

package com.prudnikweb.hypernova.ui.changes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** Colours and type for both pages, supplied by the host. */
data class ChangesLook(
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val warning: Color,
    val danger: Color,
    val rule: Color,
    /** The header band's fill. */
    val band: Color,
    /** The background of an added row. */
    val addedWash: Color,
    /** The background of a removed row. */
    val removedWash: Color,
    val codeKeyword: Color,
    val codeText: Color,
    val codeNumber: Color,
    val codeComment: Color,
    val heading: TextStyle,
    val body: TextStyle,
    val small: TextStyle,
    /** Monospaced. */
    val code: TextStyle,
)

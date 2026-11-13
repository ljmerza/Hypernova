package com.prudnikweb.hypernova.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextLayoutResult

fun hasClickLabel(label: String?): SemanticsMatcher =
    SemanticsMatcher("click label = $label") { n ->
        n.config.getOrNull(SemanticsActions.OnClick) != null && n.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

fun hasButtonRole(): SemanticsMatcher =
    SemanticsMatcher("role Button") { it.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Button }

/** The colour a text node was laid out in. */
fun SemanticsNodeInteraction.textColor(): Color {
    val results = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
    return results.first().layoutInput.style.color
}

fun SemanticsNodeInteraction.textMaxLines(): Int {
    val results = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
    return results.first().layoutInput.maxLines
}

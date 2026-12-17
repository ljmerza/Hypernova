package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.ui.theme.Hue

/**
 * A find's snippet with each of its marks (inclusive ranges, kept inside the snippet) in the highlight. History's
 * and the phone's own are private to their files, so the session list's is this one, written once here.
 */
internal fun foundSnippet(hit: TextHit): AnnotatedString = buildAnnotatedString {
    val text = hit.snippet
    append(text)
    hit.marks.forEach { range ->
        val start = range.first.coerceAtLeast(0)
        val end = (range.last + 1).coerceAtMost(text.length)
        if (start < end) addStyle(SpanStyle(color = Hue.highlight), start, end)
    }
}

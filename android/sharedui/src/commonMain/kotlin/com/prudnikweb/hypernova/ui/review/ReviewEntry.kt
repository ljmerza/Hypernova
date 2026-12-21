package com.prudnikweb.hypernova.ui.review

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * A system's own Review changes for an isolated session (docs/PROTOCOL.md, "Review and bring back"): the [label] its entries carry and what
 * [open]ing one does for the session of that id.
 */
class ReviewEntry(val label: String, val open: (sessionId: String) -> Unit)

/** The system's Review changes entry, or null where it has none (no entry is drawn, so the phone is as it was). */
val LocalReviewEntry: ProvidableCompositionLocal<ReviewEntry?> = staticCompositionLocalOf { null }

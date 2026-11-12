package com.prudnikweb.hypernova.data.files

/** The smallest text zoom a file view allows: 70% of the look's sizes. */
const val TextZoomMin = 0.7f

/** The largest text zoom a file view allows: twice the look's sizes. */
const val TextZoomMax = 2f

/** [zoom] brought into [TextZoomMin]..[TextZoomMax]; NaN or an infinity gives 1. */
fun clampTextZoom(zoom: Float): Float =
    if (zoom.isNaN() || zoom.isInfinite()) 1f else zoom.coerceIn(TextZoomMin, TextZoomMax)

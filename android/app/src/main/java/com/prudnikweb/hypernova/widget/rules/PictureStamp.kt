package com.prudnikweb.hypernova.widget.rules

/** The time a picture carries: when what it shows was last known to be current (wall clock ms; 0: never). */
object PictureStamp {
    /**
     * [has] is the model's own time; [lastHeard] the largest time any computer was last heard from (0: never);
     * [lastPicture] the last picture's time and [kept] the kept model's (0: none).
     */
    fun of(paired: Boolean, has: Long, live: Boolean, now: Long, lastHeard: Long, lastPicture: Long, kept: Long): Long = when {
        !paired || has > 0 -> has
        live -> now
        // Even when a link still looks open: a process the system froze can't tell.
        lastHeard > 0 -> lastHeard
        lastPicture > 0 -> lastPicture
        kept > 0 -> kept
        else -> 0L
    }
}

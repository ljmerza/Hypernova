package com.prudnikweb.hypernova.widget.rules

import org.junit.Assert.assertEquals
import org.junit.Test

class NeedsStampTest {
    private fun stamp(
        paired: Boolean = true,
        has: Long = 0,
        live: Boolean = false,
        now: Long = 10_000,
        heard: Long = 0,
        last: Long = 0,
        kept: Long = 0,
    ) = PictureStamp.of(paired = paired, has = has, live = live, now = now, lastHeard = heard, lastPicture = last, kept = kept)

    @Test fun anUnpairedModelKeepsItsTime() {
        assertEquals(0L, stamp(paired = false, live = true, heard = 5, last = 6, kept = 7))
        assertEquals(3L, stamp(paired = false, has = 3, live = true))
    }

    @Test fun aModelWithATimeKeepsIt() = assertEquals(42L, stamp(has = 42, live = true, heard = 5))

    @Test fun aLiveModelIsNow() = assertEquals(10_000L, stamp(live = true, heard = 5, last = 6, kept = 7))

    @Test fun otherwiseWhenLastHeard() = assertEquals(5L, stamp(heard = 5, last = 6, kept = 7))

    @Test fun elseTheLastPicturesTime() = assertEquals(6L, stamp(last = 6, kept = 7))

    @Test fun elseTheKeptModels() = assertEquals(7L, stamp(kept = 7))

    @Test fun elseNever() = assertEquals(0L, stamp())
}

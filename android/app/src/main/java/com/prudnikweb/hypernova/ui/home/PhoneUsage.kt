package com.prudnikweb.hypernova.ui.home

import android.content.res.Resources
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.ui.usage.UsageClock
import com.prudnikweb.hypernova.ui.usage.UsageSection

/** The usage pop-up's section for [u], in the phone's own resources: `AllowanceCards.kt` (in `sharedui`) builds it from words. */
internal fun usageSection(u: UsageSlot<Station>, now: Long, res: Resources, clock: UsageClock): UsageSection? = usageSection(u, now, res.strings, clock)

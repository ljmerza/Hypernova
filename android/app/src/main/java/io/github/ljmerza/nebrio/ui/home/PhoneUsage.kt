package io.github.ljmerza.nebrio.ui.home

import android.content.res.Resources
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.strings
import io.github.ljmerza.nebrio.ui.usage.UsageClock
import io.github.ljmerza.nebrio.ui.usage.UsageSection

/** The usage pop-up's section for [u], in the phone's own resources: `AllowanceCards.kt` (in `sharedui`) builds it from words. */
internal fun usageSection(u: UsageSlot<Station>, now: Long, res: Resources, clock: UsageClock): UsageSection? = usageSection(u, now, res.strings, clock)

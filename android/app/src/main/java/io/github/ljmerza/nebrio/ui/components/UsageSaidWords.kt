package io.github.ljmerza.nebrio.ui.components

import android.content.res.Resources
import io.github.ljmerza.nebrio.data.UsageWindow
import io.github.ljmerza.nebrio.data.strings

/** [usageSaid] from a screen that has the phone's Resources, as formatDuration has. */
fun usageSaid(res: Resources, name: String, p: UsageWindow, resetAt: String? = null): String = usageSaid(res.strings, name, p, resetAt)

package io.github.ljmerza.nebrio.ui.usage

/** How a window's figure is coloured by the panel's bars: quiet, from 80% amber, spent or limited red. */
enum class UsageTone { Quiet, Warn, Danger }

/** The fullest window of a usage panel's sections, as the panel says it: its whole [percent] and its [tone]. */
data class FullestUsage(val percent: Int, val tone: UsageTone)

/**
 * The fullest of every window the panel draws (each agent's 5 hours, 7 days and each model's week), with the figure the panel
 * shows on its row and the bar's colour; null with no window at all. A window that has hit its limit counts as spent.
 */
fun fullestUsage(sections: List<UsageSection>): FullestUsage? {
    val fullest = sections.flatMap { it.rows }.maxByOrNull { if (it.limited) 1f else it.used } ?: return null
    val tone = when (barTone(fullest)) {
        BarMood.Normal -> UsageTone.Quiet
        BarMood.Warn -> UsageTone.Warn
        BarMood.Danger -> UsageTone.Danger
    }
    return FullestUsage(percentOf(fullest.used), tone)
}

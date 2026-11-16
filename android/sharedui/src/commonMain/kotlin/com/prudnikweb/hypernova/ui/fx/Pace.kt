// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.fx

/**
 * How fast something on screen moves. The shared animation clock gives each pace its own number of frames a second
 * (see [FrameBudget.fps]), and every pace gets fewer frames as the phone warms. Other code relies on the ordinals:
 * keep these three, in this order.
 */
enum class Pace {
    /** The fastest pace, for movement the owner is watching happen. */
    Live,

    /** For marks that loop in place to say a state. */
    Calm,

    /** For very slow drift. */
    Slow,
}

/**
 * How warm the phone is, as a level: [COOL] draws everything as designed, and each warmer level draws less.
 * Battery saver counts as at least [WARM] for the frame rates.
 */
object Heat {
    /** Cool: everything as designed. */
    const val COOL = 0

    /** Warm, or battery saver on: fewer frames. */
    const val WARM = 1

    /** Hot: fewer frames still; slow drift and the film grain hold still. */
    const val HOT = 2

    /** Critical (or anything warmer): the fewest frames, and the edge bars stop blurring live. */
    const val CRITICAL = 3
}

/** How much drawing each kind of movement may do at a given heat. */
object FrameBudget {
    /** Frames a second for each heat level from COOL to CRITICAL, by pace ordinal. */
    private val table = arrayOf(
        intArrayOf(30, 20, 15, 10), // Live
        intArrayOf(30, 20, 15, 10), // Calm
        intArrayOf(5, 4, 0, 0), // Slow
    )

    private val grainTable = intArrayOf(12, 8, 0, 0)

    /** The level that counts for frame rates: the warmer of [heat] and battery saver's WARM, within COOL..CRITICAL. */
    private fun effective(heat: Int, powerSave: Boolean): Int {
        val h = if (powerSave) maxOf(heat, Heat.WARM) else heat
        return h.coerceIn(Heat.COOL, Heat.CRITICAL)
    }

    /**
     * Frames a second for things moving at [pace] when the phone is at [heat] (a [Heat] level) and battery saver is
     * [powerSave]; 0 means the pace holds still. Live and Calm never drop under 10; Slow holds still from HOT on.
     */
    fun fps(pace: Pace, heat: Int, powerSave: Boolean): Int = table[pace.ordinal][effective(heat, powerSave)]

    /**
     * How many times a second the film grain over every screen shows a new noise pattern; 0 holds it still. Battery
     * saver always holds it still. Never more than [Pace.Calm]'s frames at the same heat.
     */
    fun grainFps(heat: Int, powerSave: Boolean): Int =
        if (powerSave) 0 else grainTable[effective(heat, false)]

    /** Whether the film grain changes at all: true exactly when [grainFps] is above 0. */
    fun grainMoves(heat: Int, powerSave: Boolean): Boolean = grainFps(heat, powerSave) > 0

    /**
     * Whether the bars at the screen's edges blur what scrolls under them live (true below CRITICAL), or show a
     * still fill instead (from CRITICAL on).
     */
    fun liveBlur(heat: Int): Boolean = heat < Heat.CRITICAL
}

/** Turns what Android reports about the phone's temperature into a [Heat] level. */
object HeatPolicy {
    /** Android's thermal status: none. */
    const val STATUS_NONE = 0

    /** Android's thermal status: light. */
    const val STATUS_LIGHT = 1

    /** Android's thermal status: moderate. */
    const val STATUS_MODERATE = 2

    /** Android's thermal status: severe. */
    const val STATUS_SEVERE = 3

    /** Headroom at which each level from WARM to CRITICAL is reached, by level − 1. */
    private val rising = floatArrayOf(0.85f, 0.95f, 1.0f)

    /** Headroom under which each level from WARM to CRITICAL is left, by level − 1. */
    private val falling = floatArrayOf(0.78f, 0.88f, 0.93f)

    /**
     * The heat level from Android's thermal [status] (0 none … 6 shutdown) and its thermal [headroom] forecast (1.0
     * is where throttling gets hard; `NaN` when the phone couldn't say, negative when it can't forecast), given the
     * level the app is at now, [previous]. The answer is the warmer of the status's level (no memory) and the
     * headroom's level (with a margin between rising and falling thresholds so it doesn't flap), within
     * COOL..CRITICAL.
     */
    fun level(status: Int, headroom: Float, previous: Int): Int {
        val fromStatus = when {
            status <= STATUS_LIGHT -> Heat.COOL
            status == STATUS_MODERATE -> Heat.WARM
            status == STATUS_SEVERE -> Heat.HOT
            else -> Heat.CRITICAL
        }
        val fromHeadroom = when {
            headroom.isNaN() -> previous
            headroom < 0f -> Heat.COOL
            else -> {
                val up = highest(rising, headroom)
                if (up > previous) {
                    up
                } else {
                    val down = highest(falling, headroom)
                    if (down < previous) down else previous
                }
            }
        }
        return maxOf(fromStatus, fromHeadroom).coerceIn(Heat.COOL, Heat.CRITICAL)
    }

    /** The highest level whose threshold in [thresholds] [headroom] is at or above; COOL when none. */
    private fun highest(thresholds: FloatArray, headroom: Float): Int {
        var level = Heat.COOL
        for (i in thresholds.indices) if (headroom >= thresholds[i]) level = i + 1
        return level
    }
}

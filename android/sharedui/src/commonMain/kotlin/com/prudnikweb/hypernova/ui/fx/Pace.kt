package com.prudnikweb.hypernova.ui.fx

/**
 * How fast something on screen moves. The shared animation clock gives each pace its own number of frames a second
 * (see [FrameAllowance.frameRate]), and every pace gets fewer frames as the phone warms. Other code relies on the ordinals:
 * keep these three, in this order.
 */
enum class Tempo {
    /** The fastest pace, for movement the owner is watching happen. */
    Brisk,

    /** For marks that loop in place to say a state. */
    Gentle,

    /** For very slow drift. */
    Drowsy,
}

/**
 * How warm the phone is, as a level: [EASY] draws everything as designed, and each warmer level draws less.
 * Battery saver counts as at least [BUSY] for the frame rates.
 */
object Load {
    /** Cool: everything as designed. */
    const val EASY = 0

    /** Warm, or battery saver on: fewer frames. */
    const val BUSY = 1

    /** Hot: fewer frames still; slow drift and the film grain hold still. */
    const val HEAVY = 2

    /** Critical (or anything warmer): the fewest frames, and the edge bars stop blurring live. */
    const val MAXED = 3
}

/** How much drawing each kind of movement may do at a given heat. */
object FrameAllowance {
    /** Frames a second for each heat level from EASY to MAXED, by pace ordinal. */
    private val table = arrayOf(
        intArrayOf(30, 20, 15, 10), // Brisk
        intArrayOf(30, 20, 15, 10), // Gentle
        intArrayOf(5, 4, 0, 0), // Drowsy
    )

    private val grainTable = intArrayOf(12, 8, 0, 0)

    /** The level that counts for frame rates: the warmer of [heat] and battery saver's BUSY, within EASY..MAXED. */
    private fun effective(heat: Int, powerSave: Boolean): Int {
        val h = if (powerSave) maxOf(heat, Load.BUSY) else heat
        return h.coerceIn(Load.EASY, Load.MAXED)
    }

    /**
     * Frames a second for things moving at [pace] when the phone is at [heat] (a [Load] level) and battery saver is
     * [powerSave]; 0 means the pace holds still. Brisk and Gentle never drop under 10; Drowsy holds still from HEAVY on.
     */
    fun frameRate(pace: Tempo, heat: Int, powerSave: Boolean): Int = table[pace.ordinal][effective(heat, powerSave)]

    /**
     * How many times a second the film grain over every screen shows a new noise pattern; 0 holds it still. Battery
     * saver always holds it still. Never more than [Tempo.Gentle]'s frames at the same heat.
     */
    fun grainRate(heat: Int, powerSave: Boolean): Int =
        if (powerSave) 0 else grainTable[effective(heat, false)]

    /** Whether the film grain changes at all: true exactly when [grainRate] is above 0. */
    fun grainShifts(heat: Int, powerSave: Boolean): Boolean = grainRate(heat, powerSave) > 0

    /**
     * Whether the bars at the screen's edges blur what scrolls under them live (true below MAXED), or show a
     * still fill instead (from MAXED on).
     */
    fun frostLive(heat: Int): Boolean = heat < Load.MAXED
}

/** Turns what Android reports about the phone's temperature into a [Load] level. */
object LoadRules {
    /** Android's thermal status: none. */
    const val THERMAL_CLEAR = 0

    /** Android's thermal status: light. */
    const val THERMAL_MILD = 1

    /** Android's thermal status: moderate. */
    const val THERMAL_MEDIUM = 2

    /** Android's thermal status: severe. */
    const val THERMAL_HIGH = 3

    /** Headroom at which each level from BUSY to MAXED is reached, by level − 1. */
    private val rising = floatArrayOf(0.85f, 0.95f, 1.0f)

    /** Headroom under which each level from BUSY to MAXED is left, by level − 1. */
    private val falling = floatArrayOf(0.78f, 0.88f, 0.93f)

    /**
     * The heat level from Android's thermal [status] (0 none … 6 shutdown) and its thermal [headroom] forecast (1.0
     * is where throttling gets hard; `NaN` when the phone couldn't say, negative when it can't forecast), given the
     * level the app is at now, [previous]. The answer is the warmer of the status's level (no memory) and the
     * headroom's level (with a margin between rising and falling thresholds so it doesn't flap), within
     * EASY..MAXED.
     */
    fun grade(status: Int, headroom: Float, previous: Int): Int {
        val fromStatus = when {
            status <= THERMAL_MILD -> Load.EASY
            status == THERMAL_MEDIUM -> Load.BUSY
            status == THERMAL_HIGH -> Load.HEAVY
            else -> Load.MAXED
        }
        val fromHeadroom = when {
            headroom.isNaN() -> previous
            headroom < 0f -> Load.EASY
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
        return maxOf(fromStatus, fromHeadroom).coerceIn(Load.EASY, Load.MAXED)
    }

    /** The highest level whose threshold in [thresholds] [headroom] is at or above; EASY when none. */
    private fun highest(thresholds: FloatArray, headroom: Float): Int {
        var level = Load.EASY
        for (i in thresholds.indices) if (headroom >= thresholds[i]) level = i + 1
        return level
    }
}

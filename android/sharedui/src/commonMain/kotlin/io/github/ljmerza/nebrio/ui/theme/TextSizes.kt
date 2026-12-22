package io.github.ljmerza.nebrio.ui.theme

/** Settings → Display → Text size: what each choice multiplies the system's font scale by. Each app keeps the pick its own way. */
object TextSizes {
    const val SMALL = 0.85f
    const val DEFAULT = 1f
    const val LARGE = 1.15f
    val ALL = listOf(SMALL, DEFAULT, LARGE)
}

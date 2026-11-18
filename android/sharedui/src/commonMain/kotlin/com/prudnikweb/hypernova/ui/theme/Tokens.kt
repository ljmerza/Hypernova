// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.UiFonts

/**
 * The colours a theme chooses, as few as they can be: everything else derives from them ([HN]). Only
 * Atlas's own set exists today; a theme selector (docs/LATER.md, L109) would swap this one value.
 */
@Immutable
class Palette(
    /** The page, behind everything. */
    val space: Color,
    /** Text, and the chart's lines. */
    val ink: Color,
    /** Quiet text. */
    val dim: Color,
    /** Hairlines. */
    val line: Color,
    /** Working: at work, primary, success. */
    val live: Color,
    /** Needs you: approvals, waiting. */
    val ask: Color,
    /** Limits, errors, deny. */
    val stop: Color,
    /** At rest: an idle mark. */
    val idle: Color,
    /** The chart's stipple. */
    val light: Color,
    /** The brightest highlight. */
    val glow: Color,
)

/**
 * Atlas (owner, 2026-11-01): near-black navy and warm parchment, verdigris for working and amber for
 * needs you. docs/concepts/art on the `art-concepts` branch measured the two apart under colour
 * blindness (OKLab 0.22 in normal vision, 0.15 deutan, 0.17 protan, 0.27 tritan, against today's mint
 * and amber's 0.12 deutan), and each state's mark has a shape of its own besides.
 */
val AtlasColors = Palette(
    space = Color(0xFF060A17),
    ink = Color(0xFFF1E9D6),
    dim = Color(0xFF8E8C80),
    line = Color(0xFF252A3A),
    live = Color(0xFF6FE0C2),
    ask = Color(0xFFFFA63C),
    stop = Color(0xFFEE4468),
    idle = Color(0xFF7E7D74),
    light = Color(0xFFE7DAB8),
    glow = Color(0xFFF8F0DC),
)

/** [a] and [b] mixed by [k] in plain sRGB, as the concept's surfaces are. */
private fun mix(a: Color, b: Color, k: Float) = Color(a.red + (b.red - a.red) * k, a.green + (b.green - a.green) * k, a.blue + (b.blue - a.blue) * k)

/** The app's colours, all from one [Palette] (the widget's and the terminal's repeat them as text: ui/theme is the source). */
object HN {
    private val p = AtlasColors

    // Surfaces: the page, then ink laid over it. Not pure black.
    val bg = p.space
    val bg950 = mix(p.space, Color.Black, 0.35f)
    val bg900 = mix(p.space, p.ink, 0.045f)
    val bg800 = mix(p.space, p.ink, 0.075f)
    val bg700 = mix(p.space, p.ink, 0.12f)

    val line = p.line
    val lineSoft = bg800
    val lineStrong = mix(p.space, p.ink, 0.26f)

    val ink = p.ink
    val inkMuted = mix(p.dim, p.ink, 0.42f)
    val inkDim = p.dim
    val inkGhost = lineStrong

    /** An idle mark. */
    val idle = p.idle

    // The accent: working, primary, success.
    val accent = p.live
    val accentBright = mix(p.live, p.glow, 0.5f)
    val accentDim = mix(p.live, p.space, 0.38f)

    // "Needs you" and failures.
    val amber = p.ask
    val danger = p.stop

    /** The chart's stipple (fx/Atlas.kt). */
    val chartLight = p.light
}

/**
 * Space tokens (docs/DESIGN.md, "Spacing"). Screens take them through the layout pieces in
 * `components/ScreenEdges.kt`, never as numbers of their own (scripts/arch-check.py, `screen-side-margin`).
 */
object Spacing {
    /**
     * The screen's side margin, the same at both sides of every screen (owner, 2026-11-09): where a screen's
     * outermost edges sit, so they line up with the status bar's clock and battery above them. 12dp is read
     * off a screenshot of the owner's phone (the clock about 13dp in, the battery about 11dp), so it's an
     * estimate, and this is the one place it's set.
     */
    val side: Dp = 12.dp
}

/** Motion tokens. */
object Motion {
    /** The signature expo-out curve: cubic-bezier(.16, 1, .3, 1). */
    val Expo = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    const val FAST = 150
    const val DIALOG = 180
    const val REVEAL = 500
    const val SECTION = 600
}

/** The app's fonts ([UiFonts]). With no app behind it (a plain JVM test that names a style) there's nothing to load them from, and nothing that draws. */
val PlusJakartaSans: FontFamily = SharedUi.installed?.fonts?.let { f -> FontFamily(f.sans(200), f.sans(400), f.sans(500), f.sans(600), f.sans(700)) } ?: FontFamily.Default
val JetBrainsMono: FontFamily = SharedUi.installed?.fonts?.let { f -> FontFamily(f.mono(400), f.mono(500), f.mono(700)) } ?: FontFamily.Default
/** The Font setting's third choice ([FontChoice.Noto]): Regular and Bold, so a 500 draws as 400 and a 600 as 700. */
val NotoSans: FontFamily = SharedUi.installed?.fonts?.let { f -> FontFamily(f.noto(400), f.noto(700)) } ?: FontFamily.Default
private val MONO_FEATURES: String? = SharedUi.installed?.fonts?.monoFeatures

/**
 * Type scale. Weight 500 almost everywhere, as in 0stems. Tabular figures; no stylistic set, so the letters are as the
 * face draws them (Plus Jakarta Sans's ss01 would swap a dozen of them). The words' styles are in the face the
 * Font setting gives Atlas's screens ([Faces.sans]: Plus Jakarta Sans, or Noto Sans), read as the screen draws, so a change shows at
 * once; [mono] and [monoSmall] are JetBrains Mono whatever is chosen.
 */
object Type {
    private const val FEATURES = "tnum"

    /** The words' styles in one face. */
    private class Words(face: FontFamily) {
        val display = TextStyle(
            fontFamily = face, fontWeight = FontWeight(500), fontSize = 34.sp,
            lineHeight = 34.sp * 0.98f, letterSpacing = (-0.03).em, fontFeatureSettings = FEATURES,
        )
        val title = TextStyle(
            fontFamily = face, fontWeight = FontWeight(500), fontSize = 22.sp,
            lineHeight = 26.sp, letterSpacing = (-0.015).em, fontFeatureSettings = FEATURES,
        )
        val heading = TextStyle(
            fontFamily = face, fontWeight = FontWeight(500), fontSize = 16.sp,
            lineHeight = 21.sp, letterSpacing = (-0.01).em, fontFeatureSettings = FEATURES,
        )
        val body = TextStyle(
            fontFamily = face, fontWeight = FontWeight(500), fontSize = 15.sp,
            lineHeight = 22.sp, fontFeatureSettings = FEATURES,
        )
        val small = TextStyle(
            fontFamily = face, fontWeight = FontWeight(500), fontSize = 13.sp,
            lineHeight = 18.sp, fontFeatureSettings = FEATURES,
        )
        val label = TextStyle(
            fontFamily = face, fontWeight = FontWeight(600), fontSize = 10.sp,
            lineHeight = 12.sp, letterSpacing = 0.18.em, fontFeatureSettings = FEATURES,
        )
        val wordmark = TextStyle(
            fontFamily = face, fontWeight = FontWeight(200), fontSize = 20.sp,
            lineHeight = 22.sp, letterSpacing = (-0.02).em,
        )
    }

    private val jakarta by lazy { Words(PlusJakartaSans) }
    private val noto by lazy { Words(NotoSans) }
    private val words: Words get() = if (Faces.choice == FontChoice.Noto) noto else jakarta

    val display: TextStyle get() = words.display
    val title: TextStyle get() = words.title
    val heading: TextStyle get() = words.heading
    val body: TextStyle get() = words.body
    val small: TextStyle get() = words.small
    /** Tiny tracked uppercase eyebrow. Callers uppercase the text. */
    val label: TextStyle get() = words.label
    val wordmark: TextStyle get() = words.wordmark
    val mono = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight(400), fontSize = 12.sp,
        lineHeight = 18.sp, letterSpacing = 0.em, fontFeatureSettings = MONO_FEATURES,
    )
    val monoSmall = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight(400), fontSize = 11.sp,
        lineHeight = 16.sp, fontFeatureSettings = MONO_FEATURES,
    )
}

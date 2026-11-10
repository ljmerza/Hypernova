package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontFamily
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.Spacing

/**
 * The Console look in Atlas's colours (docs/DESIGN.md, "The Console look"; owner, 2026-11-10): D's square boxes and one
 * face for words over the star chart that stays behind every screen: JetBrains Mono unless the Font setting chose another
 * ([Faces.words]). Everything comes from the tokens, so a theme moves it too.
 *
 * The boxes are bg900 at 90%: dark enough that the chart's stipple and lines don't show through under words (they show
 * faintly at the edges and between the cards), light enough to be seen as a box on the page's near-black. Their outline is
 * a line a little stronger than [HN.line], which on its own all but vanished over the chart's grid.
 */
@Composable
fun atlasConsoleLook(): ConsoleLook {
    // The Font setting's face for words (Faces.words): read here, so every piece follows a change at once.
    val words = Faces.words
    return remember(words) { lookWith(words) }
}

/**
 * [look] for code: the exact command in [com.prudnikweb.hypernova.ui.console.ConsoleCommand]'s box, which stays monospaced
 * whatever the Font setting gives the words ([Faces.code]). With Console the two are the same face.
 */
fun consoleCodeLook(look: ConsoleLook): ConsoleLook = if (look.mono == Faces.code) look else look.copy(mono = Faces.code)

private fun lookWith(words: FontFamily): ConsoleLook =
    ConsoleLook(
        ground = HN.bg950,
        panel = HN.bg900.copy(alpha = PANEL),
        pressed = HN.bg700.copy(alpha = 0.96f),
        line = HN.lineStrong.copy(alpha = 0.55f).compositeOver(HN.bg900),
        ink = HN.ink,
        muted = HN.inkMuted,
        dim = HN.inkDim,
        ask = HN.amber,
        live = HN.accent,
        stop = HN.danger,
        idle = HN.inkDim,
        mono = words,
        textScale = 1f,
        side = Spacing.side,
    )

/** How much of the chart a box hides: see [atlasConsoleLook]. */
private const val PANEL = 0.9f

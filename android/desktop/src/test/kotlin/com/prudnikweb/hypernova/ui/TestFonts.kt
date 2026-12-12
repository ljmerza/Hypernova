package com.prudnikweb.hypernova.ui

import androidx.compose.ui.text.font.FontFamily
import com.prudnikweb.hypernova.desktop.DesktopUiPlatform
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.theme.CodeFont
import com.prudnikweb.hypernova.ui.theme.PlusJakartaSans

/**
 * The app's own fonts, for a test that measures text: the files the app bundles, through [SharedUi.install] as the app
 * starts, never the fonts this machine happens to have. Compose's FontFamily.Monospace and Default are whatever the
 * system finds (Noto Sans Mono on one machine, DejaVu Sans Mono on a CI runner), and their sizes differ.
 */
object TestFonts {
    init {
        SharedUi.install(DesktopUiPlatform)
    }

    /** JetBrains Mono: code, and every word in the Console pieces with the Console font. */
    val code: FontFamily get() = bundled(CodeFont)

    /** Plus Jakarta Sans: words on the screens in Atlas's look. */
    val words: FontFamily get() = bundled(PlusJakartaSans)

    // The palette reads the install once, when it's first used: used before this, it has the system's font for good.
    private fun bundled(f: FontFamily): FontFamily =
        f.also { check(it != FontFamily.Default) { "the palette was read before SharedUi.install: use TestFonts first" } }
}

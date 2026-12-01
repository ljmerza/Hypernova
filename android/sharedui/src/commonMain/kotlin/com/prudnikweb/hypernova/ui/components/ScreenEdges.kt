package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.theme.Spacing

// A screen's outermost edges, on the one side margin (Spacing.side; owner, 2026-11-09: they line up with the
// status bar's clock and battery). Every screen takes the margin through these, never as a number of its own:
// scripts/arch-check.py's `screen-side-margin` fails a literal there. Padding inside a card, a sheet or a row
// is the card's own, and stays a number.

/**
 * A screen's scrolling column or list: the side margin at both sides, and [top] and [bottom] as the screen
 * needs (its bars). For a list whose rows run to the edges (a row's touch target, a divider), pad the rows'
 * words with [screenSides] instead.
 */
fun screenPadding(top: Dp = 0.dp, bottom: Dp = 0.dp): PaddingValues =
    PaddingValues(start = Spacing.side, top = top, end = Spacing.side, bottom = bottom)

/**
 * On the side margin at both sides: a card's outer edge, a section's label row (a [Ribbon] over its cards), a
 * line of words, anything in a list or a column whose other items run to the screen's edges.
 */
fun Modifier.screenSides(): Modifier = padding(horizontal = Spacing.side)

/** The same at one side only: something on the margin at its start whose end is kept by what's beside it. */
fun Modifier.screenStart(): Modifier = padding(start = Spacing.side)

/** How far a round button's drawn circle sits inside its touch target ([MarkButton]: 40dp in 48dp). */
val TargetInset: Dp = 4.dp

/**
 * A top bar's row (a screen's Back, title and buttons; Home's logo and buttons). What's drawn at its ends
 * starts and ends on the margin: [startInset] and [endInset] are how far its first and last parts are drawn
 * inside their touch targets ([TargetInset] for a [MarkButton], 0 for a pill, a chip or the logo), so the
 * target reaches into the margin and the drawing doesn't.
 */
fun Modifier.barSides(startInset: Dp = 0.dp, endInset: Dp = 0.dp): Modifier =
    padding(start = (Spacing.side - startInset).coerceAtLeast(0.dp), end = (Spacing.side - endInset).coerceAtLeast(0.dp))

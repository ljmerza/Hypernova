package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.LocalConsole

/* A picker's rows, on both systems: each is the kit's PickRow (components/KitRows.kt), with this mark at its end. */

/** A row's end when it's the one chosen: a mint check; else the same room, empty. */
@Composable
internal fun PickedMark(selected: Boolean) {
    Box(Modifier.width(28.dp), contentAlignment = Alignment.CenterEnd) {
        if (selected) Emblem(Mark.Tick, size = 16.dp, color = LocalConsole.current?.live ?: Hue.highlight, stroke = 1.8.dp)
    }
}

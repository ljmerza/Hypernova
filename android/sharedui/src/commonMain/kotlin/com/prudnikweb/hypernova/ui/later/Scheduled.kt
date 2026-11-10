package com.prudnikweb.hypernova.ui.later

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.later.WaitingItem
import com.prudnikweb.hypernova.data.later.groupScheduled
import com.prudnikweb.hypernova.data.later.placeWords

/**
 * Everything scheduled, across sessions and new sessions, in three groups: `Needs you`, `Repeating`, `Once`.
 * It scrolls by itself. Sent items are left out.
 */
@Composable
fun ScheduledList(
    items: List<WaitingItem>,
    sessionName: (String) -> String?,
    look: LaterLook,
    nowMs: Long,
    onOpen: (WaitingItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val groups = remember(items) { groupScheduled(items) }
    if (groups.isEmpty) {
        Column(
            modifier.fillMaxWidth().padding(contentPadding).padding(horizontal = look.side, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LText(LaterWords.nothingScheduled(), look.body, look.ink, Modifier.fillMaxWidth())
            LText(LaterWords.nothingScheduledHint(), look.small, look.muted, Modifier.fillMaxWidth())
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding) {
        group("needs", LaterWords.needsYou(), groups.needsYou, look, nowMs, sessionName, onOpen)
        group("repeating", LaterWords.repeating(), groups.repeating, look, nowMs, sessionName, onOpen)
        group("once", LaterWords.once(), groups.once, look, nowMs, sessionName, onOpen)
    }
}

private fun LazyListScope.group(
    key: String,
    heading: String,
    items: List<WaitingItem>,
    look: LaterLook,
    nowMs: Long,
    sessionName: (String) -> String?,
    onOpen: (WaitingItem) -> Unit,
) {
    if (items.isEmpty()) return
    item(key = "heading-$key") {
        LText(
            heading, look.small, look.muted,
            Modifier.padding(start = look.side, end = look.side, top = 16.dp, bottom = 4.dp).fillMaxWidth().semantics { heading() },
        )
    }
    items(items, key = { "item-${it.id}" }) { item ->
        LaterRow(item, look, nowMs, placeWords(item, sessionName), onOpen = { onOpen(item) })
    }
}

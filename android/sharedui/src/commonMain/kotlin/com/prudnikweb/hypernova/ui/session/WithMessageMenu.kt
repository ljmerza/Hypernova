package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.chat.LocalSelectableText
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource

/** The words a message's menu acts on: the owner's message's or a reply's, when not blank. */
internal fun Post.menuText(): String? = when (this) {
    is Post.Mine -> content
    is Post.Reply -> content
    else -> null
}?.takeIf { it.isNotBlank() }

@Composable
internal fun WithMessageMenu(item: Post, onMenu: ((Post) -> Unit)?, content: @Composable (Modifier) -> Unit) {
    if (onMenu == null || item.menuText() == null) {
        content(Modifier)
        return
    }
    val label = stringResource(Str.chat_message_actions)
    val haptics by rememberUpdatedState(rememberHaptics())
    val latestItem by rememberUpdatedState(item)
    val latestOnMenu by rememberUpdatedState(onMenu)
    // Made again only for another message or other words: a reply streams in, and a new modifier would drop a press.
    val menu = remember(item.rowId, label) {
        SharedUi.platform.input.messageMenu(
            Modifier,
            label,
            pressed = { haptics.longPress() },
            open = { latestOnMenu(latestItem) },
        )
    }
    CompositionLocalProvider(LocalSelectableText provides !SharedUi.platform.input.menuTakesThePress) {
        content(menu)
    }
}

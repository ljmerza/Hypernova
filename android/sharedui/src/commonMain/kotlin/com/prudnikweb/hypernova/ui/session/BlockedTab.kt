package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.platform.rememberHaptics

import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.BlockedCall
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// A session's blocked calls (docs/PROTOCOL.md, "Blocked calls"; owner, 2026-10-29): calls refused
// without him, auto mode's classifier or nobody answering for 10 minutes, each with Allow & retry
// and Dismiss. They live in the session sheet's Permissions part (owner, 2026-10-30: no Chat |
// Blocked switch over the chat); the strip's mark says while any wait (UsageStrip.kt).

/** A blocked call's tag: "mcp__github__create_issue" → "create issue", as the approval card's band says it. */
private fun toolTag(tool: String): String = tool.substringAfterLast("__").replace('_', ' ').ifBlank { tool }

/**
 * The calls, newest first, in the session sheet (a plain column: the sheet scrolls, and a lazy
 * list can't be measured inside it). [onRetried]: once an Allow & retry went out (Claude runs it
 * again in the chat). [onLoaded]: the first answer is in, so the sheet can bring them into view.
 * [onEmptied]: the last one was retried or dismissed (the sheet closes then, not before: owner, 2026-10-30).
 */
@Composable
internal fun BlockedCalls(hub: Station, session: Chat, onRetried: () -> Unit, onLoaded: () -> Unit = {}, onEmptied: () -> Unit = {}) {
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    val calls = remember(session.ref) { mutableStateListOf<BlockedCall>() }
    var loaded by remember(session.ref) { mutableStateOf(false) }
    var error by remember(session.ref) { mutableStateOf<String?>(null) }
    var busy by remember(session.ref) { mutableStateOf<String?>(null) }
    var reload by remember(session.ref) { mutableLongStateOf(0L) }
    val retried = stringResource(Str.blocked_retried)
    val loadedNow by rememberUpdatedState(onLoaded)
    fun show(list: List<BlockedCall>) {
        calls.clear()
        calls.addAll(list)
    }
    // The count changes with every call that's refused, retried or dismissed (here or elsewhere): read again.
    LaunchedEffect(session.ref, session.blockedCalls, reload) {
        hub.blocked(session.ref)
            .onSuccess { show(it); error = null }
            .onFailure { error = it.message }
        if (!loaded) {
            loaded = true
            loadedNow()
        }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(30_000) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            !loaded -> BusyLine(stringResource(Str.blocked_loading))
            error != null && calls.isEmpty() -> Column {
                Prose(error.orEmpty(), style = Lettering.main, color = Hue.alarm)
                Spacer(Modifier.height(12.dp))
                Button(stringResource(Str.try_again), { reload++ })
            }
            calls.isEmpty() -> Prose(stringResource(Str.blocked_empty), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 4.dp))
            else -> Prose(stringResource(Str.blocked_intro), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(horizontal = 4.dp))
        }
        for (call in calls) key(call.id) {
            BlockedRow(
                call, now, enabled = busy == null,
                onRetry = {
                    busy = call.id
                    appScope.launch {
                        try {
                            hub.retryBlocked(session.ref, call.id)
                                .onSuccess { show(it); toast(retried); onRetried(); if (it.isEmpty()) onEmptied() }
                                .onFailure { toast(it.message.orEmpty()) }
                        } finally {
                            busy = null
                        }
                    }
                },
                onDismiss = {
                    busy = call.id
                    appScope.launch {
                        try {
                            hub.dismissBlocked(session.ref, call.id)
                                .onSuccess { show(it); if (it.isEmpty()) onEmptied() }
                                .onFailure { toast(it.message.orEmpty()) }
                        } finally {
                            busy = null
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** One blocked call: its tool, why and when, what it would run in mono, whole, then Dismiss and Allow & retry. */
@Composable
private fun BlockedRow(call: BlockedCall, now: Long, enabled: Boolean, onRetry: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    // The kit's card, outlined in the ask's colour as the approval card is.
    Card(modifier, edge = kitLook().ask) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Prose(toolTag(call.tool).uppercase(), style = Lettering.caption, color = Hue.caution, maxLines = 1, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            Prose(agoShort(call.at, now), style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        Prose(
            when {
                call.reason == BlockedCall.AWAY -> stringResource(Str.blocked_reason_away)
                call.why != null -> stringResource(Str.blocked_reason_auto_why, call.why)
                else -> stringResource(Str.blocked_reason_auto)
            },
            style = Lettering.fine, color = Hue.textMuted,
        )
        if (call.target.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            // As the approval card draws a command: "$ " before a shell command, "› " before the rest. Whole, never cut: Allow
            // & retry is only ever beside the whole command ("Rules that stand").
            val text = buildAnnotatedString {
                withStyle(SpanStyle(color = Hue.caution)) { append(if (call.tool == "Bash") "$ " else "› ") }
                withStyle(SpanStyle(color = Hue.text)) { append(call.target) }
            }
            BasicText(
                text, style = Lettering.code,
                modifier = Modifier
                    .fillMaxWidth()
                    .choiceShape(10.dp)
                    .background(Hue.ground.copy(alpha = 0.9f))
                    .border(1.dp, Hue.rule, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(Str.blocked_dismiss), onDismiss, Modifier.weight(1f), kind = ButtonKind.Quiet, enabled = enabled)
            Button(
                stringResource(Str.blocked_retry),
                {
                    haptics.confirm()
                    onRetry()
                },
                Modifier.weight(1.2f), kind = ButtonKind.Main, enabled = enabled,
            )
        }
    }
}

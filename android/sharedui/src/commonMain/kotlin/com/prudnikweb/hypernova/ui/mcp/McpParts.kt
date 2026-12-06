package com.prudnikweb.hypernova.ui.mcp

import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.wordsNow

import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.McpLiveTool
import com.prudnikweb.hypernova.data.McpLogin
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/*
 * What Settings' MCP screens and the session sheet's MCP tab say the same way, in one place: a status's word and colour, a scope's word,
 * a tool's row and sheet, and the sign-in sheet. Nothing here talks to a hub.
 */

/** The status's word. Null: not asked yet, or it isn't in the answer. */
internal fun mcpStatusWord(status: String?): Str = when (status) {
    Mcp.CONNECTED -> Str.mcp_s_connected
    Mcp.FAILED -> Str.mcp_s_failed
    Mcp.NEEDS_AUTH -> Str.mcp_s_needs_auth
    Mcp.PENDING -> Str.mcp_s_pending
    Mcp.DISABLED -> Str.mcp_s_disabled
    Mcp.WAITING -> Str.mcp_s_waiting
    Mcp.REJECTED -> Str.mcp_s_rejected
    else -> Str.mcp_s_unknown
}

@Composable
internal fun mcpStatusColor(status: String?): Color = when (status) {
    Mcp.CONNECTED -> Hue.highlight
    Mcp.FAILED, Mcp.NEEDS_AUTH, Mcp.WAITING -> Hue.caution
    else -> Hue.textDim
}

internal fun mcpScopeWord(scope: String): Str = when (scope) {
    Mcp.USER -> Str.mcp_scope_user
    Mcp.LOCAL -> Str.mcp_scope_local
    Mcp.PROJECT -> Str.mcp_scope_project
    Mcp.SETTINGS -> Str.mcp_scope_settings
    Mcp.PLUGIN -> Str.mcp_scope_plugin
    "managed", "enterprise" -> Str.mcp_scope_managed
    "claudeai" -> Str.mcp_scope_claudeai
    else -> Str.mcp_scope_plugin
}

@Composable
internal fun mcpToolMark(readOnly: Boolean?, destructive: Boolean?): String? = when {
    destructive == true -> stringResource(Str.mcp_a_destructive)
    readOnly == true -> stringResource(Str.mcp_a_read_only)
    else -> null
}

@Composable
internal fun McpToolRow(name: String, description: String?, mark: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Prose(name, style = Lettering.codeSmall, color = Hue.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            description?.let {
                Spacer(Modifier.height(2.dp))
                Prose(it, style = Lettering.fine, color = Hue.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        mark?.let {
            Spacer(Modifier.width(10.dp))
            Prose(it, style = Lettering.fine, color = Hue.textDim, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Emblem(Mark.Caret, size = 12.dp, color = Hue.textDim)
    }
}

/** What each hint says, for a flag the server gave. Its own claim: nothing checks it. */
@Composable
internal fun McpAnnotationLines(readOnly: Boolean?, destructive: Boolean?, idempotent: Boolean?, openWorld: Boolean?) {
    val lines = listOfNotNull(
        readOnly?.let { stringResource(if (it) Str.mcp_h_read_only else Str.mcp_h_writes) },
        destructive?.let { stringResource(if (it) Str.mcp_h_destructive else Str.mcp_h_not_destructive) },
        idempotent?.let { stringResource(if (it) Str.mcp_h_idempotent else Str.mcp_h_not_idempotent) },
        openWorld?.let { stringResource(if (it) Str.mcp_h_open else Str.mcp_h_closed) },
    )
    if (lines.isEmpty()) return
    Spacer(Modifier.height(12.dp))
    Prose(consoleCase(stringResource(Str.mcp_tool_says)), style = Lettering.caption, color = Hue.textDim)
    Spacer(Modifier.height(4.dp))
    lines.forEach { Prose(it, style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(vertical = 1.dp)) }
}

/** All that's known of a tool the server itself couldn't be asked about. [why]: why that's all. */
@Composable
internal fun McpLiveToolSheet(t: McpLiveTool, why: String, onDismiss: () -> Unit) {
    PopupSheet(t.name, onDismiss) {
        Prose(t.name, style = Lettering.banner, color = Hue.text)
        McpAnnotationLines(t.readOnly.takeIf { it }, t.destructive.takeIf { it }, null, t.openWorld.takeIf { it })
        Spacer(Modifier.height(8.dp))
        Prose(why, style = Lettering.fine, color = Hue.textDim)
    }
}

/**
 * A sign-in from the phone: the page opens in the browser, which at the end goes to an address on localhost that
 * a phone can't open. That address, pasted here, finishes it on the server.
 */
@Composable
internal fun McpLoginSheet(l: McpLogin, onCancel: () -> Unit, onFinish: (String, (String?) -> Unit) -> Unit) {
    val res = wordsNow()
    val browser = SharedUi.platform.device.browser()
    val toast = LocalFlash.current
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    PopupSheet(stringResource(Str.mcp_sign_in), onCancel) {
        Prose(stringResource(Str.mcp_sign_in), style = Lettering.banner, color = Hue.text)
        Spacer(Modifier.height(6.dp))
        Prose(stringResource(Str.mcp_login_body), style = Lettering.fine, color = Hue.textMuted)
        Spacer(Modifier.height(10.dp))
        Button(stringResource(Str.mcp_login_open), {
            // The browser itself: it holds any sign-in the owner already has there.
            l.url?.let { u -> browser.open(u) { toast(res.getString(Str.about_github_no_browser)) } }
        }, kind = ButtonKind.Main)
        Spacer(Modifier.height(12.dp))
        MultiLineInput(address, { address = it }, placeholder = "http://localhost:…", code = true, said = stringResource(Str.mcp_login_address), minLines = 1)
        trouble?.let { Prose(it, style = Lettering.fine, color = Hue.caution, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(Str.mcp_login_finish), {
                busy = true
                trouble = null
                onFinish(address) { err -> trouble = err; busy = false }
            }, enabled = address.isNotBlank() && !busy)
            Button(stringResource(Str.abort), onCancel, kind = ButtonKind.Quiet)
        }
    }
}

/** What an agent's settings couldn't fetch, and another try, unless the server is too old for them. */
@Composable
internal fun AgentSettingsFailure(e: Throwable?, fallback: String, onRetry: () -> Unit) {
    Column(Modifier) {
        Prose(e?.message?.takeIf { it.isNotBlank() } ?: fallback, style = Lettering.fine, color = Hue.caution)
        if (e !is com.prudnikweb.hypernova.data.AgentSettingsTooOld) {
            Spacer(Modifier.height(10.dp))
            Button(stringResource(Str.redo_attempt), onRetry)
        }
    }
}

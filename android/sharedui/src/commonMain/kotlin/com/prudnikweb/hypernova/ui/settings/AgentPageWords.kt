package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.McpFolder
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.stringResource

/** The folder an agent's page looks from, as a person reads it: the home folder's own words, else its name. */
@Composable
@ReadOnlyComposable
fun agentFolderName(folders: List<McpFolder>, id: String): String =
    folders.firstOrNull { it.id == id }?.takeIf { it.id != Mcp.HOME }?.name ?: stringResource(Str.mcp_home)

/** A mark with no words of its own, as the app shows it: as it is on the phone, with its words on hover where there's a pointer. */
typealias SaidMark = @Composable (words: String, mark: @Composable () -> Unit) -> Unit

val PlainMark: SaidMark = { _, mark -> mark() }

package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.data.Str

/** What a settings page that couldn't be read says, with Try again: the MCP page's own ([McpFailure]), for the pages each app lays out itself. */
@Composable
fun PageFailure(e: Throwable?, fallback: Str, onRetry: () -> Unit) = McpFailure(e, fallback, onRetry)

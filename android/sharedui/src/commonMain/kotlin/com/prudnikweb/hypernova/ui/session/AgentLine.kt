package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.CodexLlm
import com.prudnikweb.hypernova.ui.home.CodexLlmSheet
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.ui.components.LabelChip
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.home.codexLlmName
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.components.engineName
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

internal fun moveTarget(hub: Station, s: Chat): String? = when {
    s.movedTo != null -> null
    s.codex -> EngineKind.CLAUDE
    hub.codex?.canMoveTo == true -> EngineKind.CODEX
    else -> null
}

@Composable
internal fun EngineLine(codex: Boolean, onClick: () -> Unit) {
    val way = stringResource(if (codex) Str.engine_move_to_claude else Str.engine_move_to_codex)
    ListRow(
        title = consoleCase(stringResource(Str.engine_worker)),
        // The row is one merged target; its description is what a screen reader speaks for it.
        modifier = Modifier.semantics { contentDescription = way },
        detail = way,
        onClick = onClick,
        onClickLabel = way,
        trailing = { LabelChip(engineName(codex)) },
    )
}

@Composable
internal fun CodexLlmPicker(hub: Station, s: Chat, onDismiss: () -> Unit) {
    val life = LocalLifeScope.current
    val flash = LocalFlash.current
    var models by remember { mutableStateOf<List<CodexLlm>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val current = s.llm.ifEmpty { null }
    // Words for the flash, read here in composition and kept for the coroutine below.
    val words = wordsNow()

    LaunchedEffect(hub) {
        hubAnswer { hub.codexLlms() }
            .onSuccess { models = it }
            .onFailure { models = emptyList(); note = it.message }
    }

    CodexLlmSheet(models, note, current, null, true, { model, effort ->
        onDismiss()
        if (model != current || effort != null) {
            val known = models
            life.launch {
                hubAnswer { hub.changeCodexLlm(s.ref, model, effort) }
                    .onSuccess {
                        if (it.fromNextRound) {
                            val name = codexLlmName(known, model, words.getString(Str.llm_caption_standard))
                            flash(words.getString(Str.llm_following_round, name))
                        }
                    }
                    .onFailure { flash(it.message ?: "") }
            }
        }
    }, onDismiss = onDismiss)
}

/** Runs one call to the hub, turning a thrown failure into a failed result (cancellation still cancels). */
private suspend fun <T> hubAnswer(call: suspend () -> Result<T>): Result<T> =
    try { call() } catch (c: CancellationException) { throw c } catch (e: Exception) { Result.failure(e) }

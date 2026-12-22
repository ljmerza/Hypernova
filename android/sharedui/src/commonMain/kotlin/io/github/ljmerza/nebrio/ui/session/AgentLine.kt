package io.github.ljmerza.nebrio.ui.session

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
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.CodexLlm
import io.github.ljmerza.nebrio.ui.home.CodexLlmSheet
import io.github.ljmerza.nebrio.data.EngineKind
import io.github.ljmerza.nebrio.ui.components.LabelChip
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.home.codexLlmName
import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.ui.components.engineName
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow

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

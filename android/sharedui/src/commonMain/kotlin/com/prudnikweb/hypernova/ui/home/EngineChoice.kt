package com.prudnikweb.hypernova.ui.home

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.session.ChatDrawer
import com.prudnikweb.hypernova.data.CodexLlm
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.data.LlmNames
import com.prudnikweb.hypernova.ui.components.MenuAnchor
import com.prudnikweb.hypernova.ui.components.SelectRow
import com.prudnikweb.hypernova.ui.components.SplitChoice
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.LabelChip
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.data.byValue
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

@Composable
internal fun EngineChoice(agent: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: (String) -> Boolean = { true }) {
    SplitChoice(
        options = listOf(
            EngineKind.CLAUDE to stringResource(Str.engine_worker_claude),
            EngineKind.CODEX to stringResource(Str.engine_worker_codex),
        ),
        value = if (agent == EngineKind.CODEX) EngineKind.CODEX else EngineKind.CLAUDE,
        onChange = onChange,
        modifier = modifier,
        enabled = enabled,
    )
}

internal fun codexLlmName(models: List<CodexLlm>?, value: String?, fallback: String): String =
    models?.byValue(value)?.name ?: value?.let { LlmNames.short(it) } ?: fallback

@Composable
internal fun CodexLlmSheet(
    models: List<CodexLlm>?,
    note: String?,
    model: String?,
    effort: String?,
    withEffort: Boolean,
    onDone: (model: String?, effort: String?) -> Unit,
    under: MenuAnchor? = null,
    onDismiss: () -> Unit,
) {
    val title = stringResource(Str.llm)
    var picked by rememberSaveable { mutableStateOf(model) }
    var chosenEffort by rememberSaveable { mutableStateOf(effort) }
    ChatDrawer(title = title, onDismiss = onDismiss, under = under) {
        Prose(title, Modifier.padding(horizontal = 20.dp).padding(top = 8.dp).semantics { heading() }, style = Lettering.banner)
        Prose(
            stringResource(Str.engine_llms_note),
            Modifier.padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 12.dp),
            style = Lettering.fine,
            color = Hue.textDim,
        )
        when {
            models == null -> BusyLine(stringResource(Str.engine_pulling_llms), Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            models.isEmpty() -> CodexRow(
                name = stringResource(Str.llm_caption_standard),
                tagged = false,
                under = note,
                chosen = true,
                onClick = { if (!withEffort) onDone(null, null) },
            )
            else -> {
                val current = models.byValue(picked)
                for (m in models) {
                    CodexRow(
                        name = m.name,
                        tagged = m.isUsual,
                        under = m.about,
                        chosen = current?.setTo == m.setTo,
                        onClick = {
                            if (!withEffort) onDone(m.setTo, null)
                            else {
                                picked = m.setTo
                                if (chosenEffort != null && chosenEffort !in m.thinkingLevels) chosenEffort = null
                            }
                        },
                    )
                }
                if (withEffort && current != null && current.thinkingLevels.size > 1) {
                    val e = chosenEffort
                    val shown = e?.takeIf { it in current.thinkingLevels }
                        ?: current.usualEffort?.takeIf { it in current.thinkingLevels }
                        ?: current.thinkingLevels.first()
                    Spacer(Modifier.height(8.dp))
                    PartTitle(stringResource(Str.engine_reasoning), modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
                    SplitChoice(
                        options = current.thinkingLevels.map { it to effortName(it) },
                        value = shown,
                        onChange = { chosenEffort = it },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    )
                }
            }
        }
        if (withEffort && models != null) {
            Button(
                text = stringResource(Str.engine_complete),
                onClick = { onDone(picked, chosenEffort) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 12.dp),
                kind = ButtonKind.Main,
            )
        }
    }
}

/** One of Codex's models as a radio-style row: its name, the default's tag, a quiet line under it. */
@Composable
private fun CodexRow(name: String, tagged: Boolean, under: String?, chosen: Boolean, onClick: () -> Unit) {
    val words = wordsNow()
    val said = listOfNotNull(words.getString(Str.starter_line_spoken, name), under?.takeIf { it.isNotBlank() }).joinToString(" ")
    SelectRow(onClick = onClick, modifier = Modifier.padding(horizontal = 8.dp), chosen = chosen, radio = true, said = said, min = 64.dp) {
        Spacer(Modifier.width(12.dp))
        Column(
            Modifier.weight(1f).align(Alignment.CenterVertically).padding(vertical = 10.dp).semantics { hideFromAccessibility() },
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Prose(name, Modifier.weight(1f, fill = false), style = Lettering.main)
                if (tagged) LabelChip(stringResource(Str.llm_caption_standard), compact = true)
            }
            if (!under.isNullOrBlank()) Prose(under, style = Lettering.fine, color = Hue.textDim)
        }
        Row(Modifier.align(Alignment.CenterVertically).padding(start = 8.dp, end = 4.dp)) { PickedMark(chosen) }
    }
}

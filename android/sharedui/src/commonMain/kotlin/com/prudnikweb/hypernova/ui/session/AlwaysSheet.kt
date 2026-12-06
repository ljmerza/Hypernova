package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AlwaysDraft
import com.prudnikweb.hypernova.data.AlwaysScope
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.components.EntryCaption
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

// The Always sheet (IDEAS PA2, PA3; docs/PROTOCOL.md, "Approvals"): opened by the approval card's
// own Always, so the card in the chat stays as it was. Claude Code's rule, editable, with quick ways
// to widen it, and where it goes: this session, this project (its local settings file) or
// everywhere. Claude Code saves it itself. The sheet is the confirm: Always allow answers.

/** The scope's words on the sheet. */
@Composable
internal fun alwaysScopeTitle(s: AlwaysScope): String = stringResource(
    when (s) {
        AlwaysScope.Session -> Str.always_scope_session
        AlwaysScope.Project -> Str.always_scope_project
        AlwaysScope.Everywhere -> Str.always_scope_everywhere
    },
)

/** What choosing the scope means, under the choice. */
@Composable
private fun alwaysScopeBody(s: AlwaysScope): String = stringResource(
    when (s) {
        AlwaysScope.Session -> Str.always_scope_session_body
        AlwaysScope.Project -> Str.always_scope_project_body
        AlwaysScope.Everywhere -> Str.always_scope_everywhere_body
    },
)

/**
 * Claude Code's rules for [item] ([Post.Permit.alwaysRules]), editable, and where they go. Always
 * allow hands [onSave] the answer, and the caller answers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlwaysSheet(item: Post.Permit, onDismiss: () -> Unit, onSave: (Ruling.AlwaysAs) -> Unit) {
    var draft by remember(item.rowId) { mutableStateOf(AlwaysDraft.of(item.alwaysRules, item.alwaysScope)) }
    val title = stringResource(Str.verify_forever_heading)
    PopupSheet(title, onDismiss) {
        Prose(title, style = Lettering.headline)
        Spacer(Modifier.height(6.dp))
        Prose(
            (if (item.function == "Bash") "$ " else "${item.function}: ") + item.subline.lineSequence().firstOrNull().orEmpty(),
            style = Lettering.code, color = Hue.textMuted,
        )
        // Why it asked (WhyAsked.kt): an ask rule here means an allow rule won't stop the next ask.
        item.why?.let {
            Spacer(Modifier.height(6.dp))
            WhyLine(it)
        }
        Spacer(Modifier.height(16.dp))
        EntryCaption(stringResource(if (draft.texts.size > 1) Str.always_rules else Str.always_rule))
        val parsed = draft.parsed
        draft.texts.forEachIndexed { i, text ->
            if (i > 0) Spacer(Modifier.height(12.dp))
            val rule = parsed[i]
            TextInput(
                text, { draft = draft.edit(i, it) },
                code = true, error = if (rule == null) stringResource(Str.always_bad_rule) else null,
                said = stringResource(Str.always_rule),
                keyboard = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            )
            if (rule != null && rule.content == null) {
                Spacer(Modifier.height(6.dp))
                Prose(stringResource(Str.always_whole_tool, rule.tool), style = Lettering.fine, color = Hue.caution)
            }
            // Quick ways to widen it, and back to Claude Code's own once changed.
            val back = draft.suggestedAt(i)
            val wider = rule?.widenings().orEmpty()
            if (back != null || wider.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (w in wider) AlwaysRuleChip(w.toString()) { draft = draft.set(i, w) }
                    if (back != null) AlwaysRuleChip(stringResource(Str.always_suggested), quiet = true) { draft = draft.edit(i, back) }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        EntryCaption(stringResource(Str.always_where))
        Segments(AlwaysScope.entries.map { it to alwaysScopeTitle(it) }, draft.scope, { draft = draft.copy(scope = it) })
        Spacer(Modifier.height(8.dp))
        Prose(alwaysScopeBody(draft.scope), style = Lettering.fine, color = Hue.textDim)
        Spacer(Modifier.height(18.dp))
        // Cancel and Always allow sit together at the end of the row.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(stringResource(Str.abort), onDismiss, kind = ButtonKind.Quiet)
            Button(stringResource(Str.always_save), { onSave(Ruling.AlwaysAs(draft.scope, draft.rules)) }, kind = ButtonKind.Main, enabled = draft.valid)
        }
    }
}

/** A rule to widen to (or, [quiet], back to Claude Code's own), as the kit's button, its words whole. */
@Composable
private fun AlwaysRuleChip(text: String, quiet: Boolean = false, onClick: () -> Unit) {
    Button(text, onClick, kind = if (quiet) ButtonKind.Quiet else ButtonKind.Outline)
}

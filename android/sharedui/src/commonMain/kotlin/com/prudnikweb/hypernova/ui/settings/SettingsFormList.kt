package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.FormChoice
import com.prudnikweb.hypernova.data.FormProblem
import com.prudnikweb.hypernova.data.FormRow
import com.prudnikweb.hypernova.data.JsonFold
import com.prudnikweb.hypernova.data.JsonRows
import com.prudnikweb.hypernova.data.ProblemException
import com.prudnikweb.hypernova.data.SettingsFormLogic
import com.prudnikweb.hypernova.data.SettingsFormReply
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.MarkButton
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.OptionDot
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.components.SwitchMark
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * The rows of an agent's settings, generated from what the server sends: one control per kind, nothing per setting. [onScreen]: a
 * setting with a screen of its own, by the server's name for it. Each system lays this out in its own frame.
 */
@Composable
fun SettingsFormList(form: SettingsFormState, onScreen: (String) -> Unit, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues()) {
    val strings = wordsNow()
    val r = form.reply
    val data = r?.getOrNull()
    val server = form.hub.computer.name
    val groups = form.groups(strings)
    LazyColumn(modifier, contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "search") {
            TextInput(form.query, { form.query = it }, placeholder = stringResource(Str.sf_search), said = stringResource(Str.sf_search))
        }
        when {
            r == null -> item(key = "loading") { BusyLine(stringResource(Str.pulling), Modifier.padding(vertical = 8.dp)) }
            r.isFailure -> item(key = "failure") {
                val e = r.exceptionOrNull()
                Column(Modifier.padding(vertical = 8.dp)) {
                    Prose(e?.message?.takeIf { it.isNotBlank() } ?: stringResource(Str.sf_err), style = Lettering.fine, color = Hue.caution)
                    // Trying again can't make an older server newer.
                    if (e !is AgentSettingsTooOld) {
                        Spacer(Modifier.height(10.dp))
                        Button(stringResource(Str.redo_attempt), { form.again() })
                    }
                }
            }
            data != null -> {
                item(key = "about") { About(data, form.codex, server) }
                data.undo?.takeIf { data.hash != null }?.let { offer ->
                    item(key = "undo") {
                        KitScreen { Card(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, enabled = form.saving == null) { form.undo() }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Prose(stringResource(Str.as_undo_row), style = Lettering.main, color = Hue.text)
                                    Prose(offer.key, style = Lettering.codeSmall, color = Hue.textDim)
                                }
                                Emblem(Mark.Refresh, size = 14.dp, color = Hue.textMuted)
                            }
                        } }
                    }
                }
                if (groups.isEmpty() && data.rows.isNotEmpty()) item(key = "none") { Prose(stringResource(Str.sf_none), style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(vertical = 8.dp)) }
                for (group in groups) {
                    item(key = "group:${group.id}") { Ribbon(group.title, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) }
                    items(group.rows, key = { "row:${it.key}" }) { row ->
                        FormRowView(row, form, data.canChange, onScreen)
                        ThinRule(Modifier.fillMaxWidth())
                    }
                }
                if (data.hiddenKeys > 0) item(key = "hidden-keys") { Prose(stringResource(Str.sf_hidden_keys, data.hiddenKeys), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(vertical = 8.dp)) }
            }
        }
    }
}

@Composable
private fun About(data: SettingsFormReply, codex: Boolean, server: String) {
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (data.whyNot) {
            AgentSettingsFile.LINK -> Prose(stringResource(Str.as_why_link, server), style = Lettering.fine, color = Hue.caution)
            AgentSettingsFile.READ_ONLY -> Prose(stringResource(Str.as_why_read_only, server), style = Lettering.fine, color = Hue.caution)
            AgentSettingsFile.NO_FOLDER -> Prose(stringResource(Str.as_why_no_folder, server), style = Lettering.fine, color = Hue.caution)
        }
        when (data.state) {
            AgentSettingsFile.MALFORMED -> Prose(stringResource(Str.sf_state_malformed), style = Lettering.fine, color = Hue.caution)
            AgentSettingsFile.UNREADABLE -> if (data.whyNot != AgentSettingsFile.LINK) Prose(stringResource(Str.sf_state_unreadable), style = Lettering.fine, color = Hue.caution)
        }
        Prose(stringResource(if (codex) Str.sf_scope_codex else Str.sf_scope_claude), style = Lettering.fine, color = Hue.textMuted)
        Prose(stringResource(Str.sf_source, data.from, data.checkedAgainst), style = Lettering.fine, color = Hue.textDim)
    }
}

@Composable
private fun rowTitle(row: FormRow): String = formWords(row.key)?.let { stringResource(it.first) } ?: row.title

@Composable
private fun rowBody(row: FormRow): String = formWords(row.key)?.let { stringResource(it.second) } ?: row.description

@Composable
private fun valueWords(key: String, value: String): String = formValueWord(key, value)?.let { stringResource(it) } ?: value

/** What's there, in a line. Not set always reads as not set, with what that means if the schema says. */
@Composable
private fun statusLine(row: FormRow): String = when {
    row.state == FormRow.OPAQUE -> stringResource(Str.sf_in_file)
    !row.isSet -> when {
        row.defaultOn != null -> stringResource(Str.sf_not_set_default, stringResource(if (row.defaultOn == true) Str.sf_on else Str.sf_off))
        row.defaultWords != null -> stringResource(Str.sf_not_set_default, valueWords(row.key, row.defaultWords!!))
        else -> stringResource(Str.sf_not_set)
    }
    row.hidden > 0 && row.control != FormRow.JSON -> stringResource(Str.sf_set_hidden)
    row.on != null -> stringResource(if (row.on == true) Str.sf_on else Str.sf_off)
    row.string != null -> valueWords(row.key, row.string!!)
    row.number != null -> row.number!!
    row.items != null -> row.items!!.joinToString(", ").ifEmpty { stringResource(Str.sf_set_mark) }
    else -> stringResource(Str.sf_set_mark)
}

@Composable
private fun FormRowView(row: FormRow, form: SettingsFormState, canChange: Boolean, onScreen: (String) -> Unit) {
    val title = rowTitle(row)
    val isOpen = form.open == row.key
    val link = row.control == FormRow.LINK
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                    if (link) row.screen?.let(onScreen) else form.toggle(row.key)
                }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Prose(title, style = Lettering.main, color = Hue.text)
                Prose(row.key, style = Lettering.codeSmall, color = Hue.textFaint)
                if (!link) Prose(statusLine(row), style = Lettering.fine, color = if (row.isSet) Hue.highlight else Hue.textDim, maxLines = 2)
                else formScreenWords(row.screen)?.let { Prose(stringResource(it), style = Lettering.fine, color = Hue.textDim) }
            }
            Spacer(Modifier.width(12.dp))
            when {
                link -> Emblem(Mark.Caret, size = 12.dp, color = Hue.textDim)
                row.control == FormRow.SWITCH && canChange -> Box(
                    Modifier
                        .size(58.dp, 44.dp)
                        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Switch, enabled = form.saving == null) { form.save(row, !row.showsOn) }
                        .semantics {
                            contentDescription = title
                            toggleableState = ToggleableState(row.showsOn)
                        },
                    contentAlignment = Alignment.Center,
                ) { SwitchMark(row.showsOn) }
                else -> Emblem(if (isOpen) Mark.Rise else Mark.Caret, size = 12.dp, color = Hue.textDim)
            }
        }
        if (isOpen && !link) FormRowDetails(row, form, canChange)
        form.trouble?.takeIf { it.first == row.key }?.let { (_, words) ->
            Prose(words, style = Lettering.fine, color = Hue.caution, modifier = Modifier.padding(bottom = 8.dp))
        }
        if (form.saving == row.key) BusyLine(stringResource(Str.as_saving), Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun FormRowDetails(row: FormRow, form: SettingsFormState, canChange: Boolean) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val body = rowBody(row)
        if (body.isNotEmpty()) Prose(body, style = Lettering.fine, color = Hue.textMuted)
        Prose(stringResource(formAppliesWords(row.applies) ?: Str.sf_when_unknown), style = Lettering.fine, color = Hue.textDim)
        if (row.notRead) form.current?.let { Prose(stringResource(Str.sf_not_read, it.checkedAgainst), style = Lettering.fine, color = Hue.caution) }
        if (row.notInSchema) Prose(stringResource(Str.sf_not_in_schema), style = Lettering.fine, color = Hue.textDim)
        else formAskWords(row.asks)?.let { Prose(stringResource(it), style = Lettering.fine, color = Hue.caution) }
        when {
            row.readOnly != null -> {
                formReadOnlyWords(row.readOnly)?.let { Prose(stringResource(it), style = Lettering.fine, color = Hue.textDim) }
                row.json?.let { Prose(it, style = Lettering.codeSmall, color = Hue.textMuted) }
            }
            !canChange -> row.json?.let { Prose(it, style = Lettering.codeSmall, color = Hue.textMuted) }
            else -> when (row.control) {
                FormRow.PICK -> PickControl(row, form)
                FormRow.TEXT -> TextControl(row, form)
                FormRow.NUMBER -> NumberControl(row, form)
                FormRow.LIST -> ListControl(row, form)
                FormRow.JSON -> JsonControl(row, form)
                else -> {}
            }
        }
        if (row.removable && canChange) Button(stringResource(Str.sf_remove), { form.remove(row) }, kind = ButtonKind.Quiet, enabled = form.saving == null)
    }
}

@Composable
private fun formProblemText(p: FormProblem): String {
    val (words, args) = formProblemWords(p)
    return if (args.isEmpty()) stringResource(words) else stringResource(words, *args)
}

/** Bypass and the like are never among the choices: a file holding one shows it in the row's line, and can move off it. */
@Composable
private fun PickControl(row: FormRow, form: SettingsFormState) {
    Column {
        row.choices.forEach { c -> key(c.text ?: c.on.toString()) { FormChoiceRow(row, c, form) } }
    }
}

@Composable
private fun FormChoiceRow(row: FormRow, c: FormChoice, form: SettingsFormState) {
    val value = c.text ?: c.on.toString()
    val selected = row.isSet && (c.text != null && (row.string == c.text || (row.key == "permissions.defaultMode" && row.string == "manual" && c.text == "default")) || c.on != null && row.on == c.on)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton, enabled = form.saving == null) { if (!selected) form.save(row, c.wire) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OptionDot(selected)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Prose(c.label ?: valueWords(row.key, value), style = Lettering.main, color = Hue.text)
            formValueLine(row.key, value)?.let { Prose(stringResource(it), style = Lettering.fine, color = Hue.textDim) }
        }
    }
}

@Composable
private fun TextControl(row: FormRow, form: SettingsFormState) {
    val hidden = row.hidden > 0
    val shown = form.drafts[row.key] ?: if (hidden) "" else row.string.orEmpty()
    val problem = form.drafts[row.key]?.let { SettingsFormLogic.textProblem(row.rules, it) }
    TextInput(
        shown,
        { typed -> if (typed == (if (hidden) "" else row.string.orEmpty())) form.drafts.remove(row.key) else form.drafts[row.key] = typed },
        placeholder = if (hidden) stringResource(Str.sf_hidden) else "",
        code = true,
        error = problem?.let { formProblemText(it) },
        said = rowTitleWords(row),
    )
    Button(stringResource(Str.raw_save), { form.drafts[row.key]?.let { form.save(row, it) } }, kind = ButtonKind.Main, enabled = form.drafts[row.key] != null && problem == null && form.saving == null)
}

@Composable
private fun rowTitleWords(row: FormRow): String = rowTitle(row)

@Composable
private fun NumberControl(row: FormRow, form: SettingsFormState) {
    val shown = form.drafts[row.key] ?: row.number.orEmpty()
    val parsed = form.drafts[row.key]?.let { SettingsFormLogic.numberOf(row.rules, it) }
    val problem = (parsed?.exceptionOrNull() as? ProblemException)?.problem
    TextInput(
        shown,
        { typed -> if (typed == row.number.orEmpty()) form.drafts.remove(row.key) else form.drafts[row.key] = typed },
        placeholder = row.defaultWords.orEmpty(),
        code = true,
        error = problem?.let { formProblemText(it) },
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        said = rowTitleWords(row),
    )
    Button(stringResource(Str.raw_save), { parsed?.getOrNull()?.let { form.save(row, it) } }, kind = ButtonKind.Main, enabled = parsed?.isSuccess == true && form.saving == null)
}

@Composable
private fun ListControl(row: FormRow, form: SettingsFormState) {
    val items = form.lists[row.key] ?: row.items.orEmpty()
    val adding = form.adding[row.key].orEmpty()
    val problem = SettingsFormLogic.listProblem(row.rules, items).takeIf { form.lists[row.key] != null }
    fun change(next: List<String>) {
        if (next == row.items.orEmpty()) form.lists.remove(row.key) else form.lists[row.key] = next
    }
    items.forEachIndexed { i, item ->
        key(i, item) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Prose(item, style = Lettering.codeSmall, color = Hue.text, modifier = Modifier.weight(1f))
                MarkButton(Mark.Close, stringResource(Str.sf_item_remove, item), { change(items.filterIndexed { at, _ -> at != i }) }, color = Hue.textMuted)
            }
        }
    }
    TextInput(adding, { form.adding[row.key] = it }, placeholder = stringResource(Str.sf_item_hint), code = true, said = stringResource(Str.sf_item_hint))
    problem?.let { Prose(formProblemText(it), style = Lettering.fine, color = Hue.caution) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            stringResource(Str.sf_add),
            {
                change(items + adding)
                form.adding.remove(row.key)
            },
            enabled = adding.isNotEmpty() && SettingsFormLogic.itemProblem(row.rules, adding) == null,
        )
        Button(stringResource(Str.raw_save), { form.lists[row.key]?.let { form.save(row, it) } }, kind = ButtonKind.Main, enabled = form.lists[row.key] != null && problem == null && form.saving == null)
    }
}

/** The JSON tab's parser and folding, for one key's value: what's saved is the rows joined, whatever's folded. */
@Composable
private fun JsonControl(row: FormRow, form: SettingsFormState) {
    val fresh = remember(row.key, row.json) { form.freshDraft(row) }
    val draft = form.jsons[row.key] ?: fresh
    val text = draft.text
    val stops = remember(text) { JsonFold.parse(text) as? JsonFold.Parsed.Bad }
    if (row.hidden > 0) form.current?.let { Prose(stringResource(Str.sf_hidden_json, it.placeholder), style = Lettering.fine, color = Hue.textDim) }
    KitScreen { Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp)) {
            draft.rows.forEachIndexed { i, r ->
                key(r.region?.path ?: "text-$i") {
                    JsonRow(
                        r,
                        onEdit = { typed -> form.editJson(row.key, draft, i, typed) },
                        onFold = { path -> form.refold(row.key, draft, if (path in draft.folded) draft.folded - path else draft.folded + path) },
                    )
                }
            }
        }
    } }
    draft.plainBecause?.let { Prose(stringResource(Str.raw_no_fold, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
        ?: stops?.let { Prose(stringResource(Str.raw_bad_at, it.line, it.column), style = Lettering.fine, color = Hue.caution) }
    Button(stringResource(Str.raw_save), { form.saveJson(row, JsonRows.join(draft.rows)) }, kind = ButtonKind.Main, enabled = draft.changed && stops == null && form.saving == null)
}

package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.PermissionRules
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * The Permissions tab's rules in effect (IDEAS SS5):
 * Claude Code's allow, ask and deny lists for the session, read-only, so the owner can see why a
 * call asked or didn't. One seam with the counts, folded; open, a line on how they weigh, then
 * each source in Claude Code's precedence order (managed, this session, project local, project,
 * user) as a row with its counts, which opens to its rules in mono. A file that couldn't be read
 * says so on its row. Read from the Mac each time the tab opens. Not for Codex (its sandbox decides).
 */
@Composable
internal fun RulesPart(hub: Station, s: Chat) {
    var rules by remember(s.ref) { mutableStateOf<PermissionRules?>(null) }
    var error by remember(s.ref) { mutableStateOf<String?>(null) }
    var reload by remember(s.ref) { mutableIntStateOf(0) }
    var fold by remember(s.ref) { mutableStateOf(RulesFold()) }
    LaunchedEffect(s.ref, reload) {
        hub.permissionRules(s.ref)
            .onSuccess { rules = it; error = null }
            .onFailure { error = it.message.orEmpty() }
    }
    val view = rules?.let { rulesView(it, s.workFolder) }
    val title = stringResource(Str.rules_seam)
    val said = view?.let { stringResource(Str.rules_said, title, it.counts.deny, it.counts.ask, it.counts.allow) } ?: title
    Ribbon(
        title,
        Modifier
            .padding(top = 18.dp, bottom = 10.dp)
            .heightIn(min = 32.dp)
            .clickable(
                remember { MutableInteractionSource() }, indication = null, role = Role.Button,
                onClickLabel = stringResource(if (fold.open) Str.rules_close else Str.rules_open),
            ) { fold = fold.toggled() }
            .semantics(mergeDescendants = true) { contentDescription = said },
        trailContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (view != null) {
                    if (view.none) Prose(consoleCase(stringResource(Str.rules_none)), style = Lettering.caption, color = Hue.textDim, maxLines = 1)
                    else RuleCounts(view.counts)
                    Spacer(Modifier.width(8.dp))
                }
                Emblem(Mark.Caret, Modifier.rotate(if (fold.open) 90f else 0f), size = 10.dp, color = Hue.textDim)
            }
        },
    )
    if (!fold.open) return
    when {
        view == null && error != null -> Column(Modifier.padding(start = 4.dp)) {
            Prose(error.orEmpty(), style = Lettering.fine, color = Hue.alarm)
            Spacer(Modifier.height(10.dp))
            Button(stringResource(Str.redo_attempt), { error = null; reload++ })
        }
        view == null -> BusyLine(stringResource(Str.rules_loading), Modifier.padding(start = 4.dp))
        else -> {
            if (view.none) Prose(stringResource(Str.rules_none), style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            else Prose(stringResource(Str.rules_precedence), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            if (view.managedOnly) Prose(stringResource(Str.rules_managed_only), style = Lettering.fine, color = Hue.caution, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            for (g in view.groups) key(g.key) {
                SourceRow(g, open = fold.shows(g.key), onToggle = { fold = fold.toggled(g.key) })
            }
            if (view.missing.isNotEmpty()) {
                val names = view.missing.map { stringResource(sourceLabel(it.source)) }.distinct().joinToString(", ")
                Prose(stringResource(Str.rules_missing, names), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
            }
        }
    }
}

/** Deny, ask and allow counts, each in its colour; a kind with none isn't shown. */
@Composable
private fun RuleCounts(c: RuleCounts) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        var first = true
        for ((n, label, color) in listOf(Triple(c.deny, Str.rules_kind_deny, Hue.alarm), Triple(c.ask, Str.rules_kind_ask, Hue.caution), Triple(c.allow, Str.rules_kind_allow, Hue.highlight))) {
            if (n == 0) continue
            if (!first) Spacer(Modifier.width(8.dp))
            first = false
            Prose("$n ${consoleCase(stringResource(label))}", style = Lettering.codeSmall, color = color, maxLines = 1)
        }
    }
}

/** A source: its name and file (or why it has nothing), its counts, then its rules once opened. */
@Composable
private fun SourceRow(g: RuleGroup, open: Boolean, onToggle: () -> Unit) {
    val name = stringResource(sourceLabel(g.source.source))
    val problem = stateLabel(g.source.state)?.let { stringResource(it) }
    val path = g.path ?: stringResource(Str.rules_session_path)
    val said = stringResource(Str.rules_source_said, name, problem ?: stringResource(Str.rules_said, path, g.counts.deny, g.counts.ask, g.counts.allow))
    Column(Modifier.fillMaxWidth().alpha(if (g.inEffect) 1f else 0.55f)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .choiceShape(10.dp)
                .then(
                    if (g.expandable) Modifier.clickable(
                        remember { MutableInteractionSource() }, indication = null, role = Role.Button,
                        onClickLabel = stringResource(if (open) Str.shrink else Str.display_all), onClick = onToggle,
                    ) else Modifier,
                )
                .clearAndSetSemantics { contentDescription = said }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (g.expandable) Emblem(Mark.Caret, Modifier.rotate(if (open) 90f else 0f), size = 10.dp, color = Hue.highlightDim)
            else Spacer(Modifier.width(10.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Prose(name, style = Lettering.fine, color = Hue.text, maxLines = 1)
                Prose(path, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
            Spacer(Modifier.width(10.dp))
            if (problem != null) Prose(problem, style = Lettering.codeSmall, color = Hue.caution, maxLines = 1)
            else RuleCounts(g.counts)
        }
        if (open) {
            Column(Modifier.padding(start = 22.dp, end = 4.dp, bottom = 8.dp)) {
                if (!g.inEffect) RulesNote(stringResource(Str.rules_not_in_effect), Hue.caution)
                Rules(Str.rules_kind_deny, g.source.deny, Hue.alarm)
                Rules(Str.rules_kind_ask, g.source.ask, Hue.caution)
                Rules(Str.rules_kind_allow, g.source.allow, Hue.highlight)
                g.source.defaultMode?.let { RulesNote(stringResource(Str.rules_default_mode, modeWords(it)), Hue.textMuted) }
                if (g.source.additionalDirectories.isNotEmpty()) Rules(Str.rules_dirs, g.source.additionalDirectories, Hue.textMuted, caps = false)
                if (g.source.clipped) RulesNote(stringResource(Str.rules_clipped), Hue.textDim)
            }
        }
    }
}

/** One kind's rules under its label, each on its own line in mono, selectable. */
@Composable
private fun Rules(label: Str, rules: List<String>, color: Color, caps: Boolean = true) {
    if (rules.isEmpty()) return
    val words = stringResource(label)
    Prose(if (caps) words.uppercase() else words, style = Lettering.caption, color = color, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
    SelectionContainer {
        Column {
            for (r in rules) Prose(r, style = Lettering.codeSmall, color = Hue.text, modifier = Modifier.padding(vertical = 2.dp))
        }
    }
}

@Composable
private fun RulesNote(text: String, color: Color) {
    Prose(text, style = Lettering.fine, color = color, modifier = Modifier.padding(top = 6.dp))
}

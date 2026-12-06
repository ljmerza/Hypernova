package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.platform.SharedUi

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.platform.wordsNow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Finished
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.ui.components.DetailRow
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.delay

/*
 * The session sheet's Session tab, before WHERE IT RUNS (owner, 2026-10-31; ideas SS7 to SS9):
 * TIME, when it started and how it's going, and GIT, its branch line and the files it touched with
 * the way to What changed. The rows are SessionInfoModel.kt's.
 */

/**
 * When it started, how long it has run, this turn while it's in one, and its last activity, as
 * InfoRows, a second at a time while the sheet is open.
 */
@Composable
internal fun TimePart(s: Chat) {
    val res = wordsNow()
    val words = wordsNow()
    val h24 = com.prudnikweb.hypernova.ui.platform.SharedUi.platform.clock.style().is24Hour
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    for (row in sheetTimeRows(s, now)) when (row) {
        is TimeRow.Started -> DetailRow(stringResource(Str.session_sheet_started), startedWords(words, h24, row.at, now))
        is TimeRow.Running -> DetailRow(stringResource(if (row.ended) Str.session_sheet_ran_for else Str.session_sheet_running_for), durationWords(res, row.ms))
        is TimeRow.Turn -> DetailRow(stringResource(Str.session_sheet_this_turn), durationWords(res, row.ms), valueColor = Hue.highlight)
        is TimeRow.Last -> DetailRow(stringResource(Str.session_sheet_last_activity), agoWords(row.ago))
    }
}

/** "just now", "2m ago", "yesterday", as Completed cards say when they finished. */
@Composable
private fun agoWords(f: Finished): String = when (f) {
    Finished.Now -> stringResource(Str.done_ago_now)
    is Finished.Minutes -> stringResource(Str.done_ago_minutes, f.n)
    is Finished.Hours -> stringResource(Str.done_ago_hours, f.n)
    Finished.Yesterday -> stringResource(Str.done_ago_yesterday)
    is Finished.Days -> stringResource(Str.done_ago_days, f.n)
}

/**
 * The branch line, the worktree, the uncommitted files and the line to What changed, under
 * [seam], from the changes route (asked when the tab opens, again as each turn ends and after What
 * changed closes). Nothing at all for a folder that isn't a repository, nor until the Mac answers.
 */
@Composable
internal fun GitPart(hub: Station, s: Chat, seam: @Composable () -> Unit) {
    if (s.workFolder == null) return
    var changes by remember(s.ref) { mutableStateOf<ChangeList?>(null) }
    var open by remember(s.ref) { mutableStateOf(false) }
    val inTurn = s.stage == ChatStage.Busy || s.stage == ChatStage.Launching || s.stage == ChatStage.YourTurn
    LaunchedEffect(s.ref, inTurn, open) {
        if (!open && (changes == null || !inTurn)) changes = EditsRepo.fetch(s.ref).getOrNull() ?: changes
    }
    if (open) SharedUi.platform.screens.WhatChanged(hub, s, onDismiss = { open = false })
    val g = changes?.let(::sheetGit) ?: return
    seam()
    BranchRow(g)
    g.worktree?.let { DetailRow(stringResource(Str.session_sheet_worktree), it) }
    if (g.showsDirty) {
        val dirty = g.dirty ?: 0
        DetailRow(
            stringResource(Str.session_sheet_uncommitted),
            if (dirty == 0) stringResource(Str.session_sheet_clean) else pluralStringResource(Plural.edits_documents, dirty, dirty),
        )
    }
    if (g.showsFiles) {
        Spacer(Modifier.height(4.dp))
        FilesLine(g, onClick = { open = true })
    }
}

/**
 * The branch as an InfoRow has it, its name in mono ink, then how far from its upstream, `↑2 ↓1`
 * in mint, or `no upstream` dim. TalkBack: "Branch main. 2 ahead and 1 behind origin/main."
 */
@Composable
private fun BranchRow(g: SheetGit) {
    val res = wordsNow()
    val name = g.branch ?: stringResource(Str.session_sheet_detached)
    val said = buildString {
        append(if (g.branch != null) res.getString(Str.session_sheet_branch_said, g.branch) else res.getString(Str.session_sheet_detached_said))
        if (g.branch != null) {
            append(' ')
            append(
                when {
                    g.upstream == null -> res.getString(Str.session_sheet_no_upstream_said)
                    g.ahead == null || g.behind == null -> res.getString(Str.session_sheet_upstream_unknown_said, g.upstream)
                    g.ahead == 0 && g.behind == 0 -> res.getString(Str.session_sheet_even_said, g.upstream)
                    else -> res.getString(Str.session_sheet_ahead_behind_said, g.ahead, g.behind, g.upstream)
                },
            )
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp).clearAndSetSemantics { contentDescription = said },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Prose(stringResource(Str.session_sheet_branch), style = Lettering.fine, color = Hue.textDim)
        Spacer(Modifier.width(16.dp))
        Spacer(Modifier.weight(1f))
        Prose(name, style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
        val marks = g.marks
        when {
            g.branch == null -> Unit
            g.upstream == null -> {
                Spacer(Modifier.width(8.dp))
                Prose(stringResource(Str.session_sheet_no_upstream), style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
            }
            marks != null -> {
                Spacer(Modifier.width(8.dp))
                Prose(marks, style = Lettering.codeSmall, color = Hue.highlight, maxLines = 1)
            }
        }
    }
}

/**
 * The way to What changed, as the sheet's other links are drawn: "7 files touched" (or, when none
 * of the changes is known to be this session's, "7 files changed"), then `+120 −30` in What
 * changed's colours, and a chevron.
 */
@Composable
private fun FilesLine(g: SheetGit, onClick: () -> Unit) {
    val text = pluralStringResource(if (g.scoped) Plural.session_sheet_files_touched else Plural.session_sheet_files_changed, g.files, g.files)
    val (add, del) = lineCounts(g.add, g.del)
    val said = stringResource(Str.session_sheet_lines_said, text, g.add, g.del)
    // The kit's row, as the sheet's other ways somewhere: its words wrap, the counts and a chevron at its end.
    ListRow(
        text,
        Modifier.semantics { contentDescription = said },
        onClick = onClick, onClickLabel = stringResource(Str.edits_entry),
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Prose(add, style = Lettering.codeSmall, color = Hue.highlight, maxLines = 1)
                Spacer(Modifier.width(5.dp))
                Prose(del, style = Lettering.codeSmall, color = Hue.alarm, maxLines = 1)
            }
        },
    )
}

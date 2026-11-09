package com.prudnikweb.hypernova.ui.changes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.changes.ChangedPath
import com.prudnikweb.hypernova.data.changes.ChangesWords
import com.prudnikweb.hypernova.data.changes.CodeKind
import com.prudnikweb.hypernova.data.changes.DiffRow
import com.prudnikweb.hypernova.data.changes.FileDelta
import com.prudnikweb.hypernova.data.changes.FileState
import com.prudnikweb.hypernova.data.changes.RowKind
import com.prudnikweb.hypernova.data.changes.codeRuns

/** Test tags, for finding the pieces that carry no words. */
internal object ChangesTags {
    const val divider = "changes-divider"
    const val list = "changes-list"
    const val foot = "changes-foot"
    const val band = "changes-band"
    const val delta = "changes-delta"
    fun diffRow(index: Int) = "changes-row-$index"
}

private val sidePadding = 16.dp
private val rowPadding = 8.dp
private val gap = 8.dp
private val touchHeight = 48.dp
private val numberWidth = 44.dp
private val markWidth = 12.dp

/** Both pages, whichever is open. Fills the space given, draws no background, scrolls by itself. */
@Composable
fun ChangesView(
    state: ChangesState,
    look: ChangesLook,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val path = state.openPath
    if (path == null) ListPage(state, look, modifier, contentPadding)
    else DeltaPage(state, path, look, modifier, contentPadding)
}

// ---------------------------------------------------------------- shared pieces

/** Text that always wraps and is never cut short. */
@Composable
private fun Phrase(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.merge(TextStyle(color = color)),
        softWrap = true,
        overflow = TextOverflow.Clip,
    )
}

@Composable
private fun Phrase(text: AnnotatedString, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.merge(TextStyle(color = color)),
        softWrap = true,
        overflow = TextOverflow.Clip,
    )
}

@Composable
private fun Divider(look: ChangesLook) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(look.rule)
            .testTag(ChangesTags.divider),
    )
}

/** Text in accent at small, 48 dp tall to touch, no background; faint and said to be disabled when not enabled. */
@Composable
private fun QuietButton(text: String, look: ChangesLook, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = touchHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Phrase(text, look.small, if (enabled) look.accent else look.faint)
    }
}

/** +a and −d, 8 dp apart; nothing when either is null. */
@Composable
private fun Counts(added: Int?, removed: Int?, look: ChangesLook) {
    if (added == null || removed == null) return
    Phrase(ChangesWords.added(added), look.code, look.accent)
    Spacer(Modifier.width(gap))
    Phrase(ChangesWords.removed(removed), look.code, look.danger)
}

@Composable
private fun FileCounts(file: ChangedPath, look: ChangesLook) {
    if (file.binary) Phrase(ChangesWords.binary, look.small, look.faint)
    else if (file.added != null && file.removed != null) {
        Row { Counts(file.added, file.removed, look) }
    }
}

@Composable
private fun sidePaddings(contentPadding: PaddingValues): Pair<Dp, Dp> {
    val direction = LocalLayoutDirection.current
    return contentPadding.calculateStartPadding(direction) to contentPadding.calculateEndPadding(direction)
}

private fun Modifier.row(): Modifier = fillMaxWidth().padding(horizontal = sidePadding, vertical = rowPadding)

private fun LazyListScope.note(key: String, text: String, look: ChangesLook, style: TextStyle, color: Color) {
    item(key = key) { Phrase(text, style, color, Modifier.row()) }
}

// ---------------------------------------------------------------- the list page

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListPage(state: ChangesState, look: ChangesLook, modifier: Modifier, contentPadding: PaddingValues) {
    val list = state.list
    val failure = state.listFailure
    val showFoot = list != null && list.inRepository && list.files.isNotEmpty()
    val (start, end) = sidePaddings(contentPadding)
    val top = contentPadding.calculateTopPadding()
    val bottom = contentPadding.calculateBottomPadding()

    Column(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().testTag(ChangesTags.list),
            contentPadding = PaddingValues(start = start, top = top, end = end, bottom = if (showFoot) 0.dp else bottom),
        ) {
            when {
                list == null && failure != null -> item(key = "failed") {
                    Column(Modifier.row()) {
                        Phrase(failure.message ?: ChangesWords.couldNotLoad, look.small, look.danger)
                        QuietButton(ChangesWords.retry, look) { state.retryList() }
                    }
                }
                list == null -> note("loading", ChangesWords.loading, look, look.small, look.faint)
                !list.inRepository -> note("no-git", ChangesWords.notARepository, look, look.body, look.muted)
                list.files.isEmpty() -> note("clean", ChangesWords.allClean, look, look.body, look.muted)
                else -> fullList(state, list, look)
            }
        }
        if (showFoot) {
            Column(Modifier.fillMaxWidth().padding(start = start, end = end, bottom = bottom).testTag(ChangesTags.foot)) {
                Divider(look)
                Column(Modifier.fillMaxWidth().padding(horizontal = sidePadding).padding(top = rowPadding)) {
                    val atWork = state.agentAtWork
                    val agent = state.agent
                    Phrase(
                        if (atWork) ChangesWords.commitWaits(agent) else ChangesWords.commitNote(agent),
                        look.small,
                        look.muted,
                    )
                    QuietButton(ChangesWords.askToCommit(agent), look, enabled = !atWork) { state.askToCommit() }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.fullList(state: ChangesState, list: ChangeList, look: ChangesLook) {
    item(key = "summary") {
        FlowRow(
            Modifier.row(),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            Phrase(ChangesWords.filesChanged(list.files.size), look.small, look.muted)
            Phrase(ChangesWords.added(list.linesAdded), look.code, look.accent)
            Phrase(ChangesWords.removed(list.linesRemoved), look.code, look.danger)
        }
    }
    itemsIndexed(list.files, key = { index, file -> "file:$index:${file.path}" }) { index, file ->
        Column {
            if (index > 0) Divider(look)
            FileRow(file, look) { state.open(file.path) }
        }
    }
    if (list.cutShort) note("cut", ChangesWords.cutShort, look, look.small, look.faint)
    if (list.justThisSession && list.elsewhereCount > 0) {
        item(key = "everything") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = touchHeight)
                    .clickable(role = Role.Button) { state.everything = true }
                    .padding(horizontal = sidePadding, vertical = rowPadding),
            ) {
                Phrase(ChangesWords.elsewhere(list.elsewhereCount), look.small, look.muted)
                Phrase(ChangesWords.showEveryChange, look.small, look.accent)
            }
        }
    } else if (!list.justThisSession && state.everything) {
        item(key = "session") {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = touchHeight)
                    .clickable(role = Role.Button) { state.everything = false }
                    .padding(horizontal = sidePadding, vertical = rowPadding),
                contentAlignment = Alignment.CenterStart,
            ) {
                Phrase(ChangesWords.justThisSession, look.small, look.accent)
            }
        }
    }
    if (list.secretCount > 0) {
        note("secrets", ChangesWords.secretsHidden(list.secretCount), look, look.small, look.faint)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileRow(file: ChangedPath, look: ChangesLook, onOpen: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = touchHeight)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = sidePadding, vertical = rowPadding),
    ) {
        Phrase(file.fileName, look.body, look.ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
            val colour = when (file.state) {
                FileState.Edited -> look.warning
                FileState.New -> look.accent
                FileState.Deleted -> look.danger
            }
            Phrase(ChangesWords.state(file.state), look.small, colour)
            if (file.binary) Phrase(ChangesWords.binary, look.small, look.faint)
            else if (file.added != null && file.removed != null) {
                Phrase(ChangesWords.added(file.added), look.code, look.accent)
                Phrase(ChangesWords.removed(file.removed), look.code, look.danger)
            }
        }
        if (file.folder.isNotEmpty()) Phrase(file.folder, look.code, look.faint)
    }
}

// ---------------------------------------------------------------- one file's differences

@Composable
private fun DeltaPage(
    state: ChangesState,
    path: String,
    look: ChangesLook,
    modifier: Modifier,
    contentPadding: PaddingValues,
) {
    val listed = state.list?.files?.firstOrNull { it.path == path }
    val delta = state.delta
    val failure = state.deltaFailure
    LazyColumn(modifier.fillMaxSize().testTag(ChangesTags.delta), contentPadding = contentPadding) {
        item(key = "band") { Band(path, listed, look) }
        when {
            failure != null -> item(key = "failed") {
                Column(Modifier.fillMaxWidth().padding(horizontal = sidePadding)) {
                    Phrase(failure.message ?: ChangesWords.couldNotLoad, look.small, look.danger)
                    QuietButton(ChangesWords.retry, look) { state.retryDelta() }
                }
            }
            delta == null -> item(key = "loading") {
                Phrase(ChangesWords.loading, look.small, look.faint, Modifier.fillMaxWidth().padding(horizontal = sidePadding))
            }
            delta.binary -> note("binary", ChangesWords.binaryFile, look, look.small, look.faint)
            delta.rows.isEmpty() -> note("empty", ChangesWords.noLines, look, look.small, look.faint)
            else -> rows(delta, path, look)
        }
    }
}

@Composable
private fun Band(path: String, listed: ChangedPath?, look: ChangesLook) {
    val name = path.substringAfterLast('/')
    val folder = if ('/' in path) path.substringBeforeLast('/') else ""
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = sidePadding, vertical = rowPadding)
            .clip(RoundedCornerShape(10.dp))
            .background(look.band)
            .heightIn(min = 44.dp)
            .padding(12.dp)
            .testTag(ChangesTags.band),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Phrase(name, look.heading, look.ink, Modifier.semantics { heading() })
            if (folder.isNotEmpty()) Phrase(folder, look.code, look.faint)
        }
        if (listed != null) {
            Spacer(Modifier.width(gap))
            FileCounts(listed, look)
        }
    }
}

private fun LazyListScope.rows(delta: FileDelta, path: String, look: ChangesLook) {
    itemsIndexed(delta.rows) { index, row ->
        when (row.kind) {
            RowKind.Section -> Column(Modifier.fillMaxWidth().testTag(ChangesTags.diffRow(index))) {
                if (index > 0) Divider(look)
                Phrase(
                    row.text,
                    look.code,
                    look.muted,
                    Modifier.fillMaxWidth().padding(start = sidePadding, end = sidePadding, top = rowPadding),
                )
            }
            RowKind.Remark -> Row(Modifier.fillMaxWidth().testTag(ChangesTags.diffRow(index))) {
                Spacer(Modifier.width(numberWidth + markWidth))
                Phrase(row.text, look.code, look.faint, Modifier.weight(1f))
            }
            else -> CodeRow(row, index, path, look)
        }
    }
    if (delta.cutShort) note("cut", ChangesWords.cutOff, look, look.small, look.faint)
}

@Composable
private fun CodeRow(row: DiffRow, index: Int, path: String, look: ChangesLook) {
    val wash: Color
    val mark: String
    val markColour: Color
    val codeColour: Color
    val number: Int
    when (row.kind) {
        RowKind.Added -> { wash = look.addedWash; mark = ChangesWords.addedMark; markColour = look.accent; codeColour = look.ink; number = row.newNumber }
        RowKind.Removed -> { wash = look.removedWash; mark = ChangesWords.removedMark; markColour = look.danger; codeColour = look.ink; number = row.oldNumber }
        else -> { wash = Color.Transparent; mark = ""; markColour = look.muted; codeColour = look.muted; number = row.newNumber }
    }
    val coloured = remember(row.text, path, look) { colourCode(row.text, path, look) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(wash)
            .testTag(ChangesTags.diffRow(index)),
    ) {
        Box(Modifier.width(numberWidth), contentAlignment = Alignment.TopEnd) {
            if (number > 0) Phrase(number.toString(), look.code, look.faint)
        }
        Box(Modifier.width(markWidth), contentAlignment = Alignment.TopCenter) {
            if (mark.isNotEmpty()) Phrase(mark, look.code, markColour)
        }
        Phrase(coloured, look.code, codeColour, Modifier.weight(1f).padding(end = sidePadding))
    }
}

/** The line's text, unaltered, with its coloured stretches. */
internal fun colourCode(text: String, path: String, look: ChangesLook): AnnotatedString = buildAnnotatedString {
    append(text)
    for (run in codeRuns(text, path)) {
        val colour = when (run.kind) {
            CodeKind.Keyword -> look.codeKeyword
            CodeKind.Text -> look.codeText
            CodeKind.Number -> look.codeNumber
            CodeKind.Comment -> look.codeComment
        }
        addStyle(SpanStyle(color = colour), run.start, run.end)
    }
}

package com.prudnikweb.hypernova.ui.files

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.files.FilesWords
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.FolderRow
import com.prudnikweb.hypernova.data.files.FolderState

/** Tag on the list itself, for tests and hosts. */
const val FolderListTag = "files.folderList"

@Composable
fun rememberFolderState(root: String, start: String, list: suspend (String) -> Result<FolderPage>): FolderState {
    val scope = rememberCoroutineScope()
    val currentList by rememberUpdatedState(list)
    // Keyed on the root only: a host may pass `state.path` back as [start], which mustn't start over.
    return remember(root, scope) { FolderState(root, start, scope) { currentList(it) } }
}

@Composable
fun FilesBrowser(
    state: FolderState,
    look: FilesLook,
    nowMs: Long,
    steps: TroubleSteps,
    onOpenFile: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    picked: Set<String>? = null,
    pickMark: @Composable (ticked: Boolean) -> Unit = {},
) {
    // The path whose locked explanation is showing; it closes when the folder changes.
    var shownLock by remember(state.path, state.page) { mutableStateOf<String?>(null) }
    val page = state.page
    val trouble = state.trouble
    LazyColumn(
        modifier.fillMaxSize().testTag(FolderListTag),
        contentPadding = contentPadding,
    ) {
        when {
            trouble != null -> item(key = "trouble") {
                val path = state.path
                TroubleSection(
                    trouble = trouble,
                    forFolder = true,
                    look = look,
                    steps = steps,
                    onUp = if (state.atRoot) null else ({ state.up() }),
                    // In pick mode, showing the "folder" as a file would tick a path that was never listed.
                    onOpenOther = if (trouble.isActuallyFolder || picked != null) null else ({ onOpenFile(path) }),
                    onDownload = null,
                    onRetry = { state.retry() },
                )
            }
            page == null -> item(key = "opening") { OpeningLine(look) }
            else -> {
                val dimmed = state.loading
                if (dimmed) item(key = "opening") { OpeningLine(look) }
                if (page.rows.isEmpty()) {
                    item(key = "empty") {
                        PlainWords(
                            FilesWords.nothingHere, look.body, look.muted,
                            Modifier.padding(horizontal = look.side, vertical = RowRoom).alpha(if (dimmed) 0.35f else 1f),
                        )
                    }
                }
                items(page.rows, key = { "row:" + it.path }) { row ->
                    Column(Modifier.fillMaxWidth().alpha(if (dimmed) 0.35f else 1f)) {
                        FolderRowView(
                            row = row,
                            look = look,
                            nowMs = nowMs,
                            enabled = !dimmed,
                            ticked = if (picked != null && row.lock == null && !row.isFolder) row.path in picked else null,
                            pickMark = pickMark,
                            onClick = {
                                when {
                                    row.lock != null -> shownLock = if (shownLock == row.path) null else row.path
                                    row.isFolder -> state.open(row.path)
                                    else -> onOpenFile(row.path)
                                }
                            },
                        )
                        val lock = row.lock
                        if (lock != null && shownLock == row.path) {
                            PlainWords(
                                FilesWords.lockExplanation(lock), look.small, look.muted,
                                Modifier.padding(start = look.side, end = look.side, bottom = RowRoom),
                            )
                        }
                        Rule(look)
                    }
                }
                if (page.cutShort) {
                    item(key = "cutShort") {
                        PlainWords(
                            FilesWords.cutShort(page.rows.size, page.total), look.small, look.muted,
                            Modifier.padding(horizontal = look.side, vertical = RowRoom),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun OpeningLine(look: FilesLook, modifier: Modifier = Modifier) {
    PlainWords(FilesWords.opening, look.small, look.muted, modifier.padding(horizontal = look.side, vertical = RowRoom))
}

/**
 * One row. [ticked] is null outside pick mode, and for rows that can't be picked (folders and locked rows);
 * otherwise the row is a checkbox for screen readers and ends with the host's [pickMark].
 */
@Composable
private fun FolderRowView(
    row: FolderRow,
    look: FilesLook,
    nowMs: Long,
    enabled: Boolean,
    ticked: Boolean?,
    pickMark: @Composable (ticked: Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val description = FilesWords.rowDescription(row, nowMs)
    val line = FilesWords.rowLine(row, nowMs)
    if (ticked == null) {
        Column(
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = description }
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .defaultMinSize(minHeight = MinTouch)
                .padding(horizontal = look.side, vertical = RowRoom),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            RowWords(row, line, look)
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = description }
                .toggleable(value = ticked, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() })
                .defaultMinSize(minHeight = MinTouch)
                .padding(horizontal = look.side, vertical = RowRoom),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).testTag(PickWordsTag), verticalArrangement = Arrangement.Center) {
                RowWords(row, line, look)
            }
            Spacer(Modifier.width(PickGap))
            Box(Modifier.testTag(PickMarkTag), contentAlignment = Alignment.Center) { pickMark(ticked) }
        }
    }
}

@Composable
private fun RowWords(row: FolderRow, line: String?, look: FilesLook) {
    PlainWords(FilesWords.rowName(row), look.body, if (row.lock != null) look.faint else look.ink)
    if (line != null) PlainWords(line, look.small, look.faint, Modifier.padding(top = 2.dp))
}

/** The space between a picked row's words and its mark. */
internal val PickGap = 12.dp

/** Tags on a pick-mode row's words and its mark, for tests and hosts. */
const val PickWordsTag = "files.pickWords"
const val PickMarkTag = "files.pickMark"

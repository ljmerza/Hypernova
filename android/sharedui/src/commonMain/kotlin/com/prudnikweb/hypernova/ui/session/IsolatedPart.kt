package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.CheckedFolder
import com.prudnikweb.hypernova.data.EndCheck
import com.prudnikweb.hypernova.data.FileEdit
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.IsolatedConfirmAsked
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.SetAside
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.StateLine
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.review.LocalReviewEntry
import com.prudnikweb.hypernova.ui.theme.Hue
import kotlinx.coroutines.launch

/** The tag of the Review changes entry, for the tests. */
const val REVIEW_TAG = "isolated-review-entry"

/** What the end-check list shows: the checks once read, or what went wrong. */
private data class ChecksView(val checks: List<EndCheck>? = null, val failure: String? = null)

/** A Restore waiting for the person's yes: the server's own words for it. */
private data class RestoreAsk(val check: String, val directory: String, val location: String, val words: String)

/**
 * The session sheet's Isolated part (owner, 2026-12-08): where an isolated session runs, its network and folders, then each
 * end check's results: the files moved out (each with Restore, behind the server's confirm), put back, stripped, outside
 * links, specials, the watched files and the CLAUDE.md files changed. The phone's and the desktop's sheets use it.
 */
@Composable
fun IsolatedPart(hub: Station, chatRef: String, isolation: Isolation) {
    val scope = LocalLifeScope.current
    val calls = remember(hub) { IsolatedCalls(hub) }
    var view by remember(chatRef) { mutableStateOf(ChecksView()) }
    var asking by remember(chatRef) { mutableStateOf<RestoreAsk?>(null) }
    var restoreFailure by remember(chatRef) { mutableStateOf<String?>(null) }
    LaunchedEffect(hub, chatRef) {
        view = calls.checks(chatRef).fold({ ChecksView(checks = it) }, { ChecksView(failure = it.message ?: "") })
    }
    fun restore(check: String, directory: String, location: String, sure: Boolean) {
        scope.launch {
            val r = calls.restore(chatRef, check, directory, location, sure)
            val e = r.exceptionOrNull()
            when {
                e is IsolatedConfirmAsked -> asking = RestoreAsk(check, directory, location, e.words)
                e != null -> restoreFailure = e.message
                else -> {
                    restoreFailure = null
                    view = ChecksView(checks = r.getOrThrow())
                }
            }
        }
    }
    IsolatedFacts(isolation)
    // Where the system has a Review changes of its own, its entry: what the copy has that its start didn't, and the way to bring it back.
    LocalReviewEntry.current?.let { entry -> Button(entry.label, { entry.open(chatRef) }, Modifier.testTag(REVIEW_TAG), glyph = Mark.Document) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val checks = view.checks
        when {
            checks == null && view.failure != null -> Banner(BannerKind.Error, stringResource(Str.iso_checks_failed), body = view.failure)
            checks == null -> BusyLine(stringResource(Str.iso_checks_reading))
            checks.isEmpty() -> StateLine(stringResource(Str.iso_checks_tag), kitLook().muted, stringResource(Str.iso_checks_none), filled = false)
            else -> for (c in checks.reversed()) CheckPanel(c) { dir, loc -> restore(c.ref, dir, loc, sure = false) }
        }
        restoreFailure?.let { Banner(BannerKind.Error, stringResource(Str.iso_restore_failed), body = it, onDismiss = { restoreFailure = null }) }
    }
    asking?.let { a ->
        PopupDialog(
            onDismiss = { asking = null },
            title = stringResource(Str.iso_restore_title),
            eyebrow = stringResource(Str.iso_eyebrow),
            primary = SheetButton(stringResource(Str.iso_restore_yes), { asking = null; restore(a.check, a.directory, a.location, sure = true) }, CapsuleKind.Risky),
            secondary = SheetButton(stringResource(Str.iso_confirm_no), { asking = null }),
            tint = Hue.caution,
        ) {
            BasicText(AnnotatedString(a.words), Modifier.fillMaxWidth(), style = kitLook().body.copy(color = kitLook().ink), softWrap = true)
        }
    }
}

@Composable
private fun CheckPanel(c: EndCheck, onRestore: (directory: String, location: String) -> Unit) {
    val look = kitLook()
    Panel(edge = if (c.isEmpty) null else look.ask) {
        StateLine(
            stringResource(Str.iso_checks_tag), if (c.isEmpty) look.live else look.ask,
            stringResource(if (c.isEmpty) Str.iso_check_clean else Str.iso_check_found, causeWords(c.cause)),
        )
        for (d in c.directories) FolderFindings(d, onRestore)
    }
}

@Composable
private fun causeWords(cause: String): String = when (cause) {
    "closed" -> stringResource(Str.iso_cause_closed)
    "firewall_stale" -> stringResource(Str.iso_cause_firewall)
    "too_much_disk" -> stringResource(Str.iso_cause_disk)
    "server_restarted", "server_stopped" -> stringResource(Str.iso_cause_server)
    else -> stringResource(Str.iso_cause_other, cause)
}

@Composable
private fun FolderFindings(d: CheckedFolder, onRestore: (directory: String, location: String) -> Unit) {
    val look = kitLook()
    BasicText(AnnotatedString(d.location), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink, fontFamily = look.mono), softWrap = true)
    if (d.isEmpty) {
        BasicText(AnnotatedString(stringResource(Str.iso_folder_clean)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted))
        return
    }
    for (q in d.quarantined) QuarantinedRow(q) { onRestore(d.location, q.location) }
    Paths(Str.iso_put_back, d.putBack)
    Paths(Str.iso_stripped, d.stripped)
    Paths(Str.iso_outside_links, d.outsideLinks)
    Paths(Str.iso_specials, d.specials)
    Edits(Str.iso_watched, d.watchedChanges)
    Edits(Str.iso_claude_md, d.claudeMdChanges)
    if (d.isCut) BasicText(AnnotatedString(stringResource(Str.iso_cut)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ask))
}

@Composable
private fun QuarantinedRow(q: SetAside, onRestore: () -> Unit) {
    val back = q.restoredTime != null
    ListRow(
        q.location, Modifier.fillMaxWidth(),
        detail = stringResource(if (back) Str.iso_restored else editWord(q.edit)),
        glyph = Mark.Guard, chevron = false,
        trailing = if (back) null else { { Button(stringResource(Str.iso_restore), onRestore, glyph = Mark.Return) } },
    )
}

private fun editWord(edit: String): Str = when (edit) {
    "new" -> Str.iso_edit_new
    "removed" -> Str.iso_edit_removed
    else -> Str.iso_edit_changed
}

@Composable
private fun Paths(heading: Str, paths: List<String>) {
    if (paths.isEmpty()) return
    val look = kitLook()
    BasicText(AnnotatedString(stringResource(heading)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted))
    for (p in paths) BasicText(AnnotatedString(p), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink, fontFamily = look.mono), softWrap = true)
}

@Composable
private fun Edits(heading: Str, edits: List<FileEdit>) {
    if (edits.isEmpty()) return
    val look = kitLook()
    BasicText(AnnotatedString(stringResource(heading)), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted))
    for (e in edits) {
        BasicText(AnnotatedString("${e.location} · ${stringResource(editWord(e.edit))}"), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink, fontFamily = look.mono), softWrap = true)
    }
}

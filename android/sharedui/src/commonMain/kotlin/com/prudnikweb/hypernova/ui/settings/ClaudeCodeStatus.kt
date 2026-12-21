package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.ClaudeStatus
import com.prudnikweb.hypernova.data.ClaudeStatusBook
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.StatusProblem
import com.prudnikweb.hypernova.data.StatusSignIn
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.FactRows
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.StateLine
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The clock "Read 3 minutes ago" is told against: the device's, a fixed one in tests. */
object ClaudeStatusClock {
    var now: () -> Long = { System.currentTimeMillis() }
}

/** "Read a moment ago", "Read 3 minutes ago", "Read 2 hours ago": how old the facts are. */
fun readAgo(strings: Strings, at: Long, now: Long): String {
    val minutes = ((now - at).coerceAtLeast(0L) / 60_000L).toInt()
    return when {
        minutes < 1 -> strings.getString(Str.ccs_read_now)
        minutes < 60 -> strings.getQuantityString(Plural.ccs_read_minutes, minutes, minutes)
        else -> (minutes / 60).let { h -> strings.getQuantityString(Plural.ccs_read_hours, h, h) }
    }
}

/** How Claude Code is signed in, in words: "Claude Max account", "API key · ANTHROPIC_API_KEY"; never a key. */
fun signInWords(strings: Strings, s: StatusSignIn?): String = when {
    s == null || s.kind == StatusSignIn.NONE || s.value == null -> strings.getString(Str.ccs_signed_out)
    s.kind == StatusSignIn.SUBSCRIPTION || s.label == null -> s.value
    else -> "${s.label} · ${s.value}"
}

/**
 * A problem's two lines: what it's about (its file when known), then Claude Code's words, after what it named when that
 * wasn't the file, as Claude Code writes it: `/name frontmatter: …`, `Keybindings: …`.
 */
fun problemLines(p: StatusProblem): Pair<String, String?> = when {
    p.file != null -> p.file to when {
        p.subject == null || p.subject == p.file -> p.message
        p.subject.startsWith("/") -> "${p.subject} ${p.message}"
        else -> "${p.subject}: ${p.message}"
    }
    p.subject != null -> p.subject to p.message
    else -> p.message to null
}

/**
 * A server's page › Claude Code: what Claude Code's own
 * `/status` says on [hub]'s server, read there when this opens (the server keeps a read 5 minutes) and again on Read again.
 * The problems come first, amber, each with its file (a long press copies it) and Claude Code's words; then the facts.
 */
@Composable
fun ClaudeCodeSection(hub: Station, modifier: Modifier = Modifier) {
    val scope = LocalLifeScope.current
    val strings = wordsNow()
    val failedWords = stringResource(Str.ccs_failed_unknown)
    val failed: (Throwable) -> String = { e -> e.message?.takeIf { it.isNotBlank() } ?: failedWords }
    LaunchedEffect(hub) { ClaudeStatusBook.look(hub, fresh = false, now = ClaudeStatusClock.now(), failed = failed) }
    val entry = ClaudeStatusBook.of(hub)
    val status = entry?.status
    val readAgain = {
        if (entry?.loading != true) scope.launch { ClaudeStatusBook.look(hub, fresh = true, now = ClaudeStatusClock.now(), failed = failed) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Section(stringResource(Str.ccs_title)) {
            when {
                entry?.tooOld == true -> Banner(BannerKind.Info, stringResource(Str.ccs_too_old))
                status == null && entry?.failure != null -> Banner(
                    BannerKind.Error, stringResource(Str.ccs_failed_title), body = entry.failure,
                    action = stringResource(Str.ccs_read_again), onAction = { readAgain() },
                )
                status == null -> BusyLine(stringResource(Str.ccs_reading))
                !status.installed -> Panel { StateLine(stringResource(Str.ccs_tag_none), kitLook().muted, stringResource(Str.ccs_not_installed), filled = false) }
                !status.read -> {
                    if (status.error != null) Banner(BannerKind.Error, stringResource(Str.ccs_failed_title), body = status.error)
                    else BusyLine(stringResource(Str.ccs_reading))
                    ReadAgainRow(status, entry.loading, strings, readAgain)
                }
                else -> {
                    StatusProblems(status)
                    StatusFacts(status)
                    if (status.error != null || entry.failure != null) {
                        Banner(BannerKind.Warning, stringResource(Str.ccs_failed_again), body = entry.failure ?: status.error)
                    }
                    ReadAgainRow(status, entry.loading, strings, readAgain)
                }
            }
            if (status?.installed != false) FollowDefaultRow(hub)
        }
        // The accounts saved for Claude Code, and for Codex where the server has it (owner, 2026-12-20): drawn only for a server that has them.
        AccountsSections(hub)
    }
}

@Composable
private fun StatusProblems(status: ClaudeStatus) {
    val look = kitLook()
    val copier = rememberCopier()
    val toast = LocalFlash.current
    val copyWords = stringResource(Str.thread_clip)
    val copiedWords = stringResource(Str.thread_clipped)
    when {
        status.hasProblems -> Panel(edge = look.ask) {
            StateLine(
                stringResource(Str.ccs_problems), look.ask,
                pluralStringResource(Plural.ccs_problem_count, status.problemCount, status.problemCount),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in status.problems) {
                    val (title, detail) = problemLines(p)
                    val file = p.file
                    ListRow(
                        title, Modifier.fillMaxWidth(), detail = detail, tone = look.ask,
                        glyph = if (file != null) Mark.Document else null,
                        onLongClick = file?.let { f ->
                            {
                                copier.copy(copyWords, f)
                                if (!copier.saysCopied) toast(copiedWords)
                            }
                        },
                        onLongClickLabel = if (file != null) stringResource(Str.ccs_copy_path) else null,
                        chevron = false,
                    )
                }
                if (status.moreProblems > 0) {
                    StateLine(stringResource(Str.ccs_more_tag), look.ask, pluralStringResource(Plural.ccs_more, status.moreProblems, status.moreProblems), filled = false)
                }
            }
            if (!status.problemsShown) StateLine(stringResource(Str.ccs_tag_older), look.muted, stringResource(Str.ccs_not_shown, status.version ?: "?"), filled = false)
        }
        status.problemsShown -> Panel { StateLine(stringResource(Str.ccs_tag_ok), look.live, stringResource(Str.ccs_no_problems)) }
        else -> Panel { StateLine(stringResource(Str.ccs_tag_older), look.muted, stringResource(Str.ccs_not_shown, status.version ?: "?"), filled = false) }
    }
}

@Composable
private fun StatusFacts(status: ClaudeStatus) {
    val strings = wordsNow()
    val none = stringResource(Str.ccs_none)
    Panel {
        FactRows(code = false) {
            fact(stringResource(Str.ccs_version), status.version ?: none)
            fact(stringResource(Str.ccs_sign_in), signInWords(strings, status.signIn))
            fact(stringResource(Str.ccs_model), status.model ?: none)
            fact(stringResource(Str.ccs_settings), status.settingSources.joinToString(", ").ifEmpty { none })
            fact(stringResource(Str.ccs_mcp), status.mcp ?: none)
            status.memory?.let { fact(stringResource(Str.ccs_memory), it) }
            for ((label, value) in status.rows) fact(label, value)
        }
    }
}

@Composable
private fun ReadAgainRow(status: ClaudeStatus, loading: Boolean, strings: Strings, readAgain: () -> Unit) {
    val now by produceState(ClaudeStatusClock.now()) {
        while (true) {
            delay(30_000)
            value = ClaudeStatusClock.now()
        }
    }
    val at = status.at
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (loading || status.reading) BusyLine(stringResource(Str.ccs_reading))
        else if (at != null) Prose(readAgo(strings, at, now), style = Lettering.fine, color = Hue.textMuted)
        Button(stringResource(Str.ccs_read_again), onClick = readAgain, enabled = !loading, glyph = Mark.Refresh)
    }
}

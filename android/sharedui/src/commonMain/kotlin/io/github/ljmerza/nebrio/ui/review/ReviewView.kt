package io.github.ljmerza.nebrio.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.BringHow
import io.github.ljmerza.nebrio.data.CopyReview
import io.github.ljmerza.nebrio.data.FlaggedFile
import io.github.ljmerza.nebrio.data.ReviewPart
import io.github.ljmerza.nebrio.data.ReviewedFile
import io.github.ljmerza.nebrio.data.changes.Answer
import io.github.ljmerza.nebrio.data.changes.ChangeList
import io.github.ljmerza.nebrio.ui.changes.ChangesBesideAt
import io.github.ljmerza.nebrio.ui.changes.ChangesCalls
import io.github.ljmerza.nebrio.ui.changes.ChangesLook
import io.github.ljmerza.nebrio.ui.changes.ChangesState
import io.github.ljmerza.nebrio.ui.changes.ChangesView
import io.github.ljmerza.nebrio.ui.changes.rememberChangesState
import io.github.ljmerza.nebrio.ui.components.Banner
import io.github.ljmerza.nebrio.ui.components.BannerKind
import io.github.ljmerza.nebrio.ui.components.BusyLine
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.components.Panel
import io.github.ljmerza.nebrio.ui.components.Section
import io.github.ljmerza.nebrio.ui.components.StateLine
import io.github.ljmerza.nebrio.ui.components.TextInput
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.components.screenSides
import io.github.ljmerza.nebrio.ui.console.body
import io.github.ljmerza.nebrio.ui.platform.SharedUi

/** The tags of the review's parts, for the tests. */
object ReviewTags {
    const val summary = "review-summary"
    const val flagged = "review-flagged"
    const val commits = "review-commits"
    const val committed = "review-committed"
    const val uncommitted = "review-uncommitted"
    const val bring = "review-bring"
    const val folder = "review-folder"
    const val branch = "review-branch"
    const val apply = "review-apply"
    const val newBranch = "review-new-branch"
    const val patch = "review-patch"
    const val notice = "review-notice"
    const val ask = "review-ask"
    fun file(part: ReviewPart, location: String) = "review-file-${part.wire}-$location"
}

/**
 * The review of one session's copy: [state], and the two pages of the Changes feature (the file's differences) over the committed files and
 * the uncommitted ones. A file's diff is the phone's own page (`ui.changes`), so it's drawn as What changed draws it.
 */
@Stable
class ReviewPane internal constructor(val state: ReviewState, internal val committed: ChangesState, internal val uncommitted: ChangesState) {
    /** The file whose differences are shown, or null. */
    val openPath: String? get() = committed.openPath ?: uncommitted.openPath

    internal val open: ChangesState? get() = if (committed.openPath != null) committed else if (uncommitted.openPath != null) uncommitted else null

    /** True when it went from a file back to the review; false when none was shown. */
    fun back(): Boolean {
        val had = openPath != null
        committed.back()
        uncommitted.back()
        return had
    }

    internal fun open(part: ReviewPart, path: String) {
        val (mine, other) = if (part == ReviewPart.Committed) committed to uncommitted else uncommitted to committed
        other.back()
        mine.open(path)
    }
}

/** The pane's state for [state]'s session; it reads the copy when first shown. */
@Composable
fun rememberReviewPane(state: ReviewState): ReviewPane {
    val review = state.review
    val stamp = "${state.chat}:${review?.head}:${review?.committed?.size}:${review?.uncommitted?.size}"
    val callsFor = { part: ReviewPart ->
        ChangesCalls(
            loadList = { Answer.Got(state.review?.changeList(part) ?: EMPTY) },
            loadDelta = { path -> state.calls.diff(state.chat, part, path).fold({ Answer.Got(it) }, { Answer.Failed(it.message) }) },
            send = {},
            close = {},
        )
    }
    val committed = rememberChangesState("review-c:$stamp", "", true, "", remember(stamp) { callsFor(ReviewPart.Committed) })
    val uncommitted = rememberChangesState("review-u:$stamp", "", true, "", remember(stamp) { callsFor(ReviewPart.Uncommitted) })
    LaunchedEffect(state) { state.load() }
    return remember(state, committed, uncommitted) { ReviewPane(state, committed, uncommitted) }
}

private val EMPTY = ChangeList(true, null, false, emptyList(), 0, 0, false, 0, 0)

/**
 * The review, filling the space given. From [ChangesBesideAt] wide the summary, the files and the way back are on the left and the chosen
 * file's lines on the right; narrower, one page after the other. Where the system lets a mouse select text, the lines can be selected and copied.
 */
@Composable
fun ReviewView(pane: ReviewPane, words: ReviewWords, look: ChangesLook, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val shown = pane.open
        if (maxWidth < ChangesBesideAt) {
            if (shown != null) SharedUi.platform.input.SelectableOutput { ChangesView(shown, look) } else Overview(pane, words)
        } else {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(LEFT_SHARE).fillMaxHeight()) { Overview(pane, words) }
                Box(Modifier.width(1.dp).fillMaxHeight().background(look.rule))
                Box(Modifier.weight(1f - LEFT_SHARE).fillMaxHeight()) {
                    if (shown != null) SharedUi.platform.input.SelectableOutput { ChangesView(shown, look) }
                    else BasicText(words.pick, Modifier.padding(horizontal = look.side, vertical = 16.dp), style = look.small.copy(color = look.faint))
                }
            }
        }
    }
}

private const val LEFT_SHARE = 0.42f

@Composable
private fun Overview(pane: ReviewPane, words: ReviewWords) {
    val state = pane.state
    val review = state.review
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).screenSides().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            review == null && state.failure != null -> Banner(BannerKind.Error, words.failed, body = state.failure?.takeIf { it.isNotBlank() })
            review == null -> BusyLine(words.loading)
            !review.isRepo -> Banner(BannerKind.Warning, words.notRepo(review.cannot.orEmpty()))
            else -> {
                Summary(review, words)
                if (review.flagged.isNotEmpty()) Flagged(review.flagged, words)
                Commits(review, words)
                Files(pane, review.committed, ReviewPart.Committed, words.committedFiles(review.committed.size), words, ReviewTags.committed)
                Files(pane, review.uncommitted, ReviewPart.Uncommitted, words.uncommittedFiles(review.uncommitted.size), words, ReviewTags.uncommitted)
                if (review.committed.isEmpty() && review.uncommitted.isEmpty()) Note(words.nothing)
                if (review.notShown > 0) Note(words.hidden(review.notShown))
                if (review.beyondShown) Note(words.beyond)
                Bring(state, review, words)
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    val look = kitLook()
    BasicText(AnnotatedString(text), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
}

@Composable
private fun Summary(review: CopyReview, words: ReviewWords) {
    val look = kitLook()
    Panel(Modifier.testTag(ReviewTags.summary)) {
        val line = when {
            review.since == null -> words.noRecord
            review.commitCount == 0 -> words.noCommits
            else -> words.commits(review.commitCount)
        }
        StateLine(review.branch ?: "—", look.live, line, end = "+${review.plusTotal} −${review.minusTotal}")
        BasicText(AnnotatedString(review.folder), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted, fontFamily = look.mono), softWrap = true)
    }
}

@Composable
private fun Flagged(flagged: List<FlaggedFile>, words: ReviewWords) {
    val look = kitLook()
    Panel(Modifier.testTag(ReviewTags.flagged), edge = look.ask) {
        StateLine("!", look.ask, words.flagTitle(flagged.size))
        for (f in flagged) {
            BasicText(AnnotatedString(f.location), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ask, fontFamily = look.mono), softWrap = true)
            BasicText(AnnotatedString(if (f.why == FlaggedFile.RUNS) words.flagRuns else words.flagProtected), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
        }
    }
}

@Composable
private fun Commits(review: CopyReview, words: ReviewWords) {
    if (review.commits.isEmpty()) return
    val look = kitLook()
    Column(Modifier.fillMaxWidth().testTag(ReviewTags.commits), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (c in review.commits.take(COMMITS_SHOWN)) {
            BasicText(AnnotatedString("${c.id.take(7)} ${c.subject}"), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink, fontFamily = look.mono), softWrap = true)
        }
        val more = review.commitCount - minOf(review.commits.size, COMMITS_SHOWN)
        if (more > 0) Note(words.moreCommits(more))
        if (review.hasMerges) Note(words.merges)
    }
}

private const val COMMITS_SHOWN = 12

@Composable
private fun Files(pane: ReviewPane, files: List<ReviewedFile>, part: ReviewPart, heading: String, words: ReviewWords, tag: String) {
    if (files.isEmpty()) return
    val look = kitLook()
    Section(heading, Modifier.testTag(tag)) {
        for (f in files) {
            val at = f.asChanged()
            ListRow(
                at.fileName, Modifier.testTag(ReviewTags.file(part, f.location)),
                detail = at.folder.ifEmpty { null }, onClick = { pane.open(part, f.location) },
                trailing = {
                    val counts = if (f.plus == null || f.minus == null) f.standing else "+${f.plus} −${f.minus}"
                    BasicText(counts, style = look.body.copy(color = look.muted))
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bring(state: ReviewState, review: CopyReview, words: ReviewWords) {
    val look = kitLook()
    Section(words.bringHeading, Modifier.testTag(ReviewTags.bring)) {
        if (review.canBring) {
            TextInput(state.folder, { state.folder = it }, Modifier.fillMaxWidth().testTag(ReviewTags.folder), label = words.folder, help = words.folderHint, code = true)
            TextInput(state.branchName, { state.branchName = it }, Modifier.fillMaxWidth().testTag(ReviewTags.branch), label = words.branch, code = true)
            val ready = state.folder.isNotBlank() && !state.busy
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(words.apply, { state.bring(BringHow.Apply) }, Modifier.testTag(ReviewTags.apply), kind = ButtonKind.Danger, enabled = ready && !review.hasMerges)
                Button(words.newBranch, { state.bring(BringHow.Branch) }, Modifier.testTag(ReviewTags.newBranch), kind = ButtonKind.Outline, enabled = ready && state.branchName.isNotBlank())
            }
            state.asking?.let { ask -> Ask(state, ask, words) }
        } else {
            Note(words.noBring)
        }
        // What came of the last press, where the buttons are: under them, so it is in view where it was pressed.
        state.notice?.let { n ->
            Banner(if (n.isError) BannerKind.Error else BannerKind.Info, n.words, Modifier.testTag(ReviewTags.notice), onDismiss = state::dismissNotice)
        }
        if (review.canBring) {
            Note(words.applyHint)
            Note(words.newBranchHint)
        }
        if (review.uncommitted.isNotEmpty()) {
            Button(words.patch, { state.savePatch() }, Modifier.testTag(ReviewTags.patch), kind = ButtonKind.Outline, enabled = !state.busy)
            Note(words.patchHint)
        }
    }
}

/**
 * The server's ask before it writes, in its words, right under the buttons that brought it up (a click elsewhere leaves it, Escape puts it
 * away): the focus starts on the way out, so a stray Enter does nothing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ask(state: ReviewState, ask: BringAsk, words: ReviewWords) {
    val look = kitLook()
    val way = remember { FocusRequester() }
    LaunchedEffect(ask) { runCatching { way.requestFocus() } }
    Panel(
        Modifier.testTag(ReviewTags.ask).onKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                state.cancelAsk()
                true
            } else false
        },
        edge = look.ask,
    ) {
        StateLine("!", look.ask, words.confirmTitle)
        BasicText(AnnotatedString(ask.words), Modifier.fillMaxWidth(), style = look.body.copy(color = look.ink), softWrap = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(words.confirmNo, { state.cancelAsk() }, Modifier.focusRequester(way), kind = ButtonKind.Quiet)
            Button(words.confirmYes, { state.confirm() }, kind = if (ask.how == BringHow.Apply) ButtonKind.Danger else ButtonKind.Main)
        }
    }
}

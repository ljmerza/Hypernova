package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.changes.atlasChangesLook
import com.prudnikweb.hypernova.ui.changes.changesFolder
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.review.ReviewPane
import com.prudnikweb.hypernova.ui.review.ReviewView
import com.prudnikweb.hypernova.ui.review.ReviewWords
import com.prudnikweb.hypernova.ui.review.rememberReviewPane
import com.prudnikweb.hypernova.ui.review.rememberReviewState
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/** The tag of the review's panel, for the tests. */
const val REVIEW_PANE_TAG = "review-pane"

/** The review's words, from this app's own file ([Ui]); a count in them is the plain number. */
internal fun reviewWords(): ReviewWords = ReviewWords(
    loading = Ui.desk_review_loading.text(),
    failed = Ui.desk_review_failed.text(),
    notRepo = { Ui.desk_review_not_repo.format(it) },
    noRecord = Ui.desk_review_no_record.text(),
    noCommits = Ui.desk_review_no_commits.text(),
    commits = { if (it == 1) Ui.desk_review_commit_one.text() else Ui.desk_review_commits.format(it) },
    uncommittedFiles = { Ui.desk_review_uncommitted.format(it) },
    committedFiles = { Ui.desk_review_committed.format(it) },
    nothing = Ui.desk_review_nothing.text(),
    flagTitle = { Ui.desk_review_flag_title.format(it) },
    flagProtected = Ui.desk_review_flag_protected.text(),
    flagRuns = Ui.desk_review_flag_runs.text(),
    hidden = { Ui.desk_review_hidden.format(it) },
    beyond = Ui.desk_review_beyond.text(),
    moreCommits = { Ui.desk_review_more_commits.format(it) },
    merges = Ui.desk_review_merges.text(),
    pick = Ui.desk_changes_pick.text(),
    bringHeading = Ui.desk_review_bring_heading.text(),
    folder = Ui.desk_review_folder.text(),
    folderHint = Ui.desk_review_folder_hint.text(),
    branch = Ui.desk_review_branch.text(),
    apply = Ui.desk_review_apply.text(),
    applyHint = Ui.desk_review_apply_hint.text(),
    newBranch = Ui.desk_review_new_branch.text(),
    newBranchHint = Ui.desk_review_new_branch_hint.text(),
    noBring = Ui.desk_review_no_bring.text(),
    patch = Ui.desk_review_patch.text(),
    patchHint = Ui.desk_review_patch_hint.text(),
    patchSaved = { path, files -> Ui.desk_review_patch_saved.format(path, files) },
    patchNone = Ui.desk_review_patch_none.text(),
    confirmTitle = Ui.desk_review_confirm_title.text(),
    confirmYes = Ui.desk_review_confirm_yes.text(),
    confirmNo = Ui.abort.text(),
    doneApply = { count, branch, folder -> Ui.desk_review_done_apply.format(count, branch, folder) },
    doneBranch = { branch, folder, count -> Ui.desk_review_done_branch.format(branch, folder, count) },
)

/**
 * Review changes of the isolated session [s], in the side pane ([SidePane]): its title and where the copy is, a way out, and the review
 * (`ui.review`), the summary, the files and the way back on the left where the pane has the room, and the chosen file's lines beside them.
 * [inPlace]: the pane is in the chat's place, so there's a way back to the chat as well. Escape's step back is [SidePane.back].
 */
@Composable
internal fun ReviewSide(hub: Station, s: Chat, inPlace: Boolean) {
    val words = remember { reviewWords() }
    val state = rememberReviewState(hub, s.ref, words)
    val pane = rememberReviewPane(state)
    DisposableEffect(pane) {
        val step = { pane.back() }
        SidePane.back = step
        onDispose { if (SidePane.back === step) SidePane.back = null }
    }
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (SidePane.takeKeys) {
            SidePane.takeKeys = false
            runCatching { keys.requestFocus() }
        }
    }
    Column(
        Modifier.fillMaxSize()
            .focusRequester(keys)
            // A press anywhere in the pane gives it the keys, and still goes on to what's under it.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    runCatching { keys.requestFocus() }
                }
            }
            .focusable(),
    ) {
        ReviewHeader(pane, s, inPlace)
        Spacer(Modifier.height(8.dp))
        ReviewView(pane, words, atlasChangesLook(), Modifier.weight(1f).fillMaxWidth())
    }
}

/** The title and the copy's folder, with Back (from a file, or where the pane is the chat's place) and Hide this. */
@Composable
private fun ReviewHeader(pane: ReviewPane, s: Chat, inPlace: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (inPlace || pane.openPath != null) Capsule(Ui.go_previous.text(), { if (!pane.back()) SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
        Column(Modifier.weight(1f)) {
            Prose(Ui.desk_review_title.text(), Modifier.semantics { heading() }, style = Lettering.headline, maxLines = 1)
            Prose(changesFolder(s), style = Lettering.fine, color = Hue.textDim, maxLines = 1)
        }
        Capsule(DesktopStrings.getString(Str.thread_dismiss), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
    }
}

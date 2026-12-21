package com.prudnikweb.hypernova.ui.review

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.BringHow
import com.prudnikweb.hypernova.data.CopyReview
import com.prudnikweb.hypernova.data.IsolatedConfirmAsked
import com.prudnikweb.hypernova.data.ReviewCalls
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.LocalLifeScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the server wants confirmed before it writes: how, and its own [words] (they name the folder, the branch and the number of commits). */
class BringAsk(val how: BringHow, val words: String)

/** What the last thing the person did came to: [words] to show, and whether it went [isError]. */
class ReviewNotice(val words: String, val isError: Boolean)

/**
 * Review changes for one isolated session ([chat]): the copy as the server reads it, the real folder and branch name the person gave, the server's
 * ask before it writes, and what came of it. The git work is the server's (data/IsolatedReview.kt); this only asks and holds what's shown.
 */
@Stable
class ReviewState(hub: Station, val chat: String, private val scope: CoroutineScope, private val words: ReviewWords) {
    internal val calls = ReviewCalls(hub)

    var review by mutableStateOf<CopyReview?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    /** The real folder the work goes back to, and the name of a new branch: the person's, or the server's suggestion. */
    var folder by mutableStateOf("")
    var branchName by mutableStateOf("")

    var asking by mutableStateOf<BringAsk?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<ReviewNotice?>(null)
        private set

    fun dismissNotice() {
        notice = null
    }

    fun cancelAsk() {
        asking = null
    }

    /** Reads the copy again; the first read fills the folder with the server's suggestion and the branch with a name. */
    suspend fun load() {
        calls.review(chat).fold(
            onSuccess = { r ->
                review = r
                failure = null
                if (folder.isBlank()) folder = r.real.orEmpty()
                if (branchName.isBlank()) branchName = "hypernova/${r.head ?: "work"}"
            },
            onFailure = { if (review == null) failure = it.message.orEmpty() },
        )
    }

    /** The person chose a way back: the server checks everything and gives its ask, or says why not (a refusal is shown as it is). */
    fun bring(how: BringHow) {
        val head = review?.head ?: return
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            val r = calls.bring(chat, how, folder.trim(), branchName.trim(), head, sure = false)
            busy = false
            val e = r.exceptionOrNull()
            when {
                e is IsolatedConfirmAsked -> asking = BringAsk(how, e.words)
                e != null -> notice = ReviewNotice(e.message.orEmpty(), isError = true)
                else -> notice = ReviewNotice(words.failed, isError = true)
            }
        }
    }

    /** The person said yes to the server's ask. */
    fun confirm() {
        val ask = asking ?: return
        val head = review?.head ?: return
        asking = null
        busy = true
        scope.launch {
            val r = calls.bring(chat, ask.how, folder.trim(), branchName.trim(), head, sure = true)
            busy = false
            r.fold(
                onSuccess = { done ->
                    notice = ReviewNotice(
                        if (done.how == BringHow.Apply.wire) words.doneApply(done.count, done.branch, done.folder) else words.doneBranch(done.branch, done.folder, done.count),
                        isError = false,
                    )
                    load()
                },
                onFailure = { notice = ReviewNotice(it.message.orEmpty(), isError = true) },
            )
        }
    }

    /** Writes what the copy hasn't committed as a patch on the server. Nothing is applied. */
    fun savePatch() {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            val r = calls.savePatch(chat)
            busy = false
            r.fold(
                onSuccess = { p -> notice = ReviewNotice(if (p.path == null) words.patchNone else words.patchSaved(p.path!!, p.files), isError = false) },
                onFailure = { notice = ReviewNotice(it.message.orEmpty(), isError = true) },
            )
        }
    }
}

/** The state of the review of [chat] on [hub]; another session is another state. */
@Composable
fun rememberReviewState(hub: Station, chat: String, words: ReviewWords): ReviewState {
    val scope = LocalLifeScope.current
    return remember(hub, chat) { ReviewState(hub, chat, scope, words) }
}

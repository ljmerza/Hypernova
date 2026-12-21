package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.changes.ChangedPath
import com.prudnikweb.hypernova.data.changes.FileDelta
import com.prudnikweb.hypernova.data.changes.FileState
import com.prudnikweb.hypernova.data.changes.readFileDelta
import org.json.JSONArray
import org.json.JSONObject

// Review changes and Bring back (docs/PROTOCOL.md, "Review and bring back"): what an isolated session's copy has that its start didn't,
// the files that must not change, and its commits brought into the real folder. The server does all the git; this only asks and reads.
// A refusal arrives as AgentSettingRefused with the server's own words (they name the files and the folder); the server's ask before it
// writes arrives as IsolatedConfirmAsked with the words to show.

/** The two parts of a copy's work: what it committed since its start, and what it hasn't committed. */
enum class ReviewPart(val wire: String) { Committed("committed"), Uncommitted("uncommitted") }

/** How the work comes back: its commits applied onto the branch the real folder is on, or made a new branch there (not checked out). */
enum class BringHow(val wire: String) { Apply("apply"), Branch("branch") }

/** One file the copy changed. [standing]: `M`, `A` or `D`. [plus] and [minus] are null for a binary or a file too big to count. */
@Immutable
data class ReviewedFile(val location: String, val standing: String, val isNew: Boolean, val plus: Int?, val minus: Int?, val isBinary: Boolean) {
    /** The file as the Changes pages' list has it, so their file page (the diff) draws it. */
    fun asChanged(): ChangedPath = ChangedPath(
        path = location,
        state = when (standing) { "A" -> FileState.New; "D" -> FileState.Deleted; else -> FileState.Edited },
        untracked = isNew, added = plus, removed = minus, binary = isBinary, bySession = true,
    )
}

/** A file that mustn't change, and [why]: [PROTECTED] (the project's list names it) or [RUNS] (it makes the owner's tools run something by themselves). */
@Immutable
data class FlaggedFile(val location: String, val why: String) {
    companion object {
        const val PROTECTED = "protected"
        const val RUNS = "runs"
    }
}

/** One commit of the copy since its start: the first 12 letters of its id, and its subject. */
@Immutable
data class ReviewedCommit(val id: String, val subject: String)

/**
 * What a session's copy has that its start didn't. [isRepo] false: [cannot] says why nothing else is there. [since] is null when the server
 * has no record of the start (the commits aren't known then). [real]: a folder the server suggests bringing the work back to.
 */
@Immutable
data class CopyReview(
    val isRepo: Boolean,
    val cannot: String?,
    val folder: String,
    val branch: String?,
    val head: String?,
    val since: String?,
    val commits: List<ReviewedCommit>,
    val moreCommits: Int,
    val hasMerges: Boolean,
    val committed: List<ReviewedFile>,
    val uncommitted: List<ReviewedFile>,
    val flagged: List<FlaggedFile>,
    val protectedGlobs: Int?,
    val notShown: Int,
    val beyondShown: Boolean,
    val plusTotal: Int,
    val minusTotal: Int,
    val real: String?,
) {
    /** How many commits since its start, those listed and the rest. */
    val commitCount: Int get() = commits.size + moreCommits

    /** The copy has nothing to bring back or look at: no commit and no uncommitted file. */
    val isEmpty: Boolean get() = committed.isEmpty() && uncommitted.isEmpty() && commitCount == 0

    /** Whether a bring back has anything to bring: commits since a start the server knows. */
    val canBring: Boolean get() = isRepo && since != null && commitCount > 0 && head != null

    fun files(part: ReviewPart): List<ReviewedFile> = if (part == ReviewPart.Committed) committed else uncommitted

    /** [part]'s files as the Changes pages' list. */
    fun changeList(part: ReviewPart): ChangeList {
        val list = files(part)
        return ChangeList(
            inRepository = isRepo, branch = branch, justThisSession = false, files = list.map { it.asChanged() }, elsewhereCount = 0, secretCount = notShown,
            cutShort = beyondShown, linesAdded = list.sumOf { it.plus ?: 0 }, linesRemoved = list.sumOf { it.minus ?: 0 },
        )
    }

    companion object {
        fun read(o: JSONObject): CopyReview {
            fun text(key: String): String? = (o.opt(key) as? String)?.takeIf { it.isNotBlank() }
            fun count(key: String): Int = (o.opt(key) as? Number)?.toInt() ?: 0
            return CopyReview(
                isRepo = o.opt("isRepo") == true, cannot = text("cannot"), folder = text("folder").orEmpty(), branch = text("branch"), head = text("head"),
                since = text("since"),
                commits = objects(o.optJSONArray("commits")).mapNotNull { c -> (c.opt("id") as? String)?.let { ReviewedCommit(it, c.optString("subject", "")) } },
                moreCommits = count("moreCommits"), hasMerges = o.opt("hasMerges") == true,
                committed = files(o.optJSONArray("committed")), uncommitted = files(o.optJSONArray("uncommitted")),
                flagged = objects(o.optJSONArray("flagged")).mapNotNull { f -> (f.opt("location") as? String)?.let { FlaggedFile(it, f.optString("why", FlaggedFile.PROTECTED)) } },
                protectedGlobs = (o.opt("protectedGlobs") as? Number)?.toInt(), notShown = count("notShown"), beyondShown = o.opt("beyondShown") == true,
                plusTotal = count("plusTotal"), minusTotal = count("minusTotal"), real = text("real"),
            )
        }

        private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.opt(it) as? JSONObject }

        private fun files(a: JSONArray?): List<ReviewedFile> = objects(a).mapNotNull { f ->
            val at = (f.opt("location") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ReviewedFile(at, f.optString("standing", "M"), f.opt("newFile") == true, (f.opt("plusLines") as? Number)?.toInt(), (f.opt("minusLines") as? Number)?.toInt(), f.opt("nonText") == true)
        }
    }
}

/** What a bring back did: [count] commits [how], in [folder], on [branch] (the one they were applied onto, or the new one), ending at [head]. */
@Immutable
data class BroughtBack(val how: String, val folder: String, val branch: String, val head: String, val count: Int) {
    companion object {
        fun read(o: JSONObject): BroughtBack = BroughtBack(o.optString("how"), o.optString("folder"), o.optString("branch"), o.optString("head"), (o.opt("count") as? Number)?.toInt() ?: 0)
    }
}

/** The uncommitted changes written as a patch file the server keeps: its [path] on the server (null when there was nothing to put in it), how many [files], and those it names instead. */
@Immutable
data class SavedPatch(val path: String?, val files: Int, val notInPatch: List<String>, val isCut: Boolean) {
    companion object {
        fun read(o: JSONObject): SavedPatch {
            val names = o.optJSONArray("notInPatch")
            return SavedPatch((o.opt("path") as? String)?.takeIf { it.isNotBlank() }, (o.opt("files") as? Number)?.toInt() ?: 0,
                if (names == null) emptyList() else (0 until names.length()).mapNotNull { names.opt(it) as? String }, o.opt("isCut") == true)
        }
    }
}

/** The review's calls, over [station]'s generic call. */
class ReviewCalls(private val station: Station) {
    suspend fun review(chat: String): Result<CopyReview> = station.agentExt("GET", path(chat)).map(CopyReview::read)

    /** One file's diff, in the shape the Changes pages draw. */
    suspend fun diff(chat: String, part: ReviewPart, location: String): Result<FileDelta> =
        station.agentExt("GET", "${path(chat)}/diff?part=${part.wire}&location=${Caller.escape(location)}").map { readFileDelta(location, it) }

    /** Writes what the copy hasn't committed as a patch on the server; nothing is applied anywhere. */
    suspend fun savePatch(chat: String): Result<SavedPatch> = station.agentExt("POST", "${path(chat)}/patch", JSONObject()).map(SavedPatch::read)

    /**
     * Brings the commits the copy was shown with ([head]) into [folder]. With [sure] false the server checks everything and answers with its
     * ask ([IsolatedConfirmAsked], naming the folder, the branch and the number of commits), or with the reason it refuses (`AgentSettingRefused`).
     * [branch] is the new branch's name for [BringHow.Branch].
     */
    suspend fun bring(chat: String, how: BringHow, folder: String, branch: String, head: String, sure: Boolean): Result<BroughtBack> {
        val body = JSONObject().put("how", how.wire).put("folder", folder).put("head", head).put("sure", sure)
        if (how == BringHow.Branch) body.put("branch", branch)
        val got = station.agentExt("POST", "${path(chat)}/bring", body, slow = true)
        val e = got.exceptionOrNull() as? AgentSettingRefused
        if (e != null && e.code == IsolatedCalls.CONFIRM_NEEDED) return Result.failure(IsolatedConfirmAsked(e.message ?: ""))
        return got.map(BroughtBack::read)
    }

    companion object {
        fun path(chat: String): String = "/api/chats/${chat.filter { it.isLetterOrDigit() || it == '-' }}/isolated-review"
    }
}

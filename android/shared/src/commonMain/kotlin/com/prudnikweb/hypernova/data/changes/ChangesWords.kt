package com.prudnikweb.hypernova.data.changes

/** Every word these pages show, and the requests they send. Replace this object's contents to change the words. */
object ChangesWords {
    const val title = "Changes"
    const val loading = "Comparing with the last commit…"
    const val couldNotLoad = "This couldn't be loaded from your server."
    const val retry = "Retry"
    const val notARepository = "No git here, so there's no earlier version to compare with."
    const val allClean = "Everything matches the last commit."
    const val cutShort = "The list stops at 300 files; more have changed."
    const val showEveryChange = "Show every change"
    const val justThisSession = "Just this session's"
    const val edited = "Edited"
    const val new = "New"
    const val deleted = "Deleted"
    const val binary = "Binary"
    const val binaryFile = "Binary file, so there are no text lines to compare."
    const val noLines = "Its lines are the same; only something else about the file changed."
    const val cutOff = "This diff is cut off here because it's too long."

    /** The second line of the title with a branch. */
    fun subtitle(branch: String, folder: String): String = "$branch in $folder"

    /** A count, grouped with commas: 2,040. */
    fun count(n: Int): String {
        val digits = if (n < 0) (-n.toLong()).toString() else n.toString()
        val grouped = digits.reversed().chunked(3).joinToString(",").reversed()
        return if (n < 0) "-$grouped" else grouped
    }

    /** Lines added, as shown beside a file: +12. */
    fun added(n: Int): String = "+${count(n)}"

    /** Lines removed, with a true minus sign: −3. */
    fun removed(n: Int): String = "−${count(n)}"

    /** The mark on an added and a removed row of a diff. */
    const val addedMark = "+"
    const val removedMark = "−"

    fun filesChanged(n: Int): String = if (n == 1) "1 file changed" else "${count(n)} files changed"

    fun elsewhere(n: Int): String =
        if (n == 1) "1 other changed file here didn't come from this session."
        else "${count(n)} other changed files here didn't come from this session."

    fun secretsHidden(n: Int): String =
        if (n == 1) "1 changed file with secrets in it isn't listed."
        else "${count(n)} changed files with secrets in them aren't listed."

    fun state(state: FileState): String = when (state) {
        FileState.Edited -> edited
        FileState.New -> new
        FileState.Deleted -> deleted
    }

    fun askToCommit(agent: String): String = "Ask $agent to commit"

    fun commitNote(agent: String): String = "$agent commits in this repo's style and doesn't push."

    fun commitWaits(agent: String): String = "$agent is still working, so committing has to wait."

    /** The most files a commit request names one by one. */
    const val mostNamedFiles = 20

    /** What the agent is asked to do; not shown on screen. */
    fun commitRequest(list: ChangeList): String =
        if (list.justThisSession && list.files.isNotEmpty() && list.files.size <= mostNamedFiles) {
            val paths = list.files.joinToString(", ") { it.path }
            "Commit the work from this session, in these files only: $paths. First read the diff of these files " +
                "and the recent history, so the message reads the way this repository's messages do, saying what " +
                "changed and why. Don't stage anything else, never include credentials, and don't push."
        } else {
            "Commit the work from this session. First read the status, the diff and the recent history, so the " +
                "message reads the way this repository's messages do, saying what changed and why. Stage only what " +
                "belongs to this work, never include credentials or unrelated files, and don't push."
        }
}

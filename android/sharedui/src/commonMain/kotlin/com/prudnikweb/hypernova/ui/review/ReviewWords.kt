package com.prudnikweb.hypernova.ui.review

import androidx.compose.runtime.Immutable

/** Every word the review says, given by the host (a new word is the host's string file's: the desktop's `strings_desktop.xml`). */
@Immutable
class ReviewWords(
    val loading: String,
    /** The read failed and the server gave no words. */
    val failed: String,
    /** Its folder isn't a repository; the server's reason is given. */
    val notRepo: (String) -> String,
    val noRecord: String,
    val noCommits: String,
    val commits: (Int) -> String,
    val uncommittedFiles: (Int) -> String,
    val committedFiles: (Int) -> String,
    val nothing: String,
    val flagTitle: (Int) -> String,
    val flagProtected: String,
    val flagRuns: String,
    val hidden: (Int) -> String,
    val beyond: String,
    val moreCommits: (Int) -> String,
    val merges: String,
    val pick: String,
    val bringHeading: String,
    val folder: String,
    val folderHint: String,
    val branch: String,
    val apply: String,
    val applyHint: String,
    val newBranch: String,
    val newBranchHint: String,
    val noBring: String,
    val patch: String,
    val patchHint: String,
    val patchSaved: (String, Int) -> String,
    val patchNone: String,
    val confirmTitle: String,
    val confirmYes: String,
    val confirmNo: String,
    val doneApply: (Int, String, String) -> String,
    val doneBranch: (String, String, Int) -> String,
)

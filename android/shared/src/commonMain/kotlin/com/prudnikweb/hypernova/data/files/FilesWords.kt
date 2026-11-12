package com.prudnikweb.hypernova.data.files

import kotlin.math.roundToLong

/**
 * Every word the files screens show, in one place so it can be replaced later.
 * English, sentence case, never all capitals and never letter-spaced.
 */
object FilesWords {
    // ---- numbers ----

    /** A count, grouped by thousands: `2,040`. */
    fun count(n: Long): String {
        val digits = if (n < 0) (-n).toString() else n.toString()
        val sb = StringBuilder()
        for ((i, c) in digits.withIndex()) {
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
            sb.append(c)
        }
        return if (n < 0) "-$sb" else sb.toString()
    }

    fun count(n: Int): String = count(n.toLong())

    private val units = listOf("KB", "MB", "GB", "TB", "PB", "EB")

    /** `0 B`, `512 B`, then one decimal place from 1024: `1.5 KB`, `12.4 MB`, `2.0 GB`. */
    fun size(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        if (b < 1024) return "$b B"
        var v = b / 1024.0
        var i = 0
        while (v >= 1024.0 && i < units.lastIndex) { v /= 1024.0; i++ }
        var tenths = (v * 10.0).roundToLong()
        if (tenths >= 10240 && i < units.lastIndex) { i++; tenths = (v / 1024.0 * 10.0).roundToLong() }
        return "${tenths / 10}.${tenths % 10} ${units[i]}"
    }

    /** How long ago [changedAt] was, as seen at [nowMs]. A future time counts as `just now`. */
    fun age(changedAt: Long, nowMs: Long): String {
        val diff = nowMs - changedAt
        if (diff < 60_000L) return justNow
        val minutes = diff / 60_000L
        if (minutes < 60) return "$minutes min ago"
        val hours = diff / 3_600_000L
        if (hours < 24) return "$hours h ago"
        val days = diff / 86_400_000L
        if (days < 30) return if (days == 1L) "1 day ago" else "$days days ago"
        if (days < 365) return "${days / 30} mo ago"
        return "${days / 365} yr ago"
    }

    const val justNow = "just now"

    // ---- the folder browser ----

    const val opening = "Opening…"
    const val nothingHere = "Nothing here."

    fun cutShort(shown: Int, total: Int): String =
        "Showing ${count(shown)} of ${count(total)}. The rest are further in."

    /** A row's name as shown: a folder's has `/` after it. */
    fun rowName(row: FolderRow): String = if (row.isFolder) "${row.name}/" else row.name

    fun lockLine(lock: RowLock): String = when (lock) {
        RowLock.Secret -> "Private"
        RowLock.LeadsOutside -> "Link to outside"
        RowLock.KeyFolder -> "Private"
    }

    fun lockExplanation(lock: RowLock): String = when (lock) {
        RowLock.Secret -> holdsSecretsLine
        RowLock.KeyFolder -> keyPlaceLine
        RowLock.LeadsOutside -> "This link goes somewhere this app doesn't open."
    }

    private fun lockShort(lock: RowLock): String = when (lock) {
        RowLock.LeadsOutside -> "link to outside"
        else -> "private"
    }

    /** The small line under a row's name, or null when there's nothing to say. */
    fun rowLine(row: FolderRow, nowMs: Long): String? {
        row.lock?.let { return lockLine(it) }
        if (row.isFolder) return null
        return if (row.changedAt > 0) "${size(row.size)}, ${age(row.changedAt, nowMs)}" else size(row.size)
    }

    /** The full description of a row for screen readers. */
    fun rowDescription(row: FolderRow, nowMs: Long): String {
        val kind = if (row.isFolder) "Folder" else "File"
        row.lock?.let { return "$kind ${row.name}, ${lockShort(it)}" }
        if (row.isFolder) return "$kind ${row.name}"
        val base = "$kind ${row.name}, ${size(row.size)}"
        return if (row.changedAt > 0) "$base, changed ${age(row.changedAt, nowMs)}" else base
    }

    // ---- a file ----

    const val viewAsWebPage = "View as a web page"
    const val sourceTab = "Source"
    const val readingTab = "Reading"
    const val wrapOn = "Wrap lines: on"
    const val wrapOff = "Wrap lines: off"
    const val viewOnlyNote = "Written by an agent. You can read it here, but it can't be copied or sent."
    const val onlyFirstPart = "Only the first 512 KB is shown."
    const val pictureHint = "Pinch to zoom. Double-tap to fit."
    const val noPreviewHeading = "No preview for this file"
    const val noPreviewLine = "Use the options below to send it on, save a copy or open it in another app."

    // ---- the transfer bar ----

    fun getting(fileName: String): String = "Getting $fileName"
    fun progressKnown(done: Long, total: Long): String = "${size(done)} of ${size(total)}"
    fun progressSoFar(done: Long): String = "${size(done)} so far"
    fun downloaded(bytes: Long): String = "${size(bytes)} downloaded"
    const val stop = "Stop"
    const val dismiss = "Dismiss"
    const val retry = "Retry"
    const val copySaved = "Copy saved."
    const val done = "Done"
    const val viewIt = "View it"
    const val saveFailed = "That location didn't work. Try another."
    const val noAppForIt = "Nothing here can open this kind of file. Send it on or save a copy instead."
    const val sendTo = "Send to…"
    const val saveACopy = "Save a copy"
    const val openIn = "Open in…"
    const val couldNotFinish = "Couldn't finish downloading this."
    const val couldNotSave = "Couldn't put the downloaded file in place."
    const val progressLabel = "Download progress"

    /** The words for a failed download that had got [done] bytes. */
    fun failure(trouble: Trouble, done: Long): String {
        val size = trouble.size
        val max = trouble.max
        return when {
            trouble.kind == TroubleKind.TooBig && size != null && max != null ->
                "Too big to download: it's ${size(size)}, and downloads stop at ${size(max)}."
            trouble.canRetry && done > 0 -> "Stopped after ${size(done)}. Retry picks up where it left off."
            trouble.canRetry -> trouble.message.ifBlank { couldNotFinish }
            else -> couldNotFinish
        }
    }

    // ---- when something goes wrong ----

    const val holdsSecretsLine = "It looks like this holds keys or passwords, so it's never sent here."
    const val keyPlaceLine = "This folder holds sign-in details or private data, so it can't be opened here."
    private const val goneLine = "It may have been moved or deleted."
    private const val tooBigPlain = "It's more than this app can open."
    private const val otherKindLine = "Open it as what it is."

    fun troubleHeading(t: Trouble, forFolder: Boolean): String = when (t.kind) {
        TroubleKind.OutsideProjects -> "This folder isn't available"
        TroubleKind.HoldsSecrets, TroubleKind.KeyPlace -> "Kept private"
        TroubleKind.TooBig -> if (t.isViewLimit) "This file is too big to open here" else "This file can't be downloaded"
        TroubleKind.Gone -> if (forFolder) "This folder is no longer there" else "This file is no longer there"
        TroubleKind.AttachmentExpired -> "This attachment has expired"
        TroubleKind.MacBlocked -> "macOS blocked this"
        TroubleKind.Unreadable -> "No permission to read this"
        TroubleKind.WrongKind -> if (t.isActuallyFolder) "This turned out to be a folder" else "This turned out to be a file"
        TroubleKind.NoConnection -> "The server didn't answer"
        TroubleKind.Other -> "Something went wrong opening this"
    }

    /** The line of explanation; [shortRoot] is the projects root already shortened for showing, if known. */
    fun troubleLine(t: Trouble, shortRoot: String?): String {
        val size = t.size
        val max = t.max
        return when (t.kind) {
            TroubleKind.OutsideProjects ->
                if (!shortRoot.isNullOrBlank()) "Only folders inside $shortRoot can be opened here."
                else "Only your projects folder and the folders your sessions run in can be opened here."
            TroubleKind.HoldsSecrets -> holdsSecretsLine
            TroubleKind.KeyPlace -> keyPlaceLine
            TroubleKind.TooBig ->
                if (size == null || max == null) tooBigPlain
                else if (t.isViewLimit) "It's ${size(size)}. Files up to ${size(max)} open here."
                else "It's ${size(size)}, and downloads stop at ${size(max)}."
            TroubleKind.Gone -> goneLine
            TroubleKind.AttachmentExpired -> "Attachments are deleted after 30 days. Send the file again if you still need it."
            TroubleKind.MacBlocked -> "Give the service access, then try opening it again."
            TroubleKind.Unreadable -> "The server's account can't open it."
            TroubleKind.WrongKind -> otherKindLine
            TroubleKind.NoConnection, TroubleKind.Other -> t.message
        }
    }

    /** Extra steps to follow, or null. */
    fun troubleSteps(t: Trouble): String? = when (t.kind) {
        TroubleKind.MacBlocked ->
            "On the Mac, open System Settings, then Privacy & Security, and allow node under Files and Folders or Full Disk Access."
        else -> null
    }

    const val goToProjects = "Go to projects"
    const val allowInSettings = "Allow in Settings"
    const val downloadIt = "Download it"
    const val backUpOneLevel = "Back up one level"
    const val viewAsFolder = "View as folder"
    const val viewAsFile = "View as file"
}

package com.prudnikweb.hypernova.data

/**
 * Files picked in the server's own folders for a message (docs/DECISIONS.md, "Files in Attach: on this phone or on the
 * server"). Nothing is uploaded or fetched: each one goes in the text as an `@"path"` mention ahead of the words, the form the
 * server already gives the files it keeps (docs/PROTOCOL.md, "Attachments"), so no daemon has to know about them.
 */
object ServerFiles {
    /**
     * Whether [path] can sit inside `@"…"`: an absolute path with no double quote to close the mention early, and nothing
     * that breaks the line or can't be printed. Spaces, apostrophes and other scripts are fine.
     */
    fun mentionable(path: String): Boolean =
        path.startsWith("/") && path.none { it == '"' || it.isISOControl() || it == ' ' || it == ' ' }

    /** [text] with [paths] mentioned ahead of it: `@"a" @"b"`, a blank line, then the words; with no words, the mentions and a space. */
    fun withMentions(text: String, paths: List<String>): String {
        if (paths.isEmpty()) return text
        val mentions = paths.joinToString(" ") { "@\"$it\"" }
        return if (text.isBlank()) "$mentions " else "$mentions\n\n$text"
    }

    /** What a send of [text] with the box's [files] gives the server: the words, server files mentioned in them, and the uploads. */
    fun forSend(text: String, files: List<DraftDocument>): Pair<String, List<Enclosure>> {
        val (server, uploaded) = files.partition { it.onServer }
        return withMentions(text, server.mapNotNull { it.upload?.location }) to uploaded.mapNotNull { it.upload }
    }

    /**
     * Puts [picked] (each path with its size, as the folder listed it) in the box [key] as chips with nothing to upload.
     * One already in the box, one that can't be mentioned, and any past the box's limit are left out. How many went in.
     */
    fun add(key: String, picked: List<Pair<String, Long>>): Int {
        var added = 0
        for ((path, size) in picked) {
            val box = EncloseDrafts.forKey(key)
            if (box.size >= EncloseDrafts.LIMIT) break
            if (!mentionable(path) || box.any { it.onServer && it.upload?.location == path }) continue
            val name = path.trimEnd('/').substringAfterLast('/')
            val chip = DraftDocument(EncloseDrafts.freshId(), name, picture = false, onServer = true)
            chip.upload = Enclosure(path, name, null, size)
            EncloseDrafts.put(key, chip)
            added++
        }
        return added
    }
}

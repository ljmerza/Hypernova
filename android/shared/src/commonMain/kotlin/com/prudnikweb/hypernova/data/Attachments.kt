// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.Job

private val pictureExtensions = setOf("bmp", "gif", "heic", "heif", "jpeg", "jpg", "png", "webp")

/** Whether the file can be shown as a picture, judged by its type and by its name's extension. */
fun seemsPicture(mime: String?, name: String): Boolean {
    if (mime != null && mime.startsWith("image/") && mime != "image/svg+xml") return true
    val dot = name.lastIndexOf('.')
    if (dot < 0) return false
    return name.substring(dot + 1).lowercase(Locale.ROOT) in pictureExtensions
}

/** A file that is on the server. */
@Immutable
data class Enclosure(val location: String, val name: String, val mediaType: String?, val byteCount: Long) {
    val picture: Boolean get() = seemsPicture(mediaType, name)
}

/** A picked file waiting to be uploaded; [pour] streams it, [byteCount] is -1 when unknown. */
class Transfer(val name: String, val mediaType: String, val byteCount: Long, val pour: (OutputStream) -> Unit)

/** A file in a message box, with its preview and how its upload is going. */
@Stable
class DraftDocument(val ref: Long, val name: String, val picture: Boolean, val onServer: Boolean = false) {
    var preview: Any? by mutableStateOf(null)
    var upload: Enclosure? by mutableStateOf(null)
    var broke: String? by mutableStateOf(null)
    var work: Job? = null
    var comesFrom: Any? = null
    var scratch: Boolean = false

    val inTransit: Boolean get() = upload == null && broke == null
}

/** The files and returned words waiting in each message box, by the box's key. */
object EncloseDrafts {
    const val LIMIT = 10

    private val lock = Any()
    private var lastId = 0L
    private val files = mutableStateMapOf<String, List<DraftDocument>>()
    private val back = mutableStateMapOf<String, String>()

    fun forKey(key: String): List<DraftDocument> = files[key] ?: emptyList()

    fun freshId(): Long = synchronized(lock) { ++lastId }

    fun put(key: String, f: DraftDocument) {
        synchronized(lock) { files[key] = forKey(key) + f }
    }

    fun drop(key: String, f: DraftDocument) {
        synchronized(lock) {
            val now = files[key] ?: return
            val i = now.indexOfFirst { it === f }
            if (i < 0) return
            val left = now.filterIndexed { j, _ -> j != i }
            if (left.isEmpty()) {
                files.remove(key)
            } else {
                files[key] = left
            }
        }
    }

    fun claim(key: String): List<DraftDocument> = synchronized(lock) { files.remove(key) ?: emptyList() }

    fun putBack(key: String, files: List<DraftDocument>) {
        if (files.isEmpty()) return
        synchronized(lock) { this.files[key] = (files + forKey(key)).distinctBy { it.ref } }
    }

    fun handBack(key: String, text: String) {
        if (text.isBlank()) return
        synchronized(lock) {
            val waiting = back[key]
            back[key] = if (waiting == null) text else joined(waiting, text)
        }
    }

    fun handedBack(key: String): String? = back[key]

    fun reclaim(key: String): String? = synchronized(lock) { back.remove(key) }

    fun joined(back: String, typed: String): String = when {
        typed.isBlank() -> back
        startsWithCommand(back) -> "$typed\n$back"
        else -> "$back\n$typed"
    }

    // A slash, a name with no whitespace or slash in it, then whitespace or the end; leading whitespace allowed.
    private fun startsWithCommand(text: String): Boolean {
        var i = 0
        while (i < text.length && text[i].isWhitespace()) i++
        if (i >= text.length || text[i] != '/') return false
        i++
        val nameStart = i
        while (i < text.length && !text[i].isWhitespace() && text[i] != '/') i++
        if (i == nameStart) return false
        return i == text.length || text[i].isWhitespace()
    }
}

/** Keeps what belongs to a session's message box with it when the session continues under a new id. */
object SessionCarry {
    private val typed = HashMap<String, String>()

    fun typing(sessionId: String, text: String) {
        synchronized(typed) {
            if (text.isEmpty()) typed.remove(sessionId) else typed[sessionId] = text
        }
    }

    fun moved(old: String, to: String) {
        if (old == to) return
        EncloseDrafts.putBack(to, EncloseDrafts.claim(old))
        EncloseDrafts.reclaim(old)?.let { EncloseDrafts.handBack(to, it) }
        synchronized(typed) { typed.remove(old) }?.let { EncloseDrafts.handBack(to, it) }
        Asides.moved(old, to)
    }
}

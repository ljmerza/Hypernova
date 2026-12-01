package com.prudnikweb.hypernova.widget.rules

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** An answer from this phone on its way ([Granting], [Refusing]), or the last one that didn't get through. */
enum class AnswerNote { Granting, Refusing, Broke }

/** Where the answers on their way and the answers done live (Compose state in the app, so a change redraws). */
interface NoteBook {
    var notes: Map<String, AnswerNote>
    var done: Set<String>
}

/**
 * Answering from the widget (and from a notification): an approval's Allow or Deny, or a press on Claude Code's
 * own dialog in a terminal. Every step is drawn at once through [show] (whose callback runs when that picture is
 * on the widget). Runs in [scope], one thing at a time.
 */
class AnswerDesk(
    private val scope: CoroutineScope,
    private val book: NoteBook,
    private val show: (onShown: (() -> Unit)?) -> Unit,
    private val holdMs: Long = HOLD_MS,
    private val failedMs: Long = FAILED_MS,
) {
    private val attempts = HashMap<String, Int>()

    /**
     * Allow ([allow]) or Deny approval [id] through [send] (completing with whether the computer took it); a null
     * [send] means no hub has it: [onResult] false and [finished] at once.
     */
    fun approval(id: String, allow: Boolean, send: (suspend () -> Boolean)?, onResult: (Boolean) -> Unit, finished: () -> Unit) {
        if (send == null) {
            safely { onResult(false) }
            safely(finished)
            return
        }
        run(id, allow, send, onResult, finished)
    }

    /** Presses option [choice] of menu [id] through [send]; with no hub (null) or a choice below 0, only [finished]. */
    fun menu(id: String, allow: Boolean, choice: Int, send: (suspend () -> Boolean)?, finished: () -> Unit) {
        if (send == null || choice < 0) {
            safely(finished)
            return
        }
        run(id, allow, send, {}, finished)
    }

    private fun run(id: String, allow: Boolean, send: suspend () -> Boolean, onResult: (Boolean) -> Unit, finished: () -> Unit) {
        val once = Once(finished)
        scope.launch {
            val attempt = (attempts[id] ?: 0) + 1
            attempts[id] = attempt
            book.notes = book.notes + (id to if (allow) AnswerNote.Granting else AnswerNote.Refusing)
            show(null)
            // Android gives a receiver's held broadcast about ten seconds: let go at eight, answer or not.
            val hold = launch {
                delay(holdMs)
                once()
            }
            val taken = try {
                send()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                false
            }
            safely { onResult(taken) }
            if (taken) {
                book.done = book.done + id
                book.notes = book.notes - id
            } else {
                book.notes = book.notes + (id to AnswerNote.Broke)
                launch {
                    delay(failedMs)
                    if (attempts[id] == attempt && book.notes[id] == AnswerNote.Broke) book.notes = book.notes - id
                }
            }
            show {
                hold.cancel()
                once()
            }
        }
    }

    private class Once(private val f: () -> Unit) {
        private var ran = false
        operator fun invoke() {
            if (ran) return
            ran = true
            safely(f)
        }
    }

    companion object {
        const val HOLD_MS = 8000L
        const val FAILED_MS = 8000L

        private fun safely(f: () -> Unit) {
            try {
                f()
            } catch (_: Throwable) {
            }
        }
    }
}

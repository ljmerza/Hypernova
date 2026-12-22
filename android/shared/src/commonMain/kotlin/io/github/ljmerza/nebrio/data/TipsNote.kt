package io.github.ljmerza.nebrio.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * The tips of Settings › Hidden gestures, by id, in the page's order: what Home's note about them counts. The phone's page
 * (`ui/tips/Tips.kt`) holds each one's words and picture; a test there holds this list to its own.
 */
object TipIds {
    val all: List<String> = listOf(
        "home-menu", "home-swipe", "home-fold", "home-server", "home-logo", "home-notice", "history-resume",
        "chat-band", "chat-message", "chat-rewind", "chat-code", "chat-waiting",
        "box-later", "box-voice", "box-server-files", "sheet-btw", "new-later", "files-zoom", "term-zoom", "term-scroll",
        "any-banner", "any-pull", "settings-build",
    )
}

/** The ids of [all] not in [seen], in [all]'s order. */
fun tipsUnseen(all: Collection<String>, seen: Set<String>): List<String> = all.filter { it !in seen }

/** What Home's note says, for its dismissal: the unseen tips, so it comes back only when another one is added. */
fun tipsNoteState(unseen: List<String>): String = unseen.sorted().joinToString(",")

/**
 * Which tips this install has seen, for Home's note: seen is the page opened, or the note swiped away and its Undo run out. Kept as
 * a set of ids, not one flag, so an update that adds a tip brings the note back for that one. Reading it from a composition
 * composes again when [see] changes it.
 */
interface TipsLedger {
    /** The tips not seen yet, in the page's order. */
    fun unseen(): List<String>

    /** Remembers [ids] as seen, with any seen before. */
    fun see(ids: Collection<String>)
}

/**
 * A [TipsLedger] kept as one string in [prefs] (the ids, a line each), over [all] the tips there are. It reads [prefs] each time, so
 * whatever else writes them is seen; [see] is what a composition that reads [unseen] follows.
 */
class PrefsTipsLedger(private val prefs: Prefs, private val all: List<String> = TipIds.all) : TipsLedger {
    private var changes by mutableIntStateOf(0)

    private fun seen(): Set<String> {
        check(changes >= 0)
        return prefs.getString(KEY, null)?.lines()?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
    }

    override fun unseen(): List<String> = tipsUnseen(all, seen())

    override fun see(ids: Collection<String>) {
        val before = seen()
        if (before.containsAll(ids)) return
        prefs.edit().putString(KEY, (before + ids).joinToString("\n")).apply()
        changes++
    }

    private companion object {
        const val KEY = "tips_seen"
    }
}

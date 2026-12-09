package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.components.DetailRow
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** A folder's last name, as a card has room for: "notes" for /home/me/notes. */
fun folderName(location: String): String = location.trimEnd('/').substringAfterLast('/').ifEmpty { location }

/** "Internet only" or "Local network": an isolated session's network, in words. */
@Composable
fun isolatedNetworkWords(i: Isolation): String = stringResource(if (i.isLan) Str.iso_net_lan_short else Str.iso_net_internet_short)

/**
 * The isolated mark's words for a Home card or a list row (owner, 2026-12-08): its network, then each extra folder with
 * ro or rw, in the owner's words (2026-12-08), so a card's line has room: "Internet only · notes ro, tools rw". Not shown in the chat itself.
 */
@Composable
fun isolatedMarkWords(i: Isolation): String {
    val net = isolatedNetworkWords(i)
    val extras = i.extras.map { "${folderName(it.location)} ${stringResource(if (it.isWritable) Str.iso_rw else Str.iso_ro)}" }
    return if (extras.isEmpty()) net else "$net · ${extras.joinToString(", ")}"
}

/** The mark's tag: "isolated". */
@Composable
fun isolatedTag(): String = stringResource(Str.iso_tag)

/**
 * An isolated session's facts as label and value: where it runs, its network, and every folder with read-only or
 * writable. The session sheet draws them as its rows; the desktop's pane puts them among its own facts.
 */
fun isolatedFacts(i: Isolation, w: Strings): List<Pair<String, String>> = buildList {
    add(w.text(Str.iso_runs_in) to w.text(Str.iso_runs_container))
    add(w.text(Str.iso_network) to w.text(if (i.isLan) Str.iso_net_lan_short else Str.iso_net_internet_short))
    for ((n, f) in i.directories.withIndex()) {
        add(w.text(if (n == 0) Str.iso_project_folder else Str.iso_extra_folder) to "${f.location} · ${w.text(if (f.isWritable) Str.iso_writable else Str.iso_read_only)}")
    }
}

/** The session sheet's rows for an isolated session ([isolatedFacts]). */
@Composable
fun IsolatedFacts(i: Isolation) {
    for ((label, value) in isolatedFacts(i, wordsNow())) DetailRow(label, value)
}

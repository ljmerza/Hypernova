package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.NotificationPrefs
import com.prudnikweb.hypernova.data.NotificationPrefsStore
import com.prudnikweb.hypernova.data.NotifyGroup
import com.prudnikweb.hypernova.data.Storage
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * Which notifications this device posts (data/NotificationPrefs.kt): one set of switches for all servers, kept in
 * [storage]. Anything that would leave a paired server silent about approvals asks first, whichever switch does it
 * ([NotificationPrefs.silencesAnswers]).
 *
 * [folded] is the phone's way: the groups fold under one row that says how many are on, and the rows are the parent's
 * own, spaced as it spaces them. Otherwise every group is on show, two beside each other where there's room.
 * [offDetail] words the master switch's off state where the phone's words aren't true, and [unavailable] is said above
 * the switches when the system can't show a notification at all.
 */
@Composable
fun NotificationSwitches(storage: Storage, folded: Boolean = true, offDetail: String? = null, unavailable: String? = null) {
    val prefs by remember { NotificationPrefsStore.state(storage) }
    val change = rememberNotifyChange(storage)

    @Composable
    fun Master() {
        val askMaster = stringResource(Str.nc_ask_master)
        SwitchRow(
            stringResource(Str.shade_prefs),
            prefs.master,
            { on -> change(prefs.copy(master = on), askMaster) },
            detail = if (prefs.master) stringResource(Str.nc_master_desc) else offDetail ?: stringResource(Str.nc_master_off_desc),
        )
    }

    @Composable
    fun Group(g: NotifyGroup) {
        val askAnswers = stringResource(Str.nc_ask_answers)
        SwitchRow(
            stringResource(groupTitle(g)), g !in prefs.off, { on -> change(prefs.withDefault(g, on), askAnswers) },
            detail = stringResource(groupBody(g)),
        )
    }

    if (folded) {
        if (unavailable != null) Banner(BannerKind.Warning, unavailable)
        Master()
        // With the master off there's nothing to choose, and the row is gone.
        if (prefs.master) {
            var open by rememberSaveable { mutableStateOf(false) }
            val total = NotifyGroup.entries.size
            val on = total - prefs.off.size
            // The groups fold under one row; its chevron turns down while they show.
            ListRow(
                stringResource(Str.nc_which),
                value = if (on == total) stringResource(Str.nc_which_all) else stringResource(Str.nc_which_some, on, total),
                onClick = { open = !open }, chevron = false,
                trailing = { Emblem(Mark.Caret, Modifier.rotate(if (open) 90f else 0f), size = 12.dp, color = kitLook().dim) },
            )
            if (open) for (g in NotifyGroup.entries) Group(g)
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (unavailable != null) Banner(BannerKind.Warning, unavailable)
            Master()
            if (prefs.master) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= TWO_BESIDE) 2 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (line in NotifyGroup.entries.chunked(columns)) {
                            EvenRow(columns, line.map { g -> @Composable { Group(g) } })
                        }
                    }
                }
            }
        }
    }
}

/**
 * [cells] side by side in [columns] equal widths, each as tall as the tallest, so their boxes line up. Measured by a
 * copy that's never placed: a row asked for its intrinsic height answers far too tall.
 */
@Composable
private fun EvenRow(columns: Int, cells: List<@Composable () -> Unit>) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val gap = 8.dp.roundToPx()
        val wide = (constraints.maxWidth - gap * (columns - 1)) / columns
        val tall = cells.indices.maxOf { i ->
            subcompose("measure$i") { Box(Modifier.clearAndSetSemantics {}, propagateMinConstraints = true) { cells[i]() } }
                .first().measure(Constraints.fixedWidth(wide)).height
        }
        val placed = cells.indices.map { i -> subcompose(i, cells[i]).first().measure(Constraints.fixed(wide, tall)) }
        layout(constraints.maxWidth, tall) {
            placed.forEachIndexed { i, cell -> cell.placeRelative(i * (wide + gap), 0) }
        }
    }
}

/** From this width two switches have room for their words side by side. */
private val TWO_BESIDE = 520.dp

@Composable
private fun rememberNotifyChange(storage: Storage): (NotificationPrefs, String) -> Unit {
    val confirm = LocalAffirm.current
    val strings = SharedUi.platform.words.strings()
    return remember(confirm, storage, strings) {
        { next, title ->
            if (Kernel.servers.isNotEmpty() && NotificationPrefsStore.get(storage).silencesAnswers(next)) {
                confirm(AreYouSure(title, strings.getString(Str.nc_ask_body), strings.getString(Str.nc_ask_action), risky = true) { Kernel.setNotifications(next) })
            } else {
                Kernel.setNotifications(next)
            }
        }
    }
}

private fun groupTitle(g: NotifyGroup): Str = when (g) {
    NotifyGroup.Answers -> Str.nc_answers
    NotifyGroup.Finished -> Str.nc_finished
    NotifyGroup.Waiting -> Str.nc_waiting
    NotifyGroup.Errors -> Str.nc_errors
    NotifyGroup.Limits -> Str.nc_limits
    NotifyGroup.Later -> Str.nc_later
    NotifyGroup.Updates -> Str.nc_updates
}

private fun groupBody(g: NotifyGroup): Str = when (g) {
    NotifyGroup.Answers -> Str.nc_answers_desc
    NotifyGroup.Finished -> Str.nc_finished_desc
    NotifyGroup.Waiting -> Str.nc_waiting_desc
    NotifyGroup.Errors -> Str.nc_errors_desc
    NotifyGroup.Limits -> Str.nc_limits_desc
    NotifyGroup.Later -> Str.nc_later_desc
    NotifyGroup.Updates -> Str.nc_updates_desc
}

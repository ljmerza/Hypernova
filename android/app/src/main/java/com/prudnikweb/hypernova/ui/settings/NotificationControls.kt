package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.NotificationPrefs
import com.prudnikweb.hypernova.data.NotificationPrefsStore
import com.prudnikweb.hypernova.data.NotifyGroup
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.LocalConfirm
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.components.kitLook

/**
 * Which notifications this phone posts (docs/DECISIONS.md, "Which notifications" and "Notifications
 * for all servers only"; data/NotificationPrefs.kt): one set of switches for all servers, in
 * Settings' Notifications section. Anything that would leave a paired server silent about approvals
 * asks first, whichever switch does it ([NotificationPrefs.silencesAnswers]).
 */
@Composable
private fun rememberNotifyChange(): (NotificationPrefs, String) -> Unit {
    val context = LocalContext.current
    val confirm = LocalConfirm.current
    val res = context.resources
    return remember(confirm) {
        { next, title ->
            if (Kernel.servers.isNotEmpty() && NotificationPrefsStore.get(context.storage).silencesAnswers(next)) {
                confirm(AreYouSure(title, res.getString(R.string.nc_ask_body), res.getString(R.string.nc_ask_action), risky = true) { Kernel.setNotifications(next) })
            } else {
                Kernel.setNotifications(next)
            }
        }
    }
}

private fun groupTitle(g: NotifyGroup): Int = when (g) {
    NotifyGroup.Answers -> R.string.nc_answers
    NotifyGroup.Finished -> R.string.nc_finished
    NotifyGroup.Waiting -> R.string.nc_waiting
    NotifyGroup.Errors -> R.string.nc_errors
    NotifyGroup.Limits -> R.string.nc_limits
    NotifyGroup.Later -> R.string.nc_later
    NotifyGroup.Updates -> R.string.nc_updates
}

private fun groupBody(g: NotifyGroup): Int = when (g) {
    NotifyGroup.Answers -> R.string.nc_answers_desc
    NotifyGroup.Finished -> R.string.nc_finished_desc
    NotifyGroup.Waiting -> R.string.nc_waiting_desc
    NotifyGroup.Errors -> R.string.nc_errors_desc
    NotifyGroup.Limits -> R.string.nc_limits_desc
    NotifyGroup.Later -> R.string.nc_later_desc
    NotifyGroup.Updates -> R.string.nc_updates_desc
}

/** A switch per group, [off] the ones turned off. */
@Composable
private fun GroupSwitches(off: Set<NotifyGroup>, onChange: (NotifyGroup, Boolean) -> Unit) {
    for (g in NotifyGroup.entries) {
        SwitchRow(stringResource(groupTitle(g)), g !in off, { on -> onChange(g, on) }, detail = stringResource(groupBody(g)))
    }
}

/**
 * The defaults, at the top of the Notifications card: the master switch, then the groups folded
 * under one row that says how many are on, so the tab stays scannable. With the master off there's
 * nothing to choose, and the row is gone.
 */
@Composable
internal fun NotificationDefaults() {
    val context = LocalContext.current
    val res = context.resources
    val prefs by remember { NotificationPrefsStore.state(context.storage) }
    val change = rememberNotifyChange()
    var open by rememberSaveable { mutableStateOf(false) }
    SwitchRow(
        stringResource(R.string.notifications),
        prefs.master,
        { on -> change(prefs.copy(master = on), res.getString(R.string.nc_ask_master)) },
        detail = stringResource(if (prefs.master) R.string.nc_master_desc else R.string.nc_master_off_desc),
    )
    if (prefs.master) {
        val total = NotifyGroup.entries.size
        val on = total - prefs.off.size
        // The groups fold under one row; its chevron turns down while they show.
        ListRow(
            stringResource(R.string.nc_which),
            value = if (on == total) stringResource(R.string.nc_which_all) else stringResource(R.string.nc_which_some, on, total),
            onClick = { open = !open }, chevron = false,
            trailing = { Icon(Glyph.Chevron, Modifier.rotate(if (open) 90f else 0f), size = 12.dp, color = kitLook().dim) },
        )
        if (open) {
            GroupSwitches(prefs.off) { g, want ->
                change(prefs.withDefault(g, want), res.getString(R.string.nc_ask_answers))
            }
        }
    }
}

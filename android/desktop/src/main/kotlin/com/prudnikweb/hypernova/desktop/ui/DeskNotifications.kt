package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.settings.NotificationSwitches

/** This computer's notification switches, for Settings' page: the phone's own, every group on show. */
@Composable
fun DeskNotifications() {
    NotificationSwitches(
        Kernel.platform.storage,
        folded = false,
        offDetail = Ui.desk_nc_master_off.text(),
        unavailable = Ui.desk_alerts_no_tray.text().takeIf { !Kernel.alerts.mayAlert() },
    )
}

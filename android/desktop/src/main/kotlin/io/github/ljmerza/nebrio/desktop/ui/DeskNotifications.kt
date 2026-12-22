package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.runtime.Composable
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.settings.NotificationSwitches

/** This computer's notification switches, for Settings' page: the phone's own, every group on show. [saysNoTray]: whether they say it when nothing can show here; Settings' page has said it above. */
@Composable
fun DeskNotifications(saysNoTray: Boolean = true) {
    NotificationSwitches(
        Kernel.platform.storage,
        folded = false,
        offDetail = Ui.desk_nc_master_off.text(),
        unavailable = Ui.desk_alerts_no_tray.text().takeIf { saysNoTray && !Kernel.alerts.mayAlert() },
    )
}

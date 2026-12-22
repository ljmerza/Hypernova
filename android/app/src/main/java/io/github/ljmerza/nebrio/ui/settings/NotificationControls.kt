package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import io.github.ljmerza.nebrio.data.storage

/** The phone's notification switches, at the top of the Notifications card: the shared part (sharedui), folded. */
@Composable
internal fun NotificationDefaults() {
    NotificationSwitches(LocalContext.current.storage)
}

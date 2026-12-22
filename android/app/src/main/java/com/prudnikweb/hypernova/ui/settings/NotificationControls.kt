package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.data.storage

/** The phone's notification switches, at the top of the Notifications card: the shared part (sharedui), folded. */
@Composable
internal fun NotificationDefaults() {
    NotificationSwitches(LocalContext.current.storage)
}

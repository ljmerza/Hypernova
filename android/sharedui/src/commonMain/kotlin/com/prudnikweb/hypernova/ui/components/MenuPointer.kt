package com.prudnikweb.hypernova.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where the last menu opened from a pointer or a key should stand, on a system whose menus are boxes ([com.prudnikweb.hypernova.ui.platform.UiInput.menusAtPointer]); null on the phone and once taken. */
object MenuPointer {
    private var held by mutableStateOf<MenuAnchor?>(null)

    /** Set by the system's menu gesture just before it opens a menu. */
    fun set(anchor: MenuAnchor?) {
        held = anchor
    }

    /** What was set, as Compose state; reading it doesn't clear it. */
    val anchor: MenuAnchor? get() = held
}

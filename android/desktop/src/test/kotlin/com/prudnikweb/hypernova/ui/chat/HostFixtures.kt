package com.prudnikweb.hypernova.ui.chat

import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.desktop.DesktopRig
import com.prudnikweb.hypernova.desktop.DesktopStrings

/*
 * The host's side of the sealed chat cards' and approval card's test fixtures (nebrio-clean transcript-cards and
 * transcript-asks, CHANGE-1): written here by hand, the same two functions for both.
 */

/** The desktop's core and shared drawing, as every desktop test has them (DesktopRig). */
fun testSetUp() {
    DesktopRig.shell
}

fun testWords(): Strings {
    testSetUp()
    return DesktopStrings
}

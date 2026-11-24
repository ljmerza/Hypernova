package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Problem
import com.prudnikweb.hypernova.ui.link.VersionGap
import com.prudnikweb.hypernova.ui.link.VersionGapNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A server and this app that speak different protocols (door-spec.md 2.2, 2.3): which to update, in the server's state. */
@OptIn(ExperimentalTestApi::class)
class VersionGapTest {
    @Test fun onlyTheTwoVersionProblemsNameAGap() {
        assertEquals(VersionGap.ServerBehind, VersionGap.of(Problem.ServerOutdated))
        assertEquals(VersionGap.AppBehind, VersionGap.of(Problem.AppOutdated))
        assertNull(VersionGap.of(Problem.Unreachable))
        assertNull(VersionGap.of(Problem.Unauthorized))
        assertNull(VersionGap.of(null))
    }

    @Test fun anOldServerSaysUpdateThisServerWithItsNameAndTheSteps() = runDesktopComposeUiTest(900, 700) {
        DesktopRig.shell
        setContent { VersionGapNote(VersionGap.ServerBehind, "z2") }
        onNodeWithText("Update this server", substring = true).assertExists()
        onNodeWithText("z2 runs an older Hypernova than this app. Update it, then come back: it reconnects by itself.", substring = true).assertExists()
        onNodeWithText("(hypernova auto-update on)", substring = true).assertExists()
        onNodeWithText("the way it was installed", substring = true).assertExists()
        onNodeWithText("Get the update").assertDoesNotExist()
    }

    @Test fun aNewerServerOnTheDesktopSaysUpdateTheAppWithGetClient() = runDesktopComposeUiTest(900, 700) {
        DesktopRig.shell
        setContent { VersionGapNote(VersionGap.AppBehind, "z2", appStep = Ui.desk_gap_app_step.text()) }
        onNodeWithText("Update the app", substring = true).assertExists()
        onNodeWithText("z2 speaks a newer protocol than this app. Update the app to use it.", substring = true).assertExists()
        onNodeWithText("Update this app with get-client.sh.", substring = true).assertExists()
        onNodeWithText("Get the update").assertDoesNotExist()
    }

    @Test fun aNewerServersOfferIsOneTapWhereTheAppTakesIt() = runDesktopComposeUiTest(900, 700) {
        DesktopRig.shell
        var taken = 0
        setContent { VersionGapNote(VersionGap.AppBehind, "z2", onUpdate = { taken++ }) }
        onNodeWithText("Get the update").performClick()
        waitForIdle()
        assertEquals(1, taken)
    }
}

package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Issue
import io.github.ljmerza.nebrio.ui.link.VersionGap
import io.github.ljmerza.nebrio.ui.link.VersionGapNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A server and this app that speak different protocols (door-spec.md 2.2, 2.3): which to update, in the server's state. */
@OptIn(ExperimentalTestApi::class)
class VersionGapTest {
    @Test fun onlyTheTwoVersionProblemsNameAGap() {
        assertEquals(VersionGap.ServerBehind, VersionGap.of(Issue.ServerOutdated))
        assertEquals(VersionGap.AppBehind, VersionGap.of(Issue.AppOutdated))
        assertNull(VersionGap.of(Issue.NoRoute))
        assertNull(VersionGap.of(Issue.Unenrolled))
        assertNull(VersionGap.of(null))
    }

    @Test fun anOldServerSaysUpdateThisServerWithItsNameAndTheSteps() = runDesktopComposeUiTest(900, 700) {
        DesktopRig.shell
        setContent { VersionGapNote(VersionGap.ServerBehind, "vega") }
        onNodeWithText("Update this server", substring = true).assertExists()
        onNodeWithText("vega runs an older Nebrio than this app. Update it, then come back: it reconnects by itself.", substring = true).assertExists()
        onNodeWithText("(nebrio auto-update on)", substring = true).assertExists()
        onNodeWithText("the way it was installed", substring = true).assertExists()
        onNodeWithText("Get the update").assertDoesNotExist()
    }

    @Test fun aNewerServerOnTheDesktopSaysUpdateTheAppWithGetClient() = runDesktopComposeUiTest(900, 700) {
        DesktopRig.shell
        setContent { VersionGapNote(VersionGap.AppBehind, "vega", appStep = Ui.desk_gap_app_step.text()) }
        onNodeWithText("Update the app", substring = true).assertExists()
        onNodeWithText("vega speaks a newer protocol than this app. Update the app to use it.", substring = true).assertExists()
        onNodeWithText("Update this app with get-client.sh.", substring = true).assertExists()
        onNodeWithText("Get the update").assertDoesNotExist()
    }

    @Test fun aNewerServersOfferIsOneTapWhereTheAppTakesIt() = runDesktopComposeUiTest(900, 700) {
        DesktopRig.shell
        var taken = 0
        setContent { VersionGapNote(VersionGap.AppBehind, "vega", onUpdate = { taken++ }) }
        onNodeWithText("Get the update").performClick()
        waitForIdle()
        assertEquals(1, taken)
    }
}

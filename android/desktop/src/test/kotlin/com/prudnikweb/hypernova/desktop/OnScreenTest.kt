package com.prudnikweb.hypernova.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.window.WindowState
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.rememberOnScreen
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The shared "on screen" signal on the desktop: it follows the window's state, and answers true where no window's state is given (a test). */
@OptIn(ExperimentalTestApi::class)
class OnScreenTest {
    @Before fun install() {
        SharedUi.install(DesktopUiPlatform)
    }

    private fun ComposeUiTest.probe(window: WindowState?) = setContent {
        CompositionLocalProvider(LocalWindowState provides window) {
            Box(Modifier) {
                val on by rememberOnScreen()
                BasicText(if (on) "On screen" else "Not on screen")
            }
        }
    }

    @Test fun followsAMinimiseAndARestoreOfTheWindow() = runDesktopComposeUiTest(1200, 800) {
        val window = WindowState()
        probe(window)
        onNodeWithText("On screen").assertIsDisplayed()

        runOnIdle { window.isMinimized = true }
        onNodeWithText("Not on screen").assertIsDisplayed()

        runOnIdle { window.isMinimized = false }
        onNodeWithText("On screen").assertIsDisplayed()
    }

    @Test fun aWindowThatStartsMinimisedIsNotOnScreen() = runDesktopComposeUiTest(1200, 800) {
        probe(WindowState(isMinimized = true))
        onNodeWithText("Not on screen").assertIsDisplayed()
    }

    @Test fun isTrueWhereATestGivesNoWindow() = runDesktopComposeUiTest(1200, 800) {
        probe(null)
        onNodeWithText("On screen").assertIsDisplayed()
    }

    @Test fun drawnInAWideAnOrdinaryAndANarrowWindow() {
        for ((name, size) in listOf("wide" to (1600 to 900), "ordinary" to (1200 to 800), "narrow" to (600 to 700))) {
            runDesktopComposeUiTest(size.first, size.second) {
                probe(WindowState())
                onNodeWithText("On screen").assertIsDisplayed()
                assertTrue(render("onscreen-$name").length() > 0)
            }
        }
    }
}

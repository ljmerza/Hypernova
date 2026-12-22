package io.github.ljmerza.nebrio.desktop

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.ui.components.LocalInMenuBox
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.ui.components.MenuBox
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import org.junit.Before
import org.junit.Test

/** What's drawn in a menu box knows it is, so it can lay itself out as the box's (its head's margins, rows), and nothing outside one thinks it is. */
@OptIn(ExperimentalTestApi::class)
class InMenuBoxTest {
    @Before fun install() {
        SharedUi.install(DesktopUiPlatform)
    }

    @Test fun insideABoxItIsTrue() = runDesktopComposeUiTest(800, 600) {
        setContent {
            MenuBox(MenuAnchor.Point(Offset(40f, 40f)), onDismiss = {}) {
                BasicText(if (LocalInMenuBox.current) "in a box" else "not in a box")
            }
        }
        onNodeWithText("in a box").assertIsDisplayed()
    }

    @Test fun outsideOneItIsFalse() = runDesktopComposeUiTest(800, 600) {
        setContent { BasicText(if (LocalInMenuBox.current) "in a box" else "not in a box") }
        onNodeWithText("not in a box").assertIsDisplayed()
    }
}

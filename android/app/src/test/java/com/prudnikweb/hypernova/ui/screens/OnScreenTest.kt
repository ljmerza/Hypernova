package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prudnikweb.hypernova.ui.AndroidUiPlatform
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.rememberOnScreen
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The shared "on screen" signal on the phone: true while the activity's lifecycle is at least STARTED, as WorkerScreen's wait always was. */
@RunWith(RobolectricTestRunner::class)
class OnScreenTest {
    @get:Rule val rule = createComposeRule()

    private class Owner(start: Lifecycle.State) : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).also { it.currentState = start }
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) { registry.currentState = state }
    }

    @Before fun install() {
        SharedUi.install(AndroidUiPlatform)
    }

    private fun probe(owner: Owner) = rule.setContent {
        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            val on by rememberOnScreen()
            BasicText(if (on) "On screen" else "Not on screen")
        }
    }

    @Test fun followsTheLifecycleOfTheActivity() {
        val owner = Owner(Lifecycle.State.RESUMED)
        probe(owner)
        rule.onNodeWithText("On screen").assertIsDisplayed()

        rule.runOnIdle { owner.moveTo(Lifecycle.State.STARTED) }
        rule.onNodeWithText("On screen").assertIsDisplayed()

        rule.runOnIdle { owner.moveTo(Lifecycle.State.CREATED) }
        rule.onNodeWithText("Not on screen").assertIsDisplayed()

        rule.runOnIdle { owner.moveTo(Lifecycle.State.RESUMED) }
        rule.onNodeWithText("On screen").assertIsDisplayed()
    }

    @Test fun anActivityNotYetStartedIsNotOnScreen() {
        probe(Owner(Lifecycle.State.CREATED))
        rule.onNodeWithText("Not on screen").assertIsDisplayed()
    }
}

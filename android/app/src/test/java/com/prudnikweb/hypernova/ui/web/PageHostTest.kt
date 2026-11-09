package com.prudnikweb.hypernova.ui.web

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.prudnikweb.hypernova.data.web.PageState
import com.prudnikweb.hypernova.data.web.PageTrouble
import com.prudnikweb.hypernova.data.web.WebWords
import com.prudnikweb.hypernova.ui.screens.AppSpy
import com.prudnikweb.hypernova.ui.screens.Harness
import com.prudnikweb.hypernova.ui.screens.snap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The phone's frame round a web page: its look, and the bar's actions reaching the binding. The page itself is Robolectric's shadow. */
@RunWith(RobolectricTestRunner::class)
class PageHostTest {
    @get:Rule val rule = createComposeRule()

    @Test fun thePhonesBarOpensAPageAndSaysWhatItIs() {
        rule.setContent { Harness(AppSpy()) { WebPageHost("https://example.com/qa?k=1", "Checklist", onBack = {}) } }
        rule.onNodeWithText("Checklist").assertIsDisplayed()
        rule.onNodeWithText("example.com").assertIsDisplayed()
        rule.onNodeWithContentDescription(WebWords.refresh).performClick()
        rule.onNodeWithContentDescription(WebWords.openOutside).assertIsDisplayed()
    }

    @Test fun aPreviewNeverShowsTheServersAddress() {
        rule.setContent { Harness(AppSpy()) { WebPageHost("https://192.168.1.20:47323/p/tok/", "localhost:5173", onBack = {}, preview = true, port = 5173) } }
        rule.onNodeWithText("localhost:5173").assertIsDisplayed()
        rule.onNodeWithText("192.168.1.20:47323").assertDoesNotExist()
    }

    @Config(qualifiers = "w400dp-h300dp")
    @Test fun thePhonesLookOfAFailedPreview() {
        val state = PageState("https://example.com/").apply { failed(PageTrouble.DevServerStopped(5173)) }
        var tried = 0
        rule.setContent {
            Harness(AppSpy()) { Box(Modifier.fillMaxSize()) { PageFrame(state, phoneWebLook(), onTryAgain = { tried++ }, page = { Box(it) }) } }
        }
        rule.onNodeWithText(WebWords.devServerStopped(5173)).assertIsDisplayed()
        rule.snap("web_page_failed")
        rule.onNodeWithText(WebWords.tryAgain).performClick()
        assertEquals(1, tried)
    }
}

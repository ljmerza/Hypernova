package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R

import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.voice.SpeechChoice
import com.prudnikweb.hypernova.data.voice.SpeechSettings
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.settings.VoiceRecognitionSection
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Settings → Voice: the owner's server as a recognizer, what it says of itself, and the test's parts. */
@RunWith(RobolectricTestRunner::class)
class VoiceSettingsTest {
    @get:Rule val rule = createComposeRule()
    private val settings get() = SpeechSettings.of(context.storage)

    private class Hub(val answer: Result<JSONObject>, val base: DemoStation = DemoStation()) : Station by base {
        val asked = mutableListOf<String>()
        override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
            asked += "$method $path"
            return answer
        }
    }
    private fun ready(is_: Boolean) = Hub(Result.success(JSONObject().put("at", "127.0.0.1:10300").put("isReady", is_)))

    @Before fun fresh() { resetPrefs(); start() }
    @After fun start() { settings.chooseServer(false); settings.choose(SpeechChoice.Standard) }

    private fun up(hub: Hub) {
        rule.setContent {
            Harness(AppSpy()) {
                KitScreen { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { VoiceRecognitionSection(hub) } }
            }
        }
        rule.waitForIdle()
    }

    private fun choose(key: Int) {
        rule.onNodeWithText(str(key)).performClick()
        rule.waitForIdle()
    }
    private fun line(key: Int, vararg more: Any) = context.getString(key, *more)

    @Config(qualifiers = "+h1100dp")
    @Test fun theServerIsChosenAndSaysItCanListen() {
        val hub = ready(true)
        up(hub)
        assertEquals(emptyList(), hub.asked)
        choose(R.string.voice_engine_server)
        assertTrue(settings.viaServer)
        assertEquals(listOf("GET /api/speech"), hub.asked)
        rule.onNodeWithText(line(R.string.voice_server_ready, hub.computer.name)).assertExists()
        rule.snap("settings_voice_server")
    }

    @Test fun thePhonesOwnTwoTurnTheServerOff() {
        up(ready(true))
        choose(R.string.voice_engine_server)
        choose(R.string.voice_engine_on_device)
        assertFalse(settings.viaServer)
        assertEquals(SpeechChoice.LocalOnly, settings.choice)
        choose(R.string.voice_engine_server)
        assertEquals(SpeechChoice.LocalOnly, settings.choice, "it stays what listens when the server can't")
        choose(R.string.voice_engine_phone)
        assertFalse(settings.viaServer)
        assertEquals(SpeechChoice.Standard, settings.choice)
    }

    @Test fun aServerWithoutARecognizerSaysWhereItLooked() {
        val hub = ready(false)
        up(hub)
        choose(R.string.voice_engine_server)
        rule.onNodeWithText(line(R.string.voice_server_none, hub.computer.name, "127.0.0.1:10300")).assertExists()
    }

    @Test fun anOlderServerIsSaidToNeedAnUpdate() {
        val hub = Hub(Result.failure(IllegalStateException("404")))
        up(hub)
        choose(R.string.voice_engine_server)
        rule.onNodeWithText(line(R.string.voice_server_failed, hub.computer.name)).assertExists()
    }
}

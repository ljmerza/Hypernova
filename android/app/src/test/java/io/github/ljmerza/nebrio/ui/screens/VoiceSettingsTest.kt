package io.github.ljmerza.nebrio.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R

import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.storage
import io.github.ljmerza.nebrio.data.voice.SpeechChoice
import io.github.ljmerza.nebrio.data.voice.SpeechSettings
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.settings.VoiceRecognitionSection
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

    private class Hub(var answer: Result<JSONObject>, val base: DemoStation = DemoStation(), val named: String? = null) : Station by base {
        override val computer get() = base.computer.let { c -> named?.let { c.copy(name = it) } ?: c }
        val asked = mutableListOf<String>()
        var onPut: (JSONObject) -> Unit = {}
        override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
            asked += "$method $path" + (body?.let { " $it" } ?: "")
            if (method == "PUT") onPut(body!!)
            return answer
        }
    }
    private fun ready(is_: Boolean) = Hub(Result.success(JSONObject().put("at", "127.0.0.1:10300").put("isReady", is_)))

    @Before fun fresh() { resetPrefs(); start() }
    @After fun start() { settings.chooseServer(false); settings.choose(SpeechChoice.Standard) }

    private fun up(hub: Hub, vararg others: Hub) {
        rule.setContent {
            Harness(AppSpy()) {
                KitScreen { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { VoiceRecognitionSection(hub, listOf(hub, *others)) } }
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

    @Config(qualifiers = "+h1100dp")
    @Test fun eachServerSaysWhetherItListensToItsOwnSessions() {
        fun server(name: String, is_: Boolean) = Hub(Result.success(JSONObject().put("at", "127.0.0.1:10300").put("isReady", is_)), named = name)
        up(server("studio", true), server("attic", false))
        choose(R.string.voice_engine_server)
        rule.onNodeWithText(line(R.string.voice_server_ready, "studio")).assertExists()
        rule.onNodeWithText(line(R.string.voice_server_none, "attic", "127.0.0.1:10300")).assertExists()
        rule.snap("settings_voice_servers")
    }

    private fun own(condition: String, got: Long = 0, isReady: Boolean = false, cannot: String? = null, trouble: String? = null) = Result.success(
        JSONObject().put("at", "127.0.0.1:10300").put("isReady", isReady)
            .put("model", JSONObject().put("condition", condition).put("got", got).put("bytes", 494_413_415L).put("cannot", cannot ?: JSONObject.NULL).put("trouble", trouble ?: JSONObject.NULL)),
    )

    @Config(qualifiers = "+h1300dp")
    @Test fun aServerFetchesItsOwnRecognizerSaysHowFarItIsAndGivesItUpAgain() {
        val hub = Hub(own("absent"), named = "attic")
        up(hub)
        choose(R.string.voice_engine_server)
        rule.onNodeWithText(line(R.string.voice_model_absent, "attic", 494)).assertExists()
        rule.snap("settings_voice_download")
        hub.onPut = { hub.answer = own("fetching", 123_603_353) }
        rule.onNodeWithText(str(R.string.voice_model_fetch)).performClick()
        rule.waitForIdle()
        assertEquals("""PUT /api/speech/model {"isWanted":true}""", hub.asked.last())
        rule.onNodeWithText(line(R.string.voice_model_fetching, "attic", 24)).assertExists()
        // Looked at again by itself, until it's there.
        hub.answer = own("fetching", 494_413_415)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.onNodeWithText(line(R.string.voice_model_placing, "attic")).assertExists()
        hub.answer = own("ready", 494_413_415, isReady = true)
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.onNodeWithText(line(R.string.voice_server_ready, "attic")).assertExists()
        hub.onPut = { hub.answer = own("absent") }
        rule.onNodeWithText(str(R.string.voice_model_remove)).performClick()
        rule.waitForIdle()
        assertEquals("""PUT /api/speech/model {"isWanted":false}""", hub.asked.last())
        rule.onNodeWithText(str(R.string.voice_model_fetch)).assertExists()
    }

    @Test fun aServerThatCantOrCouldntSaysWhyAndOnlyTheSecondCanBeTriedAgain() {
        up(Hub(own("absent", cannot = "Too little memory."), named = "attic"), Hub(own("absent", trouble = "it was cut off"), named = "studio"), Hub(own("absent", isReady = true), named = "den"))
        choose(R.string.voice_engine_server)
        rule.onNodeWithText(line(R.string.voice_model_cannot, "attic", "Too little memory.")).assertExists()
        rule.onNodeWithText(line(R.string.voice_model_trouble, "studio", "it was cut off")).assertExists()
        rule.onNodeWithText(line(R.string.voice_server_ready, "den")).assertExists()
        rule.onNodeWithText(str(R.string.voice_model_again)).assertExists()
        // One that has a recognizer already isn't offered another.
        rule.onNodeWithText(str(R.string.voice_model_fetch)).assertDoesNotExist()
    }
}

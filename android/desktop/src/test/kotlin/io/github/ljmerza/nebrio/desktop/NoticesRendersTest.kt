package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.BackendStatus
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Pictures of the notices above Home's list in desktop/build/renders as `notices-*`: a wide window, an ordinary one and a
 * narrow one. The data is invented. [NoticesTest] says what they do.
 */
@OptIn(ExperimentalTestApi::class)
class NoticesRendersTest {
    private lateinit var d: FakeDaemon
    private val shell get() = DesktopRig.shell

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("atlas", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private val sessions = listOf(
        session("s1", state = "busy", title = "Stream invoice exports") { put("workspaceName", "invoices").put("latestWords", "Writing the export files") },
        session("s2", state = "resting", title = "Landing page copy") { put("workspaceName", "site").put("latestWords", "Pushed to main.") },
    )

    private fun atEverySize(name: String, make: ComposeUiTest.() -> Unit) {
        for ((w, h, label) in listOf(Triple(1600, 900, "wide"), Triple(1200, 800, "ordinary"), Triple(600, 700, "narrow"))) {
            DesktopRig.reset()
            runDesktopComposeUiTest(w, h) {
                make()
                val file = render("notices-$name-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }

    @Test fun theOfflineCardAndTheAccountCard() = atEverySize("offline-account") {
        d.down = false
        d.snapshot = snapshot("atlas", sessions = sessions) {
            put("identity", JSONObject().put("condition", "signed_out").put("cause", "lapsed"))
        }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        d.down = true
        d.closeSocket()
        until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
        waitForIdle()
    }

    @Test fun theCardsInTheList() = atEverySize("list") {
        val held = session("s3", state = "resting", title = "Summarise the logs") {
            put("backendRef", "gone").put("heldUp", JSONObject().put("cause", "backend").put("content", ""))
        }
        d.snapshot = snapshot("atlas", sessions = sessions + held) {
            put("identity", JSONObject().put("condition", "signed_out").put("cause", "lapsed"))
            put(
                "backends",
                JSONArray().put(
                    JSONObject().put("ref", "or").put("handle", "OpenRouter").put("category", "openrouter").put("secretStored", true)
                        .put("standing", JSONObject().put("condition", BackendStatus.CREDIT_OUT).put("content", "").put("spendCap", false)),
                ),
            )
        }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 3 }
        waitForIdle()
    }

    @Test fun theBlankCard() = atEverySize("blank") {
        d.snapshot = snapshot("atlas")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
    }
}

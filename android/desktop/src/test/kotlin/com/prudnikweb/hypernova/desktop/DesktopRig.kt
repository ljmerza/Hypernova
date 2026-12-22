package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.positionInRoot
import java.awt.image.BufferedImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performClick
import androidx.compose.ui.graphics.toAwtImage
import com.prudnikweb.hypernova.data.AgentFoldState
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.PrefsTipsLedger
import com.prudnikweb.hypernova.data.TipIds
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * The real [DesktopPlatform], in a temp folder, under the real [Kernel], for one test class ([Kernel] is one per
 * process; build.gradle.kts forks a process per class). Files, keys, the TLS and the socket are all real.
 * What's on the other side is a [FakeDaemon] on loopback, or the demo server in [DemoServerTest].
 */
class StandTray(override var available: Boolean = true) : AlertSurface {
    val shown = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    override var clicked: () -> Unit = {}
    override fun show(title: String, text: String) {
        shown += title to text
    }
}

object DesktopRig {
    /**
     * The time a test body may take, for a class whose tests each draw a big window and pair for real. [runDesktopComposeUiTest] gives
     * a body one minute (kotlinx's `runTest` default, read once per process from this property: a class has a process of its own).
     * One of these is 2 to 5 seconds on a quick machine and about 45 when its one CPU is shared with ten busy programs, as a loaded
     * runner's is, and past the minute it fails with "the test body did not run to completion" though nothing is wrong. All of it is
     * work (the handshake, the first composition, a frame of the whole window), not a wait on something that may not come.
     * Call it before the first test body runs, from `@Before`.
     */
    fun allowSlowCpu() {
        System.setProperty("kotlinx.coroutines.test.default_timeout", "3m")
    }

    val home = Files.createTempDirectory("hypernova-desktop-test")
    /** A test has no tray: what would have shown is kept here. */
    val alerts = StandTray()
    /** A file, unless a test class says otherwise before its first use of [platform]. */
    var keychain: KeychainChoice = KeychainChoice.OFF
    val platform: DesktopPlatform by lazy { DesktopPlatform(home, surface = alerts, keychain = keychain) }
    val shell: Shell by lazy { startCore(platform) }

    fun main(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    /** Back to nothing paired. */
    fun reset() {
        main {
            for (s in Kernel.servers.map { it.id }) {
                // No row stays open from a test to the next: the fold is kept on the computer (data/AgentFold.kt).
                AgentFoldState.of(platform.storage, s).let { fold -> fold.open.forEach { fold.set(it, false) } }
                Kernel.forget(s)
            }
            shell.cancelAdding()
            shell.dismissToast()
            shell.page = Page.Sessions
            shell.newSession = false
            shell.isolatedPage = false
            shell.settingsPage = null
            // Home's note about the tips is up on a new install: every test starts with it seen, and the ones about it un-see them ([unseeTips]).
            PrefsTipsLedger(platform.storage.prefs(TIPS_PREFS)).see(TipIds.all)
        }
    }

    /** This computer's tips back to unseen, so Home's note about them is up. */
    fun unseeTips() {
        main { platform.storage.prefs(TIPS_PREFS).edit().clear().apply() }
    }

    private const val TIPS_PREFS = "hypernova.tips"

    /** A row's fold opened, as a click on its mark does: the isolated sessions under a session are shut until it is. */
    fun openFold(session: String) {
        main { AgentFoldState.of(platform.storage, Kernel.activeId.orEmpty()).set(session, true) }
    }

    /** The link `hypernova pair` prints for this daemon's listener. */
    fun linkOf(d: FakeDaemon, code: String = "c0de-1234", fp: String? = d.fingerprint, base: String = "https://127.0.0.1:${d.lanPort}"): String =
        "hypernova://pair?v=1&u=$base&c=$code&n=${d.name}" + if (fp != null) "&fp=$fp&lan=127.0.0.1&lp=${d.lanPort}" else ""

    /** The daemon's answer to a good code. */
    fun FakeDaemon.takesCode() = ok(
        "POST", "/api/link-phone",
        JSONObject().put("secret", "device-token-$name").put("phoneRef", "dev-$name").put("computer", JSONObject().put("ref", "m-$name").put("handle", name)),
    )

    /** Paired for real through the shell, and linked over the listener with this computer's certificate. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.pairedWith(d: FakeDaemon) {
        d.takesCode()
        main {
            shell.adding = Kernel.running != null
            shell.link = linkOf(d)
            shell.submit()
        }
        // The handshake on a cold process: 1.3 seconds here, 10 when the CPU is shared with ten busy programs. The 20 seconds of the others is too near.
        until("linked over mutual TLS", timeoutMs = 60_000) {
            Kernel.running?.reach?.condition == ReachState.Open && d.issued.isNotEmpty() &&
                d.calls("GET", "/api/live").any { it.overLan && it.clientCert?.encoded?.contentEquals(d.issued.last().encoded) == true }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.until(what: String, timeoutMs: Long = 20_000, cond: () -> Boolean) = waitUntil(what, timeoutMs) { cond() }

    /** The list's row with this name. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.row(name: String): SemanticsNodeInteraction = onNode(hasText(name) and hasAnyAncestor(hasTestTag(LIST_TAG)))

    /** This text in the pane beside the list. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.inPane(text: String, substring: Boolean = false): SemanticsNodeInteraction =
        onNode(hasText(text, substring = substring) and hasAnyAncestor(hasTestTag(PANE_TAG)))

    /** The mouse on a row, as a person chooses a session. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.choose(name: String) {
        row(name).performClick()
        waitForIdle()
    }

    /** The window's top layer: what's over the window (a menu box, a pop-up) where there is something, else the window. Keys and clicks go there. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.top(): SemanticsNodeInteraction = onAllNodes(isRoot()).onLast()

    /** The window's picture so far, with what's over it, in build/renders for someone to look at. */
    @OptIn(ExperimentalTestApi::class)
    fun ComposeUiTest.render(name: String): File {
        waitForIdle()
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        val out = File(dir, "$name.png")
        val roots = onAllNodes(isRoot())
        val picture = roots.onFirst().captureToImage().toAwtImage().let { under ->
            BufferedImage(under.width, under.height, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().drawImage(under, 0, 0, null) }
        }
        // A box over the window is a root of its own: it goes on top, where it stands.
        if (roots.fetchSemanticsNodes().size > 1) {
            val over = roots.onLast()
            val at = over.fetchSemanticsNode().positionInRoot.takeIf { it.isValid() } ?: Offset.Zero
            picture.createGraphics().drawImage(over.captureToImage().toAwtImage(), at.x.toInt(), at.y.toInt(), null)
        }
        ImageIO.write(picture, "png", out)
        return out
    }
}

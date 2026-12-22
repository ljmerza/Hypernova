package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.OpenLanes
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.PhoneCredentialStore
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.LaneKind
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.main
import io.github.ljmerza.nebrio.desktop.DesktopRig.platform
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The whole thing against a real server program: the demo server (demo/README.md), which runs the daemon's own pairing
 * and certificate code over mutual TLS on loopback, from invented data. It takes a running one, so CI skips it:
 *
 *   NEBRIO_DEMO_ADDRESS=127.0.0.1 NEBRIO_DEMO_PORT=… NEBRIO_DEMO_HOME=… node demo/server.ts atlas
 *   NEBRIO_TEST_DEMO_LINK=<its pair-link file> NEBRIO_TEST_DEMO_PID=<its pid> ./gradlew --no-configuration-cache :desktop:cleanTest :desktop:test --tests '*DemoServerTest*'
 *
 * With a pid it stops that server at the end, to see this app go offline.
 */
@OptIn(ExperimentalTestApi::class)
class DemoServerTest {
    @Test fun pairsListsIsRefusedAndGoesOffline() {
        val linkFile = System.getenv("NEBRIO_TEST_DEMO_LINK")
        assumeTrue("no demo server given", !linkFile.isNullOrBlank())
        val link = File(linkFile!!).readText().trim()
        runDesktopComposeUiTest(960, 1240) {
            setContent { RootScreen(shell, reduced = true) }
            render("20-demo-pair")
            main {
                shell.link = link
                shell.submit()
            }
            until("linked", timeoutMs = 30_000) { Kernel.running?.reach?.condition == ReachState.Open && Kernel.running?.chats?.isNotEmpty() == true }
            until("the certificate", timeoutMs = 30_000) { PhoneCredentialStore(platform.storage, platform.deviceKeys, Kernel.activeId!!).keys() != null }
            val route = OpenLanes.lane(Kernel.enrolment!!.address)
            assertEquals("over the pinned local route", LaneKind.Near, route.category)
            assertNotNull("with the pin", route.certHash)
            assertNotNull("and this computer's certificate", route.keys)
            // The demo gives what comes after the handshake only to a certified device, so the sessions say it was checked.
            until("the socket again, with the certificate", timeoutMs = 30_000) { Kernel.running?.reach?.condition == ReachState.Open && Kernel.running?.computer?.over == "local" }
            render("21-demo-list")
            println("DEMO paired with ${Kernel.running?.computer?.name}, ${Kernel.running?.chats?.size} sessions, route ${route.category}, pin ${route.certHash}, device ${Kernel.enrolment?.phoneId}")
            println("DEMO key file ${platform.keyFile}: ${java.nio.file.Files.getPosixFilePermissions(platform.keyFile)}")

            // Read-only: it refuses an answer, and that's said.
            choose(Kernel.running!!.chats.first { CardOffer.of(Kernel.running!!.approval(it.ref), it) is CardOffer.Whole }.name)
            render("24-demo-chosen")
            onNodeWithText(Ui.let.text()).performClick()
            until("the refusal", timeoutMs = 20_000) { shell.toast != null }
            println("DEMO a refused Allow said: ${shell.toast}")
            assertTrue(!shell.toast.isNullOrBlank())
            waitForIdle()
            onNodeWithText(Ui.desk_answer_failed.text()).assertExists()
            render("22-demo-refused")

            val pid = System.getenv("NEBRIO_TEST_DEMO_PID")?.toLongOrNull()
            if (pid != null) {
                main { shell.dismissToast() }
                assertTrue(ProcessHandle.of(pid).map { it.destroy() }.orElse(false))
                until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
                waitForIdle()
                onNodeWithText(Ui.desk_link_offline.text().uppercase()).assertExists()
                onNodeWithText(Ui.unable_contact.format(Kernel.running!!.computer.name)).assertExists()
                println("DEMO offline says: ${io.github.ljmerza.nebrio.data.reachIssueText(platform.strings, Kernel.running!!.reach)}")
                render("23-demo-offline")
            }
            assertFalse(Kernel.servers.isEmpty())
        }
    }
}

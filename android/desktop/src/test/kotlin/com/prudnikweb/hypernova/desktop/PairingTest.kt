package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.PhoneCredentialStore
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.EnrolmentStore
import com.prudnikweb.hypernova.data.Anchor
import com.prudnikweb.hypernova.data.LaneKind
import com.prudnikweb.hypernova.data.OpenLanes
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.linkOf
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.takesCode
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * The pairing screen through the real pairing: the phone's [com.prudnikweb.hypernova.data.Enroller], the real pin and
 * real mutual TLS on loopback, with this platform's key and files. Only what's on the other side is scripted.
 */
@OptIn(ExperimentalTestApi::class)
class PairingTest {
    private val daemons = mutableListOf<FakeDaemon>()
    private fun daemon(name: String = "vega") = FakeDaemon(name, lan = true).also { daemons += it }

    @Before fun fresh() = DesktopRig.reset()

    @After fun tearDown() {
        DesktopRig.reset()
        daemons.forEach { it.close() }
    }

    @Test fun aPastedLinkPairsForRealAndTheKeyAndTokenStayOwnerOnly() = runDesktopComposeUiTest(900, 700) {
        val d = daemon()
        d.takesCode()
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "busy", title = "Tune the encoder")))
        setContent { RootScreen(shell, reduced = true) }

        onNodeWithText(Ui.welcome_enrol.text()).assertIsNotEnabled()
        onNodeWithContentDescription(Ui.desk_pair_field.text()).performTextInput(linkOf(d))
        onNodeWithText(Ui.welcome_enrol.text()).assertIsEnabled().performClick()

        until("the session on screen") { Kernel.running?.reach?.condition == ReachState.Open && Kernel.running?.chats?.isNotEmpty() == true }
        until("the certificate presented on the socket") {
            d.issued.isNotEmpty() && d.calls("GET", "/api/live").any { it.overLan && it.clientCert?.encoded?.contentEquals(d.issued.last().encoded) == true }
        }
        waitForIdle()
        onNodeWithText("Tune the encoder").assertExists()
        assertEquals("the spent code left the field", "", shell.link)

        // The code went over the pinned listener, with nothing to show who it is yet.
        val pair = d.calls("POST", "/api/link-phone").single()
        assertTrue(pair.overLan)
        assertNull(pair.auth)
        assertEquals("c0de-1234", pair.json.getString("passcode"))
        assertEquals(platform.device.name, pair.json.getString("phoneName"))
        assertTrue(pair.json.getString("llm").startsWith("Desktop"))
        // The certificate is for this platform's own key.
        val issued = d.issued.last()
        assertEquals(platform.deviceKeys.ensure().first.encoded.toList(), issued.publicKey.encoded.toList())
        assertEquals("CN=dev-vega", issued.subjectX500Principal.name)
        val route = OpenLanes.lane(Kernel.enrolment!!.address)
        assertEquals(LaneKind.Near, route.category)
        assertEquals(d.fingerprint, route.certHash)
        assertNotNull(PhoneCredentialStore(platform.storage, platform.deviceKeys, Kernel.activeId!!).keys())

        // Everything after it is on the file system as it should be.
        platform.folder.flush()
        val perms = { p: java.nio.file.Path -> PosixFilePermissions.toString(Files.getPosixFilePermissions(p)) }
        assertEquals("rw-------", perms(platform.keyFile))
        val prefs = DesktopRig.home.resolve("prefs").toFile().listFiles()!!
        assertTrue(prefs.isNotEmpty())
        for (f in prefs) assertEquals(f.name, "rw-------", perms(f.toPath()))
        assertTrue("the token's in those", prefs.any { it.readText().contains("device-token-vega") })
        assertEquals("rwx------", perms(DesktopRig.home))

        // A restart finds it paired: what Core reads as it starts.
        val again = EnrolmentStore(DesktopStorage(DesktopRig.home, platform.log)).servers.load().first
        assertEquals(listOf("device-token-vega"), again.map { it.pairing.secret })
        assertEquals(listOf(d.fingerprint), again.map { it.pairing.certHash })
    }

    @Test fun aListenerWithAnotherCertificateGetsNothing() = runDesktopComposeUiTest(900, 700) {
        val d = daemon()
        d.takesCode()
        setContent { RootScreen(shell, reduced = true) }
        // A link that names some other certificate: this listener isn't that server.
        val wrongPin = Anchor.sha256Text(byteArrayOf(1, 2, 3))
        main { shell.link = linkOf(d, fp = wrongPin); shell.submit() }
        until("it to fail") { shell.pair is PairState.Failed }
        waitForIdle()
        assertTrue("no code went to it", d.calls("POST", "/api/link-phone").isEmpty())
        assertNull("nothing paired", Kernel.enrolment)
        onNodeWithText(Ui.enrol_broke.format("vega")).assertExists()
    }

    @Test fun plainHttpIsRefusedAsAPhonesConfigRefusesItAndNothingIsSent() = runDesktopComposeUiTest(900, 700) {
        val d = FakeDaemon("vega").also { daemons += it }
        d.takesCode()
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = "hypernova://pair?v=1&u=${d.base}&c=c0de&n=vega"; shell.submit() }
        until("it to fail") { shell.pair is PairState.Failed }
        waitForIdle()
        assertTrue("the code never left in the clear", d.requests.isEmpty())
        assertNull(Kernel.enrolment)
        onNodeWithText(platform.strings.text(com.prudnikweb.hypernova.data.Str.issue_cleartext)).assertExists()
    }

    @Test fun aPlainHttpBaseBehindASilentListenerIsNotTheWayIn() = runDesktopComposeUiTest(900, 700) {
        val plain = FakeDaemon("plain").also { daemons += it }
        plain.takesCode()
        val d = daemon()
        // Its listener is gone: the phone's pairing then tries the link's `u`.
        val fp = d.fingerprint
        val port = d.lanPort
        d.close()
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = "hypernova://pair?v=1&u=${plain.base}&c=c0de&n=vega&fp=$fp&lan=127.0.0.1&lp=$port"; shell.submit() }
        until("it to fail", timeoutMs = 30_000) { shell.pair is PairState.Failed }
        assertTrue(plain.requests.isEmpty())
        assertNull(Kernel.enrolment)
    }

    @Test fun aSpentCodeSaysSoAndHowToGetAnother() = runDesktopComposeUiTest(900, 700) {
        val d = daemon()
        d.on("POST", "/api/link-phone") { refusal(403, "pairing_code_spent", "This pairing code has expired or was already used.") }
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = linkOf(d); shell.submit() }
        until("it to fail") { shell.pair is PairState.Failed }
        waitForIdle()
        onNodeWithText(Ui.enrol_lapsed.text()).assertExists()
        onNodeWithText(Ui.desk_expired_body.text()).assertExists()
        // Back: the field again, the words still there to fix.
        onNodeWithText(Ui.enrol_return.text()).performClick()
        waitForIdle()
        onNodeWithContentDescription(Ui.desk_pair_field.text()).assertExists()
    }

    @Test fun aServerNotShowingACodeSaysSo() = runDesktopComposeUiTest(900, 700) {
        val d = daemon()
        d.on("POST", "/api/link-phone") { refusal(403, "linking_off", "No code is being shown.") }
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = linkOf(d); shell.submit() }
        until("it to fail") { shell.pair is PairState.Failed }
        waitForIdle()
        onNodeWithText(Ui.enrol_shut.text()).assertExists()
    }

    @Test fun wordsThatArentALinkAreSaidToBeThat() = runDesktopComposeUiTest(900, 700) {
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = "good morning"; shell.submit() }
        waitForIdle()
        onNodeWithText(Ui.enrol_invalid_tether.text()).assertExists()
        onNodeWithText(Ui.desk_bad_link_body.text()).assertExists()
        assertFalse(Kernel.servers.isNotEmpty())
    }

    @Test fun aPastedFileIsntRunThroughTheLinkParser() = runDesktopComposeUiTest(900, 700) {
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = "x".repeat(5_000); shell.submit() }
        waitForIdle()
        onNodeWithText(Ui.desk_pair_too_long.text()).assertExists()
    }

    @Test fun aSecondServerJoinsTheFirstAndTheSwitcherGoesBetweenThem() = runDesktopComposeUiTest(900, 700) {
        val a = daemon("alpha")
        val b = daemon("beta")
        a.snapshot = snapshot("alpha", sessions = listOf(session("a1", state = "busy", title = "On alpha")))
        b.snapshot = snapshot("beta", sessions = listOf(session("b1", state = "busy", title = "On beta")))
        setContent { RootScreen(shell, reduced = true) }
        with(DesktopRig) { pairedWith(a) }
        waitForIdle()
        onNodeWithText(Ui.desk_pair_another.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.onb_title_add.text()).assertExists()
        with(DesktopRig) { pairedWith(b) }
        until("beta's session") { Kernel.running?.chats?.any { it.name == "On beta" } == true }
        waitForIdle()
        assertEquals(2, Kernel.servers.size)
        onNodeWithText("On beta").assertExists()
        // The first pill is the other server.
        onNodeWithText("alpha").performClick()
        until("alpha on screen") { Kernel.running?.computer?.name == "alpha" }
        until("alpha's session") { Kernel.running?.chats?.any { it.name == "On alpha" } == true }
        waitForIdle()
        onNodeWithText("On alpha").assertExists()
    }
}

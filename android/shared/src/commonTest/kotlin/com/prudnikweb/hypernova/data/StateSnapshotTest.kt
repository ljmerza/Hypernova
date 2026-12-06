package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.BASE
import com.prudnikweb.hypernova.data.StateKit.approval
import com.prudnikweb.hypernova.data.StateKit.arr
import com.prudnikweb.hypernova.data.StateKit.mac
import com.prudnikweb.hypernova.data.StateKit.obj
import com.prudnikweb.hypernova.data.StateKit.provider
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateSnapshotTest {
    @Test fun beforeAnySnapshotThePairingNamesTheComputerAndNothingIsSettled() {
        val h = StateHarness()
        val m = h.state.mac(false, Computer.OVER_REMOTE, null)
        assertEquals("Paired Mac", m.name)
        assertEquals(Computer.DARWIN, m.os)
        assertFalse(h.state.settled)
        assertFalse(h.state.usage.heard)
        assertEquals(h.now() + 5 * 3600_000L, h.state.usage.shortRefillTime)
        assertEquals(h.now() + 7 * 86_400_000L, h.state.usage.weeklyRefillTime)
        assertEquals(Identity.Fine, h.state.account)
        assertNull(h.state.appUpdate)
        assertEquals("[]", h.state.deferredJson("x"))
        assertEquals("[]", h.state.scheduledJson())
    }

    @Test fun computerFactsComeFromTheSnapshot() {
        val h = StateHarness()
        val update = obj("automatic" to true, "present" to false, "condition" to "resting")
        val debug = obj("engaged" to true, "endTime" to BASE + 1000)
        h.snap(snapshot(mac = mac(
            "handle" to "build-box", "os" to "linux", "release" to "0.5.0", "claudeRelease" to "2.1.0",
            "power" to obj("charge" to 84, "plugged" to true, "onMains" to true),
            "browsing" to obj("openBeyondWorkspaces" to true),
            "upgrade" to update,
            "tracing" to debug,
            "missingFeatures" to obj("power" to "Mac only"),
        )))
        val m = h.state.mac(true, Computer.OVER_LOCAL, "https://x")
        assertEquals("build-box", m.name)
        assertTrue(m.reachable)
        assertEquals(Computer.OVER_LOCAL, m.over)
        assertEquals("https://x", m.link)
        assertEquals("0.5.0", m.release)
        assertEquals("2.1.0", m.claudeRelease)
        assertEquals(Power(84, true, true), m.power)
        assertEquals(Computer.LINUX, m.os)
        assertEquals(true, m.browseOutsideWorkspaces)
        assertEquals(ServerDebug.parse(debug), m.debug)
        assertEquals(ServerUpdate.parse(update), m.update)
        assertEquals(mapOf("power" to "Mac only"), m.missingFeatures)
        assertEquals("/home/me/Projects", h.state.projectsRoot)
        assertEquals(true, h.state.browseOutsideProjects)
        assertEquals(ServerDebug.parse(debug), h.state.serverDebug)
        assertEquals(ServerUpdate.parse(update), h.state.serverUpdate)
        // Fine when the host reads it as resting (ServerUpdate.IDLE) with no failure.
        val read = ServerUpdate.parse(update)!!
        assertEquals(if (read.failure == null && read.state == ServerUpdate.IDLE) 1 else 0, h.events.serverUpdateFine)
    }

    @Test fun wordsFollowTheSnapshotsPlatformAndActiveSetsComputerWords() {
        val h = StateHarness(active = true)
        assertEquals(h.words(Computer.DARWIN).getString(Str.issue_unenrolled), h.state.words.getString(Str.issue_unenrolled))
        h.snap(snapshot(mac = mac("os" to "linux")))
        assertEquals(Computer.LINUX, HostWords.os)
        // The host's words for a Linux computer.
        assertEquals(h.words(Computer.LINUX).getString(Str.fault_view_on_computer), h.state.words.getString(Str.fault_view_on_computer))
    }

    @Test fun inactiveStateLeavesComputerWordsAloneAndDefaultsToDarwin() {
        val platform = StatePlatform()
        HostWords.set(platform.storage, Computer.LINUX)
        val h = StateHarness(active = false, platform = platform, resetGlobals = false)
        HostWords.set(h.platform.storage, Computer.LINUX)
        assertEquals(h.words(Computer.DARWIN).getString(Str.fault_view_on_computer), h.state.words.getString(Str.fault_view_on_computer))
        h.active = true
        assertEquals(h.words(Computer.LINUX).getString(Str.fault_view_on_computer), h.state.words.getString(Str.fault_view_on_computer))
        h.active = false
        h.snap(snapshot(mac = mac("os" to "darwin")))
        assertEquals(Computer.LINUX, HostWords.os)
        assertEquals(h.words(Computer.DARWIN).getString(Str.fault_view_on_computer), h.state.words.getString(Str.fault_view_on_computer))
        HostWords.set(h.platform.storage, Computer.DARWIN)
    }

    @Test fun aChangedDaemonVersionIsLogged() {
        val h = StateHarness()
        // Each snapshot's line is what the host's versionChange says of the version before (none before the first) and now.
        val expected = ArrayList<String>()
        fun lines() = DialLog.entries().filter { it.category == DialKind.Computer }.map { it.content }
        h.snap(snapshot(mac = mac("release" to "0.1.0")))
        ServerUpdate.versionChange(null, "0.1.0")?.let { expected += it }
        assertEquals(expected, lines())
        h.snap(snapshot(mac = mac("release" to "0.1.0")))
        ServerUpdate.versionChange("0.1.0", "0.1.0")?.let { expected += it }
        assertEquals(expected, lines())
        h.snap(snapshot(mac = mac("release" to "0.2.0")))
        expected += ServerUpdate.versionChange("0.1.0", "0.2.0")!!
        assertEquals(expected, lines())
    }

    @Test fun sessionsAreExactlyTheSnapshots() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("a"), session("b"))))
        h.msg("""{"topic":"chat.changed","chat":${session("c")}}""")
        h.snap(snapshot(listOf(session("b"), session("d"))))
        assertEquals(setOf("b", "d"), h.state.sessions.map { it.ref }.toSet())
        assertNull(h.state.wire("a"))
        assertNull(h.state.wire("c"))
        assertNotNull(h.state.wire("d"))
    }

    @Test fun approvalsAreExactlyTheSnapshotsAndTheGoneOnesAreSaid() {
        val h = StateHarness()
        h.snap(snapshot(listOf(session("s")), listOf(approval("1", "s"), approval("2", "s"))))
        assertEquals(setOf("1", "2"), h.state.approvals.keys)
        h.snap(snapshot(listOf(session("s")), listOf(approval("2", "s"), approval("3", "s"))))
        assertEquals(setOf("2", "3"), h.state.approvals.keys)
        assertEquals(listOf("1"), h.events.gone)
    }

    @Test fun firstSnapshotsIdsAreNeverNew() {
        val h = StateHarness()
        h.msg("""{"topic":"chat.changed","chat":${session("early")}}""")
        assertFalse("nothing is new before the first snapshot", h.state.session("early")!!.fresh)
        h.snap(snapshot(listOf(session("a"))))
        assertFalse(h.state.session("a")!!.fresh)
        h.snap(snapshot(listOf(session("a"), session("b"))))
        assertTrue(h.state.session("b")!!.fresh)
        // A later snapshot doesn't make its ids known.
        h.snap(snapshot(listOf(session("a"), session("b"))))
        assertTrue(h.state.session("b")!!.fresh)
    }

    @Test fun replacementsAreDoneOncePerPair() {
        val h = StateHarness()
        h.offline.put("old", "a prompt", emptyList())
        val snap = snapshot(listOf(session("new")), extra = arrayOf("supersededBy" to obj("old" to "new")))
        h.snap(snap)
        assertEquals("new", h.state.replacedBy("old"))
        assertEquals(listOf("old"), h.events.replaced)
        assertEquals("new", h.offline.everything.single().chatId)
        h.snap(snap)
        h.snap(snap)
        assertEquals(listOf("old"), h.events.replaced)
        // A replacement's new session isn't new.
        h.snap(snapshot(listOf(session("x"))))
        h.snap(snapshot(listOf(session("x"), session("y")), extra = arrayOf("supersededBy" to obj("x" to "y"))))
        assertFalse(h.state.session("y")!!.fresh)
        assertEquals("y", h.state.replacedBy("x"))
    }

    @Test fun projectsAndProvidersAreSorted() {
        val h = StateHarness()
        h.snap(snapshot(extra = arrayOf(
            "workspaces" to arr(
                obj("location" to "/p/old", "recentTime" to 1),
                obj("location" to "/p/none"),
                obj("location" to "/p/new", "recentTime" to 5),
            ),
            "backends" to arr(provider("z", "zeta"), provider("b", "Beta"), StateKit.anthropic(), provider("a", "alpha")),
        )))
        assertEquals(listOf("new", "old", "none"), h.state.projects.map { it.name })
        assertEquals(listOf("anthropic", "a", "b", "z"), h.state.providers.map { it.ref })
    }

    @Test fun usageIsReplacedByTheSnapshots() {
        val h = StateHarness()
        h.snap(snapshot(extra = arrayOf("allowance" to obj("shortWindow" to obj("percentUsed" to 50, "refillTime" to BASE + 3600_000), "comesFrom" to "from_anthropic"))))
        assertEquals(0.5f, h.state.usage.shortWindow, 0.0001f)
        assertTrue(h.state.usage.heard)
        h.snap(snapshot())
        assertEquals(0f, h.state.usage.shortWindow, 0.0001f)
        assertFalse(h.state.usage.heard)
        assertTrue(h.state.settled)
    }

    @Test fun codexClaudeAndAccountComeFromTheSnapshot() {
        val h = StateHarness()
        val codex = obj("present" to true, "isOn" to true, "linked" to false)
        val claude = obj("present" to true, "release" to "2.1.314")
        val account = obj("condition" to "capped", "cap" to obj("bucket" to "short_window", "refillTime" to BASE + 3600_000), "beganTime" to BASE)
        h.snap(snapshot(extra = arrayOf("codex" to codex, "claude" to claude, "identity" to account)))
        val readCodex = CodexDecode.facts(codex)
        assertEquals(readCodex, h.state.codex)
        assertEquals("through codexChanged's rule", if (readCodex?.isOn == true || readCodex?.present == true) 1 else 0, h.state.codexEpoch)
        assertEquals(ClaudeFacts.read(claude), h.state.claude)
        assertEquals(Decode.identity(account), h.state.account)
        // No account: Identity.Fine.
        h.snap(snapshot(extra = arrayOf("identity" to null)))
        assertEquals(Identity.Fine, h.state.account)
    }

    @Test fun publishedComesBeforeAnnouncements() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s")), listOf(approval("1", "s"))))
        val published = h.events.log.indexOf("published")
        val announced = h.events.log.indexOf("approval:1")
        assertTrue(published >= 0 && announced > published)
        // Rebuilt once for the whole snapshot.
        assertEquals(1, h.events.log.count { it == "published" })
        assertEquals("s", h.events.approvals.single().second!!.ref)
    }

    @Test fun appUpdateIsOfferedAfterTheSnapshot() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 4200, "release" to "0.42.0"))))
        val update = AppOffer("0.42.0", 4200, "https://pair.example/download/android", server = "srv")
        assertEquals(update, h.state.appUpdate)
        assertEquals(listOf(upgradeAlert(h.platform.strings, update)), h.events.notices)
    }
}

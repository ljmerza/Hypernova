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
        val m = h.state.mac(false, Mac.VIA_REMOTE, null)
        assertEquals("Paired Mac", m.name)
        assertEquals(Mac.DARWIN, m.platform)
        assertFalse(h.state.settled)
        assertFalse(h.state.usage.known)
        assertEquals(h.now() + 5 * 3600_000L, h.state.usage.fiveHourResetAt)
        assertEquals(h.now() + 7 * 86_400_000L, h.state.usage.sevenDayResetAt)
        assertEquals(Account.Ok, h.state.account)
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
        val m = h.state.mac(true, Mac.VIA_LOCAL, "https://x")
        assertEquals("build-box", m.name)
        assertTrue(m.online)
        assertEquals(Mac.VIA_LOCAL, m.via)
        assertEquals("https://x", m.url)
        assertEquals("0.5.0", m.daemonVersion)
        assertEquals("2.1.0", m.claudeVersion)
        assertEquals(MacBattery(84, true, true), m.battery)
        assertEquals(Mac.LINUX, m.platform)
        assertEquals(true, m.browseOutsideProjects)
        assertEquals(ServerDebug.parse(debug), m.debug)
        assertEquals(ServerUpdate.parse(update), m.update)
        assertEquals(mapOf("power" to "Mac only"), m.unavailable)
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
        assertEquals(h.words(Mac.DARWIN).getString(Str.problem_unpaired), h.state.words.getString(Str.problem_unpaired))
        h.snap(snapshot(mac = mac("os" to "linux")))
        assertEquals(Mac.LINUX, ComputerWords.platform)
        // The host's words for a Linux computer.
        assertEquals(h.words(Mac.LINUX).getString(Str.err_open_on_mac), h.state.words.getString(Str.err_open_on_mac))
    }

    @Test fun inactiveStateLeavesComputerWordsAloneAndDefaultsToDarwin() {
        val platform = StatePlatform()
        ComputerWords.set(platform.storage, Mac.LINUX)
        val h = StateHarness(active = false, platform = platform, resetGlobals = false)
        ComputerWords.set(h.platform.storage, Mac.LINUX)
        assertEquals(h.words(Mac.DARWIN).getString(Str.err_open_on_mac), h.state.words.getString(Str.err_open_on_mac))
        h.active = true
        assertEquals(h.words(Mac.LINUX).getString(Str.err_open_on_mac), h.state.words.getString(Str.err_open_on_mac))
        h.active = false
        h.snap(snapshot(mac = mac("os" to "darwin")))
        assertEquals(Mac.LINUX, ComputerWords.platform)
        assertEquals(h.words(Mac.DARWIN).getString(Str.err_open_on_mac), h.state.words.getString(Str.err_open_on_mac))
        ComputerWords.set(h.platform.storage, Mac.DARWIN)
    }

    @Test fun aChangedDaemonVersionIsLogged() {
        val h = StateHarness()
        // Each snapshot's line is what the host's versionChange says of the version before (none before the first) and now.
        val expected = ArrayList<String>()
        fun lines() = ConnLog.entries().filter { it.kind == ConnKind.Mac }.map { it.text }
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
        assertEquals(setOf("b", "d"), h.state.sessions.map { it.id }.toSet())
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
        assertFalse("nothing is new before the first snapshot", h.state.session("early")!!.isNew)
        h.snap(snapshot(listOf(session("a"))))
        assertFalse(h.state.session("a")!!.isNew)
        h.snap(snapshot(listOf(session("a"), session("b"))))
        assertTrue(h.state.session("b")!!.isNew)
        // A later snapshot doesn't make its ids known.
        h.snap(snapshot(listOf(session("a"), session("b"))))
        assertTrue(h.state.session("b")!!.isNew)
    }

    @Test fun replacementsAreDoneOncePerPair() {
        val h = StateHarness()
        h.offline.add("old", "a prompt", emptyList())
        val snap = snapshot(listOf(session("new")), extra = arrayOf("supersededBy" to obj("old" to "new")))
        h.snap(snap)
        assertEquals("new", h.state.replacedBy("old"))
        assertEquals(listOf("old"), h.events.replaced)
        assertEquals("new", h.offline.all.single().sessionId)
        h.snap(snap)
        h.snap(snap)
        assertEquals(listOf("old"), h.events.replaced)
        // A replacement's new session isn't new.
        h.snap(snapshot(listOf(session("x"))))
        h.snap(snapshot(listOf(session("x"), session("y")), extra = arrayOf("supersededBy" to obj("x" to "y"))))
        assertFalse(h.state.session("y")!!.isNew)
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
        assertEquals(listOf("anthropic", "a", "b", "z"), h.state.providers.map { it.id })
    }

    @Test fun usageIsReplacedByTheSnapshots() {
        val h = StateHarness()
        h.snap(snapshot(extra = arrayOf("allowance" to obj("shortWindow" to obj("percentUsed" to 50, "refillTime" to BASE + 3600_000), "comesFrom" to "from_anthropic"))))
        assertEquals(0.5f, h.state.usage.fiveHour, 0.0001f)
        assertTrue(h.state.usage.known)
        h.snap(snapshot())
        assertEquals(0f, h.state.usage.fiveHour, 0.0001f)
        assertFalse(h.state.usage.known)
        assertTrue(h.state.settled)
    }

    @Test fun codexClaudeAndAccountComeFromTheSnapshot() {
        val h = StateHarness()
        val codex = obj("present" to true, "isOn" to true, "linked" to false)
        val claude = obj("present" to true, "release" to "2.1.314")
        val account = obj("condition" to "capped", "cap" to obj("bucket" to "short_window", "refillTime" to BASE + 3600_000), "beganTime" to BASE)
        h.snap(snapshot(extra = arrayOf("codex" to codex, "claude" to claude, "identity" to account)))
        val readCodex = CodexWire.state(codex)
        assertEquals(readCodex, h.state.codex)
        assertEquals("through codexChanged's rule", if (readCodex?.enabled == true || readCodex?.available == true) 1 else 0, h.state.codexEpoch)
        assertEquals(ClaudeState.parse(claude), h.state.claude)
        assertEquals(Wire.account(account), h.state.account)
        // No account: Account.Ok.
        h.snap(snapshot(extra = arrayOf("identity" to null)))
        assertEquals(Account.Ok, h.state.account)
    }

    @Test fun publishedComesBeforeAnnouncements() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(listOf(session("s")), listOf(approval("1", "s"))))
        val published = h.events.log.indexOf("published")
        val announced = h.events.log.indexOf("approval:1")
        assertTrue(published >= 0 && announced > published)
        // Rebuilt once for the whole snapshot.
        assertEquals(1, h.events.log.count { it == "published" })
        assertEquals("s", h.events.approvals.single().second!!.id)
    }

    @Test fun appUpdateIsOfferedAfterTheSnapshot() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 4200, "release" to "0.42.0"))))
        val update = AppUpdate("0.42.0", 4200, "https://pair.example/download/android", server = "srv")
        assertEquals(update, h.state.appUpdate)
        assertEquals(listOf(updateNotice(h.platform.strings, update)), h.events.notices)
    }
}

package com.prudnikweb.hypernova.data.live

import android.os.Looper
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.FileRefused
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.files.FileTransfer
import com.prudnikweb.hypernova.data.files.ReadyFile
import com.prudnikweb.hypernova.data.files.RowLock
import com.prudnikweb.hypernova.data.files.TransferState
import com.prudnikweb.hypernova.data.files.TroubleKind
import com.prudnikweb.hypernova.data.files.troubleOf
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.data.changes.RowKind
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.net.URLDecoder

/**
 * Files and What changed from the phone (docs/PROTOCOL.md, "Files", "What changed"): a folder's
 * listing, a file's bytes, a download streamed to the cache and carried on after a drop, and the
 * What changed screen's two requests, against a [FakeDaemon].
 */
@RunWith(RobolectricTestRunner::class)
class FilesLiveTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    private fun connect() {
        daemon.snapshot = snapshot(sessions = listOf(session("s1"))) { getJSONObject("computer").put("workspacesBase", "/home/me/Projects") }
        rig.connect()
    }

    private fun pathOf(r: FakeDaemon.Req) = URLDecoder.decode(r.query.split('&').first { it.startsWith("location=") }.removePrefix("location="), "UTF-8")

    @Test fun aFolderIsAskedForByItsPathAndListedFoldersFirst() {
        connect()
        // The Mac's own order shuffled: the phone puts folders first, then by name, whatever the case.
        val l = Fixtures.json("rest-files")
        val e = l.getJSONArray("listing")
        val shuffled = org.json.JSONArray().put(e.get(3)).put(e.get(1)).put(e.get(0)).put(e.get(2))
        daemon.ok("GET", "/api/listing", l.put("listing", shuffled))
        val listing = rig.call { rig.hub.documents("/home/me/Projects/files demo") }.getOrThrow()
        assertEquals("/home/me/Projects/files demo", pathOf(daemon.calls("GET", "/api/listing").single()))
        assertEquals("/home/me/Projects/files-demo", listing.path)
        assertEquals(listOf("src", ".env", "notes.txt", "README.md"), listing.rows.map { it.name })
        assertTrue(listing.rows[0].isFolder)
        assertEquals(RowLock.Secret, listing.rows[1].lock)
        assertFalse(listing.cutShort)
        assertEquals(4, listing.total)
    }

    @Test fun aFolderTheMacWontOpenIsAFileFailureWithItsCodeAndSetting() {
        connect()
        daemon.on("GET", "/api/listing") { refusal(403, "beyond_workspaces", "That folder is outside your projects.") { put("workspacesBase", "/home/me/Projects").put("preference", "openBeyondWorkspaces") } }
        val f = rig.call { rig.hub.documents("/etc") }.exceptionOrNull() as FileRefused
        assertEquals("beyond_workspaces", f.refusal.code)
        assertEquals(403, f.refusal.status)
        val p = troubleOf(f)
        assertEquals(TroubleKind.OutsideProjects, p.kind)
        assertEquals("/home/me/Projects", p.projectsRoot)
        assertTrue(p.settingWouldOpen)
        // The server away: a network problem, to try again.
        daemon.down = true
        val away = troubleOf(rig.call { rig.hub.documents("/home/me/Projects") }.exceptionOrNull())
        assertEquals(TroubleKind.NoConnection, away.kind)
        assertTrue(away.canRetry)
        daemon.down = false
    }

    @Test fun aFileTheServerOnlyShowsSaysSoAndOthersDont() {
        connect()
        daemon.on("GET", "/api/document") { MockResponse().setResponseCode(200).setHeader("Content-Type", "text/markdown; charset=utf-8").setHeader("Watch-Only", "1").setBody("# Plan\n") }
        assertTrue(rig.call { rig.hub.document("/home/me/.codex/plans/handoff.md") }.getOrThrow().viewOnly)
        daemon.on("GET", "/api/document") { MockResponse().setResponseCode(200).setHeader("Content-Type", "text/markdown; charset=utf-8").setBody("# Readme\n") }
        assertFalse(rig.call { rig.hub.document("/home/me/Projects/files-demo/README.md") }.getOrThrow().viewOnly)
        // Too large to show, and no download either: the refusal says so.
        daemon.on("GET", "/api/document") { refusal(413, "oversized", "Too big to show.") { put("byteCount", 30_000_000L).put("upper", 20_971_520L).put("viewOnly", true) } }
        assertTrue(troubleOf(rig.call { rig.hub.document("/home/me/.codex/plans/huge.md") }.exceptionOrNull()).viewOnly)
    }

    @Test fun aFilesBytesComeWithTheirType() {
        connect()
        daemon.on("GET", "/api/document") { MockResponse().setResponseCode(200).setHeader("Content-Type", "text/markdown; charset=utf-8").setBody("# Files demo\n") }
        val f = rig.call { rig.hub.document("/home/me/Projects/files-demo/README.md") }.getOrThrow()
        assertEquals("# Files demo\n", String(f.bytes))
        // Its type without the charset (Api.bytes keeps the media type alone).
        assertEquals("text/markdown", f.type)
        val r = daemon.calls("GET", "/api/document").single()
        assertEquals("/home/me/Projects/files-demo/README.md", pathOf(r))
        assertFalse("viewing isn't a download", r.query.contains("asFile=1"))
        // Too big to view: the sizes come with the refusal.
        daemon.on("GET", "/api/document") { refusal(413, "oversized", "Too big to show.") { put("byteCount", 90_000_000L).put("upper", 32_000_000L) } }
        val big = troubleOf(rig.call { rig.hub.document("/home/me/Projects/big.bin") }.exceptionOrNull())
        assertEquals(TroubleKind.TooBig, big.kind)
        assertEquals(90_000_000L, big.size)
        assertEquals(32_000_000L, big.max)
        // A key file.
        daemon.on("GET", "/api/document") { refusal(403, "private_file", "Keys stay on the server.") }
        assertEquals(TroubleKind.HoldsSecrets, troubleOf(rig.call { rig.hub.document("/home/me/Projects/files-demo/.env") }.exceptionOrNull()).kind)
    }

    /** Bytes of a file to download: big enough to arrive in pieces. */
    private val content = ByteArray(300_000) { (it % 251).toByte() }

    private val dlFolder by lazy { File(rig.context.cacheDir, "shared/dl/test") }

    private fun job(): FileTransfer {
        dlFolder.apply { deleteRecursively(); mkdirs() }
        return FileTransfer(rig.scope, "report.pdf", null, dlFolder, { t, r, s, p -> rig.hub.fetch("/home/me/Projects/report.pdf", t, r, s, p) })
    }

    private fun bytesOnDisk() = File(dlFolder, "report.pdf.part").length()

    @Test fun aDownloadStreamsIntoTheCacheThenHandsOverTheFile() {
        connect()
        daemon.on("GET", "/api/document") { MockResponse().setResponseCode(200).setHeader("ETag", "\"v1\"").setHeader("Content-Type", "application/pdf").setBody(okio.Buffer().write(content)) }
        val j = job()
        var handed: ReadyFile? = null
        j.start { handed = it }
        rig.until("done") { j.state is TransferState.Done && handed != null }
        assertEquals(TransferState.Done(content.size.toLong()), j.state)
        assertArrayEquals(content, File(handed!!.path).readBytes())
        assertEquals("report.pdf", handed!!.name)
        val r = daemon.calls("GET", "/api/document").single()
        assertEquals("/home/me/Projects/report.pdf", pathOf(r))
        assertTrue(r.query.endsWith("&asFile=1"))
        assertNull("a first try asks for all of it", r.headers["range"])
        // Asked again: the file that's there, no request.
        var again: ReadyFile? = null
        j.start { again = it }
        assertEquals(handed!!.path, again!!.path)
        assertEquals(1, daemon.count("GET", "/api/document"))
    }

    @Test fun aDownloadThatDroppedCarriesOnFromWhereItWasWhenTheMacStillHasTheSameFile() {
        connect()
        // The first try breaks off part way through the body.
        daemon.on("GET", "/api/document") {
            MockResponse().setResponseCode(200).setHeader("ETag", "\"v1\"").setBody(okio.Buffer().write(content))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        }
        val j = job()
        j.start()
        rig.until("the drop") { j.state is TransferState.Failed }
        val failed = j.state as TransferState.Failed
        assertTrue("a dropped line is worth another try", failed.trouble.canRetry)
        val kept = bytesOnDisk()
        assertTrue("part of it is kept ($kept)", kept in 1 until content.size)

        // Again: the rest, from that byte, only if it's still the same file.
        daemon.on("GET", "/api/document") { r ->
            val from = r.headers["range"]!!.removePrefix("bytes=").removeSuffix("-").toInt()
            MockResponse().setResponseCode(206).setHeader("ETag", "\"v1\"")
                .setHeader("Content-Range", "bytes $from-${content.size - 1}/${content.size}")
                .setBody(okio.Buffer().write(content.copyOfRange(from, content.size)))
        }
        var handed: ReadyFile? = null
        j.start { handed = it }
        rig.until("done") { handed != null }
        val second = daemon.calls("GET", "/api/document").last()
        assertEquals("bytes=$kept-", second.headers["range"])
        assertEquals("\"v1\"", second.headers["if-range"])
        assertArrayEquals(content, File(handed!!.path).readBytes())
        assertEquals(TransferState.Done(content.size.toLong()), j.state)
    }

    @Test fun aDownloadTheMacRefusesFailsWithItsReasonAndKeepsNothing() {
        connect()
        daemon.on("GET", "/api/document") { refusal(404, "nothing_there", "That file is gone.") }
        val j = job()
        j.start()
        rig.until("the failure") { j.state is TransferState.Failed }
        assertEquals(TroubleKind.Gone, (j.state as TransferState.Failed).trouble.kind)
        assertEquals(0L, bytesOnDisk())
        j.dismissFailure()
        assertEquals(TransferState.Idle, j.state)
    }

    @Test fun cancelStopsADownloadAndThrowsThePartAway() {
        connect()
        val gate = java.util.concurrent.CountDownLatch(1)
        daemon.on("GET", "/api/document") { gate.await(5, java.util.concurrent.TimeUnit.SECONDS); MockResponse().setResponseCode(200).setBody(okio.Buffer().write(content)) }
        val j = job()
        j.start()
        rig.until("asked") { daemon.count("GET", "/api/document") == 1 }
        j.stop()
        gate.countDown()
        rig.pump()
        assertEquals(TransferState.Idle, j.state)
        assertEquals(0L, bytesOnDisk())
    }

    // ─── What changed (ui/changes/ChangesModel.kt: ChangesRepo, through the active computer) ───

    private fun untilMain(what: String, cond: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what")
            Thread.sleep(3)
        }
    }

    @Test fun whatChangedAsksForTheSessionsOwnThenEverythingAndADiffByItsPath() {
        AndroidCore.init(rig.context as android.app.Application)
        val mac = FakeDaemon("atlas")
        try {
            mac.snapshot = snapshot("atlas", sessions = listOf(session("s1")))
            mac.ok("GET", "/api/chats/s1/git-status", Fixtures.json("rest-changes"))
            mac.ok("GET", "/api/chats/s1/git-status/patch", Fixtures.json("rest-changes-diff"))
            Kernel.enrolled(Enrolment(mac.base, "tok-atlas", "atlas", "m-atlas", "dev-1"))
            untilMain("linked") { Kernel.running?.reach?.condition == ReachState.Open }

            val c = runBlocking { EditsRepo.fetch("s1") }.getOrThrow()
            assertTrue(c.justThisSession)
            assertEquals(listOf("parser.ts"), c.files.map { it.path })
            assertEquals("", mac.calls("GET", "/api/chats/s1/git-status").last().query)
            assertEquals("Bearer tok-atlas", mac.calls("GET", "/api/chats/s1/git-status").last().auth)
            runBlocking { EditsRepo.fetch("s1", all = true) }
            assertEquals("everything=1", mac.calls("GET", "/api/chats/s1/git-status").last().query)

            val d = runBlocking { EditsRepo.patch("s1", "src/a b.ts") }.getOrThrow()
            assertEquals("src/a b.ts", pathOf(mac.calls("GET", "/api/chats/s1/git-status/patch").single()))
            assertEquals(listOf(RowKind.Section, RowKind.Removed, RowKind.Added), d.rows.map { it.kind })
            assertEquals(1, d.rows[2].newNumber)

            // Refused: the Mac's words.
            mac.on("GET", "/api/chats/s1/git-status") { refusal(404, "chat_missing", "That session is gone.") }
            assertEquals("That session is gone.", runBlocking { EditsRepo.fetch("s1") }.exceptionOrNull()!!.message)
        } finally {
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            mac.close()
        }
    }
}

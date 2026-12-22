package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.changes.RowKind
import com.prudnikweb.hypernova.data.changes.readFileDelta
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * The contract fixtures of isolated sessions from the apps (daemon/test/contract.test.ts, "isolated sessions from the
 * apps"), each read by what the app's own code calls for it: [IsolatedSetup.read], [EndCheck.readAll] and the refusals
 * [IsolatedCalls] turns into [IsolatedConfirmAsked] or [AgentSettingRefused]. [ContractTest] adds these to its own checks.
 */
object IsolatedContracts {
    private const val T = 1_800_000_000_000L

    /** A refusal fixture ({status, refusal}) as the app reads it: its status, code and the server's sentence. */
    private fun refused(o: JSONObject, status: Int, code: String): String {
        assertEquals(status, o.getInt("status"))
        val e = Caller.refusalOf(status, JSONObject().put("refusal", o.getJSONObject("refusal")).toString())
        assertEquals(code, e.causeWord)
        return e.sentence!!.also { assertTrue(it.isNotBlank()) }
    }

    val checks: Map<String, (JSONObject) -> Unit> = mapOf(
        "rest-isolated-setup" to { o ->
            val s = IsolatedSetup.read(o)
            assertFalse(s.isReady)
            assertEquals("isolated_off", s.obstacle)
            assertTrue(s.guidance!!.contains("hypernova isolated on"))
            assertEquals(listOf(SetupField.ISOLATED, SetupField.TOKEN, SetupField.IMAGE, SetupField.LOCAL_NETWORK, SetupField.COMMAND, SetupField.NOTE, SetupField.NOTE_MODE, SetupField.LIMIT), s.fields.map { it.field })
            assertEquals(listOf(SetupField.TOGGLE, SetupField.STATUS, SetupField.STATUS, SetupField.TOGGLE, SetupField.TOGGLE, SetupField.TOGGLE, SetupField.CHOICE, SetupField.STOPS), s.fields.map { it.widget })
            val toggle = s.field(SetupField.ISOLATED)!!
            assertFalse(toggle.isOn)
            assertTrue(toggle.wantsConfirm)
            val token = s.field(SetupField.TOKEN)!!
            assertEquals("absent", token.condition)
            assertEquals("hypernova isolated token --setup", token.invocation)
            val image = s.field(SetupField.IMAGE)!!
            assertEquals("absent", image.condition)
            assertFalse(image.canBuild)
            val net = s.field(SetupField.LOCAL_NETWORK)!!
            assertEquals("Allow local network", net.heading)
            assertFalse(net.isOn)
            assertTrue(net.wantsConfirm)
            assertFalse(s.localNetwork)
            val command = s.field(SetupField.COMMAND)!!
            assertFalse(command.isOn)
            assertTrue(command.wantsConfirm)
            val note = s.field(SetupField.NOTE)!!
            assertEquals("Tell agents about it", note.heading)
            assertFalse(note.isOn)
            assertTrue(note.wantsConfirm)
            // How many may run at once: five stops and the one in force, 1 until the owner sets another; no confirm.
            val limit = s.commandLimit!!
            assertEquals("Isolated sessions at once", limit.heading)
            assertEquals(listOf("1", "3", "5", "10", "unlimited"), limit.stops)
            assertEquals("1", limit.stop)
            assertEquals(0, limit.stopIndex)
            assertFalse(limit.wantsConfirm)
        },
        "rest-isolated-setup-limit" to { o ->
            val limit = IsolatedSetup.read(o).commandLimit!!
            assertEquals("3", limit.stop)
            assertEquals(1, limit.stopIndex)
            assertEquals(listOf("1", "3", "5", "10", "unlimited"), limit.stops)
        },
        "rest-isolated-setup-limit-wrong" to { o -> assertTrue(refused(o, 400, "setting_wrong").contains("1, 3, 5, 10 or unlimited")) },
        "rest-isolated-setup-local-network" to { o -> assertTrue(IsolatedSetup.read(o).localNetwork) },
        "rest-isolated-setup-local-network-confirm" to { o ->
            val words = refused(o, 403, "confirm_needed")
            assertTrue(words, words.contains("every machine on this server’s network, this server included"))
        },
        "rest-isolated-setup-command-confirm" to { o -> assertTrue(refused(o, 403, "confirm_needed").startsWith("Any program running as you on this server")) },
        "rest-isolated-setup-note-confirm" to { o -> assertTrue(refused(o, 403, "confirm_needed").startsWith("A short note then goes into the context of every new Claude Code session")) },
        "rest-isolated-setup-note-always" to { o ->
            val f = IsolatedSetup.read(o).noteChoice!!
            assertEquals("always", f.stop)
            assertEquals(listOf("off", "tell", "always"), f.choices.map { it.value })
            assertEquals("Turn on “Isolated sessions” first.", f.choices.last().needs)
        },
        "rest-isolated-setup-note-always-confirm" to { o -> assertTrue(refused(o, 403, "confirm_needed").startsWith("Agents will then start other agents by themselves")) },
        "rest-isolated-setup-note-always-needs" to { o -> assertTrue(refused(o, 409, "isolated_off").contains("first")) },
        "rest-isolated-setup-ports-gone" to { o -> assertTrue(refused(o, 400, "setting_wrong").contains("Allow local network")) },
        "rest-isolated-setup-confirm" to { o -> assertTrue(refused(o, 403, "confirm_needed").endsWith("Turn them on?")) },
        "rest-isolated-setup-wrong" to { o -> assertTrue(refused(o, 400, "setting_wrong").contains("on (true) or off (false)")) },
        "rest-isolated-image-source" to { o -> assertTrue(refused(o, 409, "isolated_image_source").contains("git checkout")) },
        "rest-isolated-checks" to { o ->
            val c = EndCheck.readAll(o).single()
            assertEquals("k3vq81xz0p", c.ref)
            assertEquals("closed", c.cause)
            val d = c.directories.single()
            assertEquals("/home/me/Projects/app", d.location)
            assertEquals(listOf(SetAside(".mcp.json", "changed", null), SetAside(".claude/skills/tidy/SKILL.md", "new", null)), d.quarantined)
            assertEquals(listOf(".mcp.json"), d.putBack)
            assertEquals(listOf("bin/run"), d.stripped)
            assertEquals(listOf("notes-link"), d.outsideLinks)
            assertEquals(listOf(FileEdit("Dockerfile", "changed")), d.watchedChanges)
            assertEquals(listOf(FileEdit("CLAUDE.md", "changed")), d.claudeMdChanges)
            assertFalse(d.isCut)
            assertFalse(c.isEmpty)
        },
        "rest-isolated-restore-confirm" to { o ->
            val words = refused(o, 403, "confirm_needed")
            assertTrue(words, words.startsWith("Puts .claude/skills/tidy/SKILL.md back into /home/me/Projects/app."))
        },
        "rest-isolated-restore" to { o ->
            val q = EndCheck.readAll(o).single().directories.single().quarantined
            assertNull(q[0].restoredTime)
            assertEquals(T, q[1].restoredTime)
        },
        "rest-isolated-restore-refused" to { o -> refused(o, 409, "restore_refused") },
        "rest-isolated-check-missing" to { o -> refused(o, 404, "check_missing") },
        // The starts that wait for a place (docs/PROTOCOL.md, "The queue"): the list the apps show, one removed, and one that isn't there.
        "rest-isolated-queue" to { o ->
            val q = QueuedStart.readAll(o).single()
            assertEquals(QueuedStart("q-abc123", "/home/me/Projects/app-parser-fix", "Tidy the parser", T, 1), q)
            assertEquals("1st", q.placeWords)
        },
        "rest-isolated-queue-remove" to { o ->
            assertEquals("q-abc123", o.getString("id"))
            assertTrue(o.getBoolean("isRemoved"))
        },
        "rest-isolated-queue-remove-unknown" to { o -> assertTrue(refused(o, 404, "isolated_queue_unknown").contains("isn’t waiting")) },
        // Review changes and Bring back (docs/PROTOCOL.md, "Review and bring back"): the copy as a review, a file's diff, the patch, the asks and the refusals.
        "rest-isolated-review" to { o ->
            val r = CopyReview.read(o)
            assertTrue(r.isRepo)
            assertEquals("main", r.branch)
            assertEquals(listOf(ReviewedCommit("b66a5e0cbf9d", "feat: tax on an invoice")), r.commits)
            assertEquals("b66a5e0cbf9d", r.head)
            assertEquals(1, r.commitCount)
            assertEquals(listOf("invoice.ts", "migrations/0002.sql"), r.committed.map { it.location })
            assertEquals(listOf("M", "A"), r.committed.map { it.standing })
            assertEquals(listOf(1, 1), r.committed.map { it.plus })
            assertEquals(listOf(true), r.uncommitted.map { it.isNew })
            assertEquals(listOf(FlaggedFile("migrations/0002.sql", FlaggedFile.PROTECTED)), r.flagged)
            assertEquals(3, r.plusTotal)
            assertEquals(1, r.minusTotal)
            assertTrue(r.canBring)
            assertEquals(2, r.changeList(ReviewPart.Committed).files.size)
            assertEquals(2, r.changeList(ReviewPart.Committed).linesAdded)
            assertNull(r.real)
        },
        "rest-isolated-review-diff" to { o ->
            val d = readFileDelta("invoice.ts", o)
            assertFalse(d.binary)
            assertFalse(d.cutShort)
            assertEquals(listOf(RowKind.Section, RowKind.Removed, RowKind.Added), d.rows.map { it.kind })
        },
        "rest-isolated-review-diff-new" to { o -> assertEquals(listOf(RowKind.Section, RowKind.Added), readFileDelta("notes.md", o).rows.map { it.kind }) },
        "rest-isolated-review-diff-unknown" to { o -> refused(o, 404, "nothing_changed") },
        "rest-isolated-review-not-isolated" to { o -> refused(o, 404, "not_isolated") },
        "rest-isolated-review-patch" to { o ->
            val p = SavedPatch.read(o)
            assertEquals(1, p.files)
            assertTrue(p.path!!.endsWith("uncommitted.patch"))
            assertTrue(p.notInPatch.isEmpty())
        },
        "rest-isolated-bring-ask" to { o ->
            val words = refused(o, 403, IsolatedCalls.CONFIRM_NEEDED)
            assertTrue(words.contains("1 commit onto main in /home/me/Work/billing"))
            assertTrue(words.contains("Nothing is pushed"))
        },
        "rest-isolated-bring-dirty" to { o -> assertTrue(refused(o, 409, "bring_back_dirty").contains("invoice.ts")) },
        "rest-isolated-bring-moved" to { o -> refused(o, 409, "bring_back_moved") },
        "rest-isolated-bring-branch-exists" to { o -> assertTrue(refused(o, 409, "bring_back_branch_exists").contains("tax")) },
        "rest-isolated-bring-branch" to { o -> assertEquals(BroughtBack("branch", "/home/me/Work/billing", "tax", "b66a5e0cbf9d", 1), BroughtBack.read(o)) },
        "rest-isolated-bring-apply" to { o -> assertEquals(BroughtBack("apply", "/home/me/Work/billing", "main", "b66a5e0cbf9d", 1), BroughtBack.read(o)) },
        "rest-sessions-isolated-network-off" to { o -> assertTrue(refused(o, 403, "isolated_network_off").contains("Allow local network")) },
        "rest-sessions-isolated-token-missing" to { o -> assertTrue(refused(o, 409, "isolated_token_missing").contains("hypernova isolated token --setup")) },
    )
}

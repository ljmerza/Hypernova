package com.prudnikweb.hypernova.data.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HostException(override val refusal: Refusal) : Exception(refusal.message), CarriesRefusal

class TroubleTest {
    private fun of(code: String?, status: Int = 400, reached: Boolean = true, setting: String? = null) =
        troubleOf(HostException(Refusal("msg", status, code, reached, setting = setting)))

    @Test
    fun everyCode() {
        val expected = mapOf(
            "beyond_workspaces" to TroubleKind.OutsideProjects,
            "no_dir" to TroubleKind.OutsideProjects,
            "private_file" to TroubleKind.HoldsSecrets,
            "folder_shut" to TroubleKind.KeyPlace,
            "oversized" to TroubleKind.TooBig,
            "nothing_there" to TroubleKind.Gone,
            "upload_missing" to TroubleKind.AttachmentExpired,
            "computer_privacy" to TroubleKind.MacBlocked,
            "opening_refused" to TroubleKind.Unreadable,
            "file_not_folder" to TroubleKind.WrongKind,
            "folder_not_file" to TroubleKind.WrongKind,
        )
        for ((code, kind) in expected) {
            // The code wins even over an unreached or 5xx answer.
            val t = of(code, status = 503)
            assertEquals(kind, t.kind, code)
            assertFalse(t.canRetry, code)
            assertEquals("msg", t.message)
        }
    }

    @Test
    fun fallbacksWithoutAKnownCode() {
        for (code in listOf(null, "mystery")) {
            assertEquals(TroubleKind.NoConnection, of(code, status = 0, reached = false).kind)
            assertEquals(TroubleKind.TooBig, of(code, 413).kind)
            assertEquals(TroubleKind.AttachmentExpired, of(code, 410).kind)
            assertEquals(TroubleKind.Gone, of(code, 404).kind)
            assertEquals(TroubleKind.NoConnection, of(code, 500).kind)
            assertEquals(TroubleKind.NoConnection, of(code, 599).kind)
            assertEquals(TroubleKind.Other, of(code, 600).kind)
            assertEquals(TroubleKind.Other, of(code, 403).kind)
            assertTrue(of(code, 502).canRetry)
            assertTrue(of(code, 0, reached = false).canRetry)
            assertFalse(of(code, 403).canRetry)
            assertFalse(of(code, 404).canRetry)
        }
    }

    @Test
    fun flags() {
        assertTrue(of("folder_not_file").isActuallyFolder)
        assertFalse(of("file_not_folder").isActuallyFolder)
        assertFalse(of("nothing_there").isActuallyFolder)
        assertTrue(of("beyond_workspaces", setting = "openBeyondWorkspaces").settingWouldOpen)
        assertTrue(of("no_dir", setting = "openBeyondWorkspaces").settingWouldOpen)
        assertFalse(of("beyond_workspaces", setting = "other").settingWouldOpen)
        assertFalse(of("beyond_workspaces").settingWouldOpen)
        assertFalse(of("private_file", setting = "openBeyondWorkspaces").settingWouldOpen)
        val t = troubleOf(HostException(Refusal("m", 413, "oversized", true, size = 10, max = 5, projectsRoot = "/r", viewOnly = true)))
        assertEquals(10L, t.size)
        assertEquals(5L, t.max)
        assertEquals("/r", t.projectsRoot)
        assertTrue(t.viewOnly)
    }

    @Test
    fun oldCodesAreUnknownCodes() {
        val old = listOf("outside_projects", "secret_file", "locked_folder", "too_large", "not_found", "attachment_gone", "mac_privacy")
        for (code in old) {
            assertEquals(TroubleKind.Other, of(code, 400).kind, code)
            assertEquals(TroubleKind.Other, of(code, 403).kind, code)
            assertEquals(TroubleKind.Gone, of(code, 404).kind, code)
            assertEquals(TroubleKind.AttachmentExpired, of(code, 410).kind, code)
            assertEquals(TroubleKind.TooBig, of(code, 413).kind, code)
            assertEquals(TroubleKind.NoConnection, of(code, 503).kind, code)
            assertEquals(TroubleKind.NoConnection, of(code, 0, reached = false).kind, code)
            assertFalse(of(code, setting = "openBeyondWorkspaces").settingWouldOpen, code)
        }
    }

    @Test
    fun change7OldCodesAreUnknownCodes() {
        for (code in listOf("is_dir", "not_a_dir", "unreadable", "secret")) {
            assertEquals(TroubleKind.Other, of(code, 400).kind, code)
            assertEquals(TroubleKind.Other, of(code, 403).kind, code)
            assertEquals(TroubleKind.Gone, of(code, 404).kind, code)
            assertEquals(TroubleKind.AttachmentExpired, of(code, 410).kind, code)
            assertEquals(TroubleKind.TooBig, of(code, 413).kind, code)
            assertEquals(TroubleKind.NoConnection, of(code, 503).kind, code)
            assertTrue(of(code, 503).canRetry, code)
            assertEquals(TroubleKind.NoConnection, of(code, 0, reached = false).kind, code)
            assertFalse(of(code, 403).isActuallyFolder, code)
        }
    }

    @Test
    fun change7NewCodesGiveTheirTrouble() {
        val folder = of("folder_not_file", 400)
        assertEquals(TroubleKind.WrongKind, folder.kind)
        assertTrue(folder.isActuallyFolder)
        assertFalse(folder.canRetry)
        val file = of("file_not_folder", 400)
        assertEquals(TroubleKind.WrongKind, file.kind)
        assertFalse(file.isActuallyFolder)
        assertEquals(TroubleKind.Unreadable, of("opening_refused", 403).kind)
        assertFalse(of("opening_refused", 403).isActuallyFolder)
        // private_file alone now means credentials, whichever view refused.
        assertEquals(TroubleKind.HoldsSecrets, of("private_file", 403).kind)
        // Wrapped by the host, still found.
        val wrapped = troubleOf(RuntimeException("w", HostException(Refusal("m", 400, "folder_not_file", true))))
        assertTrue(wrapped.isActuallyFolder)
    }

    @Test
    fun oldSettingNameNoLongerOpens() {
        assertEquals("openBeyondWorkspaces", BROWSE_OUTSIDE_SETTING)
        assertFalse(of("beyond_workspaces", setting = "browseOutsideProjects").settingWouldOpen)
        assertFalse(of("no_dir", setting = "browseOutsideProjects").settingWouldOpen)
        assertEquals(TroubleKind.OutsideProjects, of("beyond_workspaces", setting = "browseOutsideProjects").kind)
    }

    @Test
    fun noRefusal() {
        val t = troubleOf(IllegalStateException("boom"))
        assertEquals(Trouble(TroubleKind.Other, true, "boom"), t)
        assertEquals(Trouble(TroubleKind.Other, true, ""), troubleOf(null))
        assertEquals(Trouble(TroubleKind.Other, true, ""), troubleOf(RuntimeException()))
        // A refusal wrapped as a cause is still found.
        assertEquals(TroubleKind.Gone, troubleOf(RuntimeException("wrap", HostException(Refusal("x", 404, null, true)))).kind)
    }

    @Test
    fun viewLimit() {
        assertTrue(Trouble(TroubleKind.TooBig, false, "", max = 33_554_432).isViewLimit)
        assertTrue(Trouble(TroubleKind.TooBig, false, "").isViewLimit)
        assertFalse(Trouble(TroubleKind.TooBig, false, "", max = 33_554_433).isViewLimit)
    }
}

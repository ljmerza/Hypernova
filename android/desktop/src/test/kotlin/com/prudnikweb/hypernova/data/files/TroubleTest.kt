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
            "outside_projects" to TroubleKind.OutsideProjects,
            "no_dir" to TroubleKind.OutsideProjects,
            "secret_file" to TroubleKind.HoldsSecrets,
            "secret" to TroubleKind.HoldsSecrets,
            "locked_folder" to TroubleKind.KeyPlace,
            "too_large" to TroubleKind.TooBig,
            "not_found" to TroubleKind.Gone,
            "attachment_gone" to TroubleKind.AttachmentExpired,
            "mac_privacy" to TroubleKind.MacBlocked,
            "unreadable" to TroubleKind.Unreadable,
            "not_a_dir" to TroubleKind.WrongKind,
            "is_dir" to TroubleKind.WrongKind,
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
        assertTrue(of("is_dir").isActuallyFolder)
        assertFalse(of("not_a_dir").isActuallyFolder)
        assertFalse(of("not_found").isActuallyFolder)
        assertTrue(of("outside_projects", setting = "browseOutsideProjects").settingWouldOpen)
        assertTrue(of("no_dir", setting = "browseOutsideProjects").settingWouldOpen)
        assertFalse(of("outside_projects", setting = "other").settingWouldOpen)
        assertFalse(of("outside_projects").settingWouldOpen)
        assertFalse(of("secret", setting = "browseOutsideProjects").settingWouldOpen)
        val t = troubleOf(HostException(Refusal("m", 413, "too_large", true, size = 10, max = 5, projectsRoot = "/r", viewOnly = true)))
        assertEquals(10L, t.size)
        assertEquals(5L, t.max)
        assertEquals("/r", t.projectsRoot)
        assertTrue(t.viewOnly)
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

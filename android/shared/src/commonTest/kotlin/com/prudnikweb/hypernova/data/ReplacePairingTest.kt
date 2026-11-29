// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scanning a code while paired: the same computer again, or another one to confirm (audit P12). */
class ReplaceEnrolmentTest {
    private val current = Enrolment(address = "http://10.0.2.2:47321", secret = "t", computerName = "MacBook Air", computerId = "m1", phoneId = "d1")

    private fun link(name: String) = EnrolUrl(address = "http://10.0.2.2:47321", passcode = "c", computerName = name)

    @Test fun theSameHostAgainIsNoReplacement() {
        assertFalse(swapsComputer(current, link("MacBook Air")))
        assertFalse(swapsComputer(current, link("macbook air")))
    }

    @Test fun anotherHostIs() {
        assertTrue(swapsComputer(current, link("vps-hel1")))
    }
}

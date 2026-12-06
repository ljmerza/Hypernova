package com.prudnikweb.hypernova.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplaceEnrolmentTest {
    private val current = Enrolment(address = "https://192.168.40.9:47323", secret = "k", computerName = "studio-tower", computerId = "c7", phoneId = "p3")

    private fun link(name: String) = EnrolUrl(address = "https://192.168.40.9:47323", passcode = "q", computerName = name)

    @Test fun theSameHostAgainIsNoReplacement() {
        assertFalse(swapsComputer(current, link("studio-tower")))
        assertFalse(swapsComputer(current, link("Studio-TOWER")))
    }

    @Test fun anotherHostIs() {
        assertTrue(swapsComputer(current, link("rack-b2")))
    }
}

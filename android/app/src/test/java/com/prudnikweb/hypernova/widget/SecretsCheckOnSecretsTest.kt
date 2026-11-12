package com.prudnikweb.hypernova.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The debug build's masking check (written in the sealed sandbox against a stand-in) run here against
 * the app's real `Secrets`: every case it holds must pass.
 */
class SecretsCheckOnSecretsTest {
    @Test fun everyCaseOfTheCheckPassesOnTheRealMasker() {
        val outcome = SecretsCheck.run()
        assertEquals(outcome.failures.joinToString("\n"), emptyList<String>(), outcome.failures)
        assertTrue("it checked something", outcome.cases > 100)
    }
}

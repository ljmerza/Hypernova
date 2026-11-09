// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.term

import com.prudnikweb.hypernova.data.term.controlCodeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The key bar's sticky Ctrl turns the next letter into its control code (data/term/TermKeys.kt). */
class KeyBarTest {
    @Test fun ctrlWithALetterIsItsControlCode() {
        assertEquals('\u0012', controlCodeOf('r'))
        assertEquals('\u0012', controlCodeOf('R'))
        assertEquals('\u0003', controlCodeOf('c'))
        assertEquals('\u001b', controlCodeOf('['))
        assertNull(controlCodeOf('1'))
        assertNull(controlCodeOf(' '))
    }
}

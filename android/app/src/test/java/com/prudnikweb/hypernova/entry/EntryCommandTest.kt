package com.prudnikweb.hypernova.entry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryCommandTest {
    private val pkg = "com.prudnikweb.hypernova"

    @Test
    fun theAliasInThisPackageIsACommand() {
        assertTrue(Commands.isCommand(ComponentForm(pkg, "com.prudnikweb.hypernova.AppCommands"), pkg))
    }

    @Test
    fun theAliasInAnotherPackageIsNot() {
        assertFalse(Commands.isCommand(ComponentForm("com.evil.app", "com.prudnikweb.hypernova.AppCommands"), pkg))
    }

    @Test
    fun theActivitysOwnClassIsNot() {
        assertFalse(Commands.isCommand(ComponentForm(pkg, "com.prudnikweb.hypernova.MainActivity"), pkg))
    }

    @Test
    fun noComponentIsNot() {
        assertFalse(Commands.isCommand(null, pkg))
    }

    @Test
    fun aClassNameThatOnlyLooksLikeTheAliasIsNot() {
        assertFalse(Commands.isCommand(ComponentForm(pkg, ".AppCommands"), pkg))
        assertFalse(Commands.isCommand(ComponentForm(pkg, "com.prudnikweb.hypernova.AppCommands2"), pkg))
    }

    @Test
    fun theFixedNamesKeepTheirValues() {
        assertEquals("com.prudnikweb.hypernova.AppCommands", Commands.ALIAS)
        assertEquals("com.prudnikweb.hypernova.OPEN_SESSION", EntryNames.ACTION_OPEN_SESSION)
        assertEquals("com.prudnikweb.hypernova.UPDATE", EntryNames.ACTION_UPDATE)
        assertEquals("com.prudnikweb.hypernova.SERVER_UPDATE", EntryNames.ACTION_SERVER_UPDATE)
        assertEquals("com.prudnikweb.hypernova.DISCONNECT", EntryNames.ACTION_DISCONNECT)
        assertEquals("session", EntryNames.EXTRA_SESSION)
        assertEquals("server", EntryNames.EXTRA_SERVER)
    }
}

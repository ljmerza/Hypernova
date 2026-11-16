package com.prudnikweb.hypernova.data.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** A stand-in keystore: what it holds under the alias, and which of its reads fail. */
private class FakeShelf(
    var held: Any? = null,
    var holdsFailures: Int = 0,
    var readFailures: Int = 0,
) : KeyShelf<String> {
    var holdsCalls = 0
    var readCalls = 0
    var made = 0
    var deleted = 0
    var written = 0
    var lastError: Exception? = null

    override fun holdsAlias(): Boolean {
        holdsCalls++
        if (holdsFailures > 0) {
            holdsFailures--
            throw IllegalStateException("keystore busy $holdsCalls").also { lastError = it }
        }
        return held != null
    }

    override fun read(): String? {
        readCalls++
        if (readFailures > 0) {
            readFailures--
            throw java.security.KeyStoreException("entry unreadable $readCalls").also { lastError = it }
        }
        return held as? String
    }

    override fun make(): String {
        made++
        written++
        held = "new key $made"
        return held as String
    }
}

class SeamDeviceKeyTest {
    private val waits = mutableListOf<Long>()
    private val sleep: (Long) -> Unit = { waits += it }

    @Test fun emptyKeystoreMakesOneKey() {
        val shelf = FakeShelf()
        assertEquals("new key 1", DeviceKeyLookup.ensure(shelf, sleep))
        assertEquals(1, shelf.made)
        assertEquals(emptyList<Long>(), waits)
    }

    @Test fun existingKeyIsReturnedAndNothingMade() {
        val shelf = FakeShelf(held = "old key")
        assertEquals("old key", DeviceKeyLookup.ensure(shelf, sleep))
        assertEquals(0, shelf.made)
        assertEquals(emptyList<Long>(), waits)
    }

    @Test fun readFailsOnceThenWorks() {
        val shelf = FakeShelf(held = "old key", readFailures = 1)
        assertEquals("old key", DeviceKeyLookup.ensure(shelf, sleep))
        assertEquals(0, shelf.made)
        assertEquals(2, shelf.readCalls)
        assertEquals(listOf(100L), waits)
    }

    @Test fun readFailsEveryTime() {
        val shelf = FakeShelf(held = "old key", readFailures = Int.MAX_VALUE)
        val e = assertThrows(DeviceKeyUnreadable::class.java) { DeviceKeyLookup.ensure(shelf, sleep) }
        assertTrue(e.message!!, e.message!!.startsWith("the phone's key couldn't be read"))
        assertSame(shelf.lastError, e.cause)
        assertTrue(e.message!!.contains("entry unreadable 3"))
        assertEquals(3, shelf.readCalls)
        assertEquals(0, shelf.made)
        assertEquals(0, shelf.deleted)
        assertEquals(0, shelf.written)
        assertEquals("old key", shelf.held)
    }

    @Test fun askingForTheAliasFailsEveryTime() {
        val shelf = FakeShelf(held = null, holdsFailures = Int.MAX_VALUE)
        val e = assertThrows(DeviceKeyUnreadable::class.java) { DeviceKeyLookup.ensure(shelf, sleep) }
        assertTrue(e.message!!.startsWith("the phone's key couldn't be read"))
        assertSame(shelf.lastError, e.cause)
        assertEquals(3, shelf.holdsCalls)
        assertEquals(0, shelf.made)
        assertEquals(0, shelf.written)
    }

    @Test fun askingForTheAliasFailsOnceThenSaysEmpty() {
        // Once the keystore clearly says it is empty, a key is made; never on the failed try.
        val shelf = FakeShelf(held = null, holdsFailures = 1)
        assertEquals("new key 1", DeviceKeyLookup.ensure(shelf, sleep))
        assertEquals(1, shelf.made)
        assertEquals(listOf(100L), waits)
    }

    @Test fun entryThatIsNotAKeyIsNeverReplaced() {
        val shelf = FakeShelf(held = 42) // something there, but not a private key with a certificate
        val e = assertThrows(DeviceKeyUnreadable::class.java) { DeviceKeyLookup.ensure(shelf, sleep) }
        assertTrue(e.message!!.startsWith("the phone's key couldn't be read"))
        assertNotNull(e.cause)
        assertEquals(3, shelf.readCalls)
        assertEquals(0, shelf.made)
        assertEquals(0, shelf.written)
        assertEquals(42, shelf.held)
    }

    @Test fun waitsAreAbout100Then300() {
        val shelf = FakeShelf(held = "old key", readFailures = Int.MAX_VALUE)
        assertThrows(DeviceKeyUnreadable::class.java) { DeviceKeyLookup.ensure(shelf, sleep) }
        assertEquals(listOf(100L, 300L), waits)
    }
}

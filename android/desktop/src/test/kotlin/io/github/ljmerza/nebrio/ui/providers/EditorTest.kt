package io.github.ljmerza.nebrio.ui.providers

import androidx.compose.runtime.snapshots.SnapshotMutableState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.CompletableDeferred
import io.github.ljmerza.nebrio.data.providers.Backend
import io.github.ljmerza.nebrio.data.providers.BackendDraft
import io.github.ljmerza.nebrio.data.providers.BackendKind
import io.github.ljmerza.nebrio.data.providers.BackendWords
import io.github.ljmerza.nebrio.data.providers.KeyCheck
import io.github.ljmerza.nebrio.data.providers.KeyCheckState
import io.github.ljmerza.nebrio.data.providers.ModelOffer
import io.github.ljmerza.nebrio.data.providers.ModelPicks
import io.github.ljmerza.nebrio.data.providers.ModelRole
import io.github.ljmerza.nebrio.data.providers.OfferedModel
import io.github.ljmerza.nebrio.data.providers.Reply
import io.github.ljmerza.nebrio.data.providers.SavedBackend
import io.github.ljmerza.nebrio.data.providers.Spend
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorRecorder {
    var loads = 0
    var offers = CompletableDeferred<List<ModelOffer>?>()
    val checks = mutableListOf<List<Any?>>()
    var checkReply = CompletableDeferred<Reply<KeyCheck>>()
    val saves = mutableListOf<Pair<String?, BackendDraft>>()
    var saveReply = CompletableDeferred<Reply<SavedBackend>>()
    val removes = mutableListOf<String>()
    var removeReply = CompletableDeferred<Reply<Unit>>()
    var sessions = 0
    val opened = mutableListOf<String>()
    val finished = mutableListOf<String>()

    fun host() = EditorHost(
        loadOffers = { loads++; offers.await() },
        check = { kind, address, key, id -> checks += listOf(kind, address, key, id); checkReply.await() },
        save = { id, draft -> saves += id to draft; saveReply.await() },
        remove = { removes += it; removeReply.await() },
        sessionsUsing = { sessions },
        openPage = { opened += it; true },
        finish = { finished += it },
    )
}

private const val SECRET = "sk-or-v1-0123456789abcdefSECRET"

/** What a platform bundle could hold: plain values, and snapshot states of them. */
private fun bundleable(v: Any): Boolean = when (v) {
    is SnapshotMutableState<*> -> v.value?.let(::bundleable) ?: true
    is String, is Boolean, is Number, is Char -> true
    is List<*> -> v.all { it == null || bundleable(it) }
    else -> false
}

class EditorTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var state: BackendEditorState
    private var backends by mutableStateOf(listOf<Backend>())

    private fun open(
        id: String?,
        kind: BackendKind,
        list: List<Backend> = emptyList(),
        rec: EditorRecorder = EditorRecorder(),
    ): EditorRecorder {
        backends = list
        rule.setContent {
            val s = rememberBackendEditor(id, kind, backends, rec.host())
            state = s
            BackendEditorPage(s, TestLook, Tall)
        }
        rule.waitForIdle()
        return rec
    }

    private fun field(label: String) = rule.onNode(hasContentDescription(label) and hasSetTextAction())
    private fun fieldText(label: String) =
        field(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
    private fun fieldError(label: String) =
        field(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)

    private fun type(label: String, text: String) {
        field(label).performTextReplacement(text)
        rule.waitForIdle()
    }

    private fun ComposeContentTestRule.button(text: String) =
        onNode(hasText(text) and hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

    private fun tap(text: String) {
        rule.button(text).tap()
        rule.waitForIdle()
    }

    private fun shown(text: String) = text in rule.texts()

    private fun storedOpenRouter(keyStored: Boolean = true) = openRouter(keyStored = keyStored, picks = ModelPicks(main = "anthropic/claude-sonnet-4"))

    private fun backendFrom(draft: BackendDraft, id: String = "new1", keyStored: Boolean = true) =
        Backend(id, draft.name, draft.kind, draft.address, keyStored, draft.picks, included = false)

    // ---- Titles and defaults ----

    @Test
    fun titles() {
        open("or", BackendKind.OpenRouter, listOf(included, storedOpenRouter()))
        assertEquals("Change My OpenRouter", state.title)
        // The live list renames it.
        backends = listOf(storedOpenRouter().copy(name = "Renamed"))
        rule.waitForIdle()
        assertEquals("Change Renamed", state.title)
        // Gone from the list: not existing.
        backends = emptyList()
        rule.waitForIdle()
        assertEquals("Connect OpenRouter", state.title)
        assertFalse(shown("Delete this provider"))
    }

    @Test
    fun titleForNewCompatible() {
        open(null, BackendKind.Compatible)
        assertEquals("Connect a service", state.title)
        assertTrue(shown(BackendWords.compatibleHelp))
        assertEquals("muted", rule.colourOf(BackendWords.compatibleHelp))
        assertEquals("", fieldText("Name"))
        assertEquals("", fieldText("Address"))
        assertTrue(shown("https://"))
        assertTrue(shown("Paste the key here"))
    }

    @Test
    fun newOpenRouterDefaults() {
        val rec = open(null, BackendKind.OpenRouter)
        assertEquals("Connect OpenRouter", state.title)
        assertEquals("OpenRouter", fieldText("Name"))
        assertEquals("https://openrouter.ai/api", fieldText("Address"))
        assertEquals("", fieldText("API key"))
        assertFalse(shown(BackendWords.compatibleHelp))
        assertFalse(shown("Delete this provider"))
        assertTrue(shown("vendor/model-name"))
        assertEquals(3, rule.texts().count { it == "Optional" })
        assertEquals(1, rec.loads)
        rule.assertPlainText()
    }

    @Test
    fun existingValues() {
        open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        assertEquals("My OpenRouter", fieldText("Name"))
        assertEquals("https://openrouter.ai/api", fieldText("Address"))
        assertEquals("anthropic/claude-sonnet-4", fieldText("Main model"))
        assertEquals("", fieldText("API key"))
        assertTrue(shown("Key stored"))
        assertTrue(shown("Already stored. Leave blank to keep it."))
        assertEquals("muted", rule.colourOf("Key stored"))
    }

    @Test
    fun nameLimitAndLineBreaks() {
        open(null, BackendKind.Compatible)
        type("Name", "a".repeat(50))
        assertEquals("a".repeat(40), fieldText("Name"))
        type("Name", "two\nlines\r\nhere")
        assertEquals("twolineshere", fieldText("Name"))
        type("Address", "https://x.example/\nv1")
        assertEquals("https://x.example/v1", fieldText("Address"))
        type("Main model", "a/b\n")
        assertEquals("a/b", fieldText("Main model"))
        type("API key", "abc\ndef")
        assertEquals("abcdef", state.key)
    }

    @Test
    fun clearTextWarning() {
        open(null, BackendKind.Compatible)
        type("Address", "http://api.example.com")
        assertEquals("warning", rule.colourOf(BackendWords.clearTextWarning))
        type("Address", "http://192.168.1.4:4000")
        assertFalse(shown(BackendWords.clearTextWarning))
        type("Address", "https://api.example.com")
        assertFalse(shown(BackendWords.clearTextWarning))
    }

    @Test
    fun clearTextWarningHiddenUnderAnAddressRefusal() {
        val rec = open(null, BackendKind.Compatible)
        type("Name", "Box")
        type("Address", "http://api.example.com")
        tap("Save")
        rec.saveReply.complete(Reply.Declined("address_not_safe", "Use https for that host."))
        rule.waitForIdle()
        assertTrue(shown("Use https for that host."))
        assertFalse(shown(BackendWords.clearTextWarning))
    }

    // ---- Test key ----

    @Test
    fun testKeyEnabling() {
        open(null, BackendKind.Compatible)
        rule.button("Test key").assertIsNotEnabled()
        assertEquals("faint", rule.colourOf("Test key"))
        type("Address", "https://x.example")
        rule.button("Test key").assertIsNotEnabled()
        type("API key", "   ")
        rule.button("Test key").assertIsNotEnabled()
        type("API key", "k")
        rule.button("Test key").assertIsEnabled()
        type("Address", "ftp://x.example")
        rule.button("Test key").assertIsNotEnabled()
    }

    @Test
    fun testKeyEnabledWithStoredKey() {
        open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        rule.button("Test key").assertIsEnabled()
    }

    @Test
    fun testKeyCallsWithTypedValuesAndShowsVerdict() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        type("Address", " https://openrouter.ai/api/ ")
        type("API key", SECRET)
        tap("Test key")
        assertEquals(listOf(listOf<Any?>(BackendKind.OpenRouter, " https://openrouter.ai/api/ ", SECRET, "or")), rec.checks)
        rule.onNode(hasText("Testing…") and hasClickAction()).assertIsNotEnabled()
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.Works, "", spend = Spend(4.2, null, null, null))))
        rule.waitForIdle()
        val words = "Key accepted, $4.20 remaining."
        assertEquals("accent", rule.colourOf(words))
        val node = rule.onNode(hasContentDescription("Key check: $words"), useUnmergedTree = true)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.button("Test key").assertIsEnabled()
        rule.assertNowhere(SECRET)
    }

    @Test
    fun verdictAtEveryState() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        val expected = listOf(
            Triple(KeyCheck(KeyCheckState.Works, ""), "Key accepted.", "accent"),
            Triple(KeyCheck(KeyCheckState.KeyRejected, ""), "That key was turned down.", "danger"),
            Triple(KeyCheck(KeyCheckState.NoCredit, ""), "Key accepted, but there's no credit left.", "warning"),
            Triple(KeyCheck(KeyCheckState.Throttled, ""), "Too many requests right now. Try again shortly.", "warning"),
            Triple(KeyCheck(KeyCheckState.WrongServer, ""), "A server answers there, but it doesn't speak Anthropic's API.", "warning"),
            Triple(KeyCheck(KeyCheckState.NoAnswer, ""), "No answer from that address.", "warning"),
            Triple(KeyCheck(KeyCheckState.KeyRejected, "Invalid key (401)."), "Invalid key (401).", "danger"),
        )
        expected.forEach { (check, words, colour) ->
            rec.checkReply = CompletableDeferred()
            tap("Test key")
            rec.checkReply.complete(Reply.Done(check))
            rule.waitForIdle()
            assertEquals(colour, rule.colourOf(words), check.state.name)
            val topUp = check.state == KeyCheckState.NoCredit
            assertEquals(topUp, shown("Top up"), check.state.name)
        }
        rec.checkReply = CompletableDeferred()
        tap("Test key")
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.NoCredit, "")))
        rule.waitForIdle()
        tap("Top up")
        assertEquals(listOf("https://openrouter.ai/settings/credits"), rec.opened)
    }

    @Test
    fun noTopUpForACompatibleWithoutCredit() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        tap("Test key")
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.NoCredit, "")))
        rule.waitForIdle()
        assertTrue(shown("Key accepted, but there's no credit left."))
        assertFalse(shown("Top up"))
    }

    @Test
    fun staleCheckDropped() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Test key")
        type("API key", "changed")
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.Works, "")))
        rule.waitForIdle()
        assertFalse(shown("Key accepted."))
        rule.button("Test key").assertIsEnabled()
        // And a change of address.
        rec.checkReply = CompletableDeferred()
        tap("Test key")
        type("Address", "https://openrouter.ai/api/v2")
        rec.checkReply.complete(Reply.Declined("address_wrong", "Bad address."))
        rule.waitForIdle()
        assertFalse(shown("Bad address."))
    }

    @Test
    fun checkRefusalUnderItsFieldAndTypingClears() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Test key")
        rec.checkReply.complete(Reply.Declined("key_shape_wrong", "That isn't an OpenRouter key."))
        rule.waitForIdle()
        assertEquals("danger", rule.colourOf("That isn't an OpenRouter key."))
        assertInOrder("API key", "That isn't an OpenRouter key.", "Test key")
        assertNotNull(fieldError("API key"))
        // Typing in the name clears nothing.
        type("Name", "Other name")
        assertTrue(shown("That isn't an OpenRouter key."))
        // Typing in the address doesn't clear the key's refusal.
        type("Address", "https://openrouter.ai/api/")
        assertTrue(shown("That isn't an OpenRouter key."))
        type("API key", "new")
        assertFalse(shown("That isn't an OpenRouter key."))
        assertNull(fieldError("API key"))

        // A verdict cleared by typing in the address or the key, not the name.
        rec.checkReply = CompletableDeferred()
        tap("Test key")
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.Works, "")))
        rule.waitForIdle()
        type("Name", "Third")
        assertTrue(shown("Key accepted."))
        type("Address", "https://openrouter.ai/api")
        assertFalse(shown("Key accepted."))

        rec.checkReply = CompletableDeferred()
        tap("Test key")
        rec.checkReply.complete(Reply.Declined("address_wrong", "Unknown host."))
        rule.waitForIdle()
        assertInOrder("Address", "Unknown host.", "API key")
        assertNotNull(fieldError("Address"))
        type("API key", "other")
        assertTrue(shown("Unknown host."))
        type("Address", "https://openrouter.ai/api/v1")
        assertFalse(shown("Unknown host."))

        rec.checkReply = CompletableDeferred()
        tap("Test key")
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.Works, "")))
        rule.waitForIdle()
        type("API key", "other2")
        assertFalse(shown("Key accepted."))
    }

    private fun assertInOrder(vararg words: String) {
        val all = rule.texts()
        var at = -1
        words.forEach { w ->
            val i = all.withIndex().indexOfFirst { (idx, t) -> idx > at && t == w }
            assertTrue(i > at, "\"$w\" out of order in $all")
            at = i
        }
    }

    // ---- Save ----

    @Test
    fun saveBlockedByEachProblemInOrder() {
        val rec = open(null, BackendKind.OpenRouter)
        type("Name", "")
        type("Address", "")
        rule.button("Save").assertIsEnabled()
        assertFalse(shown("Give this a name."))
        tap("Save")
        assertEquals("danger", rule.colourOf("Give this a name."))
        rule.button("Save").assertIsNotEnabled()
        assertNotNull(fieldError("Name"))
        assertNotNull(fieldError("Address"))
        assertNotNull(fieldError("API key"))
        type("Name", "Mine")
        assertTrue(shown("Enter an address starting with https://."))
        assertFalse(shown("Give this a name."))
        assertNull(fieldError("Name"))
        type("Address", "https://openrouter.ai/api")
        assertTrue(shown("Enter an API key."))
        rule.button("Save").assertIsNotEnabled()
        type("API key", SECRET)
        assertFalse(shown("Enter an API key."))
        rule.button("Save").assertIsEnabled()
        assertTrue(rec.saves.isEmpty())
        tap("Save")
        assertEquals(1, rec.saves.size)
        assertEquals(SECRET, rec.saves[0].second.key)
        rule.onNode(hasText("Saving…") and hasClickAction()).assertIsNotEnabled()
        rule.assertNowhere(SECRET)
    }

    @Test
    fun saveSendsNullKeyWhenBlankAndValuesAsTyped() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        type("Name", " Spaced name ")
        type("Main model", " a/b ")
        type("Haiku stand-in", "c/d")
        type("API key", "   ")
        tap("Save")
        val (id, draft) = rec.saves.single()
        assertEquals("lite", id)
        assertNull(draft.key)
        assertEquals(" Spaced name ", draft.name)
        assertEquals("http://192.168.1.4:4000", draft.address)
        assertEquals(ModelPicks(main = " a/b ", haiku = "c/d"), draft.picks)
        assertEquals(BackendKind.Compatible, draft.kind)
    }

    @Test
    fun verdictThatClosesWithItsNote() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Save")
        val draft = rec.saves.single().second
        rec.saveReply.complete(Reply.Done(SavedBackend(backendFrom(draft, "or"), KeyCheck(KeyCheckState.Works, ""), false)))
        rule.waitForIdle()
        assertEquals(listOf("Done. Key accepted."), rec.finished)
    }

    @Test
    fun plainDoneWithoutWords() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Save")
        val draft = rec.saves.single().second
        rec.saveReply.complete(Reply.Done(SavedBackend(backendFrom(draft, "or"), null, false)))
        rule.waitForIdle()
        assertEquals(listOf("Done."), rec.finished)
    }

    @Test
    fun freshKeyWordsInTheNote() {
        val rec = open(null, BackendKind.OpenRouter)
        type("API key", SECRET)
        tap("Save")
        assertNull(rec.saves.single().first)
        val draft = rec.saves.single().second
        val saved = backendFrom(draft).copy(spend = Spend(5.0, null, null, null))
        rec.saveReply.complete(Reply.Done(SavedBackend(saved, null, false)))
        rule.waitForIdle()
        assertEquals(listOf("Done. Key accepted, $5.00 remaining."), rec.finished)
        assertEquals("", state.key)
    }

    @Test
    fun verdictThatKeepsItOpen() {
        val rec = open(null, BackendKind.OpenRouter)
        type("API key", SECRET)
        tap("Save")
        val draft = rec.saves.single().second
        rec.saveReply.complete(Reply.Done(SavedBackend(backendFrom(draft), KeyCheck(KeyCheckState.KeyRejected, ""), false)))
        rule.waitForIdle()
        assertTrue(rec.finished.isEmpty())
        assertEquals("danger", rule.colourOf("That key was turned down."))
        assertEquals("", state.key, "a successful save clears the field")
        // Further saves edit the saved one.
        backends = listOf(backendFrom(draft))
        rule.waitForIdle()
        assertEquals("Change OpenRouter", state.title)
        rec.saveReply = CompletableDeferred()
        tap("Save")
        assertEquals("new1", rec.saves[1].first)
        rule.assertNowhere(SECRET)
    }

    @Test
    fun removedKeyKeepsItOpen() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        type("Address", "https://other.example/api")
        tap("Save")
        val draft = rec.saves.single().second
        val saved = backendFrom(draft, "or", keyStored = false)
        backends = listOf(saved)
        rec.saveReply.complete(Reply.Done(SavedBackend(saved, null, keyRemoved = true)))
        rule.waitForIdle()
        assertTrue(rec.finished.isEmpty())
        assertEquals("warning", rule.colourOf(BackendWords.removedKey))
        field("API key").assertIsFocused()
        assertNotNull(fieldError("API key"))
        assertFalse(shown("Key stored"))
        assertTrue(shown("Paste the key here"))
    }

    @Test
    fun removedKeyHidesKeyStoredEvenIfListLags() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Save")
        val draft = rec.saves.single().second
        rec.saveReply.complete(Reply.Done(SavedBackend(backendFrom(draft, "or"), null, keyRemoved = true)))
        rule.waitForIdle()
        assertFalse(shown("Key stored"))
        assertFalse(shown("Already stored. Leave blank to keep it."))
    }

    @Test
    fun typingANewKeyClearsTheRemovedKeyState() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        type("Address", "https://other.example/api")
        tap("Save")
        val draft = rec.saves.single().second
        val saved = backendFrom(draft, "or", keyStored = false)
        backends = listOf(saved)
        rec.saveReply.complete(Reply.Done(SavedBackend(saved, null, keyRemoved = true)))
        rule.waitForIdle()
        assertTrue(shown(BackendWords.removedKey))
        assertNotNull(fieldError("API key"))

        // The first typed character ends it.
        type("API key", "s")
        assertFalse(state.keyRemoved)
        assertFalse(shown(BackendWords.removedKey))
        assertNull(fieldError("API key"))
        // Emptied again: still the ordinary placeholder, not the removed-key state.
        // (The field is in error again here only because Save was pressed and a key is now needed.)
        type("API key", "")
        assertFalse(shown(BackendWords.removedKey))
        assertEquals(BackendWords.keyMissing, fieldError("API key"))
        assertTrue(shown("Paste the key here"))
        assertFalse(shown("Key stored"))

        // A later save that removes a key again brings it back.
        type("API key", SECRET)
        rec.saveReply = CompletableDeferred()
        tap("Save")
        assertEquals(2, rec.saves.size)
        rec.saveReply.complete(Reply.Done(SavedBackend(saved, null, keyRemoved = true)))
        rule.waitForIdle()
        assertTrue(state.keyRemoved)
        assertEquals("warning", rule.colourOf(BackendWords.removedKey))
        assertNotNull(fieldError("API key"))
        field("API key").assertIsFocused()
        rule.assertNowhere(SECRET)
    }

    @Test
    fun typingAfterRemovalKeepsKeyStoredHiddenEvenIfListLags() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Save")
        val draft = rec.saves.single().second
        rec.saveReply.complete(Reply.Done(SavedBackend(backendFrom(draft, "or"), null, keyRemoved = true)))
        rule.waitForIdle()
        type("API key", "s")
        type("API key", "")
        assertFalse(shown(BackendWords.removedKey))
        assertNull(fieldError("API key"))
        assertFalse(shown("Key stored"))
        assertTrue(shown("Paste the key here"))
        assertFalse(shown("Already stored. Leave blank to keep it."))
    }

    @Test
    fun saveRefusalUnderEachField() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        val cases = listOf(
            Triple("handle_wrong", "Name", "API key"),
            Triple("endpoint_missing", "Address", "API key"),
            Triple("key_shape_wrong", "API key", "Test key"),
        )
        cases.forEach { (code, label, next) ->
            rec.saveReply = CompletableDeferred()
            tap("Save")
            val msg = "Refused: $code."
            rec.saveReply.complete(Reply.Declined(code, msg))
            rule.waitForIdle()
            assertEquals("danger", rule.colourOf(msg))
            assertInOrder(label, msg, next)
            assertNotNull(fieldError(label), code)
            rule.button("Save").assertIsEnabled()
        }
        rec.saveReply = CompletableDeferred()
        tap("Save")
        rec.saveReply.complete(Reply.Declined("server_busy", "Try again later."))
        rule.waitForIdle()
        assertEquals("danger", rule.colourOf("Try again later."))
        assertInOrder("Haiku stand-in", "Try again later.", "Save")
        assertFalse(shown("Refused: key_shape_wrong."), "a new save clears refusals")
        assertTrue(rec.finished.isEmpty())
    }

    @Test
    fun oldRefusalCodesGoAboveSaveLikeAnyUnknownCode() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        listOf("bad_name", "bad_url", "insecure_url").forEach { code ->
            rec.saveReply = CompletableDeferred()
            tap("Save")
            val msg = "Old code: $code."
            rec.saveReply.complete(Reply.Declined(code, msg))
            rule.waitForIdle()
            assertEquals("danger", rule.colourOf(msg))
            assertInOrder("Haiku stand-in", msg, "Save")
            assertNull(fieldError("Name"), code)
            assertNull(fieldError("Address"), code)
            assertNull(fieldError("API key"), code)
        }
    }

    @Test
    fun oldInsecureCodeDoesNotHideTheClearTextWarning() {
        val rec = open(null, BackendKind.Compatible)
        type("Name", "Box")
        type("Address", "http://api.example.com")
        tap("Save")
        rec.saveReply.complete(Reply.Declined("insecure_url", "Use https for that host."))
        rule.waitForIdle()
        assertTrue(shown("Use https for that host."))
        assertTrue(shown(BackendWords.clearTextWarning))
        assertNull(fieldError("Address"))
    }

    @Test
    fun oldAddressCodeFromAKeyCheckIsNotUnderTheAddress() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Test key")
        rec.checkReply.complete(Reply.Declined("bad_url", "Unknown host."))
        rule.waitForIdle()
        assertTrue(shown("Unknown host."))
        assertNull(fieldError("Address"))
        // Typing in the address doesn't clear a refusal that isn't the address's.
        type("Address", "https://openrouter.ai/api/v1")
        assertTrue(shown("Unknown host."))
    }

    @Test
    fun wireLastOldCodesGoAboveSaveLikeAnyUnknownCode() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        listOf("missing_url", "bad_key_format").forEach { code ->
            rec.saveReply = CompletableDeferred()
            tap("Save")
            val msg = "Old code: $code."
            rec.saveReply.complete(Reply.Declined(code, msg))
            rule.waitForIdle()
            assertEquals("danger", rule.colourOf(msg))
            assertInOrder("Haiku stand-in", msg, "Save")
            assertNull(fieldError("Address"), code)
            assertNull(fieldError("API key"), code)
        }
    }

    @Test
    fun oldKeyCodeFromAKeyCheckIsNotUnderTheKey() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Test key")
        rec.checkReply.complete(Reply.Declined("bad_key_format", "Odd characters."))
        rule.waitForIdle()
        assertTrue(shown("Odd characters."))
        assertNull(fieldError("API key"))
        // Typing in the key doesn't clear a refusal that isn't the key's.
        type("API key", "new")
        assertTrue(shown("Odd characters."))
    }

    @Test
    fun newMissingAddressCodeFromAKeyCheckGoesUnderTheAddress() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        tap("Test key")
        rec.checkReply.complete(Reply.Declined("endpoint_missing", "No address given."))
        rule.waitForIdle()
        assertEquals("danger", rule.colourOf("No address given."))
        assertInOrder("Address", "No address given.", "API key")
        assertNotNull(fieldError("Address"))
        type("Address", "https://openrouter.ai/api/v1")
        assertFalse(shown("No address given."))
        assertNull(fieldError("Address"))
    }

    // ---- Models ----

    private val offer = ModelOffer(
        "or",
        listOf(
            OfferedModel("anthropic/claude-sonnet-4", null, "Claude Sonnet 4"),
            OfferedModel("openai/gpt-5", null, "GPT-5"),
            OfferedModel("qwen/qwen3-coder", null, "qwen/qwen3-coder"),
            OfferedModel(null, "opus", "Opus"),
        ),
    )

    @Test
    fun chooseShownOnlyWithChoices() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        assertFalse(shown("Choose"))
        rec.offers.complete(listOf(offer))
        rule.waitForIdle()
        assertFalse(shown("Choose"), "a compatible provider doesn't borrow another's list")
        tap("Test key")
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.Works, "", models = listOf("local/llama"))))
        rule.waitForIdle()
        assertEquals(4, rule.onAllNodes(hasText("Choose") and hasClickAction()).fetchSemanticsNodes().size)
        rule.onNode(hasContentDescription("Choose Sonnet stand-in from the list") and hasClickAction()).assertExists()
    }

    @Test
    fun failedOffersMeanNone() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        rec.offers.complete(null)
        rule.waitForIdle()
        assertFalse(shown("Choose"))
        assertFalse(state.loadingOffers)
        assertEquals(1, rec.loads)
    }

    @Test
    fun modelListOpensInPlaceFiltersAndFills() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        rec.offers.complete(listOf(offer))
        rule.waitForIdle()
        type("Name", "Typed name")
        type("API key", SECRET)
        type("Haiku stand-in", "keep/me")
        rule.onNode(hasContentDescription("Choose Opus stand-in from the list") and hasClickAction()).tap()
        rule.waitForIdle()
        assertEquals(ModelRole.Opus, state.pickingFor)
        assertFalse(shown("Name"), "the list replaces the form")
        assertTrue(shown("My OpenRouter's models"), "the existing backend's name comes first")
        assertTrue(shown("Not listed? Go back and type its id in the field."))
        assertTrue(shown("Filter by name or id"))
        assertEquals("ink", rule.colourOf("Claude Sonnet 4"))
        assertEquals("faint", rule.colourOf("anthropic/claude-sonnet-4"))
        assertEquals("ink", rule.colourOf("qwen/qwen3-coder"))
        assertFalse(shown("Opus"))
        // Filter by name, by id, ignoring case and spaces.
        type("Filter by name or id", "  gpt ")
        assertTrue(shown("GPT-5"))
        assertFalse(shown("Claude Sonnet 4"))
        type("Filter by name or id", "QWEN3")
        assertTrue(shown("qwen/qwen3-coder"))
        assertFalse(shown("GPT-5"))
        type("Filter by name or id", "zzz")
        assertEquals("faint", rule.colourOf("Nothing matches \"zzz\"."))
        type("Filter by name or id", "anthropic/")
        rule.onNode(hasText("Claude Sonnet 4") and hasClickAction()).tap()
        rule.waitForIdle()
        assertNull(state.pickingFor)
        assertEquals("anthropic/claude-sonnet-4", fieldText("Opus stand-in"))
        assertEquals("Typed name", fieldText("Name"))
        assertEquals("keep/me", fieldText("Haiku stand-in"))
        assertEquals(SECRET, state.key)
        rule.assertNowhere(SECRET)
    }

    @Test
    fun backToTheFormAndClosePicker() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        rec.offers.complete(listOf(offer))
        rule.waitForIdle()
        type("Main model", "typed/main")
        rule.onNode(hasContentDescription("Choose Main model from the list") and hasClickAction()).tap()
        rule.waitForIdle()
        assertEquals("My OpenRouter's models", rule.texts().first { it.endsWith("'s models") })
        tap("Back to the form")
        assertNull(state.pickingFor)
        assertEquals("typed/main", fieldText("Main model"))
        rule.onNode(hasContentDescription("Choose Haiku stand-in from the list") and hasClickAction()).tap()
        rule.waitForIdle()
        assertEquals(ModelRole.Haiku, state.pickingFor)
        rule.runOnIdle { state.closePicker() }
        rule.waitForIdle()
        assertNull(state.pickingFor)
        assertTrue(shown("Name"))
    }

    @Test
    fun pickerHeadingFallsBackToTheKindWord() {
        val rec = open(null, BackendKind.Compatible)
        type("Name", "")
        type("Address", "https://x.example")
        type("API key", "k")
        tap("Test key")
        rec.checkReply.complete(Reply.Done(KeyCheck(KeyCheckState.Works, "", models = listOf("m/1"))))
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Choose Main model from the list") and hasClickAction()).tap()
        rule.waitForIdle()
        assertTrue(shown("Compatible endpoint's models"))
        // Still loading offers, but a checked model is there to show.
        assertTrue(shown("m/1"))
        assertFalse(shown("Loading the list…"))
    }

    // ---- Delete ----

    @Test
    fun deleteConfirmationKeepAndRemove() {
        val rec = open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        rec.sessions = 1
        assertEquals("danger", rule.colourOf("Delete this provider"))
        tap("Delete this provider")
        assertFalse(shown("Delete this provider"))
        assertEquals("ink", rule.colourOf("Remove My OpenRouter?"))
        assertEquals("muted", rule.colourOf("1 session uses this. It will stop until you move it to another provider."))
        assertEquals("danger", rule.colourOf("Remove"))
        assertEquals("muted", rule.colourOf("Keep it"))
        tap("Keep it")
        assertTrue(shown("Delete this provider"))
        rec.sessions = 4
        tap("Delete this provider")
        assertTrue(shown("4 sessions use this. They will stop until you move them to another provider."))
        tap("Remove")
        assertEquals(listOf("or"), rec.removes)
        rule.onNode(hasText("Removing…") and hasClickAction()).assertIsNotEnabled()
        rec.removeReply.complete(Reply.Done(Unit))
        rule.waitForIdle()
        assertEquals(listOf("Removed."), rec.finished)
    }

    @Test
    fun deleteWithNoSessionsAndRefused() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        tap("Delete this provider")
        assertTrue(shown("Running sessions keep using it until they end."))
        tap("Remove")
        rec.removeReply.complete(Reply.Declined("in_use", "It's the default provider."))
        rule.waitForIdle()
        assertFalse(shown("Remove LiteLLM box?"))
        assertTrue(shown("Delete this provider"))
        assertEquals("danger", rule.colourOf("It's the default provider."))
        assertInOrder("It's the default provider.", "Save")
        assertTrue(rec.finished.isEmpty())
    }

    @Test
    fun blankRefusalShowsNothingButStillCounts() {
        val rec = open("lite", BackendKind.Compatible, listOf(compatible()))
        type("Name", "")
        tap("Save")
        assertTrue(shown("Give this a name."))
        type("Name", "x")
        tap("Delete this provider")
        tap("Remove")
        rec.removeReply.complete(Reply.Declined(null, ""))
        rule.waitForIdle()
        type("Name", "")
        assertFalse(shown("Give this a name."), "the blank refusal takes the place of the form problem")
    }

    @Test
    fun noDeleteForIncluded() {
        open("claude", BackendKind.Subscription, listOf(included))
        assertFalse(shown("Delete this provider"))
    }

    // ---- The key ----

    @Test
    fun keyIsNeverShown() {
        open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        type("API key", SECRET)
        rule.assertNowhere(SECRET)
        rule.assertNowhere("SECRET")
        val node = field("API key").fetchSemanticsNode()
        assertTrue(node.config.contains(SemanticsProperties.Password))
        assertFalse(state.toString().contains(SECRET))
        rule.assertPlainText()
    }

    @Test
    fun keyTypedAtTheCursorBuildsTheKey() {
        open("or", BackendKind.OpenRouter, listOf(storedOpenRouter()))
        type("API key", "sk-")
        field("API key").performTextInput("abc")
        rule.waitForIdle()
        assertEquals("sk-abc", state.key)
        assertEquals("\u2022".repeat(6), fieldText("API key"))
        rule.assertNowhere("abc")
        field("API key").performTextClearance()
        rule.waitForIdle()
        assertEquals("", state.key)
    }

    @Test
    fun keyIsNotSaved() {
        val rec = EditorRecorder()
        backends = listOf(storedOpenRouter())
        var restored: Map<String, List<Any?>>? = null
        var showing by mutableStateOf(true)
        var registry: SaveableStateRegistry? = null
        rule.setContent {
            if (showing) {
                val r = remember { SaveableStateRegistry(restored, ::bundleable) }
                registry = r
                CompositionLocalProvider(LocalSaveableStateRegistry provides r) {
                    val s = rememberBackendEditor("or", BackendKind.OpenRouter, backends, rec.host())
                    state = s
                    BackendEditorPage(s, TestLook, Tall)
                }
            }
        }
        rule.waitForIdle()
        type("Name", "Kept name")
        type("Address", "https://kept.example")
        type("Sonnet stand-in", "kept/model")
        type("API key", SECRET)
        rule.runOnIdle {
            restored = registry!!.performSave()
            showing = false
        }
        rule.waitForIdle()
        rule.runOnIdle { showing = true }
        rule.waitForIdle()
        assertFalse(restored.toString().contains(SECRET), "the key went into saved state")
        assertTrue(restored.toString().contains("Kept name"))
        assertEquals("Kept name", fieldText("Name"))
        assertEquals("https://kept.example", fieldText("Address"))
        assertEquals("kept/model", fieldText("Sonnet stand-in"))
        assertEquals("", state.key)
        assertEquals("", fieldText("API key"))
    }
}

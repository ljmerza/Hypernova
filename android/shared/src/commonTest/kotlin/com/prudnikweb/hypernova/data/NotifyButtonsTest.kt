package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.NotifyButtons.Button
import com.prudnikweb.hypernova.data.NotifyButtons.Press
import com.prudnikweb.hypernova.data.NotifyButtons.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The answers on a "needs you" notification (owner, 2026-11-09), by kind. */
class NotifyButtonsTest {
    private val open = listOf(Button(Press.Open, Word.Open))

    private fun ask(kind: String, questions: List<Question> = emptyList()) = WApproval(
        id = "a1", sessionId = "s1", createdAt = 0L, expiresAt = null, kind = kind, toolName = "Bash", summary = "Bash: ls",
        input = mapOf("command" to "ls"), reason = null, canAlways = false, questions = questions, plan = null,
    )

    private fun q(vararg labels: String, multi: Boolean = false) = Question("Which?", "Pick", multi, labels.map { Question.Option(it, null) })

    private fun menu(vararg labels: String, shownAt: Long? = 5L, permission: TermMenu.Permission? = null, more: Boolean = false, submit: Int? = null, checked: Boolean? = null) =
        TermMenu("m1", "Which?", emptyList(), labels.map { TermMenu.Option(it, null, false, checked) }, 0, more, true, null, permission, null, submit, shownAt)

    @Test fun aToolsAskKeepsItsOwnDenyAndAllow() = assertNull(NotifyButtons.forApproval(ask("tool")))

    @Test fun aPlanHasKeepPlanningThenApprove() = assertEquals(
        listOf(Button(Press.Plan(false), Word.KeepPlanning), Button(Press.Plan(true), Word.ApprovePlan)),
        NotifyButtons.forApproval(ask("plan")),
    )

    @Test fun aSinglePickOfThreeOrFewerIsAButtonEachInItsOwnWords() = assertEquals(
        listOf(Button(Press.Pick("Which?", "Semver"), label = "Semver"), Button(Press.Pick("Which?", "CalVer"), label = "CalVer")),
        NotifyButtons.forApproval(ask("question", listOf(q("Semver", "CalVer")))),
    )

    @Test fun anythingElseOpens() {
        assertEquals(open, NotifyButtons.forApproval(ask("question", listOf(q("a", "b", "c", "d")))))
        assertEquals(open, NotifyButtons.forApproval(ask("question", listOf(q("a", "b", multi = true)))))
        assertEquals(open, NotifyButtons.forApproval(ask("question", listOf(q("a", "b"), q("c", "d")))))
        assertEquals(open, NotifyButtons.forApproval(ask("question", emptyList())))
    }

    @Test fun choicesAreButtonsOnlyWhenTheyCanBeToldApartAndShowAsTheyAre() {
        assertTrue(NotifyButtons.choosable(listOf("Yes, and auto-accept edits", "Yes, manually approve edits", "No, keep planning")))
        assertFalse("alike in their first 12 characters", NotifyButtons.choosable(listOf("Release from main", "Release from a tag")))
        assertFalse("case aside", NotifyButtons.choosable(listOf("Semver", "semver")))
        assertFalse(NotifyButtons.choosable(listOf("Semver", " ")))
        assertFalse("two lines", NotifyButtons.choosable(listOf("Semver", "Cal\nVer")))
        assertFalse("hidden characters", NotifyButtons.choosable(listOf("Semver", "Cal‮reV")))
        assertFalse("a secret would be masked", NotifyButtons.choosable(listOf("Semver", "Use sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789")))
        assertFalse(NotifyButtons.choosable(emptyList()))
    }

    private val perm = TermMenu.Permission("Bash command", "npm test", "Do you want to proceed?")

    @Test fun aPermissionDialogHasNoAndYesBesideItsWholeCommand() {
        val m = menu("Yes", "Yes, and don’t ask again", "No", permission = perm)
        assertEquals(
            listOf(Button(Press.Menu("m1", 2, 5L), Word.No), Button(Press.Menu("m1", 0, 5L), Word.Yes)),
            NotifyButtons.forMenu(m, 240, 4),
        )
        val long = m.copy(permission = perm.copy(command = "x".repeat(241)))
        assertEquals(listOf(Button(Press.Menu("m1", 2, 5L), Word.No)), NotifyButtons.forMenu(long, 240, 4))
        val lines = m.copy(permission = perm.copy(command = "a\nb\nc\nd\ne"))
        assertEquals(listOf(Button(Press.Menu("m1", 2, 5L), Word.No)), NotifyButtons.forMenu(lines, 240, 4))
        val none = m.copy(permission = perm.copy(command = null))
        assertEquals(listOf(Button(Press.Menu("m1", 2, 5L), Word.No)), NotifyButtons.forMenu(none, 240, 4))
    }

    @Test fun aTerminalMenuOfThreeOrFewerChoicesIsAButtonEach_itsAsidesLeftOut() {
        assertEquals(
            listOf(Button(Press.Menu("m1", 0, null), label = "Semver"), Button(Press.Menu("m1", 1, null), label = "CalVer")),
            NotifyButtons.forMenu(menu("Semver", "CalVer", "Type something.", "Chat about this", shownAt = null), 240, 4),
        )
        assertEquals(open, NotifyButtons.forMenu(menu("a", "b", "c", "d"), 240, 4))
        assertEquals("it scrolls past the screen", open, NotifyButtons.forMenu(menu("a", "b", more = true), 240, 4))
        assertEquals("a checklist", open, NotifyButtons.forMenu(menu("a", "b", "Submit", submit = 2, checked = false), 240, 4))
    }
}

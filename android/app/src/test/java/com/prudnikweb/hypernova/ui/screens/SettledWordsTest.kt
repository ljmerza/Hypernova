package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.HubMessage
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Posts
import com.prudnikweb.hypernova.data.Settlement
import com.prudnikweb.hypernova.data.Decided
import com.prudnikweb.hypernova.data.PostRecord
import com.prudnikweb.hypernova.ui.session.TranscriptPost
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A settled ask in the server's words (wire rename, batch wire-last): `permit.settled`'s `actor` is `computer`,
 * `tty` or `timed_out` and its `verdict` `unclear` where the original said `mac`, `terminal`, `timeout` and
 * `unknown`. The message, read as the live hub reads it, settles the chat's card the way the old words did.
 */
@RunWith(RobolectricTestRunner::class)
class SettledWordsTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private companion object {
        const val CHAT = "c0ffee00-0000-4000-8000-00000000c0de"
    }

    @Before fun setUp() = resetPrefs()

    private fun card(verdict: String, actor: String): Post.Permit {
        val m = HubMessage.read(JSONObject().put("topic", "permit.settled").put("ref", "ap-1").put("chatRef", CHAT).put("verdict", verdict).put("actor", actor))
        val r = m as HubMessage.ApprovalResolved
        val events = listOf(PostRecord.Permit("e-1", 6_000, "ap-1", "Bash: ls", null))
        val items = Posts.assemble(events, emptyMap(), mapOf("ap-1" to Decided(r.decision, r.by)), emptyMap(), CHAT, "/home/me/app", 100_000, active = false)
        return items.filterIsInstance<Post.Permit>().single()
    }

    @Test fun eachActorAndVerdictSettlesTheCardAsBefore() {
        assertEquals(Settlement.RepliedOnComputer, card("unclear", "tty").settled)
        // A timeout that hands the ask back to the terminal's dialog: answered there, as with the old words.
        assertEquals(Settlement.RepliedOnComputer, card("unclear", "timed_out").settled)
        assertEquals(Settlement.Lapsed, card("refuse", "timed_out").settled)
        assertEquals(Settlement.Granted, card("grant", "computer").settled)
    }

    @Test fun anAnswerAtTheComputerSaysWhereOnTheFoldedCard() {
        val item = card("grant", "computer")
        rule.setContent {
            Harness(spy) { TranscriptPost(DemoStation(), CHAT, item, Modifier.fillMaxWidth().padding(20.dp)) }
        }
        rule.waitForIdle()
        val said = str(com.prudnikweb.hypernova.R.string.permitted) + " " + str(com.prudnikweb.hypernova.R.string.by_computer)
        rule.onNodeWithText(said, substring = true, useUnmergedTree = true).assertExists()
    }
}

package com.prudnikweb.hypernova.ui.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.share.ShareChoices
import com.prudnikweb.hypernova.data.share.ShareSession

/** Room left under the list's last row, above the system bar. */
internal val ShareListTail = 96.dp

@Composable
fun ShareDestinations(
    look: ShareLook, words: ShareWords, choices: ShareChoices,
    onSession: (String) -> Unit, onProject: (String?) -> Unit,
    sessionBadge: @Composable (ShareSession) -> Unit,
    bottom: Dp, modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag(ShareTags.DESTINATIONS),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = bottom + ShareListTail),
    ) {
        item(contentType = "new") {
            ShareRow(look, onClick = { onProject(null) }, modifier = Modifier.testTag(ShareTags.NEW_SESSION), outline = look.accent) {
                SharePlusGlyph(look.accent)
                Column(Modifier.weight(1f)) {
                    ShareText(words.newSession, look.strong, look.ink)
                    ShareText(words.newSessionDetail, look.small, look.muted)
                }
            }
        }

        if (choices.sessions.isNotEmpty()) {
            item(contentType = "heading") {
                ShareHeading(look, words.recent, Modifier.testTag(ShareTags.RECENT_HEADING))
            }
            // No keys: ids come from the server and a repeated one must not crash the list.
            items(choices.sessions, contentType = { "session" }) { session ->
                ShareRow(look, onClick = { onSession(session.id) }, modifier = Modifier.testTag(ShareTags.session(session.id))) {
                    Column(Modifier.weight(1f)) {
                        ShareText(session.name, look.strong, look.ink)
                        ShareText(session.project, look.small, look.muted)
                    }
                    sessionBadge(session)
                }
            }
        }

        if (choices.projects.isNotEmpty()) {
            item(contentType = "heading") {
                ShareHeading(look, words.projects, Modifier.testTag(ShareTags.PROJECTS_HEADING))
            }
            items(choices.projects, contentType = { "project" }) { project ->
                ShareRow(look, onClick = { onProject(project.path) }, modifier = Modifier.testTag(ShareTags.project(project.path))) {
                    ShareFolderGlyph(look.muted)
                    ShareText(project.name, look.strong, look.ink, Modifier.weight(1f))
                    ShareText(words.sessions(project.sessionCount), look.small, look.muted)
                }
            }
        }

        if (choices.sessions.isEmpty() && choices.projects.isEmpty()) {
            item(contentType = "empty") {
                ShareText(
                    words.noSessions, look.small, look.dim,
                    Modifier.testTag(ShareTags.NO_SESSIONS).fillMaxWidth().padding(vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun ShareHeading(look: ShareLook, text: String, modifier: Modifier = Modifier) {
    ShareText(
        text, look.strong, look.muted,
        modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() },
    )
}

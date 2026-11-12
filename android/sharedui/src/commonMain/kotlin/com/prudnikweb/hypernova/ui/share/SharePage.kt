package com.prudnikweb.hypernova.ui.share

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.share.ShareChoices
import com.prudnikweb.hypernova.data.share.ShareSession

/** The share screen: the title, then nothing-shared, not-paired, or the preview and where it goes. */
@Composable
fun SharePage(
    look: ShareLook, words: ShareWords, shown: ShareShown,
    paired: Boolean, delivering: Boolean, choices: ShareChoices,
    onSession: (String) -> Unit, onProject: (String?) -> Unit, onOpenApp: () -> Unit, onCancel: () -> Unit,
    sessionBadge: @Composable (ShareSession) -> Unit,
    top: Dp, bottom: Dp,
    modifier: Modifier = Modifier,
) {
    val nothing = shown.text.isNullOrBlank() && shown.fileNames.isEmpty()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(look.ground)
            .padding(start = look.side, end = look.side, top = top + 20.dp)
            .testTag(ShareTags.PAGE),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ShareText(words.title, look.title, look.ink, Modifier.fillMaxWidth().testTag(ShareTags.TITLE))
        when {
            nothing -> ShareNotice(look, bottom) {
                ShareText(words.nothing, look.body, look.muted, Modifier.fillMaxWidth().testTag(ShareTags.NOTHING))
                ShareButton(look, words.cancel, onCancel, Modifier.testTag(ShareTags.CANCEL))
            }

            !paired -> ShareNotice(look, bottom) {
                ShareText(words.notPaired, look.body, look.muted, Modifier.fillMaxWidth().testTag(ShareTags.NOT_PAIRED))
                ShareButtons(look, words, onOpenApp, onCancel)
            }

            else -> {
                SharePreview(look, words, shown)
                if (delivering) {
                    ShareText(
                        words.reading, look.body, look.muted,
                        Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(ShareTags.READING),
                    )
                } else {
                    ShareDestinations(
                        look = look, words = words, choices = choices,
                        onSession = onSession, onProject = onProject, sessionBadge = sessionBadge,
                        bottom = bottom, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** A short message with its buttons; scrolls if the words are long and the screen small. */
@Composable
private fun ShareNotice(look: ShareLook, bottom: Dp, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = bottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShareButtons(look: ShareLook, words: ShareWords, onOpenApp: () -> Unit, onCancel: () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ShareButton(look, words.openApp, onOpenApp, Modifier.testTag(ShareTags.OPEN_APP), main = true)
        ShareButton(look, words.cancel, onCancel, Modifier.testTag(ShareTags.CANCEL))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharePreview(look: ShareLook, words: ShareWords, shown: ShareShown) {
    val thumbnails = shown.thumbnails.take(SHARE_MAX_THUMBNAILS)
    val names = shown.fileNames
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(look.panel)
            .border(1.dp, look.line)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(ShareTags.PREVIEW),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (thumbnails.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                thumbnails.forEach { bitmap ->
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(64.dp).border(1.dp, look.line).testTag(ShareTags.THUMBNAIL),
                    )
                }
            }
            if (names.size > 1) {
                ShareText(words.files(names.size), look.small, look.muted, Modifier.testTag(ShareTags.FILE_COUNT))
            }
        } else if (names.isNotEmpty()) {
            names.take(SHARE_MAX_NAMES).forEach { name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ShareFileGlyph(look.muted)
                    ShareText(
                        name, look.small, look.ink,
                        Modifier.weight(1f).padding(start = 8.dp).testTag(ShareTags.FILE_NAME),
                    )
                }
            }
            if (names.size > SHARE_MAX_NAMES) {
                ShareText("+${names.size - SHARE_MAX_NAMES}", look.small, look.muted, Modifier.testTag(ShareTags.MORE_FILES))
            }
        }
        val text = shown.text
        if (!text.isNullOrBlank()) {
            ShareText(
                text,
                if (text.length < SHARE_LONG_TEXT) look.body else look.small,
                look.muted,
                Modifier.fillMaxWidth().testTag(ShareTags.TEXT),
                maxLines = 4,
            )
        }
    }
}

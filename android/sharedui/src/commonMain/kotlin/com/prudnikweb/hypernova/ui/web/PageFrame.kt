package com.prudnikweb.hypernova.ui.web

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.web.PageState
import com.prudnikweb.hypernova.data.web.PageTrouble
import com.prudnikweb.hypernova.data.web.WebWords

/** Colours and text styles for the page screen, supplied by the host. */
data class WebLook(
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val rule: Color,
    val pageBack: Color,
    val heading: TextStyle,
    val body: TextStyle,
    val address: TextStyle,
    /** The screen's side margin, supplied by the host: the failure panel's start and end padding. */
    val side: Dp,
)

/** Test tags for the parts of the frame. */
object PageTags {
    const val LoadLine = "page-load-line"
    const val LoadFill = "page-load-fill"
    const val Page = "page-content"
    const val Trouble = "page-trouble"
    const val TroubleHeading = "page-trouble-heading"
    const val TroubleBody = "page-trouble-body"
    const val TryAgain = "page-try-again"
    const val Downloads = "page-downloads"
    const val DownloadsRule = "page-downloads-rule"
    const val DetailLine = "page-detail-line"
}

/** The page area under the host's title bar: a load line, the page, a failure panel and downloads. */
@Composable
fun PageFrame(
    state: PageState,
    look: WebLook,
    onTryAgain: () -> Unit,
    modifier: Modifier = Modifier,
    downloads: (@Composable () -> Unit)? = null,
    page: @Composable (Modifier) -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        LoadLine(state.progress, look.accent)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.fillMaxSize().testTag(PageTags.Page)) {
                page(Modifier.fillMaxSize())
            }
            val trouble = state.trouble
            if (trouble != null) {
                TroublePanel(trouble, look, onTryAgain)
            }
            if (downloads != null) {
                Column(
                    Modifier.align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(look.pageBack)
                        .testTag(PageTags.Downloads)
                ) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(look.rule).testTag(PageTags.DownloadsRule))
                    downloads()
                }
            }
        }
    }
}

@Composable
private fun LoadLine(progress: Float, accent: Color) {
    Box(Modifier.fillMaxWidth().height(2.dp).testTag(PageTags.LoadLine)) {
        if (progress > 0f && progress < 1f) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent).testTag(PageTags.LoadFill))
        }
    }
}

@Composable
private fun TroublePanel(trouble: PageTrouble, look: WebLook, onTryAgain: () -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .background(look.pageBack)
            // The panel stands in for the page: touches on it never reach the page beneath.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(PageTags.Trouble)
            .padding(horizontal = look.side, vertical = 24.dp)
    ) {
        BasicText(
            WebWords.troubleHeading,
            Modifier.fillMaxWidth().semantics { heading() }.testTag(PageTags.TroubleHeading),
            style = look.heading.merge(TextStyle(color = look.ink)),
        )
        Spacer(Modifier.height(8.dp))
        BasicText(
            WebWords.troubleBody(trouble),
            Modifier.fillMaxWidth().testTag(PageTags.TroubleBody),
            style = look.body.merge(TextStyle(color = look.muted)),
        )
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier.heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onTryAgain)
                .testTag(PageTags.TryAgain),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicText(WebWords.tryAgain, style = look.body.merge(TextStyle(color = look.accent)))
        }
    }
}

/** The second line of the host's title bar: nothing for null, else the words, wrapped. */
@Composable
fun PageDetailLine(detail: String?, look: WebLook, modifier: Modifier = Modifier) {
    if (detail == null) return
    BasicText(
        detail,
        modifier.testTag(PageTags.DetailLine),
        style = look.address.merge(TextStyle(color = look.faint)),
    )
}

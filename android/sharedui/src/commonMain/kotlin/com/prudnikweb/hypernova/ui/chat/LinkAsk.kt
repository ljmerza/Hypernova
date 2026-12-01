package com.prudnikweb.hypernova.ui.chat

import com.prudnikweb.hypernova.ui.components.Button
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.reply.LinkRules
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.Launcher
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * Where a tapped link goes (the app's [androidx.compose.ui.platform.LocalUriHandler], so every link in the drawing comes here): the web asks first ([LinkAsk]);
 * a dev server on the server opens its preview at once, as its pill does, where this system has one; a picture's path on the server
 * opens the file viewer, which shows the server's own reason when it refuses (owner, 2026-11-09); anything else nowhere.
 */
@Stable
class LinkHandler(private val opener: Launcher) : UriHandler {
    /** The address waiting for Open or Cancel. */
    var asking by mutableStateOf<String?>(null)

    override fun openUri(uri: String) {
        LinkRules.picturePath(uri)?.let { opener.document(it); return }
        when (val t = LinkRules.target(uri)) {
            is LinkRules.Target.Web -> asking = t.url
            is LinkRules.Target.Local -> opener.peek(null, t.port, "localhost:${t.port}")
            LinkRules.Target.Never -> Unit
        }
    }
}

/** [url] for the confirm: the scheme and host in ink, what's before an "@" and after the host dimmer. */
fun linkShown(url: String): AnnotatedString {
    val p = LinkRules.parts(url) ?: return AnnotatedString(url)
    return buildAnnotatedString {
        withStyle(SpanStyle(color = Hue.text)) { append(p.scheme) }
        if (p.userInfo.isNotEmpty()) withStyle(SpanStyle(color = Hue.textDim)) { append(p.userInfo) }
        withStyle(SpanStyle(color = Hue.highlightBright, fontWeight = FontWeight(600))) { append(p.host) }
        withStyle(SpanStyle(color = Hue.textDim)) { append(p.rest) }
    }
}

/**
 * "Open this link?" with the whole address, its scheme and host bright and the rest quieter, so a lookalike shows (anything before an "@" is dim: the browser goes
 * to what follows it). Open hands it to [browse], which says whether it could; Copy goes to [copy]; Cancel.
 */
@Composable
fun LinkAsk(links: LinkHandler, toast: (String) -> Unit, browse: (url: String, done: (Boolean) -> Unit) -> Unit, copy: (String) -> Unit) {
    val url = links.asking ?: return
    val dismiss = { links.asking = null }
    val noBrowser = stringResource(Str.link_no_browser)
    PopupDialog(
        onDismiss = dismiss,
        title = stringResource(Str.link_open_title),
        secondary = SheetButton(stringResource(Str.cancel), dismiss, CapsuleKind.Faint),
        primary = SheetButton(stringResource(Str.link_open), {
            dismiss()
            browse(url) { opened -> if (!opened) toast(noBrowser) }
        }, CapsuleKind.Main),
        body = {
            SelectionContainer { Prose(linkShown(url), style = Lettering.code, color = Hue.textMuted) }
            Spacer(Modifier.height(12.dp))
            Button(stringResource(Str.link_copy), {
                copy(url)
                dismiss()
            })
        },
    )
}

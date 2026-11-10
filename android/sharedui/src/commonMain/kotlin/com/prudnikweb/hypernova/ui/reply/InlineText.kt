package com.prudnikweb.hypernova.ui.reply

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.prudnikweb.hypernova.data.reply.LinkRules

/** A reply's inline Markdown as styled text. links false: no links at all. */
fun replyInline(src: String, look: ChatLook, calls: ChatCalls, links: Boolean = true): AnnotatedString =
    InlineWriter(look, calls, links).apply { segment(src, inBold = false) }.build()

/** The user's words as styled text: no Markdown, only web addresses and pictures' paths made links. */
fun ownerText(text: String, look: ChatLook, calls: ChatCalls): AnnotatedString =
    InlineWriter(look, calls, true).apply { ordinary(text) }.build()

/** Code's face (family and font features) alone, at the size, line height and weight of the words around it. */
internal fun codeFace(look: ChatLook): SpanStyle =
    SpanStyle(fontFamily = look.code.fontFamily, fontFeatureSettings = look.code.fontFeatureSettings)

private val boldStyle = SpanStyle(fontWeight = FontWeight.Bold)

private class InlineWriter(val look: ChatLook, val calls: ChatCalls, val links: Boolean) {
    val b = AnnotatedString.Builder()

    fun build(): AnnotatedString = b.toAnnotatedString()

    fun linkStyle() = SpanStyle(color = look.link, textDecoration = TextDecoration.Underline)

    fun link(url: String, shown: String) {
        val picture = LinkRules.picturePath(url) != null
        val annotation = LinkAnnotation.Url(
            url = url,
            styles = TextLinkStyles(style = linkStyle()),
            linkInteractionListener = {
                if (picture) calls.openFile(url) else calls.openLink(url)
            },
        )
        b.pushLink(annotation)
        b.append(shown)
        b.pop()
    }

    /** Plain words with bare addresses and pictures' paths made links. */
    fun ordinary(text: String) {
        if (text.isEmpty()) return
        if (!links) { b.append(text); return }
        var at = 0
        for (f in LinkRules.findAll(text)) {
            if (f.range.first < at) continue
            if (!LinkRules.isLink(f.url)) continue
            b.append(text.substring(at, f.range.first))
            link(f.url, text.substring(f.range.first, f.range.last + 1))
            at = f.range.last + 1
        }
        b.append(text.substring(at))
    }

    fun segment(src: String, inBold: Boolean) {
        val plain = StringBuilder()
        fun flush() { ordinary(plain.toString()); plain.clear() }
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (!inBold && c == '*' && src.startsWith("**", i)) {
                val close = src.indexOf("**", i + 2)
                if (close < 0) {
                    plain.append(src, i, src.length); i = src.length; break
                }
                flush()
                b.pushStyle(boldStyle.copy(color = look.ink))
                segment(src.substring(i + 2, close), inBold = true)
                b.pop()
                i = close + 2
                continue
            }
            if (c == '`') {
                val close = src.indexOf('`', i + 1)
                if (close < 0) {
                    plain.append(src, i, src.length); i = src.length; break
                }
                flush()
                val inner = src.substring(i + 1, close)
                b.pushStyle(codeFace(look).merge(SpanStyle(color = look.accent)))
                if (links && LinkRules.picturePath(inner) != null) link(inner, inner) else ordinary(inner)
                b.pop()
                i = close + 1
                continue
            }
            if (c == '[') {
                val md = LinkRules.markdownLink(src, i)
                if (md != null) {
                    flush()
                    if (links && LinkRules.isLink(md.url)) link(md.url, md.label) else b.append(md.label)
                    i = md.end
                    continue
                }
            }
            plain.append(c)
            i++
        }
        flush()
    }
}

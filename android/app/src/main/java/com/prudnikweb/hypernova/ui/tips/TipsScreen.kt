package com.prudnikweb.hypernova.ui.tips

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Heading
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.theme.HText

/** The page's key, for its saved state and the blurred bars. */
private const val TIPS_SOURCE = "settings-tips"

/**
 * Settings › Hidden gestures: the groups' headings, then each tip in a panel, its words over its picture with the
 * place outlined in the accent. Everything wraps at the small text size; TalkBack reads a tip's words and then what its
 * picture shows, as one. Opening it counts every tip as seen, so Home's note goes.
 */
@Composable
fun TipsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { TipsSeen.see(context, Tips.ids) }
    val groups = Tips.all.groupBy { it.group }
    KitScreen {
        ScreenScaffold(sourceKey = TIPS_SOURCE, title = stringResource(R.string.tips_title), onBack = onBack) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top + 10.dp, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "intro") {
                    val look = kitLook()
                    HText(stringResource(R.string.tips_intro), style = look.body, color = look.muted)
                }
                for (group in TipGroup.entries) {
                    val tips = groups[group] ?: continue
                    item(key = "group:" + group.name) { Heading(stringResource(group.title)) }
                    items(tips, key = { it.id }) { TipPanel(it) }
                }
            }
        }
    }
}

@Composable
private fun TipPanel(tip: Tip) {
    val look = kitLook()
    Panel(Modifier.semantics(mergeDescendants = true) {}) {
        HText(stringResource(tip.words), style = look.body, color = look.ink)
        TipImage(tip)
    }
}

/** The picture, as wide as the panel, with the tip's place outlined: a 2dp square box in the accent, a little outside it. */
@Composable
private fun TipImage(tip: Tip) {
    val painter = painterResource(tip.picture.res)
    val size = painter.intrinsicSize
    val accent = kitLook().live
    val m = tip.mark
    Image(
        painter,
        contentDescription = stringResource(tip.picture.said),
        contentScale = ContentScale.FillWidth,
        modifier = Modifier
            .padding(top = 4.dp)
            .fillMaxWidth()
            .aspectRatio(size.width / size.height)
            .drawWithContent {
                drawContent()
                val scale = this.size.width / size.width
                val stroke = 2.dp.toPx()
                val out = 2.dp.toPx()
                val left = (m.left * scale - out).coerceAtLeast(stroke / 2)
                val top = (m.top * scale - out).coerceAtLeast(stroke / 2)
                val right = (m.right * scale + out).coerceAtMost(this.size.width - stroke / 2)
                val bottom = (m.bottom * scale + out).coerceAtMost(this.size.height - stroke / 2)
                drawRect(accent, topLeft = Offset(left, top), size = Size(right - left, bottom - top), style = Stroke(stroke))
            },
    )
}

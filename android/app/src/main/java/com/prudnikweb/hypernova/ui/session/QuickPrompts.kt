// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import android.content.Context
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.ui.theme.Type
import androidx.compose.ui.res.stringResource
import org.json.JSONArray

private const val PREFS_FILE = "chat"
private const val PREFS_KEY = "quick_prompts"

/** The widest a chip grows before its words wrap. */
private val CHIP_MAX_WIDTH: Dp = 240.dp

/** The owner's quick prompts, kept on this phone. */
object QuickPrompts {
    const val MAX = 12

    /** Whether the saved list has been read in this process. */
    private var readOnce = false

    /** The saved list, or null while the owner hasn't changed the defaults. Compose state, so screens follow it. */
    private val saved = mutableStateOf<List<String>?>(null)

    fun list(c: Context): List<String> {
        if (!readOnce) {
            readOnce = true
            saved.value = readSaved(c)
        }
        return saved.value ?: defaults(c)
    }

    fun add(c: Context, text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val rest = list(c).filter { it != t }
        if (rest.size >= MAX) return false
        store(c, listOf(t) + rest)
        return true
    }

    fun replace(c: Context, index: Int, text: String) {
        val now = list(c)
        if (index !in now.indices) return
        val t = text.trim()
        val next = now.toMutableList()
        if (t.isEmpty()) next.removeAt(index) else next[index] = t
        store(c, next.distinct())
    }

    fun remove(c: Context, index: Int) = replace(c, index, "")

    private fun defaults(c: Context): List<String> = listOf(
        c.getString(R.string.chat_qp_continue),
        c.getString(R.string.chat_qp_tests),
        c.getString(R.string.chat_qp_explain),
        c.getString(R.string.chat_qp_commit),
    )

    private fun readSaved(c: Context): List<String>? {
        val raw = c.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).getString(PREFS_KEY, null) ?: return null
        return try {
            val a = JSONArray(raw)
            List(a.length()) { i -> a.get(i) as? String ?: return null }
        } catch (_: Exception) {
            null
        }
    }

    private fun store(c: Context, prompts: List<String>) {
        saved.value = prompts
        c.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit()
            .putString(PREFS_KEY, JSONArray(prompts).toString())
            .apply()
    }
}

/** Lets [this] reach [bleed] past its given width on both sides, while taking only its given width in the layout. */
private fun Modifier.bleedSides(bleed: Dp): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val p = measurable.measure(constraints)
        return@layout layout(p.width, p.height) { p.place(0, 0) }
    }
    val extra = bleed.roundToPx()
    val wide = constraints.maxWidth + 2 * extra
    val p = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, p.height) { p.place(-extra, 0) }
}

@Composable
internal fun QuickPromptChips(onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    val prompts = QuickPrompts.list(context)
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }

    if (prompts.isNotEmpty()) {
        val editWords = stringResource(R.string.chat_qp_edit)
        LazyRow(
            modifier.fillMaxWidth().bleedSides(Spacing.side),
            contentPadding = PaddingValues(horizontal = Spacing.side),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(prompts, key = { _, p -> p }) { i, prompt ->
                Button(
                    prompt,
                    { onSend(prompt) },
                    Modifier.widthIn(max = CHIP_MAX_WIDTH),
                    onLongClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        editing = i
                    },
                    longClickLabel = editWords,
                )
            }
        }
    }

    val index = editing
    if (index != null && index in prompts.indices) {
        PromptChipEditor(
            index = index,
            prompt = prompts[index],
            onClose = { editing = null },
        )
    }
}

/** The sheet that edits one quick prompt. */
@Composable
private fun PromptChipEditor(index: Int, prompt: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var value by rememberSaveable(prompt) { mutableStateOf(prompt) }
    val save = {
        QuickPrompts.replace(context, index, value)
        onClose()
    }
    val title = stringResource(R.string.chat_qp_edit)
    ChatSheet(title, onDismiss = onClose) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HText(title, style = Type.title, color = HN.ink)
                HText(stringResource(R.string.chat_qp_edit_body), style = Type.small, color = HN.inkMuted)
            }
            MultiLineInput(
                value = value,
                onValueChange = { value = it },
                minLines = 1,
                maxLines = 5,
                commands = true,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                said = title,
                onSend = save,
                canSend = value.isNotBlank(),
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(stringResource(R.string.delete), {
                    QuickPrompts.remove(context, index)
                    onClose()
                }, kind = ButtonKind.Danger)
                Spacer(Modifier.weight(1f))
                Button(stringResource(R.string.cancel), onClose, kind = ButtonKind.Quiet)
                Button(stringResource(R.string.save), save, kind = ButtonKind.Main)
            }
        }
    }
}

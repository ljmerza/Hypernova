// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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

object QuickPrompts {
    /** Chips beyond this many would only scroll away. */
    const val MAX = 12

    private const val FILE = "chat"
    private const val KEY = "quick_prompts"

    /** Whether the saved list has been read in this process. */
    private var read = false

    /** The owner's list, or null for the defaults. Compose state, so screens follow a change. */
    private val saved = mutableStateOf<List<String>?>(null)

    fun list(c: Context): List<String> {
        if (!read) {
            read = true
            saved.value = load(c)
        }
        return saved.value ?: defaults(c)
    }

    /** Adds [text] at the front (moved there if it's already in). False when the list is full. */
    fun add(c: Context, text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val rest = list(c).filter { it != t }
        if (rest.size >= MAX) return false
        save(c, listOf(t) + rest)
        return true
    }

    fun replace(c: Context, index: Int, text: String) {
        val now = list(c)
        if (index !in now.indices) return
        val t = text.trim()
        val next = now.toMutableList()
        if (t.isEmpty()) next.removeAt(index) else next[index] = t
        save(c, next.distinct())
    }

    fun remove(c: Context, index: Int) = replace(c, index, "")

    private fun defaults(c: Context): List<String> = listOf(
        c.getString(R.string.chat_qp_continue),
        c.getString(R.string.chat_qp_tests),
        c.getString(R.string.chat_qp_explain),
        c.getString(R.string.chat_qp_commit),
    )

    private fun load(c: Context): List<String>? {
        val raw = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.get(i) as? String ?: return null }
        } catch (e: Exception) {
            null
        }
    }

    private fun save(c: Context, list: List<String>) {
        saved.value = list
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, JSONArray(list).toString()).apply()
    }
}

@Composable
internal fun QuickPromptChips(onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    val prompts = QuickPrompts.list(context)
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    if (prompts.isNotEmpty()) {
        val editLabel = stringResource(R.string.chat_qp_edit)
        LazyRow(
            modifier.fillMaxWidth().bleed(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = Spacing.side + 4.dp),
        ) {
            itemsIndexed(prompts, key = { _, p -> p }) { i, prompt ->
                Button(
                    prompt, { onSend(prompt) }, Modifier.widthIn(max = 240.dp),
                    onLongClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        editing = i
                    },
                    longClickLabel = editLabel,
                )
            }
        }
    }
    val index = editing
    if (index != null && index in prompts.indices) {
        QuickPromptEditor(index, prompts[index], onClose = { editing = null })
    }
}

/** Measured [Spacing.side] wider at each side and placed that far left, reporting its width less that extra. */
private fun Modifier.bleed(): Modifier = layout { measurable, constraints ->
    val extra = Spacing.side.roundToPx()
    val wide = constraints.copy(
        minWidth = constraints.minWidth + 2 * extra,
        maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * extra else constraints.maxWidth,
    )
    val placeable = measurable.measure(wide)
    layout((placeable.width - 2 * extra).coerceAtLeast(0), placeable.height) {
        placeable.place(-extra, 0)
    }
}

@Composable
private fun QuickPromptEditor(index: Int, prompt: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var value by rememberSaveable(prompt) { mutableStateOf(prompt) }
    val save = {
        QuickPrompts.replace(context, index, value)
        onClose()
    }
    val title = stringResource(R.string.chat_qp_edit)
    ChatSheet(title, onDismiss = onClose) {
        HText(title, style = Type.title, color = HN.ink)
        Spacer(Modifier.height(6.dp))
        HText(stringResource(R.string.chat_qp_edit_body), style = Type.small, color = HN.inkMuted)
        Spacer(Modifier.height(14.dp))
        MultiLineInput(
            value,
            { value = it },
            minLines = 1,
            maxLines = 5,
            commands = true,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            said = title,
            onSend = save,
            canSend = value.isNotBlank(),
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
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

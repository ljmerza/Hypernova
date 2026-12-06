package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.theme.Spacing
import androidx.compose.ui.res.stringResource
import org.json.JSONArray

object Canned {
    const val CAP = 12

    private const val FILE = "chat"
    private const val KEY = "quick_prompts"
    private val starters = intArrayOf(R.string.thread_preset_proceed, R.string.thread_preset_checks, R.string.thread_preset_clarify, R.string.thread_preset_record)

    // The list itself lives in a plain field; [ticks] is the Compose state readers subscribe to, bumped on each change.
    // Keeping the first read free of state writes lets entries() be called safely from composition.
    private var looked = false
    private var mine: List<String>? = null
    private val ticks = mutableIntStateOf(0)

    fun entries(c: Context): List<String> {
        ticks.intValue
        return listNow(c)
    }

    @Synchronized
    fun append(c: Context, text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val rest = listNow(c).filter { it != t }
        if (rest.size >= CAP) return false
        keep(c, listOf(t) + rest)
        return true
    }

    @Synchronized
    fun swap(c: Context, index: Int, text: String) {
        val list = listNow(c)
        if (index !in list.indices) return
        val t = text.trim()
        val next = list.toMutableList()
        if (t.isEmpty()) next.removeAt(index) else next[index] = t
        keep(c, next.distinct())
    }

    fun drop(c: Context, index: Int) = swap(c, index, "")

    @Synchronized
    private fun listNow(c: Context): List<String> {
        if (!looked) {
            looked = true
            mine = readSaved(c)
        }
        return mine ?: starters.map { c.getString(it) }
    }

    private fun keep(c: Context, list: List<String>) {
        mine = list
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, JSONArray(list).toString()).apply()
        ticks.intValue += 1
    }

    private fun readSaved(c: Context): List<String>? {
        val raw = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) out += arr.get(i) as? String ?: return null
            out
        } catch (e: RuntimeException) {
            null
        }
    }
}

private val CHIP_GAP = 8.dp
private val CHIP_MAX = 240.dp
private val SHEET_GAP = 12.dp

/** Lets the row draw and scroll over the side margin on both sides while taking only the width it is given. */
private fun Modifier.overMargins(): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val p = measurable.measure(constraints)
        return@layout layout(p.width, p.height) { p.place(0, 0) }
    }
    val bleed = Spacing.side.roundToPx()
    val wide = constraints.maxWidth + 2 * bleed
    val p = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, p.height) { p.place(-bleed, 0) }
}

@Composable
internal fun CannedChips(onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    val list = Canned.entries(context)
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    val editWord = stringResource(R.string.thread_preset_amend)

    if (list.isNotEmpty()) {
        Row(
            modifier
                .fillMaxWidth()
                .overMargins()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Spacing.side),
            horizontalArrangement = Arrangement.spacedBy(CHIP_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            list.forEachIndexed { i, prompt ->
                key(prompt) {
                    Button(
                        text = prompt,
                        onClick = { onSend(prompt) },
                        modifier = Modifier.widthIn(max = CHIP_MAX),
                        onLongClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            open = i
                        },
                        longClickLabel = editWord,
                    )
                }
            }
        }
    }

    val at = open
    if (at != null) {
        if (at in list.indices) {
            PromptSheet(at, list[at], onClose = { open = null })
        } else {
            LaunchedEffect(at, list.size) { open = null }
        }
    }
}

@Composable
private fun PromptSheet(index: Int, prompt: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val title = stringResource(R.string.thread_preset_amend)
    var text by rememberSaveable(index, prompt) { mutableStateOf(prompt) }
    val save = {
        Canned.swap(context, index, text)
        onClose()
    }

    ChatDrawer(title = title, onDismiss = onClose) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.side, vertical = SHEET_GAP),
            verticalArrangement = Arrangement.spacedBy(SHEET_GAP),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Prose(title, Modifier.fillMaxWidth(), style = Lettering.banner, color = Hue.text)
                Prose(stringResource(R.string.thread_preset_amend_detail), Modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.textMuted)
            }
            MultiLineInput(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 1,
                maxLines = 5,
                commands = true,
                onSend = save,
                canSend = text.isNotBlank(),
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                said = title,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(CHIP_GAP),
            ) {
                Button(
                    text = stringResource(R.string.erase),
                    onClick = {
                        Canned.drop(context, index)
                        onClose()
                    },
                    kind = ButtonKind.Danger,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(CHIP_GAP)) {
                    Button(text = stringResource(R.string.abort), onClick = onClose, kind = ButtonKind.Quiet)
                    Button(text = stringResource(R.string.store), onClick = save, kind = ButtonKind.Main)
                }
            }
        }
    }
}

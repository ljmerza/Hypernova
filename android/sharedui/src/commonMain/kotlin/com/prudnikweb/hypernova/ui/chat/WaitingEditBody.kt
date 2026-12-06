package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.WaitingEdit
import com.prudnikweb.hypernova.ui.platform.stringResource

/** The keyboard for a message: sentences start with a capital. */
private val EditKeyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)

/**
 * The inside of the box for changing a message that waits to be sent: its words in a growing text box, then Cancel
 * and Save changes at the end. [onSave] gets the words exactly as typed; drawn into the caller's column.
 */
@Composable
fun WaitingEditBody(edit: WaitingEdit, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var words by remember(edit) { mutableStateOf(edit.text) }
    MultiLineInput(
        value = words,
        onValueChange = { words = it },
        minLines = 1,
        maxLines = 6,
        commands = true,
        keyboard = EditKeyboard,
        said = stringResource(Str.pending_amend),
    )
    Spacer(Modifier.height(12.dp))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(stringResource(Str.abort), onClick = onCancel, kind = ButtonKind.Quiet)
        Button(
            stringResource(Str.pending_store),
            onClick = { onSave(words) },
            kind = ButtonKind.Main,
            enabled = words.isNotBlank() || edit.emptyOk,
        )
    }
}

package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.files.ReadyFile
import com.prudnikweb.hypernova.data.files.harmlessToOpen
import com.prudnikweb.hypernova.ui.files.HandOff
import com.prudnikweb.hypernova.ui.files.HandOffNote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * What the desktop does with a finished download, as the phone's `PhoneHandOff` does with Android's: Save puts a copy where
 * the person chooses in the system's own dialog; Open with hands the copy to the computer's own program, but only for the kinds
 * [harmlessToOpen] lets through, and shows everything else in its folder, where nothing runs; Send, which has no meaning here,
 * shows the copy in its folder too. Each goes through [desk], so a test can stand in for the computer.
 */
class DeskHandOff(private val desk: () -> DeskActions, private val scope: CoroutineScope, private val saveTitle: String) {
    /** The last hand-off's outcome for the shared bar to show (Compose state); null when there's nothing to say. */
    var note: HandOffNote? by mutableStateOf(null)
        private set

    fun run(kind: HandOff, file: ReadyFile) {
        note = null
        val copy = File(file.path)
        scope.launch(Dispatchers.IO) {
            when (kind) {
                HandOff.Save -> save(copy, file.name)
                HandOff.OpenWith -> openOrShow(copy)
                HandOff.Send -> if (!desk().showFile(copy)) note = HandOffNote.NoAppForIt
            }
        }
    }

    /** Opens a copy saved earlier: in the computer's own program if its kind is harmless, else shown in its folder. */
    fun openSaved(saved: HandOffNote.Saved) {
        val copy = saved.ref as? File ?: return
        scope.launch(Dispatchers.IO) { openOrShow(copy) }
    }

    fun clear() {
        note = null
    }

    private fun save(copy: File, name: String) {
        // Asked only now, with the file here: a dialog put away leaves nothing saved and nothing said.
        val target = desk().saveAs(saveTitle, name) ?: return
        note = try {
            copy.copyTo(target, overwrite = true)
            HandOffNote.Saved(target)
        } catch (_: Exception) {
            HandOffNote.SaveFailed
        }
    }

    private fun openOrShow(copy: File) {
        val done = if (harmlessToOpen(copy.name)) desk().openFile(copy) else desk().showFile(copy)
        if (!done) note = HandOffNote.NoAppForIt
    }
}

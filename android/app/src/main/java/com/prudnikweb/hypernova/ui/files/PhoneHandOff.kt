package com.prudnikweb.hypernova.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.ActivityResultLauncher
import android.content.ClipData
import android.content.Context
import androidx.core.content.FileProvider
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.data.files.ReadyFile
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import java.io.File

/**
 * What Android does with a finished download: the share sheet, the "save as" picker, or opening it in another app.
 * The shared file screens show [note] and call the rest.
 */
class PhoneHandOff(private val context: Context, private val scope: CoroutineScope) {
    /** The last hand-off's outcome for the screen to show (Compose state); null when there's nothing to say. */
    var note: HandOffNote? by mutableStateOf(null)
        private set

    /** The "save as" picker, set by [rememberPhoneHandOff] on every composition; null when none is composed. */
    internal var picker: ActivityResultLauncher<String>? = null

    private var waiting: ReadyFile? = null

    /** Hands [file] to Android as [kind] asks: shared, saved somewhere chosen, or opened in another app. */
    fun run(kind: HandOff, file: ReadyFile) {
        note = null
        when (kind) {
            HandOff.Send -> {
                val lent = lend(file)
                choose(
                    Intent(Intent.ACTION_SEND)
                        .setType(file.type)
                        .putExtra(Intent.EXTRA_STREAM, lent)
                        .putExtra(Intent.EXTRA_TITLE, file.name),
                    file.name,
                    lent,
                )
            }
            HandOff.OpenWith -> {
                val lent = lend(file)
                choose(Intent(Intent.ACTION_VIEW).setDataAndType(lent, file.type), file.name, lent)
            }
            HandOff.Save -> askWhereToSave(file)
        }
    }

    /** Opens a copy saved earlier in another app. */
    fun openSaved(saved: HandOffNote.Saved) {
        val copy = saved.ref as? SavedCopy ?: return
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(copy.place, copy.type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(view, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** Forgets the last outcome. */
    fun clear() {
        note = null
    }

    /**
     * The picker's answer: where to save the file waiting to be saved (null: the picker was cancelled). Copies it
     * there off the main thread and says how it went.
     */
    internal fun placeChosen(place: Uri?) {
        val file = waiting ?: return
        waiting = null
        if (place == null) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { copyInto(file, place) }
            note = if (ok) HandOffNote.Saved(SavedCopy(place, file.type)) else HandOffNote.SaveFailed
        }
    }

    private fun askWhereToSave(file: ReadyFile) {
        val launcher = picker
        if (launcher == null) {
            note = HandOffNote.SaveFailed
            return
        }
        waiting = file
        try {
            launcher.launch(file.name)
        } catch (_: ActivityNotFoundException) {
            waiting = null
            note = HandOffNote.SaveFailed
        }
    }

    /** The address another app reads [file] at, through the app's file provider. */
    private fun lend(file: ReadyFile): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", File(file.path))

    /** Lends [lent] with [intent] and starts it through the system's chooser. */
    private fun choose(intent: Intent, label: String, lent: Uri) {
        intent.clipData = ClipData.newRawUri(label, lent)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(intent, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun start(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            note = HandOffNote.NoAppForIt
        }
    }

    /** Copies [file]'s bytes to [place], closing both ends; false on any failure. */
    private fun copyInto(file: ReadyFile, place: Uri): Boolean = try {
        val out = context.contentResolver.openOutputStream(place, "wt")
        if (out == null) {
            false
        } else {
            out.use { sink -> File(file.path).inputStream().use { source -> source.copyTo(sink) } }
            true
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

/** Where a copy was saved, and its type: what a [HandOffNote.Saved] carries for [PhoneHandOff.openSaved]. */
private data class SavedCopy(val place: Uri, val type: String)

/** A [PhoneHandOff] for this composition, with its context, its coroutine scope and its "save as" picker. */
@Composable
fun rememberPhoneHandOff(): PhoneHandOff {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val handOff = remember { PhoneHandOff(context, scope) }
    val current by rememberUpdatedState(handOff)
    handOff.picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { place ->
        current.placeChosen(place)
    }
    return handOff
}

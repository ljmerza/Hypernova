package com.prudnikweb.hypernova.ui.files

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.prudnikweb.hypernova.data.files.ReadyFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What Android does with a finished download: the share sheet, the "save as" picker, opening it in another app. */
class PhoneHandOff(private val context: Context, private val scope: CoroutineScope) {
    private class SavedCopy(val uri: Uri, val type: String)

    var note by mutableStateOf<HandOffNote?>(null)
        private set
    internal var picker: ActivityResultLauncher<String>? = null
    private var waitingToSave: ReadyFile? = null

    fun run(kind: HandOff, file: ReadyFile) {
        note = null
        when (kind) {
            HandOff.Send -> chooser(Intent(Intent.ACTION_SEND).setType(file.type).putExtra(Intent.EXTRA_STREAM, lent(file)).putExtra(Intent.EXTRA_TITLE, file.name), file)
            HandOff.OpenWith -> chooser(Intent(Intent.ACTION_VIEW).setDataAndType(lent(file), file.type), file)
            HandOff.Save -> {
                waitingToSave = file
                try { picker?.launch(file.name) } catch (_: ActivityNotFoundException) { note = HandOffNote.SaveFailed }
            }
        }
    }

    internal fun saveTo(target: Uri?) {
        val file = waitingToSave ?: return
        waitingToSave = null
        if (target == null) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(target, "wt")!!.use { out -> File(file.path).inputStream().use { it.copyTo(out) } } }.isSuccess
            }
            note = if (ok) HandOffNote.Saved(SavedCopy(target, file.type)) else HandOffNote.SaveFailed
        }
    }

    fun openSaved(saved: HandOffNote.Saved) {
        val copy = saved.ref as SavedCopy
        launch(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(copy.uri, copy.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
    }

    fun clear() { note = null }

    private fun lent(file: ReadyFile): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(file.path))

    private fun chooser(intent: Intent, file: ReadyFile) {
        intent.clipData = ClipData.newRawUri(file.name, lent(file))
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        launch(Intent.createChooser(intent, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun launch(intent: Intent) {
        try { context.startActivity(intent) } catch (_: ActivityNotFoundException) { note = HandOffNote.NoAppForIt }
    }
}

@Composable
fun rememberPhoneHandOff(): PhoneHandOff {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val handOff = remember { PhoneHandOff(context, scope) }
    handOff.picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { handOff.saveTo(it) }
    return handOff
}

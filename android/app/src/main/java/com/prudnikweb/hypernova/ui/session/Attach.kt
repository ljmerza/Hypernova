// Modified by Leonardo Merza, 2026. See NOTICE.
// Attaching files from a phone: the system's photo picker, the camera app, the system's document picker, the server's
// own folders, and pictures pasted or inserted by a keyboard. The shared EncloseState does the uploading; this file is
// the phone's side of it.
//
// Layout: the contract's functions first, in the order of the specification; then the private rules that take plain
// values (tested off Android), and the tray's private parts. See NOTES.md.
package com.prudnikweb.hypernova.ui.session

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.ui.platform.AttachSource
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.PasteKind
import com.prudnikweb.hypernova.data.PasteTo
import com.prudnikweb.hypernova.data.Pasted
import com.prudnikweb.hypernova.data.PastedImage
import com.prudnikweb.hypernova.data.Chosen
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.seemsPicture as isImageFile
import com.prudnikweb.hypernova.data.strings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ─── 1. The phone's files for the shared state ───────────────────────────────

fun EncloseState(key: String, hub: Station, context: Context, scope: CoroutineScope, toast: (String) -> Unit): EncloseState =
    EncloseState(key, hub, PhoneFiles(context), context.resources.strings, scope, toast)

/** The shared state's view of this phone's files: every source is a content address (`Uri`). */
private class PhoneFiles(private val context: Context) : AttachSource {
    override fun nameAndSize(source: Any): Pair<String, Long> = Chosen.info(context, source as Uri)

    override fun seemsPicture(source: Any, name: String): Boolean = isImageFile(Chosen.mime(context, source as Uri), name)

    override fun fits(image: Boolean, size: Long): Boolean = AttachRules.fits(image, size)

    override suspend fun thumbnail(source: Any) = Chosen.thumbnail(context, source as Uri)

    override suspend fun read(source: Any) = Chosen.read(context, source as Uri)

    override suspend fun discard(source: Any) {
        val uri = source as? Uri ?: return
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.delete(uri, null, null)
            } catch (_: Exception) {
                // Any failure is ignored: the copy sits in the app's cache, which the system clears in time.
            }
        }
    }
}

// ─── 2. Pastes and keyboard inserts ──────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
internal fun pastedImages(
    resolver: ContentResolver,
    onImages: (List<PastedImage>) -> Unit,
    onText: (String) -> Unit,
    onRefused: () -> Unit,
): ReceiveContentListener = ReceiveContentListener { content -> PasteReader(resolver).receive(content, onImages, onText, onRefused) }

/** Reads one clip for [pastedImages]: Android's side of it, the decisions being [PasteTally]'s. */
@OptIn(ExperimentalFoundationApi::class)
private class PasteReader(private val resolver: ContentResolver) {
    fun receive(
        content: TransferableContent,
        onImages: (List<PastedImage>) -> Unit,
        onText: (String) -> Unit,
        onRefused: () -> Unit,
    ): TransferableContent? {
        val description = content.clipMetadata.clipDescription
        val types = (0 until description.mimeTypeCount).map { description.getMimeType(it) }
        val tally = PasteTally<Uri>()
        val left = content.consume { item -> take(tally, item, types) }
        DebugLog.i("paste") { tally.line(types) }
        tally.words.forEach(onText)
        if (tally.images.isNotEmpty()) onImages(tally.images.map { (uri, kind) -> PastedImage(uri, kind) })
        if (tally.refused) onRefused()
        return left
    }

    private fun take(tally: PasteTally<Uri>, item: ClipData.Item, types: List<String>): Boolean {
        val uri: Uri? = item.uri
        val text = item.text?.toString().orEmpty()
        val kind = uri?.let { Pasted.kind(typeOf(it), types) }
        return tally.take(Pasted.route(uri?.scheme, text.isNotEmpty(), kind), uri, kind, text)
    }

    private fun typeOf(uri: Uri): String? = try {
        resolver.getType(uri)
    } catch (_: Exception) {
        null
    }
}

/**
 * The route table's effects on one clip, item by item ([take] answers whether the item is consumed). Generic over the
 * address's type so it runs off Android; it never keeps more than it hands on.
 */
private class PasteTally<A : Any> {
    val images = mutableListOf<Pair<A, PasteKind>>()
    val words = mutableListOf<String>()
    var refused = false
        private set
    var left = 0
        private set

    fun take(route: PasteTo, address: A?, kind: PasteKind?, text: String): Boolean {
        when (route) {
            PasteTo.Box -> {
                left++
                return false
            }
            PasteTo.Attach, PasteTo.AttachAndText -> {
                if (address != null && kind != null) images += address to kind else refused = true
                if (route == PasteTo.AttachAndText && text.isNotEmpty()) words += text
            }
            PasteTo.Address -> if (address != null) words += address.toString() else refused = true
            PasteTo.Refuse -> refused = true
        }
        return true
    }

    /** The debug line: the clip's types and counts, never an item's words or address. */
    fun line(types: List<String>): String =
        "clip types=${types.joinToString(",", "[", "]")} pictures=${images.size} refused=$refused left=${left > 0}"
}

// ─── 3. The paste receiver ───────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberPasteReceiver(attach: EncloseState, field: TextFieldState): ReceiveContentListener {
    val context = LocalContext.current
    val failed by rememberUpdatedState(stringResource(R.string.paste_failed))
    return remember(attach, field) {
        val app = context.applicationContext
        pastedImages(
            context.contentResolver,
            onImages = { images ->
                val at = Date()
                attach.scope.launch {
                    val kept = images.mapIndexed { i, image -> Pasted.keep(app, image, i + 1, at) }
                    DebugLog.i("paste") { AttachRules.keptLine(kept) }
                    when (AttachRules.keptReply(kept)) {
                        KeptReply.Failed -> attach.toast(failed)
                        KeptReply.Refused -> attach.pasteRefused()
                        KeptReply.Fine -> Unit
                    }
                    val saved = kept.filterIsInstance<Pasted.Kept.Saved>().map { it.uri }
                    if (saved.isNotEmpty()) attach.add(saved, temporary = true)
                }
            },
            onText = { AttachRules.insertWords(field, it) },
            onRefused = { attach.pasteRefused() },
        )
    }
}

// ─── 4. The pickers ──────────────────────────────────────────────────────────

class EnclosePickers(val photos: () -> Unit, val camera: () -> Unit, val files: () -> Unit, val serverFiles: (() -> Unit)? = null)

@Composable
fun rememberAttach(key: String, hub: Station): Pair<EncloseState, EnclosePickers> {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = LocalAppScope.current
    val toastNow by rememberUpdatedState(LocalToast.current)
    val state = remember(key, hub) { EncloseState(key, hub, app, scope) { toastNow(it) } }
    val noCamera by rememberUpdatedState(stringResource(R.string.attach_no_camera))
    val cameraRefused by rememberUpdatedState(stringResource(R.string.attach_camera_refused))

    val photos = rememberLauncherForActivityResult(PickMultipleVisualMedia(EncloseDrafts.LIMIT)) { state.add(it) }
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { state.add(it) }

    // The photo's address outlives the activity, which may be made again while the camera app is in front.
    val shot = rememberSaveable { mutableStateOf<String?>(null) }
    val take = rememberLauncherForActivityResult(TakePicture()) { saved ->
        val address = shot.value
        shot.value = null
        if (saved && address != null) state.add(listOf(Uri.parse(address)), temporary = true)
    }
    val camera = remember(app, take) {
        PhoneCamera(app, launch = { take.launch(it) }, shot = shot, toast = { toastNow(it) }, noCamera = { noCamera }, refused = { cameraRefused })
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) camera.take() else toastNow(cameraRefused)
    }

    val session = hub.chat(key)
    val cwd = session?.takeIf { it.canOpenFolder }?.workFolder
    val project = session?.workspace.orEmpty()
    val opener = LocalOpener.current
    val pickers = remember(state, cwd, project, opener) {
        EnclosePickers(
            photos = { photos.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            camera = {
                if (camera.allowed()) camera.take() else permission.launch(Manifest.permission.CAMERA)
            },
            files = { files.launch(arrayOf("*/*")) },
            serverFiles = cwd?.let { root -> { opener.pickFiles(root, project, key) } },
        )
    }
    return state to pickers
}

/** Taking a photo with the camera app, into the app's cache (SPEC §4, "Taking a photo"). */
private class PhoneCamera(
    private val app: Context,
    private val launch: (Uri) -> Unit,
    private val shot: MutableState<String?>,
    private val toast: (String) -> Unit,
    private val noCamera: () -> String,
    private val refused: () -> String,
) {
    fun allowed(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun take() {
        val uri = try {
            val file = AttachRules.cameraFile(File(app.cacheDir, "camera"), System.currentTimeMillis())
            FileProvider.getUriForFile(app, app.packageName + ".files", file)
        } catch (_: Exception) {
            // No room for the file, or no provider for its folder: nowhere for a camera app to save to.
            toast(noCamera())
            return
        }
        shot.value = uri.toString()
        try {
            launch(uri)
        } catch (_: ActivityNotFoundException) {
            shot.value = null
            toast(noCamera())
        } catch (_: SecurityException) {
            shot.value = null
            toast(refused())
        }
    }
}

// ─── 5. The tray ─────────────────────────────────────────────────────────────

@Composable
fun AttachTray(pickers: EnclosePickers, modifier: Modifier = Modifier, onPicked: () -> Unit = {}) {
    // Hidden each time the tray appears: not saveable, so it starts again with the tray.
    val where = remember { mutableStateOf(false) }
    TrayLook.Body(TrayTaps(pickers, onPicked, where), modifier)
}

/** What each of the tray's buttons does; [where] is whether the second row ("on this phone / on the server") shows. */
private class TrayTaps(val pickers: EnclosePickers, val onPicked: () -> Unit, val where: MutableState<Boolean>) {
    val showsWhere: Boolean get() = where.value && pickers.serverFiles != null

    fun photos() {
        onPicked()
        pickers.photos()
    }

    fun camera() {
        onPicked()
        pickers.camera()
    }

    fun files() {
        if (pickers.serverFiles == null) {
            onPicked()
            pickers.files()
        } else {
            where.value = !where.value
        }
    }

    fun onPhone() {
        onPicked()
        pickers.files()
    }

    fun onServer() {
        val server = pickers.serverFiles ?: return
        onPicked()
        server()
    }
}

/** The tray's look: "Console, spaced", the kit's buttons in rows that share the width, every button as tall as its row. */
private object TrayLook {
    private val gap = 8.dp

    @Composable
    fun Body(taps: TrayTaps, modifier: Modifier) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                val share = Modifier.weight(1f).fillMaxHeight()
                Button(stringResource(R.string.attach_photos), taps::photos, share, glyph = Glyph.Image)
                Button(stringResource(R.string.attach_camera), taps::camera, share, glyph = Glyph.Camera)
                Button(stringResource(R.string.attach_files), taps::files, share, glyph = Glyph.File)
            }
            if (taps.showsWhere) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    val share = Modifier.weight(1f).fillMaxHeight()
                    Button(stringResource(R.string.attach_on_phone), taps::onPhone, share, glyph = Glyph.File)
                    Button(stringResource(R.string.attach_on_server), taps::onServer, share, glyph = Glyph.Laptop)
                }
            }
        }
    }
}

// ─── Rules that take plain values (tested off Android) ───────────────────────

/** What the pasted pictures' copies call for once they're all kept. */
private enum class KeptReply { Failed, Refused, Fine }

private object AttachRules {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** A picture always fits (it's made smaller on the way); anything else up to [Chosen.MAX_BYTES]. */
    fun fits(image: Boolean, size: Long): Boolean = image || size <= Chosen.MAX_BYTES

    /**
     * The camera's next file in [dir] at [now]: the folder is made if missing, every file there last changed more than
     * 24 hours before [now] is deleted, and the new one is named by the local time. The file itself isn't made: the
     * camera app writes it.
     */
    fun cameraFile(dir: File, now: Long): File {
        dir.mkdirs()
        dir.listFiles()?.forEach { if (it.isFile && now - it.lastModified() > DAY_MS) it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date(now))
        return File(dir, "IMG_$stamp.jpg")
    }

    fun keptName(kept: Pasted.Kept): String = when (kept) {
        is Pasted.Kept.Saved -> "Saved"
        Pasted.Kept.NotImage -> "NotImage"
        Pasted.Kept.Unreadable -> "Unreadable"
    }

    /** The debug line after keeping: only each result's kind, never an address. */
    fun keptLine(kept: List<Pasted.Kept>): String = "kept " + kept.joinToString(", ") { keptName(it) }

    fun keptReply(kept: List<Pasted.Kept>): KeptReply = when {
        kept.any { it == Pasted.Kept.Unreadable } -> KeptReply.Failed
        kept.any { it == Pasted.Kept.NotImage } -> KeptReply.Refused
        else -> KeptReply.Fine
    }

    /** [words] in place of [field]'s selection (at its cursor when nothing is selected), the cursor just after them. */
    fun insertWords(field: TextFieldState, words: String) {
        field.edit {
            val start = selection.min
            replace(start, selection.max, words)
            selection = TextRange(start + words.length)
        }
    }
}

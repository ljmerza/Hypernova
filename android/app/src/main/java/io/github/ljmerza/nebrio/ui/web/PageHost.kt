package io.github.ljmerza.nebrio.ui.web

import io.github.ljmerza.nebrio.ui.theme.Spacing
import android.content.Intent
import android.webkit.URLUtil
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.ljmerza.nebrio.data.OpenLanes
import io.github.ljmerza.nebrio.data.Caller
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.FileRefused
import io.github.ljmerza.nebrio.data.Http
import io.github.ljmerza.nebrio.data.files.FileTransfer
import io.github.ljmerza.nebrio.data.files.TransferState
import io.github.ljmerza.nebrio.data.web.PageState
import io.github.ljmerza.nebrio.data.web.WebWords
import io.github.ljmerza.nebrio.data.web.headingFor
import io.github.ljmerza.nebrio.data.web.shownAddress
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.MarkButton
import io.github.ljmerza.nebrio.ui.components.ScreenFrame
import io.github.ljmerza.nebrio.ui.components.screenBottom
import io.github.ljmerza.nebrio.ui.files.HandOff
import io.github.ljmerza.nebrio.ui.files.TransferBar
import io.github.ljmerza.nebrio.ui.files.downloadFolder
import io.github.ljmerza.nebrio.ui.files.phoneFilesLook
import io.github.ljmerza.nebrio.ui.files.rememberPhoneHandOff
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import kotlinx.coroutines.CancellationException

internal fun phoneWebLook() = WebLook(
    ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, accent = Hue.highlight, rule = Hue.rule, pageBack = Hue.ground,
    heading = Lettering.main, body = Lettering.fine, address = Lettering.codeSmall,
    side = Spacing.side,
)

/** What the binding asks of the phone: the system's file picker, and a page's download through the app's own. */
internal class PhonePagePort : PageHostPort {
    var picker: ActivityResultLauncher<Intent>? = null
    var fetch: (String, String?, String?) -> Unit = { _, _, _ -> }

    override fun startPicker(intent: Intent): Boolean {
        val launcher = picker ?: return false
        launcher.launch(intent)
        return true
    }

    override fun download(url: String, contentDisposition: String?, mimeType: String?) = fetch(url, contentDisposition, mimeType)
}

/** The phone's frame for a web page (`ui/web` in `:sharedui`, `PageBinding`): the top bar, Back, the picker, downloads. */
@Composable
fun WebPageHost(url: String, title: String, onBack: () -> Unit, preview: Boolean = false, port: Int? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val handOff = rememberPhoneHandOff()
    val state = remember(url) { PageState(url) }
    val hostPort = remember(url) { PhonePagePort() }
    val binding = remember(url) {
        val found = OpenLanes.listenerFor(url)
        PageBinding(state, found?.first, found?.second?.let { ClientKeys(it.secret, it.certificates) }, port, hostPort)
    }
    var view by remember { mutableStateOf<WebView?>(null) }
    var download by remember { mutableStateOf<FileTransfer?>(null) }
    val look = remember { phoneWebLook() }

    hostPort.picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { binding.onPickerResult(it.resultCode, it.data) }
    // Goes through the app's downloader with no token: the address is all a page's link has (the server's own links carry their key).
    hostPort.fetch = fetch@{ address, disposition, mime ->
        val pairing = Kernel.enrolment ?: return@fetch
        val api = Caller(pairing.address, null)
        val job = FileTransfer(scope, URLUtil.guessFileName(address, disposition, mime), mime, downloadFolder(context.cacheDir, address), { target, resume, tag, progress ->
            try {
                Result.success(api.fetch(address, target, resume, tag, progress))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(FileRefused.of(Http.problemOf(e), null))
            }
        })
        download?.stop()
        download = job
        job.start()
    }

    BackHandler(enabled = state.canGoBack) { binding.goBack() }
    DisposableEffect(binding) {
        onDispose {
            binding.release()
            view?.destroy()
        }
    }

    val heading = headingFor(title, state.ownTitle, shownAddress(state.address), preview)
    ScreenFrame(
        sourceKey = "web:$url",
        title = heading.title,
        subtitleContent = { PageDetailLine(heading.detail?.takeIf { it.isNotEmpty() }, look) },
        onBack = onBack,
        actions = {
            MarkButton(Mark.Refresh, WebWords.refresh, { binding.refresh() })
            MarkButton(Mark.World, WebWords.openOutside, { binding.openOutside() })
        },
    ) { top, _ ->
        // Below the bar, as a native view can't be blurred under it, and above the gesture bar, so a page's fixed footer shows.
        PageFrame(
            state = state,
            look = look,
            onTryAgain = { binding.refresh() },
            modifier = Modifier.padding(top = top, bottom = screenBottom()),
            downloads = download?.let { job ->
                {
                    LaunchedEffect(job.state) { if (job.state is TransferState.Idle) download = null }
                    TransferBar(job, phoneFilesLook(), handOff.note, HandOff.entries.toSet(), handOff::run, handOff::openSaved, handOff::clear)
                }
            },
            page = { modifier ->
                AndroidView(modifier = modifier, factory = { ctx ->
                    WebView(ctx).also {
                        view = it
                        binding.bind(it, Hue.ground.toArgb(), url)
                    }
                })
            },
        )
    }
}

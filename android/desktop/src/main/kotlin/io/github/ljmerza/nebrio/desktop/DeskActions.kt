package io.github.ljmerza.nebrio.desktop

import io.github.ljmerza.nebrio.data.reply.LinkRules
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI

/** What Settings asks of the computer itself, so a test can stand in for it: a window on a display can't be had in one. */
interface DeskActions {
    /** Shows [folder] in the file manager; false when this system can't. Off the main thread. */
    fun openFolder(folder: File): Boolean
    fun copy(text: String)
    /** Opens a web page in the system's browser; false when this system can't. Off the main thread. */
    fun browse(url: String): Boolean = false
    /** The system's file dialog, for a prompt's attachments: what was chosen, none if it was put away. */
    fun pickFiles(title: String): List<File> = emptyList()
    /** A picture on the clipboard, saved in a file of its own to attach, or null when there's none. */
    fun clipboardImage(): File? = null
    /** The clipboard's words, or null when it has none. */
    fun pasteText(): String? = null
    /** The system's save dialog, asked where [name] goes: the file chosen, none if it was put away. */
    fun saveAs(title: String, name: String): File? = null
    /** Opens [file] in the computer's own program for it; false when this system can't. Only for what `harmlessToOpen` lets through. */
    fun openFile(file: File): Boolean = false
    /** Shows [file] in the file manager, where it is; false when this system can't. */
    fun showFile(file: File): Boolean = false
}

/** AWT's way, and on Linux the system's own way when AWT says it has none. */
object RealDesk : DeskActions {
    override fun openFolder(folder: File): Boolean {
        val awt = runCatching {
            if (!GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(folder)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (awt) return true
        return runCatching { ProcessBuilder("xdg-open", folder.path).start().waitFor() == 0 }.getOrDefault(false)
    }

    override fun browse(url: String): Boolean {
        // Only the web, whatever asks: anything else in a link has already stopped at LinkRules.target.
        if (LinkRules.target(url) !is LinkRules.Target.Web) return false
        val awt = runCatching {
            if (!GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (awt) return true
        return runCatching { ProcessBuilder("xdg-open", url).start().waitFor() == 0 }.getOrDefault(false)
    }

    override fun copy(text: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }

    override fun pasteText(): String? = runCatching {
        val clip = Toolkit.getDefaultToolkit().systemClipboard
        if (!clip.isDataFlavorAvailable(DataFlavor.stringFlavor)) null
        else (clip.getData(DataFlavor.stringFlavor) as? String)?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    override fun saveAs(title: String, name: String): File? {
        if (GraphicsEnvironment.isHeadless()) return null
        val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE)
        dialog.file = name
        dialog.isVisible = true
        val file = dialog.file ?: return null
        return File(dialog.directory ?: return null, file)
    }

    // The same two ways as a folder: AWT's, then the system's own. What this is handed was judged by harmlessToOpen first.
    override fun openFile(file: File): Boolean = openFolder(file)

    override fun showFile(file: File): Boolean {
        val shown = runCatching {
            if (!GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
                Desktop.getDesktop().browseFileDirectory(file)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        // Where AWT can't point at the file, its folder is opened: a folder runs nothing.
        return shown || file.parentFile?.let { openFolder(it) } == true
    }

    override fun pickFiles(title: String): List<File> {
        if (GraphicsEnvironment.isHeadless()) return emptyList()
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
        dialog.isMultipleMode = true
        dialog.isVisible = true
        return dialog.files.toList()
    }

    override fun clipboardImage(): File? = runCatching {
        val clip = Toolkit.getDefaultToolkit().systemClipboard
        if (!clip.isDataFlavorAvailable(DataFlavor.imageFlavor)) return null
        val image = clip.getData(DataFlavor.imageFlavor) as? Image ?: return null
        val copy = BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB)
        copy.createGraphics().apply { drawImage(image, 0, 0, null); dispose() }
        val file = File.createTempFile("pasted-", ".png")
        ImageIO.write(copy, "png", file)
        file
    }.getOrNull()
}

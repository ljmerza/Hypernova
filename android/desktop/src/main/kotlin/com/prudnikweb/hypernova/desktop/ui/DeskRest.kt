package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.Display
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.Segments
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.settings.AgentsInListRow
import com.prudnikweb.hypernova.ui.settings.AutoUpdateRow
import com.prudnikweb.hypernova.ui.settings.ServerDebugRow
import com.prudnikweb.hypernova.ui.settings.ServerFilesSection
import com.prudnikweb.hypernova.ui.theme.Faces
import com.prudnikweb.hypernova.ui.theme.FontChoice
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.TextSizes
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

// The rest of the phone's Settings in this window: this app's display choices, the server's switches and Forget.

/** [content] with its words at the size Settings → Display says; dp, and so the layout's own measures, stay. */
@Composable
fun TextSized(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * Display.textScale), content = content)
}

/** Text size, Font and Show agents in the session list. */
@Composable
internal fun DeskDisplay() {
    val words = wordsNow()
    val storage = Kernel.platform.storage
    KitScreen {
        Section(words.getString(Str.st_display), Modifier.fillMaxWidth()) {
            Panel {
                ChoiceHeading(words.getString(Str.st_text_size), words.getString(Str.st_text_size_desc))
                Segments(
                    options = listOf(
                        TextSizes.SMALL to words.getString(Str.st_text_small),
                        TextSizes.DEFAULT to words.getString(Str.st_text_default),
                        TextSizes.LARGE to words.getString(Str.st_text_large),
                    ),
                    value = Display.textScale,
                    onChange = { Display.setTextScale(storage, it) },
                )
            }
            Panel {
                ChoiceHeading(words.getString(Str.st_font), words.getString(Str.st_font_desc))
                Segments(
                    options = listOf(
                        FontChoice.Console to words.getString(Str.st_font_console),
                        FontChoice.Original to words.getString(Str.st_font_original),
                        FontChoice.Noto to words.getString(Str.st_font_noto),
                    ),
                    value = Faces.choice,
                    onChange = { Display.setFont(storage, it) },
                )
            }
            AgentsInListRow()
        }
    }
}

@Composable
private fun ChoiceHeading(title: String, body: String) {
    Column {
        Prose(title, style = Lettering.main, color = Hue.text)
        Prose(body, style = Lettering.fine, color = Hue.textMuted)
    }
}

/**
 * [hub]'s server: the switches it has (an older one says nothing of some, and they're left out, as on the phone), then
 * Forget this server with the phone's question.
 */
@Composable
internal fun DeskServerOptions(shell: Shell, hub: Station) {
    val words = wordsNow()
    val confirm = LocalAffirm.current
    val id = Kernel.activeId
    val live = Kernel.running
    KitScreen {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            hub.computer.update?.let { AutoUpdateRow(hub, it) }
            hub.computer.debug?.let { ServerDebugRow(hub, it) }
            if (hub.computer.browseOutsideWorkspaces != null) ServerFilesSection(hub)
            val question = words.getString(Str.unlist_q, hub.computer.name)
            val yes = words.getString(Str.unlist)
            val body = Ui.desk_unlist_detail.text()
            val unreached = Ui.desk_unlisted_disconnected.text()
            Button(
                words.getString(Str.unlist_computer),
                kind = ButtonKind.Danger,
                onClick = {
                    confirm(
                        AreYouSure(question, body, yes, risky = true) {
                            if (id == null) return@AreYouSure
                            // The app's scope: this page is gone before the server has answered.
                            Kernel.jobs.launch {
                                val reached = try {
                                    live?.forget()?.isSuccess ?: true
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    false
                                }
                                Kernel.forget(id)
                                shell.goHome()
                                if (!reached) shell.say(unreached)
                            }
                        },
                    )
                },
            )
        }
    }
}

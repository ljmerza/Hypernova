package io.github.ljmerza.nebrio.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import io.github.ljmerza.nebrio.ui.platform.SharedUi

/** A full page in the app it's in, titled, with a way back: the phone's own frame, or this window's ([io.github.ljmerza.nebrio.ui.platform.UiScreens.Page]). */
@Composable
fun PageFrame(sourceKey: String, title: String, onBack: () -> Unit, subtitle: String? = null, content: @Composable BoxScope.(top: Dp, source: Modifier) -> Unit) =
    SharedUi.platform.screens.Page(sourceKey, title, onBack, subtitle, content)

/** The room to leave under a page's last row. */
@Composable
fun pageBottom(): Dp = SharedUi.platform.screens.pageBottom()

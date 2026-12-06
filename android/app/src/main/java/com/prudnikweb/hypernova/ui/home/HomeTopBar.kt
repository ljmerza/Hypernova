package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.usage.UsageClock
import com.prudnikweb.hypernova.ui.usage.UsagePanel
import com.prudnikweb.hypernova.ui.usage.UsageSection
import androidx.compose.ui.res.stringResource

// The top bar, the filter chip and the usage pop-up's own state are drawn from StartScreen.kt: every declaration beyond
// the contract has to be private, and a private top-level declaration can't be reached from another file (see NOTES.md).

/** The usage pop-up's drawing at a fixed moment (a test draws it directly). */
@Composable
internal fun UsageSheetBody(sections: List<UsageSection>, now: Long, clock: UsageClock, onDismiss: () -> Unit) {
    PopupSheet(stringResource(R.string.allowance), onDismiss, scroll = false) {
        UsagePanel(
            sections, now, clock, atlasUsageLook(),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

package com.prudnikweb.hypernova.ui.activity

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import com.prudnikweb.hypernova.data.activity.ActivityReport
import com.prudnikweb.hypernova.data.activity.FakeServer
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.activity.Samples
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MotionAndRulesTest {
    private fun hours(h: Long) = Samples.full()
        .put("timeUse", JSONObject().put("summedMs", h * Samples.H).put("elapsedMs", 0).put("helperMs", 0)).toString()

    private fun refresh(look: ActivityLook, expectEased: Boolean) {
        val juniper = FakeServer("juniper") { Fetched.Report(hours(2)) }
        page(look = look, servers = arrayOf(juniper)) { state ->
            onNodeWithTag(ActivityTags.Hours, useUnmergedTree = true).assert(hasText("2h"))
            juniper.answer = { Fetched.Report(hours(40)) }
            mainClock.autoAdvance = false
            state().retry()
            repeat(15) { mainClock.advanceTimeByFrame() }
            val now = onNodeWithTag(ActivityTags.Hours, useUnmergedTree = true)
            if (expectEased) {
                now.assert(hasText("2h").not())
                now.assert(hasText("40h").not())
            } else {
                now.assert(hasText("40h"))
            }
            mainClock.autoAdvance = true
            waitForIdle()
            onNodeWithTag(ActivityTags.Hours, useUnmergedTree = true).assert(hasText("40h"))
        }
    }

    @Test fun numbersEaseToNewValues() = refresh(testLook.copy(reducedMotion = false), expectEased = true)

    @Test fun reducedMotionJumpsStraightThere() = refresh(testLook, expectEased = false)

    @Test fun uiImportsNothingPlatformSpecific() {
        val dir = File("src/main/kotlin/" + ActivityLook::class.java.packageName.replace('.', '/'))
        val files = dir.listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (f in files) for (line in f.readLines()) {
            if (!line.startsWith("import ")) continue
            val what = line.removePrefix("import ").trim()
            assertTrue(
                what.startsWith("androidx.compose.runtime.") || what.startsWith("androidx.compose.foundation.") ||
                    what.startsWith("androidx.compose.animation.") || what.startsWith("androidx.compose.ui.") ||
                    what.startsWith(ActivityReport::class.java.packageName + ".") || what.startsWith("kotlin."),
                "${f.name}: $line",
            )
        }
    }

    @Test fun dataUsesOnlyRuntimeFromCompose() {
        val files = File("src/main/kotlin/" + ActivityReport::class.java.packageName.replace('.', '/')).listFiles { f -> f.extension == "kt" }.orEmpty()
        for (f in files) for (line in f.readLines()) {
            if (line.startsWith("import androidx.")) assertTrue(line.startsWith("import androidx.compose.runtime."), "${f.name}: $line")
        }
    }
}

package com.prudnikweb.hypernova.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import org.robolectric.RuntimeEnvironment
import com.github.takahirom.roborazzi.captureRoboImage
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalAffirm
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.Launcher
import com.prudnikweb.hypernova.ui.components.EnterKeyPref
import com.prudnikweb.hypernova.ui.components.LocalFrost
import com.prudnikweb.hypernova.ui.components.Layer
import com.prudnikweb.hypernova.ui.home.CardSwipePref
import com.prudnikweb.hypernova.ui.home.CardSwipes
import com.prudnikweb.hypernova.ui.session.TopBarChoice
import com.prudnikweb.hypernova.ui.session.TopBarPref
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.MotionChoices
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

/**
 * What a screen test watches besides the hub: what the screen asked the app to open ([opened],
 * "session:s-build", "terminal:s-deploy"), its toasts and its confirms.
 */
class AppSpy {
    val opened = mutableListOf<String>()
    val toasts = mutableListOf<String>()
    val confirms = mutableListOf<AreYouSure>()

    val opener = Launcher(
        chat = { opened += "session:$it" },
        moveChat = { opened += "switch:$it" },
        documents = { root, _ -> opened += "files:$root" },
        document = { opened += "file:$it" },
        peek = { path, port, _ -> opened += "preview:${path ?: port}" },
        browse = { url, _ -> opened += "web:$url" },
        tty = { opened += "terminal:$it" },
        agent = { s, a -> opened += "agent:$s/$a" },
        providers = { opened += "providers" },
        provider = { id, _ -> opened += "provider:$id" },
        connectionLog = { opened += "connectionLog" },
        settings = { opened += "settings:$it" },
        signIn = { opened += "signIn" },
        mcpServers = { opened += "mcpServers:$it" },
        pickFiles = { root, _, key -> opened += "pick:$key:$root" },
        tips = { opened += "tips" },
        isolatedSettings = { opened += "isolatedSettings:${it.computer.name}" },
    )
}

/**
 * The app's frame for one screen, as RootScreen.kt gives it: the blur state, the opener, the app's scope,
 * toasts and confirms, voice typing, over the app's background colour (the cosmos isn't drawn). Not
 * HypernovaTheme itself: Robolectric's PowerManager has no thermal listener. Its motion is the
 * reduced one, so pictures don't depend on where an animation was.
 */
@Composable
fun Harness(spy: AppSpy, content: @Composable () -> Unit) {
    val haze = remember { HazeState() }
    val scope = rememberCoroutineScope()
    run {
        CompositionLocalProvider(
            LocalMovement provides MotionChoices(subdued = true),
            LocalFrost provides haze,
            LocalLauncher provides spy.opener,
            LocalLifeScope provides scope,
            LocalFlash provides { spy.toasts += it },
            LocalAffirm provides { spy.confirms += it },
            com.prudnikweb.hypernova.ui.LocalVoiceTyping provides com.prudnikweb.hypernova.ui.voice.PhoneVoiceTyping,
        ) {
            // The background is the blur's farthest source, beside the screen as the cosmos is (a
            // blur can't draw a source it sits inside).
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Hue.ground).hazeSource(haze, zIndex = Layer.SKY))
                content()
            }
        }
    }
}

/** The Settings tab and its sub pages as RootScreen.kt shows them, by [StationViewModel.nav]; other screens draw nothing, the stack says they opened. */
@Composable
fun SettingsHost(vm: com.prudnikweb.hypernova.data.StationViewModel) {
    when (val r = vm.navigator.current) {
        com.prudnikweb.hypernova.data.Screen.Front -> com.prudnikweb.hypernova.ui.settings.OptionsTab(vm, top = androidx.compose.ui.unit.Dp(0f))
        // The root shows the tips page itself (RootScreen.kt), as here.
        com.prudnikweb.hypernova.data.Screen.Tips -> com.prudnikweb.hypernova.ui.tips.TipsScreen(onBack = { vm.navigator.back() })
        else -> com.prudnikweb.hypernova.ui.settings.SettingsSubPage(r, vm, onBack = { vm.navigator.back() })
    }
}

val context: Context get() = RuntimeEnvironment.getApplication()

fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

/**
 * Each test's start: the samples' clock now ([Samples.NOW]), and the settings kept on the phone
 * back to their defaults (each is one state for the whole app, so one test's choice would
 * otherwise reach the next). And FileProvider's roots forgotten: it keeps them per authority in a
 * static, for the whole process, which on a phone is right, but here each test has a temp folder of
 * its own, so the first test's roots would refuse every later test's files.
 */
fun resetPrefs() {
    Samples.NOW = System.currentTimeMillis()
    (androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear()
    EnterKeyPref.set(context, EnterKey.Send)
    TopBarPref.set(TopBarChoice.DEFAULT)
    CardSwipePref.set(context, CardSwipes())
    com.prudnikweb.hypernova.ui.home.HomeFilterPref.set(context, com.prudnikweb.hypernova.ui.home.HomeFilter.NONE)
    com.prudnikweb.hypernova.ui.term.TermEnginePref.set(context, com.prudnikweb.hypernova.ui.term.TermEngine.Xterm)
    com.prudnikweb.hypernova.ui.home.HomeSortPref.set(context, com.prudnikweb.hypernova.ui.home.HomeSort.DEFAULT)
    com.prudnikweb.hypernova.ui.home.HomeFoldPref.reset(context)
    // "Show agents in the session list" is on, as on a new install: read again from the prefs, which the lines above reset.
    com.prudnikweb.hypernova.data.AgentsInList.forgetKept()
    // A card menu's "Show agents" or "Hide agents" for one session is kept on the phone: back to none, then read afresh.
    com.prudnikweb.hypernova.data.AgentFoldState.of(context.storage, com.prudnikweb.hypernova.data.HomeFolds.ONE).unflipAll()
    com.prudnikweb.hypernova.data.AgentFoldState.forgetKept()
    com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).choose(com.prudnikweb.hypernova.data.voice.SpeechChoice.Standard)
    // The mic's first tip over the box shows once, and SpeechSettings is one for the whole run, so only the first test
    // to draw a box had it: in a picture it came and went with the tests before (logout_confirm, chat_message_menu). Off.
    com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    com.prudnikweb.hypernova.data.NotificationPrefsStore.set(context.storage, com.prudnikweb.hypernova.data.NotificationPrefs())
    com.prudnikweb.hypernova.ui.theme.FontPref.set(context, com.prudnikweb.hypernova.ui.theme.FontChoice.Console)
    com.prudnikweb.hypernova.data.ViewerTextStore.set(context.storage, com.prudnikweb.hypernova.data.ViewerText())
    // Every tip seen, so Home's note about them stays out of every other picture (TipsScreensTest sets its own).
    com.prudnikweb.hypernova.ui.tips.TipsSeen.set(context, com.prudnikweb.hypernova.ui.tips.Tips.ids)
}

/** A node whose click TalkBack names [label] (onClickLabel): buttons drawn without text of their own. */
fun hasClickLabel(label: String) = androidx.compose.ui.test.SemanticsMatcher("click label is '$label'") {
    it.config.getOrNull(SemanticsActions.OnClick)?.label == label
}

/**
 * A node that is on screen: a layout that measures several variants and places one (the New session
 * sheet's chips, ChipRow) leaves the others in the semantics tree, unplaced.
 */
fun isPlaced() = androidx.compose.ui.test.SemanticsMatcher("is placed") { it.layoutInfo.isPlaced }

/**
 * Home's New session in the top bar, whichever way it shows (its words, "New", or its plus alone:
 * the bar gives way short of room), the one placed.
 */
fun newSessionButton() = (androidx.compose.ui.test.hasText(str(com.prudnikweb.hypernova.R.string.fresh_chat)) or
    androidx.compose.ui.test.hasContentDescription(str(com.prudnikweb.hypernova.R.string.fresh_chat))) and isPlaced()

/** A node whose TalkBack sentence starts with [prefix] (a picker's row: "High. Thinks things through."). */
fun saidStartsWith(prefix: String) = androidx.compose.ui.test.SemanticsMatcher("said starts with '$prefix'") { n ->
    n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(prefix) }
}

/** The TalkBack actions a node offers besides its click (a Home card's swipes), by their labels. */
fun SemanticsNodeInteraction.customActions(): List<String> =
    fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

/** Where [text]'s node starts down the screen (a card's top in the merged tree). */
fun ComposeContentTestRule.topOf(text: String): Float =
    onNode(androidx.compose.ui.test.hasText(text)).fetchSemanticsNode().boundsInRoot.top

/** Where a node TalkBack names [said] starts down the screen (a seam, which has no text of its own). */
fun ComposeContentTestRule.topOfSaid(said: String): Float =
    onNode(androidx.compose.ui.test.hasContentDescription(said)).fetchSemanticsNode().boundsInRoot.top

/** The screen as a picture, compared with (or recorded as) app/src/test/snapshots/[name].png. */
fun ComposeContentTestRule.snap(name: String) {
    waitForIdle()
    onRoot().captureRoboImage("src/test/snapshots/$name.png")
}

fun SemanticsNodeInteraction.snap(name: String) = captureRoboImage("src/test/snapshots/$name.png")

<!-- Modified by Leonardo Merza, 2026. See NOTICE. -->
# Hypernova on more platforms

Research for the owner's line of 2026-10-15: "I don't want to limit this to platforms for now
because we will lose potential audience" (DECISIONS, "More platforms, planned before built").

This began as a plan only: nothing here was built or migrated when it was written, except where a
section says so ("The shared module", the Linux host). Read it, pick
what you want, and then we start. Facts about outside things (Apple, Kotlin, Tauri) carry a
source link. Facts about our own code come from reading this repo on 2026-10-16; the Mac app and Lens it names have since left the repository.

## The short answer

**Do the web app first, then iOS, with the Linux and Windows hosts in between and after.**

- **Web app.** A page the Mac's own daemon serves. Open it in any browser, or put it on the
  home screen like an app. About 5 weeks. It reaches iPhone, iPad, Windows, Linux and every
  other Android in one go, with no App Store and no review.
- **iOS app.** Share the Android app's screens with Kotlin Multiplatform (Compose
  Multiplatform), instead of writing it all again in Swift. About 10 weeks. It is the real
  answer for iPhone users, but it is the biggest job here.
- **Linux and Windows hosts.** Today the "host" has to be a Mac. A small platform layer in the
  daemon (about 2 to 3 days of it is already planned for Linux, in `ON-DEVICE.md`) lets the
  daemon run on a Linux or Windows computer. A tray app for each is the second half.

The audience argument has two sides: the people who hold the **phone** (Android now; iPhone is
most of the rest) and the people who own the **computer** that runs Claude Code (Mac now;
Windows and Linux are most of the rest). The web app helps the first side fast. The hosts help
the second.

## The shared module (step 1 of the desktop plan, done 2026-11-01)

The owner chose a desktop app that connects, lists sessions and approves, on Android's Kotlin and for
Android and the desktop JVM only (docs/DECISIONS.md, "A shared Android and desktop module"). Step 1 moved
the data layer into a Gradle module of its own, with the phone app's behaviour unchanged.

**Layout**, all under `android/` (the Gradle root, so CI's `android/**` paths and the release need nothing new):

| Where | What |
|---|---|
| `shared/src/commonMain/kotlin/.../data/` | The data layer, 74 files, package `com.prudnikweb.hypernova.data` as before: `LiveHub`, `Core`, `LanRoute`, `Protocol`, `Models`, `Api`, `ServerNotes`, `ChatRepo`, `ChangesModel`, the words. `Seams.kt` is what it asks of the platform. `Str.kt` names the strings it uses. |
| `shared/src/commonTest/` | Plain tests (run on both targets), and the off-Android device for the hub's tests: `live/TestDevice.kt`, `live/HubRig.kt`. |
| `shared/src/hubTest/` | The tests of the real `LiveHub` against `FakeDaemon` that need nothing of Android. They compile twice: in `:shared` on `TestDevice`, and in `:app` on Robolectric with the app's own `HubRig`, so Android's side of every seam stays under them. |
| `app/src/main/java/.../data/` | What is truly Android: `AndroidPlatform.kt` (the seams), `StringIds.kt` (`Str` to `R.string`), `ComputerResources`, `AndroidCore`, `AndroidNotifier`, `NoteNotifications`, `HubViewModel`, `NotifyActions`, `AppUpdater`, `Pasted`, `Picked` (with `Thumbs`), `voice/` (the recognizer: `AndroidSpeech`, `SpokenSession`, `SpeechCalls`), `MarkReadOnScreen`. |

**The toolchain**, checked by building it (the warning in section 2 about Kotlin 2.4.21): Kotlin 2.4.21, AGP 9.2.0 with
its `com.android.kotlin.multiplatform.library` plugin and `jvm("desktop")` all work together. JetBrains'
`org.jetbrains.compose.runtime:runtime:1.12.1` gives common code `mutableStateOf`, `Immutable` and snapshots on
both targets. On Android it resolves to `androidx.compose.runtime` 1.12.1, the version Haze already brought in: the
app's runtime classpath stayed the same 133 modules when `:shared` was added. With only JVM targets, `commonMain`
sees the JDK, OkHttp and org.json (the platform's on Android, the library on desktop) as they are. The Compose
compiler plugin runs on `:shared` too, so its classes keep the stability the screens read. `:app` marks `:shared` as a
Kotlin friend: without it, a nullable property checked on one line isn't known non-null on the next across
the module line (dozens of places).

**The seams** (`Seams.kt`), each what the code called on Android before, with the same names where it can be:
`Strings` (with `Str`, `Plural`), `Storage`/`Prefs`/`PrefsEditor`, `Ticks`, `MainThread`, `Log`, `AppInfo`, `DeviceInfo`,
`NetworkWatcher`, `ScreenWatcher`, `RetryAlarm`, `DeviceKeys`, `NoteNotifier`, `Notifier`,
`BackgroundLink`, with `Platform` to hand them over and `Watch` to stop a watch. `ComputerWords` is now plain Kotlin;
its Android half, the Resources that reword themselves, is `ComputerResources`. `readableLine` and the markdown table
parser came down from `ui/components`, and `ChatRepo` and `ChangesRepo` from `ui`, so `data` imports nothing of `ui`.

Step 2 is below, "The desktop app". `HubViewModel` is still Android's. The drawing the two apps share came later: the next section.

## The shared drawing (2026-11-03)

`android/sharedui`: Atlas and the chat, drawn once for the phone and the desktop (docs/DECISIONS.md, "The chat on the desktop"). It has only `commonMain`, so nothing in it can name `android.*`, `R` or `java.awt`, and it depends on `:shared` for the data.

| Package | What |
|---|---|
| `ui.platform` | `UiPlatform.kt`, the only way out to an operating system, and the short ways to it (`Words.kt`, `Device.kt`) |
| `ui.theme` | `Tokens.kt` (the palette, `HN`, `Motion`, the type scale), `Text.kt` (`HText`, `MotionPrefs`) |
| `ui.fx` | `Ambient.kt` (the one clock), `Pace.kt`, `Countdown.kt` |
| `ui.components` | The kit: `Primitives.kt` (`Seam`, `Planet`, `GlassCard`, `Pill`, `StatusChip`, `ConnectionChip`), `Fields.kt`, `Icons.kt`, `Marks.kt`, `FitRow.kt`, `SessionMeta.kt`, `Thinking.kt`. The phone's own `ui/components` (dialogs, the blur, the scaffold) shares the package name, so its screens' imports stayed |
| `ui.chat` | `Transcript.kt` (the rows that aren't messages, and the approval card), `ChatRender.kt` (the messages' look and calls), `QuestionSteps.kt`, `ToolRuns.kt`, `ToolRunRow.kt`, `AskStack.kt`, `ChatTimeLabel.kt`, `ChatFollow.kt` (following the tail, Show earlier) |
| `ui.settings` | `AgentRulesParts.kt` (an agent's permission rules, as items for a shell's own list, asking through `RulesHost`) |
| `ui.activity`, `ui.later` | The activity report and the send-later controls, written from a description and kept as they came (only `package` and `import` lines changed), with the data parts in `data.activity` and `data.later`. Each app gives them a place: `ui/settings/StatisticsScreen.kt` (the phone), `desktop/.../ui/ActivityPane.kt`; the sheets and rows round them are `ui/later/LaterHost.kt`, shared. `data.later` and `data.activity`'s `State.kt` are in `sharedui`, as they use more of Compose's runtime than `:shared` allows |
| `ui.nav` | `BottomNav.kt`: the bottom navigation, written from a description and kept as it came (only `package` and `import` lines changed). No longer used since the Console look's tabs (2026-11-10, LATER L152) |
| `ui.console` | The Console look's pieces (`ConsoleLook.kt`, `ConsoleWords.kt`, `ConsoleBoxes.kt`, `ConsoleBars.kt`, `ConsoleRows.kt`): the tag, the state and title lines, keys and values, the card, the answers, the bar and its keys, the tabs, the status band, the message box's frame, a list's row, choices, a switch's and a tick's marks, a text box's frame, a note, an empty state, a fact and a section (`ConsoleParts.kt`, CHANGE-10), written from a description and kept as they came (only `package` lines changed; tests in `:desktop`). A kit like `ui.components`, knowing nothing of the app, so the kit below may draw with it (`sharedui-layers`). Everything they draw in comes through a `ConsoleLook`: `atlasConsoleLook()` in `ui/theme/ConsoleAtlas.kt` fills it from Atlas's tokens, and `popupConsoleLook()` beside it is a pop-up's, provided as `LocalConsole` by the pop-ups' window so the kit's parts inside draw in the Console look (`HText`, `Pill`, `Seam`, `GlassCard`, `Segmented`, the rows and fields). Home (`app/.../ui/home/HomeScreen.kt`, `TabBar.kt`), the chat's frame (`app/.../ui/session/SessionScreen.kt`, `sharedui`'s `ui/session/StatusBand.kt`) and every pop-up use them; the desktop's pop-ups are the shared ones, its panes don't yet (docs/DESIGN.md, "The Console look") |
| `ui.usage` | `UsagePanel.kt`, `Model.kt`, `Logic.kt`: Home's usage pop-up, written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`). The phone feeds it in `home/UsageCards.kt` |
| `ui.voice`, `data.voice` (`:shared`) | Voice typing, written from a description and kept as it came: the key, the panel and the notes in `ui.voice`, the gesture, the box and the stitching of the recognizer's sessions in `data.voice`, with the words in `TalkWords.kt` and only `:app`'s `data/voice/` touching `android.speech`. Tests in `:desktop` and, for the recognizer's side through a fake, `:app`. The phone gives it Atlas and the permission dialog in `ui/voice/VoiceHost.kt`; the desktop has no voice |
| `ui.providers`, `data.providers` (`:shared`) | The agents and providers page and the provider editor with its model list (`Overview.kt`, `Editor.kt`, `Controls.kt`; `BackendWords.kt`, `Rules.kt`, `Model.kt`), written from a description and kept as they came (only `package` and `import` lines changed; tests in `:desktop`). The phone feeds and frames them in `app/.../ui/settings/ProvidersHost.kt`; the desktop doesn't show them yet |
| `ui.files` | The folder browser, a file's view and the download's bar (`FilesBrowser.kt`, `FileView.kt`, `TransferBar.kt`, `Pieces.kt`, `FilesLook.kt`), written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`), with the data parts in `data.files` in `:shared`. The phone frames them in `app/.../ui/files/FilesHost.kt` and hands a finished download to Android in `PhoneHandOff.kt`. `FileSize.kt` is the older size words the attachments still use |
| `ui.viewer` | What a host of the file view shares that isn't the sealed part: `MarkdownReading.kt`, the Reading view's rows (the chat's Markdown drawing, with a wide table or code block scrolling sideways in its row). The text's zoom and wrapping are kept by `data/ViewerText.kt` in `:shared` |
| `ui.changes`, `data.changes` (`:shared`) | A session's changes: the list and one file's differences (`ChangesView.kt`, `ChangesState.kt`, `ChangesLook.kt`), written from a description and kept as they came (only `package` and `import` lines changed; tests in `:desktop`), with reading the server's answers, the code colouring's scanner and the words in `data.changes`. `data/ChangesRepo.kt` makes the two requests. The phone frames them in `app/.../ui/changes/ChangesHost.kt`. The desktop still says this is on the phone |
| `ui.web` | A web page's frame (`PageFrame.kt`: the load line, the failed page, the place for a download), written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`), with the decisions and words in `data.web` in `:shared`. The phone gives it a real web view in `app/.../ui/web/PageHost.kt` and `PageBinding.kt`, the only file that names `android.webkit`. The desktop has no web view, so it doesn't use it yet |
| `ui.share`, `data.share` (`:shared`) | Sharing into the app: the share screen and its list (`SharePage.kt`, `ShareDestinations.kt`), and in `:shared` what a share hands over, where it can go, the copies of its files, the hand-over to the New session sheet, the delivery and the launcher's recent folders; written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`), its look and words from the host. The phone's `app/.../ui/share/` holds the part's Android side (`ShareLaunch`, `sharedContentOf`, `ShortcutPublisher`) and its host (`ShareActivity`, `SharePhone.kt`). The desktop has no share target, so it doesn't use it |
| `ui.term`, `data.term` (`:shared`) | A session's live terminal, as far as it's shared: the panel, the key row and the screen's state in `ui.term`; the page's frame queue, its pacing, keys and words in `data.term` (written from a description and kept as they came; tests in `:desktop`). The web view that draws the terminal, the input view and the socket are `:app`'s (`ui/term/`). The phone frames it in `ui/term/TerminalHost.kt`. The desktop has no terminal yet |
| `ui.components` | The kit: `KitButtons.kt`, `KitInputs.kt`, `KitBoxes.kt` and `KitRows.kt` (docs/DESIGN.md, "The kit", since 2026-11-10: every screen's buttons, text boxes, containers and rows, over `ui.console`'s pieces, `kit-only` below); the older kit they replace screen by screen: `Primitives.kt` (`Seam`, `Planet`, `GlassCard`, `Pill`, `StatusChip`, `ConnectionChip`), `Fields.kt`, `Icons.kt`, `Marks.kt`, `FitRow.kt`, `SessionMeta.kt`, `Thinking.kt`, `Rows.kt` (`FieldLabel`, `ToggleRow`, `NavRow`, `InfoRow`, `ConfirmDialog`, `Segmented`), `Popups.kt` (`GlassDialog`, `GlassSheet`), `AgentWords.kt`. The phone's own `ui/components` (dialogs, the blur, the scaffold) shares the package name, so its screens' imports stayed |
| `ui.chat` | `Transcript.kt` (the rows that aren't messages: thinking, terminals, agents, diffs, notices, and the approval card), `ChatRender.kt` (the messages' look, `chatLook()`, what a tap or a copy does, `rememberChatCalls()`, and the app's own words round `ui.reply`: `UserMessage`, `AssistantMessage`, `ToolRow`, `Markdown`, `CodeBlock`), `LinkAsk.kt` (where a link goes, and the question), `QuestionSteps.kt`, `ToolRuns.kt`, `ToolRunRow.kt`, `AskStack.kt`, `ChatTimeLabel.kt`, `ChatFollow.kt` (following the tail, Show earlier) |
| `ui.reply`, `data.reply` (`:shared`) | The chat's messages: the owner's, Claude's replies and tool rows, in the "Console, spaced" look (`ChatLook.kt`, `ChatRows.kt`, `ReplyViews.kt`, `InlineText.kt`, `TableBox.kt`, `TableWidths.kt`), with reading Markdown, tables and the link and picture-path rules in `data.reply` (`ReplyBlocks.kt`, `ReplyTables.kt`, `LinkRules.kt`), written from a description and kept as they came (only `package` and `import` lines changed; tests in `:desktop`). The look and calls come from `ui/chat/ChatRender.kt`; the plan card, the message menu and Files' Reading view draw Markdown through it too |
| `ui.session` | A session's screen, as far as it's moved. `ChatList.kt` (what the list shows, following its tail, Show earlier), `TranscriptItem.kt` (one item), `SessionWords.kt` (what's said of a session, what can be changed), `TerminalTextCard.kt`, `StatusBar.kt`, `StatusModel.kt`, `TodoPanel.kt`, `SessionSheetModel.kt`, `SessionInfoModel.kt`, `TopBar.kt`, `UsageStrip.kt`, `ChatUsage.kt`, `AttachParts.kt`, `AlwaysSheet.kt`, `ChatSheet.kt`, `WhyAsked.kt`, `WithMessageMenu.kt`. Same package as the phone's, so its screens' imports stayed |
| `ui` | `Locals.kt`: `LocalToast`, `LocalAppScope`, `Opener`: what a screen asks of the app round it. The desktop's `Opener` says what it has no screen for is on the phone. `LocalVoiceTyping`: voice typing for a shared box (the session sheet's BTW tab), the phone's `ui/voice/PhoneVoiceTyping.kt`; none on the desktop |

**The seams** (`UiPlatform`), each implemented in `app/.../ui/AndroidUiPlatform.kt` and `desktop/.../DesktopUiPlatform.kt` and handed over once, with `SharedUi.install`, before anything draws:

| Seam | What it asks | Phone | Desktop |
|---|---|---|---|
| `UiWords` | The app's words by `Str`, `Plural`, and as a `Strings` | Compose's `stringResource`, through `StringIds` | `DesktopStrings`, reworded for the computer on screen |
| `UiFonts` | Manrope and JetBrains Mono at a weight; what mono asks of its font | `res/font`; nothing | The copies in its resources; ligatures off |
| `UiDevice` | Haptics, the clipboard, how tall the window is, a blurred glow | The view's, the context's, `LocalConfiguration`, `BlurMaskFilter` | None, AWT's, the window's, Skia's |
| `UiInput` | How tall a pill is to the touch, a hand and a ring on a pill, a long press on code, selecting output, the Enter key, what opens a message's menu | 48 dp, none, copies it, a long press on the row, `EnterKeyPref`, a long press | 0, both, nothing (a mouse selects), `SelectionContainer`, its own `EnterKeyPref`, the other mouse button |
| `UiClock` | The locale and 12 or 24 hours; a skeleton's pattern | `DateFormat` | The locale's short time; English's order for the chat's skeletons, as `getBestDateTimePattern` is JDK 19's and this builds for 17 |
| `UiDiagrams` | A closed mermaid block | `Mermaid.kt`, the web view | Says it's a diagram, and shows its source |
| `UiOverlays` | The window a floating card comes up in. The card is shared | `GlassWindow`: Android's dialog window, the app behind blurred | A popup over the window, dimmed, in the middle |
| `UiOwner` | The owner's own check, and why what's behind it isn't offered | `OwnerCheck`: the fingerprint or the screen lock | None: it never calls `onOk`, and says to use the phone. A check that can't pass, so nothing is weakened |
| `UiImages` | A picture's preview, and those kept by path | `Picked`, `Thumbs` | Skia's decoder, and the last 40 |

**The toolchain, checked with a dependency report before anything moved:** a new Kotlin Multiplatform module with JetBrains' Compose coordinates added six modules to `:app`'s runtime classpath, each only a pointer to AndroidX's same 1.12.1 artifact: `foundation`, `foundation-android`, `foundation-layout`, `foundation-layout-android`, `animation` and `animation-android` under `org.jetbrains.compose`, a `.pom` and a `.module` with no jar or aar. `:sharedui` takes those two as `compileOnly` in `commonMain`, AndroidX's in `androidMain` at the app's BOM and JetBrains' in `desktopMain`. `:app`'s classpath is then the same list, debug and release, plus the project itself, compared line by line. JetBrains' `ui`, `runtime` and `runtime-saveable` were already there, through Haze. The release APK went from 10163069 to 10179521 bytes: the words' `Str` entries and their ids, and the seams' classes.

**A new string in the shared drawing** is a line in `Str.kt` (or `Plural`) and in `StringIds.kt`, as for the data layer, and `WordsTest` holds it to the phone's text. `:app` and `:desktop` are the module's Kotlin friends, as `:app` is `:shared`'s.

**What the desktop's chat doesn't have yet,** for the parity list: the terminal, the usage strip and the session sheet's tabs, a message's menu (Copy, Quote, Rewind, its exact time), the "/" list, `/btw` and its card, voice, attaching files and their pictures, This session on an ask, a terminal's other menus (`MenuCard`), the status bar and to-do list, a blocked session's card and Continue, the switch line, an agent's own screen, opening a file, previews. What opens one of these from the chat says it's on the phone.
**What the desktop's session doesn't have yet,** for the parity list: the terminal, `/btw` and its card, voice, Always and This session on an ask, a terminal's other menus (`MenuCard`), a blocked session's card and Continue, the switch line and the switch itself, an agent's own screen, opening a file, What changed, previews. What opens one of these says it's on the phone.

**The session screen's size on the phone:** the release APK went from 10284273 to 10349813 bytes (65540 more): the words' `Str` entries and their ids, and the seams' classes.

**How the sheet and the menu reach the desktop:** `SessionSheetBody` is the sheet's content, whatever it opens in. Floating cards are shared (`Popups.kt`) with each system's window behind `UiOverlays`. What's awkward: `Opener` is a class of lambdas rather than a small interface, kept because the phone's tests build it, and its words on the desktop come from `Ui`, so they can't be `Str`s. `UiOwner` holds the fingerprint on the phone. The owner has since said there'll be no fingerprints (CLAUDE.md, 2026-11-04), and another branch is taking them away: the seam should go with them. A few of the phone's words exist twice for the moment (LATER L132). A `TextFieldState` box stayed the phone's, for its keyboard's pictures: the desktop's is `Field`, so the two boxes share what's round them, and not the box.

## The rules' checks (2026-11-03)

CLAUDE.md's table of what each module never holds, with a failing check behind it: `.github/workflows/arch-check.yml`, on every push and pull request. A broken rule names the file, the rule and what to do.

```bash
scripts/arch-check.py                                # every rule below but the list's comparison: about 2 seconds, nothing compiled
scripts/test-arch-check.py                           # plants each kind of breach in a copy of the sources: about 30 seconds
scripts/test-arch-check.py --gradle                  # the same for the list's comparison, in a copy of the build files: about a minute
cd android && ./gradlew :app:checkRuntimeClasspath   # the list against the real build: under a minute, nothing compiled
cd android && ./gradlew :app:writeRuntimeClasspath   # after a chosen change: commit the lists with it
```

| Rule | What fails |
|---|---|
| `sharedui-common-only` | A source set beside `commonMain` in `sharedui`; `android.*`, `androidx.activity`, `java.awt`, `javax.swing`, `R`, `expect` or `actual` in it |
| `sharedui-layers` | `ui.theme`, `ui.fx`, `ui.components`, `ui.platform` or `ui.console` naming any other `ui` package. Features may name them; since 2026-11-10 `ui.console` is one of them, so the kit draws with its pieces |
| `shared-no-ui` | `android.*`, `java.awt`, `javax.swing`, `R`, `ui`, `desktop` or Compose beyond state anywhere in `shared/src`, its tests too. `androidx.compose.runtime`'s state is allowed by name (`SHARED_RUNTIME_STATE`), and `@Composable` only in `FullTextSearch.kt`, which draws nothing |
| `desktop-no-kit` | A top-level declaration anywhere in `android/desktop`, private or not, named as anything `sharedui` shows the shells. The names come from `sharedui`'s own files |
| `one-hn` | An `object HN`, or a class of that name, at any depth, outside `sharedui` |
| `phone-sharedui-same-name`, `desktop-sharedui-same-name` | A top-level composable or class in a shell's `ui/` with the name of one in `sharedui` |
| `phone-desktop-same-name` | A top-level composable or class in both shells' `ui/`: a copy that never went through `sharedui`. A window's root and anything called `...Screen` don't count, as each system lays those out its own way |
| `same-file-same-package` | The same file name and `package` in two of `app`, `shared`, `sharedui` and `desktop`, main code only: they clash at dex as the same `XKt`. Tests may: each target's `HubRig.kt` is on purpose |
| `app-classpath` | `classpath-debug.txt` or `classpath-release.txt` missing from `android/app`, or JetBrains' `foundation` or `animation` in them (`animation-core` stays: Haze brings it). `:app:checkRuntimeClasspath` fails when either list differs from the build's graph, versions included |
| `no-biometric` | `BiometricPrompt`, `BiometricManager`, `FingerprintManager`, `OwnerCheck`, `android.hardware.biometrics`, `androidx.biometric`, a key that needs the screen lock or a credential prompt, in any module's code or tests; `USE_BIOMETRIC`, `USE_FINGERPRINT` or `androidx.biometric` in the manifest, the build files or the classpath lists (CLAUDE.md, "No fingerprints or screen locks"). Comments and strings don't count. Notifications' `setAuthenticationRequired` isn't one of these: `docs/DECISIONS.md`, "No fingerprints or screen locks" |
| `previews-ignored` | `.*-preview/` gone from `.gitignore` |
| `screen-side-margin` | A number at the sides of a screen's edge in the phone's `ui/` or `sharedui`'s `ui/`: a list's `contentPadding`, or a `.padding` in a list item (`animateItem`), a scrolling column (`verticalScroll`), a screen's content (`fillMaxSize`, `hazeSource`, `then(source)`), a bar under the status bar (`top = top`, `status`), a section's `Seam` or a `...Card` call. A padding after the chain has drawn a surface (a fill, a clip, a ring, glass, a touch target) is that surface's own and passes. Take the margin from `components/ScreenEdges.kt` (docs/DESIGN.md, "Spacing"). `MARGIN_ALLOWED` names the exceptions, each with why, and an entry no longer needed fails. The desktop isn't checked: its window is its own layout |
| `kit-only` | A screen in the phone's `ui/` or `sharedui`'s `ui/` building a button, an input or a container by hand where the kit has one (docs/DESIGN.md, "The kit"; owner, 2026-11-10): a call of `Pill`, `GlassCard`, `GlassSheet`, `GlassDialog`, `GlassWindow`, `Field` or `BasicTextField`, or a clickable, selectable or toggleable modifier chain that draws its own outline and fill (`.border` and `.background`, or `glassChoice`, `frostedGlass`, `popupGlass`). Not checked: the kit's own files (`sharedui`'s `components/`, `console/`, `theme/`, `fx/`, `platform/`, the phone's `components/`), the sealed parts with looks of their own (`activity`, `changes`, `files`, `later`, `message`, `nav`, `providers`, `reply`, `term`, `usage`, `voice`, `web`), and the desktop's panes. Today's uses are counted per file and kind in `KIT_ALLOWED`: one more fails, and one fewer fails until its count comes down, so the counts only shrink (`scripts/arch-check.py --kit-counts` prints today's, to paste in after a batch) |
| `allowlist` | A line in `ALLOWED` that's no longer a breach, or whose row in `docs/LATER.md` doesn't name it; a line in `MARGIN_ALLOWED` that's no longer a breach; a count in `KIT_ALLOWED` higher than what's there |

**The allowlist** is `ALLOWED` at the top of `scripts/arch-check.py`: each known breach by rule, file and name, with a line of why and its row in `docs/LATER.md` (L128, L129). A new breach fails until it has a line and a row. A breach taken away fails until its line goes too, so the list can only shrink on purpose. `KIT_ALLOWED` beside it holds the kit's counts: per file and kind, each batch of screens moved to the kit (LATER L152) lowers them, and they need no row of their own.

**A new string** has no line here: `StringIds.kt`'s `when` has no `else`, so a key in `Str.kt` without its line doesn't compile in `:app`, and `WordsTest` and `StringsTableTest` hold the keys to the phone's text.

**What they can't see:**

- Logic copied under another name, or a part renamed to get past them. This stays review's job. `ChatPane.kt` once mirrored `SessionScreen` that way; both now use `ui.session.ChatList.kt`, and `sendPrompt` in `:shared`.
- Same-named plain functions and values between the shells and `sharedui`, and members or local functions anywhere. Only `desktop-no-kit` looks at plain functions and values, and only at the top level.
- Something built in a shell that could be shared. They catch what's forbidden, not what's missing.
- A name reached without being written: reflection, or a string handed to `Class.forName`. Comments and strings are skipped on purpose.
- `:desktop`'s classpath, what's inside a jar, or a dependency that changes behaviour at the same version.

## The desktop app (step 2 of the desktop plan, built 2026-11-02)

`android/desktop`: Compose for Desktop 1.12.1 over `:shared`, a JVM app, Linux first and written to be portable. It pairs by a pasted `hypernova pair` link, lists one server's sessions in the phone's three groups with the chosen session beside them (docs/DECISIONS.md, "The desktop client's two panes"), answers Allow or Deny there, and has History, Rename, Stop, Remove from list, New session, and the session's chat under them: it reads, replies and answers questions and plans (docs/DECISIONS.md, "The chat on the desktop"). What's left of the phone's is in "The parity list" below. A server switcher is there because `Core` already had the rest. The choices and why: docs/DECISIONS.md, "The desktop app". How to run it: docs/DEV-SETUP.md, "The desktop app". Its packages (a `.deb`, a folder, a `.dmg` for each Mac processor and a Windows `.msi`, each with its own Java): docs/RELEASING.md, "The desktop client's packages".

**Run on a display? A virtual one.** The tests have no window: Compose's test scene, on real TLS, real files and the real `Core`, the demo server included (`DemoServerTest`). The window itself (`Main.kt`) has run under Xvfb, and the owner has opened it on a real 4K monitor, which is how its size came up (docs/DECISIONS.md, "The desktop app's size on a big screen"). The scale hasn't been seen on a real monitor, GNOME or Wayland yet. On Linux only so far; nothing has run on a Mac or Windows, and the ACL path in `OwnerOnly`, `MacKeychain` and `WindowsDpapiKeychain` are the parts of that written blind. CI's packages job is the first thing that will run them there, on its runners: installed, opened, and paired with the demo server (`scripts/test-client-package.sh`).

| Where | What |
|---|---|
| `desktop/src/main/.../desktop/` | `DesktopPlatform.kt` (the seams), `DesktopStorage.kt` (the folder, owner-only files, settings), `DesktopKeys.kt`, `DesktopTokens.kt` (each server's token, off the disk), `Keychain.kt` (each system's program for a secret), `DesktopStrings.kt` (the table, `Ui`: the screens' words), `Cards.kt` (what a card says and offers, plain Kotlin), `Shell.kt` (the window's state and the pairing), `TrayAlerts.kt` (the tray, what an alert says, the focus), `Scale.kt` (how big everything is drawn, and the zoom), `DesktopUiPlatform.kt` (what the shared drawing asks: above, "The shared drawing"), `DeskAttach.kt` (a prompt's files, by the phone's rules), `Main.kt`, `AppName.kt` (the visible name: one line for the rename) |
| `desktop/src/main/.../desktop/ui/` | `App.kt`, `TokenWait.kt` (the window's root, and a server waiting for its keychain), `PairScreen.kt`, `SessionsScreen.kt` (the list, and when it's one pane or two), `HistoryList.kt` (History's list), `SessionPane.kt` (the chosen session), `ChatPane.kt` (its chat's list, the box and where a link goes), `SessionActions.kt` (its Rename, Stop and Remove from list), `Modal.kt` (a question over the window), `NewSessionPane.kt` (New session), `AtlasTheme.kt` (the motion and the clock); `AtlasPlate.kt` (the chart, the one part of Atlas still copied: `fx/Atlas.kt` draws on `android.graphics`) |
| `desktop/src/test/` | `PlatformTest`, `KeychainTest`, `KeychainTokensTest`, `WordsTest`, `CardsTest`, `ScaleTest`; through the real screen, `PairingTest`, `KeychainPairingTest`, `TokenWaitTest`, `TokenGateTest`, `TokenGoneTest`, `ApproveTest`, `PanesTest`, `HistoryTest`, `SessionActionsTest`, `NewSessionTest`, `ChatTest`, `StatusBarTest`, `TopBarTest`, `SessionSheetTest`, `MessageMenuTest`, `ChatBoxExtrasTest`, `TrayAlertsTest` (`FakeDaemon`, real mutual TLS on loopback), `RendersTest` (pictures in `build/renders`), `DemoServerTest` (a running demo server) |
| `desktop/src/probe/` | `PackageProbe.kt`: in no package; pairs an installed one from inside its own Java, for `scripts/test-client-package.sh` |
| `desktop/packaging/`, `desktop/icons/` | `client-names.sh` (the package's names: two lines for the rename), `legal/`, `deb-menu-optional.sh`; the icons, and what makes them |

**The seams:**

| Seam | Here | |
|---|---|---|
| `Strings` | Real | The phone's `res/values`, read at run time, every key tested; `locale` and the clock's pattern are the JVM's |
| `Storage`, `Prefs` | Real | JSON files in the client's own folder, 0600 in 0700, atomic, written behind as SharedPreferences does. The servers' tokens are kept off the disk on the way (`DesktopTokens`): DECISIONS, "The desktop client's tokens in the keychain" |
| `DeviceKeys` | Real, weaker than a phone's | The system's keychain where one answers, else an owner-only file; Settings says which. Unproven on a Mac and on Windows until CI: DECISIONS, "The desktop client's key in the keychain" |
| `Ticks` | Real | `nanoTime` plus any sleep the wall clock shows |
| `MainThread` | Real | Swing's event thread, which is also `Dispatchers.Main` (`kotlinx-coroutines-swing`) |
| `RetryAlarm` | Real | Checked every second against `Ticks`, so it's due as the computer wakes; it doesn't wake it |
| `Log` | Real | Standard error: warnings always, the rest with `HYPERNOVA_CLIENT_DEBUG`; and the debug log while it's on (DECISIONS, "A debug log") |
| `AppInfo` | Real | The version as a local build of the phone app says it; `versionCode` at its top, so a server's APK is never an update |
| `DeviceInfo` | Real | The host's name, `Desktop, Linux amd64` |
| `NetworkWatcher` | Real, by polling | The JDK's interfaces, without virtual bridges, every 5 s. `kind` is `Wifi` with any and `None` with none: it can't see more. It says nothing about the internet. No hotspots |
| `ScreenWatcher` | Nearest thing | The window getting the focus. The JVM isn't told about the screen |
| `BackgroundLink` | Honest no-op | `running` is true: the process is the link, closing the window ends both |
| `Notifier` | Real where there's a tray | `TrayNotifier` over AWT's tray: what needs input, while the window isn't in front. No tray: quiet, and the window's title counts it. `canPost` says which. DECISIONS, "Tray alerts on the desktop client" |
| `NoteNotifier` | No-op that logs | Nothing to open for a waiting message's note here. Notes are still marked seen. LATER L123 |
| `thumbOf` | Null | Nothing attaches pictures here |
| `started` | Nothing | No widgets follow it |

**Changed in `:shared` for it**, each with Android's behaviour the same: `AllowRule.kt` (the rule and `Secrets`, moved from `WidgetModel`, which calls them now), `Net.httpsOnly` (off on Android), `DeviceKeys.publicKey()` (null on Android, so `DeviceCertStore.identity()` checks nothing there), and for History `Session.inHistory`, `HistoryEntry`, `HistorySearch.rows` and `rememberFullText`, and for the session menu `DeleteKind`, `RestartKind`, `MenuOffer` and `SESSION_NAME_MAX`, and for the think-twice card `Incident` and `IncidentList`, each lifted whole from the phone's `ui/`, with `ui/home/SessionMenu.kt` and `ui/components/Incidents.kt` keeping the names for the phone's screens and tests.

### The parity list: what the desktop has of the phone's

The owner, 2026-11-03: "let's keep working on the desktop version to have parity with the Android app". This is what that work goes by, from `android/app/.../ui/` and docs/FEATURES.md, screen by screen. **There**: it does what the phone does. **Partly**: the row says what's missing. **Not yet**: wanted, not built. **Not meant to be**: with why. The chat and the terminal wait for the phone's chat code to move to a shared module.

**Pairing and the link**

| Phone | Desktop | |
|---|---|---|
| Pair from a pasted link | There | |
| Scan the server's QR code | Not meant to be | The owner: "the QR code will always be for a phone"; a desktop pastes the link |
| A link from outside the app, "Add this server?" | Not yet | Nothing hands the desktop a `hypernova://` link |
| Device certificate, mutual TLS, the route's pin | There | The key and tokens in the system's keychain; weaker than a phone's keystore, and said so (DECISIONS) |
| Reconnect, offline card, Retry now, a 401 unpairs | There | No hotspot sweep: a `.1` on a desktop is a Docker bridge |
| Stay connected in the background | Not meant to be | Closing the window ends the process, and Settings says so |
| Several servers, the switcher | There | |
| All servers (Home, History, New session, Settings) | Not yet | One server on screen at a time |
| Forget a server | Partly | Only when its token is lost (`TokenWait`); no Unpair in Settings |

**Home**

| Phone | Desktop | |
|---|---|---|
| Three groups, what a card says, state chips | There | Two panes instead of cards (DECISIONS, "The desktop client's two panes") |
| Allow and Deny on the card | Partly | In the pane, with Allow only beside the whole command (rule 3 of "The desktop app"), on purpose and stricter than the phone. A question or a plan is answered on the phone |
| The logo goes to the list at its top | There | From a session, History, New session and Settings: the same `HomeMark` |
| Search, filter, sort | Not yet | The list is A to Z in each group |
| Unread dot | Not yet | |
| Usage cards | Not yet | Only the chart's week behind the list |
| Cards above the sessions (account, providers, prompts for gone sessions, outdated jobs) | Not yet | Tray alerts say an account needs its owner |
| The menu: Rename, Stop, Remove from list | There | As buttons in the pane, with the phone's confirm and words. No Rename in History: it would resume the session |
| The menu: Restart session, MCP servers | Not yet | |
| The session sheet's MCP tab: its own connections, reconnect, off and on, sign in (`GET`/`POST /v1/sessions/{id}/mcp/live`; `SessionMcpLive` is in `android/shared`) | Not yet | |
| Card swipes | Not meant to be | A pointer has the pane's buttons |
| Keys: arrows, Enter, Escape, Tab, zoom | Desktop only | |

**A session**

| Phone | Desktop | |
|---|---|---|
| Chat (transcript, prompt box, queue, offline queue, held prompts, rewind, message menu, attachments, quick prompts) | Partly | The transcript, the box, the queue and the offline queue are there, the phone's own drawing (`:sharedui`). A right click on a waiting message offers Edit and Remove, the phone's long press (`WaitingEditBody`). No rewind, the rest of the message menu, attachments or quick prompts: "The shared drawing" lists what isn't |
| Live terminal | Not yet | Not begun |
| Answer a question or a plan, Always, Allow these N | Partly | Questions and plans are answered in the chat. Always is on an ask's card beside its whole command, after a confirm with Claude Code's suggested rule and where it goes, not the phone's sheet for editing them. No Allow these N yet |
| Session sheet: what the list already knows (folder, model, mode, where it runs, agents, queue, context, times) | There | In the pane |
| Background commands ("1 shell"): the Agents tab's list and the count | Not yet | `:shared` has them (`AgentBoard.shells`, `Session.shellsRunning`); needs the agents tab or a row in the pane |
| A list's quiet "1 shell" mark, and a Monitor as Working | There | `Session.plainShells` and `Session.busy` in `:shared`; on the phone beside the card's chips, on the desktop on the row's top line. The chat's status bar saying "Waiting for its Monitor" is the phone's: the desktop has no status bar yet |
| Session sheet: switch model, effort or mode; Blocked; rules in effect; why it asked; agents tab; commands tab; git; another provider or agent | Not yet | Each needs a request of its own |
| Chat (transcript, prompt box, queue, offline queue, held prompts, rewind, message menu, attachments, quick prompts) | Partly | The transcript, the box, the queue and the offline queue are there, the phone's own drawing (`:sharedui`). No quick prompts: "The shared drawing" lists what isn't |
| A message's menu: Copy, Quote, Rewind, its exact time, a waiting prompt's Edit and Remove | There | The phone's own (`MessageMenu.kt`, `WaitingMenu.kt`), on the other mouse button. No Select page: a mouse selects the words where they are |
| The "/" list in the box, its hint | There | The phone's own (`Commands.kt`), and Tab puts the best match in |
| Attaching files to a prompt: uploaded at once, shown, retried, waited for; a picture from the clipboard | There | `AttachState` is shared, with the phone's rules (`DeskAttach.kt` scales a photo as `Picked.kt` does). The system's file dialog for the paperclip, Ctrl+V for a picture. No camera. Whether Skia keeps a photo's location and turns it upright isn't checked: LATER L136 |
| A prompt's sent pictures and files | There | Their pictures come from the server (`SentFiles`). Opening a file says it's on the phone |
| The top bar (usage strip): the context ring, mode, effort, the plan's windows and any of the items Settings chooses, Compact past 85%, the blocked mark | There | The phone's own (`ui.session.UsageStrip.kt`, `TopBar.kt`), between the card and the chat. Settings has the phone's row for what it shows (`ui.settings.TopBarSection.kt`), kept on this computer |
| The status bar and its details: what it's doing, to-dos, the agents, the whole command, the turn's time and tokens, Stop | There | The phone's own (`ui.session.StatusBar.kt`), over the box. An agent's row says its screen is on the phone. Opened, it keeps to 45% of the pane |
| Answer a question or a plan, Always, Allow these N | Partly | Questions and plans are answered in the chat. Always also needs an owner check the desktop hasn't got |
| Session sheet: what the list already knows (folder, model, mode, where it runs, agents, queue, context, times) | There | In the pane, and the sheet's Session tab |
| Background commands ("1 shell"): the Agents tab's list and the count | There | The sheet's Agents tab (`ShellsPart.kt`) |
| Session sheet: switch model, effort or mode; Blocked; rules in effect; why it asked; agents tab; MCP tab; commands tab; BTW tab (typed only: no microphone); git; the actions | There | The phone's own content (`ui.session.SessionSheet.kt`). It's beside the chat from a window 1560 dp wide, else the phone's card over it. **No Bypass:** it isn't offered, and it says why (`UiOwner`). What needs the owner's check on the phone (Always) says to use the phone |
| Session sheet: another agent | Not yet | The sheet's line says it's on the phone: `AgentSwitchSheet.kt` waits for the new session's pickers |
| Session sheet: another provider, What changed, Files, a live terminal, an agent's own screen | Not yet | Each says it's on the phone (the desktop's `Opener`, `UiScreens`) |

**History**

| Phone | Desktop | |
|---|---|---|
| The list by day, search with full text, project chips | There | One server's |
| A tap opens it to read, and writing in it resumes it | There | In the pane, with the chat and the box: opening only reads, and the box and a note say that writing resumes |

**New session**

| Phone | Desktop | |
|---|---|---|
| Prompt, folder and folder browser, new project, agent, mode | There | In the right pane. Skills after a prompt reach the server as typed. Auto and Bypass ask to think twice, as on the phone, without the story's link. Bypass is chosen each time and never kept |
| Model and effort pickers | Not yet | It starts on the default, and says so |
| The "/" list, attachments | Not yet | In a session's box they're there; New session's form hasn't them |
| Dictation | Not meant to be, for now | Desktop dictation is research only (below, "Desktop dictation") |
| Share into the app, launcher shortcuts | Not meant to be | Android's; a desktop has the clipboard |

**The other screens**

| Phone | Desktop | |
|---|---|---|
| Files: browse, view, download, previews and the web page | Not yet | The browser, the viewer and the download's bar are shared now (`ui.files`, `data.files`), with Source first and no bar on a file marked view only. A desktop window still needs its frame, a picture decoder, and what a finished download does there: `HandOff` says which it offers. Previews and the web page stay the phone's |
| What changed | Not yet | |
| Statistics | There | The report (`ui.activity`), on a page of its own under the top bar, across the window instead of in the pane. All servers is a pill on that page: the desktop has it nowhere else |
| Send later | There | The other mouse button on Send, where the phone has a long press; the waiting rows and their sheet are shared (`ui/later/LaterHost.kt`) |
| Start later (a held Start) and Scheduled | There | The other mouse button on New session's Start; Scheduled is a page of the top bar with All servers beside the server pills, as Statistics is (`desktop/.../ui/ScheduledPane.kt`, `ScheduledBody` is shared) |
| Agents boards, an agent's own screen | Not yet | Only a count in the pane |
| Settings: debug logging | There | The desktop's only part of the phone's Settings |
| Settings: where the key and tokens are, alerts | Desktop only | |
| Settings: an agent's permission rules | Partly | The phone's own parts (`sharedui`'s `ui/settings/AgentRulesParts.kt`), from Settings on the server on screen, and written to do all the phone does (docs/DECISIONS.md, "Permission rules, edited"). Not settled: `RulesScreenTest` sometimes stays on Loading after the server has been asked, not yet explained, and it hasn't run against a real server |
| Settings: providers, account and sign-in, agents' settings, MCP, plugins, skills, environment, versions | Not yet | |
| Settings: every one of an agent's settings, the form (`ui.settings` in `sharedui`, `AgentFormPane.kt`) | There | Same rows and same one-tap confirm as the phone, what runs code included: there's no fingerprint to wait for (DECISIONS, "Every setting, from the agents' own schemas"). A row with a screen of its own only says which, until those screens come |
| Settings: providers, account and sign-in, the short list of agents' settings, MCP, plugins, skills, environment, versions | Not yet | |
| Settings: notifications per group, top bar, typing, display, the server's switches (auto-update, debug, Browse outside projects), checklist, connection log | Not yet | |

**What only a phone is for**

| Phone | Desktop | |
|---|---|---|
| Notifications | Partly | Tray alerts for what needs input, saying who and never what, with no Allow on them. No Reply, Answer or finished alerts |
| The widget | Not meant to be | Android's home screen |
| Haptics, the pulse of a needs-you mark, the grain, blur | Not meant to be | No motor, and left out of Atlas here (rule 8 of "The desktop app") |
| The app's update offer | Not meant to be | A server offers the phone's APK. The desktop updates by its packages (docs/RELEASING.md) |
| Glasses | Not meant to be | Lens has left this repository, and the phone has no screen for them now |

## 0. What we have to build on

This is the part that makes the plan cheap in some places and costly in others.

```
 Android app (Kotlin, Compose) ── http + WebSocket + device token ──▶ daemon (Node 24+)
                                  (docs/PROTOCOL.md)                    │
                                                                        └─▶ holder ─PTY─▶ claude
```

- **One contract.** Every app talks to the daemon the same way (`docs/PROTOCOL.md`): REST,
  one live WebSocket (`/v1/ws`), a bearer token from pairing. A new app is a new client of
  that. The daemon doesn't change much for it.
- **A browser already works as a client.** The daemon sends the open CORS headers a browser
  needs, accepts the token as `?token=` on a WebSocket (a browser can't set a header there),
  and hands a terminal a one-minute ticket URL. All three were added for Lens, which was a web
  app running in the glasses' WebView (since removed). So the protocol is already browser-ready.
- **The daemon is mostly portable.** About 12,000 lines of TypeScript. The Mac-only parts are
  few and sit in known files: `battery.ts` (`pmset`, `ioreg`), `hooks.ts` and `util.ts` (`~/Library` folders, `zsh`), `shots.ts` (Chrome as a Mac
  app), `terms.ts` ("Open on the Mac"). `ON-DEVICE.md`, section 4, lists
  them one by one and ran the rest of the daemon on Linux arm64 with no changes.
- **The Android app splits cleanly in two.** About 6,300 lines in `data/` (models, the live
  hub, pairing, stats, items) and about 16,400 in `ui/` (screens, the cosmos effects). Only 31
  of its 64 Kotlin files touch Android classes directly, and the cosmos effects are drawn with
  Compose's own drawing code, not Android views. That is why iOS through shared Compose is
  realistic (section 2).
- **The look was already written for the web** (the old look, before Atlas; the skill was removed on 2026-11-02, so this is in git history). `skills/hyper-cosmos/assets/web/` held
  `hyper-cosmos.css`, `cosmos.js` (the living background) and a React version
  (`DigitalCosmos.tsx`, `GrainField.tsx`). The web app starts with the right look on day one.

Lens had a ready-made browser client of the daemon (`lens/src/data/api.ts`, `hub.ts`, in git history now). Since
Lens became Apache-2.0 like the rest of the repo (2026-10-18, it dropped Hyperscribe Companion's
AGPL client), the web app could start from it instead of writing one fresh from `PROTOCOL.md`.

## 1. A web app, served by your own Mac

**The idea.** The daemon already runs on your Mac and already serves a few pages (`/pair`,
`/download/android`, previews). Add one more: the whole control room as a web page at
`https://<your-mac>.ts.net/`. On any phone or computer on your Tailscale network, open it in a
browser, or "Add to Home Screen" and it looks and acts like an app.

### What it reuses
- **The protocol.** All of it, unchanged: sessions, approvals, chat, stats, files,
  attachments, battery, Telescope screenshots.
- **The look.** `hyper-cosmos.css`, `cosmos.js`, and the same tokens as the Android app.
- **Tailscale, as today.** `tailscale serve` already gives the daemon a real HTTPS address
  with a public certificate. That matters: browsers only allow the install, the background
  worker and push on HTTPS ([MDN, Progressive web apps](https://developer.mozilla.org/en-US/docs/Web/Progressive_web_apps)).
  An address like `http://192.168.x.x` would not qualify.
- **The terminal.** The daemon keeps each terminal's screen in a headless xterm, so a web
  page only needs xterm.js to draw it. Nothing new on the daemon side.

### What is new
1. **Signing in.** Use the pairing we have. `hypernova pair` shows a QR code, as the Mac app did; scanning it opens a
   page that today hands over to the Android app. For the web it simply stays on that page:
   it calls `POST /v1/pair` with the code and keeps the device token. Two things to decide:
   - Where the token lives. `localStorage` is simplest. The page and the API share one
     origin, load no outside scripts, and never render raw HTML from Claude, so the usual
     "a script steals the token" risk is small. Still, the token would be the key to a
     machine that runs commands, so keep it in IndexedDB behind a service worker only if the
     review later asks for it.
   - Pairing from the same computer. The Mac app's own pairing page, gone since, needed no QR code when the
     browser was on the Mac itself.
2. **A service worker and a manifest.** These two small files make it installable and let it
   open offline to a "Mac is away" screen instead of a browser error.
3. **Push (Web Push).** The daemon would hold a signing key pair (VAPID, a standard for
   this) and send a message through the browser maker's push server: Apple's, Google's or
   Mozilla's. The phone's browser wakes the service worker, which shows the notification.
   - This **breaks the "no Google, no third party" line** in DECISIONS ("No Firebase for
     now"), so it must be opt-in. What goes through those servers is encrypted, but the fact
     that a message was sent isn't hidden. Same answer as LATER L1: send only a content-free
     "something happened" ping, and let the page fetch the real text from the Mac.
   - It is also a good fit for L12 (notifications while the app is closed), because a browser
     push needs no service of ours running on the phone.
4. **The screens.** Home with the sky, session chat, approvals, terminal, stats, files,
   settings. This is the bulk of the work: it is a rewrite of the Android UI in HTML, CSS and
   TypeScript, not a port. Pick a small framework (Preact, Svelte or plain web components) so
   the page stays light and the daemon needs no build tools at runtime.

### What works and what doesn't
| Thing | In a browser |
|---|---|
| Chat, approvals, menus as cards, stats, files, attachments (a file picker and the camera) | Yes |
| Terminal view | Yes, with xterm.js |
| Cosmos background and grain | Yes, the web assets are written already |
| Notifications while closed | Yes, through Web Push, with limits below |
| Haptics (vibration on a supernova) | Android Chrome yes; iPhone no |
| Home screen widgets | No (a browser page cannot be a widget) |
| A permanent "live sessions" notification | No (that is an Android foreground service) |
| Staying connected in the background | No. The page sleeps; push wakes it |

### Install and push on iPhone, as of today
- Web Push on iPhone works **only for a page added to the Home Screen**, from iOS 16.4 on. In a
  normal Safari tab there is no push ([OneSignal's guide](https://documentation.onesignal.com/docs/en/web-push-for-ios),
  [Pushpad](https://pushpad.xyz/blog/ios-special-requirements-for-web-push-notifications)).
  The permission question must also come from a tap, not on load.
- Since iOS 26, a site added to the Home Screen **opens as a web app by default**, with an
  "Open as web app" switch the user can turn off
  ([WebKit, WWDC25 news](https://webkit.org/?p=16993), [heise](https://heise.de/-10749652)).
  So installing is now just Share, then Add to Home Screen. The manifest is still worth having
  for the icon, the name and the colours.
- Reports say iPhone web push is sometimes unreliable (works, then stops). Plan for an in-page
  "test notification" button and a note in Settings.

### Effort
**About 5 weeks** for one developer with Claude, in this order: the shell, pairing, install and
the live socket (1 week); chat, approvals and the terminal (2 weeks); Home with the sky, stats,
files and attachments (1.5 weeks); Web Push, the offline screen and polish (0.5 week). The
daemon side is about 3 days: serve the files, the pairing page's web mode, push keys.

### Risks
- A web page cannot keep a socket open in the background, so "live" means "live while open".
  Push has to cover the rest, and push is the part Apple is least reliable about.
- Two UIs to keep in step (Android in Compose, web in HTML). Shared tests against the
  protocol, and a short "parity" list in the docs, keep this honest.
- The Mac must be on and on Tailscale, as for the phone app. For a first-time iPhone user,
  Tailscale itself is the hardest step (an app, a login, a key that can expire; LATER L13).

## 2. iOS through Kotlin / Compose Multiplatform

**The idea.** Keep one set of Kotlin screens and data code and build it for Android and for
iPhone. JetBrains' Compose Multiplatform draws the same Compose screens on iOS.

### Where Compose Multiplatform stands
- **Stable on iOS since version 1.8.0, May 2025**, with JetBrains calling it production-ready
  ([JetBrains announcement](https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready/)).
- The newest release the compatibility page lists is **1.12.2**, for iOS 14 and up, with
  desktop on macOS 13, Windows 10 and Ubuntu 20.04, and web on browsers with WasmGC
  ([compatibility table](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html)).
- That page doesn't print a stability label, and the search found no 2026 release notes, so
  confirm the current state on the day we start. Our app uses Kotlin 2.4.21, which is newer
  than what that page recommends; check the two work together first.

### What shares well today
Measured on this repo:
- **`data/`** (about 6,300 lines): models, the protocol, the live hub, items, stats, agents,
  demo data. Mostly plain Kotlin. Needs two swaps: OkHttp (Android and desktop only) becomes
  Ktor, which runs everywhere, and `java.*` calls (time, files) move to Kotlin's own libraries.
  Seven files in `data/` import Android classes (`AppModel`, `Core`, `LiveHub`, `Pairing`,
  `Notices`, `Attachments`, `FakeHub`); those are the ones to split.
- **`ui/`** (about 16,400 lines): the screens and the cosmos effects. The effects are drawn
  with Compose's own `Canvas`, which Compose Multiplatform has on iOS. The blur library Haze
  (2.0.1 here) supports iOS too.
- **Fonts, colours and tokens:** shared as resources.

### What is Android-only, and what replaces it
| Android thing | On iOS |
|---|---|
| Home screen widgets (`widget/`, 5 files) | **Rewrite in SwiftUI** (WidgetKit). Widgets can't be Compose. |
| Notifications and the permanent connection notification (`ConnectionService`) | iOS has **no foreground service**. A closed app can't hold a socket. Push (APNs) is the only way, so this needs a relay: Apple's push needs a server key, so LATER L1's "tiny relay" stops being optional on iPhone. |
| AGSL shaders (`ui/fx/Lens.kt`, the only file using `RuntimeShader`) | Skia (inside Compose Multiplatform) has its own shader language, SkSL, close to AGSL; a port of one file is days. Or draw it another way. |
| Haptics, camera, file picker, share sheet, deep link `hypernova://pair` | Small platform bits, written once per side with Kotlin's `expect`/`actual`. |
| In-app WebView for previews (`ui/web/PageHost.kt`, `PageBinding.kt`) | WKWebView, wrapped the same way. |
| The `hypernova://` pairing link and QR scan | Works; iPhone's camera opens the https link, which hands over to the app. |

So the honest count: **most of the screens and the logic come across; widgets, the always-on
connection and the notification path do not.** On iPhone the app is a "look when you open it"
app plus push.

### App Store review, for a remote-control app
This is the part to take seriously. I read the current guidelines
([App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/)).
- **4.2.7 "Remote Desktop Clients".** If a reviewer files us as a remote-desktop app, the rules
  are strict: only a user-owned computer, and **"both the host device and client must be
  connected on a local and LAN-based network"**. Tailscale from anywhere is not LAN. We have
  a good argument that it doesn't apply: Hypernova doesn't mirror the Mac's screen; it shows
  its own native screens for the daemon's data. Say so plainly in the review notes.
  Telescope ("show me" screenshots) is the one feature that looks like mirroring; be ready
  to describe it as a still picture of a web page the user asked for.
- **4.2 "Minimum functionality".** A repackaged website is rejected. A native app with the
  sky, approvals and a terminal is far from that; the web app, by contrast, could never go
  to the store.
- **2.5.2, no downloaded code that changes features.** We download none. The daemon runs on
  the user's own Mac, not in the app. Keep it that way: the app must never fetch UI from the
  Mac. (The "preview" WebView shows the user's own dev server, which is content, not our
  code.)
- **5.1.1 privacy.** A privacy policy link in the app and the store page. The app collects
  nothing; say that. Note what the Web Push or APNs relay would see.
- **Review needs a working setup.** Apple will install the app, and a reviewer has no Mac
  running our daemon. Offer a **demo mode** (we already have one: `FakeHub`, `DemoStats`) and
  say how to switch it on in the review notes. This is the usual reason apps like this are
  rejected the first time.
- **A paid developer account** (about 99 USD a year) and a Mac with Xcode. We have the Mac;
  the Mac app, gone since, built with Command Line Tools only, so Xcode itself is a new
  large install.

### The SwiftUI-native alternative, and its cost
Write a second app in SwiftUI. The Mac app, gone since, showed the way: it had its own client
(`DaemonClient.swift`, `LiveFeed.swift`, `Models.swift`) and the look in Swift
(`HyperCosmos.swift`; `skills/hyper-cosmos/assets/swiftui/`), all in git history now.
- **For:** the most "iPhone" result, real widgets and Live Activities without a bridge,
  Metal shaders directly, no Kotlin-on-iOS surprises.
- **Against:** every screen again, then a second copy of every future change. The Android
  app is about 22,000 lines; a SwiftUI one is the same job again, **about 16 to 20 weeks**
  against **about 10** for the shared route.
- **My pick:** the shared route, with the widgets and the push code in Swift. Revisit only if
  Compose on iOS feels wrong in the first two weeks (the first spike in section 4 tests that).

### Effort
**About 10 weeks**: splitting `data/` and `ui/` into a shared module (2 weeks, mostly moving
files and swapping OkHttp for Ktor); making the iOS target build and run the pairing, Home and
chat (2 weeks); the other screens, the terminal view and previews (2 weeks); push and the relay
(2 weeks); the SwiftUI widgets (1 week); TestFlight, review notes, fixes (1 week). The Android
app keeps working throughout, so each step ships to the owner's phone as before.

### Risks
- Compose Multiplatform on iOS is newer than Android's: scrolling feel, text input (the
  composer) and the keyboard are the usual rough edges. Test the composer first.
- The relay for APNs is a service somebody has to run. It is the one place where "everything
  stays on your Mac" gets a small asterisk.
- No foreground service means no live sky when the app is closed. Set that expectation in the
  store text.

## 3. Linux and Windows hosts

**Status (2026-10-17):** the Linux host is built, command line only (no tray app): the platform
layer is `daemon/src/platform.ts`, the `hypernova` command `daemon/src/cli/`, and how to install
and run it [LINUX.md](LINUX.md). Windows is still only this research.

**Status (2026-10-22):** a Windows PC can run the **Linux** host inside WSL 2 (Ubuntu) or in a
Docker Desktop container, documented as **experimental** in
[INSTALL.md, "4. Windows (experimental)"](INSTALL.md#4-windows-experimental-wsl2-or-docker-desktop).
The daemon knows when it runs in WSL (`isWsl()` and the networking mode from `wslinfo` in
`platform.ts`): behind WSL's NAT the LAN listener is off by default and its unreachable addresses
are never advertised, so the phone comes in over the built-in Tailscale node; `hypernova doctor`,
`pair`, `lan` and `setup` explain systemd, keeping WSL running and mirrored networking
(`daemon/src/cli/core/wsl.ts`). Verified only on Linux and by unit tests that simulate WSL; nobody has
tried it on a real Windows PC (LATER L93). The native Windows host and its tray app below are still
only this plan (LATER L92).

**Status (2026-11-01):** the server installs on a Mac again, without an app: `scripts/install-macos.sh`, the
LaunchAgent in `daemon/src/cli/launchd.ts` ([INSTALL.md, "On a Mac"](INSTALL.md#on-a-mac);
DECISIONS, "The server's packages"). This page's Mac facts, checked against the code that day: state in
`~/Library/Application Support/Hypernova`, logs in `~/Library/Logs/Hypernova`, `HYPERNOVA_SUPPORT` and
`HYPERNOVA_LOGS` winning there as on Linux (`XDG_*` is Linux's only), the shell block in `~/.zshrc` (zsh only;
it now also adds `~/.local/bin` to PATH), and macOS's folder prompts naming `node`. One edge, for test copies:
the status line's tap (`teeBlock` in `hooks.ts`) writes to the Library folder by name, not `HYPERNOVA_SUPPORT`.
It has run on GitHub's Mac runners on both processors, not yet on a person's own Mac.

**The idea.** Let the daemon run on a Linux or Windows computer, and give those computers a
small tray app like the Mac's menu bar app was. Claude Code itself already runs on both
([ON-DEVICE.md](ON-DEVICE.md) lists the official builds: `linux-x64`, `linux-arm64`,
`win32-x64`, `win32-arm64`).

### A platform layer in the daemon
Today the Mac-only calls are scattered. The plan is one `platform/` folder with a small
interface and one file per system (`mac.ts`, `linux.ts`, `windows.ts`). The daemon calls the
interface and never `pmset` directly.

| Job | Mac today | Linux | Windows |
|---|---|---|---|
| Battery and "minutes left" | `pmset`, `ioreg` | `/sys/class/power_supply` (a plain file read) or `upower` | `Get-CimInstance Win32_Battery` (PowerShell) |
| Terminals (PTY) | `node-pty` and the holder | same, `node-pty` builds on Linux (proven in `ON-DEVICE.md`) | `node-pty` uses ConPTY; the holder's process and signal tricks (`ps`, `SIGWINCH`, detached children) need rework. The hardest line here. |
| Screenshots for Telescope | headless Chrome found in `/Applications` | Chrome or Chromium on `PATH`, usually with `--no-sandbox` | Chrome in `Program Files` |
| Windows of other apps ("show me" for native windows) | `WindowCapture.swift` | skip | skip |
| Run at login, restart if it dies | LaunchAgent | a systemd **user** service | a Scheduled Task at logon (no admin needed) |
| Where files live | `~/Library/Application Support/Hypernova` | `~/.local/share/hypernova`, logs in `~/.local/state/hypernova` | `%APPDATA%\Hypernova` |
| Hooks and the `claude` shell function | zsh | bash and zsh (L15 becomes real) | PowerShell profile |
| Tailscale | the Mac app helped (Tailscale was removed since) | the `tailscale` command | the Tailscale app |

What the layer does **not** need to chase on day one: window capture, "Open on the Mac" (hide the button; the phone is told which host it is).

**Effort.** Linux: **2 to 3 weeks**, and it is the cheaper half because `ON-DEVICE.md` already
did the reading and the container test; the layer written for a Linux server is the same one a
desktop uses (this is also the first step of LATER L26 and L27). Windows: **4 to 6 weeks**,
mostly the terminal holder, paths with spaces and backslashes, and PowerShell instead of zsh.
Do Linux first and Windows will go faster for the shape it leaves.

### The tray app
Three honest options. All three show an icon, a small popover or menu, a setup window and the
pairing QR code, as the Mac app did.

| | Compose Desktop | Tauri 2 | Native on each system |
|---|---|---|---|
| What it is | The same Kotlin and Compose as the phone app, on the JVM | A small shell (Rust) around a web page | SwiftUI on Mac (we had it), GTK on Linux, WinUI on Windows |
| Reuses | Phone screens and the cosmos effects, direct | The web app from section 1, direct | Nothing |
| Size | A JVM comes with it, roughly 50 to 100 MB | Small, uses the system's web view | Smallest |
| Tray | Has a tray API, but a popover under the icon is hand-built | A tray icon with a menu is built in; on **Linux, click events on the icon are not delivered**, only the right-click menu works ([Tauri docs](https://v2.tauri.app/learn/system-tray/)) | Full control |
| Look | Same cosmos look as the phone | Same cosmos look as the web app | Cosmos look written three times |
| Effort | 3 to 4 weeks for both systems | 2 to 3 weeks for both systems, **after** the web app exists | 5 to 7 weeks per system |

**My pick: Tauri, wrapping the web app from section 1.** The tray window is then the web app
at a small size, plus a few extra pages (Setup, Providers) that only the host needs. One
UI covers phone-in-a-browser and the desktop host. Rust is a new thing in the repo, but the
shell stays tiny, and Claude can write it. Compose Desktop is the better pick only if iOS goes
first and we want everything Kotlin. A heads-up for Linux: GNOME has no tray at all unless the
user adds an extension, so the web app should be openable from the browser too, and the CLI
`hn` is the fallback for status.

### Risks
- Windows terminals are where "works on my machine" turns into a long tail.
- Claude Code on Windows has its own quirks (shell choice, Git for Windows). We follow what
  Anthropic ships and don't promise more.
- Signing and trust prompts: unsigned Windows installers show a SmartScreen warning, like the
  Gatekeeper one on the Mac (LATER L6). A signing certificate costs money every year.

## 4. Recommended order

One developer with Claude, full time. These are rough; the first weeks of each step show if
the guess was right.

| # | Step | Weeks | What you get | Why here |
|---|---|---|---|---|
| 0 | **Spikes** (2 to 3 days each, in parallel) | 1 | Three small answers: (a) the pairing page works in a plain browser, (b) the Android `data/` code builds for iOS in a bare Compose Multiplatform project, (c) Web Push reaches an iPhone from the daemon | Cheap, and it tells us if the plan below is wrong before we pay for it |
| 1 | **Web app** | 5 | Everyone with a browser. iPhone users get something now | Biggest reach for the smallest cost; also the base of the desktop tray |
| 2 | **Daemon platform layer + Linux host** | 3 | Linux computers (and a Linux box or small server as a host; the first step of L26 and L27) | Cheap thanks to `ON-DEVICE.md`; makes the daemon honest about the Mac |
| 3 | **iOS app** | 10 | The App Store, widgets, real push | The big one. By now the web app has told us which screens matter |
| 4 | **Windows host, then Tauri tray for Linux and Windows** | 6 to 8 | Windows computers; trays | Last because the terminal work is the longest and its payoff is the least certain |

**Total: about 25 weeks** if run one after another, with no overlap, so six months of a
single developer. The web app and the Linux layer don't depend on each other and could run
side by side if there were two people.

### What to do first
1. **Decide four things** (a message is enough):
   - Web app first, as proposed?
   - Is Web Push through Apple's and Google's servers acceptable if it's opt-in? (It touches
     "No Firebase for now".)
   - Are you willing to pay for an Apple developer account (about 99 USD a year) when we reach
     step 3?
2. **Run the three spikes** (step 0). They need no decisions beyond the four above.
3. **Write one line in LATER** for what is parked here: widgets and always-on connection on
   iPhone and Windows window capture.

### Risks across the whole plan
- **Too many surfaces for one person.** Each platform adds a test pass for every release. The
  plan fights this by sharing code (the web app is the desktop tray; Compose is both phones)
  rather than by cutting platforms.
- **The hosted-by-you promise.** Everything runs on the user's own computer. Push on iPhone
  needs a small relay; that is the one honest exception, and the store page should say so.
- **Tailscale is the front door for all of it.** If a new user can't get Tailscale working in
  five minutes, none of this matters. LATER L11 (a LAN listener with a pinned certificate) and
  a good first-run screen deserve a look before the public release, whatever the platform.
- **Estimates.** Web and Linux are well known to us, so +/- 25 percent. iOS and Windows could
  each run 50 percent over.

## Sources
- [Compose Multiplatform 1.8.0, iOS is stable](https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready/) (JetBrains, May 2025)
- [Compose Multiplatform compatibility and versioning](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html) (version 1.12.2)
- [App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/) (4.2, 4.2.7, 2.5.2, 5.1.1)
- [WebKit, News from WWDC25](https://webkit.org/?p=16993) and [heise on iOS 26 web apps](https://heise.de/-10749652)
- [Web Push for iOS (OneSignal)](https://documentation.onesignal.com/docs/en/web-push-for-ios) and [Pushpad's iOS notes](https://pushpad.xyz/blog/ios-special-requirements-for-web-push-notifications)
- [Tauri 2, system tray](https://v2.tauri.app/learn/system-tray/)
- [MDN, Progressive web apps](https://developer.mozilla.org/en-US/docs/Web/Progressive_web_apps) (HTTPS needed to install)
- In this repo: `docs/PROTOCOL.md`, `docs/ON-DEVICE.md` (sections 1 and 4), `docs/DECISIONS.md`
  ("No Firebase for now", "More platforms"), `docs/LATER.md` (L1, L6, L11, L12, L13, L15, L26,
  L27).

Not checked: iOS 26's own Web Push behaviour (the sources I found describe iOS 16.4 onward and
the iOS 26 install change, not a new push rule), Compose Multiplatform's stability label today
(the version page gives none), and Tauri and Compose Desktop on Windows ARM. Check these in
the step 0 spikes.

## Desktop dictation (research, 2026-11-01)

`docs/specs/spec-desktop-voice.md`: which local speech models and system recognizers to use when the desktop client gets a prompt box. Nothing is built; voice would be off by default, with the model downloaded on request (LATER L111).

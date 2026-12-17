# Platforms

How one codebase serves the phone and the desktop: the modules they share, the drawing they share,
the checks that hold the rules, the desktop app and what it has of the phone's, and the server on a
Mac. Each section gives the day it was true. The research this file began with (2026-10-16) was the
original project's and was removed on 2026-11-15; git history has it.

## The shared module (step 1 of the desktop plan, done 2026-11-01)

The owner chose a desktop app that connects, lists sessions and approves, on Android's Kotlin and for
Android and the desktop JVM only. Step 1 moved
the data layer into a Gradle module of its own, with the phone app's behaviour unchanged.

**Layout**, all under `android/` (the Gradle root, so CI's `android/**` paths and the release need nothing new):

| Where | What |
|---|---|
| `shared/src/commonMain/kotlin/.../data/` | The data layer, 74 files, package `com.prudnikweb.hypernova.data` as before: `NetStation`, `Kernel`, `LanRoute`, `Protocol`, `Models`, `Caller`, `ServerNotes`, `ChatCalls`, `ChangesModel`, the words. `Seams.kt` is what it asks of the platform. `Str.kt` names the strings it uses. |
| `shared/src/commonTest/` | Plain tests (run on both targets), and the off-Android device for the hub's tests: `live/TestDevice.kt`, `live/HubRig.kt`. |
| `shared/src/hubTest/` | The tests of the real `NetStation` against `FakeDaemon` that need nothing of Android. They compile twice: in `:shared` on `TestDevice`, and in `:app` on Robolectric with the app's own `HubRig`, so Android's side of every seam stays under them. |
| `app/src/main/java/.../data/` | What is truly Android: `AndroidPlatform.kt` (the seams), `StringIds.kt` (`Str` to `R.string`), `ComputerResources`, `AndroidCore`, `AndroidNotifier`, `NoteNotifications`, `StationViewModel`, `NotifyActions`, `AppUpgrader`, `Pasted`, `Chosen` (with `Previews`), `voice/` (the recognizer: `AndroidSpeech`, `SpokenSession`, `SpeechCalls`), `MarkReadOnScreen`. |

**The toolchain**, checked by building it, since Kotlin 2.4.21 had been a worry: Kotlin 2.4.21, AGP 9.2.0 with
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
`NetworkWatcher`, `ScreenWatcher`, `RetryAlarm`, `DeviceKeys`, `NoteNotifier`, `Alerter`,
`BackgroundLink`, with `Platform` to hand them over and `Watch` to stop a watch. `HostWords` is now plain Kotlin;
its Android half, the Resources that reword themselves, is `ComputerResources`. `plainLine` and the markdown table
parser came down from `ui/components`, and `ChatCalls` and `EditsRepo` from `ui`, so `data` imports nothing of `ui`.

Step 2 is below, "The desktop app". `StationViewModel` is still Android's. The drawing the two apps share came later: the next section.

## The shared drawing (2026-11-03)

`android/sharedui`: Atlas and the chat, drawn once for the phone and the desktop. It has only `commonMain`, so nothing in it can name `android.*`, `R` or `java.awt`, and it depends on `:shared` for the data.

| Package | What |
|---|---|
| `ui.platform` | `UiPlatform.kt`, the only way out to an operating system, and the short ways to it (`Words.kt`, `Device.kt`) |
| `ui.theme` | `Palette.kt` (the palette, `Hue`, `Easing`, the type scale), `Text.kt` (`Prose`, `MotionChoices`) |
| `ui.fx` | `SceneClock.kt` (the one clock), `Tempo.kt`, `TimeLeft.kt` |
| `ui.components` | The kit: `KitPieces.kt` (`Ribbon`, `Orb`, `FrostedCard`, `Capsule`, `ConditionChip`, `ReachChip`), `Fields.kt`, `Emblems.kt`, `Marks.kt`, `LineFit.kt`, `ChatChips.kt`, `Ponder.kt`, and `MenuBox.kt`: the desktop's menu (`MenuBox` at a point or under a button, `MenuRow`, `MenuRule`, `MenuNote`), used only where `UiInput.menusAtPointer` is true. It draws in a layer over the window (`UiOverlays.MenuLayer`: the desktop's is a Popup) with a clear scrim of its own, and everything else in it is Compose's. The phone's own `ui/components` (dialogs, the blur, the scaffold) shares the package name, so its screens' imports stayed |
| `ui.chat` | `ThreadView.kt` (the rows that aren't messages, and the approval card), `ChatRender.kt` (the messages' look and calls), `QuestionSteps.kt`, `ToolRuns.kt`, `ToolRunRow.kt`, `AskStack.kt`, `ChatTimeLabel.kt`, `ChatFollow.kt` (following the tail, Earlier messages) |
| `ui.settings` | `AgentRulesParts.kt` (an agent's permission rules, as items for a shell's own list, asking through `RulesHost`) |
| `ui.activity`, `ui.later` | The activity report and the send-later controls, written from a description and kept as they came (only `package` and `import` lines changed), with the data parts in `data.activity` and `data.later`. Each app gives them a place: `ui/settings/StatisticsScreen.kt` (the phone), `desktop/.../ui/ActivityPane.kt`; the sheets and rows round them are `ui/later/LaterHost.kt`, shared. `data.later` and `data.activity`'s `State.kt` are in `sharedui`, as they use more of Compose's runtime than `:shared` allows |
| `ui.home` (the session menu) | `SessionMenuSheet.kt` (its pages), `SessionMenuBox.kt` (the same offers drawn as a box where menus are boxes, below) and `SessionMenuState.kt`, which is how a screen has it: one `rememberSessionMenu(hub)` and one `SessionMenuHost(menu)`, then `menu.onRow(s)` on a row, `menu.onName(s)` on a name, `menu.open(s, page)` for a button or a key. It owns when the menu is offered. What a system's rule takes away goes in `offerOf` (the desktop's `deskMenuOffer`: no Rename in History). Also Home's rules, one set for both systems: `HomeGroups.kt` (the four groups and `homeGroup`), `HomeFilter.kt`, `HomeSort.kt` (the filter and the sort, pure, with their keys for `KeyValue`), `ServerPart.kt`, and `HomeFilterChoices.kt`, the filter's choices (Active, State, Agent, Project, Server, Clear) that the phone's sheet and the desktop's box both draw. Where they're kept is each system's: `HomeFilterPref.kt` and `HomeSortPref.kt` in `:app`, `Shell` in `:desktop` |
| `ui.nav` | `BottomNav.kt`: the bottom navigation, written from a description and kept as it came (only `package` and `import` lines changed). No longer used since the Console look's tabs (2026-11-10) |
| `ui.console` | The Console look's pieces (`ConsoleLook.kt`, `ConsoleWords.kt`, `ConsoleBoxes.kt`, `ConsoleBars.kt`, `ConsoleRows.kt`): the tag, the state and title lines, keys and values, the card, the answers, the bar and its keys, the tabs, the status band, the message box's frame, a list's row, choices, a switch's and a tick's marks, a text box's frame, a note, an empty state, a fact and a section (`ConsoleParts.kt`, CHANGE-10), written from a description and kept as they came (only `package` lines changed; tests in `:desktop`). A kit like `ui.components`, knowing nothing of the app, so the kit below may draw with it (`sharedui-layers`). Everything they draw in comes through a `ConsoleLook`: `atlasConsoleLook()` in `ui/theme/ConsoleAtlas.kt` fills it from Atlas's tokens, and `popupConsoleLook()` beside it is a pop-up's, provided as `LocalConsole` by the pop-ups' window so the kit's parts inside draw in the Console look (`Prose`, `Capsule`, `Ribbon`, `FrostedCard`, `Segmented`, the rows and fields). Home (`app/.../ui/home/StartScreen.kt`, `BottomTabs.kt`), the chat's frame (`app/.../ui/session/ChatScreen.kt`, `sharedui`'s `ui/session/StatusBand.kt`) and every pop-up use them; the desktop's pop-ups are the shared ones, its panes don't yet (docs/DESIGN.md, "The Console look") |
| `ui.usage` | `UsagePanel.kt`, `Model.kt`, `Logic.kt`: Home's usage pop-up, written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`). `FullestUsage.kt` is beside them: how full the fullest window is, as the panel says it. What goes into it is `ui/home/AllowanceCards.kt` (`:sharedui`): which agents show (`AllowanceCards`), each computer's sections (`AllUsage`, `usageSection`, with its words through `Strings`), whether the server has said anything yet (`AllUsage.said`) and the reset's clock; the phone gives it its resources in `home/PhoneUsage.kt` and the desktop its box (`desktop/.../ui/UsageBox.kt`) |
| `ui.voice`, `data.voice` (`:shared`) | Voice typing, written from a description and kept as it came: the key, the panel and the notes in `ui.voice`, the gesture, the box and the stitching of the recognizer's sessions in `data.voice`, with the words in `TalkWords.kt` and only `:app`'s `data/voice/` touching `android.speech`. Tests in `:desktop` and, for the recognizer's side through a fake, `:app`. The phone gives it Atlas and the permission dialog in `ui/voice/VoiceHost.kt`; the desktop has no voice |
| `ui.providers`, `data.providers` (`:shared`) | The agents and providers page and the provider editor with its model list (`Overview.kt`, `Editor.kt`, `Controls.kt`; `BackendWords.kt`, `Rules.kt`, `Model.kt`), written from a description and kept as they came (only `package` and `import` lines changed; tests in `:desktop`). The phone feeds and frames them in `app/.../ui/settings/ProvidersHost.kt`; the desktop doesn't show them yet |
| `ui.files` | The folder browser, a file's view and the download's bar (`FilesBrowser.kt`, `FileView.kt`, `TransferBar.kt`, `Pieces.kt`, `FilesLook.kt`), written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`), with the data parts in `data.files` in `:shared`. The phone frames them in `app/.../ui/files/FilesHost.kt` and hands a finished download to Android in `PhoneHandOff.kt`. `FileSize.kt` is the older size words the attachments still use |
| `ui.viewer` | What a host of the file view shares that isn't the sealed part: `MarkdownReading.kt`, the Reading view's rows (the chat's Markdown drawing, with a wide table or code block scrolling sideways in its row). The text's zoom and wrapping are kept by `data/ViewerText.kt` in `:shared` |
| `ui.changes`, `data.changes` (`:shared`) | A session's changes: the list and one file's differences (`ChangesView.kt`, `ChangesState.kt`, `ChangesLook.kt`), written from a description and kept as they came (only `package` and `import` lines changed; tests in `:desktop`), with reading the server's answers, the code colouring's scanner and the words in `data.changes`. `data/ChangesRepo.kt` makes the two requests. The phone frames them in `app/.../ui/changes/ChangesHost.kt`. The desktop draws them in its side pane (`desktop/.../ui/ChangesPane.kt`, `SidePane.kt`) through `ChangesPane.kt` (`ChangesPaneState` and `ChangesPaneView`), `ChangesCallsFor.kt` and `ChangesAtlasLook.kt`, new files in the same package: `ChangesView.kt` and `ChangesState.kt` stay as they were, so the list beside the lines is two `ChangesState`s over one chosen file, and the phone's own host still has its own copy of the requests and the look until it's moved onto these |
| `ui.web` | A web page's frame (`PageFrame.kt`: the load line, the failed page, the place for a download), written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`), with the decisions and words in `data.web` in `:shared`. The phone gives it a real web view in `app/.../ui/web/PageHost.kt` and `PageBinding.kt`, the only file that names `android.webkit`. The desktop has no web view, so it doesn't use it yet |
| `ui.share`, `data.share` (`:shared`) | Sharing into the app: the share screen and its list (`SharePage.kt`, `ShareDestinations.kt`), and in `:shared` what a share hands over, where it can go, the copies of its files, the hand-over to the New session sheet, the delivery and the launcher's recent folders; written from a description and kept as it came (only `package` and `import` lines changed; tests in `:desktop`), its look and words from the host. The phone's `app/.../ui/share/` holds the part's Android side (`ShareStart`, `sharedContentOf`, `ShortcutPublisher`) and its host (`ShareActivity`, `SharePhone.kt`). The desktop has no share target, so it doesn't use it |
| `ui.term`, `data.term` (`:shared`) | A session's live terminal, as far as it's shared: the panel, the key row and the screen's state in `ui.term`; the page's frame queue, its pacing, keys and words in `data.term` (written from a description and kept as they came; tests in `:desktop`). The web view that draws the terminal, the input view and the socket are `:app`'s (`ui/term/`). The phone frames it in `ui/term/TerminalHost.kt`. The desktop has no terminal yet |
| `ui.components` | The kit: `KitButtons.kt`, `KitInputs.kt`, `KitBoxes.kt` and `KitRows.kt` (docs/DESIGN.md, "The kit", since 2026-11-10: every screen's buttons, text boxes, containers and rows, over `ui.console`'s pieces, `kit-only` below); the older kit they replace screen by screen: `KitPieces.kt` (`Ribbon`, `Orb`, `FrostedCard`, `Capsule`, `ConditionChip`, `ReachChip`), `Fields.kt`, `Emblems.kt`, `Marks.kt`, `LineFit.kt`, `ChatChips.kt`, `Ponder.kt`, `Rows.kt` (`EntryCaption`, `ToggleRow`, `NavigatorRow`, `DetailRow`, `AffirmDialog`, `Segmented`), `Popups.kt` (`FrostedDialog`, `FrostedSheet`), `EngineText.kt`. The phone's own `ui/components` (dialogs, the blur, the scaffold) shares the package name, so its screens' imports stayed |
| `ui.chat` | `ThreadView.kt` (the rows that aren't messages: thinking, terminals, agents, diffs, notices, and the approval card), `ChatRender.kt` (the messages' look, `chatLook()`, what a tap or a copy does, `rememberChatCalls()`, and the app's own words round `ui.reply`: `MineBubble`, `ReplyBubble`, `CallRow`, `Markdown`, `CodeBlock`), `LinkAsk.kt` (where a link goes, and the question), `QuestionSteps.kt`, `ToolRuns.kt`, `ToolRunRow.kt`, `AskStack.kt`, `ChatTimeLabel.kt`, `ChatFollow.kt` (following the tail, Earlier messages) |
| `ui.reply`, `data.reply` (`:shared`) | The chat's messages: the owner's, Claude's replies and tool rows, in the "Console, spaced" look (`ChatLook.kt`, `ChatRows.kt`, `ReplyViews.kt`, `InlineText.kt`, `TableBox.kt`, `TableWidths.kt`), with reading Markdown, tables and the link and picture-path rules in `data.reply` (`ReplyBlocks.kt`, `ReplyTables.kt`, `LinkRules.kt`), written from a description and kept as they came (only `package` and `import` lines changed; tests in `:desktop`). The look and calls come from `ui/chat/ChatRender.kt`; the plan card, the message menu and Files' Reading view draw Markdown through it too |
| `ui.session` | A session's screen, as far as it's moved. `ChatList.kt` (what the list shows, following its tail, Earlier messages), `TranscriptItem.kt` (one item), `SessionWords.kt` (what's said of a session, what can be changed), `TerminalTextCard.kt`, `ChatTopLine.kt`, `PanelModel.kt`, `TaskPanel.kt`, `SessionSheetModel.kt`, `SessionInfoModel.kt`, `TopBar.kt`, `AllowanceStrip.kt`, `ChatUsage.kt`, `AttachParts.kt`, `AlwaysSheet.kt`, `ChatDrawer.kt`, `WhyAsked.kt`, `WithMessageMenu.kt`. Same package as the phone's, so its screens' imports stayed |
| `ui` | `Locals.kt`: `LocalFlash`, `LocalLifeScope`, `Launcher`: what a screen asks of the app round it. The desktop's `Launcher` says what it has no screen for is on the phone. `LocalVoiceTyping`: voice typing for a shared box (the session sheet's BTW tab), the phone's `ui/voice/PhoneVoiceTyping.kt`; none on the desktop |

**The seams** (`UiPlatform`), each implemented in `app/.../ui/AndroidUiPlatform.kt` and `desktop/.../DesktopUiPlatform.kt` and handed over once, with `SharedUi.install`, before anything draws:

| Seam | What it asks | Phone | Desktop |
|---|---|---|---|
| `UiWords` | The app's words by `Str`, `Plural`, and as a `Strings` | Compose's `stringResource`, through `StringIds` | `DesktopStrings`, reworded for the computer on screen |
| `UiFonts` | Plus Jakarta Sans and JetBrains Mono at a weight; what mono asks of its font | `res/font`; nothing | The copies in its resources; ligatures off |
| `UiDevice` | Haptics, the clipboard, how tall the window is, a blurred glow | The view's, the context's, `LocalConfiguration`, `BlurMaskFilter` | None, AWT's, the window's, Skia's |
| `UiInput` | How tall a pill is to the touch, a hand and a ring on a pill, a long press on code, selecting output, the Enter key, what opens a message's menu, where it opens (`menuAt`) and whether a menu is a box (`menusAtPointer`) | 48 dp, none, copies it, a long press on the row, `EnterKeyPref`, a long press, a sheet | 0, both, nothing (a mouse selects), `SelectionContainer`, its own `EnterKeyPref`, the other mouse button and where it went down, a box at the pointer |
| `UiClock` | The locale and 12 or 24 hours; a skeleton's pattern | `DateFormat` | The locale's short time; English's order for the chat's skeletons, as `getBestDateTimePattern` is JDK 19's and this builds for 17 |
| `UiDiagrams` | A closed mermaid block | `Mermaid.kt`, the web view | Says it's a diagram, and shows its source |
| `UiOverlays` | The window a floating card comes up in, and the clear layer a menu box (`MenuBox`) stands in. The card is shared | `FrostedPane`: Android's dialog window, the app behind blurred; no menu layer (menus are sheets) | A popup over the window, dimmed, in the middle; a popup with nothing drawn on it for a menu box |
| `UiOwner` | The owner's own check, and why what's behind it isn't offered | `OwnerCheck`: the fingerprint or the screen lock | None: it never calls `onOk`, and says to use the phone. A check that can't pass, so nothing is weakened |
| `UiImages` | A picture's preview, and those kept by path | `Chosen`, `Previews` | Skia's decoder, and the last 40 |

**The toolchain, checked with a dependency report before anything moved:** a new Kotlin Multiplatform module with JetBrains' Compose coordinates added six modules to `:app`'s runtime classpath, each only a pointer to AndroidX's same 1.12.1 artifact: `foundation`, `foundation-android`, `foundation-layout`, `foundation-layout-android`, `animation` and `animation-android` under `org.jetbrains.compose`, a `.pom` and a `.module` with no jar or aar. `:sharedui` takes those two as `compileOnly` in `commonMain`, AndroidX's in `androidMain` at the app's BOM and JetBrains' in `desktopMain`. `:app`'s classpath is then the same list, debug and release, plus the project itself, compared line by line. JetBrains' `ui`, `runtime` and `runtime-saveable` were already there, through Haze. The release APK went from 10163069 to 10179521 bytes: the words' `Str` entries and their ids, and the seams' classes.

**A new string in the shared drawing** is a line in `Str.kt` (or `Plural`) and in `StringIds.kt`, as for the data layer, and `WordsTest` holds it to the phone's text. `:app` and `:desktop` are the module's Kotlin friends, as `:app` is `:shared`'s.

**What the desktop's chat doesn't have yet,** for the parity list: the terminal, the usage strip and the session sheet's tabs, a message's menu (Copy text, Quote it, Rewind the chat here, its exact time), the "/" list, `/btw` and its card, voice, attaching files and their pictures, This session on an ask, a terminal's other menus (`ChoicesCard`), the status bar and to-do list, a blocked session's card and Carry on, the switch line, an agent's own screen, previews. What opens one of these from the chat says it's on the phone.
**What the desktop's session doesn't have yet,** for the parity list: the terminal, `/btw` and its card, voice, Always and This session on an ask, a terminal's other menus (`ChoicesCard`), a blocked session's card and Carry on, the switch line and the switch itself, an agent's own screen, previews. What opens one of these says it's on the phone.

**The session screen's size on the phone:** the release APK went from 10284273 to 10349813 bytes (65540 more): the words' `Str` entries and their ids, and the seams' classes.

**How the sheet and the menu reach the desktop:** `SessionSheetBody` is the sheet's content, whatever it opens in. Floating cards are shared (`Popups.kt`) with each system's window behind `UiOverlays`. What's awkward: `Launcher` is a class of lambdas rather than a small interface, kept because the phone's tests build it, and its words on the desktop come from `Ui`, so they can't be `Str`s. `UiOwner` holds the fingerprint on the phone. The owner has since said there'll be no fingerprints (CLAUDE.md, 2026-11-04), and another branch is taking them away: the seam should go with them. A few of the phone's words exist twice for the moment. A `TextFieldState` box stayed the phone's, for its keyboard's pictures: the desktop's is `EntryBox`, so the two boxes share what's round them, and not the box.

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
| `one-hue` | An `object Hue`, or a class of that name, at any depth, outside `sharedui` |
| `phone-sharedui-same-name`, `desktop-sharedui-same-name` | A top-level composable or class in a shell's `ui/` with the name of one in `sharedui` |
| `phone-desktop-same-name` | A top-level composable or class in both shells' `ui/`: a copy that never went through `sharedui`. A window's root and anything called `...Screen` don't count, as each system lays those out its own way |
| `same-file-same-package` | The same file name and `package` in two of `app`, `shared`, `sharedui` and `desktop`, main code only: they clash at dex as the same `XKt`. Tests may: each target's `HubRig.kt` is on purpose |
| `app-classpath` | `classpath-debug.txt` or `classpath-release.txt` missing from `android/app`, or JetBrains' `foundation` or `animation` in them (`animation-core` stays: Haze brings it). `:app:checkRuntimeClasspath` fails when either list differs from the build's graph, versions included |
| `no-biometric` | `BiometricPrompt`, `BiometricManager`, `FingerprintManager`, `OwnerCheck`, `android.hardware.biometrics`, `androidx.biometric`, a key that needs the screen lock or a credential prompt, in any module's code or tests; `USE_BIOMETRIC`, `USE_FINGERPRINT` or `androidx.biometric` in the manifest, the build files or the classpath lists (CLAUDE.md, "No fingerprints or screen locks"). Comments and strings don't count. Notifications' `setAuthenticationRequired` isn't one of these |
| `previews-ignored` | `.*-preview/` gone from `.gitignore` |
| `screen-side-margin` | A number at the sides of a screen's edge in the phone's `ui/` or `sharedui`'s `ui/`: a list's `contentPadding`, or a `.padding` in a list item (`animateItem`), a scrolling column (`verticalScroll`), a screen's content (`fillMaxSize`, `hazeSource`, `then(source)`), a bar under the status bar (`top = top`, `status`), a section's `Ribbon` or a `...Card` call. A padding after the chain has drawn a surface (a fill, a clip, a ring, glass, a touch target) is that surface's own and passes. Take the margin from `components/ScreenEdges.kt` (docs/DESIGN.md, "Spacing"). `MARGIN_ALLOWED` names the exceptions, each with why, and an entry no longer needed fails. The desktop isn't checked: its window is its own layout |
| `kit-only` | A screen in the phone's `ui/` or `sharedui`'s `ui/` building a button, an input or a container by hand where the kit has one (docs/DESIGN.md, "The kit"; owner, 2026-11-10): a call of `Capsule`, `FrostedCard`, `FrostedSheet`, `FrostedDialog`, `FrostedPane`, `EntryBox` or `BasicTextField`, or a clickable, selectable or toggleable modifier chain that draws its own outline and fill (`.border` and `.background`, or `frostChoice`, `frostLayer`, `popupFrost`). Not checked: the kit's own files (`sharedui`'s `components/`, `console/`, `theme/`, `fx/`, `platform/`, the phone's `components/`), the sealed parts with looks of their own (`activity`, `changes`, `files`, `later`, `message`, `nav`, `providers`, `reply`, `term`, `usage`, `voice`, `web`), and the desktop's panes. Today's uses are counted per file and kind in `KIT_ALLOWED`: one more fails, and one fewer fails until its count comes down, so the counts only shrink (`scripts/arch-check.py --kit-counts` prints today's, to paste in after a batch) |
| `allowlist` | A line in `ALLOWED` that's no longer a breach; a line in `MARGIN_ALLOWED` that's no longer a breach; a count in `KIT_ALLOWED` higher than what's there |

**The allowlist** is `ALLOWED` at the top of `scripts/arch-check.py`: each known breach by rule, file and name, with a line of why. A new breach fails until it has a line. A breach taken away fails until its line goes too, so the list can only shrink on purpose. `KIT_ALLOWED` beside it holds the kit's counts: per file and kind, each batch of screens moved to the kit lowers them.

**A new string** has no line here: `StringIds.kt`'s `when` has no `else`, so a key in `Str.kt` without its line doesn't compile in `:app`, and `WordsTest` and `StringsTableTest` hold the keys to the phone's text.

**What they can't see:**

- Logic copied under another name, or a part renamed to get past them. This stays review's job. `ChatPane.kt` once mirrored `ChatScreen` that way; both now use `ui.session.ChatList.kt`, and `sendPrompt` in `:shared`.
- Same-named plain functions and values between the shells and `sharedui`, and members or local functions anywhere. Only `desktop-no-kit` looks at plain functions and values, and only at the top level.
- Something built in a shell that could be shared. They catch what's forbidden, not what's missing.
- A name reached without being written: reflection, or a string handed to `Class.forName`. Comments and strings are skipped on purpose.
- `:desktop`'s classpath, what's inside a jar, or a dependency that changes behaviour at the same version.

## The desktop app (step 2 of the desktop plan, built 2026-11-02)

`android/desktop`: Compose for Desktop 1.12.1 over `:shared`, a JVM app, Linux first and written to be portable. It pairs by a pasted `hypernova pair` link, lists one server's sessions in the phone's four groups with the chosen session beside them, answers Allow or Deny there, and has History, Rename, Stop, Remove from list, New session, and the session's chat under them: it reads, replies and answers questions and plans. What's left of the phone's is in "The parity list" below. A server switcher is there because `Kernel` already had the rest. How to run it: docs/DEV-SETUP.md, "The desktop app". Its packages (a `.deb`, a folder, a `.dmg` for each Mac processor and a Windows `.msi`, each with its own Java): docs/RELEASING.md, "The desktop client's packages".

**Run on a display? A virtual one.** The tests have no window: Compose's test scene, on real TLS, real files and the real `Kernel`, the demo server included (`DemoServerTest`). The window itself (`Main.kt`) has run under Xvfb, and the owner has opened it on a real 4K monitor, which is how its size came up. The scale hasn't been seen on a real monitor, GNOME or Wayland yet. On Linux only so far; nothing has run on a Mac or Windows, and the ACL path in `OwnerOnly`, `MacKeychain` and `WindowsDpapiKeychain` are the parts of that written blind. CI's packages job is the first thing that will run them there, on its runners: installed, opened, and paired with the demo server (`scripts/test-client-package.sh`).

| Where | What |
|---|---|
| `desktop/src/main/.../desktop/` | `DesktopPlatform.kt` (the seams), `DesktopStorage.kt` (the folder, owner-only files, settings), `DesktopKeys.kt`, `DesktopTokens.kt` (each server's token, off the disk), `Keychain.kt` (each system's program for a secret), `DesktopStrings.kt` (the table, `Ui`: the screens' words), `Cards.kt` (what a card says and offers, plain Kotlin), `Shell.kt` (the window's state and the pairing), `TrayAlerts.kt` (the tray, what an alert says, the focus), `Scale.kt` (how big everything is drawn, and the zoom), `DesktopUiPlatform.kt` (what the shared drawing asks: above, "The shared drawing"), `DeskAttach.kt` (a prompt's files, by the phone's rules), `Main.kt`, `AppName.kt` (the visible name: one line for the rename) |
| `desktop/src/main/.../desktop/ui/` | `WindowRoot.kt`, `TokenWait.kt` (the window's root, and a server waiting for its keychain), `PairScreen.kt`, `SessionsScreen.kt` (the list, and when it's one pane or two), `HistoryList.kt` (History's list), `SessionPane.kt` (the chosen session), `ChatPane.kt` (its chat's list, the box and where a link goes), `SessionActions.kt` (its Resume, and the buttons that open the session menu's Rename and Remove and end it), `Modal.kt` (a question over the window), `NewSessionPane.kt` (New session), `AtlasTheme.kt` (the motion and the clock); `AtlasPlate.kt` (the chart, the one part of Atlas still copied: `fx/Atlas.kt` draws on `android.graphics`) |
| `desktop/src/test/` | `PlatformTest`, `KeychainTest`, `KeychainTokensTest`, `WordsTest`, `CardsTest`, `ScaleTest`; through the real screen, `PairingTest`, `KeychainPairingTest`, `TokenWaitTest`, `TokenGateTest`, `TokenGoneTest`, `ApproveTest`, `PanesTest`, `HistoryTest`, `SessionActionsTest`, `NewSessionTest`, `ConversationTest`, `StatusBarTest`, `TopBarTest`, `SessionSheetTest`, `SessionMenuTest`, `MenuBoxTest`, `MessageMenuTest`, `ChatBoxExtrasTest`, `TrayAlertsTest` (`FakeDaemon`, real mutual TLS on loopback), `RendersTest` (pictures in `build/renders`), `DemoServerTest` (a running demo server) |
| `desktop/src/probe/` | `PackageProbe.kt`: in no package; pairs an installed one from inside its own Java, for `scripts/test-client-package.sh` |
| `desktop/packaging/`, `desktop/icons/` | `client-names.sh` (the package's names: two lines for the rename), `legal/`, `deb-menu-optional.sh`; the icons, and what makes them |

**The seams:**

| Seam | Here | |
|---|---|---|
| `Strings` | Real | The phone's `res/values`, read at run time, every key tested; `locale` and the clock's pattern are the JVM's |
| `Storage`, `Prefs` | Real | JSON files in the client's own folder, 0600 in 0700, atomic, written behind as SharedPreferences does. The servers' tokens are kept off the disk on the way (`DesktopTokens`) |
| `DeviceKeys` | Real, weaker than a phone's | The system's keychain where one answers, else an owner-only file; Settings says which. Unproven on a Mac and on Windows until CI |
| `Ticks` | Real | `nanoTime` plus any sleep the wall clock shows |
| `MainThread` | Real | Swing's event thread, which is also `Dispatchers.Main` (`kotlinx-coroutines-swing`) |
| `RetryAlarm` | Real | Checked every second against `Ticks`, so it's due as the computer wakes; it doesn't wake it |
| `Log` | Real | Standard error: warnings always, the rest with `HYPERNOVA_CLIENT_DEBUG`; and the debug log while it's on |
| `AppInfo` | Real | The version as a local build of the phone app says it; `versionCode` at its top, so a server's APK is never an update |
| `DeviceInfo` | Real | The host's name, `Desktop, Linux amd64` |
| `NetworkWatcher` | Real, by polling | The JDK's interfaces, without virtual bridges, every 5 s. `kind` is `Wifi` with any and `None` with none: it can't see more. It says nothing about the internet. No hotspots |
| `ScreenWatcher` | Nearest thing | The window getting the focus. The JVM isn't told about the screen |
| `BackgroundLink` | Honest no-op | `running` is true: the process is the link, closing the window ends both |
| `Alerter` | Real where there's a tray | `TrayNotifier` over AWT's tray: what needs input, while the window isn't in front. No tray: quiet, and the window's title counts it. `canPost` says which. |
| `NoteNotifier` | No-op that logs | Nothing to open for a waiting message's note here. Notes are still marked seen. |
| `thumbOf` | Null | Nothing attaches pictures here |
| `started` | Nothing | No widgets follow it |

**Changed in `:shared` for it**, each with Android's behaviour the same: `AllowRule.kt` (the rule and `Secrets`, moved from `WidgetState`, which calls them now), `Http.httpsOnly` (off on Android), `DeviceKeys.publicKey()` (null on Android, so `PhoneCredentialStore.keys()` checks nothing there), and for History `Chat.inHistory`, `PastEntry`, `PastSearch.rows` and `rememberFullText`, and for the session menu `DeleteKind`, `RestartKind`, `MenuOffer` and `SESSION_NAME_MAX`, and for the think-twice card `Fault` and `IncidentList`, each lifted whole from the phone's `ui/`, with `ui/home/SessionMenu.kt` and `ui/components/Faults.kt` keeping the names for the phone's screens and tests.

### The parity list: what the desktop has of the phone's

The owner, 2026-11-03: "let's keep working on the desktop version to have parity with the Android app". This is what that work goes by, from `android/app/.../ui/`, screen by screen. **There**: it does what the phone does. **Partly**: the row says what's missing. **Not yet**: wanted, not built. **Not meant to be**: with why. The chat and the terminal wait for the phone's chat code to move to a shared module.

**Pairing and the link**

| Phone | Desktop | |
|---|---|---|
| Pair from a pasted link | There | |
| Scan the server's QR code | Not meant to be | The owner: "the QR code will always be for a phone"; a desktop pastes the link |
| A link from outside the app, "Add this server?" | Not yet | Nothing hands the desktop a `hypernova://` link |
| Device certificate, mutual TLS, the route's pin | There | The key and tokens in the system's keychain; weaker than a phone's keystore, and said so |
| Reconnect, offline card, Reconnect now, a 401 unpairs | There | No hotspot sweep: a `.1` on a desktop is a Docker bridge |
| Keep the link open in the background | Not meant to be | Closing the window ends the process, and Settings says so |
| Several servers, the switcher | There | |
| All servers (Home, History, New session, Settings) | Not yet | One server on screen at a time |
| Forget a server | Partly | Only when its token is lost (`TokenWait`); no Unpair in Settings |

**Home**

| Phone | Desktop | |
|---|---|---|
| Three groups, what a card says, state chips | There | Two panes instead of cards |
| Allow and Deny on the card | Partly | In the pane, with Allow only beside the whole command (rule 3 of "The desktop app"), on purpose and stricter than the phone. A question or a plan is answered on the phone |
| The logo goes to the list at its top | There | From a session, History, New session and Settings: the same `HomeMark` |
| An isolated session under the session that started it, or by itself with "from" and its name | There | `familyRows` (`data/Family.kt`) and the line, the indent and the "from" line (`ui/home/FamilyParts.kt`) are shared; each list draws the rows it's given. The groups don't fold here |
| Search | There | A box over the list that stays while it scrolls (History's `SearchBox`, the phone's "Search sessions"), through `HomeSearch.find` and the server's full-text hits as on the phone, with the snippet in place of a plain last line and the same dim notes. The open session stays open when the search doesn't find it. Ctrl+F (Cmd+F on a Mac) puts the cursor in the box, the arrows walk the rows shown, Enter opens the marked one in a narrow window, Escape clears and then gives the keys back; a Tab press doesn't stop at it. The words are kept for each server while the window is open and the logo clears them; nothing is saved. `SessionSearchTest` |
| Filter and sort | There | The phone's `HomeFilter` and `HomeSort` (`ui/home`), the groups from `homeGroup`, the order from the sort (`familyRows` follows it). Two square keys on the search box's line, each opening a small box under it (the desktop's one `MenuBox`, as the usage's and the session menu's) that a click outside or Escape closes: the filter's (the shared `HomeFilterChoices`, applied at once, the box stays; Agent only with both agents, Project only with two or more, scrolling inside; no Server, one is shown at a time) and the sort's (Name, Recent activity, Project, picked and closed). While a filter is on, "Showing: …" under the box with a cross, and in amber how many that need you are hidden (a click shows them). The search looks only among what the filter shows; nothing left says "No sessions match this filter". One filter and one sort for every server, kept on this computer between starts (`hypernova_ui`, the phone's keys); the logo leaves both. The keys take no focus from a mouse press, so the cursor in the search box stays; a Tab from the box reaches them, a Tab from elsewhere doesn't stop at them. `SessionFilterSortTest` |
| Unread dot | There | The phone's rule and marks (`data/Unread.kt`: `ReadMarks`, `ReadState`), kept on this computer for each server in `hypernova.read.<server>` (the first start marks nothing that ended before it; a server paired anew has a new id, so it starts fresh). A Completed row has the mint point before its title and a screen reader hears "Unread reply"; nothing else on the row changes. A session is read by being on screen with the window focused, and a reply that comes while it is open is read as it comes: `MarkReadOnScreen` (`:sharedui`, `data/MarkRead.kt`), the phone's and the desktop's, with the window's focus (`LocalWindowInfo`) as the one thing the desktop adds. A reply that comes while the window is behind or hidden stays unread until the window has the focus again with that session open. `SessionUnreadTest` |
| Usage cards | There | One quiet mark by the server's name in the top bar (the phone's usage dial and how full the fullest window is, as the panel says it, amber from 80%, red from 100% or when limited), with the words "Limits" on hover, and a box under it with the phone's own sections (Claude Code, Codex, the windows, when each resets, by `AllowanceCards.choose`), the phone's `UsagePanel`, that a click outside, Escape or another click on the mark closes; Enter on the focused mark opens it. No mark and no box while the server has said nothing about usage. The same at every width: it is a box over the window, never a pane that takes room from the list or the chat (also from 1560dp). A server that isn't linked says so as the phone's All servers does ("vega offline", and Codex's "These are from 3:40 PM"). `UsageMarkTest`. The mark is compact (the dial and the figure, a 32dp-high target) and the top bar's gaps are smaller (4dp between the buttons, 6dp by the logo and the name), so a window of 1200dp keeps the buttons on one line and the list as high as without usage; the server's name gives way with an ellipsis before the link's word or the mark do. The bar is one line from 1140dp of bar (a 1172dp window; it was 1020dp): measured with a 12-letter name, "reconnecting" (the longest word) and 100%, it held at 1140 and failed at 1110 (`UsageMarkTest`) |
| Cards above the sessions (account, providers, prompts for gone sessions, outdated jobs) | Not yet | Tray alerts say an account needs its owner |
| The session menu: Rename, Mode, Model, Effort, MCP servers, End session, Restart, Remove from list, each as `MenuOffer` offers it | There | The phone's own offers and pages (`ui/home/SessionMenuSheet.kt`), through one shared part (`ui/home/SessionMenuState.kt`): the other mouse button on a row of the list or of History (the box opens at the pointer), a click on the name over the open session (under the name), or the keyboard's menu key or Shift+F10 for the row it's on (under the row). **A box, not a sheet** (`SessionMenuBox.kt`, `MenuBox`; the phone's stay sheets): rows of 32 dp with their marks, Mode, Model and Effort with today's choice at the end and a second list beside the row for Mode and Effort (the mode's picker with its think-twice card; the effort's levels, today's ticked), in the menu's place with a way back where the window has no room beside it; what ends or removes (End session, Remove from list) last, under a line, in red; Rename as a field in a box where the name stands. Arrows walk it, Enter picks, Escape or a click outside closes it and the focus goes back. A screen reader hears the session's name for the box and a button for each row, as for the sheet. Model's choices are still the phone's sheet (its picker and its switch are one in `ModelSwitch.kt`), and so are Remove's and Restart's confirms and MCP servers. `MenuBoxTest`, `SessionMenuTest`. The pane's Rename, End session and Remove from list buttons open its pages. None while the server is off the link, as on the phone. No Rename in History: it would resume the session. The phone still opens it with its own state (`StartScreen.kt`, `ChatScreen.kt`) |
| Resume with nothing sent (History's long-press, an ended session's key) | There | A Resume button in the pane of any ended session, the shared `ReopenButton` and its words (`ui/session/ResumeKey.kt`); `SessionActionsTest` |
| The session sheet's MCP tab: its own connections, reconnect, off and on, sign in | There | The phone's own (`ui.session.McpTab.kt`), a tab of the session sheet |
| Card swipes | Not meant to be | A pointer has the pane's buttons |
| Keys: arrows, Enter, Escape, Tab, the menu key or Shift+F10, zoom | Desktop only | |

**A session**

| Phone | Desktop | |
|---|---|---|
| Chat (transcript, prompt box, queue, offline queue, held prompts, rewind, message menu, attachments, quick prompts) | Partly | The transcript, the box, the queue and the offline queue are there, the phone's own drawing (`:sharedui`). A right click on a waiting message offers Change and Discard, the phone's long press (`WaitingEditBody`). No rewind, the rest of the message menu, attachments or quick prompts: "The shared drawing" lists what isn't |
| Live terminal | Not yet | Not begun |
| Answer a question or a plan, Always, Allow these N | Partly | Questions and plans are answered in the chat. Always is on an ask's card beside its whole command, after a confirm with Claude Code's suggested rule and where it goes, not the phone's sheet for editing them. No Allow these N yet |
| Session sheet: what the list already knows (folder, model, mode, where it runs, agents, queue, context, times) | There | In the pane |
| Isolated sessions: the switch, its network line and extra folders and its confirm on New session; the mark on a row and in the facts; the end checks with Restore in the session sheet; their own Isolated sessions page in Settings, its row saying their state, and the not-ready note's way there | There | The phone's own parts (`ui.home.IsolatedStart.kt`, `ui.session.IsolatedMark.kt` and `IsolatedPart.kt`, `ui.settings.IsolatedSettings.kt`). A row says only "isolated"; its network and folders are in the pane's facts. The page is the phone's part in the window's frame (`IsolatedSettingsPane.kt`), over Settings as an agent's form is; the note opens it through `Launcher.isolatedSettings` |
| Background commands ("1 shell"): the Agents tab's list and the count | Not yet | `:shared` has them (`WorkerBoard.shells`, `Chat.shellsRunning`); needs the agents tab or a row in the pane |
| A list's quiet "1 shell" mark, and a Monitor as Working | There | `Chat.plainShells` and `Chat.occupied` in `:shared`; on the phone beside the card's chips, on the desktop on the row's top line. The chat's status bar saying "Waiting for its Monitor" is the phone's: the desktop has no status bar yet |
| Chat (transcript, prompt box, queue, offline queue, held prompts, rewind, message menu, attachments, quick prompts) | Partly | The transcript, the box, the queue and the offline queue are there, the phone's own drawing (`:sharedui`). No quick prompts: "The shared drawing" lists what isn't |
| A message's menu: Copy text, Quote it, Rewind the chat here, its exact time, a waiting prompt's Change and Discard | There | The phone's own (`PostMenu.kt`, `PendingMenu.kt`), on the other mouse button, still as the phone's sheet in the middle of the window: their rows and their frame (`ChatDrawer`, `PopupSheet`) are drawn together in files that aren't changed here, so they can't be a box at the pointer yet (what's needed: `PostMenu.kt` and `PendingMenu.kt` taking their rows as a list that a frame draws, and `ChatDrawer.kt` asking `menusAtPointer`). No Select page: a mouse selects the words where they are |
| The "/" list in the box, its hint | There | The phone's own (`Shortcuts.kt`), and Tab puts the best match in |
| Attaching files to a prompt: uploaded at once, shown, retried, waited for; a picture from the clipboard | There | `EncloseState` is shared, with the phone's rules (`DeskAttach.kt` scales a photo as `Picked.kt` does). The system's file dialog for the paperclip, Ctrl+V for a picture. No camera. No files picked on the server (the phone's Add files, Any file, On the server): the desktop has no folder browser yet, though a box's server files go as mentions there too, since `sendPrompt` and `ServerFiles` are shared. Whether Skia keeps a photo's location and turns it upright isn't checked |
| A prompt's sent pictures and files | There | Their pictures come from the server (`DeliveredDocuments`). A sent file opens in the side pane (Files, below) |
| The top bar (usage strip): the context ring, mode, effort, the plan's windows and any of the items Settings chooses, Compact past 85%, the blocked mark | There | The phone's own (`ui.session.AllowanceStrip.kt`, `TopBar.kt`), between the card and the chat. Settings has the phone's row for what it shows (`ui.settings.TopBarSection.kt`), kept on this computer. The strip is one card that opens the session sheet: its mode, model and effort aren't targets of their own yet, so they don't open their choices under themselves. What that needs: `UsageStripView.kt` making those three parts buttons that say where they are, and `ModelSwitch.kt` splitting the model's list from its sheet so a box can draw it |
| The status bar and its details: what it's doing, to-dos, the agents, the whole command, the turn's time and tokens, Stop | There | The phone's own (`ui.session.ChatTopLine.kt`), over the box. An agent's row says its screen is on the phone. Opened, it keeps to 45% of the pane |
| Answer a question or a plan, Always, Allow these N | Partly | Questions and plans are answered in the chat. Always also needs an owner check the desktop hasn't got |
| Session sheet: what the list already knows (folder, model, mode, where it runs, agents, queue, context, times) | There | In the pane, and the sheet's Session tab |
| Background commands ("1 shell"): the Agents tab's list and the count | There | The sheet's Agents tab (`ShellsPart.kt`) |
| Session sheet: switch model, effort or mode; Blocked; rules in effect; why it asked; agents tab; MCP tab; commands tab; BTW tab (typed only: no microphone); git; the actions | There | The phone's own content (`ui.session.SessionSheet.kt`). It's in the side pane (see What changed): beside the chat where the chat keeps 480 dp, else the phone's card over it. **No Bypass:** it isn't offered, and it says why (`UiOwner`). What needs the owner's check on the phone (Always) says to use the phone |
| Session sheet: another agent | Not yet | The sheet's line says it's on the phone: `EngineMoveSheet.kt` waits for the new session's pickers |
| Session sheet: another provider, a live terminal, an agent's own screen | Not yet | Each says it's on the phone (the desktop's `Launcher`, `UiScreens`) |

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
| Files: browse, view, download | There | The phone's own folder browser, file view and download bar (`ui.files`, `data.files`) in the side pane (`FilesSide.kt`), through `FilesPane.kt` (`FilesPaneState`, `FilesPaneView`), `FileViewHost.kt` (what the phone's `DocumentViewer` did inline, now used by both) and `FilesAtlasLook.kt`, new files in `ui.files`; the sealed ones stay as they were. It opens from the session sheet's Project files and from a file named in the chat, a changed file's card and a sent attachment, the desktop's `Launcher` for the session being given those two ways in (`FilesOpener.kt`, `SessionPane.kt`); `path:12` opens at line 12, but nothing in the chat names a line yet. A pane 900 dp or wider (as What changed) has the folder on the left and the file on the right; narrower, one after the other. Pictures are decoded by Skia; a PDF, which the shared view can't show, says so and offers Save. Save is the system's own dialog, after the file has come with the bar's Stop; the dialog put away saves nothing. Open with goes only to a picture (png, jpg, gif, webp, bmp), a PDF, plain text (txt, log, md, csv, tsv), sound (mp3, wav, flac, ogg, opus, m4a, aac) or film (mp4, m4v, webm, mkv, mov, avi) (`harmlessToOpen`, `NamedFile.kt`); anything else, and Send, shows the copy in its folder (`DeskHandOff.kt`, `DeskActions`). The bar's three buttons and their words are the shared view's and aren't changed, so a script's "Open in…" shows it in its folder. Refusals are the phone's words. Keys: the arrows walk the rows, Enter opens, Backspace goes up, Escape closes the file and then the pane. Ctrl+F isn't there: the shared view has no find. The web page and previews stay the phone's. `SessionFilesTest` |
| What changed | There | The phone's own pages (`ui.changes`) in the side pane, opened from the session sheet's Git part (the one place the shared drawing has it: the session menu and the status bar have no line to it). **The side pane** (`SidePane.kt`) is one pane at the right of the chat that holds the session sheet or What changed, one at a time: opening one puts the other away. Where the chat keeps 480 dp beside it, it stands to the right of the chat; narrower, What changed takes the chat's place, with Back, and the sheet comes up over the chat as the phone's card. The line between them is dragged (or moved with Left and Right once it has the keys), between 440 and 1200 dp and never leaving the chat under 480, and kept on this computer in the window's file (`sidePaneDp`, `SideWidth.kt`). A pane 900 dp or wider has the list of files on the left and the chosen file's lines on the right; narrower, one after the other as on the phone. Escape goes back a step (from a file to the list), then closes the pane, then does what it did before; the arrows walk the files while the pane has the keys; Ctrl+C copies selected lines. Choosing another session shows its changes, and nothing of the first while they load. `SessionChangesTest`, `SideWidthTest`, pictures in `ChangesRendersTest` |
| Usage over time | There | The report (`ui.activity`), on a page of its own under the top bar, across the window instead of in the pane. All servers is a pill on that page: the desktop has it nowhere else |
| Send later | There | The other mouse button on Send, where the phone has a long press; the waiting rows and their sheet are shared (`ui/later/LaterHost.kt`) |
| Start later (a held Start) and Scheduled | There | The other mouse button on New session's Start; Scheduled is a page of the top bar with All servers beside the server pills, as Usage over time is (`desktop/.../ui/ScheduledPane.kt`, `ScheduledBody` is shared) |
| Agents boards, an agent's own screen | Not yet | Only a count in the pane |
| Settings: debug logging | There | The desktop's only part of the phone's Settings |
| Settings: where the key and tokens are, alerts | Desktop only | |
| Settings: an agent's permission rules | Partly | The phone's own parts (`sharedui`'s `ui/settings/AgentRulesParts.kt`), from Settings on the server on screen, and written to do all the phone does. Not settled: `RulesScreenTest` sometimes stays on Loading after the server has been asked, not yet explained, and it hasn't run against a real server |
| Settings: providers, account and sign-in, agents' settings, MCP, plugins, skills, environment, versions | Not yet | |
| Settings: every one of an agent's settings, the form (`ui.settings` in `sharedui`, `AgentFormPane.kt`) | There | Same rows and same one-tap confirm as the phone, what runs code included: there's no fingerprint to wait for. A row with a screen of its own only says which, until those screens come |
| Settings: providers, account and sign-in, the short list of agents' settings, MCP, plugins, skills, environment, versions | Not yet | |
| Settings: notifications per group, top bar, typing, display, the server's switches (auto-update, debug, Browse outside projects), checklist, connection log | Not yet | |

**What only a phone is for**

| Phone | Desktop | |
|---|---|---|
| Notifications | Partly | Tray alerts for what needs input, saying who and never what, with no Allow on them. No Answer or finished alerts |
| The widget | Not meant to be | Android's home screen |
| Haptics, the pulse of a needs-you mark, the grain, blur | Not meant to be | No motor, and left out of Atlas here (rule 8 of "The desktop app") |
| The app's update offer | Not meant to be | A server offers the phone's APK. The desktop updates by its packages (docs/RELEASING.md) |
| Glasses | Not meant to be | Lens has left this repository, and the phone has no screen for them now |

## The server on a Mac (2026-11-01)

The server installs on a Mac again, without an app: `scripts/install-macos.sh`, the
LaunchAgent in `daemon/src/cli/launchd.ts` ([INSTALL.md, "On a Mac"](INSTALL.md#on-a-mac)).
The Mac facts, checked against the code that day: state in
`~/Library/Application Support/Hypernova`, logs in `~/Library/Logs/Hypernova`, `HYPERNOVA_SUPPORT` and
`HYPERNOVA_LOGS` winning there as on Linux (`XDG_*` is Linux's only), the shell block in `~/.zshrc` (zsh only;
it now also adds `~/.local/bin` to PATH), and macOS's folder prompts naming `node`. One edge, for test copies:
the status line's tap (`teeBlock` in `hooks.ts`) writes to the Library folder by name, not `HYPERNOVA_SUPPORT`.
It has run on GitHub's Mac runners on both processors, not yet on a person's own Mac.

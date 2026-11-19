<!-- Modified by Leonardo Merza, 2026. See NOTICE. -->
# Dev setup notes (this Mac)

On some networks `dl.google.com` serves small files but hangs on large
ones. Google's Maven and the Android SDK
repository both live there, so this Mac uses mirrors. **Nothing below is committed config
that affects other people:** the project only switches to a mirror when a machine opts in.

## Gradle (Google Maven)
- `~/.gradle/gradle.properties` has `hypernova.googleMirror=https://maven.aliyun.com/repository/google`.
- `android/settings.gradle.kts` uses that mirror *instead of* `google()` when the property is set,
  and restricts it to `com.android.*`, `com.google.*` and `androidx.*`. Everything else comes from Maven Central.
- Without the property, it's the normal `google()` repository.

## Android SDK
- `cmdline-tools` isn't installed. SDK packages come from the Tencent mirror of
  Google's repository (`https://mirrors.cloud.tencent.com/AndroidSDK/`), with the SHA-1 checked against
  Google's `repository2-3.xml` from the same mirror. That only catches transfer errors: the checksum
  and the zip come from the same server. A Gradle checksum for Google's real index can be added later.
- `platforms/android-37.0` was installed by hand with a generated `package.xml`, since AGP ignores a platform
  without one. compileSdk 37 is required by Compose 1.12 and Haze 2.
- Emulator: system image `system-images/android-36/google_apis/arm64-v8a` (r07). The AVD `hypernova` is 1260×2800 @ 480dpi,
  matching the Nothing Phone 3's size, with the punch-hole cutout overlay and gesture navigation turned on.
  - Run it headless on the Mac GPU with `emulator -avd hypernova -no-window -no-audio -gpu host`.
  - Don't use `-gpu swiftshader_indirect`: software rendering takes ~800ms a frame and makes motion meaningless.

## Toolchain
- JDK: Android Studio's bundled JBR 21 (`/Applications/Android Studio.app/Contents/jbr/Contents/Home`).
- Kotlin 2.4.21: AGP 9's built-in Kotlin picks it up from the root `plugins {}` block, and Haze 2 needs it.
- JetBrains' Compose runtime 1.12.1 for `:shared`: the one Haze already brings in, which is `androidx.compose.runtime` 1.12.1 on Android. Move it with the app's Compose, or the app's classpath changes.

## Screen tests (Robolectric and Roborazzi)
`android/app/src/test/java/com/prudnikweb/hypernova/ui/screens/` draws Home, the chat, the session
sheet, the New session sheet, Settings' parts and Statistics on the JVM (Robolectric, Compose's test
rule) with a fake hub (`FakeHub`, `Samples`): no phone, no network. Each test clicks and checks what the
fake hub was asked, and takes a picture of the screen (Roborazzi). The pictures are in
`android/app/src/test/snapshots/`, one phone size (`robolectric.properties` beside the tests).
- `./gradlew :app:testDebugUnitTest` runs them with the rest; it doesn't compare the pictures.
- `./gradlew :app:verifyRoborazziDebug` compares them: a picture that changed fails its test, and
  `app/build/outputs/roborazzi/<name>_compare.png` shows the old one, the difference and the new one.
- A change to how a screen looks on purpose: `./gradlew :app:recordRoborazziDebug` (all of them, or
  `--tests '*.ui.screens.HomeScreenTest'` for one class) writes them again; look at the new pictures
  before committing them.
- The first run downloads Robolectric's Android jar (SDK 35) from Maven Central.

## The shared module
`android/shared` (docs/PLATFORMS.md, "The shared module") builds for Android and the desktop JVM.
- `./gradlew :shared:desktopTest` and `:shared:testAndroidHostTest` run its tests on each target. `:app:testDebugUnitTest` no
  longer runs the plain data tests that moved; run all three (CI does, `.github/workflows/android.yml`).
- `shared/src/hubTest/` is compiled by both modules: the real hub against `FakeDaemon`, on `TestDevice` (the seams in memory,
  in `commonTest/.../live/`) in `:shared`, and on Robolectric in `:app`. Each side has its own `HubRig` and `RigRunner`, with the
  same calls: a test that needs Android in its body stays in `app/src/test`.
- Those tests compare the words the app shows: `XmlStrings` reads `app/src/main/res/values` as aapt compiles it, and
  `StringsTableTest` checks it against Android's own Resources for every key.
- `:shared:compileKotlinDesktop` alone is the quick check that nothing of Android got in.

## The desktop app

`android/desktop` (docs/PLATFORMS.md, "The desktop app"), from `android/`:

```bash
./gradlew :desktop:run       # the window. Needs a display: with none it says so and stops
./gradlew :desktop:test      # no display needed: Compose's own test scene
```

`:desktop:test` runs three test classes side by side, each in its own process. Gradle deals classes to those processes in turn, so `slowestTestClasses` in `desktop/build.gradle.kts` sets who goes first. When a class becomes one of the slowest, add it there. A class that isn't listed still runs.

- **Where it keeps things:** `~/.local/share/hypernova-client` on Linux (`$XDG_DATA_HOME` if set), `~/Library/Application Support/Hypernova Client` on a Mac, `%LOCALAPPDATA%\Hypernova Client` on Windows. `HYPERNOVA_CLIENT_HOME` overrides it: use that for a test copy, as one pairing and key is all a folder holds. `HYPERNOVA_CLIENT_DEBUG=1` logs to standard error (warnings always go there).
- **Its key and tokens** go in the system's keychain, under items of that folder's own (docs/DECISIONS.md, "The desktop client's key in the keychain" and "The desktop client's tokens in the keychain"), so a test copy leaves items behind in yours. `HYPERNOVA_CLIENT_KEYCHAIN=off` keeps them in the folder's files instead; `:desktop:test` always does. Turned on again later, they move; turned off after they've moved, a server waits for its token (it isn't asked).
- **To try it with nothing real behind it,** pair with the demo server (`demo/README.md`) on loopback. It tells a client to dial what `HYPERNOVA_DEMO_ADDRESS` says, and the default is the emulator's name for this machine:

  ```bash
  HYPERNOVA_DEMO_ADDRESS=127.0.0.1 HYPERNOVA_DEMO_PORT=47391 HYPERNOVA_DEMO_HOME=/tmp/demo-home node demo/server.ts atlas
  # Paste the link it prints, also in /tmp/demo-home/atlas/pair-link
  ```

  `DemoServerTest` does the same without a window, and is skipped unless it's given a running one (how: at its top).
- **The pictures:** `:desktop:test` leaves its screens in `android/desktop/build/renders/*.png`. Tests can't see what's wrong with a screen: look at them after a change.
- **The size on screen:** the window works out its own scale (`Scale.kt`; the rule's in docs/DECISIONS.md, "The desktop app's size on a big screen"). `Ctrl` `+`, `Ctrl` `-` and `Ctrl` `0` zoom in, zoom out and go back to automatic, kept in `prefs/window.json` as `zoomPercent`. To see what the rule picks, delete that file or use a fresh `HYPERNOVA_CLIENT_HOME`. `GDK_SCALE` or `J2D_UISCALE` still win over the rule, but not over a saved zoom.
- **Trying a real window with no display:** in a throwaway `ubuntu:24.04` container, install the `.deb` with `xvfb imagemagick xdotool openbox`, run `Xvfb :1 -screen 0 3840x2160x24 &`, `DISPLAY=:1 openbox &` (with no window manager a window has no focus to type in), then `DISPLAY=:1 hypernova-client`, from `/opt/hypernova-client/bin`. `import -window root x.png` takes the picture, and `xdotool` clicks and types for real. `Xvfb -dpi 163` tries the DPI part of the rule, and `xsettingsd` with `Xft/DPI 147456` the desktop part (the value is DPI times 1024). `Xvfb +xinerama` puts its two screens on top of each other, so two monitors side by side need `Xorg` with the dummy driver and a `RightOf` layout.
- **The package:** `:desktop:packageDeb` runs `desktop/packaging/deb-menu-optional.sh` on the finished `.deb`, so that a system with no menus can install it. Install it with `apt-get install ./x.deb`: jpackage already makes `xdg-utils` and the libraries dependencies, by what's installed where it's built. The others, and how CI tries them all: docs/RELEASING.md, "The desktop client's packages".
- **Linux libraries:** Compose's native library (`libskiko`) links against `libGL.so.1`, `libX11.so.6` and `libfontconfig.so.1` and won't load without them, display or no display. CI installs them.
- **What's reused from the phone:** the build copies `app/src/main/res/values/strings*.xml` and `res/font` into the resources (`desktop/build.gradle.kts`); the drawing it shares with the phone is `:sharedui` (docs/PLATFORMS.md, "The shared drawing"). `:desktop:test` also compiles `FakeDaemon` and `XmlStrings` from `shared/src/hubTest`.

## The terminal page (headless Chromium)
`node scripts/term-page-check.mjs` loads `assets/term/index.html` in a headless Chromium at the phone's
size, with a stand-in for the app's bridge, and checks widths (a snapshot from the daemon's own headless
terminal lines up), links (real tap gestures) and search. By hand: it's in no suite, since CI has no
Chromium. It needs `daemon/node_modules`, and takes Playwright's Chromium or `--chrome <path>`.
`--measure --webgl <addon-webgl.js> [--gl gpu|swiftshader]` compares the page's drawing with WebGL's.

## The Linux server's tests

- Unit: `cd daemon && npm test` includes `test/platform/platform.test.ts` (where things live, what exists
  on each system), `test/cli/` (the command's pieces and commands against a stand-in daemon and
  system), `test/cli-link.test.ts` (the installed command run as a process, in a throwaway home).
- End to end, in Docker: `scripts/test-linux-docker.sh` builds the image, starts the daemon, and
  checks `status`, `doctor`, `pair`, the API's health, pairing a stand-in phone, the Mac-only
  features answering 501, the LAN listener asking for device certificates, a shared terminal
  started by the `claude` function in bash (running a harmless stand-in, never the real Claude
  Code), `logs` and `uninstall`. `--no-claude` builds without Claude Code; nothing signs in.
- The service, in Docker: `scripts/test-linux-systemd.sh` boots Ubuntu 24.04 with systemd (a
  privileged container, publishing nothing), installs from a tarball as a user with sudo and no
  login session, and checks lingering, the unit, `status` and `doctor`, systemd starting the daemon
  again after `kill -9`, a session the daemon started (a stand-in Claude Code) kept through a service
  restart and an update and found again, the daemon back after a
  reboot with nobody logged in, and `uninstall`.

## Fake provider (other providers' limits, without spending anything)
`daemon/test/fake-provider/` (tests only, never bundled) is a tiny Anthropic-compatible server on
loopback that streams canned replies (its `CANNED` sentence says it is a stand-in) and, told to,
answers with another provider's errors, so switching providers, their limits and auto-continue can
be tried end to end. It forwards nothing anywhere and logs no header values or bodies.
- `node test/fake-provider/cli.ts start --port 48279` runs it; `/or/…` is the same server dressed as
  OpenRouter, with a `/or/v1/key` balance the tests set. Its control token is in
  `$HYPERNOVA_SUPPORT/fake-provider/token` (0600).
- On a **test** daemon (`HYPERNOVA_SUPPORT`, its own ports, and `CLAUDE_CONFIG_DIR` pointing at a
  scratch folder, so its sessions' transcripts never reach the owner's daemon and no Claude login is
  involved): `node test/fake-provider/cli.ts setup --daemon 127.0.0.1:<its local port>` adds "Fake
  OpenRouter" (key `fake-or-key`, every model `fake-model`). It refuses port 47322.
- `cli.ts fault <kind> [--sid …] [--times n] [--for 10m] [--retry-after s] [--window min|day]`:
  `credits` (402), `budget` (403, the key's cap), `in_flight` (402, a minute), `rate` (429 with its
  reset; `--window day` names the daily free-model limit), `rate_short`, `rate_bare`, `key` (401),
  `forbidden` (403), `overloaded` (529), `slow`, `cut`, `error_event`, `limit_sub` (the
  subscription's own 429). `clear`, `log`, `balance <usd|none|401>`.
- Claude Code (2.1.326) keeps only an error's message in its transcript ("API Error: 403 Key limit
  exceeded"), not the body's metadata or headers, so the daemon reads limits from those words; the
  recordings (2.1.326, against this stand-in in a throwaway home) are in `daemon/test/fixtures/provider-errors/`.
- Its own tests are in `daemon/test/fake-provider-tests/`; the Codex stand-in's in `fake-codex-tests/`, the
  two Claude Code stand-ins' (`fixtures/fake-claude.sh`, `fixtures/fake-claude-usage.mjs`) in `fake-claude-tests/`.
- **Auto mode's check.** In auto mode Claude Code 2.1.322 asks the API to judge each tool call and reads
  the verdict from the reply's `message_delta` (`safeguard_results`); with none it refuses the call
  ("Classifier unavailable"). A scripted reply's `verdict` (`not_flagged` lets the calls run, `flagged`
  refuses them) and `verdictWaitMs` (a slow check) play that part (`stale-ask-e2e.test.ts`).

## Codex (a second agent, without touching the owner's)
The daemon is a client of Codex's own shared app-server (`codex app-server daemon version` names its
socket), which the owner's Codex uses too, so a test daemon's Codex sessions are real Codex threads
on his account: title them "[Hypernova test]", and archive them afterwards (`thread/archive`, or
`codex archive <id>`).
- `daemon/test/fake-codex/server.ts` is a stand-in app-server for tests (it plays a turn out by
  itself and can push approvals); `HYPERNOVA_CODEX` points the daemon at a codex binary (the fake's
  script answers `--version`) and `HYPERNOVA_CODEX_SOCKET` at a socket, skipping the real daemon.
- A test daemon with Codex on: `{"codex": true}` in its `settings.json`, or
  `POST /local/settings {"codex": true}`. Its `<support>/bin/hn run-codex` is the shell's `codex`.
- A Mac with Codex and no Claude Code: run the daemon with a scratch `HOME` and `PATH=/usr/bin:/bin`
  (and no `CLAUDE_BIN`), so neither its usual places nor the login shell find `claude`
  (`daemon/test/routes-link/codex-only.test.ts` does this). `snapshot.claude.available` is then false.
- Codex's share of Activity is counted as turns end and kept in `<support>/activity.json`; a test daemon's
  `projectsRoot` in the scratchpad keeps its test folder out of the owner's projects.
- A terminal opened from the phone accepts Codex's "Trust this folder?", which Codex saves in
  `~/.codex/config.toml` (`[projects."<folder>"]`): remove scratch folders' entries afterwards.
- `codex app-server generate-ts --out <dir>` writes the installed version's protocol types: check a
  new Codex against them (docs/specs/codex-app-server.md).

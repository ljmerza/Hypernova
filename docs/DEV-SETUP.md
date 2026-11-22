<!-- Modified by Leonardo Merza, 2026. See NOTICE. -->
# Dev setup notes (this Mac)

On some networks, `dl.google.com` delivers small files but stalls on big ones. Google's Maven
repository and the Android SDK repository are both hosted there, so the machine these notes
describe uses mirrors.

**None of this is committed configuration that changes anything for other people. The project uses
a mirror only on a machine that opts in.**

## Gradle (Google Maven)

- `~/.gradle/gradle.properties` sets
  `hypernova.googleMirror=https://maven.aliyun.com/repository/google`.
- If the property is set, `android/settings.gradle.kts` takes `com.android.*`, `com.google.*` and
  `androidx.*` from the mirror *in place of* `google()`. Those three groups are the only ones it
  covers; any other dependency is fetched from Maven Central.
- Without the property, the usual `google()` repository is used.

## Android SDK

- `cmdline-tools` is not installed. SDK packages come from Tencent's mirror of Google's repository
  (`https://mirrors.cloud.tencent.com/AndroidSDK/`). The SHA-1 of each one is checked against
  Google's `repository2-3.xml`, fetched from the same mirror. This only catches damage in transit:
  the checksum and the zip come from one server. A Gradle checksum against Google's real index
  could be added one day.
- `platforms/android-37.0` was put in by hand, with a `package.xml` written for it, because AGP
  ignores a platform that has none. Compose 1.12 and Haze 2 both need compileSdk 37.
- Emulator: the system image is `system-images/android-36/google_apis/arm64-v8a` (r07). The AVD is
  called `hypernova`: it matches a Nothing Phone 3 in size (1260×2800 at 480dpi), and has gesture
  navigation and the punch-hole cutout overlay switched on.
  - To run it headless on the Mac's GPU: `emulator -avd hypernova -no-window -no-audio -gpu host`.
  - Avoid `-gpu swiftshader_indirect`. Drawing in software takes about 800 ms per frame, so any
    motion is meaningless.

## Toolchain

- JDK: the JBR 21 that comes with Android Studio
  (`/Applications/Android Studio.app/Contents/jbr/Contents/Home`).
- Kotlin 2.4.21. AGP 9's built-in Kotlin takes the version from the `plugins {}` block at the root,
  and Haze 2 needs it.
- For `:shared`, JetBrains' Compose runtime 1.12.1. It is the same one Haze already pulls in, which
  on Android is `androidx.compose.runtime` 1.12.1. It moves together with the app's Compose
  version; otherwise the app's classpath changes.

## Screen tests (Robolectric and Roborazzi)

The tests in `android/app/src/test/java/com/prudnikweb/hypernova/ui/screens/` draw Home, the chat,
the session sheet, the New session sheet, parts of Settings, and Statistics on the JVM, using
Robolectric with Compose's test rule. They run against a fake hub (`FakeHub`, `Samples`), with no
phone and no network. Each test clicks, checks what the fake hub was asked to do, and takes a
picture of the screen with Roborazzi. The pictures live in `android/app/src/test/snapshots/`, all
at one phone size, which is set by `robolectric.properties` next to the tests.

- `./gradlew :app:testDebugUnitTest` runs these along with the other tests, without comparing
  pictures.
- `./gradlew :app:verifyRoborazziDebug` does compare them. A changed picture fails its test, and
  `app/build/outputs/roborazzi/<name>_compare.png` shows the old picture, the difference and the
  new one side by side.
- When a screen's look changes on purpose, `./gradlew :app:recordRoborazziDebug` writes the
  pictures again: all of them, or a single class with `--tests '*.ui.screens.HomeScreenTest'`.
  Look at the new pictures before committing.
- The first run fetches Robolectric's Android jar (SDK 35) from Maven Central.

## The shared module

`android/shared` (`docs/PLATFORMS.md`, "The shared module") is built for Android and for the
desktop JVM.

- `./gradlew :shared:desktopTest` and `:shared:testAndroidHostTest` run its tests, one for each
  target. The plain data tests that moved here no longer run under `:app:testDebugUnitTest`, so run
  all three. CI does (`.github/workflows/android.yml`).
- `shared/src/hubTest/` is compiled into both modules: it is the real hub against `FakeDaemon`. In
  `:shared` it runs on `TestDevice`, with the seams kept in memory (in `commonTest/.../live/`); in
  `:app` it runs on Robolectric. Each side has its own `HubRig` and `RigRunner`, with the same
  calls. A test whose body needs Android stays in `app/src/test`.
- These tests check the words the app shows. `XmlStrings` reads `app/src/main/res/values` the way
  aapt compiles it, and `StringsTableTest` compares the result with Android's own Resources, key by
  key.
- Running `:shared:compileKotlinDesktop` on its own is the quick way to check that nothing
  Android-only has crept in.

## The desktop app

`android/desktop` (`docs/PLATFORMS.md`, "The desktop app"). Run these from `android/`:

```bash
./gradlew :desktop:run       # opens the window; needs a display, and without one says so and stops
./gradlew :desktop:test      # needs no display: uses Compose's own test scene
```

`:desktop:test` runs three test classes at once, each in its own process. Gradle hands classes to
those processes one after another, so `slowestTestClasses` in `desktop/build.gradle.kts` decides
which ones start first. When a class becomes one of the slowest, add it to that list. A class that
is missing from the list still runs.

- **Where it keeps things:** `~/.local/share/hypernova-client` on Linux (`$XDG_DATA_HOME` when that
  is set), `~/Library/Application Support/Hypernova Client` on a Mac, and
  `%LOCALAPPDATA%\Hypernova Client` on Windows. `HYPERNOVA_CLIENT_HOME` overrides it. Use it for a
  test copy, because a folder holds only one pairing and one key. `HYPERNOVA_CLIENT_DEBUG=1` sends
  the log to standard error (warnings always go there anyway).
- **Its key and tokens:** these are kept in the system keychain, in items that belong to that
  folder (`docs/DECISIONS.md`, "The desktop client's key in the keychain" and
  "The desktop client's tokens in the keychain"). A test copy therefore leaves items in your
  keychain.
  `HYPERNOVA_CLIENT_KEYCHAIN=off` keeps them in the folder's files instead, and `:desktop:test`
  always runs that way. If the keychain is switched back on later, they move into it. If it is
  switched off after they have moved, a server waits for its token, which isn't asked for.
- **To try it with nothing real behind it:** pair it with the demo server (`demo/README.md`) on
  loopback. The demo server tells a client to dial the address in `HYPERNOVA_DEMO_ADDRESS`; by
  default that is the emulator's name for this machine.

  ```bash
  HYPERNOVA_DEMO_ADDRESS=127.0.0.1 HYPERNOVA_DEMO_PORT=47391 HYPERNOVA_DEMO_HOME=/tmp/demo-home node demo/server.ts atlas
  # Paste the link it prints. The link is also written to /tmp/demo-home/atlas/pair-link.
  ```

  `DemoServerTest` does the same with no window. It is skipped unless it is pointed at a running
  demo server; the top of the test says how.
- **The pictures:** `:desktop:test` leaves its screens as `android/desktop/build/renders/*.png`. A
  test can't tell when a screen looks wrong, so look at them after a change.
- **The size on screen:** the window works out its own scale (`Scale.kt`; the rule is in
  `docs/DECISIONS.md`, "The desktop app's size on a big screen"). `Ctrl` `+`, `Ctrl` `-` and
  `Ctrl` `0` zoom in, zoom out and go back to automatic. The zoom is kept in `prefs/window.json` as
  `zoomPercent`. To see what the rule chooses, delete that file or use a fresh
  `HYPERNOVA_CLIENT_HOME`. `GDK_SCALE` or `J2D_UISCALE` still beat the rule, but not a saved
  zoom.
- **Trying a real window with no display:** in a throwaway `ubuntu:24.04` container, install the
  `.deb` together with `xvfb imagemagick xdotool openbox`. Run `Xvfb :1 -screen 0 3840x2160x24 &`,
  then `DISPLAY=:1 openbox &` (without a window manager no window has focus, so nothing can be
  typed), then `DISPLAY=:1 hypernova-client` from `/opt/hypernova-client/bin`.
  `import -window root x.png` takes a picture, and `xdotool` really clicks and types.
  `Xvfb -dpi 163` exercises the DPI part of the rule, and `xsettingsd` with `Xft/DPI 147456` the
  desktop part (the number is the DPI times 1024). `Xvfb +xinerama` stacks its two screens on top
  of each other, so two monitors side by side need `Xorg` with the dummy driver and a `RightOf`
  layout.
- **The package:** `:desktop:packageDeb` runs `desktop/packaging/deb-menu-optional.sh` on the
  finished `.deb`, so that a system without menus can still install it. Install it with
  `apt-get install ./x.deb`: jpackage already lists `xdg-utils` and the libraries as dependencies,
  according to what is installed on the machine that builds it. For the other packages, and how CI
  tries each one, see `docs/RELEASING.md`, "The desktop client's packages".
- **Linux libraries:** Compose's native library (`libskiko`) is linked against `libGL.so.1`,
  `libX11.so.6` and `libfontconfig.so.1`, and won't load without them, with or without a display.
  CI installs them.
- **What's reused from the phone:** the build copies `app/src/main/res/values/strings*.xml` and
  `res/font` into its resources (`desktop/build.gradle.kts`). The drawing shared with the phone is
  `:sharedui` (`docs/PLATFORMS.md`, "The shared drawing"). `:desktop:test` also compiles
  `FakeDaemon` and `XmlStrings` from `shared/src/hubTest`.

## The terminal page (headless Chromium)

`node scripts/term-page-check.mjs` opens `assets/term/index.html` in headless Chromium at the
phone's size, with a stand-in for the app's bridge. It checks widths (a snapshot from the daemon's
own headless terminal must line up), links (with real tap gestures) and search. It is run by hand
and belongs to no suite, because CI has no Chromium. It needs `daemon/node_modules`, and uses
Playwright's Chromium or the one given with `--chrome <path>`. With
`--measure --webgl <addon-webgl.js> [--gl gpu|swiftshader]` it compares the page's own drawing with
WebGL's.

## The Linux server's tests

- **Unit:** `cd daemon && npm test` includes `test/platform/platform.test.ts` (where things live
  and what exists on each system), `test/cli/` (the command's parts and commands, against a
  stand-in daemon and system) and `test/cli-link.test.ts` (the installed command run as a real
  process in a throwaway home).
- **End to end, in Docker:** `scripts/test-linux-docker.sh` builds the image, starts the daemon and
  checks, in this order: `status`, `doctor`, `pair`, the API's health, pairing a stand-in phone, the
  Mac-only features answering 501, the LAN listener asking for device certificates, a shared
  terminal started by the `claude` function in bash (running a harmless stand-in, never the real
  Claude Code), `logs` and `uninstall`. With `--no-claude` it builds without Claude Code. Nothing
  ever signs in.
- **The service, in Docker:** `scripts/test-linux-systemd.sh` boots Ubuntu 24.04 with systemd in a
  privileged container that publishes no ports. It installs from a tarball as a user who has sudo
  and no login session. It then checks lingering, the unit, `status` and `doctor`; that systemd
  starts the daemon again after `kill -9`; that a session the daemon started (with a stand-in
  Claude Code) survives a service restart and an update and is found again; that the daemon is back
  after a reboot with nobody logged in; and `uninstall`.

## Fake provider (other providers' limits, without spending anything)

`daemon/test/fake-provider/` is for tests only and is never shipped. It is a small server on
loopback that speaks Anthropic's API and streams canned replies (its `CANNED` sentence says it is a
stand-in). When asked, it replies with the errors another provider would return, which makes it
possible to try switching providers, their limits and auto-continue from end to end. Nothing it
receives is passed on anywhere, and neither header values nor bodies go into its log.

- `node test/fake-provider/cli.ts start --port 48279` starts it. The same server plays the part of
  OpenRouter under `/or/…`, where the tests choose the balance behind `/or/v1/key`. The control
  token lives in `$HYPERNOVA_SUPPORT/fake-provider/token` (0600).
- Only a **test** daemon should use it. Such a daemon has `HYPERNOVA_SUPPORT`, ports of its own,
  and a `CLAUDE_CONFIG_DIR` that points at a scratch folder; that way no Claude sign-in comes into
  it, and the transcripts of its sessions stay away from the owner's daemon. On that daemon,
  running `node test/fake-provider/cli.ts setup --daemon 127.0.0.1:<its local port>` creates a
  provider called "Fake OpenRouter", whose key is `fake-or-key` and whose models are all
  `fake-model`. It refuses port 47322.
- `cli.ts fault <kind> [--sid …] [--times n] [--for 10m] [--retry-after s] [--window min|day]`
  takes these kinds: `credits` (402), `budget` (403, the key's spending cap), `in_flight` (402, for
  a minute), `rate` (429 with its reset time; `--window day` names the daily limit on free models),
  `rate_short`, `rate_bare`, `key` (401), `forbidden` (403), `overloaded` (529), `slow`, `cut`,
  `error_event` and `limit_sub` (the subscription's own 429). There are also `clear`, `log` and
  `balance <usd|none|401>`.
- The daemon reads limits from the words of an error's message, because that message
  ("API Error: 403 Key limit exceeded") is all Claude Code (2.1.326) keeps of the error in its
  transcript; neither the body's metadata nor the headers are kept. Recordings made with 2.1.326
  against this stand-in, in a throwaway home, are in `daemon/test/fixtures/provider-errors/`.
- Its own tests are in `daemon/test/fake-provider-tests/`. The Codex stand-in's tests are in
  `fake-codex-tests/`, and the tests of the two Claude Code stand-ins (`fixtures/fake-claude.sh`
  and `fixtures/fake-claude-usage.mjs`) are in `fake-claude-tests/`.
- **Auto mode's check.** In auto mode, Claude Code 2.1.322 asks the API to judge every tool call,
  and takes the verdict from the reply's `message_delta` (`safeguard_results`). Without a verdict
  it refuses the call ("Classifier unavailable"). In a scripted reply, `verdict` (`not_flagged` lets
  calls run, `flagged` refuses them) and `verdictWaitMs` (a slow check) stand in for it
  (`stale-ask-e2e.test.ts`).

## Codex (a second agent, without touching the owner's)

Codex's own shared app-server has the daemon as one of its clients, and the server's socket is
named by `codex app-server daemon version`. The owner's own Codex uses the same server, so the
Codex sessions a test daemon makes are real Codex threads on the owner's account. Give each one
the title "[Hypernova test]", and once the test is done, archive it (`thread/archive`, or
`codex archive <id>`).

- `daemon/test/fake-codex/server.ts` is a stand-in app-server for tests. It can send approvals,
  and it plays a turn through by itself. Setting `HYPERNOVA_CODEX` (a codex binary; the fake's
  script answers `--version`) and `HYPERNOVA_CODEX_SOCKET` (a socket) sends the daemon to those
  instead, so the real Codex daemon is bypassed.
- A test daemon gets Codex switched on by `{"codex": true}` in its `settings.json`, or by
  `POST /local/settings {"codex": true}`. When the shell runs `codex`, what actually runs is that
  daemon's `<support>/bin/hn run-codex`.
- For a Mac with Codex but no Claude Code: run the daemon with a scratch `HOME`, with
  `PATH=/usr/bin:/bin` and without `CLAUDE_BIN`, so that `claude` is found neither in its usual
  places nor by the login shell (`daemon/test/routes-link/codex-only.test.ts` does exactly this).
  `snapshot.claude.available` is then false.
- Codex's part of Activity is counted as each turn ends, and kept in `<support>/activity.json`.
  If a test daemon's `projectsRoot` is in the scratch area, its test folder stays out of the
  owner's projects.
- A terminal opened from the phone accepts Codex's question "Trust this folder?", and Codex records
  that in `~/.codex/config.toml` (`[projects."<folder>"]`). Remove the scratch folders' entries
  afterwards.
- `codex app-server generate-ts --out <dir>` writes the protocol types of the installed version.
  Check a new Codex against them (`docs/specs/codex-app-server.md`).

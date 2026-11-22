<!-- Modified by Leonardo Merza, 2026. See NOTICE. -->
# Contributing

Thank you for taking an interest in Hypernova. The project is alpha, and it changes quickly.

Planning more than a small fix? Then start with an issue that describes the change you have in
mind. Security problems never go into public issues: see [SECURITY.md](SECURITY.md) for how to
report them.

The licences are listed in the [README.md](README.md). A contribution goes under the licence of the
folder it changes, and by contributing you agree to that.

## Layout

| Folder | What | Tools |
|---|---|---|
| `daemon/` | The server part: sessions, hooks, shared terminals and the API the phone talks to. TypeScript run directly with no build step, on Node 22.23.4 or 24.22.1 or newer. | Node 24.22.1 or newer, npm |
| `android/` | The Android app, in Kotlin with Jetpack Compose. | JDK 21 (the one inside Android Studio is fine), the Gradle wrapper |
| `scripts/` | The Linux installer, the server package (`pack-linux.sh`), the entrypoint of the Docker image, and end-to-end checks. | bash |
| `docs/` | [docs/PROTOCOL.md](docs/PROTOCOL.md): the contract between the layers. [docs/DECISIONS.md](docs/DECISIONS.md): what has been agreed. [docs/LATER.md](docs/LATER.md): what has been parked. [docs/specs](docs/specs): designs. [docs/INSTALL.md](docs/INSTALL.md): the install guide. [docs/RELEASING.md](docs/RELEASING.md): how a release is made. | |
| `third_party/` | Fonts, xterm.js and Mermaid. | |

Read [docs/PROTOCOL.md](docs/PROTOCOL.md) before you change anything that passes between the
layers. Read [docs/DECISIONS.md](docs/DECISIONS.md) before you change behaviour: either keep to what
it records, or raise the point in the issue.

A protocol change changes three things together: the daemon, every client that uses the changed
part, and the protocol document.

## Checks, layer by layer

Run the checks for the folders you changed. The workflows in `.github/workflows/` run the same
commands on GitHub Actions, so aim for a passing run on your own machine first.

```bash
# The daemon (needs Node 24.22.1 or newer)
cd daemon && npm ci && npx tsc -p . && npm test

# The Android app (needs JDK 21 and the Android SDK with platform 37)
cd android && ./gradlew :app:assembleDebug :app:testDebugUnitTest

# The Linux server package (built into dist/linux/)
scripts/pack-linux.sh
```

A test must not rely on your own machine. That means no real Claude sign-in, no files in the home
folder or in the live support folder, and no fixed ports that belong to a running install. Use a
temporary folder with `HYPERNOVA_SUPPORT`, and port `0` when a test needs a port. A test that really
needs one operating system is skipped on the others, with the reason given. The route tests in
`daemon/test/mac-only-routes.test.ts` are skipped on a Mac in this way.

## Running a second daemon next to a live one

If you use Hypernova yourself while you work on it, never aim a test at your own install. Run a
second daemon with its own folder, its own log and its own ports, like this:

```bash
cd daemon
HYPERNOVA_SUPPORT=/tmp/hn-test/support HYPERNOVA_LOGS=/tmp/hn-test/logs \
HYPERNOVA_API_PORT=48321 HYPERNOVA_LOCAL_PORT=48322 HYPERNOVA_LAN_PORT=48323 \
CLAUDE_CONFIG_DIR=/tmp/hn-test/claude \
node src/main.ts
```

- With `HYPERNOVA_SUPPORT` set, the daemon also leaves your `~/.zshrc` alone: it doesn't put the
  `claude` shell function in. `HYPERNOVA_LOGS` keeps its lines out of your real `daemon.log`.
- Your own daemon still sees every interactive `claude` on the computer. So start test sessions
  with `--settings '{"disableAllHooks":true}'`, and then no approval reaches your phone. Title their
  prompts "[Hypernova test]", and delete their transcripts when you are done.
- Setting `CLAUDE_CONFIG_DIR` to a scratch folder keeps the test daemon's sessions and its Claude
  sign-in apart from yours.
- The `hypernova` command reads the same variables. Even so, never run `hypernova setup` or
  `hypernova uninstall` for a test copy. The systemd user service always has the same name
  (`hypernova.service`), so either command would replace or remove your real one.
- The fake provider in `daemon/test/fake-provider/` lets you try other providers, limits and
  auto-continue without paying for anything. It is described in
  [docs/DEV-SETUP.md](docs/DEV-SETUP.md).
- With adb, always say which device you mean (`adb -s <serial> ...`), so that no command reaches a
  phone you didn't intend.

## Style

- **Comments explain why.** Write them in plain English: the reason, the trap, or the simpler way
  that was tried and failed. They don't retell what the next line does.
- **Words a person sees are resources.** They live in Android's `res/values/strings_*.xml`, never in
  string literals in Kotlin. Each one should be brief, simple and gentle, telling the person what
  went on and what their next step is; a bare error code is never enough.
- **Keep to the look.** It is described in [docs/DESIGN.md](docs/DESIGN.md).
- **TypeScript is strict and erasable.** Since nothing builds the daemon before it runs, the code
  sticks to syntax that can simply be erased: enums and namespaces are out. Every import path
  finishes with `.ts`.
- **New logic goes into a new file.** Give it its own test, rather than adding it to a file that is
  already long. Secrets, tokens and what a person says aloud are never written to a log.
- **Changes are small and focused.** If yours brings in a new setting, route or screen, the
  protocol document and the tests get updated in that same change.
- **Ideas for later go into [docs/LATER.md](docs/LATER.md).** They don't go into the code as a
  half-finished feature.

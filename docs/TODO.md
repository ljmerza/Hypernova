# To do

Open decisions, follow-ups and known findings. Newest first within each part. Remove a line when it's done.

## Decisions waiting on the owner

- **Mac desktop client pairing** (the `client-packages / macos` jobs, "Install, open and pair the .dmg"). It still fails as of v1.0.2. The debug log shows:
  - the TLS handshake and `GET /api/health` succeed;
  - then nothing happens for about 35 s;
  - `POST /api/link-phone` is cancelled after the probe gave up.

  The guess, not proven, is that key creation or the keychain write blocks on a runner whose keychain is locked. Proposed next round:
  - log each pairing step (key, keychain, request) so the gap is named;
  - decide whether the CI probe should use the file key store;
  - have `Enrolment` keep the last race failure as the `NoRoute` cause (a data-pairing CHANGE).
- **Re-run the Apple-silicon Mac jobs.** v1.0.2's `macos-unit`, `server-packages / macos (arm64)` and `get-client-script (macos-latest)` never got a runner and were cancelled. So the Mac test results and the arm64 Mac server package are still missing.
- **Test-suite guard.** One stuck test file once blocked a release run for a day. The proposal:
  - `node --test --test-timeout=300000 --test-force-exit`, plus a check after the suite for terminal holders left running;
  - the per-test limit alone wouldn't have caught that hang, and force-exit alone would hide leaks.
- **Accept-edits asks before `mv`** (Claude Code 2.1.340). Sessions started in accept-edits mode now raise an approval for moves. The options:
  - leave it, and add a `mv` turn to an e2e test (recommended);
  - say so in the mode picker;
  - offer `Bash(mv *)` as the "Always" rule.
- **Code Mode in new background jobs** is a Claude Code limit ("doesn't work in new background jobs"), and it stays as of 2.1.345. The options:
  - start a shared terminal instead when Code Mode is on;
  - hide the notice.
- **The trust card:** whether repo subfolders can be trusted from the phone, and whether shared terminals and Codex get the card too.
- **The word list:** read the visible words rewritten in the licence clean-up (CLI help, platform messages, checklist, package description) before the next public release.
- **Think-twice stories:** check that each story's source link is live and says what the story says.
- **Could build** (Claude Code 2.1.345):
  - tool, permission and Stop hooks now carry `model` and `context_window`, so the phone could show each session's model and context size;
  - failed or stopped workflows can be resumed, so the workflows board could offer Resume.

## Follow-ups

- **README pictures:**
  - `shot-statistics.jpg` wasn't retaken, because two of the demo servers have no usage data and the page shows an update warning; the demo needs `activity-*.json` for them.
  - The new `shot-home.jpg` shows the "Hidden gestures" tips card, which has no dismiss control; the screenshot walk should open and close it first.
- **Isolated sessions:**
  - not yet tried on a real phone against a real server;
  - the first real run of `hypernova isolated token --setup` will prove the token screen's reader;
  - an image built before the local-network switch keeps the server closed until it's built again, which a server with automatic updates now does by itself when an app opens them;
  - a rebuilt image leaves the old one on disk; nothing removes it yet;
  - a local network on 172.16/12 isn't opened, because that range is closed with Docker's.
- **Desktop:** the Isolated sessions page stays selected if Settings is closed some way other than its Go back.
- **Activity totals:** a call skipped by a question stays counted if the daemon restarts between the call and its result.
- **Agents board:** it counts a helper's tool calls when Claude Code gives no count. Whether a helper's reply can be paused by a question, and so hold skipped calls, isn't measured.
- **"Auto mode can't check actions in this session"** (seen on Claude Code 2.1.346): a terminal session in auto mode on a provider can stop on this page, and the phones aren't told. See `.claude/skills/claude-code-release/checked.md`.
- **Mac server:**
  - list `isolated` in `missingFeatures`, so clients hide Isolated sessions on a Mac instead of getting the 501 (a daemon-platform CHANGE);
  - `get.sh`'s `head -c 0` check prints "illegal byte count" on a Mac, so that check doesn't really test zero length there.
- **Old API calls left in test scripts:** `scripts/test-linux-systemd.sh` still starts a session with `POST /v1/sessions`, and `scripts/test-linux-docker.sh` and `test-box*.sh` still use `/v1/pair` and `/v1/snapshot`. The legacy door refuses all of these now. Move them to `/api/…` with the `Protocol: 2` header, as `test-server-deb.sh` and `test-macos-smoke.sh` were.
- **Desktop test kits** for files, providers, voice, share, web, activity and changes still draw with `FontFamily.Monospace`. Move them to `TestFonts` (bundled fonts) before they measure anything, or they'll differ on CI the way the console kit's did.
- **`BottomNav`** isn't used by either app. Remove it or use it.

## Findings (not yet explained)

- **Home's server chip cuts a 4-letter server name short** at a 378 dp width when another server has a badge (the test `theTopBarIsOneLineAtTheOwnersWidthWithABadge` keeps a two-letter name to pass). People with longer server names will hit this.

- **`rename-queue-e2e`**, "a rename while Claude Code asks to run a command (a shared terminal)": under heavy load, `/rename` was typed twice once. It passes alone. A double rename would be a product bug, so it needs a look.
- **`attachAgentsTerm`** (`daemon/src/terms/sessions/sessions.ts`): after 4 s on a holder that's slow to start, it returns null without ending that holder. Under load, that could leave an extra holder. Read in the code, not tested.
- **Failed once under heavy load, then passed alone. Not on the known-flake list:**
  - `claude-agents.test.ts` (createAgentsSession on a dialog);
  - `status-details-e2e` (turn clock);
  - `agent-update` ("the notice says an update is running while it runs");
  - `changes/change5` ("the time limit and the output limit stop a run through a place").

  (`SendLaterTest` turned out to be a real race and was fixed in v1.0.1.)

## Planned

- **The Nebrio rename:** a new app id, `nebrio`/`nb` commands, internal names (service, folders, keychain), and two releases. It moves to a new repo with fresh history.
- **A fresh licence audit** of the final tree just before that repo is created, with images and other binary files measured too.
- **An iPhone version, maybe later.** Apple's push service would be the one cloud exception.

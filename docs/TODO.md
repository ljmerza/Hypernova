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
  - `watch` says "its turn is done" while a command the agent started in the background still runs and will wake it: it should say it waits for that;
  - Claude Code's own notice in its terminal ("Autocompact now defaults to 400k tokens") comes up in a session and waits for a person: settle it before the start, as the other first questions are;
  - `/tmp` in the container is noexec, which breaks programs that unpack a library there (Java, and two of our own keychain tests): say so in the guide, or point `TMPDIR` at a folder that allows it;
  - not yet tried on a real phone against a real server;
  - the first real run of `hypernova isolated token --setup` will prove the token screen's reader;
  - an image built before the local-network switch keeps the server closed until it's built again, which a server with automatic updates now does by itself when an app opens them;
  - a rebuilt image leaves the old one on disk; nothing removes it yet;
  - a local network on 172.16/12 isn't opened, because that range is closed with Docker's.
- **Desktop:** the Isolated sessions page stays selected if Settings is closed some way other than its Go back.
- **Activity totals:** a call skipped by a question stays counted if the daemon restarts between the call and its result.
- **Agents board:** it counts a helper's tool calls when Claude Code gives no count. Whether a helper's reply can be paused by a question, and so hold skipped calls, isn't measured.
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

- **The Mac desktop client hasn't been released since 1.5.0's run.** v1.5.1 and v1.6.0's `client-packages / macos` jobs (Intel and Apple silicon) fail their pairing smoke test with "Couldn't pair with atlas: Your server isn't answering", and failed again when re-run (2026-12-17). The Apple-silicon Mac server package was cancelled with them. Not looked into yet.
- **Two server tests fail only on a Mac** (v1.6.0's `macos-unit`, 2026-12-17): "change 10: .lesshst and lesshst are listed as private and never opened, as .bash_history" and "a client that stops reading is dropped and the others go on" (timed out after 4 minutes). The server didn't change in that release, and the job was cancelled in the two before, so they may be old.

- **A desktop test sometimes fails on a thread** (2026-12-17): `AgentPageTest.anotherSessionPutsItAway` and `AgentFoldRowsTest.anAgentsRowOpensItsSessionWithThatAgentsPage` each failed once in a full `:desktop:test` run with a Compose harness thread error while the agent page fetched every 1.5 s; both pass alone and in their classes. Not explained.

- **`SettingsTabTest.oneServerIsARowThenThePhonesPartsInOrder` fails when run alone** (2026-12-17): its picture catches "Reading Claude Code's status…" instead of the settled info card. It passes in the whole phone suite. Order-dependent; not explained.

## Planned

- **The Nebrio rename:** a new app id, `nebrio`/`nb` commands, internal names (service, folders, keychain), and two releases. It moves to a new repo with fresh history.
- **A fresh licence audit** of the final tree just before that repo is created, with images and other binary files measured too.
- **An iPhone version, maybe later.** Apple's push service would be the one cloud exception.

## Ideas for isolated sessions

The first two are the owner's (2026-12-16 and 2026-12-17); the rest are suggestions, most useful first. None is started.

- **Open only the ports its MCP servers need.** A session gets the owner's MCP servers, but one that talks to a program on this computer or the local network (chrome-devtools and its browser on port 9222, say) can't reach it: the firewall refuses it, and `127.0.0.1` in the container is the container itself.
  - The server reads each MCP server's entry (its URL, or an address or port among its arguments and variables) and lists what it found: name, address, port. A port it can't find can be typed in.
  - A setting per MCP server, "Open its port in isolated sessions", off at first, turned on from a paired app with a confirm. New session and `hypernova isolated run` say which ports will be open.
  - Each opens that one address and port and nothing else. One on this computer's loopback is passed in by a small forwarder at the same `127.0.0.1:<port>`, as the hooks are, so the MCP server's settings needn't change.
  - Never Hypernova's own ports, Docker's, or file sharing. A changed entry asks again.
  - The confirm says what the port means. A browser's debugging port is full control of every account signed in there, so it offers the next idea instead.
- **Test what it builds, end to end, and show it.** The owner's (2026-12-17): a session that works on a feature runs the app the way a person would, checks it works, and takes pictures for the pull request. It needs the MCP ports above or a browser of its own, and the app's own services running.
  - The hard part: many projects run in containers, and the session is one. Giving it Docker's socket is out, since that is root on this computer.
  - Safer: the server starts them for it. The session asks for a project's compose file or a listed image by name; the server runs them on that session's own network, with no mounts, privileges or ports of its choosing, and stops them with it. Builds on "Test services beside it".
  - Or a container runtime made for nesting, so Docker inside is its own (Sysbox is one; not checked here). Heavier, and one more thing to install.
  - Pictures come back with its end report. How they reach a pull request (committed to the branch, or uploaded) is still open.
- **A browser of its own.** A throwaway browser in the container, with chrome-devtools already pointed at it, for testing web pages without the owner's signed-in one.
- **Finish from the phone.** When it's done: its commits and changes, then "Bring the branch into the project", "Push and open a pull request" or "Throw away".
- **Copy and branch by itself.** Starting one on a project makes the copy from the newest main, on a new branch, instead of by hand (the guide's step 1).
- **A preset for each project:** network, ports, folders, minutes and tools, chosen once.
- **Only named websites.** A third network choice between the internet and nothing: GitHub and the package registries, say, so what it reads can't be sent just anywhere.
- **Stop by itself when it's done,** some minutes after its last word, and "15 more minutes" from a notification before its time is up. Now a finished one stays open until somebody stops it.
- **The project's own tools.** Language versions and packages by project: the image has Python 3.12 without `ensurepip`, whatever the project uses.
- **Test services beside it:** a throwaway database or cache that only it can reach and that goes with it.
- **Look at what it runs:** open a web page it serves from the phone, through the server.
- **What it reached:** a list of the addresses it talked to and the tries that were refused, with the end checks.
- **Several at a time,** with a limit and a queue.
- **One secret, for one session:** a token given by name that goes when it ends, instead of none or a file in the folder.

### From Grok Bot, done locally

Grok Bot (xAI's, part of its subscription) gives a person always-on agents that work on a computer in the cloud. Read from its own documentation on 2026-12-16 (docs.grok.com/grok-bot). The owner's idea is the same on one's own computer. Most useful first; none is started.

- **One that lasts.** A named isolated computer for each project that keeps its files, tools and sign-ins between tasks, sleeps when nothing happens and wakes with the next message. Grok Bot's agents all share one computer and its sign-ins, and its documentation warns about that; here each would have its own.
- **Watch its screen and take over.** See its browser from the phone, do the one step only a person can (a sign-in, a code, a CAPTCHA), then hand it back. Needs "A browser of its own".
- **Start by itself:** at a time, when a pull request opens or its checks fail, or from a web address another program on the home network calls. With a most per day.
- **Secrets it can use and never see.** The server adds a token or password on the way out, to the one site it's for. Goes further than "One secret, for one session".
- **Ask only before what leaves.** Everything inside goes without asking, as now; a push, a pull request or a message to somebody waits for Allow once, Always or No on the phone. Grok Bot has a second model look at risky steps first, which could be a later choice.
- **Start over clean.** Rebuild the computer and keep the project's files, when its tools are in a mess.
- **Its own notes.** What it learned about the project, kept between tasks, to read, correct and delete from the phone.
- **A list of its runs:** when, why it started, how it ended, what it used.
- **Files both ways:** send it some from the phone, and get what it made back.
- **Share a setup as a file:** its tools, instructions and times, without secrets or history. Builds on "A preset for each project".

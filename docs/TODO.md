# To do

Open decisions, follow-ups and known findings. Newest first within each part. Remove a line when it's done.

## Decisions waiting on the owner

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
  - an image built before the local-network switch keeps the server closed until `hypernova isolated image` is run again;
  - a local network on 172.16/12 isn't opened, because that range is closed with Docker's.
- **Desktop:** the Isolated sessions page stays selected if Settings is closed some way other than its Go back.
- **Activity totals:** a call skipped by a question stays counted if the daemon restarts between the call and its result.
- **Agents board:** it counts a helper's tool calls when Claude Code gives no count. Whether a helper's reply can be paused by a question, and so hold skipped calls, isn't measured.

## Findings (not yet explained)

- **Home's server chip cuts a 4-letter server name short** at a 378 dp width when another server has a badge (the test `theTopBarIsOneLineAtTheOwnersWidthWithABadge` keeps a two-letter name to pass). People with longer server names will hit this.

- **`rename-queue-e2e`**, "a rename while Claude Code asks to run a command (a shared terminal)": under heavy load, `/rename` was typed twice once. It passes alone. A double rename would be a product bug, so it needs a look.
- **`attachAgentsTerm`** (`daemon/src/terms/sessions/sessions.ts`): after 4 s on a holder that's slow to start, it returns null without ending that holder. Under load, that could leave an extra holder. Read in the code, not tested.
- **Failed once under heavy load, then passed alone. Not on the known-flake list:**
  - `SendLaterTest.aLiveUpdateAddsARowAndARefusalIsShownInTheSheet` (desktop);
  - `claude-agents.test.ts` (createAgentsSession on a dialog);
  - `status-details-e2e` (turn clock).

## Planned

- **The Nebrio rename:** a new app id, `nebrio`/`nb` commands, internal names (service, folders, keychain), and two releases. It moves to a new repo with fresh history.
- **A fresh licence audit** of the final tree just before that repo is created, with images and other binary files measured too.
- **An iPhone version, maybe later.** Apple's push service would be the one cloud exception.

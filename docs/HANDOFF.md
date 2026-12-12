# Handoff: where Hypernova stands, for the next agent

**Date:** 2026-12-12
**Integration branch:** `agents-home`, the same commit as `main` (a8b93cbb). Nothing is unpublished.
**Latest release:** v1.0.2, published by GitHub from a8b93cbb.

Read `CLAUDE.md` at the repo root first. It holds the module rules, the test commands, the known flakes and the rules that stand. Then `docs/TODO.md`, the list of open work.

## Goal
Hypernova is a control room for Claude Code and Codex: an Android app, a desktop client, and a daemon on your own server. The next stretch of work:
1. get every GitHub check green, the Mac desktop client last;
2. keep up with Claude Code releases;
3. then the planned rename and move to a fresh-history repo (`docs/TODO.md`, "Planned").

## Status
v1.0.2 is out. Green on GitHub:
- `android`, `daemon`, `arch-check` and the third-party licences;
- the APK;
- the server `.deb` (amd64 and arm64);
- the Mac Intel server package;
- the Linux and Windows desktop clients.

Not green:
- the Mac desktop client's install-and-pair test;
- three Apple-silicon Mac jobs that never got a runner.

## Recently done (newest first)
- **v1.0.0–v1.0.2: the first public releases since November,** with three rounds of CI fixes.
  - Bundled fonts in the desktop layout tests. GitHub's runners are Ubuntu 26.04 with DejaVu fonts only.
  - Real bugs found on the way:
    - one-line titles were 1 px short;
    - an old send-later answer could undo a live list;
    - the usage probe's Esc race;
    - a transcript recreated with its old inode was misread;
    - refusing an oversized upload reset the connection before the 413 was read;
    - the Mac installer's `chmod --`.
  - On a Mac, isolated sessions answer `feature_missing` (they need Docker on Linux).
- **Public-repo hygiene:**
  - real machine names, home paths and LAN addresses in tests and fixtures were replaced by made-up ones: the demo's `atlas`, `juniper`, `pico`, `vega`, and `/srv/dev/...`;
  - GitHub's three secret-scanning alerts (sample AWS and Telegram keys in the masking tests) were closed as "used in tests".
- **Licence clean-up:**
  - no file is byte-identical to the original fork's last commit any more, apart from the third-party files under `third_party/` and `assets/legal/`;
  - config files were rewritten with the same effect, proven;
  - the original's screenshots were removed, and the README shots retaken from the demo.
- **Claude Code 2.1.345:**
  - calls skipped because a question paused the reply (`[Tool call skipped: …]`) are left out of the chat;
  - the 2.1.341 lower-case `/mcp` hints are read, with a shape-based safety net that keeps `/mcp` pages off phones.
- **Features:**
  - Isolated sessions have their own settings page, one "Allow local network" switch, and a one-command `hypernova isolated token --setup`;
  - a rename waits behind an open question or approval;
  - headless `claude -p` and Agent SDK runs that Hypernova didn't start are hidden.

## How work is done here
- **One worktree per piece of work**, under `.claude/worktrees/<name>`. Agents commit on their branch; the main session merges into `agents-home`, runs the full suite, and pushes `agents-home:main` only when the owner says so. A push to `main` publishes a release.
- **Tests first,** shown failing before the fix. Gate on exit codes. The full run is `scripts/arch-check.py`, then `tsc` and `npm test` in `daemon/`, then the Gradle command in `CLAUDE.md`, from clean before a release.
- **Sealed files.** Much of the code was written in a sealed clean room, one job per area. A file owned by a job changes only through a written CHANGE run on that job, which is audited and whose output is copied in with only package and import lines differing. A proof that each repo copy equals its job's copy must stay at 0 differences. The jobs, tools and owner tables live outside this repo (ask the owner).
- **Claude Code releases:** the project skill `.claude/skills/claude-code-release/` says how to check a new version. The last checked is 2.1.345 (see its `checked.md`), and 2.1.346 is out.
- **The owner's preferences:**
  - plain words, no hype;
  - present 2–3 options and a recommendation before significant work, and wait for a choice;
  - confirm before anything outward-facing: a push, a release, a GitHub change;
  - small text size in the app;
  - no fingerprints or screen locks;
  - nothing public and no cloud (no relay or push service).

## Next step
Ask the owner which of these to start. They're listed in `docs/TODO.md` under "Decisions waiting on the owner":
- **Re-run the cancelled Apple-silicon Mac jobs** (needs the owner's yes: it's a GitHub action).
- **Round three for the Mac client's pairing:** name the 35 s gap with per-step logging, then fix it.
- **Check Claude Code 2.1.346** with the release skill.

## Open questions
See `docs/TODO.md`. The ones that block work:
- the Mac pairing approach;
- the test-suite guard (`--test-timeout` / `--test-force-exit`);
- accept-edits and `mv`;
- Code Mode in background jobs;
- the trust card's scope.

## Gotchas
- **Never touch the owner's live install:** the running service, its support folder, `~/.claude`. Run `claude` only in throwaway HOMEs. Never read Claude Code's settings or credentials files.
- **No heredocs, `sed -i`, or backticks inside double-quoted shell strings.** A backtick once started a real `claude`.
- **No pattern-based kills:** stop processes by pid.
- **Docker:** touch only objects your work created, labelled. No unfiltered prune.
- **CI runs on Ubuntu 26.04** with only DejaVu fonts. Measure text with the bundled fonts (`TestFonts` on the desktop).
- **Test data:** use made-up names (`atlas`, `juniper`, `pico`, `vega`, `/srv/dev/...`, `192.168.1.20` and `.30`). This repo is public.
- **The Mac** only runs on GitHub. Fixes there are unproven until a run.

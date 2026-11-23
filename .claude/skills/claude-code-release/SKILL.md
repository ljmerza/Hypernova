---
name: claude-code-release
description: Check a new Claude Code release against Hypernova. Read the changelog for every version newer than the last one checked, find what touches what the daemon reads or drives, run the real-Claude e2e tests against the new binary, and report breaks, free wins and things worth building. Use when the owner says a new version of Claude Code (also written "quad code", "cloud code", "claude cod") came out, asks what the new Claude Code helps with, or a real-Claude e2e test starts failing after an update.
---

# A new Claude Code release, checked against Hypernova

Hypernova reads Claude Code's screens, hooks, transcripts and registry, and drives its terminal and SDK. Every release can change one of those. The job is to find out which changes touch us, prove it with the real binary, and tell the owner plainly: what broke, what we get for free, and what could be built.

## 1. Which versions are new

- Installed builds: `ls -lt --time-style=long-iso ~/.local/share/claude/versions/`. The one in use: `readlink -f ~/.local/bin/claude`. Claude Code updates itself, so the owner's machine is usually already on the newest.
- The last version checked is the top row of `checked.md` in this folder. Check every version after it, not just the newest.
- Changelog: `curl -s -m 30 -o <scratch>/CHANGELOG.md https://raw.githubusercontent.com/anthropics/claude-code/main/CHANGELOG.md` (public; send nothing about the owner). Cut each version's section: `awk '/^## 2\.1\.NNN/{f=1;print;next} /^## /{if(f)exit} f'`. The file is too long for a page-fetch summary: always cut it locally and read the section whole.

## 2. Sort every entry

Read every line. An entry touches Hypernova when it changes something in this list (where the daemon handles it, under `daemon/src/`):

| Claude Code thing | Where Hypernova reads or drives it |
|---|---|
| `/mcp` list and server pages | `mcp-screen.ts`, `mcp-session.ts` |
| `/status` | `claude-status/`, `claude-status.ts` (the status probe) |
| `/usage` | `usage/probe/`, `usage-probe.ts` |
| `/btw` panel, menus, permission dialogs, questions | `aside.ts`, `term/`, `terms*.ts`, `mcp-session.ts` |
| Keys: Esc, Alt, Enter, paste, Shift+Tab mode cycling | `pressKeys`/`typeInto` callers, `resume/switch-terminal.ts`, `model-confirm.ts` |
| Spinner line: words, time, tokens | `spinner-words.ts`, `spinner-link.ts` |
| Hook payloads (Stop, SubagentStop, PermissionRequest, PermissionDenied, background_tasks…) | `hooks/`, `hooks.ts`, `agents/shells/`, `agents/board/` |
| Transcript JSONL lines and tool results | `normalize/`, `hub/transcripts/`, `charts.ts` |
| Registry `sessions/*.json` (`status` values such as busy, idle, shell) | `hub.ts` `pollRegistry` |
| `claude auth login` screens and links | `account/` |
| `claude agents`, `attach`, `--resume`, `--continue`, `--session-id`, `--settings`, `--permission-mode` | `terms.ts`, `resume/`, `term-link.ts` |
| Agent SDK (`query`, interrupt, rewind, fork, `mcpServerStatus`) | `runner/`, `sdk*.ts`, `rewind*.ts` |
| Built-in mods and tools (easel charts…) | `charts.ts` and the chat's tool rows |

Sort each entry into one of:
- **Might break us**: changes a screen's layout or words, a key's meaning, a hook payload field, a transcript shape, a link format, a CLI flag, a registry value.
- **Free win**: a fix to something Hypernova users hit (resume, rewind, compact, Monitors, background agents, paste, Esc, sleep and reconnect, start-up).
- **Could build**: a new screen row, field, tool or command the phone could show.
- **Not us**: VS Code, Windows, macOS-only, Bedrock, Vertex and Foundry, self-hosted runner, gateway, Code Mode internals, Remote Control.

For each "might break us", grep the files above for the thing that changed before guessing.

## 3. Prove it with the real binary

- From the worktree being released (agents-home): `cd daemon && node --test --test-concurrency=3 $(ls test/*e2e*.test.ts test/*/*e2e*.test.ts | sort -u)` (about 6 minutes). The tests use `~/.local/bin/claude`. To test another build, set `HN_E2E_CLAUDE=~/.local/share/claude/versions/<v>`. To compare with the last good version, run the same command with the old build.
- Every failure: read the assertion, then rerun the file alone twice. Check `uptime` first: at a load over about 15, the timing tests fail (`status-details-e2e`, `start-mode-e2e`, `monitors-e2e`, `probe-link/probe-run`, `usage-probe`). A failure that passes alone on a quiet machine is load, not the release.
- A real break shows the same way alone. Look at what Claude Code drew: several tests dump screens to a folder set by an environment variable (for example `HN_SIGNIN_DUMP=<dir>` in `signin-e2e`). Otherwise record it with a throwaway probe test that copies the failing test's setup.
- Tests that pass can still miss a change: a test that never reaches the changed path stays green. For each "might break us" entry, check that some test really goes through it. If none does, extend one; see `monitors-e2e`'s second turn for the 2.1.329 Monitor label.

## 4. Report to the owner

Plain words, in this order:
1. **What broke, with proof.** The test, what Claude Code does now, and what the owner would see on the phone. Then 2–3 ways to fix it and a recommendation. Wait for his choice before changing anything (his CLAUDE.md asks for this on a break).
2. **Free wins** that matter to Hypernova, a line each.
3. **Could build**, a line each, as offers.
4. **Not relevant**, as one short line of areas.

Then add a row to the top of `checked.md` (version, date, the outcome in a few words).

## Rules

- Run `claude` only inside a throwaway HOME, as `daemon/test/helpers/e2e.ts` sets one up: never in the owner's home, never `claude --version` against his config.
- Never read `~/.claude/settings*.json`, `~/.claude.json` or `settings.local.json`. Never print the box token or any key.
- Never put backticks inside a double-quoted shell string: one ran a real `claude` once. Write files with the Write or Edit tools.
- Sealed files (from `/media/cubxi/docker/projects/nebrio-clean` jobs) change only through a CHANGE run. Tests and hand-written glue can be fixed directly. Record each fix in `docs/DECISIONS.md` under "Claude Code 2.1.NNN: …".
- The daemon never calls out to Anthropic itself: no fix may have it follow links or fetch from claude.ai.

# Claude Code versions checked against Hypernova (newest first)

| Version | Checked | Outcome |
|---|---|---|
| 2.1.334 | 2026-12-01 | MCP prompt names changed, not in the changelog: a server whose name has a space now lists its prompt as `mcp__<prefix>__<prompt>`, the only form that runs (`server:prompt (MCP)` stays for other servers). The / list now groups MCP prompts under their server, by their own name (`connector`, `connectorPrompt`; `mcp-skills-e2e` sends one and the server gets `prompts/get`). 102 of 103 e2e passed before, the one failure `mcp-skills-e2e`. Free wins: the agents view's needs-input flip, worktree unpushed commits, fewer needless compactions. |
| 2.1.333 | 2026-11-30 | No breaks: 102 of 103 e2e passed, the one failure `start-mode-e2e` under load (passes alone twice); `spinner-words-e2e` and `extras-e2e` pass with the spinner words and built-in plugins moved into built-in mods. Free wins: `gh api` PRs counted (Ready for review), idle woken background sessions retired, no 10-minute git-status or token-count stalls, Linux file-churn memory/CPU, Esc keeps the interrupted tool's result. Mostly mod API additions. |
| 2.1.332 | 2026-11-24 | `plugin list` now lists Claude Code's own plugins from a `builtin` marketplace: marked `shipped` and shown read-only, every change refused (`builtin-plugins-e2e`). Skills from MCP servers added to the / list under their server. The rest free wins. |
| 2.1.331 | 2026-11-23 | Console sign-in link short now too, no state: `signin-e2e` takes a short link for either method. 100 of 101 e2e passed before that. Free wins: `/usage` not garbled in short windows, compact summary kept, rewind safe after a failed restore. |
| 2.1.330 | 2026-11-22 | Subscription sign-in link became short with no state: `signin-e2e` fixed. `/mcp` groups plugin servers: no break. easel charts drawn in the chat (new feature). |
| 2.1.329 | 2026-11-19 | Stop hooks list a Monitor as `monitor`: shells piece fixed (agents-shells CHANGE-1). Registry says `shell` while a Monitor runs. `/mcp` Server message added to the MCP tab. Status reading's Code Mode line fixed. |
| 2.1.328 | 2026-11-18 | No break; Esc and paste fixes are free wins. |
| 2.1.327 | 2026-11-17 | `/mcp` screens changed: MCP tab reader fixed. |

<!-- Modified by Leonardo Merza, 2026. See NOTICE. -->
# Spec: Codex as a second agent, the app-server facts it rests on

The owner's mandate of 2026-10-21 was to have Claude Code and OpenAI Codex in one app. Working
from the phone or a Mac terminal, the owner wanted to be able to start a Codex session and see it
next to the Claude ones; chat, stop and approve; choose the model; open the session in a shared
terminal; see how much Codex has been used; take a conversation, context included, from either
agent over to the other; and run automations on Codex (Automations were later removed from the
app, on 2026-11-08).

An earlier attempt by another assistant (2026-10-19) never worked. It is kept on the branch
`archive/chatgpt-codex-2026-10-19`. This document starts over from what the installed Codex really
does.

---

## 1. Research findings (checked 2026-10-21 on codex-cli 0.163.0)

Every finding comes from two sources. One is a probe script run against the owner's running Codex
daemon, with its prompts titled "[Hypernova test]" and its threads archived afterwards. The second
is `codex app-server generate-ts`, a command that writes out the installed version's exact
protocol types.

### 1.1 Codex's own shared server

- `codex app-server daemon version` prints JSON:
  `{"status":"running", "socketPath": "~/.codex/app-server-control/app-server-control.sock", "cliVersion":"0.163.0", "appServerVersion":"0.163.0", …}`.
  `codex app-server daemon start` starts the server when it isn't running. The server outlives its
  clients, so Hypernova never runs one of its own.
- Over the socket runs a WebSocket (path `/rpc`) carrying JSON-RPC 2.0 messages that leave out the
  `jsonrpc` field. Node's `ws` connects through it with
  `createConnection: () => net.connect(socket)`. A `ws+unix:` URL would percent-encode the space in
  "Application Support".
- The handshake is
  `initialize {clientInfo:{name, title, version}, capabilities:{experimentalApi:true}}`,
  then the notification `initialized`.

### 1.2 Threads and turns

- `thread/start {cwd, sandbox, approvalPolicy:'on-request', approvalsReviewer:'user', model?}`
  answers `{thread:{id, path, …}, model, reasoningEffort, …}`. Thread ids are UUIDv7.
- **Until its first turn or its first injected item, a thread has no rollout.** Calling
  `thread/resume` on a thread in that state fails with `-32600 no rollout found for thread id …`,
  and it does so even while the thread is loaded and running. This is what sank the earlier
  attempt: it resumed brand-new threads before every prompt.
- `turn/start {threadId, input:[{type:'text', text, text_elements:[]}], clientUserMessageId?, model?, effort?, sandboxPolicy?, approvalPolicy?}`
  works right after `thread/start` on the same connection. The overrides hold for this turn and
  every later one. The user item returns `clientUserMessageId` as `clientId`.
- A plain turn sends these notifications, in order: `thread/status/changed active`,
  `turn/started`, `item/started` and `item/completed` (`userMessage`), `item/started`
  (`agentMessage`), `item/agentMessage/delta`…, `item/completed` (`agentMessage`, with the whole
  `text`), `thread/status/changed idle`, `turn/completed {turn:{id, status, error, items}}`.
- Other kinds of input are `localImage {path}`, `mention {name, path}` (a file) and `image {url}`.
- A turn is stopped with `turn/interrupt {threadId, turnId}`.
- `thread/read {threadId, includeTurns:true}` gives the turns and their items. It is deprecated in
  favour of `thread/turns/list` with `thread/items/list`, but 0.163.0 still answers it.
- A thread passed to `thread/archive {threadId}` no longer shows in `codex resume`. Only
  Hypernova's tests archive threads; Hypernova itself never archives one of the owner's.
- Some methods are known only from `codex app-server generate-ts` on 0.164.0 (2026-10-31), and
  were not tried on a live server: `thread/name/set {threadId, name}` → `{}` (with
  `thread/name/updated {threadId, threadName?}`); `thread/delete {threadId}` → `{}` (with
  `thread/deleted {threadId}`), the same as `codex delete` ("Permanently delete a saved session");
  and `thread/unarchive`. Whether 0.163.0 has the first two was not checked. Hypernova's Rename and
  Delete use them (`docs/PROTOCOL.md`, "Session menu").

### 1.3 Several clients on one thread

- Once a thread has a rollout (after its first turn or an injected item), another connection can
  join it with `thread/resume {threadId, excludeTurns:true}`; before that, it can't. After the join,
  each of the two connections receives every notification for the thread, no matter which of them
  started the turn.
- `thread/status/changed` goes to **every** connection, whether it joined or not. Only the
  connection that started a thread receives `thread/started`. The first of the two is what
  Hypernova watches to see when a thread it knows of (from a holder) has become joinable.
- `thread/unsubscribe {threadId}` leaves a thread.

### 1.4 Approvals

- Requests from the server carry an `id` and a `method`:
  `item/commandExecution/requestApproval {threadId, turnId, itemId, command, cwd, reason}`,
  `item/fileChange/requestApproval {threadId, turnId, itemId, reason, grantRoot}`,
  `item/permissions/requestApproval {…, permissions}` and
  `item/tool/requestUserInput {questions:[{id, header, question, options, isSecret}]}`.
- The answers are `{decision:'accept'|'acceptForSession'|'decline'|'cancel'}`; for permissions,
  `{permissions, scope:'turn'|'session'}`; for questions, `{answers:{[id]:{answers:[…]}}}`.
- **Every joined connection gets the same request. The first answer counts, and then every
  connection gets `serverRequest/resolved {threadId, requestId}`.** So a phone and a terminal can
  race to answer one approval, just as with Claude.
- While a request is waiting, `thread/status/changed` carries `activeFlags:['waitingOnApproval']`.

### 1.5 Context without running the model

- `thread/inject_items {threadId, items:[{type:'message', role:'user', content:[{type:'input_text', text}]}]}`
  works on a new thread before any turn. It gives the thread a rollout, so another client can join
  and a terminal can resume it, and the model sees the text at the next turn. The proof: a probe
  injected "the secret word is PLUM", then asked what the secret word was, and the answer was PLUM.
- Injected items don't show among `thread/read`'s turns. The history Hypernova displays therefore
  comes from the earlier, linked session, not from what was injected.

### 1.6 The Codex terminal behind Hypernova's holder

- Codex's usual TUI runs against a server with `codex --remote unix://<socket> --cd <folder>`.
  Under `--remote`, the TUI does not pass on the folder it was started in: when `--cd` was left
  out, it ran in the server's folder (`~/Programming`) instead of the shell's.
- A plain WebSocket pass-through works, with the holder's own socket in front of Codex's. The TUI
  connects to `/rpc` and, as it starts, sends `thread/start` with a request id beginning
  `startup-thread-start-`; the `thread.id` in the answer is the session. To write titles,
  it also starts **temporary threads** (request ids beginning `temporary-`) and then unsubscribes
  from them, and these the holder ignores. For `codex resume <id>`, the TUI uses `thread/resume`.
- A turn that another client starts on the TUI's thread appears live in the TUI. The probe's
  prompt ("From the phone: reply with just the word PHONE") came up in the terminal, and the reply
  came after it.
- Before anything else, the TUI asks "Trust this folder?" ("1. Trust and continue") when Codex
  doesn't trust the folder yet. There is no such question for threads started through the API.
- The owner's own `~/.codex/config.toml` is what the TUI follows; on this machine that means
  "permissions: YOLO mode", which is `approvalPolicy: never`. A terminal keeps its own settings:
  Hypernova doesn't override them.

### 1.7 Account, usage and models

- `account/read` answers
  `{account:{type:'chatgpt', email, planType:'prolite'} | {type:'apiKey'} | null, requiresOpenaiAuth}`.
  Hypernova never passes the email to the phone.
- `account/rateLimits/read` answers
  `{rateLimits:{primary:{usedPercent, windowDurationMins, resetsAt (seconds)}, secondary, credits, planType, rateLimitReachedType}, …}`.
  The probed account has one weekly window only (`windowDurationMins: 10080`). On plans with a
  5-hour window, that window (300) comes as `primary` or `secondary`.
  `account/rateLimits/updated` pushes the same snapshot.
- `model/list` answers
  `{data:[{model, displayName, description, hidden, isDefault, supportedReasoningEfforts:[{reasoningEffort, description}], defaultReasoningEffort}]}`.
  The efforts seen were low, medium, high, xhigh, max and ultra; not every model offers all of them.
- The sandbox modes are `read-only`, `workspace-write` and `danger-full-access`. The approval
  policies are `untrusted`, `on-request`, `never`, and a finer-grained form.

## 2. What Hypernova does with these facts

- **A minimum, not a pinned version:** 0.163.0 is the lowest version accepted, because it is the
  first one these facts were checked on. Newer versions are taken, and the handshake checks them.
- **A single connection,** opened only once the owner has turned Codex on. When it fails, it is
  retried with a backoff from 1 s up to 60 s.
- **New threads are never resumed:** Hypernova sends `thread/start`, then `turn/start`. A thread
  that a terminal started is joined as soon as it can be.
- **Switching to Codex** means a new thread, into which the context the owner approved is
  injected. **Switching to Claude** means Claude Code is started, with that context passed in
  `--append-system-prompt`. In both cases the model is not run until the owner sends the next
  message.
- **Shared terminals:** with a pass-through socket of its own in front of Codex's, the holder
  starts the TUI with `--remote` and `--cd`. It then reads the thread id from the answer to the
  startup `thread/start` (or `thread/resume`).

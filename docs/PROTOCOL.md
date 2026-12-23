# Nebrio protocol (v2)

The contract between the daemon and its clients: the Android app, and the `nebrio` command on the
server (docs/LINUX.md). It is written so a developer can build another client, such as the desktop
app in docs/PLATFORMS.md. Where this file and `protocol/fixtures/` disagree, the fixtures are right
(see Contract fixtures).

**The server's names.** This repository has no Mac app, but the server runs both on Linux and on a
Mac (docs/INSTALL.md, "On a Mac"). On the wire, on either system, the server is the computer:
`Snapshot.computer`, the routes under `/api/computer/`, `place: "computer"`, `computer_privacy`,
`closedBy: "computer_restart"`. No word is left over from the earlier names: in
`{topic:"permit.settled"}`, `actor: "computer"` names the admin-token client too. On Linux, the
features that only a Mac provides answer `feature_missing` (see Mac-only features).

**The Android app's files.** `data/X.kt` is the data layer, in
`android/shared/src/commonMain/kotlin/io/github/ljmerza/nebrio/data/`, which also builds for the
desktop JVM (docs/PLATFORMS.md, "The shared module"; what needs Android stays in the same folder
under `android/app/src/main/java/`). `ui/X.kt` is the app's, under `android/app`. What this file says
of the Android app's data layer is what a client on the shared module gets as it is; its screens are
the Android app's own.

## Contents

1. [Overview](#overview): [architecture](#architecture-in-one-picture), [transport and
   auth](#transport-and-auth), [errors](#errors), [versioning](#versioning), [the legacy
   door](#the-legacy-door),
   [fixtures](#contract-fixtures), [pairing](#pairing), [local
   network](#local-network-direct-https), [the route](#the-route)
2. [Types](#types)
3. [REST](#rest): [connection and devices](#routes-connection-and-devices),
   [sessions](#routes-sessions), [session settings](#routes-session-settings), [terminals and held
   prompts](#routes-terminals-and-held-prompts), [approvals](#routes-approvals), [agents and
   transcripts](#routes-agents-and-transcripts), [account and
   provider moves](#routes-account-and-provider-moves), [usage and
   rewind](#routes-usage-and-rewind), [Codex and switching](#routes-codex-and-switching), [projects,
   providers and models](#routes-projects-providers-and-models), [agents'
   settings](#routes-agents-settings), [agents' MCP servers](#routes-agents-mcp-servers), [agents'
   plugins](#routes-agents-plugins), [agents' skills](#routes-agents-skills), [updating an
   agent](#routes-updating-an-agent), [Claude Code's status](#routes-claude-codes-status), [saved accounts](#routes-saved-accounts), [files, attachments and
   previews](#routes-files-attachments-and-previews), [activity and history search](#routes-activity-and-history-search), [deferred messages](#routes-deferred-messages), [the server's own
   update](#routes-the-servers-own-update), [Mac-only](#routes-mac-only), [Local API](#local-api)
4. [WebSocket messages](#websocket-messages): the [live feed](#live-feed) and the [terminal
   socket](#terminal-socket)
5. [Behaviours](#behaviours)
   - Terminals and prompts: [Shared terminals](#shared-terminals), [A folder Claude Code hasn't trusted](#a-folder-claude-code-hasnt-trusted), [Isolated sessions](#isolated-sessions), [Held prompts](#held-prompts)
   - Asks: [Approvals](#approvals), [Blocked calls](#blocked-calls), [Rules in
     effect](#rules-in-effect), [Side questions](#side-questions), [Working words](#working-words)
   - Doing work: [Agents and workflows](#agents-and-workflows), [Background
     commands](#background-commands)
   - Agents and models: [Codex](#codex-a-second-agent), [Switching agents](#switching-agents),
     [Providers](#providers), [Models](#models), [Agent settings](#agent-settings), [A session's MCP
     servers](#a-sessions-mcp-servers), [A session's MCP connections](#a-sessions-mcp-connections), [An agent's MCP servers](#an-agents-mcp-servers), [An agent's
     plugins](#an-agents-plugins), [An agent's skills](#an-agents-skills), [An agent's environment variables](#an-agents-environment-variables), [JSON mode](#json-mode), [Updating an agent](#updating-an-agent), [Claude Code's status](#claude-codes-status), [Session menu](#session-menu), [A session's
     model](#a-sessions-model), [A session's effort](#a-sessions-effort)
   - Account and limits: [Account](#account), [Saved accounts](#saved-accounts), [Auto-continue](#auto-continue), [Session usage and
     Rewind](#session-usage-the-to-do-list-and-rewind), [Per-model
     weeks](#per-model-weeks-the-usage-probe)
   - Content: [Dictation](#dictation), [Attachments](#attachments), [Client logs](#client-logs), [Files](#files), [Artifacts
     and previews](#artifacts-and-previews), [What changed](#what-changed)
   - Updates: [The app update](#the-app-update), [The server's own update](#the-servers-own-update)
   - Reading: [Reading transcripts](#reading-transcripts), [History search](#history-search),
     [Activity](#activity), [Deferred messages](#deferred-messages)
   - The phone: [Notifications](#notifications)
   - The machine: [Mac-only features](#mac-only-features), [Battery](#battery), [After a restart of the
     Mac](#after-a-restart-of-the-mac), [Claude Code's
     SDK](#claude-codes-sdk-fetched-not-bundled), [Hooks](#hooks)

## Overview

### Architecture in one picture

```
                                                      ┌─ daemon (TypeScript server) ─────────────┐
 Android app ── HTTPS with the pinned certificate ───▶│ LAN listener 0.0.0.0:47323               │
                and a device certificate,             │   (serves the same API)                  │
                through Wi-Fi or a VPN                │                                          │
                                                      │                                          │
 emulator ───── development only: plain http ────────▶│ API 127.0.0.1:47321                      │
                by way of 10.0.2.2                    │                                          │
                                                      │                                          │
 nebrio ──── http on loopback, admin token ───────▶│ local API 127.0.0.1:47322                │
 (the command)                                        │                                          │
                                                      │                                          │
 Claude Code's hooks ── http hooks ──────────────────▶│ local /hooks/*                           │
                                                      │                                          │
 status line tee (a marked block)                     │                                          │
   └ writes files ▶ <support>/statusline/ ◀─ watches ─│                                          │
                                                      └─────┬───────────────────┬────────────────┘
                                                            │ control, plus a   │ Agent SDK: the
                                                            │ relay for each    │ fallback for phone
 nb (a terminal window) ───┐                                │ phone             │ sessions where shared
                           │                                │                   │ terminals can't run
                           ▼                                ▼                   ▼
             the holder's unix socket <support>/terms/<id>.sock               claude
                           │
             ┌─────────────┴────────────────────┐
             │ holder (one per shared terminal) │
             │ owns a PTY with claude in it     │
             │ (the real terminal UI)           │
             └──────────────────────────────────┘
```

- `<support>` is `~/.local/share/nebrio` on Linux (`~/Library/Application Support/Nebrio` on a
  Mac), 0700. Logs go to `~/.local/state/nebrio/logs/daemon.log`
  (`~/Library/Logs/Nebrio/daemon.log`).
- **Shared terminals** (see that section): a detached holder process is where interactive Claude
  Code runs. One is started when `claude` is typed in a terminal (through the shell function the
  integration installs) and by every session a client starts. A client sees the real screen live,
  types into it and presses Esc; a terminal window can attach and detach whenever it likes. Their
  events come from hooks and transcripts, as those of any terminal session do.
- **Sessions started from Nebrio** go to a shared terminal wherever the server is able to run
  one (the hooks are in and node-pty loads). Where it isn't, they are handed to the Agent SDK
  (`query()` with `resume`), which gives streaming text, interrupt, and approvals through
  `canUseTool`. In both cases what runs is an ordinary Claude Code session.
- **Sessions started in a terminal without sharing** (`command claude`, an IDE, another shell):
  these are tracked through their transcript files and the global hooks. For approvals, the
  terminal's own dialog competes, and whichever answer is given first is the one that holds. A
  prompt sent to such a session while it is still open continues in a fork (a new shared session);
  once the session has ended, a prompt resumes it where it is.
- **Providers**: every session Nebrio runs starts Claude Code with a provider profile, set as
  environment variables (see Providers).

### Transport and auth

There are three listeners. A client uses the LAN listener; the others are for development and the
server's own tools.

| Listener | Address | Who | Auth |
|---|---|---|---|
| LAN listener | `https://<private address>:47323` (`NEBRIO_LAN_PORT`) | Phones, on the same Wi-Fi or over the owner's own VPN into that network | Pinned server certificate, device certificate, bearer device token |
| Phone API | `http://127.0.0.1:47321` (`NEBRIO_API_PORT`); the emulator reaches it as `http://10.0.2.2:47321` | Development builds; programs on the server | Bearer device token |
| Local API | `http://127.0.0.1:47322` (`NEBRIO_LOCAL_PORT`) | The `nebrio` command, hooks | Admin token (see Local API), or the hook secret in the path |

**Same API on both.** The LAN listener and the phone API have the same routes. Every other address
is built from whichever base URL is in use.
**Device token.** Each `/api` request carries `Authorization: Bearer <deviceToken>`, apart from
`GET /api/health`, `POST /api/link-phone` and a terminal's WebSocket (which uses a ticket, see
Shared terminals). A 401 means not paired: the Android app shows "Not paired" and stops trying
again. Every request under `/api/` also carries a `Protocol: 2` header (see Versioning).
**WebSocket auth.** A browser can't put headers on a WebSocket, so the upgrade request carries the
same header or, in its place, `?secret=<deviceToken>`.
**Pages outside `/api`** (pairing, download, previews, the checklist) work without a bearer token; a
preview's link and the checklist's each hold a key of their own.
- **Admin token only over a direct loopback.** A request carrying `X-Forwarded-For` doesn't count as
  local, and the admin token counts for nothing on the LAN listener.
- **No CORS.** No answer carries `Access-Control-Allow-*` headers, so a web page in a browser can't
  read the API. On the LAN listener `OPTIONS` reaches no route and answers 404.
- **The Android app's cleartext rule.** The debug build allows cleartext to 10.0.2.2 only; a release
  build refuses it at once.

### Errors

Any non-2xx JSON answer is:

```ts
{ refusal: { cause: string, sentence: string, ...extra } }
```

`cause` is the stable name a client branches on, `sentence` is a sentence to show. `extra` are fields
a route documents (`waitSeconds`, `unsentText`, `field`…), at the same level as `cause`. Every
route may also answer:

| Status and code | When |
|---|---|
| 401 `not_signed` | No or unknown bearer token on a route that needs one |
| 401 `certificate_needed` | On the LAN listener, a route that needs a certified device, without one |
| 401 `other_phone` | On the LAN listener, a token of another device than the certificate's |
| 400 `unparsable_text` | A body that isn't valid JSON, on a route that reads JSON (an empty body reads as `{}`) |
| 404 `nothing_there` | Unknown endpoint |
| 500 `failure_inside` | Anything unexpected; logged |
| 501 `feature_missing` | A feature this machine doesn't have (see Mac-only features); not logged as a fault |
| 426 `app_too_old`, `server_too_old` | The request's `Protocol` header doesn't match the server's (see Versioning). |

A refusal sent before the body was all read closes the connection after the answer. Rules that apply
to all file paths are in Files.

A few routes keep their names: the `nebrio` command's `/local/…`, the checklist, `/hooks/…`,
`/pair`, the previews under `/p/` and `/download/android`. They still answer a refusal in the
earlier shape, `{error: {code, message}}`, with their earlier codes, so the command, a browser and
Claude Code read them as they did before.

### Versioning

- Every route is under `/api/`. `GET /api/health` answers `wireVersion: 2` (`daemon/src/http.ts`,
  `WIRE_VERSION`), and that number goes up only with a breaking change. The earlier protocol, 1
  (routes under `/v1/` and `/v2/`), is answered only by the legacy door (see The legacy door).
- **The `Protocol` header.** A client sends `Protocol: 2` with every request it makes under
  `/api/`, and with the upgrade requests of the live feed and the terminal socket. The daemon
  checks it before the paired gate, on every `/api/…` route except `GET /api/health`. A header
  that is missing, isn't a whole number or is below 2 gets 426 `app_too_old`; one above 2 gets 426
  `server_too_old`. A refused socket upgrade gets the same 426 as a plain HTTP answer, never an
  upgrade. The body is `{refusal: {cause, sentence, wireVersion: 2}}`; it carries the server's
  number, so a client can tell which side is behind. The sentences are exact. For `app_too_old`:
  "This server speaks a newer protocol than this app. Update the app to use it."
  For `server_too_old`:
  "This app speaks a newer protocol than this server. Update the server to use it."
- A client reads 426 `app_too_old` as "Update the app" and `server_too_old` as "Update this
  server", never as "Not paired", and it doesn't retry in a loop.
- JSON is UTF-8 and camelCase. A client ignores fields it doesn't know, and shows enum values it
  doesn't know in a generic way. A live-feed message whose `topic` is unknown is ignored.
- Within one protocol number, the daemon adds things without bumping it: an older daemon may lack
  a field, and a route may answer 404. Where a client has to cope with that, the route or the type
  says so.
- `Snapshot.computer.release` is the daemon's release version. Apart from the check above, the
  Android app doesn't go by `wireVersion`: it reads what is there.
- A change after which the phone and the daemon no longer fit each other's older version is a
  breaking change in the release's sense (`feat!:`; docs/RELEASING.md, "Versions").

### The legacy door

`daemon/src/legacy-door.ts` answers apps from before the rename (protocol 1). It uses their old
names on purpose, so that an app that hasn't been updated yet learns why nothing works and how to
update. It is the only part of the daemon that speaks the old names, and apart from
`GET /v1/health` it goes in the next release. It answers every path under `/v1/` and `/v2/` except
`/v1/qa` (the checklist's, which keeps its name), as follows:

- `GET /v1/health`: open and unchanged, `200 {ok: true, protocol: 1, name}`. An older server's
  updater (`server-update.sh`) and the `nebrio` command wait on it. The app asks it only after
  `GET /api/health` has answered 401 or 404, to tell an older Nebrio server from something
  else.
- `GET /v1/snapshot` and the old live feed (`/v1/ws`): they take a paired device's token as before
  (with its certificate too, on the LAN listener), and otherwise answer 401 `unauthorized`. What
  they give is a minimal old snapshot: `mac` with `id`, `name`, `daemonVersion`, `platform` and
  `app` (`{versionCode, versionName}`, the APK this server offers, or null); `sessions` holding
  one ended session, id `update-the-app`, with the title
  "Update the app: this server speaks a newer protocol"; and `approvals`, `projects` and
  `providers` empty. An old phone shows its Update banner from `mac.app`; an old desktop client
  shows the session.
- The old live feed sends that snapshot straight away as `{t:"snapshot"}`, then `{t:"ping"}`
  every 25 s, and `{t:"app"}` when the offered APK changes. It sends nothing else, and it ignores
  whatever it receives.
- `POST /v1/pair`: 503
  `{error: {code: "app_too_old", message: "This server speaks a newer protocol. Update the app, then pair again."}}`
  Nothing is paired, and the code isn't used up. The status is 503 because an old pairing screen
  shows the message of a 5xx but calls any other 4xx an expired code.
- Every other `/v1/…` or `/v2/…` request, whatever its method, and the old terminal socket
  `GET /v1/terms/{termId}/ws`: 426
  `{error: {code: "app_too_old", message: "This server speaks a newer protocol. Update the app to use it."}}`
  A socket gets this as a plain HTTP answer.
- On the LAN listener, the old apps' ways in stay open just as their new ones are:
  `GET /v1/health`, `POST /v1/pair` and `POST /v1/device/cert` (which answers that 426).

### Contract fixtures

`protocol/fixtures/` holds one golden JSON file for each message and answer the Android app parses:
the snapshot (`snapshot.json`), the live feed's messages (`ws-*.json`) and the routes' answers
(`rest-*.json`). Two suites read them:

- **The daemon** (`daemon/test/contract.test.ts`) builds each shape through its own code (the hub's
  views, the routes over HTTP, the broadcasts as a phone hears them) and fails when one no longer
  deep-equals its file. Times, random ids, the scratch folder, this machine's name and the local
  listener's port and key are normalised first (every time is `1800000000000`, a UUID the test
  didn't pick is `00000000-0000-4000-8000-00000000000N` in the order it first appears).
- **The app** (`android/shared/src/commonTest/.../data/ContractTest.kt`, on Android's and the
  desktop's JVM) runs every file through its own parsers (`Decode`, `NetStation`'s helpers, `data.changes`' readers,
  `PermissionRulesWire`…) and checks the fields it reads. Gradle puts the folder on the unit tests'
  classpath, so a changed fixture runs them again. A fixture without a check there, or a check
  without its fixture, fails.

The rule: change the protocol, then the fixtures, then both suites must pass. A shape changed on
purpose is written again with `UPDATE_FIXTURES=1 npm test` in `daemon/` (or
`UPDATE_FIXTURES=1 node --test test/contract.test.ts`), which also deletes fixtures no test makes
any more; review the diff, then make `./gradlew :shared:desktopTest :shared:testAndroidHostTest`
pass. Never edit a fixture by hand to make one side pass: the daemon's suite would fail on it next.

`demo/data/` holds made-up answers in the same shapes, which another client's demo mode can load
(`demo/README.md`; `daemon/test/demo-data.test.ts` compares them with the fixtures).

### Pairing

Pairing is local only: every link points at the server
on its own network, nothing public.

1. **Show a code.** `nebrio pair` calls `POST /local/pair/start` and displays its `link` as a QR
   code.
2. **Get the link to the app.** Three ways:
   - **Scan in the app**, the main one: the app's own scanner reads the QR code, and it goes straight
     to the next step. The person started it, so the app doesn't ask again.
   - **Paste** in the app: the same.
   - **The phone's own camera** opens the server's pairing page (`GET /pair`), which hands over to the
     app with the app link. A browser warns once about the server's own certificate, and may ask for a
     client certificate, which the listener asks every connection for: decline it. The app link comes
     from outside the app, so the app shows **"Add this server?"** first, with the link's name and every
     address the code would go to (`EnrolUrl.places`), and sends nothing until the tap. Cancel leaves
     nothing behind and spends nothing. Anything on the phone can open such a link, and its `n`, `u`
     and `lan` are only its claims, so the screen says so.
3. **Pair.** The client calls `POST /api/link-phone`: first to each `lan` address on `lp`, in parallel with
   short timeouts and the certificate pinned to `fp`, keeping the address that answered as its local
   route. Only when none answers (or there is no `lan`) does it try `u` as it is, on a route of its
   own, never another computer's.
4. **Store.** The client keeps `u` (or, for an older link whose `u` is plain http, the listener
   address that answered: each computer's pairing has its own base URL, which is how the app tells
   their routes apart), the token and the server's name. The reply's `computer.ref` and `computer.handle` are only
   what the other end says. A pairing takes a paired server's place only if it says the same id (or,
   without ids, the same name) **and** either answered over the listener pinned to that server's
   stored fingerprint, or answered at that server's very base URL. Anything else is added beside it,
   on a base URL of its own when `u` is another server's (`Servers.takesPlaceOf`, `withPairing`).
5. **Get a device certificate.** Right after pairing, `POST /api/phones/certificate`.
6. **Forget.** `DELETE /api/phones/self` forgets this device on the server.

One phone can pair with several servers, each its own device there with its own token and device
certificate (the app keeps them per computer and shows one at a time, with a
switcher); nothing in the daemon changes for that.

**The links.** A code works once and for 10 minutes, unless `POST /local/pair/cancel` ends it
sooner.

| Link | Form |
|---|---|
| `webLink` | `https://<address>:<lp>/pair?c=<code>&n=<urlencoded name>&fp=<fingerprint>&lan=<addr1>,<addr2>&lp=<port>` |
| `appLink` | `nebrio://pair?v=1&u=<urlencoded base URL>&c=…&n=…&fp=…&lan=…&lp=…` |
| The page's hand-over | `intent://pair?v=1&u=<this listener>&c=…&n=…&fp=…&lan=…&lp=…#Intent;scheme=nebrio;package=io.github.ljmerza.nebrio;S.browser_fallback_url=<this listener>/download/android;end`. What the page follows by itself has the page itself, with `stay=1`, as its fallback |

- `link`, what the QR code carries, is `webLink` while the LAN listener is on and has an address, at
  the address a phone's browser is sent to (`pickLanAddress`: IPv4, not a `.1` when there's
  another); `u` is that same `https://<address>:<lp>`.
- With the listener off, or no address, there is no page a phone could open: `link` is `appLink`,
  whose `u` is the emulator's `http://10.0.2.2:47321`. `?dev`, a development build's code, keeps
  that `u` and the app link whatever the listener.
- `fp` is there whenever the daemon has its certificate; `lan` and `lp` only while the listener is
  on.
- `lan` lists the IPv4 addresses whenever there is one, else the ULAs (`pairingAddresses`: a shorter
  link is a smaller QR code; the snapshot still says them all).
- The Android app handles the `nebrio` scheme with host `pair`; there is no App Link
  (`autoVerify`) for any https domain. Phone cameras and Google Lens open https links from a QR
  code, never a custom scheme (seen 2026-10-18, not tried since). The app's scanner and its "Paste
  pairing link" field take the page's link, the app link and the intent hand-over in the same way
  (`data/Enrolment.kt`, `EnrolUrls`). A name is cut to a single line of 60 characters, with control
  and format characters removed.
- `nebrio pair` draws `link` as the QR code and prints it under the code, for pasting. The code
  also travels inside the link; it isn't printed on a line of its own, as nothing asks for it typed.
- A link from an older daemon may carry `u=http://10.0.2.2:47321`, the hints `ts`, `ti`, `ta` and
  `tc`, or be `https://hypernova.observer/pair#<the app link's parameters>`. The Android app still
  reads them, the last from its fragment, without fetching anything, and ignores the `t*` hints.

**Getting the app.** `GET /download/android` and its APK are open on every listener, without a
token. `nebrio pair` prints that page's address (or the release's, when the server carries no
APK).

### Local network (direct HTTPS)

The phone reaches the daemon directly when the two share a network: one Wi-Fi, the server on the
phone's hotspot, or a VPN into the server's network. Nothing is opened up to the internet. Two files
hold the code: `daemon/src/lan.ts` for the listener, the source filter, the addresses and the
pairing limits, and `daemon/src/tls.ts` for the certificates.

**The LAN listener**

- HTTPS on port 47323 (`NEBRIO_LAN_PORT`; `0` picks a free port, for tests), on every interface.
  It serves the phone API and only that: the same routes, pages and WebSocket upgrades as
  127.0.0.1:47321, and never the local API.
- A connection from a source address outside loopback, RFC 1918 (10/8, 172.16/12, 192.168/16),
  link-local (169.254/16, fe80::/10), CGNAT 100.64/10 and IPv6 ULA fc00::/7 is dropped as it is
  accepted, before any TLS.
- The `lanAccess` setting (default true; `POST /local/settings {lanAccess}`) switches the listener
  on and off immediately; while it is off, the snapshot has `localNet: null`. If the port can't be
  bound, the daemon logs that and runs without the listener (again `localNet: null`).
- An unset `lanAccess` on Linux counts as off (`platform.ts`, `lanByDefault`) inside a container
  or on a cloud VM, when the machine owns a public IPv4 address, and when it sits behind WSL 2's NAT
  on a Windows PC. Behind WSL's NAT (every networking mode except mirrored, as
  `wslinfo --networking-mode` reports it), a phone can reach none of the machine's addresses. So
  `localNet.ips` is `[]` and pairing links carry an empty `lan=`, even with `lanAccess: true`.

**What it holds** (anyone on the network can reach it)

| Limit | Value |
|---|---|
| Open connections | 32 per source address, 64 in all; one more is closed at accept |
| TLS handshake | Must finish within 10 s |
| A request's headers | Must arrive within 15 s (otherwise 408, and the connection closes); for a connection's first request the time counts from the handshake. |
| Idle keep-alive connection | Closes after 10 s |
| A whole request | 15 minutes (attachments over a slow link) |
| An open WebSocket | No limit |

Each client keeps several connections open at once (for requests and uploads, for the live feed,
for a terminal and for a preview page), and clients reconnect whenever they need to.

**Server identity**

- On start-up, if no certificate exists, the daemon generates a self-signed ECDSA P-256 certificate
  (CN `Nebrio <mac id>`, valid 10 years) and keeps using it. It is stored in `<support>/tls/`
  (`server.key`, `server.crt`; files 0600, folder 0700).
- `certHash` is the SHA-256 of the certificate's DER as lowercase hex (64 digits, no colons).
- Clients trust that one certificate and no other. The host names are IP addresses, so the pin takes
  the place of checking a host name.
- To make its certificates, the daemon calls on the system's own `openssl` (`/usr/bin/openssl`:
  never Homebrew's; LibreSSL on macOS, OpenSSL on Linux).

**Device certificates (mutual TLS)**

- The daemon has its own device CA (`ca.key`, `ca.crt`; ECDSA P-256, 10 years, in the same folder).
- The listener asks each connection for a client certificate. A request is *certified* when its
  certificate is signed by this CA and is its device's active one, and that device still exists.
- Otherwise the listener answers only `GET /api/health`, `POST /api/link-phone`,
  `POST /api/phones/certificate` (the way a bearer token gets its first certificate),
  `GET /download/android` with its APK, and `GET /pair` for a code that is being shown. Anything
  else gets 401 `certificate_needed`; a WebSocket upgrade is refused with a bare 401.
- A certified request still needs the bearer token on routes that take one, and the token must
  belong to the same device (401 `other_phone`). The certified device can reach the routes that take
  no token (a terminal ticket's WebSocket, a preview, the checklist).
- Forgetting a device (`DELETE /api/phones/self` or `DELETE /local/devices/{id}`) revokes its
  certificate immediately: its record is gone, so its next request gets 401, even on a connection
  that is already open.
- For each device the daemon stores only its certificate's fingerprint and expiry (`devices.json`),
  never a key that belongs to the phone.
- A device has one active certificate. A new one replaces the old straight away: the next request
  made with the old one gets 401 `certificate_needed`, and WebSockets on the listener that were
  opened with it close with 4002.

**What the snapshot says.** `Snapshot.localNet` (see Types): the listener's port, the server's private
addresses right now, the fingerprint, and `hasDeviceCertificate`. Addresses are IPv4 in 10/8, 172.16/12 and
192.168/16, then IPv6 ULA, in the order to try; never loopback, link-local or 100.64/10 and
fd7a:115c:a1e0::/48, however the interface writes them (a Tailscale the owner runs on the machine
for something else stays out). `hasDeviceCertificate` is true when this device holds an active certificate
that hasn't run out; `false` for the admin token, for none, and once its 2 years are up. On
`hasDeviceCertificate: false`, or a 401 `certificate_needed` while presenting one, the client asks for a new
one. The interfaces are re-read every 5 s, and a change goes out as `local_net.changed`. `GET /local/status`
carries the same `lan`.

**Pairing limits on the listener**

- `POST /api/link-phone` is closed while no code is on show (403 `linking_off`).
- One source address gets at most 5 wrong codes in 10 minutes (429 `attempts_used_up`,
  with `waitSeconds`); a correct code isn't counted.
- There is no limit over all sources together, so a single peer can't lock everyone else out; no
  number of tries guesses a code of 16 random bytes. The daemon remembers the latest 1024 sources.
- A source is any private address, the server's own subnet or not: a phone on the owner's VPN
  (192.168.2.x into a 192.168.1.x network, say) pairs like one on the Wi-Fi.
- A pairing turned away on the listener (no code shown, a wrong or used code, too many tries) is
  logged with its source, at most a line every 10 s (`pairing from <ip> refused: …`).
- The loopback phone API has none of these limits: a wrong code there is 403 `pairing_code_spent`.

**What follows the route.** Everything a client builds on the base URL (terminal tickets and their
sockets, attachments, downloads, previews) goes by the active route. When the daemon hands out a URL
(a preview's, the checklist's), it builds it from the host and scheme of the request itself.

**The terminal on the local route.** The pinned certificate is one that a WebView's own WebSocket
can't trust, since a WebView never asks the app about a socket's certificate; nor can that WebSocket
present the device certificate. For this reason the socket for a ticket,
`wss://<private address>:47323/api/ttys/{tty}/live?pass=…`, is opened by the Android app itself,
using the same pin and device certificate as all its requests. The app then passes frames untouched
between that socket and the page, both ways (binary as binary, text as text). When the base URL
isn't the listener, the page opens the socket by itself.

**Previews and the checklist on the local route.** Asked over the listener, `POST /api/share-link`
and `GET /v1/qa` answer with `https://<private address>:47323/p/<token>/…` and `…/qa?k=<key>`. The
app opens these in its own WebView, which presents the device certificate as its other requests do
and pins the daemon's certificate. No bearer token is involved: the link itself is the key, and the
page of a preview fetches its own files in the same way, using its cookie. Neither is possible in an
outside browser, so when a link leaves the app it takes the same path and query on the paired base
URL `u` (the checklist's key and preview tokens aren't tied to a host).

### The route

How a client picks between the two ways to reach a server. This is the shared data layer's behaviour
(`data/LocalNetLanes.kt`); a client not built on it needs the same idea, if not the same numbers.

- **Two routes:** `LaneKind.Near` (the server's LAN listener) and `LaneKind.Far` (the paired
  base URL as it is: a public address, or the emulator's `http://10.0.2.2:47321`). Local first,
  always. A base URL that is the listener itself (`https://<one of the local addresses>:<lp>`) is
  not a route of its own: the round tries it as Local, with the pin, and logs the base URL as not
  tried ("the base URL is the local listener").
- **Where it looks for Local:** three sources, tried in parallel with short timeouts: the addresses
  from the latest snapshot, the addresses from the pairing link, and the phone's own hotspot
  subnet, probed on the port (a /24 at most). The first mutual-TLS handshake to succeed wins. If
  Local wins, the address keeps whichever port answered (the snapshot's `localNet.listenOn`, not
  just the pairing link's).
- **A probe round** tries both together, each with `GET /api/health` (an older server:
  `GET /v1/health`, see The legacy door): the local addresses through the pinned client (4 s each,
  on any network: Wi-Fi, a VPN, this phone's hotspot) and the base URL unchanged (8 s). A probe
  falls back to `GET /v1/health` only when `GET /api/health` answers 401 or 404. It picks Local the
  moment Local answers, and the base URL only after Local has failed. The exception is off the
  server's subnet (the phone's Wi-Fi address and the server's not in one IPv4 subnet): there, Local
  timing out doesn't keep the round waiting, so it picks whatever answered and moves to Local if
  Local answers later. If nothing answers at all, the attempt fails straight away and says what was
  tried.
- **Rounds run** at these times: before each attempt to connect (one already under way is joined,
  and one that settled less than 3 s ago with no failure since is reused); whenever the network
  changes (the default network, its kind, its addresses); when the server reports new addresses;
  and on a timer while not on Local and with local addresses worth trying. Inside the server's
  subnet the timer fires after 30 s, 1 minute, then every 2 minutes; elsewhere it fires after 2, 4,
  8, 16, then every 30 minutes; a network change or a new hotspot starts it over. So a reconnect
  after any failure tries Local first.
- **A route that fails in use** (the snapshot or the socket over it): until the next round begins,
  its work goes to the base URL. If the route fails again within 5 minutes of its previous failure,
  it goes behind the other route for 8 s, then 16, 32… up to 2 minutes. It keeps being tried during
  that time, and if nothing else answers it is still the one used. Failures are counted separately
  for every route. A Local that answers while the server refuses this phone's device certificate
  there is put after the other route for one minute. A 401 `certificate_needed` received after the
  certificate was requested on this connection is never read as an unpairing.
- **What the user sees:** the Link chip says "LAN" or "Paired", Settings draws the route as a
  chip, `Computer.over` is `"local"` or `"remote"`, and everything built from the base URL follows the
  route through `OpenLanes`.
- **The offline card**: when no route answered, the card says what the last round tried ("Your Mac
  doesn't answer on this Wi‑Fi", "Another device answers at your Mac's address"), labels each
  route with its result (`LOCAL  REFUSED`) and links to the **connection log** (`data/DialLog.kt`;
  Settings → Logs → Connection history). The log records the network seen in each round; each probe
  and its result (OK, refused, no answer, unreachable, no such name, another certificate…); the
  route chosen and why; the socket opening and closing (with its close code); and the waits.
  Memory holds the last 600 entries and disk the newest 250 (`files/connlog.jsonl`); debug builds
  also write them to logcat (`NebrioConn`). Copy puts the log on the clipboard as text. The log
  never contains a token, key or code: at most a host and port.
- **Tests:** on Android `DataPairingLinksTest`, `ServersTest`, the rules' `RouteChoice*Test` and the trust's `LanTrust*Test`; in the daemon
  `test/lan/` and `test/cli/pair.test.ts`.


## Types

Written in TypeScript's shape. `?` means the field may be absent; `| null` means it is there and may
be null. Times are epoch ms unless a comment says otherwise. The golden shapes are in
`protocol/fixtures/`.

### Snapshot

```ts
Snapshot = {
  computer: {                          // the server (the wire name stays)
    ref, handle, release, claudeRelease, workspacesBase,
    latestApk: {build, release} | null,    // the Android app this server offers (see The app update)
    power: Battery | null,                   // null when there's no battery (see Battery)
    browsing: {openBeyondWorkspaces: boolean},   // see Files, The setting
    upgrade: ServerUpdate,                      // the server updating itself (see The server's own update)
    tracing?: ServerDebug,                       // the server's debug log: on until when (see The server's debug log); absent from an older daemon
    timeZone: string,                                // the server's time zone (IANA, "Europe/Moscow")
    os?: "darwin" | "linux",             // the server's operating system; missing from an older daemon, which
                                               // means a Mac
    missingFeatures?: {[feature]: string}          // Mac-only features this server lacks, each with the sentence to
                                               // show: `power`, `showWindow` on Linux,
                                               // empty on a Mac (see Mac-only features)
  },
  allowance: Usage,
  chats: Session[],            // newest activity first
  supersededBy?: {[oldId: string]: string},   // sessions a rewind replaced and what they are now (see Rewind)
  permits: Approval[],
  workspaces: Project[],
  backends: Provider[],
  identity: Account,               // see Account
  localNet: {listenOn, ips: string[], certHash, hasDeviceCertificate: boolean} | null,
                                  // the LAN listener (see Local network); null when it's off
  claude?: {                      // Claude Code on this computer. Absent: an older daemon, where it always was
    present: boolean,           // found where it's installed (npm's, nvm's and Volta's places too), or its hooks are in
    release: string | null,
    hasAgentKit?: boolean,                // whether Claude Code's SDK is among the daemon's packages
                                  // (see Claude Code's SDK); missing from an older daemon, which always
                                  // had it
    asJobs?: boolean,             // sessions live in `claude agents` (settings.claudeAgents, see Session menu);
                                  // absent: an older daemon
    loginContinue?: boolean,      // sessions the lost login stopped carry on by themselves once it's back
                                  // (settings.loginContinue, see After signing in again); absent: an older daemon
    startMode?: string,           // what a client's New session form opens on for Claude Code here: "default",
                                  // "acceptEdits", "plan" or "auto", from its own settings.json (see "What a form
                                  // opens on", under POST /api/claude-engine); absent: an older daemon
    upgrade?: AgentUpdateNotice | null   // a newer Claude Code the last check found (see Updating an agent);
                                  // null: none known; absent: an older daemon
  },
  codex?: Codex | null            // Codex as a second agent (see Codex); null when it isn't installed here;
                                  // missing from an older daemon
}
```

### Session

```ts
Session = {
  ref: string,                 // Claude Code's session id (a uuid); for a Codex session, its thread's id
                              // (uuid v7)
  engine?: "codex",            // marks an OpenAI Codex session (see Codex); missing on Claude Code's
  movedFrom?: string,      // when this conversation changed agent: movedFrom is the session it
  movedTo?: string,        // came from, movedTo the one it went on in (see Switching agents);
                           // both missing on every other session
  isolation?: {network: "internet" | "lan", directories: {location: string, isWritable: boolean}[],
               startedBy?: string},
                           // a session that runs in a container (see Isolated sessions): its network and
                           // folders, the project folder first; missing on every other session. startedBy: the
                           // ref of the session that started it (see From the server's command); absent when
                           // unknown, never null or empty
  heading: string,              // the custom title, else the AI title, else the first prompt; keys masked
                              // (see Reading transcripts)
  workFolder: string,
  workspaceName: string,        // "Home" for the home folder itself; otherwise the folder's name
  startedIn: "this_app" | "tty",
  condition: "launching" | "busy" | "your_turn" | "resting" | "broke" | "over",
  backendRef: string,
  llm: string | null,       // the model in use now (see A session's model): the id of its latest
                              // reply, a /model since then, the status line's (with "[1m]" on the 1M
                              // window), or before the first reply the one asked for ("opus"); null
                              // until one is known
  depth: string | null,      // Claude Code's reasoning effort ("low" … "max", see A session's effort): its status
                              // line's, else what it was started with or last set to from a client; null when
                              // not known yet (its own default) and for Codex
  askMode: "default" | "acceptEdits" | "plan" | "bypassPermissions" | "auto" | "dontAsk"
                | "read-only" | "workspace-write",
                              // dontAsk: runs only what's allowed, skips everything else without asking;
                              // read-only and workspace-write: the sandbox of a Codex session
                              // (see Codex)
  canOpenFolder: boolean,         // whether a client can browse its folder now (see Files): it is inside the
                              // projects folder, or in the home folder while Browse outside projects is
                              // on; false for a folder that no longer exists. It follows the setting as
                              // it changes. The Android app shows the Folder button and file links only
                              // when it's true.
  beyondWorkspaces: boolean,   // true when its folder lies outside the projects folder but inside the
                              // home folder and isn't a key place, so Browse outside projects opens it
                              // (whether that's on at the moment or not)
  canSkipAsking: boolean,   // it can switch to "bypassPermissions": always, for a session the daemon
                              // runs; in a shared terminal only if Claude Code was started with bypass
                              // allowed (--allow-dangerously-skip-permissions,
                              // --dangerously-skip-permissions or --permission-mode bypassPermissions);
                              // true while in bypass. A session a client starts in a terminal always
                              // allows it.
  madeTime: number,          // epoch ms
  recentTime: number,     // epoch ms
  roundLaunchTime: number | null,  // epoch ms: when it went into its turn (from resting, broke or over to launching,
                              // busy or your_turn), as the daemon saw it; null out of a turn ("resting",
                              // "broke", "over", and a session whose agents alone work). Kept through a stop
                              // for the owner's answer. A session the daemon first sees busy (as after a daemon
                              // restart) counts from Claude Code's registry stamp, statusUpdatedAt, else from
                              // then; a stamp no later than the end of the session's last turn is the old
                              // turn's, and the clock counts from then instead. The session sheet's "This turn" and Home's Working card's "for 12 min";
                              // absent: an older daemon
  round?: {                    // what the status bar's opened panel says of the turn under way (the Android app,
                              // PanelModel.kt, barDetails); only in a turn, absent otherwise and from an older daemon
    waitedMs: number,         // the stops for the owner's answer so far in this turn, ended ones. Claude Code's
                              // spinner doesn't count them, roundLaunchTime does. The turn's time as the terminal says
                              // it: now - roundLaunchTime - waitedMs - (now - waitingSince, if a stop goes on)
    waitingSince: number | null,  // epoch ms: the stop going on (condition your_turn); the clock stands still meanwhile
    units: number | null,    // what the main agent has written this turn, as the spinner's "↓ 2.9k tokens": each
                              // reply's output tokens from the transcript, the same on an SDK session; a shared
                              // terminal's spinner, read off the screen, where that's ahead (a reply being written,
                              // whose tokens the transcript doesn't have yet; so rounded as the screen shows it, "2.9k"
                              // is 2900; one reading in 5 seconds at most); Codex's own count less where the turn began.
                              // A prompt taken in mid-turn goes on counting, one with a turn of its own starts from 0,
                              // both as the spinner does. Null until there's one
    currentTool: null | {            // the tool call it's on, the newest started of those running; null between calls.
                              // A call in the background isn't one (the session sheet's Agents tab has those)
      function: string,           // "Bash", "Edit"
      invocation: string | null, // its command whole, lines and all, masked (normalize.ts, maskSecrets), at most 2,000
                              // characters as tool events keep it; null for a tool with none (activity says that one)
      launchTime: number,      // epoch ms: when it really started (PreToolUse), else when it was logged
      inFlight: number         // how many commands run at once, this one too: started and not finished. Claude Code
                              // runs some of one reply in turn (those not read-only, measured on 2.1.317): those not
                              // started aren't counted, though its own row counts all of a run, finished ones too
    }
  },                          // Changes at most as often as tool calls and replies do, so no broadcast per spinner frame
  latestWords: string | null,    // the assistant's latest text, cut to 200 characters
  busyWith: string | null,    // what it is doing at the moment, for example "Bash: ./gradlew build"
  verb?: string,              // Claude Code's own working word for this turn, without its "…" ("Pondering", or one of the
                              // owner's spinnerVerbs, words and all): what its terminal's spinner shows, else one picked
                              // for the turn from the server's list (see Working words). Only in a turn; absent otherwise,
                              // when there's none, for Codex, and from an older daemon. Clients show it with "…" where
                              // they'd say "Thinking"; an older client ignores it
  todo: null | {ongoing: string | null, finishedCount: number, count: number},
                              // Claude's to-do list in short (the list GET …/checklist returns, see Session usage,
                              // the to-do list and Rewind): the item in progress as it reads while under way
                              // ("Running the tests"; its text without one; at most 120 characters; null when
                              // none is), how many are completed, and how many there are. Worked out again
                              // after each TodoWrite, TaskCreate or TaskUpdate event; null when Claude made no
                              // list. Home's Working card says "Running the tests 3/7" with it. Absent: an
                              // older daemon
  openPermitRefs: string[],
  pausedAway: boolean,    // Codex only: denied by itself after 10 min, so show the Continue button.
                              // Never set for Claude Code, whose ask goes back to its terminal instead
                              // (see Approvals).
  blockedCalls: number,       // calls refused without the owner, not yet retried or dismissed (see Blocked calls)
  runsAsJob?: string,          // a `claude agents` job's id (settings.claudeAgents, see Session menu); absent otherwise
  engineBusy?: boolean,     // with runsAsJob: its process runs (Claude Code's registry has it), idle or not;
                              // false for a job that's done or stopped; absent from an older daemon
  engineOutdated?: {tally, present},  // a `claude agents` job whose process runs an older Claude Code than the one
                              // installed ("2.1.312", "2.1.314"): `version` in its registry entry against the file
                              // `claude` resolves to (versions/<version>; else `claude --version`, once per install).
                              // Absent otherwise and for a job with no process. Restart: see Session menu
  reviewPrCount?: number,     // a `claude agents` job in Claude Code's own "Ready for review": how many of its open
                              // pull requests want the owner (1 or more; see Session menu, "Ready for review").
                              // Absent otherwise and from an older daemon. Never a title or address
  died?: {cause: string | null},  // a `claude agents` job Claude Code marked failed: it died, with why in its
                              // words (null when it doesn't say). Until it works again or is deleted; absent
                              // otherwise and from an older daemon. Home's Completed card says it (see Session
                              // menu, "A job that died")
  inquiry?: string | null,   // a `claude agents` job that ended its turn asking the owner something in words (no
                              // dialog: its input box is open): what it asks, as `claude agents` says it. The
                              // reply is a prompt like any other. Null otherwise; absent from an older daemon
  inquiryWords?: string,      // while it waits on that reply and nothing else (no approval, no dialog; not a
                              // sign-in): Claude's question, whole, from its last words: in the last paragraph
                              // that asks something, the sentences from the first that asks to the last, markdown's
                              // marks off; with none that asks, the last paragraph; at most 1,000 characters
                              // (`daemon/src/question-words.ts`). Without Claude's words read, from its last line
                              // when that wasn't cut, else `inquiry`. Absent otherwise and from an older daemon.
                              // A client says "Waiting for your reply" with it in place of "Waiting for you" (see
                              // Approvals, "Settled elsewhere")
  contextUsedPercent: number | null,
  dollars: number | null,
  upcoming: [{ref, content, documents?: Attachment[], moment, sendRef: string | null}],
                              // prompts waiting for Claude to take them, oldest first: Claude Code's own
                              // queue (typed while it works) or an SDK session's. text: at most 300
                              // characters (then "…"), files kept apart, pasted text in place of its
                              // tags, a "!" line from a client with its "!". sendRef: the client send
                              // it came from; null when it was typed in the terminal.
  waitingCount: number,             // the same as upcoming.length
  upcomingEdit?: true,           // one entry of `upcoming` can be removed or taken out to edit (see Taking a prompt
                              // out of the queue); absent from an older server, and for a terminal whose holder
                              // started before it could
  removeLeavesOpen?: true,    // open in a terminal Nebrio doesn't hold (a live `claude` in a terminal, no
                              // shared terminal, no job, not Codex): Remove from list (DELETE) takes it to
                              // History and leaves that terminal and its claude running (see Session menu).
                              // Absent otherwise, and from an older server, which refuses with 409 tty_showing
  parked?: [{ref, content, documents?: Attachment[], moment, sendRef: string | null, openForChange?: true}],
                              // prompts held until Claude Code's input box is back, oldest first
                              // (see Held prompts); text whole, files apart; editing: the owner has it open
                              // to change, and nothing sends it; absent when none. A waiting rename isn't one
  pendingHeading?: string,    // the name a rename waits to give it once Claude Code's prompt is free (see Session
                              // menu); absent when none waits, and from an older daemon
  tty: {ref, computerCols: number, handsetCols: number, unqueue?: true} | null,  // its shared terminal; mac, phone: how many have it open on
                              // the server (`nb`) and on phones; unqueue: its holder can take the queue out
  shellsRunning?: number,     // background commands it has running now, Monitors among them (see Background
                              // commands); absent while none, and from an older server
  monitorsRunning?: number,   // how many of those are Monitors holding it in Working (see Background commands);
                              // absent while none, and from an older server. A list's mark for plain shells is
                              // shellsRunning - monitorsRunning
  busyWorkerCount: number,      // the count of running agents that its main agent started
                                // (see Agents and workflows). With condition it makes the one working rule
                                // every client uses (the Android app's Session.busy): working when
                                // condition is busy or launching, or busyWorkerCount > 0, or
                                // monitorsRunning > 0; your_turn outranks it.
  heldUp: null | {           // what stops Claude replying in this session now (see Account); cleared
                              // by a real reply
    cause: "cap_hit" | "llm_capped" | "credit_out" | "signed_out" | "plan_absent" | "paused_now" | "backend" | "signed_in",
                                  // signed_in: the login that stopped it is back and it waits for Continue
                                  // (see After signing in again); only with pickUp.condition "due"
    content: string,             // Claude Code's line without request ids, 200 characters at most
    refillTime: number | null,  // epoch ms
    wakeTime: number | null, // when it carries on by itself: pickUp.moment while pickUp.condition is
                             // "scheduled"; null otherwise
    pickUp?: null | Resume    // only for the limit, model and provider kinds: whether it carries on by
                              // itself (see Auto-continue)
  },
  closedBy: null | "computer_restart",  // the cause, when it ended without anyone ending it: the server
                                        // restarted or shut down while it was open (see After a restart of the
                                        // Mac); null in any other case, and whenever state isn't "over"
  loginScreen?: boolean,      // its terminal shows Claude Code's own sign-in (see Signing in again); true only while it does.
                              // Says nothing else: the address and the code are never on a session
  dialog: null | {              // set while its terminal shows a menu or dialog where the input box
                                // would be (none while an approval is open). Never `/mcp`'s own list,
                                // server page or tools, which the person opened there: no menu in that
                                // case. Every string inside has been through the secret masking
                                // (`maskSecrets`, `•••`) except `permission.invocation`, which is whole,
                                // as an approval's input is; its `ref` is the
                                // screen's own, unmasked.
    ref,                       // a hash of the title and the option labels; answers refer to it
    heading: string | null,
    mainText: string[],
    alternatives: [{caption, subline: string | null, selected: boolean,
               ticked?: boolean}],  // a checklist's row: its box ticked ("[✔]") or not ("[ ]") on the screen.
                              // Only on those rows; absent from an older daemon (POST /api/chats/{chat}/dialog, "Checklists")
    caret: number,           // the option that pressing Enter would pick at this point
    appearTime?: number,         // epoch ms this showing came up on the session, the same while it stays; a
                              // menu that goes and comes back, even with the same words, gets a new one.
                              // A notification's answer sends it back (POST /api/chats/{chat}/dialog); absent
                              // from an older daemon
    submit: number | null,    // a checklist's submit item ("Enable selected", "Submit", "Next"): its place in
                              // options, the rest of whose rows have `ticked`; null on any other menu, absent
                              // from an older daemon
    beyondShown: boolean,            // there is more than the screen shows, to scroll to
    backOut: boolean,          // Esc closes it
    alternate: null | {submitKey, field, caption},  // the footer's other way to choose ("s to use this session only")
    permission: null | {      // Claude Code's own permission dialog (see Approvals, "In the terminal")
      function: string | null,    // its title: "Bash command", "Edit file"
      invocation: string | null, // what it would run or change, between its dashed rules, whole and never masked: a
                              // client masks it wherever it can't show it whole, and offers Allow only beside it whole.
                              // The session's `busyWith` for the dialog is masked
      inquiry: string,       // "Do you want to proceed?"; options start with Yes and have a No
      because: Why | null         // why it asked: the reason the dialog prints, else (a Bash dialog) the
                              // daemon's reading of the rules; null when neither says (see Approvals,
                              // "Why it asked"); absent from an older daemon
    },
    pages: null | {           // AskUserQuestion's form asking several questions (an ask handed back to the
                              // terminal): its tab row "←  ☐ Versioning  ☒ First version  ✔ Submit  →",
                              // not the title (the question under it is); absent from an older daemon
      captions: string[],       // each question's header as the row shows it (cut with "…" when narrow)
      repliedTo: boolean[]     // ☒: it has an answer. Submit is the tab after the last; which is open
                              // shows only in colour, so it isn't said
    }
  }
}
```

### Event

```ts
Event =
  | {ref, category: "user", stamp, content,
       documents?: Attachment[],       // attached on a client, apart from the text
       slashCall?: Command,          // for a slash or "!" command; the typed form stays in text
       sendRef?: string}          // if the daemon knows, the client send it came from
  | {ref, category: "assistant", stamp, content, stillComing: boolean}
  | {ref, category: "reasoning", stamp, letterCount}
  | {ref, category: "call", stamp, callRef, handle,
       gist,                    // an MCP call's summary is its argument (Reading transcripts)
       toolArgs: object,              // trimmed
       progress: "in_flight" | "finished" | "broke",
       printout: string | null,      // cut to its last 64 KB
       exitStatus: number | null, tookMs: number | null,
       patch: Diff | null,
       location: string | null,        // the file the tool read or wrote
       graph?: Chart}              // Claude Code's chart tool only, once drawn (Reading transcripts, "Charts");
                                   // absent from an older daemon and on every other tool
  | {ref, category: "permit", stamp, permitRef, gist, settledAs: null | "grant" | "refuse" | "timed_out" | "tty"}
  | {ref, category: "outcome_text", stamp, success, tookMs, dollars, rounds, trouble: string | null}
  | {ref, category: "heads_up", stamp, content, mood: "plain" | "alert" | "broke",
       slashCall?: string,           // on a command's output: the id of that command's user event
       notDelivered?: Unsent,            // prompts that were queued, then left the queue without reaching Claude
       holdup?: string,           // the kind of API error that stopped Claude, named as Session.heldUp
                                  // names it (see Account)
       haltedBy?: "person" | "other_chat" | "claude_code" | "unclear"}
                                  // only on a stopped turn's line: who stopped it (see Stopped turns)
```

### Chart

```ts
Chart = {
  shape: "line" | "columns" | "bars" | "sparks" | "share",
  heading: string | null,       // masked as titles are, at most 120 characters
  measure: string | null,        // "ms", "%", "$", "req/s": what the values are in, at most 16 characters
  across: string,                  // the name of the column along the chart
  captions: string[],           // along the chart (times as written, or names), 1 to 400, masked, at most 80 characters each
  timestamps: number[] | null,     // each label's time (epoch ms) for line, columns and sparks over times; else null
  series: [{handle: string, readings: (number | null)[]}],   // one value per label; null where a series has none
  stacked: boolean,           // columns whose values add (combine "sum"), drawn one on another
  ratioScale: boolean,               // a line on a log scale (values at or below zero are null)
  highlights: [{moment: number, caption: string | null}],   // events on a chart over time: at is a label's index
  remainder: number | null,        // share: the parts left out, summed (drawn as one more part, "remainder")
  leftOut: number             // series, bars or parts not drawn (the largest are kept, largest first)
}
```

A client draws a chart it can read under the call's tool row, and shows the plain row for a `shape`
it doesn't know or a chart that doesn't hold together (no labels, a series whose values aren't one
per label).

### Command

```ts
Command = {
  handle: string,         // "/effort", "/telegram:access"; "!" for a shell command
  arguments: string,         // "ultracode"; "" when there are none; for "!" the command line
  category: "local" | "words_sent" | "ability" | "shell_command"   // in that order: one of Claude Code's own; a prompt or plugin command; a
                                                // skill; "!" mode
}
```

### Unsent

```ts
Unsent = {
  cause: "handed_back" | "discarded",   // returned: put back in the terminal's input box; dropped: cleared,
                                    // refused by a hook, or dropped by a Stop in an SDK session
  drafts: [{content, sendRef: string | null}]   // text as chat.upcoming has it, without its @-mentions
}
```

### Diff

```ts
Diff = {
  location, linesIn, linesOut,
  chunks: [{beforeFrom, beforeLength, afterFrom, afterLength, textRows: string[]}]   // every line begins with " ", "+" or "-"
}
```

### Approval

```ts
Approval = {
  ref, chatRef, madeTime,
  lapseTime: number | null,   // madeTime + 10 min, when it leaves the client for nobody answering
                              // (see Approvals); null: never (it waits)
  autoDeny: boolean,          // at lapseTime Nebrio says no (Codex): only then
                              // does a client count down to it
  category: "call" | "inquiry" | "proposal",
  function, gist,          // for example "Bash: git push origin main"
  toolArgs: object,              // the tool's input, trimmed
  cause: string | null,      // Claude Code's reason for asking
  canRemember: boolean,
  alwaysRules: string[],      // the allow rules in Claude Code's suggestion for Always, as a settings
                              // file writes them ("Bash(npm test *)"); [] when it holds none (a mode,
                              // a folder) or there's no Always
  alwaysScope: "session" | "project" | "everywhere" | null,
                              // where Claude Code's suggestion puts them (localSettings and
                              // projectSettings are "project", userSettings "everywhere")
  because: Why | null,            // why it asked (see Approvals, "Why it asked"); null for a question, a
                              // plan, Codex, or when the rules couldn't be read; absent from an older daemon
  canForChat: boolean,        // for WebFetch, WebSearch, Read, Glob, Grep and LS: "all this session" is
                              // offered
  inquiries: Question[] | null,   // for kind "inquiry" (AskUserQuestion)
  proposal: string | null,        // for kind "proposal" (ExitPlanMode's markdown)
  workerRef: string | null,     // set when the one asking is an agent the main agent started, not the main
                              // agent
  workerCaption: string | null   // that agent's name ("Review the parser", "survey:agents")
}
```

### Question

```ts
Question = { inquiry, chip, pickMany, alternatives: [{caption, about}] }
```

### ApprovalAnswer

```ts
ApprovalAnswer =
  | {verdict: "grant" | "refuse" | "remember" | "chat", sentence?: string}
  | {verdict: "remember", reach: "session" | "project" | "everywhere", policies?: string[]}
                              // where the rule goes and, edited, the rules (1 to 20, "Tool" or
                              // "Tool(pattern)", 2000 characters each); no rules: Claude Code's.
                              // No scope: Claude Code's suggestion as it is (see Approvals)
  | {verdict: "grant", responses: {[questionText]: string}}
                              // labels; multi-select joined by ", " (a label with ", " or a quote in it
                              // JSON-quoted, as Claude Code joins them); the Android app sends one for
                              // every question (Claude Code would take fewer)
```

### Usage

```ts
Usage = {
  shortWindow: Window | null,
  weeklyWindow: Window | null,    // shortWindow null with weeklyWindow set: Claude Code reports no 5-hour window (a plan
                              // without one, such as Max); clients show no 5-hour window then (see "No 5-hour
                              // window" under Per-model weeks). Both null: nothing read yet
  perLlm: ModelWindow[],      // from /usage: the separate weeks some models have (Fable, Sonnet); []
                              // when there are none or they weren't read; missing from an older daemon
                              // (see Per-model weeks)
  perModelSeenTime?: number | null,   // when models were last read
  perModelOld?: boolean,      // the last look failed to read them, so these are the last good ones
  sampler?: {success: boolean, beganTime: number | null},
                              // ok is false once 3 looks in a row failed to read /usage, and `beganTime`
                              // is the first of those (clients say "per-model weeks not read since
                              // 14:05"); true again after the next good look
  pace?: Rate | null,         // the spending rate, present only while a subscription session or its
                              // agents are working (a session on another provider doesn't use these
                              // windows); null otherwise; missing from an older daemon. The Android app
                              // reads it but shows nothing from it at present.
  comesFrom: "from_anthropic" | "nothing" | "outdated",
                              // "outdated": signed out, no plan, or on hold (Account): the last numbers
                              // known, not carried into new windows (the status line stops reporting
                              // limits then)
  seenTime: number | null   // source and seenTime belong to the official readings (status lines, and
                            // the usage probe's look at /usage: see Per-model weeks); models have a
                            // source of their own
}
```

### Window

```ts
Window = { percentUsed: number, refillTime: number }   // pct from 0 to 100; refillTime in epoch ms
```

### Rate

```ts
Rate = {
  shortWindow: number | null,    // %/min: a least-squares line through roughly the last 10 minutes of
                              // official readings (status lines, and the usage probe's, every 2 minutes
                              // while something works); null with fewer than 3 readings or less than 4
                              // minutes of them; 0 when nothing moves. Rounded to 0.01 so that it
                              // doesn't change every few seconds.
  weeklyWindow: number | null,    // the same, over roughly the last 30 minutes (at least 12 minutes of
                              // readings)
  isBusy: boolean            // always true, since a Rate only exists then
}
// the history starts over at a window's reset, and leaves out the forced
// 100% of a limit Claude Code hit (daemon/src/usage-rate.ts)
```

A reading of now, with no time to the limit: an older daemon also sends `fiveHourEtaMs`,
`sevenDayEtaMs`, `fiveHourLimitAt` and `sevenDayLimitAt`, which a client ignores.

### ModelWindow

```ts
ModelWindow = {
  caption: string,              // "Fable", "Sonnet": the name inside "Current week (…)", minus " only"
  percentUsed: number,                // 0..100, a whole number (Claude Code rounds it down)
  refillTime: number | null     // epoch ms, to the minute; null if the screen didn't give one
}
```

### Project

```ts
Project = { location, handle, recentTime: number | null, chatCount }
```

### Listing

```ts
Listing = {
  location,                       // the folder's real path
  listing: FileEntry[],       // folders first, then files, each by name; 2,000 at most
  cutShort: boolean,         // the folder holds over 2,000: "2,000 of 51,234. Open a subfolder."
  count: number               // the number of entries in the folder (not counting .DS_Store)
}
```

### FileEntry

```ts
FileEntry = {
  handle, location,
  category: "directory" | "document",       // a link to a folder counts as "directory"
  byteCount, modifiedTime,
  mediaType: string | null,        // from its extension; one with no extension from its first bytes (text,
                              // otherwise application/octet-stream)
  guardedBy?: "private" | "beyond" | "directory"
                              // shown in the listing but can't be opened: a file holding keys (.env,
                              // credentials.json, *.key, *.pem…), a link leading outside the folders a
                              // client may open, or a key place (~/.ssh, ~/Library/Keychains…) or a
                              // folder of keys (see Files)
}
```

### Provider

```ts
Provider = {
  ref, handle,
  category: "anthropic" | "openrouter" | "self_hosted",
  endpoint: string | null,
  secretStored: boolean,
  llms: {main?: string, opus?: string, sonnet?: string, haiku?: string},
  shipped: boolean,
  standing: null | {            // its trouble, until it replies again or is edited ("capped" also ends at
                                // its reset, or else 3 hours later, which is never shown;
                                // "unreachable_now" after 10 minutes); always null for the built-in
                                // provider (its trouble is the Account's). Clients show a state they don't
                                // know in a generic way.
    condition: "credit_out" | "key_refused" | "capped" | "unreachable_now",
    content, beganTime,
    refillTime: number | null,  // only for "capped", and only if the provider said
    spendCap: boolean           // "credit_out" because of a cap someone set (the key's limit, a budget),
                                // rather than the account's balance
  },
  credit: null | Balance,    // OpenRouter only (see Providers)
}
```

### Balance

```ts
Balance = {
  leftOver: number | null,   // how many USD remain under the key's cap or budget; null for a key
                              // without a cap (the account's own balance can't be read with it)
  spentToday: number | null,   // today's spending (UTC), in USD
  freeRemaining: number | null,    // requests to ":free" models left today,
  freeCap: number | null,   // out of this many
  verifiedTime: number,          // time of the reading, in epoch ms
  trouble: null | "key_refused" | "no_route"   // the last read failed; the numbers are the last good ones
}
```

### ProviderInput

```ts
ProviderInput = {
  handle,                       // trimmed, 40 characters at most, made unique (" 2")
  category,
  endpoint?,
  secretKey?,                    // left out or "" means keep the current one (at the same host)
  llms,
}
```

### ProviderCheck

```ts
ProviderCheck = {
  condition: "fine" | "key_refused" | "credit_out" | "capped" | "nothing_there" | "no_route",
  content,                       // in words: "Key works. $4.20 left.", "Key works. 12 models.",
                              // "Gateway refused this key.", "Nothing answers at this address."
  llms: string[] | null,    // a custom provider's /v1/models ids (50 at most), when "fine"
  credit: Balance | null,    // OpenRouter's, when it was read
  verifiedTime
}
```

### ModelList

```ts
ModelList = {
  backendRef,
  comesFrom: "claude" | "stock" | "openrouter" | "config_file",
  llms: ModelOption[],
  verifiedTime: number | null,
  trouble: null | "no_route",
  setDefault?: {setTo, llm: string | null, handle} | null  // the subscription's only: the default the owner set
                              // in Claude Code's settings (see Models); null: none set. Newer servers only
}
```

### ModelOption

```ts
ModelOption = {
  setTo: string | null,       // what NewSession.llm takes: null is the provider's default (no --model), else an
                              // alias (opus, fable) or an id (claude-opus-4-8, openai/gpt-5)
  handle,
  llm: string | null,       // the id it runs, when known
  about: string | null,
  windowTokens: number | null,     // its context window, in tokens
  cost: {promptRate, replyRate} | null,   // dollars per million tokens, in and out (only from OpenRouter's
                                   // catalogue)
  earlierVersions: boolean,             // an earlier version, listed after the current ones
  seat: "default" | "opus" | "sonnet" | "haiku" | null   // the provider's setting that names it
}
```

### NewSession

```ts
NewSession = {
  workspacePath?: string,
  createWorkspace?: {handle, isRepo?: boolean},   // created under the projects folder; git defaults to true
  prompt: string,             // may be empty with attachments
  backendRef?: string,        // Codex: ignored
  llm?: string,             // a ModelOption.setTo (see Models); Codex: a CodexModel.setTo
  askMode?: string,    // Codex: read-only (the default) or workspace-write
  uploads?: string[],     // at most 10
  engine?: "claude" | "codex", // see Codex
  depth?: string,            // Claude Code: low, medium, high, xhigh or max (--effort; none: its own default;
                              // 400 depth_unknown). Codex: one of the model's
  sendRef?: string,          // the first send's name
  trustWorkspace?: string,   // Yes to Claude Code's trust question (409 folder_untrusted): the session's own folder,
                              // trusted first. Only with confirmRun: true (see A folder Claude Code hasn't trusted)
  confirmRun?: boolean,      // the client's one-tap confirm for trustWorkspace
  isIsolated?: boolean,      // run it in a container (see Isolated sessions); only with settings.isolated on
  isolatedNetwork?: "internet" | "lan",                 // isolated only; absent: internet. lan only while the
                              // server's isolatedLocalNetwork is on (else 403 isolated_network_off)
  isolatedFolders?: {location: string, isWritable?: boolean}[],  // isolated only: extra folders, read-only
                              // unless isWritable is true; at most 8
  confirmIsolated?: boolean  // isolated only: the client's one-tap confirm, exactly true
}
```

### Attachment

```ts
Attachment = { location: string, handle: string, mediaType: string | null, byteCount: number }
```

### Agent

```ts
Agent = {
  ref,                         // "a" and then 16 hex digits
  chatRef,
  callRef: string | null,   // which Agent call started it, found among the session's events or in
                            // the transcript belonging to parentWorkerRef
  parentWorkerRef: string | null,
  pipelineRef: string | null,  // the workflow run that it is part of, along with its phase there
  stage: string | null,
  caption: string,              // such as "Review the parser", or for a workflow's agents "survey:agents"
  variety: string,               // "Explore", "general-purpose", "workflow-subagent", "fork"…
  llm: string | null,
  detached: boolean,
  progress: "in_flight" | "finished" | "broke" | "halted",
  busyWith: string | null,    // while it runs: "Bash: ./gradlew build"
  launchTime: number,          // epoch ms
  closeTime: number | null,     // epoch ms
  recentTime: number,     // epoch ms
  units: number | null,      // as Claude Code counts them (Agents and workflows, "Tokens"); null before its first reply
  callCount: number | null,
  finalWords: string | null       // its report, 600 characters at most, keys masked
}
```

### Shell

A background command. Rules: see Background commands.

```ts
Shell = {
  ref: string,                 // Claude Code's task id ("b…")
  chatRef: string,
  callRef: string | null,   // the call that started it, when one is known
  category: "process" | "monitor",
  invocation: string | null,     // its first line, masked as a tool row is, 300 characters at most
  about: string | null, // what the call says it's for, masked
  progress: "in_flight" | "finished" | "broke" | "halted" | "unclear",  // unknown: nothing says any more whether it runs
  launchTime: number,          // first seen, when no call says
  closeTime: number | null,     // null while running, and while unknown
  exitStatus: number | null     // when Claude Code or its file said one
}
```

A client treats a status it doesn't know as `unclear`.

### Workflow

```ts
Workflow = {
  ref,                         // the run id, "wf_…"
  chatRef,
  callRef: string | null,
  backgroundRef: string | null,
  handle: string,               // meta.handle, from its script
  gist: string | null,
  progress: "in_flight" | "finished" | "broke" | "halted",
  stages: [{heading, subline: string | null}],   // the phases its script declares, then any its agents name
  workerCount: number, finishedCount: number, brokeCount: number,
  launchTime: number, closeTime: number | null,
  units: number | null, callCount: number | null
}
```

### BlockedCall

```ts
BlockedCall = {
  ref, chatRef,
  function: string,               // "Bash", "Edit", "WebFetch", an MCP tool's full name
  aim: string,             // what it would touch: the command, the file, the address, the query
                              // (another tool's input as JSON, 300 characters); keys masked as titles are
  toolArgs: object,              // its input as the chat's tool event has it, keys masked
  cause: "auto_mode" | "owner_gone",
  because: string | null,         // the classifier's reason, at most 200 characters
  moment: number,                 // epoch ms, the newest refusal
  callRef: string | null
}
```

### Aside

```ts
Aside = {
  ref, inquiry: string,
  condition: "thinking_it_over" | "replied" | "broke" | "unseen",
                              // unseen: no answer could be read (the panel never showed with this question in
                              // 4 minutes, the terminal went, or it showed another session); a client says to
                              // open the terminal
  explanation: string | null,      // answered: the panel's text, the terminal's line breaks inside paragraphs joined back
  trouble: string | null,       // failed: Claude Code's own words ("Rate limited")
  clipped: boolean,           // the answer filled the panel, so it may go on past what the screen showed: the
                              // terminal has it all
  posedTime: number, moment: number
}
```

### RuleFile

```ts
RuleFile = {
  comesFrom: "org_policy" | "chat" | "local" | "project" | "user",
  location: string | null,
  condition: "fine" | "absent" | "cannot_read" | "unusable" | "too_big",
                              // invalid: not JSON, or not an object; too_big: over 512 KB, not read;
                              // unreadable: not a regular file, or no permission. Only an ok source has rules
  permitList: string[], checkFirst: string[], refuseList: string[],
                              // permissions.allow|ask|deny as written; strings only, 200 a list, 300 characters
                              // a rule (longer ones end in "…")
  defaultMode: string | null, // permissions.defaultMode, a bare word only
  additionalDirectories: string[],   // 50 at most
  clipped: boolean            // something above was left out or cut
}
```

### ServerDebug

```ts
ServerDebug = {
  engaged: boolean,
  endTime: number | null,   // epoch ms it turns itself off; null while off
}
```

### ServerUpdate

```ts
ServerUpdate = {
  automatic: boolean,                 // the setting
  present: boolean,            // this install can update itself…
  cause: string | null,         // …else why not, a sentence to show ("Installed from a checkout: …")
  condition: "resting" | "setting_up",  // an older daemon may say "waiting"; a client reads a state it doesn't know as idle
  aim: string | null,         // the release's tag while installing
  previous: {startPoint, toward, moment} | null,   // the last update it installed by itself (versions, epoch ms)
  failure: {                     // the last try failed and the server still runs the older version; null otherwise,
    marker: string,                 //   while installing and with the setting off; absent from an older daemon
    because: string | null,          //   a sentence, no full stop
    moment: number | null,           //   epoch ms
    remedy: number | null,         //   epoch ms of the next try; null: not again
  } | null,
}
```

### SearchHit

```ts
SearchHit = {
  ref: string,            // the session's id, as in the snapshot
  snippet: string,       // about 120 characters of the message with the first hit, whitespace squeezed,
                         // "…" where it was cut; plain text, never HTML
  highlights: {begin: number, finish: number}[],  // the words in `snippet`: UTF-16 offsets, end exclusive, in order
  speaker: "user" | "assistant",             // who wrote that message
  hitCount: number,       // how often the words occur in the conversation, all of them counted
}
```

### Account (Snapshot.account)

This says whether Claude can reply on this server and, if it can't, why. There is one `Account`, for
the built-in provider (the owner's Claude login); the trouble of any other provider belongs to that
provider (`Provider.standing`). See Account in Behaviours.

```ts
Account = {
  condition: "fine" | "capped" | "credit_out" | "signed_out" | "plan_absent" | "paused_now" | "unclear",
                                // `unclear` is reserved; the daemon doesn't send it yet
  backendRef: "anthropic",
  tier: string | null,          // `claude auth status`'s subscriptionType in lowercase when known: "pro", "max", "team",
                                // "enterprise", or any other name Claude Code gives
  cap: null | {
    bucket: "short_window" | "weekly_window" | "llm_window" | "prepaid",
    caption: string,              // Claude Code's own words: "session limit", "weekly limit", "Opus limit"
    refillTime: number | null,    // epoch ms
    wakeTime: number | null,  // the time Claude Code resumes on its own
                                // ("continuing automatically at 2am")
    onCredits: boolean       // over the limit and on usage credits: Claude goes on, paid
  },
  cause: null | "lapsed" | "withdrawn" | "signed_out" | "turned_down" | "over" | "trial_over" | "lowered"
        | "org_blocked" | "credit_spent" | "spend_limit" | "prepaid_credit",
                                // `lowered` is reserved; the daemon doesn't send it yet
  content: string | null,          // Claude Code's line, 200 characters at most, request ids removed; null
                                // when a check found it
  beganTime: number | null,         // start of this episode, in epoch ms
  chatRef: string | null,     // the first session to run into it
  verifiedTime: number | null,     // the latest `claude auth status`
  accessLapseTime?: number | null,
                                // when the stored claude.ai sign-in ends (epoch ms): `claude auth status --json`'s
                                // `accessLapseTime` (Claude Code 2.1.318 and later, an ISO date), read at each check.
                                // null: none known (signed out, an API key, a long-lived token, another provider,
                                // an older Claude Code); absent: an older daemon. Claude Code itself says the
                                // sign-in may end up to 3 days before it. See "When the sign-in ends", below
  signinFlow: null | { condition: "launching" | "code_awaited" | "wrapping_up" | "broke",
                  link: string | null, place: "handset" | "computer", signinWay: "plan_signin" | "console",
                  trouble: string | null }
}
```

### Resume

`Session.heldUp.pickUp`: whether a session a limit stopped will carry on by itself. See Auto-continue.

```ts
Resume = {
  condition: "scheduled" | "inactive" | "due",
                    // armed: `moment` is when it carries on by itself; off: it won't do that
                    // by itself; ready: the cause is over but it didn't carry on, so offer
                    // Continue (POST …/proceed {reason: "cap_hit"})
  moment: number | null,  // for armed, the moment it carries on; for off, the moment the limit
                      // lifts (null: not known); for ready, the moment it lifted
  actor: "claude" | "this_app",  // carried on by the daemon, or by Claude Code within its terminal
  canAbort: boolean,  // it is armed, and stopping it from here is possible
                      // (POST …/carry-on {on: false})
  canSchedule: boolean,     // off, and it can be switched on from here ({on: true})
  because: null | "called_off" | "preference" | "way_off" | "again_said" | "quit" | "suspended" | "discarded" | "no_refill" | "returned_here"
}   // clients show a `because` they don't know in a generic way
```

### Codex

`Snapshot.codex`, `null` on a server without Codex. See Codex (a second agent).

```ts
Codex = {
  present: boolean,   // installed, and version >= min: usable here
  isOn: boolean,     // settings.codex: POST /api/codex-engine, POST /local/settings {codex}, or the first Codex session
  linked: boolean,   // the daemon is connected to Codex's shared app-server right now
  release: string | null, lower: string,   // min is "0.163.0", the version these routes were checked against; later
                                         // ones are accepted (the handshake decides)
  location: string | null,  // where the codex binary is
  issue: string | null,   // when it can't be used at present, the problem in words
  identity: null | {loggedIn: boolean, variety: "chatgpt" | "apiKey" | string | null, tier: string | null},
                        // never holds the email; null while off
  allowance: null | {shortWindow: Window | null, weeklyWindow: Window | null, capped: boolean, seenTime: number | null}
                        // Codex's own windows (a plan may have only the week); limited: one of
                        // them is used up
  startMode?: string,   // what a client's New session form opens on for Codex here: "read-only" or
                        // "workspace-write", from its own config.toml (see "What a form opens on", under
                        // POST /api/claude-engine); absent: an older daemon
  upgrade?: AgentUpdateNotice | null   // a newer Codex the last check found (see Updating an agent); null: none
                        // known; absent: an older daemon
}
```

### AgentUpdateNotice

`Snapshot.claude.upgrade` and `Snapshot.codex.upgrade`: a newer version the server's last check found, the daily one or a tap's.
Only news: nothing installs until someone confirms on a client. See Updating an agent.

```ts
AgentUpdateNotice = {
  latest: string,           // the newer version, newer than what's installed now
  canUpgrade: boolean,       // an update can run from here (POST /api/engines/release/upgrade)
  invocation: string | null,   // when it can't: what a person runs at a terminal, if there's one to give
  updating: boolean,        // an update of this agent runs on the server now
}
```

### CodexModel

```ts
CodexModel = { setTo: string, handle: string, about: string | null,
               thinkingLevels: string[], usualEffort: string | null, isUsual: boolean }
```

### Battery (Snapshot.mac.battery)

`Snapshot.computer.power`. See Battery in Behaviours.

```ts
Battery = { charge: number,             // 0 to 100
            plugged: boolean,
            onMains: boolean,               // plugged into the power adapter, charging or not
            runtimeLeft: number | null } // when discharging, until empty; when charging, until full; null
                                         // otherwise, and while macOS is still estimating
```

### SessionUsage

```ts
SessionUsage = {
  llm: string | null,         // the latest reply's model as the API calls it ("claude-opus-5-5")
  modelCaption: string | null,     // for example "Opus 5.5"; null when Nebrio doesn't know the model
  windowTokens: null | {             // null until the first reply, and again from a compaction to the reply
                                // after it
    consumed: number,               // the whole prompt of the latest reply: input + cache reads + cache writes
    bucket: number,             // how many tokens the window holds
    percentUsed: number,                // 0–100
    precise: boolean },           // true when the window comes from this session's Claude Code status line;
                                // otherwise it is the one a status line last reported for the model, or
                                // else the model's usual one (1M for "[1m]" or for a prompt bigger than
                                // the usual window)
  units: {promptUnits, replyUnits, reusedUnits, storedUnits},  // over every reply, its agents' included, each message counted once; lines
                                // a fork copied from its parent aren't counted
  workerUnits: number,          // how many of those its agents used
  dollars: number | null,       // using the API's list prices; null if no reply's model has a known
                                // price, or on another provider (which bills its own way)
  preciseCost: boolean,           // true when it is Claude Code's own total_cost_usd from its status line,
                                // at least as recent as the transcript; otherwise it was worked out from
                                // the tokens
  shortWindow: Window | null, weeklyWindow: Window | null,
  allowanceFrom: "from_anthropic" | "nothing" | "outdated",   // as in Usage; null and "nothing" for a session on another provider (it
                                                              // doesn't use them)
  revisedTime: number             // the last write to the transcript (or to an agent's)
}
```

### Todo

```ts
Todo = { ref, content, ongoing: string | null,         // active is the "-ing" form ("Running the tests")
         standing: "pending" | "in_progress" | "completed" }
```

### Note

The body of `{topic:"notice.raised"}` (see Messages: waiting messages). Notes come from the waiting-message store
only, so `routineRef`, `executionRef` and `checkFirst` are always null; a client ignores them, and they stay
until `deferred-link.ts` stops sending them (it's read-only here).

```ts
Note = {
  ref: string,                   // "no_" + a uuid
  routineRef: null,
  executionRef: null,
  handle: string,                 // "Waiting message"
  content: string,                 // none of the message's own words
  toward: "handset",
  moment: number,
  checkFirst: null,
}
```

### Why

A tool approval's `because`, and a terminal dialog's `dialog.permission.because`. Rules: see Approvals, "Why
it asked".

```ts
Why = {
  category: "ask_rule" | "trigger_script" | "outside_folder" | "safety" | "classifier" | "level_rule" | "no_rule" | "misc",
  content: string,                     // the line to show, at most 300 characters
  policy?: string,                    // the rule it names, as a settings file writes it ("Bash(python:*)")
  comesFrom: "claude" | "this_app"    // Claude Code said so, or the daemon's own reading of the rules
}
```

### Folders

The answer to `GET /api/directories`.

```ts
Folders = {
  location: string,            // the folder's real path
  spawnedBy: string | null,   // null at "/"
  userDir: string,            // the home folder's real path (for "~")
  directories: [{handle: string, location: string}],   // the folders directly in it, by name, at most 2,000
  cutShort: boolean,
  count: number
}
```

### Changes

The answer's `gitStatus` in `GET /api/chats/{chat}/git-status`. Rules: see What changed.

```ts
Changes = {
  isRepo: boolean,             // false: the folder isn't in a git repository
  headName: string | null,
  reach: "chat" | "whole_folder",  // "chat": only files this session's own edit tools wrote; "whole_folder": the whole working tree
  documents: ChangedFile[],     // at most 300
  elsewhereCount: number,           // changed files a "chat" list left out; `overall=1` brings them in
  notShown: number,           // changed credential files: counted, never listed
  beyondShown: boolean,            // more files than the list holds
  plusTotal: number,
  minusTotal: number,
  upstream: string | null,  // the branch's upstream ("origin/main"); null with none, on a detached HEAD, or when git was too slow
  ahead: number | null,     // commits against the upstream, as of the last fetch; null without one, when it's gone, or when git was too slow
  trailing: number | null,
  uncommitted: number,            // files with uncommitted changes in the folder, whatever the scope (untracked and credential files too)
  worktree: string | null   // git's name for the linked worktree the folder is in (its folder under .git/worktrees); null in the main checkout
}                           // upstream, ahead, behind, dirty, worktree: absent from an older daemon

ChangedFile = {
  location: string,             // relative to the session's folder, with "/"
  standing: "M" | "A" | "D",
  newFile: boolean,
  plusLines: number | null,       // lines added; null for a binary or a file too big to count (over 1 MB)
  minusLines: number | null,
  nonText: boolean,
  editedHere: boolean          // this session edited it with its own tools (Edit, Write…)
}

FileDiff = {
  location: string,
  patch: string,             // unified diff against HEAD, cut at 256 KB on a whole line
  cutShort: boolean,
  nonText: boolean
}
```

### AgentSettingsReply

The answer to `GET /api/engines/preferences`. Rules: see Agent settings.

```ts
AgentSettingsReply = {
  reach: "user",            // these are the user-level files; a project's own settings can override them
  claude: AgentSettings<ClaudeSummary> & { mcp: ClaudeMcp, depthPerModel?: EffortRows },   // <CLAUDE_DIR>/settings.json; mcp and effort are beside it
  codex: AgentSettings<CodexSummary>,    // $CODEX_HOME/config.toml, else ~/.codex/config.toml
}

EffortRows = {              // see Agent settings, "Effort per model"; absent from an older daemon
  fields: (ShownValue & {     // key: modelSettings.<model>.effortLevel
    llm: string,
    handle: string,           // Claude Code's label; the id itself for a model only the file has
    editable: boolean,      // false: the file's shape can't be edited in place
  })[],
  choices: {setTo: "low" | "medium" | "high" | "xhigh" | null, loosens: false}[],   // null: take it out
}

AgentSettings = {
  condition: "fine" | "absent" | "malformed" | "cannot_read",
  readings: ShownValue[],     // [] unless "fine"
  gist: … | null,        // null unless "fine"
  digest: string | null,      // the file's sha256 as it was read, sent back as `expected`; null: no file, or unreadable
  editable: {field, choices: {setTo: string | boolean | null, loosens: boolean, caption?: string}[]}[],
                            // what can be changed now, and to what; [] when nothing can; absent from an older daemon.
                            // value null: take the key out (only `llm`'s first choice); label: the agent's name for a model
  undo: {field, toward: string | boolean | null, loosens: boolean} | null,   // to null: back to not being set
  whyNot: "jump" | "read_only" | "directory_absent" | "cannot_read" | null,
                            // why nothing's editable, when the file itself isn't the trouble
}

ShownValue =
  | {field, condition: "applied", setTo: string | boolean}
  | {field, condition: "unset"}          // not in the file
  | {field, condition: "unrecognised"}   // in the file, not a known shape: the value isn't sent

ClaudeSummary = {
  policies: {permitList, checkFirst, refuseList},       // each a count, or null when the file has something else there
  extensions: {handle, engaged: boolean | null}[] | null,   // the name before "@marketplace"; on null: neither
  mcpServers: string[] | null,     // names in settings.json's `mcpServers` only: what an older app reads
  hookTriggers: string[] | null,     // the keys of `scriptCount`
  notShown: number,                  // names not sent, of these lists: what an older app shows
  hiddenHooks: number,             // the part of `notShown` that's hook events; absent from an older daemon
}

CodexSummary = {workspaces: number | null, mcpServers: string[] | null, notShown: number}
// An app now shows only `policies`, `hookTriggers` and `workspaces` of these, and no `claude.mcp`: a row manages each of
// the others. They stay on the wire for older apps.

ClaudeMcp = {               // there whatever settings.json's state; absent from an older daemon
  condition: "fine" | "absent" | "malformed" | "cannot_read",   // Claude Code's own config file's
  connectors: {handle, reach: "user" | "local" | "project", workspace?}[],   // project: a folder's base name
  notShown: number,           // names not sent
  foldersNotRead: number,   // projects past the cap or the time limit, their .mcp.json not read
}
```

### SettingChange

The answer to `PUT /api/engines/preferences`.

```ts
SettingChange = {
  success: true, engine, field,
  setTo,                    // null: a model's effort taken out
  altered: boolean,         // false: it already had that value, and nothing was written or backed up
  digest: string,             // the file's sha256 now; "" when taking out what isn't set, with no file
  loosened: boolean,        // this allows more than before (see Agent settings)
  undo: {field, toward: string | boolean | null, loosens: boolean} | null,
}
```

### SessionMcpReply

The answer to `GET /api/chats/{chat}/tool-servers`. Rules: see A session's MCP servers.

```ts
SessionMcpReply = {
  condition: "fine" | "absent" | "malformed" | "cannot_read",   // Claude Code's config file's (see Agent settings)
  connectors: {
    handle,
    reach: "local" | "project",
    connectVia: "stdio" | "http" | "sse" | "ws" | null,    // null: any other kind
    launcher?,               // stdio: the base name only
    hostname?,                  // http, sse, ws: the host only
    startPoint?,                  // the folder's base name, when it isn't the session's own; ~ for the home folder
  }[],
  everyWorkspace: number,   // user-level servers: a count, never their names
  notShown: number,           // names not sent
  foldersNotRead: number,   // the walk's time limit ran out
}
```

### SessionMcpLive

The answer to `GET /api/chats/{chat}/tool-servers/connected`. Rules: see A session's MCP connections.

```ts
SessionMcpLive = {
  engine: "claude" | "codex",
  category: "tty" | "backgrounded" | "round" | "remainder" | "codex" | "watched" | "over",
  fromRunning: boolean,            // its own connections; false: what a new session, or its next turn, would get
  directory: string,           // the folder's id, for Settings' sign-in and links
  connections: {
    handle,
    standing: "linked" | "broke" | "needs-auth" | "awaiting" | "disabled" | "queued_up" | "turned_down",
    comesFrom,                 // "project", "local", "user", "managed", "agent", "builtin", "plugin", "unknown"…
    toolCount: number | null,
    functions?: { handle, sideEffectFree?, destructive?, openWorld? }[],  // where the answer has them; else GET …/connected/tool-list
    trouble?,                 // masked
    serverMessage?,         // what a remote server said as it refused the connection: its page's "Server message" in a
                            // terminal's /mcp (Claude Code 2.1.329, needs-auth only), whole, masked. Absent elsewhere
    trimmed?: true,             // the terminal cut its name and no file has it: no actions
    offForNew?: true,       // on in this session, off for new ones
    connectVia?, launcher?, hostname?,  // SessionMcpReply's allow-list
    actions: ("reconnect" | "switch_on" | "switch_off")[],
    signIn: boolean,
  }[],
  missedNote?: { cause, phrase }, // why there are no rows this time: waiting, typing, starting, not_sent, terminal_busy, unseen
}
```

### SessionMcpActed

The answer to `POST /api/chats/{chat}/tool-servers/connected`.

```ts
SessionMcpActed = {
  success: true, intent, handle,
  ending: "finished"           // the state read back is what it was for
         | "broke"         // it isn't
         | "no_change"      // Claude Code said why not: `spokenText`
         | "unconfirmed"    // sent, and either the state couldn't be read back or nothing says it's a new connection
         | "following_round"      // nothing's connected now: the list changed, for its next turn
         | "new_chats",  // only the list changed, for new sessions; this one's connection wasn't touched
  spokenText?,                    // the agent's own words, masked
  connector: row | null,       // the row read back
  response: SessionMcpLive,
}
```

### McpList

The answer to `GET /api/engines/tool-servers`. Rules: see An agent's MCP servers.

```ts
McpList = {
  engine: "claude" | "codex",
  condition: "fine" | "absent" | "malformed" | "cannot_read",   // Claude Code's config file's; Codex: always "fine"
  connectors: {
    handle,
    reach: "user" | "config_file" | "local" | "project",     // Codex: "user"
    directory?,                // a folder's id, for local and project
    workspace?,               // that folder's base name
    connectVia: "stdio" | "http" | "sse" | "ws" | null,    // null: any other kind
    gist?,               // a command's base name or a host
    permit?: "approved" | "awaiting" | "turned_down",       // a project's
    isOn?: boolean,      // Codex
  }[],
  directories: McpFolder[],     // where a server can be added or looked at from; Codex: the home folder alone
  notShown: number,           // names not sent
  foldersNotRead: number,   // the walk's time limit ran out
  scopes: string[],         // where a new one can go: ["user", "project", "local"]; Codex: ["user"]
  undo: {
    operation: "insert" | "reword" | "drop", handle, reach,
    directory: string | null,  // a folder's id
    needsCheck: boolean,    // putting it back needs confirmRun
    launcher: string | null, // what it puts back, in full, what looks secret masked
  } | null,
}

McpFolder = {ref, handle}      // id: "home" for the home folder, else opaque; name: a base name, ~ for home
```

### McpStatus

The answer to `GET /api/engines/tool-servers/health`. `LiveServer` is also `POST /api/engines/tool-servers/relink`'s.

```ts
McpStatus = {engine, directory, connectors: LiveServer[]}   // folder: an id; Codex: "home"

LiveServer = {
  handle,
  standing: "linked" | "broke" | "needs-auth" | "awaiting" | "disabled"
    | "queued_up"             // a project's, not approved, not started
    | "turned_down",           // a project's, turned down, not started
  comesFrom: string,           // Claude Code's word (user, project, local, plugin, managed, claudeai…); Codex: user, plugin
  serverName?, release?,    // what the server says it is
  trouble?,                   // masked, 300 characters at most
  functions: {handle, sideEffectFree?: true, destructive?: true, openWorld?: true}[],
  connectInfo?: ServerSetup,      // Claude Code's, only for what no file here describes (a plugin's, an organization's)
}

ServerSetup = {
  connectVia: "stdio" | "http" | "sse" | "ws" | null,
  launcher?, arguments?: string[], link?,    // masked; a value past 2,048 characters is cut and ends in …
  envNames: string[], headerNames: string[],   // names only, 200 of each at most
  headersHelper?,           // a command that makes its headers, masked
  oauth?: {clientId?, callbackPort?},
  waitLimit?: number,         // milliseconds
  alwaysLoad?: true,
  notShown: number,           // env and header names not sent
}
```

### McpServerPage

The answer to `GET /api/engines/tool-servers/one`.

```ts
McpServerPage = ServerSetup & {
  engine, handle,
  reach,                    // as in McpList, or what the status says of one no file here holds: plugin, managed, enterprise, claudeai, dynamic, agent, unknown
  directory?, workspace?,        // local, project; folder also for a scope no file holds
  place?,                   // words for the place ("~/.claude.json", "<project>/.mcp.json"); only for a server in a file
  comesFrom?,                  // the status's word; only for a scope no file holds
  permit?,                // scope "project"
  digest?,                    // sent back as `expected`; only for a server in a file. Keyed per run of the daemon, so a restart makes it stale
  editable: boolean,        // false: settings.json's, a ws or unknown kind, or a scope no file holds
  // Codex only
  bearerEnv?, workFolder?, toolsOn?: string[], toolsOff?: string[],
  startupTimeout?: number, toolTimeout?: number,   // seconds; `waitLimit` is toolTimeout in milliseconds
  isOn?: boolean, disabledReason?,
  authStatus?,              // Codex's word: unsupported, not_logged_in, bearer_token, o_auth, unknown
}
```

### McpTools

The answer to `GET /api/engines/tool-servers/tool-list`. All of its text is the server's own, masked and capped: show it as text.

```ts
McpTools = {
  engine, handle, serverName?, release?, guidance?,
  functions: {
    handle, about?,
    annotations: {heading?, sideEffectFree?: boolean, destructive?: boolean, idempotent?: boolean, openWorld?: boolean},
    inputs: {handle, variety, mandatory: boolean, about?, fallback?, choices?: string[]}[],
    schema?,                // the input schema as pretty JSON, 16 KiB at most
  }[],                      // 500 at most
  drafts: {handle, about?, arguments?: string[]}[],   // Codex: none
  resources: {handle, about?, uri?}[],
  moreTools: number,        // tools past the cap
  whyNot?: "permit" | "disabled" | "no_direct" | "needs_auth" | "too_slow" | "broke",   // why the lists are empty
}
```

### McpForm

The body of `POST` and `PUT /api/engines/tool-servers`. Rules: see An agent's MCP servers, "The form".

```ts
McpForm = {
  engine,
  reach: "user" | "local" | "project",   // Codex doesn't look at it
  directory?,                  // an id, for local and project; none: the home folder
  handle,                     // letters, digits, _ and -, starting with a letter or digit, 64 at most
  connectVia: "stdio" | "http" | "sse",   // Codex: no "sse"
  launcher?, arguments?: string[], variables?: McpPair[],   // stdio
  link?, headers?: McpPair[],             // http, sse
  oauth?: {clientId?, callbackPort?, clientSecret?} | null,   // Claude Code's, http and sse only; Codex: 400 `codex_no_oauth`
  waitLimit?: number | null,  // milliseconds, 1,000 to 86,400,000; null takes it out; Codex: its `tool_timeout_sec`
  bearerEnv?: string | null,   // Codex's, http only: a variable's name; null or "" takes it out
  confirmRun?: boolean,     // the phone's claim of a check
  expected?,                // PUT: the page's hash
}

McpPair = {handle, setTo} | {handle, retain: true}   // keep: the value already on the server
```

### PluginList

The answer to `GET /api/engines/extensions`. Rules: see An agent's plugins.

```ts
PluginList = {
  engine,
  extensions: {
    ref,                     // name@marketplace
    handle, marketplace?, release?, reach,
    shipped?: true,         // Claude Code's own (marketplace builtin): shown, never changed; absent on any other
    isOn: boolean,
    hasConfig: boolean,     // has options to set; Codex: false
    mcpServers: string[],   // names only; Codex: []
    comesFrom?,                // Codex's: words for where it's from
    issue?,               // Claude Code's: what's wrong with it, masked
  }[],
  marketplaces: {handle, variety?, place?}[],
  scopes: string[],         // ["user", "project", "local"]; Codex: ["user"]
  directories: McpFolder[],     // Codex: the home folder alone
}
```

### PluginCatalogue

The answer to `GET /api/engines/extensions/catalogue`.

```ts
PluginCatalogue = {
  engine,
  count: number,            // what matched, before the cap
  extensions: {ref, about?, marketplace?, release?, comesFrom?, marketplaceSource?}[],   // 100 at most
}
```

### PluginDetail

The answer to `GET /api/engines/extensions/one`.

```ts
PluginDetail = {
  engine, ref, about?,
  abilities: string[], workers: string[], scriptCount: string[], mcpServers: string[], lspServers: string[], shortcuts: string[],
  programCount?: string[],          // Codex
  alwaysOnTokens?: number,  // Claude Code's estimate
  alternatives: {
    field, heading?, about?,
    sensitive: boolean,
    applied: boolean,
    setTo?,                 // never for a sensitive one
  }[],                      // Codex: []
}
```

### RawFile

The answer to `GET /api/engines/settings-file`. Rules: see JSON mode.

```ts
RawFile = {
  engine, reach,
  directory,                   // an id
  directories: McpFolder[],
  place,                    // in words, a folder by its base name
  maskText,              // "<hidden on the server>"
  condition: "fine" | "absent" | "malformed" | "points_elsewhere" | "cannot_read" | "too_big",
  digest: string | null,      // what a save sends back as `expected`
  content: string | null,      // null unless ok or missing; missing: an empty object
  notShown: number,           // how many places were kept back
  rowNumber?: number, column?: number,   // malformed: where
  undo: { reach, directory, needsCheck: boolean } | null,
}
```

### AgentRules

The answer to `GET /api/engines/rule-lists`. Rules: see Permission rules.

```ts
AgentRules =
  | {
      engine: "claude", canEdit: true,
      place,                  // "~/.claude/settings.json"
      condition: "fine" | "absent" | "malformed" | "cannot_read",   // unreadable: not a plain file, or over 256 KB
      whyNot: "jump" | "read_only" | "directory_absent" | "cannot_read" | null,   // shown, and nothing can be changed
      digest: string | null,    // what a change sends back as `expected`
      lists: { permitList: RuleList, checkFirst: RuleList, refuseList: RuleList } | null,   // null unless ok or missing
      undo: { needsConfirm: boolean, edit: string } | null,             // `edit`: in words, secrets kept back
    }
  | { engine: "codex", canEdit: false, rulesFiles: number | null }       // *.rules in its rules folder, by count

RuleList = {
  policies: RuleRow[] | null,    // null: something other than a list, which makes Claude Code skip the whole file
  elsewhereCount: number,             // entries that aren't text, which it drops
}

RuleRow = {
  position: number,              // its place in the file's list, counting everything there
  content: string,               // a numbered placeholder where a secret stays on the server
  isHidden: boolean,
  issue?: string,           // Claude Code would skip it
  caution?: string,           // it reads it, though not as it looks
  broad?: string,             // on Allow: what it lets through, plainly
  overriddenBy?: "confirm_each" | "refuse", overrides?: string,   // that list wins whatever the call, through this rule
}
```

### EnvList

The answer to `GET /api/engines/env-vars`. Rules: see An agent's environment variables.

```ts
EnvList = {
  engine,
  directory,                   // an id; Codex: "home"
  directories: McpFolder[],     // Codex: the home folder alone
  documents: {
    reach,                  // user, project, local
    place,                  // in words, a folder by its base name: "~/.claude/settings.json"
    condition: "fine" | "absent" | "malformed" | "points_elsewhere" | "cannot_read",
    digest: string | null,    // what a change sends back as `expected`
  }[],
  vars: {
    handle, reach,
    isHidden: boolean,
    setTo?,                 // none when it's masked, unless only part is
    isToggle?: boolean,         // reads as on or off
    effective: boolean,
    overriddenBy?,          // the scope that wins this name; Codex: "process_env"
    guarded: boolean,       // needs `confirmRun`
    blockedName: boolean,       // can only be removed
  }[],
  notShown: number,           // not sent: a name that looks secret, or a value that's not a string, number or boolean
  undo: { handle, reach, directory, needsCheck: boolean, edit } | null,  // `edit`: "A: 0 → 1", secrets masked
}
```

### SkillList

The answer to `GET /api/engines/abilities`. Rules: see An agent's skills.

```ts
SkillList = {
  engine,
  directory,                   // an id; Codex: "home"
  conditions: string[],         // Claude Code: ["enabled", "name-only", "user-invocable-only", "inactive"]; Codex: ["enabled", "inactive"]
  directories: McpFolder[],     // Codex: the home folder alone
  abilities: {
    handle, shownName?, about?,
    comesFrom?,                // the agent's word for where it's from
    condition,
    units?: number,        // Claude Code's estimate
    lockedBy?,              // why it can't be changed: author, plugin, policy, flag, reserved-name
  }[],
}
```

### AgentVersion

The answer to all three of Routes: updating an agent. Rules: see Updating an agent. Sentences are the server's, for showing as they are.

```ts
AgentVersion = {
  engine: "claude" | "codex",
  present: boolean,       // false: everything below is empty
  release: string | null,   // what the program says now; null if it won't say
  inFlight: number,          // this agent's sessions on the server that aren't over, for the confirm
  // From the last check; null before one:
  installedBy: string | null,       // "native", "npm", "homebrew", "standalone", "bun", "pnpm", "vp", "deb", "rpm", "apk", "pacman", "mise", "asdf", "other"
  phrase: string | null,     // the same, to say: "the native installer"
  track: "latest" | "stable" | null,   // Claude Code's; null for Codex
  selfUpgrades: boolean | null,           // Claude Code also updates itself in the background
  latest: string | null,    // the newest it could find
  verifiedTime: number | null, // epoch ms; null also just after an update, when it should be looked at again
  issue: string | null,   // why it couldn't find the newest
  newer: boolean,           // latest is newer than version
  canUpgrade: boolean,       // an update can run from here, and there's something to get
  because: string | null,       // why it can't update from here
  invocation: string | null,   // what to run at a terminal instead. For a person: the daemon never runs it
  effect: string | null,    // what an update does to what's running; on the confirm
  caution: string | null,   // also on the confirm: a Codex past CODEX_CHECKED, a network disk
  chore: {                    // the last update here, kept across restarts; null if there hasn't been one
    condition: "in_flight" | "updated" | "as_before" | "broke",
    oldRelease: string | null, toward: string | null,   // read from the program, before and after
    launchTime: number, closeTime: number | null,
    sentence: string | null, // how it ended, in words; null while running
    printout: string[],       // its last 40 lines, scrubbed, each at most 200 characters
  } | null,
}
```

### ClaudeStatus

The answer to both of Routes: Claude Code's status. Rules: see Claude Code's status. The words are Claude Code's own,
read off its `/status` screen and masked as tool rows are.

```ts
ClaudeStatus = {
  engine: "claude",
  present: boolean,       // false: everything below is empty
  moment: number | null,        // when the facts below were read (epoch ms); null: never read here, and they're empty
  trouble: string | null,     // the last read failed, in words; the facts are then the last good read's, if any
  busyChecking: boolean,         // a read is running now
  release: string | null,   // "2.1.327"
  signIn: null | {          // how it's signed in: the kind and where it comes from, never a key or a token
    category: "plan_signin" | "secret_key" | "auth_token" | "api_key_helper" | "saved_login" | "backend" | "nothing",
    caption: string | null,   // /status's row: "Login method", "API key", "Auth token", "API provider"…
    setTo: string | null,   // its value: "Claude Max account", "ANTHROPIC_API_KEY"
  },
  llm: string | null,     // "opus (claude-opus-5-5)"
  settingSources: string[], // the settings files in effect: "User settings", "Command line arguments"…
  mcp: string | null,       // "2 connected, 1 failed"; null when /status has no MCP row
  instructionFiles: string | null,    // the Memory row, shown only while auto memory is paused
  problemsShown: boolean,   // this version lists problems (2.1.327 and later). False: an empty list says nothing
  problems: {               // each "⚠" under System diagnostics, in its order
    document: string | null,    // the file it's about, when named or told from the name; null: about no file
    about: string | null, // what came before the words: a path, "/name", "Keybindings", "User settings"
    sentence: string,        // Claude Code's words after it
  }[],
  moreProblems: number,     // "… +7 problems": how many more /status didn't show
  fields: { caption: string, setTo: string }[],   // every other row, in the screen's order
}
```

## REST

Each route gets one entry: method and path, then its query, body, answer, refusals and rules. Auth
is the bearer device token unless the entry says otherwise (see Transport and auth). Refusals every
route can give are in Errors, and aren't repeated.

### Routes: connection and devices

#### GET /api/health

- **Body:** none. No token and no `Protocol` header.
- **Answer:** `200 {success: true, wireVersion: 2, handle, latestApk: {build, release} | null}`.
  `handle` is the server's name. `latestApk` is the Android app this server offers, as
  `Snapshot.computer.latestApk` gives it, or null when it offers none
  (`protocol/fixtures/rest-health.json`).
- **Rules:** open on every listener; it is also the route's probe (see The route). A client asks it
  before pairing and each time it connects. A 401 or 404 from it isn't an answer: an older daemon
  answers an unknown path with 401 to a caller that has no paired token, and with 404 to a paired
  one. The client then asks `GET /v1/health` (see The legacy door). A 200 there means an older
  server, which is shown as "Update this server", and the client sends it nothing else. A 401 from
  `GET /api/health` never unpairs. A `wireVersion` above 2 means "Update the app".

#### POST /api/link-phone

- **Body:** `{passcode, phoneName, llm, appRelease, appKind?, appCopyRef?}`
- **Answer:** `200 {secret, phoneRef, computer: {ref, handle}}`
- **Refusals:** 403 `pairing_code_spent` (a wrong or used code). On the LAN listener also 403
  `linking_off` (no code is being shown) and 429 `attempts_used_up` (with `waitSeconds`).
- **Rules:** no token. See Pairing and, for the listener's limits, Local network (direct HTTPS).
  - `passcode` is used up on success. A successful pairing goes out as `phones.changed`.
  - `phoneName` is cut to 60 characters (`Phone` when absent), `llm` to 60, `appRelease` to 40.
  - `appKind` names the app when it isn't the Android one: up to 24 characters, a lowercase letter
    then lowercase letters, digits and `-`. Anything else is dropped. It's kept with the device, for
    the device list.
  - `appCopyRef` (8–64 letters, digits, `_` and `-`): a stable id that belongs to the app install,
    created once and stored with the app's data. Pairing the same install again (token lost, a new
    code scanned) replaces its earlier device (matching `appCopyRef` and `appKind`) instead of
    adding a duplicate to the device list: the old token stops working and its feeds close
    (4001). Without it, each pairing creates a new device.

#### GET /pair

- **Query:** `c` (the code), `n` (the server's name, default its own). `fp`, `lan`, `lp` may be on
  the link; the page uses the daemon's own, never these. `stay=1`: the page follows nothing by itself.
- **Body:** none. No token.
- **Answer:** `200` HTML: the server's pairing page (`webLink`, what the QR code opens). It offers
  **Open Nebrio**, the intent link of Pairing (followed by itself after a moment on Android), and
  the download page. Chrome opens no app by itself from a page reached through its certificate warning, so what the page follows
  by itself falls back to the page with `stay=1`, where a tap opens the app; the button falls back to the download.
- **Refusals:** on the LAN listener, 404 `not_found` unless the code is being shown.
- **Rules:** on the listener it needs no device certificate, and `u` is the address the browser came
  in on, read from the socket, never from a header. On the loopback phone API it answers for any
  code, and its `u` is the request's own origin.

#### GET /download/android

- **Body:** none. No token.
- **Answer:** `200` HTML: the install page, with the version, a Download button and the install
  steps. `404` HTML when the server carries no APK, naming the release's file
  (`nebrio-client-v…-android.apk`).
- **Rules:** open on every listener, without a device certificate.

#### GET /download/android/Nebrio.apk

- **Body:** none. No token.
- **Answer:** `200` `application/vnd.android.package-archive`, with ranges (206).
- **Refusals:** 404 `no_apk` (the server carries no APK).
- **Rules:** open on every listener, without a device certificate. See The app update.

#### POST /api/phones/certificate

- **Body:** `{certRequest}`: base64 DER PKCS#10, made with an EC P-256 key (on Android, kept in
  AndroidKeyStore), the subject exactly `CN=<deviceId>`.
- **Answer:** `200 {certificate, authority, certHash}`: the device's certificate (base64 DER; CN the deviceId,
  valid 2 years, `clientAuth`), the CA's certificate (base64 DER) and the server certificate's
  fingerprint.
- **Refusals:** 400 `cert_request_wrong` (not base64 DER PKCS#10, a bad signature, a subject other
  than `CN=<deviceId>`, or a key that isn't EC P-256); 401 `not_signed` (a device token is needed;
  the admin token isn't accepted); 503 `needs_https` (the daemon has no certificates because
  openssl is missing).
- **Rules:** bearer token, over any route, and open on the LAN listener without a certificate. A new
  certificate replaces the old (see Local network (direct HTTPS)). The daemon keeps its expiry as
  `certExpiresAt`.

#### DELETE /api/phones/self

- **Body:** none.
- **Answer:** `200 {success: true}`
- **Rules:** forgets this device: its token and certificate stop working, and its sockets close with
  4001, terminals included.

#### GET /v1/qa

- **Body:** none.
- **Answer:** `200 {url}`: a signed URL for the testing checklist page. See Local API for the page.

### Routes: sessions

A path under `/api/chats/{chat}` whose id a rewind replaced goes to the session that replaced it,
for every method but `DELETE` (see Rewind). Every route here answers 404 `chat_missing` for an id the
daemon doesn't know.

#### GET /api/overview

- **Body:** none
- **Answer:** `200 Snapshot`
- **Rules:** The same shape the live feed sends as `overview.full`. For the admin token, `localNet.hasDeviceCertificate`
  is `false`.

#### GET /api/chats/{chat}/posts

- **Query:** `most`: the last `most` events (300 without one). `tail`: tool outputs cut to their
  last n characters, clamped to 256–65536, with "…\n" in front.
- **Body:** none
- **Answer:** `200 {posts: Event[]}`, its normalized history, oldest first
- **Refusals:** 404 `chat_missing`
- **Rules:** A Codex session's history is Codex's own, read once when it's first opened.

#### POST /api/chats

- **Body:** `NewSession`, plus `inputMethod?` (see Activity)
- **Answer:** `200 {chat: Session}`
- **Refusals:** 400 `words_missing`, `workspace_not_given`, `workspace_missing` (the folder doesn't
  exist), `unknown_engine`, `ask_mode_wrong` (a Codex session with a mode other than `read-only`
  or `workspace-write`), `depth_unknown`, `upload_list_wrong` (more than 10, or not a list); 404
  `backend_missing` (the provider was deleted: see Providers); 409 `computer_privacy` (macOS hasn't
  let the service into that folder, or the folder took more than 3 s to open: see Files),
  `cannot_read`, `skip_asking_as_root` (bypass was asked for while the daemon runs as root),
  `codex_missing`, `codex_outdated`, `agent_kit_absent` (a Claude Code session the daemon would run
  itself, and no SDK on this machine: see Claude Code's SDK); 410 `upload_missing`; 503
  `codex_unreachable` (see Codex). For a folder Claude Code hasn't trusted, or with `trustWorkspace`:
  409 `folder_untrusted` (with `directory` and `caution`), `trust_refused`, `trust_failed`,
  `engine_cannot` (Codex), `claude_missing`; 403 `confirm_run`; 400 `trust_elsewhere`. See A folder
  Claude Code hasn't trusted. With `isIsolated`: 403 `isolated_off`, `confirm_isolated`; 400
  `isolated_fields_alone`, `isolated_network_unknown`, `isolated_folders_wrong`, `isolated_unsupported`,
  `isolated_folder_refused` (with `location`, and `obstacle`: why); 409 `isolated_image_missing`, `claude_missing`; 500
  `isolated_failed`. See Isolated sessions
- **Rules:** `engine` absent means Claude Code, or Codex on a computer without Claude Code and with a
  Codex that works. `createWorkspace` is created first (see `POST /api/workspaces` for its name). A Claude
  Code session runs in a shared terminal when the server can, else through the Agent SDK; with
  settings.claudeAgents on and the subscription as provider (`backendRef` absent or `anthropic`) it
  runs as a `claude agents` job.
- **A dialog before the first prompt** (Claude Code's "2 new MCP servers found in this project" for a
  folder whose `.mcp.json` names servers not yet approved): the session has it as its `dialog` within a
  second or two, with no message sent, and the prompt waits in Claude Code until it's answered
  (`POST /api/chats/{chat}/dialog`), then goes as the first prompt, once. A shared terminal stays
  `launching` meanwhile. A `claude agents` job blocked on one has no registry entry until it's
  answered (2.1.323): its session is read from the job's own state file
  (`<claude dir>/jobs/<job>/state.json`, `sessionId`), the answer comes at once, and the daemon runs
  `claude attach` for it straight away so the dialog can be read; it's `your_turn` with no `inquiry`
  while that terminal shows it. Before (2026-11-12), the job's start waited 15 s for the registry and
  answered 409, and the dialog reached the phone only after a message attached to the job.
  daemon.log says "menu before the first prompt" with the menu's kind, never its words.

#### POST /api/chats/{chat}/say

- **Body:**
  `{content, uploads?: string[], overwrite?: boolean, sendRef?: string, park?: boolean, inputMethod?: "dictation"}`.
  `content` may be empty when files are attached; 10 files at most.
- **Answer:** `200 {chat, addedToUpcoming: boolean, branchedOff?: boolean, wasParked?: true, parkedRef?: string}`.
  `chat` is the session that took it: a new one when `branchedOff` is true.
- **Refusals:** 400 `nothing_given`, `upload_list_wrong`; 404 `chat_missing`; 409 `moved_on` (the
  conversation moved to another session, named by `nowIn`), `permit_open` (an approval is open),
  `dialog_open` (a dialog or menu is open in the terminal), `unsent_text` (the terminal holds
  unsent text, given in `unsentText`), `still_launching`, `unnoticed`, `undelivered` (Enter didn't
  send it), `tty_occupied`, `agent_kit_absent` (a session the daemon runs itself, or would run to
  continue an ended one, and no Claude Code SDK; refused before anything is queued: see Claude
  Code's SDK), `never_begun` (Codex hasn't recorded the conversation, or can't continue it yet);
  410 `upload_missing`. Below, the 409s from `permit_open` through `tty_occupied` are called "the
  prompt route's 409s". Extra fields such as `nowIn` and `unsentText` are inside the `refusal`
  object.
- **Rules:**
  - `sendRef` (up to 64 letters, digits, `_` and `-`, chosen by the client): identifies this send.
    It comes back on the queue entry and on the `user` event that entry turns into. A second send to
    the same session with the same `sendRef` within 10 minutes is treated as the first one: nothing
    is typed, and the repeat gets the original answer. A send that failed is forgotten, so it can be
    sent again. This lets the Android app's offline queue resend a prompt whose answer never reached
    it ("The offline queue", in docs/DESIGN.md).
  - `addedToUpcoming`: rather than starting a turn now, the prompt was put in `chat.upcoming`
    because Claude was busy, and it stays there until Claude can take it. A slash command in a
    shared terminal gets `false`, since Claude Code runs many of them at once even while Claude is
    working (/cost, /model and other panels open over the spinner); any command that Claude Code
    really does queue still appears in `chat.upcoming`.
  - In a shared terminal it is typed into the live session. `overwrite: true` clears unsent text in
    the box and sends.
  - A `claude agents` job is typed into through `claude attach`, a stopped or finished job too
    (attach wakes it), never forked.
  - A session with no shared terminal: open somewhere else, it continues in a fork (`branchedOff: true`,
    a new shared session); ended, it resumes in place, as a job if it was one (see History). Either way
    its mode is named, as Resume's is: the mode it had (`default`, `manual`, `acceptEdits`, `auto`,
    `plan`, `dontAsk`), else `default`, never Bypass and never left to Claude Code's own default
    (since 2026-11-17). An ended session the server runs itself (the SDK) comes back in that mode too.
  - `park: true` (without `overwrite`): held rather than refused while Claude waits on the owner, and
    rather than queued while Claude works if it's a command or follows one: `wasParked: true`, `parkedRef`,
    `addedToUpcoming: true`. See Held prompts.
  - `content` holding a command with no use for words and a message after it: both, in turn. See A
    command and the words after it.
  - To a session `/clear` left behind: it goes on in the emptied one, and `chat` names that. See
    After /clear.
  - `inputMethod: "dictation"`: the client dictated it (see Activity).

#### POST /api/chats/{chat}/halt

- **Body:** `{}`
- **Answer:** `200 {success}`
- **Refusals:** 404 `chat_missing`; 409 `tty_chat` (it runs in a terminal Nebrio doesn't
  hold: press Esc there)
- **Rules:** Esc in a shared terminal (a live `claude agents` job's through `claude attach`). The
  SDK's interrupt for a session the daemon runs. Codex stops over its app-server, terminal or not.

#### POST /api/chats/{chat}/dialog

- **Body:** one of `{dialogRef, selection: number, alternate?: boolean}`, `{dialogRef, backOut: true}`, or, for a
  question form with `dialog.pages`, `{dialogRef, shift: -1 | 1}` or `{dialogRef, page: number}` (0–20). Any of
  them may add `appearTime`, the `dialog.appearTime` it was read with.
- **Answer:** `200 {success}`
- **Refusals:** 400 `step_mismatch`; 404 `chat_missing`; 409 `dialog_closed` (that menu isn't on screen any
  more), `dialog_changed` (the cursor didn't reach the option; a `shift` or `page` on a menu with no
  steps, or past Submit), `tty_missing`, `engine_cannot` (Codex)
- **Rules:** Answers `chat.dialog` in its shared terminal: arrow keys to the option, then Enter, or
  the footer's `alt.key`; `backOut` presses Esc. Claude Code's own permission dialog
  (`dialog.permission`) is answered here too (see Approvals, "In the terminal"). `shift` is ← or →: the
  question before or after. `page` goes straight to that tab, 0 the first question,
  `pages.captions.length` Submit: ← as many times as there are questions, then → `page` times, since
  which tab is open isn't on the plain screen. On "Type something." ↑ goes first, off the text box.
- **`appearTime`** (the Android app's notifications send it): refused `dialog_closed`, with nothing pressed,
  unless the session's `dialog` is still `dialogRef` in that same showing, so an answer from an earlier
  showing of the same words never presses a new one. Without it, `dialogRef` alone is checked, as before.
  Two showings the watch didn't see apart (no look between them, every 0.8 s) are one.
- **Checklists** (`dialog.submit` set; daemon `term/checklist.ts`): Claude Code's menus whose rows carry
  a tick box, with a submit item of their own under the rows. In 2.1.321, read off its real screens:
  "N new MCP servers found in this project" (a folder's `.mcp.json` names servers nobody approved;
  all ticked to start, "Enable selected", footer "Space to select · Esc to reject all") and
  AskUserQuestion's question with `multiSelect` handed back to the terminal (numbered `[ ]` rows,
  "Type something" the last of them, "Submit", or "Next" before the last question, then "Chat about
  this", a single pick). The binary has a third, "Pick which to remove" with "Remove selected", in
  auto mode's review of broad allow rules, never seen on a screen. Their keys: ↑ and ↓ move (↑ from
  the first row goes round to the last row, never to the submit item; ↓ from the last row reaches
  the submit item), Enter or Space on a row ticks or unticks it, Enter on the submit item submits,
  Space there does nothing. A `selection` on a row with `ticked` arrows there and presses Enter (Space
  would type into "Type something"), and the menu stays: the answer comes once the screen shows the
  row's tick changed (1.2 s at most), with that menu already on the session, read back. A tick
  doesn't change `dialog.ref`, so taps one after another all answer the same menu. A `selection` of
  `submit` submits, as any other option. An older phone shows the rows without their boxes, and a
  tap still ticks or unticks them; Esc ("reject all") isn't `backOut`.

#### GET /api/shortcuts

- **Query:** `workspace`: the folder. One that is neither allowed nor existing falls back to the home
  folder, as does none.
- **Body:** none
- **Answer:**
  `200 {shortcuts: [{handle, about, argHint, otherNames: string[], stock, inTty, connector?, connectorPrompt?}]}`
- **Refusals:** 409 `failure_inside` if Claude Code isn't installed, `agent_kit_absent` if its SDK
  is missing (see Claude Code's SDK); 502 `failure_inside` if Claude Code returned no list
- **Rules:** for that folder, every slash command and skill that Claude Code makes available (its
  own, the owner's, the project's, plugins', MCP prompts). They come from an SDK process started
  there with hooks off and no prompt, and are cached for 5 minutes per folder.
  **Asking starts no project server nobody approved**: only approved servers start, and for their
  prompts the reply waits up to 3 seconds for any that are still connecting
  (`handle`: `server:prompt (MCP)`, Claude Code's own term, with the server's name as written; from Claude
  Code 2.1.334, a server whose name has a space gives `mcp__prefix__prompt` instead, the prefix made as for
  skills below). A folder's own `apiKeyHelper` isn't
  run for this either; the user's is. If a `.mcp.json` has names that can't be read here (it is a
  link, larger than 256 KB, or unparsable), that process gets no MCP servers at all: see An
  agent's MCP servers, "Status and tools". Left out: commands tied to a terminal on the server
  (vim, statusline, …), internal ones, and removed and renamed ones. `inTty` marks one of Claude
  Code's own commands that opens its own full screen in the terminal, which a client can't operate
  (/config, /permissions, /resume, /mcp, /status…). The daemon keeps this list by hand in
  `commands/words.ts`, because Claude Code's list doesn't say how a command draws. A numbered
  picker like the one /model shows is not one of these: it is answered as `chat.dialog`.
  **Skills from MCP servers** (Claude Code 2.1.332 and newer, in beta there) come in with the prompts, named
  `prefix:skill`, the prefix being the server's name with every character other than a letter, a digit, `_` or
  `-` made `_` (Claude Code's own rule). `connector`, on such a skill or on an MCP server's prompt, is the
  server's own name as its status gives it (`issue tracker` for `issue_tracker:triage`,
  `mcp__issue_tracker__digest` or `issue tracker:digest (MCP)`), from the connected servers of that process. A
  prompt has it only when exactly one connected server fits its name. `connectorPrompt`, only on a prompt with a
  `connector`, is the prompt's own name (`digest`), for showing; every other entry has neither key. A client sends
  the skill or the prompt as `/` and its `handle`, never `connectorPrompt`. Claude Code 2.1.333 and older list a
  spaced server's prompt as `issue tracker:digest (MCP)`, which they can't run when sent; `mcp__issue_tracker__digest`
  runs there too, but the daemon passes the `handle` on as Claude Code gives it.

#### POST /api/chats/{chat}/aside

- **Body:** `{inquiry}`: on one line, 2000 characters at most
- **Answer:** `200 {aside: Aside}`, state `thinking_it_over`
- **Refusals:** 400 `nothing_given`, `question_overlong`; 404 `chat_missing`; 409 `engine_cannot` (Codex),
  `thinking_it_over` (the last one is still being answered), `permit_open`, `dialog_open` (no input box: its message names what
  shows, and `onScreen` says it too: `{category: "dialog", heading, alternatives: string[]}` with the question's first line and its
  choices as read, masked for secrets as a session's menu is, `{category: "btw", inquiry}` for another side question still being answered, absent when nothing
  reads), `tty_missing` (a session the
  daemon runs itself, one open in a terminal Nebrio doesn't hold, an ended one), `tty_occupied`
  (`claude attach` didn't open, or its holder shows another session: nothing is typed there), and
  the prompt route's `dialog_open`, `unsent_text` (with `unsentText`), `still_launching`, `undelivered`
- **Rules:** See Side questions. Typed into the session's shared terminal (a `claude agents` job
  through `claude attach`, which wakes a stopped one) whether Claude works or not: never held and
  never queued, and never a fork or a resume.

#### GET /api/chats/{chat}/aside

- **Body:** none
- **Answer:** `200 {aside: Aside | null}`: the last one as it stands; null when none
- **Refusals:** 404 `chat_missing`
- **Rules:** A client asks again every second or so while it's `thinking_it_over`.

#### GET /api/chats/{chat}/rules-in-force

- **Body:** none
- **Answer:** `200 {rulesInForce: {settingFiles: RuleFile[], managedOnly: boolean}}`
- **Refusals:** 404 `chat_missing`; 409 `engine_cannot` (Codex: its sandbox decides)
- **Rules:** Read-only, read fresh each time, highest precedence first. Takes no path. See Rules in
  effect.

#### POST /api/chats/{chat}/retitle

- **Body:** `{handle}`: spaces collapsed, trimmed, cut to 80 characters
- **Answer:** `200 {chat}`; a Codex session's also has `persisted: "codex" | "this_app"`; one taken to type later
  (an approval, a question or a menu open, or something held ahead of it) has `pending: true`, and its
  `chat.pendingHeading` is the name
- **Refusals:** 400 `handle_wrong`; 404 `chat_missing`; 409 `not_open` (an ended session that isn't a
  `claude agents` job: it would be resumed just for that), `tty_missing` (a session the daemon runs
  itself, or one Nebrio can't type into), and the prompt route's 409s; for Codex 502
  `codex_said_no` and Codex's own errors when it isn't reachable (`codex_disabled`, …)
- **Rules:** See Session menu.

#### POST /api/chats/{chat}/end

- **Body:** none
- **Answer:** `200 {chat}`
- **Refusals:** 404 `chat_missing`; 409 `not_job_mode` (no `runsAsJob`), `jobs_refused` (with Claude
  Code's own words)
- **Rules:** `claude stop <job>`, whatever its state; the conversation is kept. Codex: the
  `interrupt` route's Stop. See Session menu.

#### POST /api/chats/{chat}/relaunch

- **Body:** none
- **Answer:** `200 {chat}`, without `engineOutdated` (the next registry read has the new process)
- **Refusals:** 404 `chat_missing`; 409 `not_job_mode` (no `runsAsJob`, and every Codex session),
  `jobs_refused` (with Claude Code's own words)
- **Rules:** `claude respawn <job>`, so the job runs the installed Claude Code. Interrupts a job at
  work. See Session menu.

#### POST /api/chats/{chat}/reboot

- **Body:** none
- **Answer:** `200 {chat}`: `still_launching` until the registry has the new process; a job as `respawn`
- **Refusals:** 404 `chat_missing`; 409 `tty_showing` (a terminal Nebrio doesn't hold), `not_open`
  (nothing runs: its next prompt loads them), `occupied` (one is under way), `tty_occupied` (the
  terminal didn't close; nothing changes), `not_job_mode` (Codex), `jobs_refused` (a job, with Claude
  Code's own words). An older daemon answers 404.
- **Rules:** the same conversation in a new claude, so its MCP servers and settings load afresh. It
  doesn't refuse a session at work: a client asks first. See Session menu. A shared terminal's mode is
  named as Resume's is (the one it had, else `default`, never Bypass). A job's `respawn` takes no mode
  (`claude respawn <id>|--all`); which mode Claude Code brings it back in isn't measured.

#### DELETE /api/chats/{chat}

- **Body:** none
- **Answer:** `200 {success: true, chat}`, the session `over` now, in History; `{topic:"chat.changed"}` goes out. An
  older daemon answers `{success: true}` and sends `chat.gone`.
- **Refusals:** 404 `chat_missing`; 409 `mid_round` (a session that is no job and isn't at rest),
  `tty_showing` (its shared terminal didn't close; nothing is killed. An older daemon also refuses a
  terminal Nebrio doesn't hold with it: a newer one takes that to History and leaves it open),
  `jobs_refused` (Claude Code's own words; `rm` keeps a worktree with unpushed work). An older daemon
  answers 409 `not_job_mode` for a session that is no job, which a client reads as "update that server".
- **Rules:** takes it off Home: `claude rm <job>`; for Codex a running turn stops; for any other session,
  only once it's at rest, a terminal Nebrio doesn't hold left open with its claude running. The
  transcript or thread stays and shows in History. See Session menu.

#### POST /api/chats/{chat}/pick-up

- **Body:** none
- **Answer:** `200 {chat, branchedOff}`: `launching` (or `resting`) on Home; `branchedOff: true` with a copy's id when
  Claude Code says it runs somewhere already. For one running, or one that went on with another agent,
  it just answers as it is.
- **Refusals:** 404 `chat_missing`; 409 `folder_gone` (the folder it ran in has gone, a removed job's
  worktree say; it stays in History; `…/say` on an ended session says the same), `agent_kit_absent` (no
  shared terminals here, through Claude Code or its hooks, and no SDK to run it with), and what starting a
  session can say (`backend_missing`); Codex's own errors when it isn't reachable (`codex_disabled`, …). An older
  daemon answers 404 `nothing_there`.
- **Rules:** as /resume: no prompt, so no turn, and nothing is typed or sent, so it costs nothing until
  the next message. Resume in the apps (owner, 2026-11-16): History's
  long-press menu, an ended session's screen and the desktop's session pane call it; a tap in History still
  only opens a session to read.
  - **Where it runs:** one that ran as a `claude agents` job (with settings.claudeAgents on, on the
    subscription, its transcript there and stamped as a job's, as writing in it requires) comes back as a job;
    anything else in a new shared terminal, `claude --resume <id>`; with no shared terminals here, the server
    takes it over through the SDK and it's `resting` at once. Codex's comes back through its own app-server
    (`thread/resume`, no turn).
  - **Its mode, always named** (since 2026-11-16): the mode it had (`default`, `manual`, `acceptEdits`,
    `auto`, `plan`, `dontAsk`), else `default`: never Bypass, and never left to Claude Code's own default.
    Its model and effort as it had them.
  - **One at a time:** a second call for the same session while one is under way (a double tap, two devices)
    starts nothing: it waits and gets the same answer or refusal. A later one answers the session as it is.
  - See History.

#### POST /api/background-jobs/relaunch

- **Body:** `{refs?: string[]}`
- **Answer:** `200 {hits: [{ref, chore, success, spokenText}]}`
- **Refusals:** 409 `not_job_mode` without settings.claudeAgents
- **Rules:** Restart all. One `claude respawn <job>` after another for every session with
  `engineOutdated` (with `refs`, only those of them), each one's `claude attach` holder ended first;
  never `claude respawn --all`, which restarts current jobs too. A job on the installed Claude Code
  is passed over. `success: false` is a refusal, `spokenText` Claude Code's words either way; a restarted one
  loses `engineOutdated`. It answers once all are done (up to half a minute each), so a client waits
  up to two minutes.

#### GET /api/chats/{chat}/stopped-calls

- **Body:** none
- **Answer:** `200 {stoppedCalls: BlockedCall[]}`, newest first
- **Refusals:** 404 `chat_missing`
- **Rules:** See Blocked calls.

#### POST /api/chats/{chat}/stopped-calls/{call}/again

- **Body:** none
- **Answer:** `200 {chat, addedToUpcoming, stoppedCalls: BlockedCall[]}`
- **Refusals:** 404 `chat_missing`, `no_blocked`; 409 `retrying` (one is on its way), `tty_missing`
  (open in a terminal Nebrio doesn't hold), and the prompt route's 409s (the row stays)
- **Rules:** Allow & retry. See Blocked calls.

#### DELETE /api/chats/{chat}/stopped-calls/{call}

- **Body:** none
- **Answer:** `200 {stoppedCalls: BlockedCall[]}`
- **Refusals:** 404 `chat_missing`, `no_blocked`
- **Rules:** Dismiss. See Blocked calls.

### Routes: session settings

#### POST /api/chats/{chat}/ask-mode

- **Body:** `{askMode}`: `fallback` (also when absent), `acceptEdits`, `tier`, `automatic`,
  `bypassPermissions`; for Codex `read-only` or `workspace-write`
- **Answer:** `200 {chat, takesEffect?: "immediately" | "following_round"}`
- **Refusals:** 400 `ask_mode_wrong`; 404 `chat_missing`; 409 `dialog_open` (a dialog is open),
  `ask_mode_not_offered` (a mode that can't be reached, such as Bypass while
  `chat.canSkipAsking` is false; refused without pressing a key), `tty_occupied` (a job's attach
  fails to open or shows another session, and no key is pressed; or the terminal didn't respond),
  `runs_in_tty` (a terminal Nebrio doesn't hold: use Shift+Tab in it)
- **Rules:**
  - Sessions the daemon runs, and Codex, apply it from the next turn when a turn is in progress (a
    running query can't switch mode): `takesEffect: "following_round"`. Otherwise it is
    `"immediately"`. The Android app tells the person which.
  - A shared terminal switches by Shift+Tab, and has no `takesEffect`.
  - A `claude agents` job (`runsAsJob`) without a terminal gets one first: `claude attach <job>`
    (which wakes a stopped one), or the attach holder it has unless that drifted to another job or
    the agent list.
  - The Android app offers the mode picker for such a job, and the model and effort ones.

#### POST /api/chats/{chat}/llm

- **Body:** `{llm: string | null, okToPay?: true, okToSwitch?: true, depth?: string}`. `llm` is a
  `ModelOption.setTo` (or its `llm` id) from `GET /api/llms` for the session's provider, or `null`
  (also `"default"`) for the provider's default. For Codex, `llm` is a `CodexModel.setTo`.
  `okToSwitch` means the owner chose Switch on Claude Code's "Switch model?" (see A session's
  model); older servers ignore it. `depth` is for Codex only, and is one of that model's efforts.
- **Answer:** `200 {llm, chat, takesEffect: "immediately" | "following_round"}`
- **Refusals:** 400 `llm_unknown`, `depth_unknown` (Codex); 404 `chat_missing`; 405 `wrong_verb`
  (not POST); 409 `occupied` (with `obstacle` inside the `refusal` object: `permit_open`,
  `dialog_open`, `unsent_text` + `unsentText`, `still_launching`, `tty_occupied`), `tty_llm` (a
  terminal Nebrio doesn't hold: type /model in it), `paid_needs_ok`, `confirm_switch` (Claude
  Code asked "Switch model?" and got "No, go back"; `heading` and `caution`, in Claude Code's
  words, are inside the `refusal` object; `protocol/fixtures/rest-session-model-confirm.json`)
- **Rules:** See A session's model.

#### POST /api/chats/{chat}/depth

- **Body:** `{depth, okToSwitch?: true}`: `low`, `medium`, `high`, `xhigh` or `upper`.
  `okToSwitch`: the owner said Switch to Claude Code's "Change effort level?" (see A session's
  effort); a server from before it ignores it.
- **Answer:** `200 {depth, chat, takesEffect: "immediately" | "following_round"}`
- **Refusals:** 400 `depth_unknown`; 404 `chat_missing`; 405 `wrong_verb` (not POST); 409
  `occupied` (with `obstacle`: `permit_open`, `dialog_open`, `unsent_text` + `unsentText`,
  `still_launching`, `tty_occupied`), `tty_depth` (a terminal Nebrio doesn't hold: type /effort
  in it), `not_open` (the session has ended), `engine_cannot` (Codex, whose effort goes with
  `…/llm`), `confirm_switch` (Claude Code asked "Change effort level?" and got "No, go back";
  `heading` and `caution`, as for the model; `protocol/fixtures/rest-session-effort-confirm.json`)
- **Rules:** See A session's effort.

### Routes: terminals and held prompts

#### POST /api/chats/{chat}/tty

- **Body:** `{}`
- **Answer:** `200 {ttyRef, link}`. `link` is a path, `/api/ttys/{tty}/live?ticket=…`, on the route
  in use: a single-use, one-minute WebSocket address tied to this device. See Terminal socket.
- **Refusals:** 409 `tty_missing` (the session isn't in a shared terminal).
- **Rules:** a Codex session without a terminal gets one: `codex resume` in a new shared terminal.

#### POST /api/chats/{chat}/show-window

- **Body:** `{}`
- **Answer:** `200 {program, beforehand}`: the shared terminal opened in a window on the server, or brought
  forward.
- **Refusals:** 409 `tty_missing`; 501 `feature_missing` with `capability: "showWindow"` (a server with no
  screen: see Mac-only features).
- **Rules:** a Codex session without a terminal gets one, as above.

#### PUT /api/chats/{chat}/parked/{parked}

- **Body:** `{content}`: the held prompt's new words, trimmed. Its files are kept. It's no longer being
  edited. Or `{openForChange: boolean}` alone: the owner opened it to change it, or stopped without changing it.
- **Answer:** `200 {chat}`
- **Refusals:** 400 `nothing_given`; 404 `chat_missing`, `parked_missing` (sent or removed already); 409 `sending`
  (being typed right now). `parked_missing` and `sending` also put a notice in the chat saying so.
- **Older server:** `{openForChange}` alone is 400 `nothing_given`. A client then edits without the hold, as it did.
- **Rules:** see Held prompts.

#### DELETE /api/chats/{chat}/parked/{parked}

- **Body:** none.
- **Answer:** `200 {chat}`: the prompt is taken back, never sent.
- **Refusals:** 404 `chat_missing`, `parked_missing`; 409 `sending`. As for PUT, with the notice.
- **Rules:** see Held prompts.

#### DELETE /api/chats/{chat}/upcoming/{entry}

- **Body:** none.
- **Answer:** `200 {chat}`: that entry of `chat.upcoming` is gone, never sent. The others stay, in order.
- **Refusals:** 404 `chat_missing`, `no_queued` (Claude has it, with a notice in the chat saying so);
  409 `unsent_text` (unsent words in the terminal; `unsentText` has them), `dialog_open` (a dialog there),
  `upcoming_unreadable`, `tty_missing`, `tty_occupied`. Nothing has moved after a 409.
- **Rules:** see Taking a prompt out of the queue.

#### POST /api/chats/{chat}/upcoming/{entry}/reopen

- **Body:** `{}`
- **Answer:** `200 {chat, parkedRef, content}`: the entry is now the held prompt `parkedRef`, `openForChange`, and
  `content` is its words, whole (`chat.upcoming` cuts them at 300 characters).
- **Refusals:** as for DELETE.
- **Rules:** see Taking a prompt out of the queue. It's finished with `PUT …/parked/{parked}`.

### Routes: approvals

#### POST /api/permits/{permit}

- **Body:** `ApprovalAnswer`
- **Answer:** `200 {success: true}`
- **Refusals:** 400 `verdict_wrong` (not `allow`, `refuse`, `remember` or `chat`); 400 `bad_scope`,
  `rule_unreadable` (an Always's `reach` and `policies`: see Approvals, "What Always covers"); 409 `settled_already`
  (already answered)
- **Rules:** see Approvals.

#### POST /api/chats/{chat}/grant-all

- **Body:** `{refs: string[]}`, 1 to 50 ids of `[\w-]{1,64}`
- **Answer:** `200 {granted: string[], vanished: string[]}`: each ask named is answered as its own
  Allow; an id no longer waiting comes back in `vanished`
- **Refusals:** 400 `ref_list_wrong` (none, over 50, not ids, or one still waiting that is another
  session's or not a tool's: nothing is answered then); 404 `chat_missing`
- **Rules:** see Approvals, "Allow these N".

### Routes: agents and transcripts

#### GET /api/chats/{chat}/workers

- **Body:** none
- **Answer:** `200 {workers: Agent[], pipelines: Workflow[], processes: Shell[]}`: the agents its main
  agent started, the workflows of them and its background commands (all that run or may, and the most
  recent others up to 30), newest first. An older server has no `processes`: a client takes none.
- **Refusals:** 404 `chat_missing`
- **Rules:** the 60 latest agents, plus any that are still running; older ones only show in their
  workflow's counts. Earlier attempts at a workflow step are left out. See Agents and workflows.

#### GET /api/chats/{chat}/workers/{worker}/posts

- **Query:** `most` (1–1000, default 200); `fromMark` (the `cursor` of an earlier answer)
- **Body:** none
- **Answer:** `200 {posts: Event[], pageMark: string, whole: boolean, launching?: true}`
- **Refusals:** 400 `unknown_engine` (not `a` and 16 hex digits); 404 `chat_missing`; 404 `engine_missing` (no
  such agent file; its message names the machine: "isn't on the server" on Linux, "on the Mac" on a
  Mac)
- **Rules:** the agent's own transcript, read the same way as a session's, and read-only. The
  first `user` event is its task and always stays first, whatever the limit; the last `assistant`
  event is its report.
  - `whole: true`: the most recent `most` events, which replace whatever the client holds.
  - With `fromMark`: `whole: false`. The reply holds just the events that were added or changed
    since that point, in the order of the transcript. An event whose `ref` the client already has
    replaces that one; a new event is appended. If nothing changed, there are none.
  - A cursor from a different read (the file was rewritten, the daemon restarted, or the cache
    evicted it), a malformed cursor, or more changes than `most` gives `whole: true`.
  - An agent the session has as running, started less than 2 minutes ago, whose file Claude Code
    hasn't written yet answers `{posts: [], pageMark: "", whole: true, launching: true}`. The Android
    app shows "Starting up…" and asks again every 1.5 s, keeping nothing of it.
  - The Android app sends its cursor while the agent is running, and fetches the whole transcript
    one last time when the agent finishes.

### Routes: deferred messages

Every route here takes what sending a prompt takes: a paired device or the admin token. See Deferred
messages for the `Deferred` type and what each state means. A refusal's `refusal.cause` is one of:
400 `chat_unusable`, `words_wrong`, `bad_when`, `in_the_past`, `setting_wrong`, `upload_list_wrong`, `destination_wrong`
(neither a session nor a new session, both, or `startChat` not a folder and an agent), `ask_mode_wrong`,
`workspace_not_given`, `workspace_missing` (a folder New session would refuse); 403 `confirm_run` (see the route);
404 `nothing_there`; 409 `over_count`, `in_flight`, `skip_asking_as_root`; 410 `upload_missing`.

#### GET /api/later

- **Query:** `chat`: one session's id. Without it, all of them, new-session items included.
- **Answer:** `200 {scheduled: Deferred[], onHold: boolean}`, oldest first.

#### POST /api/later

- **Body:** `{chatRef: string, content: string, schedule: When, uploads?: string[]}`, or instead of
  `chatRef` `startChat: {directory, engine, askMode, heading}`. `uploads` as a prompt's: paths
  from `POST /api/uploads`, up to 10 (see Attachments). `content` may be empty when there are files.
- **Answer:** `200 {planned: Deferred}`
- A session that doesn't exist isn't a refusal here: the item is made, and fails with `chat_gone`.
- **`startChat`** is checked as New session checks a folder and a mode: the folder must exist
  (`workspace_missing`), the mode must be one of Claude Code's five or Codex's two (`ask_mode_wrong`, which refuses
  a mode New session itself would pass through, such as `dontAsk`). `askMode: null` means the
  agent's own default as New session offers it, never Bypass (below). **`bypassPermissions` needs
  `confirmRun: true`** beside it, else 403 `confirm_run`, on POST and PUT alike: the app's Bypass
  think-twice card is what sends it.

#### PUT /api/later/{entry}

- **Body:** `{content?: string, schedule?: When, uploads?: string[], startChat?: NewSession, confirmRun?: boolean}`.
  `startChat` changes where a new-session item starts; an item can't change between the two kinds
  (`destination_wrong`). `content` alone keeps the files;
  `uploads` replaces them (the list is what stays, so removing one sends the others) and keeps the
  words. A path already on the item isn't refused for having gone, so the others can still be removed.
  Leaving neither words nor files is refused with `words_wrong`.
- **Answer:** `200 {planned: Deferred}`. Its failures and hold are cleared and its condition worked out again.

#### DELETE /api/later/{entry}

- **Answer:** `200 {success: true}`

#### POST /api/later/{entry}/again

- **Answer:** `200 {planned: Deferred}`: a `wasParked` or `brokeCount` item goes back to trying.

#### POST /api/later/{entry}/deliver-now

- **Answer:** `200 {planned: Deferred}`. A one-time item waits for nothing more: it goes as soon as the
  session can take it. A repeating item stays on its schedule, and `planned` is a new one-time copy.

#### POST /api/later/hold-all

- **Body:** `{onHold: boolean}`
- **Answer:** `200 {onHold: boolean}`. While paused, what's ready waits; resuming sends it.

### Routes: account and provider moves

#### POST /api/identity/verify

- **Body:** `{}`
- **Answer:** `200 {identity: Account}`
- **Rules:** asks `claude auth status` now, at most once in 10 s (sooner: the last answer). See
  Account.

#### POST /api/identity/signin

- **Body:** `{place?: "handset" | "computer", signinWay?: "plan_signin" | "console", anew?: boolean}` (none:
  `"handset"`, `"plan_signin"`, `false`)
- **Answer:** `200 {identity: Account}`
- **Refusals:** 400 `place_wrong`, `bad_method`; 409 `needless` (the account is ok, without `anew`),
  `claude_missing` (Claude Code isn't installed); 501 `feature_missing` `{capability: "showWindow"}` (`where:
  "mac"` on Linux)
- **Rules:** signs Claude Code back in, inside a login holder; `identity.signinFlow` tracks it.
  While a sign-in is running (not `broke`), this request gets that same one, whatever it asks for:
  cancel it to choose differently. See Signing in again, under Account.

#### POST /api/identity/signin/passcode

- **Body:** `{passcode}`
- **Answer:** `200 {success}`
- **Refusals:** 400 `passcode_wrong` (incomplete, or from another sign-in's page); 409
  `signin_missing`, `unprepared` (8 s passed without the code prompt appearing, or a code is still
  being sent or checked)
- **Rules:** types the code from the sign-in page (`<code>#<state>`) into the running sign-in.

#### DELETE /api/identity/signin

- **Body:** none
- **Answer:** `200 {success}`
- **Rules:** stops the sign-in (`signinFlow: null`).

#### POST /api/chats/{chat}/backend

- **Body:** `{backendRef}`
- **Answer:** `200 {chat, branchedOff: boolean}`
- **Refusals:** 404 `chat_missing`, `backend_missing`; 405 `wrong_verb` (not POST); 409
  `backend_unchanged`, `occupied` (Claude is working or waiting on an approval or dialog, though
  Claude Code's own dialog in a session stopped by a limit doesn't count; or a move of this session
  hasn't finished), `tty_occupied`, `engine_cannot` (Codex)
- **Rules:** continues the conversation on another configured provider. `branchedOff`: in a new session,
  which `chat` is. See Another provider, under Account.

### Routes: usage and rewind

#### GET /api/allowance

- **Body:** none
- **Answer:** `200 Usage`

#### POST /api/allowance/recheck

- **Body:** `{}`
- **Answer:** `200 {allowance: Usage}`
- **Rules:** takes a new look at Claude Code's /usage screen for the per-model weeks, and reads the
  5-hour window and the week. It replies when finished (5–30 s), and joins a look that is already
  running. If one began in the last 30 s, or the account is signed out, it replies at once with
  the usage as it stands. See Per-model weeks.

#### GET /api/chats/{chat}/spend

- **Body:** none
- **Answer:** `200 {spend: SessionUsage}`
- **Refusals:** 404 `chat_missing`; 405 `wrong_verb`
- **Rules:** gives the plan's windows along with the session's model, the fill level of its
  context window, and the tokens used with their cost. See Session usage, the to-do list and Rewind.

#### GET /api/chats/{chat}/checklist

- **Body:** none
- **Answer:** `200 {checklist: Todo[], revisedTime: number | null}`
- **Refusals:** 404 `chat_missing`; 405 `wrong_verb`
- **Rules:** whatever state Claude's to-do list was left in by its last TodoWrite or task tool
  calls. Codex sessions get an empty list, as does a session where Claude never made one. See
  Session usage, the to-do list and Rewind.

#### POST /api/chats/{chat}/go-back

- **Body:** `{postRef}`
- **Answer:** `200 {chat: Session, content, documents: Attachment[], originalStays: string | null}`
- **Refusals:** 400 `sentence_missing` (no `postRef`); 404 `chat_missing`, `sentence_missing` (no such `user`
  event); 405 `wrong_verb`; 409 `needs_opening_words`, `nothing_there`, `history_unsaved`, `branch_off_failed`,
  `agent_kit_absent` (see Claude Code's SDK), `engine_cannot` (Codex)
- **Rules:** a copy from just before that `user` event replaces the session on every list. `content`
  and `documents` are the message, for the prompt box. `originalStays`: null, or the words to show when
  the old one couldn't be stopped and stays. An older server has no such field, and always leaves
  it. See Rewind.

### Routes: Codex and switching

#### GET /api/codex-engine

- **Body:** none
- **Answer:** `200 {codex: Codex | null}`

#### POST /api/codex-engine

- **Body:** `{isOn: boolean}`
- **Answer:** `200 {codex}`
- **Refusals:** 400 `setting_wrong`; 400 `start_mode_moved` (a body with `startMode` but no
  `isOn`: see `POST /api/claude-engine`); 409 `codex_missing` (turning Codex on when it isn't
  installed or is too old)
- **Rules:** Codex on or off for Nebrio. See Codex (a second agent).

#### POST /api/codex-engine/recheck

- **Body:** `{}`
- **Answer:** `200 {codex}`
- **Rules:** Codex's account and limits read now.

#### GET /api/codex-engine/llms

- **Query:** `recheck=1` (read now)
- **Body:** none
- **Answer:** `200 {llms: CodexModel[]}`
- **Refusals:** 409 `codex_disabled`, `codex_missing`, `codex_outdated`; 503 `codex_unreachable`
- **Rules:** Codex's models for the pickers, read at most once an hour. Which is its default
  (`isUsual`, with its `usualEffort`) is `config.toml`'s `model` as Codex's `config/read` says it on
  every ask, over the connection that's up, since the Default model card or a `/model` in Codex's own
  terminal can change it; Codex's own default when none is set or the one set isn't listed. A config
  that can't be read then keeps the rows as they were.

#### POST /api/claude-engine

- **Body:** `{asJobs?: boolean, loginContinue?: boolean}`, at least one
- **Answer:** `200 {claude}` (the snapshot's `claude`)
- **Refusals:** 400 `setting_wrong`; 400 `start_mode_moved` (a body with `startMode` and neither of those: an older app's row)
- **Rules:** `asJobs`: sessions in `claude agents` on or off (`settings.claudeAgents`, see Session
  menu). `loginContinue`: sessions the lost login stopped carry on by themselves once it's back, on
  unless set to false (`settings.loginContinue`, see After signing in again). Saved and taken at
  once, without a restart. Every client hears `{topic:"claude.changed"}`.
- **What a form opens on:** the snapshot's `claude.startMode` and `codex.startMode`, read by the daemon from the agent's
  own user-level file, for that one purpose, through the fixed list (`daemon/src/start-modes.ts`). There's no route to
  set it: changing it is `PUT /api/engines/preferences` on `permissions.defaultMode` or `sandbox_mode`, the JSON tab, or the
  file itself. Any of those reaches every client as `{topic:"claude.changed"}` or `{topic:"codex.changed"}`: at once from a route here, within
  about 3 seconds from a terminal or by hand. `POST /api/chats` still takes the mode each session names and checks it as
  before, and a form always names one, so `--permission-mode default` holds against whatever the file says.

  | | The file says | It opens on |
  |---|---|---|
  | Claude Code | `default`, `acceptEdits`, `plan`, `auto` | That |
  | Claude Code | `bypassPermissions`, `dontAsk`, `manual`, a word it doesn't know, not set; the file missing, malformed or unreadable | `default` |
  | Codex | `sandbox_mode = "workspace-write"`, with `approval_policy` `on-request` or not set | `workspace-write` |
  | Codex | Anything else: `read-only`, `danger-full-access`, approval `never`, `untrusted`, `on-failure` or a table, not set; the file missing, malformed or unreadable | `read-only` |

  A client checks again as it reads (`ChatDefaults.startsIn`). With no `startMode`, an older daemon: Ask, and for Codex
  that device's last mode. v0.27.0's daemon still sends what it kept, and a client opens on that.
- **An app from v0.27.0** still sends two fields, and neither writes anything. `startMode` alone, here or on
  `POST /api/codex-engine`, is refused with `start_mode_moved`, whose words its row shows. `moveStartMode` alone answers
  `200 {claude}` with nothing changed, so it stops trying and forgets its old value. Beside a real field, each is
  ignored as any unknown field is.

#### POST /api/chats/{chat}/move-engine/dry-run

- **Body:** `{toward: "claude" | "codex", carryOver?: "latest" | "whole" | "nothing"}` (none: `latest`)
- **Answer:** `200 {content, turnCount, length, byteCap}`
- **Refusals:** 400 `unknown_engine`, `carry_over_wrong`; 404 `chat_missing`; 409 `engine_unchanged`
- **Rules:** prepares the text that a switch to the other agent would take with it, so the owner
  can review and edit it. `latest`: the latest 20 messages, the owner's and the agent's, with one
  line for each tool in between. `whole`: the whole conversation, earlier switches included, oldest
  first. Past `byteCap` (96 KB, UTF-8), the oldest messages are dropped first. See Switching
  agents.

#### POST /api/chats/{chat}/move-engine

- **Body:** `{toward, content, llm?, depth?, askMode?}`. `content` may be edited or empty. `depth`
  counts only for a switch to Codex.
- **Answer:** `200 {chat}`, the new session
- **Refusals:** 400 `unknown_engine`, `ask_mode_wrong`; 404 `chat_missing`; 409 `occupied`
  (working, starting, waiting for an answer, or with a queue: the Android app offers Stop),
  `moved_on` (with `toward`, where it went), `tty_chat` (a Claude Code open in a terminal Nebrio
  doesn't hold), `engine_unchanged`, `codex_missing`; 413 `window_overflow` (with `byteCap`). See
  Switching agents.

#### POST /api/chats/{chat}/carry-on

- **Body:** `{engaged: boolean}`
- **Answer:** `200 {chat}`. Already as asked: 200, nothing done.
- **Refusals:** 400 `switch_value_wrong`; 404 `chat_missing`; 409 `engine_cannot` (Codex),
  `cap_not_hit` (nothing to continue from: no `heldUp.pickUp`, or it is `due`, or Claude is
  working again), `cannot_carry_on` (`canSchedule` or `canAbort` is false, or Claude Code doesn't
  offer it for this limit), `permit_open` (an approval is open), `dialog_open` (some other menu or
  dialog in the terminal, or a change already under way), `unsent_text` (the terminal holds unsent
  text, given in `unsentText`), `ok_missing` (Claude Code didn't confirm within 4 s; nothing
  changed), `tty_occupied`, `tty_missing`
- **Rules:** sets whether the session continues by itself after its limit. See Auto-continue.

#### POST /api/chats/{chat}/proceed

- **Body:** `{cause?: "owner_gone" | "cap_hit"}`
- **Answer:** `200 {chat, addedToUpcoming, branchedOff?}`
- **Refusals:** those of `POST /api/chats/{chat}/say`; 409 `engine_cannot`
  (`cause: "cap_hit"` on Codex)
- **Rules:** with no reason, or with `"owner_gone"`, it sends
  "I'm back. Please continue where you left off." A reason of `"cap_hit"` sends the
  after-limit continuation (see Auto-continue), or the after-sign-in one (see After signing in
  again) when the login stopped the session. The message shows as a notice row; once its turn
  begins, the session's ready card disappears.

### Routes: projects, providers and models

#### GET /api/workspaces

- **Body:** none
- **Answer:** `200 {workspaces: Project[], topFolder}`

#### POST /api/workspaces

- **Body:** `{handle, isRepo?: boolean}`: `isRepo` defaults to true
- **Answer:** `200 {workspace: Project}`
- **Refusals:** 400 `failure_inside` (no name left after cleaning)
- **Rules:** Creates `<root>/<name>`. The name is trimmed, `/`, `\` and `:` become `-`, leading dots
  go. A folder already there is kept and answered. `isRepo`: `git init` in a new folder. Goes out as
  `workspaces.changed`.

#### GET /api/backends

- **Body:** none
- **Answer:** `200 {backends: Provider[]}`

#### POST /api/backends

- **Body:** `ProviderInput`
- **Answer:** `200 {backend, trial: ProviderCheck | null, keyLost: false}`
- **Refusals:** 400 `unknown_category`, `endpoint_missing`, `address_wrong`, `address_not_safe`,
  `key_shape_wrong`, `handle_wrong`
- **Rules:** See Providers. A new key or address is checked before the answer. Goes out as
  `backends.changed`.

#### PUT /api/backends/{backend}

- **Body:** `ProviderInput`
- **Answer:** `200 {backend, trial: ProviderCheck | null, keyLost: boolean}`
- **Refusals:** the same as `POST /api/backends`; 404 `backend_missing`
- **Rules:** `keyLost` means the address moved to another host and no new key was given, so the
  stored key was thrown away ("Paste the key for the new address"). For the built-in provider,
  only its models can be changed. Clears the provider's `standing`. Broadcast as
  `backends.changed`.

#### DELETE /api/backends/{backend}

- **Body:** none
- **Answer:** `200 {success}`
- **Refusals:** 400 `built_in_stays` (the built-in `anthropic`); 404 `backend_missing`
- **Rules:** See Providers, "A deleted provider". Goes out as `backends.changed`.

#### POST /api/backends/try

- **Body:** `{category?, endpoint?, secretKey?, handle?, ref?}`. `ref` names an existing provider;
  if no key is sent, that provider's stored key is used, and only at the provider's own host.
- **Answer:** `200 {trial: ProviderCheck}`
- **Refusals:** 400 `unknown_category`, `endpoint_missing`, `address_wrong`, `address_not_safe`,
  `key_shape_wrong`; 404 `backend_missing`
- **Rules:** tests an address and a key without storing either (the Check in the editors; see
  Providers).

#### POST /api/backends/{backend}/try

- **Body:** `{}`
- **Answer:** `200 {backend}`
- **Refusals:** 409 `credit_unknown` (a provider without a balance to read)
- **Rules:** reads the balance straight away (OpenRouter). It reads at most once every 10 s;
  otherwise it gives the latest reading.

#### GET /api/llms

- **Query:** `backend`: only that one
- **Body:** none
- **Answer:** `200 {backends: ModelList[]}`, in the providers' order
- **Rules:** The models each provider offers, for the new-session sheet. See Models.

### Routes: agents' settings

All four take a paired device's token only: the admin token and the local API get 401 `not_signed`.
An older daemon answers 404 to each. The first three: see Agent settings.

#### GET /api/engines/preferences

- **Body:** none
- **Answer:** `200 AgentSettingsReply`: a fixed list of Claude Code's and Codex's user-level settings,
  and what can be changed, with Claude Code's effort per model beside the list. Always a 200, whatever
  state the files are in.
- **Rules:** waits up to 3 s for Codex's models; without them, Codex's `model` isn't offered. Claude Code's
  are whatever's known at once, never waited for.

#### PUT /api/engines/preferences

- **Body:** `{engine, field, setTo, expected}`. `expected` is the reply's `digest`, or null for a file
  that isn't there yet. `setTo` may be null only for a model's effort or either agent's `model`, to take it out. Or, for a
  permission rule, `{engine, policy, expected, userSure?, asTyped?}`: see Permission rules.
- **Answer:** `200 SettingChange`. A change goes out as `{topic:"preferences.changed"}`.
- **Refusals:** see Agent settings, "Changing one", and Permission rules.
- **Rules:** one key of the shorter list, or a model's effort. The server flags `loosened`; confirming with
  the owner is the client's part.

#### POST /api/engines/preferences/revert

- **Body:** `{engine, expected, userSure?}`. `userSure` counts only for a change to the permission rules.
- **Answer:** `200 {success: true, engine, field, digest: string | null, loosened}`; `digest` is null when the
  change had made the file, and it's gone again. Goes out as `{topic:"preferences.changed"}`.
- **Refusals:** 400 `malformed_request`, `unknown_engine`, `bad_expected`; 403 `confirm_needed` (the rules, when
  going back would loosen them); 409 `file_changed`,
  `nothing_to_undo`, `undo_refused`, `file_is_link`, `file_read_only`, `file_unreadable`, `folder_missing`;
  500 `write_failed`
- **Rules:** that agent's last change put back, one step. See Agent settings, "Undo".

#### GET /api/chats/{chat}/tool-servers

- **Body:** none
- **Answer:** `200 SessionMcpReply`: the MCP servers set up for that session's folder, from an
  allow-list, read-only.
- **Refusals:** 404 `chat_missing`; 409 `not_claude` (a Codex session)
- **Rules:** see A session's MCP servers.

#### GET /api/chats/{chat}/tool-servers/connected

- **Query:** `recheck=1`: where the rows come from a process of the daemon's own (`remainder`, `watched`, `over`, a thread not loaded), not its 20 s of memory.
- **Answer:** `200 SessionMcpLive`. A terminal that can't be read this time is still 200, with `missedNote` and no rows.
- **Refusals:** 401 `not_signed` (a paired phone only); 404 `chat_missing`. An older daemon answers 404 `nothing_there`.
- **Rules:** see A session's MCP connections.

#### GET /api/chats/{chat}/tool-servers/connected/tool-list

- **Query:** `handle`
- **Answer:** `200 { handle, fromRunning, functions: { handle, sideEffectFree?, destructive?, openWorld? }[] }`
- **Refusals:** 400 `handle_wrong`; 404 `chat_missing`, `no_server`; 409 as a terminal's `missedNote` codes.

#### POST /api/chats/{chat}/tool-servers/connected

- **Body:** `{ intent: "reconnect" | "switch_on" | "switch_off", handle }`
- **Answer:** `200 SessionMcpActed`, and `{topic:"preferences.changed"}` to the other phones. A reconnect waits for the server: up to 45 s and a read back.
- **Refusals:** 400 `unknown_intent`, `handle_wrong`; 404 `chat_missing`, `no_server` (not in this session: one added or approved since it started needs Restart session); 409 `dialog_open`, `unsent_text`, `still_launching`, `undelivered`, `tty_occupied`, `unseen`, `tty_missing`, `cut_name`, `permit_needed`, and `not_here` (what nothing here reaches: a terminal not shared, an ended session, a reconnect between turns, Codex with no connection to its app-server).
- **Rules:** see A session's MCP connections.

### Routes: agents' MCP servers

All of these take a paired device's token only: the admin token and the local API get 401
`not_signed`. An older daemon answers 404 `nothing_there` to each. Rules: see An agent's MCP servers.

Every entry below can also refuse with what's common to them, not repeated:

| Status | Code | When |
|---|---|---|
| 400 | `unknown_engine` | `engine` isn't `claude` or `codex`. It has no default, in the query or the body |
| 400 | `unparsable_text`, `malformed_request` | A body that isn't JSON, or isn't an object |
| 404 | `folder_missing` | A `directory` the daemon doesn't know (An agent's MCP servers, "Folders"). Not for Codex, which doesn't look at it |
| 409 | `claude_missing`, `codex_missing` | That agent isn't installed, for a route that runs it |
| 409 | `codex_outdated` | The Codex found is older than Nebrio's floor (`CODEX_MIN`, 0.163.0), or won't say its version. With `foundRelease` (a string, or null) and `leastRelease` beside `cause` and `sentence`. It isn't run, except for `--version` |
| 502 | `cli_failed` | The agent's command failed: its own line, cleaned |
| 502, 504 | `codex_failed`, `codex_said_no`; `too_slow` | Codex's short-lived app-server stopped or refused, or took over 30 s |

A change answers once it's done, and goes out as `{topic:"preferences.changed", engine}`. A refusal doesn't.

#### GET /api/engines/tool-servers

- **Query:** `engine`
- **Body:** none
- **Answer:** `200 McpList`
- **Rules:** starts nothing. Claude Code's come from the files; trouble with its config file is
  `condition`, not a refusal.

#### GET /api/engines/tool-servers/health

- **Query:** `engine`; `directory` (an id; none: `home`); `recheck=1` (not what's kept)
- **Body:** none
- **Answer:** `200 McpStatus`
- **Rules:** starts the servers, as a session there would. Kept 20 seconds per folder unless `newUnits=1`,
  and forgotten when a route here changes something (for Codex, not a sign-in finishing). See An agent's
  MCP servers, "Status and tools".

#### GET /api/engines/tool-servers/one

- **Query:** `engine`, `handle`; for Claude Code `reach`, and `directory` for `local`, `workspace` or a scope no
  file holds
- **Body:** none
- **Answer:** `200 McpServerPage`
- **Refusals:** 400 `handle_wrong`, `bad_scope` (Claude Code; no `reach` is one); 404 `no_server`
- **Rules:** never a value of an env var or a header. A scope no file holds asks a process, as the status
  does.

#### GET /api/engines/tool-servers/tool-list

- **Query:** as `GET /api/engines/tool-servers/one`, with `directory` looked at for every scope
- **Body:** none
- **Answer:** `200 McpTools`. What can't be had is `whyNot` with empty lists, not a refusal.
- **Refusals:** 400 `handle_wrong`, `bad_scope` (Claude Code); 404 `no_server` (Claude Code)
- **Rules:** starts that one server, unless it's off or nobody approved it. Tools are never called. See
  An agent's MCP servers, "Status and tools".

#### POST /api/engines/tool-servers

- **Body:** `McpForm`
- **Answer:** `200 {success: true, handle, reach, digest}`
- **Refusals:** 400 `bad_scope` (Claude Code), `handle_wrong`, `bad_transport`, `bad_command`, `bad_args`,
  `address_wrong`, `bad_pairs`, `bad_pair_name`, `bad_pair_value`, `nothing_to_keep`, `masked_unknown`,
  `bad_oauth`, `wait_limit_wrong`, `too_big`, `bad_bearer` (Codex), `codex_no_oauth` (Codex); 403 `confirm_run`;
  409 `taken_already`, `file_is_link`
- **Rules:** see An agent's MCP servers, "The form" and "What a change runs".

#### PUT /api/engines/tool-servers

- **Body:** `McpForm` with `expected`
- **Answer:** `200 {success: true, handle, reach, digest}`
- **Refusals:** as `POST`, without `taken_already`; 404 `no_server`; 409 `file_changed`
- **Rules:** a name and a scope can't change. For Claude Code it's a remove and an add, and if the add
  fails the old entry goes back; a form that changes nothing and has no client secret writes nothing.

#### POST /api/engines/tool-servers/drop

- **Body:** `{engine, reach, directory?, handle, expected}`
- **Answer:** `200 {success: true, handle, reach, digest: null}`
- **Refusals:** 400 `bad_scope` (Claude Code), `handle_wrong` (Codex); 404 `no_server`; 409 `file_changed`,
  `file_is_link`
- **Rules:** no `confirmRun`: it stops something running, and Undo can put it back.

#### POST /api/engines/tool-servers/revert

- **Body:** `{engine, confirmRun?}`
- **Answer:** `200 {success: true, handle, reach, operation}`
- **Refusals:** 403 `confirm_run` (what it puts back runs something: the list's `undo.needsCheck`); 409
  `nothing_to_undo`, `file_changed`
- **Rules:** the last add, edit or remove, one step, while the entry is what that change left.

#### POST /api/engines/tool-servers/switch-on-off

- **Body:** `{engine, handle, directory?, isOn}`
- **Answer:** `200 {success: true, handle, isOn}`
- **Refusals:** 400 `handle_wrong`, `malformed_request` (`isOn` isn't a boolean); 404 `no_server` (Codex); 409
  `permit_needed` (Claude Code: a project's, not approved); 502 `not_saved` (Claude Code: it said yes, and its
  file never showed it, also from a second process: the server is as it was, and the message says which way)
- **Rules:** Claude Code: for that folder, through its own writer, and a 200 means its file says so: the answer waits for
  that, up to 8 seconds per process. Codex: the server's `isOn`, for everywhere. A session already running keeps what it has.

#### POST /api/engines/tool-servers/relink

- **Body:** `{engine, handle, directory?}`
- **Answer:** `200 {success: true, connector: LiveServer | null}`, its state from a fresh look; null: it isn't
  in the answer
- **Refusals:** 400 `handle_wrong`; 409 `permit_needed` (Claude Code)
- **Rules:** Claude Code: a new process's reconnect, which doesn't reach a running session. Codex: its
  reload on the daemon's connection, if it has one, then a fresh look.

#### POST /api/engines/tool-servers/trust

- **Body:** `{engine, handle, directory?, approved, confirmRun?}`
- **Answer:** `200 {success: true, handle, permit: "approved" | "turned_down"}`
- **Refusals:** 400 `handle_wrong`, `malformed_request` (`approved` isn't a boolean); 403 `confirm_run` (yes
  without it); 404 `no_server` (not in that folder's `.mcp.json`); 409 `not_trusted` (yes, in a folder
  not yet trusted), `file_is_link`, `file_malformed`, `file_changed`, `not_for_codex`; 500 `write_failed`
- **Rules:** see An agent's MCP servers, "Approving".

#### POST /api/engines/tool-servers/forget-trust

- **Body:** `{engine, directory?}`
- **Answer:** `200 {success: true}`
- **Refusals:** 409 `not_for_codex`
- **Rules:** `claude mcp reset-project-choices` in that folder: every yes and no there goes, and each
  server asks again.

#### POST /api/engines/tool-servers/signin

- **Body:** `{engine, handle, directory?}`
- **Answer:** `200 {success: true, finished: false, signinFlow, link}`, the page to open; or
  `200 {success: true, finished: true, phrase?}` when there's no sign-in to do
- **Refusals:** 400 `handle_wrong`; 409 `tty_missing`; 504 `too_slow` (no page within 30 s)
- **Rules:** see An agent's MCP servers, "Signing in".

#### POST /api/engines/tool-servers/signin/complete

- **Body:** `{engine, signinFlow, ip}`
- **Answer:** `200 {success: true}`
- **Refusals:** 400 `bad_address` (not http or https on `localhost`, `127.0.0.1` or `[::1]`); 404
  `signin_missing`; 409 `still_waiting` (not finished after 30 s; the sign-in stays open)
- **Rules:** see An agent's MCP servers, "Signing in".

#### POST /api/engines/tool-servers/signin/abandon

- **Body:** `{engine, signinFlow}`
- **Answer:** `200 {success: true}`, also for a sign-in that's already gone

#### POST /api/engines/tool-servers/signout

- **Body:** `{engine, handle, directory?}`
- **Answer:** `200 {success: true}`
- **Refusals:** 400 `handle_wrong`
- **Rules:** the agent's own logout: its stored sign-in goes.

### Routes: agents' plugins

The same token rule and the same common refusals as Routes: agents' MCP servers. Rules: see An agent's
plugins. A POST to a route Claude Code has and Codex doesn't is 409 `not_for_codex`; to no route at all,
404 `nothing_there`. A change goes out as `{topic:"preferences.changed", engine}`.

#### GET /api/engines/extensions

- **Query:** `engine`; `directory` (Claude Code's; a project's or local install shows from its folder)
- **Body:** none
- **Answer:** `200 PluginList`

#### GET /api/engines/extensions/catalogue

- **Query:** `engine`; `directory` (Claude Code's); `find` (in the id and description); `marketplace`
- **Body:** none
- **Answer:** `200 PluginCatalogue`
- **Rules:** searched on the server, the whole list kept 5 minutes.

#### GET /api/engines/extensions/one

- **Query:** `engine`, `extension`; `directory` (Claude Code's)
- **Body:** none
- **Answer:** `200 PluginDetail`
- **Refusals:** 400 `bad_plugin`; 404 `no_plugin` (Codex)

#### POST /api/engines/extensions/add

- **Body:** `{engine, extension, reach, directory?, confirmRun, acceptCommand?}`
- **Answer:** `200 {success: true, ref, sentence?}`; or `200 {success: false, needsAccept: {invocation, sha256}}`: send
  it again with `acceptCommand`, that hash (Claude Code)
- **Refusals:** 400 `bad_plugin` (Codex also without `@marketplace`), `bad_scope` (Claude Code),
  `bad_accept` (Claude Code); 403 `confirm_run`
- **Rules:** see An agent's plugins, "What needs the claim".

#### POST /api/engines/extensions/upgrade

- **Body:** `{engine, extension, reach?, directory?, confirmRun, acceptCommand?}`. `reach` is `user` if it's
  not there. A new version can bring new hooks.
- **Answer:** `200 {success: true, ref, sentence?, newVersion?}`, or `needsAccept` as for install
- **Refusals:** 400 `bad_plugin`, `bad_scope`, `bad_accept`; 403 `confirm_run`; 409 `not_for_codex`

#### POST /api/engines/extensions/drop

- **Body:** `{engine, extension, reach, directory?, keepData?}`. Codex looks at `extension` alone.
- **Answer:** `200 {success: true, ref, sentence?}`
- **Refusals:** 400 `bad_plugin`, `bad_scope` (Claude Code)

#### POST /api/engines/extensions/switch-on-off

- **Body:** `{engine, extension, reach, directory?, isOn}`. Codex looks at `extension` and `isOn`.
- **Answer:** `200 {success: true, ref, isOn, sentence?}`
- **Refusals:** 400 `bad_plugin`, `bad_scope` (Claude Code), `malformed_request` (`isOn` isn't a boolean);
  409 `not_for_codex` (Codex: a name with a dot in it, which its key can't hold)

#### POST /api/engines/extensions/options

- **Body:** `{engine, extension, directory?, readings: {key: value}}`
- **Answer:** `200 {success: true, ref}`
- **Refusals:** 400 `bad_plugin`, `bad_values` (none, a key that isn't one, or a value that isn't one
  line of 8,192 characters at most); 409 `not_for_codex`
- **Rules:** values go over stdin, never on a command line.

#### POST /api/engines/extensions/tidy

- **Body:** `{engine, reach, directory?}`
- **Answer:** `200 {success: true, sentence?}`
- **Refusals:** 400 `bad_scope`; 409 `not_for_codex`

#### POST /api/engines/extensions/stores/new

- **Body:** `{engine, comesFrom, reach?, directory?, confirmRun}`. `comesFrom`: `owner/repo`, a URL or a path, never
  reading as an option. `reach` is `user` if it's not there. Codex looks at `comesFrom` and `confirmRun`.
- **Answer:** `200 {success: true, handle?, sentence?}`; Codex: `200 {success: true}`
- **Refusals:** 400 `origin_wrong`, `bad_scope` (Claude Code); 403 `confirm_run`

#### POST /api/engines/extensions/stores/drop

- **Body:** `{engine, handle, directory?}`
- **Answer:** `200 {success: true, handle, sentence?}`
- **Refusals:** 400 `bad_marketplace`

#### POST /api/engines/extensions/stores/refresh

- **Body:** `{engine, handle?, directory?, confirmRun?}`. No `handle`: all of them. `confirmRun` is Codex's only: there this also
  updates the plugins installed from it.
- **Answer:** `200 {success: true}`
- **Refusals:** 400 `bad_marketplace`; 403 `confirm_run` (Codex)

### Routes: JSON mode

A paired phone only. Rules: see JSON mode. An older daemon answers 404.

#### GET /api/engines/settings-file

Query: `engine`, `reach`, `directory` (else the home folder). Answers `RawFile`. 400 `bad_scope`, 404 `folder_missing`, 409 `not_for_codex`.

#### POST /api/engines/settings-file

`{engine, reach, directory?, content, expected, confirmRun?}`. Answers `{success, altered, digest, gitStatus: [{location, accept}]}`, `accept` being `plain` or `trial`. 400 `unparsable_text`, `not_an_object`, `words_wrong` (over 256 KB), `placeholder_unknown`, `bad_scope`. 403 `raw_refused`, `confirm_run`. 409 `file_changed`, `file_is_link`, `file_unreadable`, `file_malformed`, `not_for_codex`. Sends `preferences.changed`.

#### POST /api/engines/settings-file/revert

`{engine, confirmRun?}`. The file as it was before the last save, byte for byte, while it's what that save left. Going back is judged as a change: 403 `confirm_run`, 409 `undo_refused`, `nothing_to_undo`, `file_changed`.

### Routes: permission rules

A paired device only. Rules: see Permission rules. An older daemon answers 404.

#### GET /api/engines/rule-lists

Query: `engine`. Answers `AgentRules`, a 200 whatever state the file is in.

### Routes: agents' environment variables

A paired phone only. Rules: see An agent's environment variables. An older daemon answers 404.

#### GET /api/engines/env-vars

Query: `engine`, `directory` (Claude Code; else the home folder). Answers `EnvList`. 404 `folder_missing`.

#### POST /api/engines/env-vars

`{engine, reach, directory?, handle, setTo | flip: true, expected, confirmRun?}`. `expected`: the file's `digest`, null for a file not there yet. Answers `{success, handle, reach, digest, isHidden, setTo?, isToggle?}`. 400 `handle_wrong`, `setting_wrong` (control characters, over 8 KB), `masked_value`, `bad_scope`. 403 `confirm_run`, `env_refused`. 409 `file_changed`, `file_is_link`, `file_malformed`, `file_unreadable`, `unsupported_shape`, `not_a_flag`. Sends `preferences.changed`.

#### POST /api/engines/env-vars/drop

`{engine, reach, directory?, handle, expected, confirmRun?}`. A table left empty goes too. 404 `no_variable`. Otherwise as above.

#### POST /api/engines/env-vars/revert

`{engine, confirmRun?}`. The last change, one step, while the file is what it left. 403 `confirm_run`. 409 `nothing_to_undo`, `file_changed`, `undo_refused`.

### Routes: agents' skills

The same token rule and the same common refusals as Routes: agents' MCP servers. Rules: see An agent's
skills.

#### GET /api/engines/abilities

- **Query:** `engine`; `directory` (Claude Code's; none: `home`)
- **Body:** none
- **Answer:** `200 SkillList`
- **Rules:** Claude Code's asks a process in that folder, under the same care as the status. No answer
  from it is an empty list.

#### POST /api/engines/abilities

- **Body:** `{engine, directory?, handle, condition}`
- **Answer:** `200 {success: true, handle, condition}`. Goes out as `{topic:"preferences.changed", engine}`.
- **Refusals:** 400 `bad_skill`, `bad_state` (not one of that agent's `conditions`)

### Routes: updating an agent

A paired phone only, each of them: anything else is 401 `not_signed`. An older server answers 404 `nothing_there`, and the app says to update the server first. 400 `unknown_engine` on any but `claude` and `codex`. Rules: see Updating an agent.

#### GET /api/engines/release

- **Query:** `engine`
- **Answer:** `200 AgentVersion`
- **Rules:** runs `--version` and asks nobody outside the server.

#### POST /api/engines/release/look

- **Body:** `{engine}`
- **Answer:** `200 AgentVersion`
- **Rules:** no confirm: it installs nothing. Within 5 minutes of the last one it answers from that one. Not installed answers `present: false`.

#### POST /api/engines/release/upgrade

- **Body:** `{engine, confirmRun}`. Nothing else is read: the command is the daemon's.
- **Answer:** `200 AgentVersion`, at once, with `chore.condition: "in_flight"`
- **Refusals:** 403 `confirm_run`; 409 `claude_missing` or `codex_missing`, `upgrade_under_way`, `check_first`, `cant_update` (with `invocation`)

### Routes: Claude Code's status

A paired phone only, each of them: anything else is 401 `not_signed`. An older server answers 404 `nothing_there`, and the app
says to update the server. 400 `unknown_engine` on any `engine` but `claude`: Codex has no `/status`. Rules: see Claude Code's status.

#### GET /api/engines/health-report

- **Query:** `engine` (`claude`; may be left out)
- **Answer:** `200 ClaudeStatus`
- **Rules:** answers from a read younger than 5 minutes (a failed one: 1 minute), else reads now and answers when it's done
  (about 6 s; at most about a minute). No Claude Code: `present: false`, and nothing runs.

#### POST /api/engines/health-report/refresh

- **Body:** `{engine}`
- **Answer:** `200 ClaudeStatus`
- **Rules:** reads now, unless a read is running (it answers with that one) or the last began under 5 seconds ago.

### Routes: saved accounts

A paired device or the admin token, each of them: anything else is 401 `not_signed`. An older server answers 404 `nothing_there`, and the app
shows nothing of accounts. 404 `no_engine` on an agent this server doesn't have. A refusal's sentence is for the person to read, and is the
server's own. Rules: see Saved accounts.

#### GET /api/accounts

- **Answer:** `200 AccountsView`: `{engines: [{engine, available, why, running, live, accounts}]}`, `claude` first, then `codex`, each only
  where the agent is installed. `available` false: `why` says why saved sign-ins can't be swapped for it here (a Mac's keychain, Codex's
  keyring, a token in the server's environment), and its accounts can only be renamed, marked main or removed. `running`: sessions of the
  agent that haven't ended, isolated ones apart. `live`: `{state, id, email}`, `state` one of `none` (not signed in), `saved` (`id` is
  its account), `unsaved` (a sign-in nothing has saved), `unknown` (signed in, but its files don't say whose) and `unreadable`. `accounts`:
  `[{id, name, email, main, live, savedAt}]` in the order they were added; `email` is null when the sign-in doesn't say. No token, no key and no file of a sign-in is ever in it.

#### POST /api/accounts/{claude|codex}/save

- **Body:** `{name}` (1 to 40 characters, one line, not one another account has in other letters)
- **Answer:** `200` `{did: "saved", engines}`: every answer below is the whole `AccountsView` with `did`.
- **Refusals:** 400 `name_wrong`; 409 `name_taken`, `no_live` (not signed in), `no_identity` (the sign-in's files don't say whose it is),
  `already_saved` (that account is saved under another name; the sentence names it), `unavailable`, `unreadable`

#### POST /api/accounts/{claude|codex}/switch

- **Body:** `{account}` (a name or an id) or `{main: true}`, and `sure`
- **Answer:** `200` `{did: "switched" | "already", engines}`. `already`: it was live; its saved copy took the live one's renewal.
- **Refusals:** 403 `confirm_needed` without `sure: true`, writing nothing: the sentence names both accounts, says how many sessions of the agent run and
  that they change account the next time they renew their sign-in or start again, and that none is stopped or restarted; with `engine`,
  `from`, `to` and `running`. 404 `no_account`, `no_main`; 409 `live_unsaved` (the live sign-in isn't saved: it would be lost),
  `live_unknown`, `renewing` (a renewal is under way), `unavailable`, `unreadable`; 500 `save_failed`, `switch_failed`, `not_verified` (each says the sign-in is as it was)

#### POST /api/accounts/{claude|codex}/rename

- **Body:** `{account, name}`
- **Answer:** `200` `{did: "renamed", engines}`
- **Refusals:** 400 `name_wrong`; 404 `no_account`; 409 `name_taken`

#### POST /api/accounts/{claude|codex}/main

- **Body:** `{account}`
- **Answer:** `200` `{did: "main", engines}`

#### POST /api/accounts/{claude|codex}/remove

- **Body:** `{account}`
- **Answer:** `200` `{did: "removed", engines}`: its saved sign-in is deleted from the server; nothing live changes.
- **Refusals:** 404 `no_account`; 409 `live_account` (the live one), `main_account` (the main one while others are saved)

### Routes: files, attachments and previews

A file path has to be one that a client may browse (see Files: the projects folder and, when Browse
outside projects is on, sessions' own folders inside the home folder) or one of this device's
attachments. Any other path gives 403 `beyond_workspaces`, or `folder_shut` for a key place. There
are two exceptions, both only for `GET /api/document` without `download=1`; they are described
under Files, "Agents' plans" and "A session's pictures".

#### GET /api/listing

- **Query:** `location` (a full folder path; none: the projects folder)
- **Body:** none
- **Answer:** `200 Listing`
- **Refusals:** see Files, "Errors".
- **Rules:** up to 2,000 entries, folders before files (`cutShort`, `count`). The folder is read
  away from the daemon's main thread, so a folder of 50,000 files doesn't hold up approvals or
  health checks.

#### GET /api/directories

- **Query:** `location` (a full path, `~` or `~/…`; none: the home folder); `dotfiles=1` (include
  dot-folders)
- **Body:** none
- **Answer:** `200 Folders`
- **Refusals:** 400 `location_wrong` (not a full path), `file_not_folder`; 403 `beyond_workspaces` (with
  `workspacesBase` and `preference: "browseOutsideProjects"`), `folder_shut`, `computer_privacy`,
  `cannot_read`; 404 `nothing_there`
- **Rules:** see Files, "The folder browser".

#### GET /api/document

- **Query:** `location` (a full file path, or `~/…` for one in the home folder, since 2026-11-09; an
  older server judges `~/…` as written, so it's refused); `download=1` (to save rather than view)
- **Body:** none
- **Answer:** `200` the file's bytes with its Content-Type, or `206` for a `Range`
- **Refusals:** see Files, "Errors"; 416 with `Content-Range: length */<byteCount>` for a range past its
  end
- **Rules:** for viewing, up to 20 MB (30 MB for the client's own attachment), with
  `Content-Disposition: inline`. With `download=1`, up to 500 MB, streamed, with
  `Content-Disposition: attachment` and the file's name (RFC 5987 `filename*`). Both reply with
  `Accept-Ranges: bytes`, `ETag`, `Last-Modified` and `Cache-Control: no-store`. A
  `Range: bytes=…` gets 206, so an interrupted download can resume. With `If-Range` (the `ETag` or
  `Last-Modified`), a file that has changed since is sent whole.

#### HEAD /api/document

- **Query:** as `GET /api/document`
- **Body:** none
- **Answer:** the headers `GET` would send, no body (the size before a big download on mobile data)
- **Refusals:** as `GET /api/document`

#### GET /api/computer/browsing

- **Body:** none
- **Answer:** `200 {browsing: {openBeyondWorkspaces: boolean}}`
- **Rules:** see Files, "The setting".

#### POST /api/computer/browsing

- **Body:** `{openBeyondWorkspaces: boolean}`
- **Answer:** `200 {browsing: {openBeyondWorkspaces: boolean}}`
- **Refusals:** 400 `setting_wrong`
- **Rules:** saved, and goes out at once as `{topic:"browsing.changed"}`, then a `{topic:"chat.changed"}` for each session
  whose `canOpenFolder` changed. See Files, "The setting".

#### POST /api/uploads

- **Query:** `handle` (the file's name; none: `file`)
- **Body:** the file's bytes, any Content-Type, at most 30 MB
- **Answer:** `200 {upload: Attachment}`
- **Refusals:** 400 `file_blank`; 400 `called_off` (the upload stopped); 413 `oversized`
- **Rules:** see Attachments.

#### POST /api/phone-logs

- **Body:** a client's debug log as text, `Content-Type: text/plain`, at most 6 MB. No query or header
  says anything about where it goes.
- **Answer:** `200 {journal: {location, handle, byteCount, moment}}`: where this server kept it
- **Refusals:** 400 `empty_log`; 400 `called_off` (the upload stopped); 401 `not_signed` (not a paired
  device, the admin token included); 413 `oversized`; 415 `binary_file`; 429 `too_many_logs`, with
  `waitSeconds`
- **Rules:** see Client logs. There is no route that reads one back.

#### POST /api/share-link

- **Body:** `{location}` or `{listenOn}`
- **Answer:** `200 {link}`: a signed URL, valid for 12 hours
- **Refusals:** for `location`: 403 `beyond_workspaces` (also a folder too broad to share, such as the
  home folder), 403 `private_file`, 404 `nothing_there`. For `listenOn`: 400 `share_link_refused` (not 1–65535, or one
  of the daemon's own loopback ports)
- **Rules:** see Artifacts and previews.

#### GET /p/{token}/{file}

- **Query:** whatever the page asks for
- **Body:** none for a file. A `{port}` preview passes any method and body on
- **Answer:** the previewed file or proxied page, with no bearer token. The first answer sets the
  cookie `hn_preview=<token>` (`HttpOnly`, `SameSite=Lax`, 12 hours)
- **Refusals:** 404 `preview_expired`; 404 (no JSON) for a file a preview never serves; 413
  `too_large` past 200 MB; 502 (plain text) when nothing answers on a `{port}` preview's port
- **Rules:** see Artifacts and previews.

#### GET /api/chats/{chat}/git-status

- **Query:** `everything=1` (the whole working tree, whatever this session touched)
- **Body:** none
- **Answer:** `200 {gitStatus: Changes}`
- **Refusals:** 404 `chat_missing`
- **Rules:** see What changed.

#### GET /api/chats/{chat}/git-status/patch

- **Query:** `location` (relative to the session's folder)
- **Body:** none
- **Answer:** `200 FileDiff`
- **Refusals:** 400 `location_wrong`; 403 `beyond_reach` (a path or link leading out of the folder), `private`;
  404 `chat_missing`, `folder_missing` (the folder is gone), `not_a_repo`, `nothing_changed` (the file has no
  changes); 500 `git_broke`
- **Rules:** see What changed.

### Routes: activity and history search

#### GET /api/stats

- **Query:** `span`: `today`, `last7`, `last30`, `sinceJanuary` or `lifetime`. No `span`: `last7`.
- **Body:** none.
- **Answer:** `200 ActivityReport` (see Activity).
- **Refusals:** 400 `bad_period` (any other value).

#### GET /api/past/find

- **Query:** `find`: the words.
- **Body:** none.
- **Answer:** `200 {hits: SearchHit[], incomplete: boolean}`: the sessions whose conversations have
  every word of `q` inside, newest first, 50 at most.
- **Refusals:** 400 `bad_query` (fewer than 2 characters once trimmed, or more than 200).
- **Rules:** see History search. An older daemon answers 404.

### Routes: the server's own update

#### GET /api/computer/upgrade

- **Body:** none.
- **Answer:** `200 {upgrade: ServerUpdate}`. See The server's own update.

#### POST /api/computer/upgrade

- **Body:** `{selfUpgrade: boolean}`
- **Answer:** `200 {upgrade: ServerUpdate}`
- **Refusals:** 400 `setting_wrong`.
- **Rules:** saved at once. Turned on, the releases are looked at now. Goes out as `upgrade.changed`.

### Routes: the server's debug log

#### GET /api/computer/tracing

- **Body:** none.
- **Answer:** `200 {tracing: ServerDebug}`. See The server's debug log.

#### POST /api/computer/tracing

- **Body:** `{engaged: boolean}`
- **Answer:** `200 {tracing: ServerDebug}`
- **Refusals:** 400 `setting_wrong`.
- **Rules:** at once, and kept. On is for 24 hours from now, also when it was on already. Goes out as
  `tracing.changed`. No route reads the log itself.

### Routes: Mac-only

There is no battery route: the battery comes in `Snapshot.computer.power` and `{topic:"power.changed"}`.
`/api/computer/browsing` and `/api/computer/upgrade` work on Linux too and are under their own areas.

### Local API

`http://127.0.0.1:47322`, with `Authorization: Bearer <admin token>`. The admin token is in
`<support>/admin-token` (0600); the `nebrio` command reads it.

- Every route of the phone API (`/api/*`) answers here too with the admin token. On such a request
  `who` and `actor` values say `computer`.
- `/hooks/<secret>` takes the hook secret in its path instead (see Hooks).
- `/qa` takes its key or the admin token (see below).

#### GET /local/status

- **Body:** none.
- **Answer:**

```ts
200 {
  daemonVersion, apiPort,
  claude: {path, version, sdk: {installed, version, wanted}},  // sdk: Claude Code's SDK in the daemon's packages,
                                                               // its version and the one this daemon pins
  codex: Codex | null,
  hooks: {installed},
  statusLine: {installed, supported},
  shell: {installed, supported},
  devices: [...],                       // as in GET /local/devices
  connectedClients: number,
  sessions: Session[],                  // those not ended
  approvals: Approval[],
  usage: Usage,
  projectsRoot: string,
  files: {browseOutsideProjects},
  update: ServerUpdate,
  account: Account,
  lan: {port, addresses, fingerprint, deviceCert: false} | null,  // the LAN listener; null when off
  downloadUrl: string,                  // where a phone gets the app right now
  downloadLocal: boolean,               // true only for this daemon's own LAN listener (bundled APK)
  downloadTrusted: boolean,             // false for the listener's own address, whose certificate a browser can't check
  apk: {sha256, size, versionCode, versionName} | null,  // the APK handed out, with the checksum to compare
}
```

#### POST /local/pair/start

- **Query:** `dev` (present or not): a development build's code, with the emulator's base URL and
  the app link.
- **Body:** none.
- **Answer:** `200 {code, link, appLink, webLink, expiresAt, url, download}`: see Pairing. `url` is
  the base URL `u`; `download` is where a phone gets the app. `code` is the one in the links; the
  `nebrio` command no longer prints it.

#### POST /local/pair/cancel

- **Body:** `{code?}`
- **Answer:** `200 {ok: true, cancelled}`: ends that code; without one, every live code.

#### POST /local/settings

- **Body:** any of:

| Field | Meaning |
|---|---|
| `projectsRoot` | Kept only when that folder exists |
| `lanAccess` | Starts or stops the LAN listener at once |
| `browseOutsideProjects` | See Files, The setting. Every client hears of it, with the sessions it opens or closes |
| `codex` | Turns Codex on or off for Nebrio, together with the shell's `codex` function (see Codex). |
| `claudeAgents` | Sessions in `claude agents`, as `POST /api/claude-engine`. Every client hears `claude.changed` |
| `loginContinue` | Sessions the lost login stopped carry on by themselves once it's back, as `POST /api/claude-engine`. Every client hears `claude.changed` |
| `releaseCheck` | The app's GitHub releases (see The app update, "Where the offered APK comes from"). Turned on, a look now |
| `autoUpdate` | The server updating itself, on unless set to false (see The server's own update; `nebrio auto-update`). Turned on, a look now; every client hears `upgrade.changed` |

- **Answer:** `200` the settings.

#### POST /local/integration/install

- **Body:** none.
- **Answer:**
  `200 {hooks: {installed}, statusLine: {installed, supported}, shell: {installed, supported}}`, as
  in `GET /local/status`.
- **Rules:** hooks, the status line tee and the `claude` shell function, reversible and marked. See
  Hooks.

#### POST /local/integration/uninstall

- **Body:** none.
- **Answer:** `200 {hooks, statusLine, shell}`, as for install.
- **Rules:** removes exactly what install added. See Hooks.

#### GET /local/devices

- **Body:** none.
- **Answer:**
  `200 {devices: [{id, name, model, createdAt, lastSeenAt, appVersion?, client?, certFingerprint?, certExpiresAt?}]}`
  `certFingerprint` is the fingerprint of the device's certificate, once it has one;
  `certExpiresAt` is when that certificate expires, in epoch ms.

#### DELETE /local/devices/{id}

- **Body:** none.
- **Answer:** `200 {ok}`: `ok` false when no such device.
- **Rules:** revokes its certificate too, and closes its sockets with 4001, terminals included.

#### GET /qa

- **Query:** `k`: its key, from `GET /v1/qa`.
- **Body:** none.
- **Answer:** `200` HTML: the testing checklist page. It passes the key on to its own requests.
- **Refusals:** 401 `unauthorized` (no key); 403 `forbidden` (a host other than loopback, off the
  LAN listener, or an `Origin` of another host).
- **Rules:** needs its key or the admin token, on either port. A bare `GET /qa` on port 47322
  is redirected (302) to the page with its key in one case only: someone opened the page by hand,
  or an app opened it (`Sec-Fetch-Site` `none` or `same-origin`, or a browser that sends none), and
  the Host is `127.0.0.1` or `localhost`. A request coming from another site is never redirected.

#### GET /qa/state

- **Body:** none.
- **Answer:** `200 {checklist, results}`
- **Refusals:** as `GET /qa`.

#### POST /qa/save

- **Body:** JSON: the checklist's results.
- **Answer:** `200` the results as kept.
- **Refusals:** as `GET /qa`, and 415 `json_only`.

#### POST /qa/shot

- **Query:** `target` (default `misc`).
- **Body:** the image's bytes, at most 25 MB. Its Content-Type, `image/png` when absent.
- **Answer:** `200 {name}`
- **Refusals:** as `GET /qa`.

#### GET /qa/shot/{name}

- **Body:** none.
- **Answer:** `200` the screenshot.
- **Refusals:** as `GET /qa`, and 404 `not_found`.

#### POST /hooks/{secret}

- **Body:** the hook's JSON event, from Claude Code.
- **Answer:** `200` what the hook's event calls for; `{}` when it only observes.
- **Refusals:** 404 `not_found` (a wrong secret or another method).
- **Rules:** see Hooks.

## WebSocket messages

### Live feed

`GET /api/live`: the server pushes everything, and there are no subscriptions. Messages are JSON
objects with a `topic` field. On the WebSocket's auth, see Transport and auth.

- **Auth:** a device token, by header or `?secret=`. The admin token works over a direct loopback.
  Anything else gets a plain 401 on the upgrade. On the LAN listener the certificate must be a certified
  device's, and the token that device's own.
- **First message:** always `overview.full`.
- **Keep-alive:** `beat.sent` every 25 s. The Android app calls a socket that has been silent for 70 s
  dead.
- **Reconnecting:** a client gets a fresh `overview.full` each time. The Android app tries once at once,
  then every 30 s (27 to 30 s with its spread: `data/Retry.kt`).
- **Close codes:** 4001 `unpaired` (the device was forgotten); 4002 `certificate replaced`
  (reconnect with the new certificate).
- **Who counts:** every feed is in `connectedClients`.

#### `{topic:"overview.full"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"overview.full", overview: Snapshot}`
- **When:** right after connecting, always the first message.

#### `{topic:"beat.sent"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"beat.sent"}`
- **When:** every 25 s.

#### `{topic:"beat.returned"}`

- **Direction:** client → daemon
- **Shape:** `{topic:"beat.returned"}`
- **When:** the Android app answers each `beat.sent`. The daemon reads nothing from it, so a client may
  leave it out.

#### `{topic:"phones.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"phones.changed"}`, nothing else in it.
- **When:** a device paired.

#### `{topic:"local_net.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"local_net.changed", localNet: {listenOn, ips, certHash} | null}`. No `hasDeviceCertificate`: it didn't
  change.
- **When:** the server's private addresses changed (they're re-read every 5 s, so a change shows
  within that), or the LAN listener was turned on or off. See Local network (direct HTTPS).

#### `{topic:"latest_apk.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"latest_apk.changed", latestApk: {build, release} | null}`, as `Snapshot.computer.latestApk` would say it
  now.
- **When:** the APK the server hands out changed (a GitHub release fetched, an admin's APK, a dev
  build, or none any more). Looked at every 5 s and at once after a release is fetched; said only
  when it changed.
- **Client:** updates its offer without reconnecting (see The app update). An older app ignores it
  and keeps the offer it read at connect.

#### `{topic:"upgrade.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"upgrade.changed", upgrade: ServerUpdate}`
- **When:** the server's own update changed: the setting turned on or off, its install begun, a try
  that failed (see The server's own update). An older app ignores it.

#### `{topic:"tracing.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"tracing.changed", tracing: ServerDebug}`
- **When:** the server's debug log was turned on or off from anywhere, or ran out. An older app ignores it.

#### `{topic:"preferences.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"preferences.changed", engine}`, with `engine` `"claude"` or `"codex"`. The values don't
  travel here.
- **When:** a phone changed or undid one of that agent's settings (see Agent settings), or called a
  route that changes its MCP servers, plugins or skills (see An agent's MCP servers, An agent's plugins,
  An agent's skills).
- **Client:** reads them again. An older app ignores it.

### Messages: sessions and events

#### `{topic:"chat.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"chat.changed", chat: Session}`
- **When:** A session was added or changed. A session that ends comes as this message with
  `condition: "over"`.

#### `{topic:"chat.gone"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"chat.gone", ref, replacedBy?: string}`
- **When:** A session that no longer exists anywhere (a Codex thread `codex delete` took, a shell job
  that left `claude agents`; an older daemon: one deleted from the menu), or, with `replacedBy`, one a
  rewind replaced (see Rewind). Removed from the menu it's a `{topic:"chat.changed"}`, ended.
- **Client:** With `replacedBy`, what names the old id goes to that one.

#### `{topic:"job.died"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"job.died", chatRef, chore, cause: string | null, moment}`
- **When:** A `claude agents` job died (a crash, an error exit, its process gone mid-turn, an API
  error that ended it), once per death. Its `chat.changed` (with `died`) comes first. `cause` is Claude
  Code's, masked, at most 120 characters; `moment` epoch ms. See Session menu, "A job that died".
- **Client:** A client that doesn't know it ignores it.

#### `{topic:"isolated.ending"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"isolated.ending", chatRef, endBy, moment}`
- **When:** an isolated session's time is nearly up, once per run, at the moment the server types its warning into the
  session (see Isolated sessions, "The warning"). Only a run the server's command started has a time limit, so none
  comes for a session an app started. `chatRef` is the session the warning went to, `endBy` when its time ends and
  `moment` when the server said it, all epoch ms. It comes to every connected client, phone or desktop, and carries no
  words: the session's name is the client's own to read.
- **Client:** A client that doesn't know it ignores it. The Android app and the desktop don't read it yet, so nothing
  notifies for it (see Notifications).

#### `{topic:"post.added"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"post.added", chatRef, post: Event}`
- **When:** an event is new or has changed. A later event that carries the same `ref`
  supersedes the earlier version. While streaming, `assistant` text gets longer; after a command's
  skill body has been read, that command's event is sent once more with
  `slashCall.category: "ability"`.

#### `{topic:"post.gone"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"post.gone", chatRef, ref}`
- **When:** An event the daemon made is taken back (the notice that an ask is waiting in the
  terminal, once it's answered; see Approvals). Gone from `posts` too.
- **Client:** A client that doesn't know it keeps the event until it loads the session again.

### Messages: projects and providers

#### `{topic:"workspaces.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"workspaces.changed", workspaces: Project[]}`
- **When:** A project was created.

#### `{topic:"backends.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"backends.changed", backends: Provider[]}`
- **When:** A provider was saved or deleted, or its status or balance changed.

### Messages: usage and account

#### `{topic:"allowance.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"allowance.changed", allowance: Usage}`
- **When:** the usage changed: a status line's reading, a look of the usage probe, a limit. See
  Per-model weeks.

#### `{topic:"identity.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"identity.changed", identity: Account}`
- **When:** the account changed, once per change, however many sessions brought it. See Account.
- **Client:** notifies once per `beganTime`.

#### `{topic:"claude.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"claude.changed", claude}` (as the snapshot's `claude` says it)
- **When:** sessions in `claude agents`, or carrying on after signing in, were turned on or off
  (`POST /api/claude-engine`, or `POST /local/settings {claudeAgents, loginContinue}`); and when its `upgrade`
  changed: a check found a newer version, an update started or ended, or Claude Code updated itself
  (see Updating an agent).

#### `{topic:"codex.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"codex.changed", codex: Codex | null}`
- **When:** something about Codex changed: it was switched on or off, connected or disconnected,
  or its account or usage windows changed. Sent once for each change; a window that resets is
  reported at that moment. Also sent when its `upgrade` changed, as with
  `{topic:"claude.changed"}`. See Codex (a second agent).

### Messages: Mac-only

#### `{topic:"power.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"power.changed", power: Battery | null}`
- **When:** the Mac's battery percentage moved by 1 or more, `plugged` or `onMains` changed, or a
  battery appeared or went away. A change in the minutes left, on its own, sends nothing; the
  snapshot holds the latest value. See Battery.

### Messages: waiting messages

#### `{topic:"notice.raised"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"notice.raised", notice: Note}`
- **When:** a waiting message can't go (held or failed): a banner in the open app, else a notification (see Deferred messages).

#### `{topic:"later.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"later.changed", scheduled: Deferred[]}`
- **When:** any deferred message changed; `scheduled` is the whole list.

### Messages: approvals

#### `{topic:"permit.opened"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"permit.opened", permit: Approval}`
- **When:** a new approval request. Also in `Snapshot.permits`.

#### `{topic:"permit.settled"}`

- **Direction:** daemon → client
- **Shape:**
  `{topic:"permit.settled", ref, chatRef, verdict: "grant" | "refuse" | "unclear", actor: "handset" | "computer" | "tty" | "timed_out"}`
- **When:** an approval stopped waiting. `actor: "handset"` a paired device answered, `"computer"` the
  admin token. `actor: "tty"`: it was answered in the terminal, and the daemon can't tell how, so
  `verdict` is `"unclear"`. `actor: "timed_out"`: nobody answered for 10 minutes: `verdict` is
  `"unclear"` for an ask handed back to Claude Code's dialog, `"refuse"` for Codex.

### Messages: agents

#### `{topic:"worker.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"worker.changed", worker: Agent}`
- **When:** an agent began or changed (the same `ref` supersedes). Status changes are sent at once;
  what an agent is doing and its tokens are sent at most once a second per session.
- **Client:** a client that doesn't know it ignores it. `superseded: true`: a retried workflow
  step's earlier attempt, taken off the board (see Agents and workflows, "Retries and runs started
  again").

#### `{topic:"pipeline.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"pipeline.changed", pipeline: Workflow}`
- **When:** a workflow started or changed (same `ref` replaces), at the same pace as `worker.changed`.
- **Client:** a client that doesn't know it ignores it.

#### `{topic:"process.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"process.changed", process: Shell}`
- **When:** a background command started or changed (same `ref` replaces). See Background commands.
- **Client:** a client that doesn't know it ignores it.

### Messages: files

#### `{topic:"browsing.changed"}`

- **Direction:** daemon → client
- **Shape:** `{topic:"browsing.changed", browsing: {openBeyondWorkspaces: boolean}}`
- **When:** Browse outside projects was switched on or off (see Files, "The setting"). Every
  session whose `canOpenFolder` changed is then sent as a `{topic:"chat.changed"}`.

### Terminal socket

`GET /api/ttys/{tty}/live?pass=…&width=…&height=…`, the `url` from
`POST /api/chats/{chat}/tty`, on the route in use. See Shared terminals for the rules.

- **Auth:** the ticket: single-use, one minute, tied to the device that asked. No bearer token. Over
  the LAN listener the ticket must be the certified device's own. A bad one gets a plain 401 on the
  upgrade.
- **`width`, `height`:** the view's size; 60 and 30 when absent.
- **Frames:** binary frames are terminal bytes both ways, keystrokes from the client. Text frames
  are JSON.
- **Close codes:** 1000 `ended` (the terminal ended); 1011 `unavailable` (the holder can't be
  reached); 4001 `unpaired`; 4002 `certificate replaced`; 4008 `behind` (the client fell 8 MB
  behind: reconnect for a fresh snapshot).
- **From the client,** `{topic:"tty.sized", width, height}` and `{topic:"scroll", data}` pass
  through and reach the holder as its `resize` and its keys. Binary frames (typing) pass as they
  are; any other text frame is dropped.
- **From the holder,** each of its JSON messages reaches the client with its `t` renamed to
  `topic`. The tags `hello`, `state`, `snapshot`, `exit`, `moved`, `resize` and `scroll` become
  `tty.opened`, `tty.status`, `tty.screen`, `tty.closed`, `tty.relocated`, `tty.sized` and
  `scroll`. In those messages, `cols`, `rows`, `title`, `phone` and `code` become `width`,
  `height`, `heading`, `handsetCols` and `exitStatus`, and every other key passes unchanged. A
  message with any other tag has only its `t` renamed. When a `tty.relocated` carries a `to`, the
  relay follows it to that holder, and the client only receives the new `tty.opened` and
  `tty.screen`.
- **The holders' own socket** keeps its names (`daemon/src/terms/holders/`), so a holder that an
  earlier version of the daemon started can still be taken over.

#### `{topic:"tty.sized"}`

- **Direction:** client → holder
- **Shape:** `{topic:"tty.sized", width, height}`
- **Client:** taking the size follows Shared terminals, "Size".

#### `{topic:"scroll"}`

- **Direction:** client → daemon
- **Shape:** `{topic:"scroll", data}`. `data`: up to 4096 characters of mouse-wheel turns as SGR reports
  (buttons 64 to 95), PgUp, PgDn or Ctrl+End, and nothing else; anything more is dropped.
- **When:** a finger scrolling an app that keeps its own history (Claude Code's fullscreen view, in
  the alternate screen). In the normal screen a client scrolls its own copy of the history and sends
  nothing.
- **Client:** it reaches the holder as `keys`, so scrolling doesn't take the terminal's size as
  typing does.

#### `{topic:"tty.opened"}`

- **Direction:** holder → client
- **Shape:**
  `{topic:"tty.opened", v: 1, id, caps: ["replace", "mode", "queued", "unqueue"], unicode, width, height, heading, programPid, tty, handsetCols, isRunning, chatRef?}`
- **When:** on joining, before `tty.screen`.
- **Client:** takes the width rules of `unicode` before it draws the snapshot (see Shared terminals,
  Widths).

#### `{topic:"tty.status"}`

- **Direction:** holder → client
- **Shape:** `{topic:"tty.status", width, height, heading, programPid, tty, handsetCols, isRunning, chatRef?}`
- **When:** any of those changed.

#### `{topic:"tty.screen"}` (terminal)

- **Direction:** holder → client
- **Shape:** `{topic:"tty.screen", contents}`: the screen and scrollback, serialized, before any newer output.
  Scrollback is 2000 lines for a phone, 5000 for others.
- **When:** after `tty.opened`, when the client asked for it. The relay always does.

#### `{topic:"tty.relocated"}`

- **Direction:** holder → client
- **Shape:** `{topic:"tty.relocated", toward: string | null, content: string | null}`
- **When:** the conversation went on in holder `toward` (see Switching agents). With a `to` the relay
  handles it, as above; with `toward` null, show `content` and close.

#### `{topic:"tty.closed"}`

- **Direction:** holder → client
- **Shape:** `{topic:"tty.closed", exitStatus, stoppedBy, remark?, fallback?, content?}`
- **When:** the child process exited. `fallback`: claude never started, so `nb run` falls back to
  plain claude. `content` goes to the control client only: the screen as claude left it, after
  its final output has been drawn, with wrapped lines joined.

## Behaviours

The rules that span several routes. Each section keeps its name, because code comments and other
docs point to it.

### Shared terminals

Each session has one **holder** process (`daemon/src/termkeep/keeper.ts`). It is launched
detached, so it survives the terminal window closing and the daemon restarting. The holder owns
claude's PTY and mirrors the screen in a headless xterm, so whoever joins sees the screen as it is
now. Clients reach it only through the daemon: see Terminal socket.

#### Phone view

- **Opening:** the client takes a ticket from `POST /api/chats/{chat}/tty` and connects
  through the Terminal socket, using the route that is currently in use. When that is the local
  route, the app opens the socket for the terminal page (see Local network (direct HTTPS)).
- **Each snapshot** (opening, reconnecting) starts at the latest: the page's history at its end and,
  when the fullscreen view takes the mouse, one Ctrl+End, which brings Claude Code's own view down
  in the terminal too (it's shared). It stays there through the resizes that follow until the finger
  scrolls.
- **A `claude agents` job's view** (a `claude attach` holder): before the phone's view connects, the daemon makes Claude Code
  draw the job for the size the holder will have (the phone's, or a terminal window's when one is on it): a viewer of its
  own takes one row fewer and back, and the view connects once Claude Code has gone quiet, at most about a second. Claude
  Code draws a job for the last of its `claude attach` clients to attach or resize, so without it a window elsewhere at
  another size scrambles the phone's screen. A window there that
  resizes while the phone watches takes the drawing back until the phone's size next changes or it reopens the view.
- **In order:** the page takes output, the server's size (`tty.opened`, `tty.status`) and a snapshot in the order they came: a size
  or a snapshot's reset waits for the output before it, and output after it waits behind it.
- **A tap on a web address** stays on the phone: it opens as one in the chat does (http and https
  only), and claude sees no click.
- **Tickets belong to the device that asked.** Forgetting it closes its sockets at once with 4001,
  terminals included.

#### The holder's socket

For the daemon and `nb`, not for a client.

- **Files:** the meta file is `<support>/terms/<id>.json`, holding pid, childPid, cwd, args,
  origin, sessionId, terminal app and viewer counts. The socket is `<id>.sock` (0600). If its
  usual path is too long for a socket, it is put in a short `/tmp/nebrio-<uid>/` folder instead.
- **Frames:** each frame is laid out as `[type u8][length u32 BE][payload]`. Type 1 carries raw
  terminal bytes (output going to clients, keystrokes coming from them); type 2 carries a single
  JSON message.
- **To the holder:** the messages are
  `{t:"hello", v:1, role:"tty"|"phone"|"control", cols, rows, snapshot}`,
  `{t:"resize", cols, rows}`, `{t:"paste", text, id, replace?}`, `{t:"unqueue", id}` (the holder
  replies with `pasted`; see Taking a prompt out of the queue), `{t:"mode", mode, id}`,
  `{t:"keys", data}`, `{t:"detach"}` (sent when this window leaves deliberately), `{t:"kill"}`,
  `{t:"screen"}` and, last, `{t:"move", to, text?}`. Only the control role may send this last
  one. It means the conversation now carries on in holder `to` (see Switching agents), and the
  holder lets its windows and phones know before it exits.
- **From the holder:** `hello`, `state`, `snapshot`, `moved` and `exit`, as described under
  Terminal socket, plus `{t:"pasted", id, ok, reason?, text?, queued?}`,
  `{t:"moded", id, ok, mode?, reason?}` and `{t:"screen", text, title}`. When `moved` arrives,
  `nb attach` reconnects to holder `to` and draws that holder's screen.
- **This interface is fixed.** Holders outlive a server update, so a daemon and `nb` always have to work
  with holders started by an earlier version. The socket path, the frames, the JSON messages, the meta
  file and the spec file (`<id>.spec`, 0600, read and deleted by the holder) keep their shape. A new
  field is optional, and nobody depends on a field an older holder didn't send.
- **`caps`:** in its `hello`, a holder lists the things it can do by itself. For older holders
  without them, the daemon gets the same result from outside: `screen` to read the box, `keys` to
  send Ctrl+C and Shift+Tab, and two screens taken 0.7 s apart (unchanged means idle).

#### Typing a prompt

- **`paste`:** puts text into Claude Code's own input box and nowhere else, and does so only if
  that box is empty. A dim suggestion or placeholder doesn't count as content, nor does its single
  letter under the cursor, shown inverse and not dim. The text goes in as a bracketed paste, and
  Enter is pressed only after the text appears in the box. Because a dialog or menu replaces the
  input box while it is up, Enter has no way of answering one. Only one prompt is typed at once.
- **A command with a long task:** Claude Code folds a long paste (measured on 2.1.316: five lines, or
  1,586 characters on one; two lines stay whole) into `[Pasted text #1]`, and a box that doesn't start
  with `/name` sends a prompt, so the skill wouldn't run and Claude would get the words as a message.
  With a line break after the first word or past 200 characters, `/name ` is pasted first and the rest
  once it shows: the box reads `/name [Pasted text #1]`, the command runs, and every word is its
  `<command-args>`. A prompt started as an argument (`claude --bg`, a shared terminal) or through the
  SDK never had this.
- **The prompt suggestion** Claude Code offers in an idle box after a turn ("❯ check if the tests pass
  now", its first letter inverse and the rest dim, measured on 2.1.322) is an empty box: what's typed
  replaces it, as at the keyboard (`test/fixtures/suggestion-screens`).
- **A `claude agents` job drawn for another size:** Claude Code draws a job for one size, the last of
  its `claude attach` clients to attach or resize, and sends every client the same frames. A holder of
  another size then shows the job with its box below its last row (or wrapped), and nothing to answer
  (measured on 2.1.322). So when a `claude attach` holder answers `no_input` and Claude Code's registry
  doesn't say it waits on the owner, the daemon makes Claude Code draw it for its own size, and types
  once more: it connects as a phone for a moment, one row shorter and back (only a viewer sizes a holder;
  the size ends as it was, and the phone count shows 1 for that moment), then waits up to 3 s for a box.
  Before `/model`, `/effort` and `/mcp`, which read the screen first, it does the same for a holder
  showing no box. A plain `claude` owns its terminal's size and is never resized for this. Any holder
  gets it, one started before this included: it's the daemon's doing, over the fixed protocol.
- **Reasons when it doesn't:** `no_input` (a dialog or menu is up), `busy_input` (the box holds
  unsent text, given in `text`), `never_begun`, `unnoticed`, and `undelivered` (the box still held
  text after Enter).
- **The spinner's tokens:** `spinnerOf` (`term-link.ts`, `termkeep/screen.ts`) reads the turn's time and tokens from the lines above the
  box, "✢ Moonwalking… (8m 16s · ↓ 2.9k tokens)", "✢ Brewing… (running PostToolUse hook · 27s · ↓ 3.8k tokens)" (2.1.317;
  `daemon/test/fixtures/spinner-screens`). A part that doesn't read is left out, whatever the wording does next. Only
  the tokens are used (`Session.round.units`), the time only to tell a reading from before the turn changed. The word
  before the `…` is `Session.verb` (see Working words).
- **While Claude works:** the input box stays, below the spinner. Enter puts the prompt in Claude
  Code's queue (the box still empties), and `pasted` reports `queued: true`; Claude receives the
  prompt at the end of its current step (see Reading transcripts). The daemon also checks Claude
  Code's registry itself just before typing, and the prompt route replies `addedToUpcoming` in
  either case, with one exception: slash commands. Claude Code runs many of those straight away,
  even over the spinner, so for a command the route replies `false`, and `chat.upcoming` lists the
  ones that really are queued.
- **Text already in the box** stops a prompt from going in, except in two cases: the client
  asked to `overwrite` it, or it is the rest of that same client's previous prompt, which Claude
  Code returns to the box after an interruption. In those cases Ctrl+C empties the box first,
  but only while Claude is idle (no "esc to interrupt" in the footer), and never when the box is
  already empty.

#### Reading the screen

The input box is the text between two horizontal rules that begins with `❯`. Below it come the
owner's status line (if there is one) and the mode line. Claude counts as working if its session
registry (`~/.claude/sessions/<pid>.json`) says `busy`, if a spinner ("✢ Flambéing…",
"⎿ Running…") is above the box, or if output arrived in the last 0.8 s.

The conversation a holder is running is found in the same registry
(`~/.claude/sessions/<childPid>.json`). Because of this, when `/clear` or `/resume` is used
inside it, the terminal moves across to the new session id.

#### Permission mode

`mode` works by pressing Shift+Tab until the line below the box shows the wanted mode. The
first, "manual mode on", is `default`; after it come "accept edits on", "plan mode on",
"auto mode on" and "bypass permissions on". If the mode can't be reached, the previous one stays.

#### Size

The PTY's size follows whoever used it most recently, as in tmux. For a terminal window, that
means attaching, resizing or typing; for a phone, it means typing or resizing, or attaching at a
time when no terminal window is open. A phone that only watches shows the whole window's screen,
shrunk to fit. Every resize makes Claude Code redraw. A pinch on the phone sends the resulting
size once, as a `tty.sized` message, 300 ms after the fingers lift, not at each step of the gesture.

#### Widths

- The holder's headless xterm and the phone's page count a character's columns the same way, with
  `@xterm/addon-unicode-graphemes` (`term.unicode.activeVersion` `15-graphemes`, ambiguous
  characters narrow): an emoji is 2, and so is a whole sequence (❤️, 👨‍👩‍👧, 👋🏽, 🇫🇷). That is
  as close as xterm.js gets to Claude Code's own count (`Bun.stringWidth`), and a snapshot only
  lines up where the two copies agree.
- A holder's `tty.opened` says `unicode` before its `tty.screen`, and the page takes those rules.
- A holder started before this has no `unicode` and keeps xterm's default widths (`6`) until its
  session ends: holders outlive a daemon update, and the page draws its snapshot by the rules it was
  kept by. A holder that couldn't load the add-on says `6` too.
- A page without the add-on, with a newer holder, is out by a column or so on lines with emoji until
  Claude Code redraws them.
- `nb attach` windows draw with whatever widths their own terminal has.

Queries from programs to the terminal (device attributes, cursor position) are answered by the
attached terminal. The holder answers them only when no terminal is attached.

#### Closing and ending

- **Closing a window:** when the last window of a session started from a window closes, the
  session stops half a minute later, as plain claude does. The exceptions are a phone viewing it,
  or the window leaving with Ctrl+\ (detach). Sessions started from a phone keep going
  regardless.
- **Auto-accept:** in sessions started from a phone, Claude Code's "trust this folder?" prompt is
  accepted automatically, since the owner already chose the folder in Nebrio.
- **Idle:** when a session has been unwatched for 12 hours and silent for the last 2, the holder
  closes it; History still lists it.

#### Codex holders

Codex holders are marked `meta.agent: "codex"`. They run
`codex --remote unix://<id>.cx.sock --cd <folder>`, so Codex's TUI reaches Codex's app-server
through the holder's own socket. Every frame passes through the holder untouched; leaving aside its
temporary title threads, it learns the thread from the replies to `thread/start`, `thread/resume`
and `thread/fork`. The holder uses that thread as its `sessionId`, which appears in its
`tty.opened`/`tty.status` messages and its meta file. A new thread becomes a Codex session (origin
`tty`), which is followed once Codex has recorded it. Prompts from clients go over the app-server
instead of being typed into the TUI, and show up in it live; `paste` and `mode` reply `no_input`. A
Codex holder started from a phone accepts Codex's "Trust this folder?".

#### `nb`

`<support>/bin/nb`, written by the daemon.

- `nb run [claude args]`: start and attach; exit 97 means "not interactive, run plain claude".
- `nb run-codex [codex args]` is the Codex equivalent, for Codex's TUI. It covers plain `codex`,
  a prompt, `resume` and `fork`, with the TUI's options. Anything else, or Codex switched off for
  Nebrio, gives exit 97, and the shell runs plain codex.
- `nb attach [id|session id|project]` and `nb ls`.
- Ctrl+\ detaches an attached window. On any exit other than claude's own, the terminal's modes
  are reset (keyboard protocol, paste, focus and mouse reporting, cursor).

### A folder Claude Code hasn't trusted

Claude Code asks once per folder whether to trust it, on its own screen. A `claude agents` job has no
screen to ask on: `claude --bg` in a folder nobody has trusted exits with "Workspace not trusted. Run
`claude` in <folder> once and accept the trust prompt, then retry." (2.1.337, measured in a throwaway
home). The server reads that, and the client asks the question instead (2026-12-07):

1. `POST /api/chats` answers 409 `folder_untrusted`, its `directory` the session's folder as the client
   sent it, its `caution` Claude Code's own words from its trust screen (`daemon/src/trust/trust.ts`,
   `TRUST_WORDS`, held against a recorded screen in `daemon/test/fixtures/trust-screens/`). Since Claude Code 2.1.353
   (recorded 2026-12-20) the screen is "Trust this folder?", the folder, one warning ("Files here can run code without
   asking.") and a docs link, with a menu that starts on No; 2.1.337 to 2.1.352 drew "Accessing workspace:" and two
   longer sentences (`TRUST_WORDS_2_1_337`). The server reads and answers both, since a server's Claude Code and its
   apps update at different times; `caution` carries the current words. Nothing is
   trusted and nothing starts. The app's new-session sheet and the desktop's new-session pane show it as a
   card: the folder, Claude Code's words, what Yes does, "Yes, I trust this folder" and No.
2. **No** (or the card dismissed) sends nothing. The words and files stay in the box.
3. **Yes** sends the same start again with `trustWorkspace` (the folder) and `confirmRun: true`. The
   server checks, in order: Codex has no such question (409 `engine_cannot`); `confirmRun` is exactly
   `true` (403 `confirm_run`); `trustWorkspace` is the session's own folder, after links are followed
   (400 `trust_elsewhere`). Then, unless Claude Code's own file already has an entry of its own for that
   folder with the question answered Yes (a trusted parent doesn't count: `claude --bg` 2.1.353 doesn't
   count it and plain `claude` asks anyway, measured 2026-12-20; counting it made Yes ask for ever):
   - It refuses (409 `trust_refused`, saying why and to run `claude` there once by hand) a folder the
     server never trusts for anyone: the home folder or one that holds it, Claude Code's or the server's
     own folders, and a folder that holds keys or passwords (the lists the Files browser refuses with),
     and a folder inside a git repository whose root is above it, since Claude Code's question there
     trusts the whole repository.
   - It starts a plain `claude` there in a hidden terminal of its own (no hooks, no MCP servers, its own
     session id, never listed as a session), reads the screen, and answers only Claude Code's plain
     folder question, for exactly that folder and in the words the client showed, with "Yes, I trust
     this folder". Any other screen (a repository's question, the home folder's session-only one,
     another folder's path, other words) is refused with
     `trust_refused` and nothing is answered (only Ctrl+C, to end it). Claude Code saves the trust (`hasTrustDialogAccepted` on
     that folder alone); the server waits until its own file says so, then ends the one-off with Ctrl+C
     twice before it sends anything. Nothing reaches a model and the one-off leaves no transcript.
   - It fails with 409 `trust_failed` when Claude Code ended before asking, its question changed, the
     trust wasn't saved, or nothing happened within 30 s; 409 `claude_missing` without Claude Code.
   - Then the session starts as any start does, with the same prompt, model, mode, effort and files.
4. A start that isn't a `claude agents` job never sees this: a shared terminal answers Claude Code's
   question itself, as it always has (see Shared terminals), and a session through the Agent SDK isn't
   asked. Codex's own folder trust is Codex's: its terminal answers it, as before.

Two Yes for the same folder at once run one one-off. daemon.log says "trust:" with the folder, never the
screen.

### Isolated sessions

A Claude Code session that runs in a hardened container on the server, so it can run with every
permission ask skipped without reaching the rest of the machine (`daemon/src/iso/`; what holds and what
doesn't: docs/SECURITY-MODEL.md, "Isolated sessions"). Off unless the owner turns it on on the server
(`nebrio isolated on`, the setting `isolated`); the image is built by itself
(below, "The image") or with `nebrio isolated image`, and the sign-in token stored with
`nebrio isolated token --setup` (docs/LINUX.md). The apps start one from New session, mark it on Home and in the session sheet, show its end checks with Restore, and draw its
settings (below, "From the apps").

- **A Linux server only:** they need Docker and Linux's own isolation. On a Mac, `GET`/`PUT
  /api/isolated/setup`, `POST /api/isolated/image`, a start with `isIsolated: true` and the local API's
  `/api/isolated` give 501 `feature_missing` with `{capability: "isolated"}` and the sentence "Isolated
  sessions need Docker on a Linux server. This server is a Mac." (`daemon/src/iso/here.ts`), and
  `nebrio isolated` says the same and exits 1. `missingFeatures` doesn't list them yet.

- **Starting one:** `POST /api/chats` with `isIsolated: true` and `confirmIsolated: true` (exactly; the
  client's one-tap confirm, which says the session runs with every ask skipped in its container). The
  network is `internet` (the default: public addresses only) or `lan`, the local network, only while the
  server's "Allow local network" (`isolatedLocalNetwork`) is on, else 403 `isolated_network_off`. With
  `lan` the LAN is open (10/8 and 192.168/16), and this server like any machine on it, on its LAN addresses
  and every port but those Nebrio itself listens on (its API, local API and local route, as bound now)
  and file sharing (NFS, rpcbind, mountd, SMB), which stay closed; Docker's ranges (the session's gateway
  among them), loopback, link-local (cloud metadata), CGNAT, multicast and the home's public address stay
  closed too. The apps don't offer a choice: they send the network the server's setting gives, show it as
  a line on New session and in the confirm ("Local network" or "Internet only"), and an older app's
  `lan` is refused the same way while the setting is off. A resume, fork or Rewind's copy keeps `lan`
  only while the setting is on, else it runs with the internet only and the session says so from then on.
  `workspacePath` is
  the project folder, writable; `isolatedFolders` are extra folders, read-only unless `isWritable`.
  Every folder is checked by its real path: a link on the way, the home folder or a folder holding it,
  Claude Code's and the server's folders, key places, system folders, a compose stacks folder (compose
  files beside `env/` or `volumes/`) and anything in its `env/` or `volumes/`, a network file system,
  the owner's `isolatedRefusedFolders`, and a folder overlapping another running isolated session's
  writable one are refused (`isolated_folder_refused`, its `obstacle`); folders on the server's PATH,
  `~/.local/bin`, `~/.local/share/claude`, `~/.config/systemd`, `~/.config/autostart` and the folder
  the image was built from are refused as writable. Only Claude Code; `createWorkspace`, `uploads` and
  `trustWorkspace` aren't offered with it yet (400 `isolated_unsupported`). It always runs in a shared
  terminal, never through the SDK or as a `claude agents` job. Also refused at the start: no sign-in
  token (409 `isolated_token_missing`), and the home's public address never learnt (503
  `isolated_address_unknown`, below).
- **The home's public address:** the firewall refuses it, so a router's hairpin can't turn it into a
  LAN address. The server learns it itself: one plain HTTPS GET to `https://api.ipify.org/` with a
  generic user agent and nothing else, kept in `<support>/iso/home-address.json`, asked again every ten
  minutes while a session runs and pushed into each firewall when it changes. A container still being made is
  left alone by that: its start ends with a look of its own, gives the firewall the address the home has by
  then, and is refused (500 `isolated_failed`) when the firewall doesn't take it, before Claude Code runs. A failed lookup keeps the
  last address; with none ever learnt a start is refused and running sessions stop (`firewall_stale`).
  The setting `isolatedHomeAddresses` (addresses, or names resolved on the server) overrides it, and
  then nothing is asked.
- **Its hooks:** only ids its own Claude Code started are taken: the session the server started or
  resumed, the next one after a `/clear` (its `SessionEnd` with `reason: "clear"`, then within 60
  seconds one `SessionStart` with `source: "clear"`), and a branch whose transcript in the container's
  own records is `forkedFrom` one of its ids. Subagents' and fork subagents' hooks carry the session's
  own id. Any other id gets 403 and never becomes a chat.
- **In the container:** Claude Code runs with `--dangerously-skip-permissions` (there only) and
  `--add-dir` for each extra folder, as the server's user, from the server's own Claude Code mounted
  read-only. Its `~/.claude` is the owner's `CLAUDE.md`, `settings.json` (with the server's hooks, the
  status line, helper commands and every variable whose name looks like a secret taken out) and
  `keybindings.json`, plus the owner's skills, plugins, agents, commands, hooks, lib, writing_style,
  output-styles and rules folders through overlays (what the session changes there is thrown away),
  `plugins/data` hidden, and this project's memory. `~/.claude.json` is a fresh one with only the
  owner's user MCP servers and this folder's.
- **Nothing asks for permission in there.** An ask rule beats Claude Code's Bypass, so none reaches the session:
  `permissions.ask` is left out of the owner's `settings.json`, and a managed settings file, read-only in the container
  (`/etc/claude-code/managed-settings.json`), makes its own permission rules the only ones that count
  (`allowManagedPermissionRulesOnly`). They're the deny rules of the owner's settings, the project's
  `.claude/settings.json` and its `.claude/settings.local.json` as they are at the start; none of those files is changed.
  What Claude Code still asks about (a hook that says ask, an `rm` of a system folder) comes over the container's own hook
  socket, which answers a tool's `PermissionRequest` with allow at once: no permit is opened and nothing is put in the chat. A
  question (`AskUserQuestion`) and a plan (`ExitPlanMode`) stay the person's. No other session is ever answered like that.
  `CLAUDE_CODE_EXPERIMENTAL_CODE_MODE` is left out of its settings and environment, so Code Mode's question before the first
  prompt doesn't come up.
- **Claude Code's own one-time questions:** a notice or question that Claude Code asks once, in a person's own Claude Code
  after their first answer, would stop a run nobody watches (2.1.353's "Autocompact now defaults to 400k tokens… 1. Apply (all
  models) 2. Apply (Sonnet 5.5 only) 3. Keep 1M" stopped every isolated session on 2026-12-20). The known ones are settled
  before Claude Code starts, with the answer that keeps things as they were, as seeded settings and never as keys sent blind:
  `settings.json` in the session's `~/.claude` has `autoCompactWindow: 1000000` (the answer "Keep 1M"; `daemon/src/iso/home.ts`,
  `SETTLED`), unless the owner's own `settings.json` already has an `autoCompactWindow` of any value, which is copied as it is. A
  new known one is a line in `SETTLED` (or in `~/.claude.json`'s fresh copy, `image/setup.py`) and a screen in
  `daemon/test/fixtures/iso-notices/`. Not run against a real Claude Code: that the setting keeps the notice from showing is
  read from the binary's own words (Keep saves 1M), not measured. For one not known, see "Following" below.
- **The session on the wire:** in every list like any other, with `Session.isolation`. Its transcript is
  read from the server's own copy, made through a guard, never from the file the session writes. The
  flag is sticky: a resume, a fork, a Rewind's copy and a send to an ended one all come back in a new
  container; switching agents is refused (409 `isolated_unsupported`).
- **At the end:** the container and everything of it are removed, also when the end comes while it's still being made: the
  start is refused (500 `isolated_failed`), and the end is done only once the making has stopped and nothing is left. The end check looks at the files of
  each writable folder that make the owner's own tools run something without being asked
  (`.claude/settings*.json`, `.claude/hooks/*`, `.claude/skills/*`, `.claude/commands/*` and
  `.claude/agents/*`, in the folder and in any folder inside it, `.mcp.json`, `.envrc`, `.npmrc`, `.gitattributes`,
  `.gitmodules`, `.git/config`, `.git/hooks/*`, `.git/info/attributes`, `.vscode` tasks, settings and
  launch, `.devcontainer/*`, `.idea` workspace and run configurations): one changed or new since the
  start is moved to `<support>/iso/quarantine/` and the original put back. Setuid and setgid bits are
  stripped; links leading outside, fifos and devices, and changes to compose files, Dockerfiles,
  services, workflows and `bin/*` are reported, and so are changes to `CLAUDE.md`, `CLAUDE.local.md`
  and `.claude/CLAUDE.md` anywhere in the folder (left as the session wrote them). The results are kept
  in `<support>/iso/checks.json`. A check that found anything raises one `notice.raised` (handle
  "Isolated session").

#### From the apps

- **Settings:** `GET /api/isolated/setup` answers `{isReady, obstacle, guidance, fields}`: whether a
  start can go now, the code that would refuse it (`isolated_off`, `claude_missing`,
  `isolated_image_missing`, `isolated_token_missing`, or null) and what to do, in words. `fields` are
  the settings as data, each `{field, heading, about, widget, …}`: `isolated` (`widget: "toggle"`,
  `setTo`), `token` (`"status"`, `condition` `stored` or `absent`, `invocation` the server command,
  `nebrio isolated token --setup`, which the apps show with Copy while it's absent; never its value), `image` (`"status"`, `condition` `built`, `building`, `build_failed` or `absent`,
  `canBuild`), `isolatedLocalNetwork` (`"toggle"`, "Allow local network", off by default),
  `isolatedCommand` (`"toggle"`, "Allow starting from the server", off by default; below, "From the server's
  command") and `isolatedNote` (`"toggle"`, "Tell agents about it", off by default; below, "The note at a session's
  start") and `isolatedCommandLimit` (`"stops"`, "Isolated sessions at once": `stops` is `[1, 3, 5, 10, "unlimited"]`
  and `setTo` the one in force, 1 until the owner sets another; below, "How many at once"). An app shows a toggle it
  doesn't know, but can't change it: one that's to switch it sends the `PUT` for its `field` as for the others. A
  server from before `isolatedCommandLimit` has no such field, and an app that finds none shows no slider.
  `wantsConfirm` marks the ones whose turning on asks first. `PUT /api/isolated/setup {field, setTo,
  sure?}` changes `isolated`, `isolatedLocalNetwork`, `isolatedCommand`, `isolatedNote` or `isolatedCommandLimit` and answers the same; turning
  `isolatedCommand` or `isolatedNote` on with the admin token instead of a paired device's is 403 `paired_device_only`, confirmed or not (off is taken
  from either); turning any of them on without `sure: true` is 403 `confirm_needed` with what it does (for the local network: that a session can reach
  every machine on the server's network, the server included; for the command: that any program running as the
  owner can then start them, as many at a time as the limit; for the note: that it goes into every new Claude Code session's context, and only asks); a bad value is 400 `setting_wrong`.
  **What agents are told** is one of three, in the field `isolatedNoteMode` beside the boolean (`widget: "choice"`,
  `setTo` `"off"`, `"tell"` or `"always"`; `choices`: `[{value, heading, about, needs?}]`, the rows as a client draws them;
  `needs` says what has to be turned on before that row can be chosen). `isolatedNote` stays a boolean for older apps, on
  for both `tell` and `always`; an app that finds `isolatedNoteMode` draws it in the switch's place, and a server from before
  it has the switch alone. `PUT {field: "isolatedNoteMode", setTo, sure?}`: `tell` and `always` need a paired device (403
  `paired_device_only`); going to `always` from anything else needs `isolated` and `isolatedCommand` on (409 `isolated_off`
  or `isolated_command_off`) and `sure: true` (403 `confirm_needed`); `tell` from `off` needs `sure` as the switch does;
  `off` and `always` to `tell` ask nothing; any other value is 400 `setting_wrong`. `isolatedNote: true` turns `off` into
  `tell`, never into `always`, and leaves one that's on as it is; `false` is `off`. An app from before the field may show
  it as a part it can't change.
  `isolatedCommandLimit` asks for no confirm, from a paired device or the admin token alike: its `setTo` is exactly `1`, `3`, `5`, `10` or the
  word `"unlimited"`, and any other value (`2`, `"3"`, `"Unlimited"`, `null`) is 400 `setting_wrong` with nothing changed. An
  older app's `isolatedHostPorts` (a list of server ports, gone) is 400 `setting_wrong` saying so, and
  nothing is stored; a server that kept one in its settings drops it at its next start, so it's gone
  from the file at the next save. `POST /api/isolated/image
  {sure: true}` starts a build from the installed server (202, the setup again); 409
  `isolated_image_source` when the server runs from a git checkout: one whose repository tracks the
  server's files, not an installed copy that only lies under a repository, such as a home folder whose
  dotfiles are in git.
- **The image** is also kept by itself while they're on, on an installed server. `GET /api/isolated/setup`,
  which the apps ask on opening New session or the Isolated sessions page, and a `PUT` that leaves them on
  start a build when there's no image, and, while automatic updates are on (`autoUpdate`, unset: on), when
  an update changed what the image is built from (`recipe` in `iso/image.json`: a hash of the image's
  folder and the server's user). The answer doesn't wait for it: `condition` is `building`. With no image
  yet, `guidance` says to come back; an image already there starts sessions until the new one is done.
  After a failed build none is tried by itself for an hour; `POST /api/isolated/image` still builds at once.
- **End checks:** `GET /api/chats/{chat}/isolated-checks` answers `{checks}`, oldest first, each
  `{ref, endedTime, cause, directories}`; `cause` is `closed`, or the server's code (`firewall_stale`,
  `too_much_disk`, `server_restarted`, `time_limit` for one the server's command started, …). Each directory is `{location, quarantined, putBack, stripped,
  outsideLinks, specials, watchedChanges, claudeMdChanges, isCut}`: `quarantined` items are `{location,
  edit, restoredTime}` (`edit` `changed`, `new` or `removed`; `restoredTime` null until put back), the
  two change lists `{location, edit}`, the rest paths inside the folder. The server's quarantine folder
  never leaves it.
- **Restore:** `POST /api/chats/{chat}/isolated-checks/{check}/restore {directory, location, sure}` puts
  one quarantined file back and answers `{checks}`. Without `sure: true`, 403 `confirm_needed` (it says
  the owner's tools may run code from it); 404 `check_missing`; 409 `isolated_running` while the session
  runs again; 409 `restore_refused` when it's already back, isn't in that check, or the way back isn't a
  plain folder.

#### Review and bring back

What an isolated session's copy has that its start didn't, and the way to bring it back into the real folder (owner, 2026-12-20: "Review and bring
back from the app"; `daemon/src/iso/review.ts`, `review-route.ts`). For a paired device or the admin token, like the end checks; 501 `feature_missing` on a
Mac. **The copy** is the session's project folder (`workspacePath`), what `nebrio isolated guide` has an agent make with `git clone`, and **the real
folder** is the project it was cloned from; the server doesn't know which that is unless it is told, so a bring back names it. Only the project folder is
reviewed, not the extra folders. The files of a session are named by its id: `/api/chats/{chat}/isolated-review…`, 404 `not_isolated` for any other.

- **Where it started.** Every isolated session's start is recorded with it (`Session`'s record in `<support>/iso/sessions.json`, `start: {head}`): the commit the
  project folder's HEAD was at when its container began, or `head: null` for a repository with no commit; the first start stands, so a resume keeps it. A session
  from before this has none, and its review lists no commits (`since` is null) and offers no bring back; its uncommitted changes are still reviewed. A resume or a
  fork that comes back in a new container before it has one gets that container's start.
- **`GET /api/chats/{chat}/isolated-review`** answers `{isRepo, cannot?, folder, branch, head, since, commits, moreCommits, hasMerges, committed, uncommitted,
  flagged, protectedGlobs, notShown, beyondShown, plusTotal, minusTotal, real}`. `head` and `since` (the start) are 12 letters of a commit, `commits` newest first
  `{id, subject}` (100 at most, `moreCommits` the rest), `hasMerges` whether any of them is a merge. `committed` is the net change from the start to HEAD and
  `uncommitted` what the working tree has beyond HEAD (changed, removed and new files that aren't ignored), each file `{location, standing: M|A|D, newFile, plusLines,
  minusLines, nonText}`, 500 at most (`beyondShown`). A file that holds credentials (the same test as "What changed") is only counted in `notShown`, never named. `isRepo`
  false: the folder isn't a repository of its own, git couldn't be run on it or its settings can't be made safe to read, and `cannot` says so; nothing else is there.
  Git runs as in "What changed": inside the container for a copy a running session can write, else here with no hook, no external diff or text conversion and every
  filter, diff and merge driver the folder's configuration names emptied. `real` is a folder the server suggests bringing the work back to: the folder of the session
  that started this one (`isolation.startedBy`), when it is the top of a git repository that has the commit the copy started from; else null.
- **The files that must not change.** `flagged` is `[{location, why}]`, the files of either list that are named by the project's **`.nebrio/protected`**
  (`why: "protected"`), or that make the owner's own tools run something by themselves (`why: "runs"`: the files the end check moves out of a copy, `.claude/settings.json`,
  `.mcp.json`, `.envrc` and the rest of its list: docs/SECURITY-MODEL.md, "Isolated sessions"). The protected file is a text file, one glob per line; blank lines and
  lines that start with `#` are ignored (500 lines of 300 characters at most). A name with no `/` matches a file or folder of that name at any depth (`*.lock`,
  `secrets`); a leading `/` anchors it at the top of the project (`/deploy.sh`); a trailing `/` means a folder and what's in it (`migrations/`); `*` and `?` stay inside
  one name, `**` goes across folders (`infra/**/*.tf`). **It is read from the copy's start commit, never from what the session left**, so a session can't take its
  own protection out; and a change to `.nebrio/protected` itself is always flagged. `protectedGlobs` is how many globs the start's file had, null when it had none.
  Nothing is refused for being flagged: the review only says so, at the top, in the caution colour.
- **`GET …/isolated-review/diff?part=committed|uncommitted&location=<file>`** answers one file's differences as "What changed" does
  (`{location, patch, cutShort, nonText}`, 256 KB at most): 404 `nothing_changed` for a file that isn't in that part of the review (so also a credential file), 400
  `location_wrong` for a request without a part or a file.
- **`POST …/isolated-review/patch`** writes the uncommitted changes as one patch file the server keeps, `<support>/iso/kept/review-<chat>/uncommitted.patch` (0600
  in a 0700 folder; the same patch, with the same limits, as "Nothing lost at the end"), and answers `{path, files, notInPatch, isCut}`; `path` is null when there is
  nothing to put in it. **Nothing is applied anywhere.** 409 `isolated_running` while the session runs, 409 `patch_refused` when git can't read the copy. The
  patch itself never leaves the server.
- **`POST …/isolated-review/bring`** `{how: "apply"|"branch", folder, branch?, head, sure?}` brings the copy's commits since its start into the real `folder`:
  `apply` cherry-picks them, oldest first, onto the branch the folder is on; `branch` makes the new branch `branch` at the copy's HEAD, not checked out and with no file
  of the folder touched. `head` is the review's `head`. **Everything is checked first**, and a refusal says why in words, with `files` where files are the reason:
  409 `isolated_running` while the session runs; 409 `bring_back_unknown_start` (no record of the start), `bring_back_nothing` (no commit since it), `bring_back_moved`
  (the copy's HEAD isn't `head` any more: review again), `bring_back_unreadable` (the copy or the folder isn't a repository git can safely be run in), 400
  `bring_back_folder_refused` (a folder an isolated session may not write, "Folders" above, or the copy itself, or a folder inside it; with `location` and `obstacle`),
  409 `bring_back_not_its_project` (not the top of a git repository, or without the commit the copy started from), `bring_back_busy_folder` (in the middle of a merge,
  rebase or cherry-pick), `bring_back_merges` (apply only: a merge commit among them), `bring_back_detached` (apply only: no branch), `bring_back_dirty` (apply only:
  staged changes anywhere, or uncommitted changes in a file the commits change, listed in `files`), `bring_back_branch_exists`, 400 `bring_back_wrong` (a name git
  won't take, or a missing field), 409 `bring_back_busy` (another bring back is going on). **Without `sure: true`** the last answer is 403 `confirm_needed` with the
  words to show and `{how, folder, branch, commits}`: the folder, the branch it goes onto (or the new one) and the number of commits. With it, `apply` fetches the
  copy's commits into the folder's own store under a name of the server's (`refs/nebrio/incoming-<pid>`, deleted again) and cherry-picks them with no hook and no
  driver, **all or none**: on a conflict the cherry-pick is aborted and the folder read back to be sure it is as it was, then 409 `bring_back_conflicts` names the files
  (`files`); a stop with no conflict (a commit that is already there, no name and email for commits in the folder) is 409 `bring_back_failed` saying so. It answers
  `{how, folder, branch, head, count}` once the folder shows `count` new commits; `head` is its new HEAD. **Nothing is ever pushed**, and no remote is read or
  written: the copy has none, and the fetch is from its folder.
- **The folder the commits go into** is the one the request names, checked as an isolated session's own writable folder is (a link on the way, the home folder, key
  places, system folders and the rest), and it has to be a repository whose history holds the copy's start. An app lets the person write it, with the server's
  suggestion in it.
- **Fixtures:** `rest-isolated-review`, `-review-diff`, `-review-diff-new`, `-review-diff-unknown`, `-review-not-isolated`, `-review-patch`, `rest-isolated-bring-ask`,
  `-bring-dirty`, `-bring-moved`, `-bring-branch`, `-bring-branch-exists` and `-bring-apply`.

#### From the server's command

`nebrio isolated run`, `watch`, `tell`, `stop`, `unqueue` and `limit` (docs/LINUX.md) start isolated sessions from the server
itself, follow it, send it a message and end it (`daemon/src/iso/command.ts`). Their routes are on the local API
only, with the admin token; no app uses them, and the API and the local route don't have them. The apps have one thing
of it: the queue of starts that wait for a place (below, "The queue"). On a Mac they
answer `feature_missing` like the rest.

- **Allowed** only while `isolatedCommand` is on (above), which only a paired device turns on, and `isolated` is.
  `POST /api/isolated/command {isOn: false}` turns it off; `true` is 403 `paired_device_only`.
- **Starting:** `POST /api/isolated/runs {folder, task, reads?, minutes?, startedBy?, queue?}` answers `{ref, folder, reads, network,
  startedTime, endBy}`. It makes the request above (`isIsolated`, `confirmIsolated`) with `isolatedNetwork: "internet"`
  and each of `reads` read-only, and hands it to the same route, so every check, refusal and end check is the same.
  Any other key is 400 `isolated_run_wrong`: the local network can't be asked for, whatever `isolatedLocalNetwork`
  says. 403 `isolated_off`, 403 `isolated_command_off`, and 409 `isolated_run_busy` while as many as the limit (below) run
  or are ending, or while another start is going on: starts are taken one after another. It carries `running`, the id of
  each session that holds a place (one just starting or ending has no id yet and isn't in the list), and `runningIn`, the
  first of them. At the limit 1 its words are the ones it always had.
- **How many at once:** `isolatedCommandLimit` (settings, `<support>/settings.json`) is 1, 3, 5, 10 or `"unlimited"`, and 1
  where it isn't set, so a server's behaviour is the same until its owner sets it. A start is refused when that many
  hold a place; `"unlimited"` never refuses for the count. A session holds its place until its container is gone, also
  while it's being ended. It's set by an app (`PUT /api/isolated/setup`, above), or by the command: `POST /api/isolated/limit
  {limit}` (admin token, local API only; `limit` as `setTo`, else 400 `setting_wrong`) answers the status below.
  Lowering it stops no session that runs: it only refuses a start until fewer run. Each run keeps its own copy, time
  limit and container, and one's end or stop never touches another's. The server's book of them
  (`<support>/iso/command.json`) keeps every one that still runs, however many ended after it.
- **The queue** (owner, 2026-12-20; `daemon/src/iso/queue.ts`): `queue: true` on a start puts it in a queue when it would be refused for
  how many run (409 `isolated_run_busy`, below the limit too while another start goes on), and answers `{isQueued: true, id, place,
  folder, reads, minutes, queuedTime}`, `id` being `q-…` and `place` from 1. Without it a full limit refuses as before; `queue` that
  isn't `true` or `false`, or a folder that isn't there, is 400 `isolated_run_wrong`, and a queue of 50 is 409 `isolated_queue_full`.
  Its folder, folders to read, minutes and task are kept as asked, in `<support>/iso/queue.json` (0600), so a restart finds
  them; a restarted server counts the places as it did (a run counts from its folder) before it begins any. They begin in the
  order they came, looked at every second: while a place is free the first begins, as a start from `run` does through the same
  route and checks, and the next only for the next place; **its minutes count from when it really starts** (`endBy` is made then).
  A start without `queue` while some wait, even with a place free for the moment, is 409 `isolated_run_busy` saying the queue goes
  first (`queued`: how many). One whose folder is gone when its turn comes, or that the server refuses then (the route's own
  refusal: a folder it won't take, no image, no token), is **dropped, not retried**: its words are kept as `why` and said by
  `watch`, `status` and the log (which never has the task). Turning "Allow starting from the server" or isolated sessions off drops
  every start that waits, saying so: the queue never starts what the command may not.
  `GET /api/isolated` (local API) has `queue`: `[{id, folder, task, queuedTime, place}]` while any wait, `task` being only its first
  line in plain words (at most 120 characters, the sign-in's value never in it), and `queueDropped`: the newest five dropped, each `{id,
  folder, time, why}`. `GET /api/isolated/runs/{id}/steps` for a `q-…` id answers `{queued: {id, place, folder, minutes, queuedTime},
  steps: [], …}` while it waits; once it began `{queued: null, startedAs: <session id>}`, and then the session's steps are
  asked by that id; dropped or removed, `{queued: null, dropped: {time, why}}` (`watch` says it and exits 12; a taken-out one says "It
  was taken out of the queue."). `POST /api/isolated/runs/{id}/unqueue` takes a waiting one out (`{id, isRemoved: true}`; 404
  `isolated_run_unknown` when it doesn't wait, 409 `isolated_run_starting` while it is being started this moment, 409
  `isolated_run_started` when it already began); `tell` and `stop` of one that waits are 409 `isolated_run_queued`. What was
  queued is kept after it ends, as `{id, folder, how, ref?, why?}` only (the last 30), never its task.
  **For the apps** (paired device or admin token, API and local route; 501 `feature_missing` on a Mac): `GET /api/isolated/queue`
  answers `{queue: [{id, folder, task, queuedTime, place}]}` and `POST /api/isolated/queue/{id}/remove` `{id, isRemoved: true}` (404
  `isolated_queue_unknown`, 409 `isolated_run_starting`). An app can see and remove a waiting start, never add one. There is no
  topic: the apps ask while they show the Sessions list. The apps' own starts aren't limited (the limit is the command's), so
  they have no queue to choose. Fixture: `rest-isolated-queue.json`.
- **Nobody reads along**, so Claude Code gets a few words beside its own instructions (`--append-system-prompt`;
  `ALONE_NOTE` in `iso/sessions.ts`): the task is agreed, it picks the simplest way itself where a rule says to offer or
  wait, every limit and "never" still holds, and it ends with what it did and couldn't. An app's session gets none.
- **Who started it:** `startedBy` is the session whose shell the command was typed in (`CLAUDE_CODE_SESSION_ID`, sent when it
  looks like an id). The server keeps it when it knows that session and gives it as `isolation.startedBy`; anything else
  is left out, never refused. It stays with the isolated session through a resume, a `/clear` and a fork. When the one
  that started it goes on under another id (a `/clear`, a rewind's copy), it names that one, and the apps get the
  session again after a `/clear`. It's a label: no check reads it.
- **The time limit:** `minutes` is a whole number from 1 to 240, 30 when absent. It's kept with the container's own
  record (`endBy`), looked at every second and again as soon as a restarted server has taken its containers
  back. Then the container is ended, its check's `cause` is `time_limit` and the chat gets a notice saying so. A
  message doesn't move it. While the server itself is stopped nothing ends the container: the next start does.
- **The warning:** 10 minutes before `endBy` (a third of its time for a run of under 30 minutes, taken in whole minutes) the
  server types one message into its terminal, as `tell` does and never a resume or a fork: `From the server: your time ends at
  HH:MM, 10 minutes from now. Commit what is worth keeping, and write your report now.` (HH:MM on the server's clock, and the
  minutes left, as the container's clock may differ). Once per run: its time is in the book (`warnedTime`) and a restarted server
  doesn't say it again. Never to a run that is ending or ended, nor to one with no time limit (the apps'). A message that can't be
  typed in yet (a question is up, its terminal isn't there) is tried again every 10 seconds until its time is up. `watch` has a
  `warned` step for it (below). When the warning is typed in, the connected clients hear `{topic:"isolated.ending"}` once, with the same
  latch: none for a warning that couldn't be typed in, and none again after a restart.
- **Following:** `GET /api/isolated/runs/{chat}/steps?after=&journal=` answers `{session, journal, steps, next, isMore,
  waiting, menu, ended}`, at most 500 steps at once, from `after` on when `journal` is still the one given, else from the
  start. A step is `{key, step, time, content, tool?, helper?, lines?, isCut?}`: `step` is `asked`, `says`, `tool`, `failed`,
  `problem`, `report`, `warned` (the server told it its time is nearly up: its own step, not read from the session's files, with
  the key `time-warning` and `content` `of the time limit: its time ends at HH:MM`; it comes after the steps read so far, and
  once) or `settled` (the server answered a one-time question of Claude Code's that nobody answered: its own step too, key
  `settled-<time>`, once each, kept in the book as `settled`; `content` says the question's heading and the choice), `helper` names the subagent that did it, and `key` stays the same across a restart. `content` is
  always one line. `waiting` is `message` (its turn is done, and everything up to its end is in the steps), `answer` (a question
  or a dialog) or null. `menu` is what it asks then, also before its first step:
  `{ref, question, choices}`, each choice `{caption, detail?, isTicked?}` in the order of its numbers, from 1; null when nothing
  is up or it couldn't be read (only an app can answer then). A menu that may be one of Claude Code's own one-time questions
  (above) also has `isOneTime: true`, and, when the server will answer it, `answersAt` (milliseconds: when it has waited 2 minutes,
  counted from when the server first saw this very menu) and `answer: {number, caption}`, the one choice that keeps things as they
  are. `ended` is null until its
  container and everything of it are gone, then `{time, cause, why, checks, kept}` (checks as the apps get them; `kept` below).
  `why` ends with what the folder had left, as in "Nothing lost at the end". Steps are read
  from the server's own copy of the transcript. Escapes, control and invisible characters are taken out, secrets
  masked as in titles and commands, the sign-in token's value too, and each text cut to 2000 characters. After
  20,000 steps one `problem` says no more are shown.
- **`watch --json`** prints one object per line: `{step, time, …}`, the step's own fields (`content`, `tool?`, `helper?`, `lines?`,
  `isCut?`) beside them. The lines that come from `steps` (`asked`, `says`, `tool`, `failed`, `problem`, `report`) also carry the
  step's `key`, exactly as the server gave it; `started`, `waiting`, `ended` and `checks` lines have none. It's for following
  without repeats across replays: `steps` sends everything again from the start when its `journal` isn't the one the caller has (the server forgets a
  session's reader 10 minutes after the last look, and a restart makes a new one), and `key` is what tells a step seen already.
  It's the step's own: the session's file and the step's number in it (`<project>/<session>.jsonl:3`; a helper's file is named
  in full), `…:3:report` for the report of the `says` step 3, and `no-more` for the one `problem` after 20,000 steps, so the same
  from any reader of the same files, whatever order the files or the helpers' steps come in, and a report made by the server's closing of a
  turn has the key the one made from its end line has. No two steps of one run share one. The plain output has no key and is unchanged.
- **A one-time question nobody answers:** `watch` says the run is waiting on one (`it is waiting on a one-time question of Claude
  Code’s, not on a question of the task`) beside `it asks`, and either when the server will answer it and with which choice, or that
  it can't tell which choice keeps things as they are and won't answer. The server answers only when all of these hold, every second it
  looks: the run is one this command started; the menu isn't a permission ask, a form or its review (steps, a submit item, a second way to
  answer), a list that goes on, one with a way to type an answer (`Type something`, `Chat about this`) or a question the server knows is
  waiting on a person (an open ask of the session's); it isn't Claude Code's trust question in any of its forms (by its words); the session
  isn't `busy` (a turn at work); 2 to 6 choices; exactly one begins with `Keep`, `Not now`, `Skip`, `Dismiss`, `Maybe later`, `Remind me
  later`, `No thanks`, `Don't change` or `Leave`; and it has waited 2 minutes on the same menu (a new menu starts the count again),
  whoever follows it. Then it presses that choice as an app's answer would (`answerMenu`: the screen is read again, and nothing is pressed
  unless that very menu is still up), once; if the screen changed it presses nothing and tries again after 10 seconds. A choice that
  `watch` shows is the one a person's `tell <id> <number>` also answers, and they may answer before the 2 minutes are out. The apps' own isolated sessions are never answered for: a person is there.
- **The end of a turn** is read from the transcript: Claude Code's last line of a turn (`system`, `turn_duration`). Its Stop hook
  and its registry's `idle` come about 0.1 s before the turn's last words are in the file (measured on 2.1.348), the server
  copies the file each second, and a compaction in the middle of a turn looks at rest for up to a second: none of those alone
  makes `waiting` `message`. Without that line it's `message` after 5 seconds at rest with nothing new.
  Then comes one `report`: all of what the session itself said last in that turn, a `says` before. `lines` has it whole, each
  line cleaned and masked like any text, at most 20,000 characters in all, with `isCut: true` when it was longer; `content` is its
  start on one line, for a command that doesn't know `report`: it prints that line. An older server sends no `report`,
  and `watch` then shows the cut `says` only.
- **Telling:** `POST /api/isolated/runs/{chat}/tell {content}` types into its terminal and answers `{isQueued}`. It never
  resumes or forks: 409 `isolated_run_ended` once it ended, `isolated_run_starting` while it, or the server, starts
  (the command tries again for a minute). While a menu is up, `content` is the number of a choice: it's picked in the terminal
  and the answer is `{isQueued: false, isAnswer: true}`, only if that menu is the last one a `steps` or a refusal here gave
  and is still on the screen. Anything else is 409 `permit_open`, its sentence naming what is asked and the choices. A number
  after that menu went away is 409 `dialog_closed`, and nothing is typed.
- **Stopping:** `POST /api/isolated/runs/{chat}/stop` answers once the container is gone and the end check has run; its
  check's `cause` is `closed`. 500 `isolated_failed` when Docker can't be seen to have removed it. What its folder had is kept
  as at its time limit (below).
- **Nothing lost at the end:** when a run the command started ends, at its time limit, stopped, or for any other reason once its
  container ran, the server reads each writable folder (the copy) once the container is gone and the end check has run, and keeps
  what the folder has that its start didn't. The folder is only read: nothing in it is changed, committed or removed.
  - **The uncommitted work** as a patch, `<support>/iso/kept/<run>/uncommitted.patch` (0600, in a 0700 folder): the files git knows
    that changed or were removed since its last commit (staged or not), and the new ones that aren't ignored (`git diff` of the
    working tree against HEAD, and `git diff --no-index` for each new file), so `git apply` in a copy at its last commit makes that
    copy what the session had. Left out and named instead (`notInPatch`): a binary (with one in it `git apply` takes none of a
    patch), a new file over 1 MB, a folder that is a repository of its own, anything that isn't an ordinary file or a link, and
    what doesn't fit (a patch of over 20 MB, over 200 new files: `isCut`). Nothing is left out that git lists as ignored.
  - **Its commits** since its start: the list of `{id, subject}`, newest first, 100 at most (`moreCommits` counts the rest), from the
    commit its HEAD was at when it started (all of them when it had none), or null when the server has no record of the start (a run
    that began before a server that keeps them) or the history was rewritten.
  - **In the run's own record** (`<support>/iso/command.json`, `ended.kept`): per folder `{location, cannot?, commits, moreCommits,
    uncommitted, patch, notInPatch, isCut?}`. `uncommitted` counts the files changed, removed or new; `patch` is the path or null
    (nothing to put in it). A folder that isn't a repository of its own (a plain folder, or one inside another repository), or that
    git couldn't be run on, has `cannot` with the words, `commits` null and nothing else. The patch goes with the record when the
    book drops it (50 runs are kept).
  - **Said** at the end of `why`: `stopped at its time limit; 3 files uncommitted, kept as <path>; 2 commits since its start`, or `nothing
    uncommitted`, `no commits since its start`, `can’t tell what it left uncommitted: it isn’t a git repository of its own`. `watch`
    then prints, after `checks`, a `kept` line per commit (`<7 letters of its id> <subject>`, 10 at most) and one naming what the patch
    lacks; `watch --json` has `kept` (each folder, with the same lines as `details`) in its `ended` line.
  - **Git is run as "What changed" runs it for any folder:** no hook, no external diff, no filter, diff or merge driver the folder's
    configuration names, no signature check, no optional lock; and nothing but an ordinary file or a link is handed to it, so a fifo
    can't be waited on.
- **Only its own:** every other session, and an id that's none, is the same 404 `isolated_run_unknown`. The book of the
  ones it started is `<support>/iso/command.json`. Once its container ended, a session can't be told or stopped here,
  and what a person adds by going on with it in an app is never shown: it's an isolated session of theirs then, with
  no time limit.
- **Status:** `GET /api/isolated` adds `isCommandOn`, `commandLimit` (1, 3, 5, 10 or `"unlimited"`; absent from an older server,
  which allows one), `running` (each one started here while it runs, oldest first, as many as the limit lets run) and `obstacles` to `isOn`,
  `hasImage`, `hasToken` and `runCount`, which counts the apps' too. `kept`, only when there is something to say, lists the latest five
  runs that ended with work uncommitted in their folder, newest first: `{ref, endedTime, why}`, `why` as `watch` says it. `obstacles` is everything that keeps a start from going
  now, a sentence each with what the owner turns on and where; empty when nothing does. `nebrio isolated guide` prints it above
  its instructions. `noteMode` (`"off"`, `"tell"` or `"always"`; absent from an older server) is what new sessions are told,
  which `status` says on its own line. While it's `always` and `isCommandOn`, the guide says the owner has already said yes,
  where it otherwise says to start one only when the owner asked or agreed; pushing and opening a pull request are still asked.

#### The note at a session's start

While `isolatedNote` is on, the server answers Claude Code's `SessionStart` hook with a few words for the session's context
(`hookSpecificOutput.additionalContext`; `NOTE` in `daemon/src/iso/note.ts`, at most 110 words): that a separate Claude Code agent can
run in a container here, what for, that it's started only when the owner asks for it or agrees to it in that conversation,
that it gets a copy of the project, that whoever starts it watches and stops it, and that `nebrio isolated guide` says how.
No file of the owner's has it.

While the choice is `always` ("Always use isolated agents"), the words are `ALWAYS_NOTE` instead, at most 110 too: the owner has
already said yes, so for work it would hand to a sub-agent, or that can run by itself, it starts an isolated session without
asking; it reads the guide first, gives it a copy, watches it, brings back and checks the work and stops it; it keeps to the
limit (`--queue`); it does itself small things and what needs the real folder, a sign-in or the house's own network; and if a
start is refused it says why and goes on without.

- **Given** at `source` `startup`, `clear` and `compact`, when the context is empty of it. Not at `resume`, whose context still has it
  (measured on 2.1.348), nor at a source the server doesn't know.
- **Only while it can be used:** `isolated` and `isolatedCommand` are on too, and a start is ready to go (`isReady`). Else the answer is `{}`.
- **Never** to an isolated session (its hooks come over its container's own socket, which gives none; the installed hook isn't among
  its settings; and its id is refused here as well), a subagent (`agent_id`), the server's own look-ups (they run with
  hooks off), or a `claude -p` or Agent SDK run the server didn't start: nobody is there to agree. A session the server
  runs through the Agent SDK for a person gets it.
- **Nothing else comes of it:** a `SessionStart` on the server's hook route makes no session and changes none.
- **A server that's stopped, hangs or answers wrong** costs the start of a session at most a second, and shows nothing (Hooks, below).

#### Sub-agents sent to isolated sessions

While the choice is `always`, the server answers the `PreToolUse` hook of Claude Code's own sub-agent tool (`Agent`, or `Task`
on older versions) with `permissionDecision: "deny"` and a reason that says to start an isolated session instead and where the
guide is (`daemon/src/iso/instead.ts`). The call is recorded as any other first. This is in running sessions too, from the
moment it's chosen. In the other two choices the server does nothing here.

It only ever denies, and only that tool. The call goes on as if there were no such thing:

- for a sub-agent type that only reads: `Explore`, `Plan`, `claude-code-guide`;
- in a session that is or was isolated (its hooks come over its container's socket anyway), a Codex session, the server's own
  look-ups, and a `claude -p` or Agent SDK run the server didn't start;
- while a start would be refused now: isolated sessions or starting from the server off, no Claude Code, image or token, the
  limit reached, or starts waiting in the queue;
- when the same request (the same `subagent_type` and `prompt`) comes again in a session after it was sent back once. The server
  remembers the last 500 and forgets them at a restart;
- when the check fails or takes over half a second. A server that's stopped or hangs is as for every `PreToolUse` (Hooks, below).

What else a start can be refused for (the folder, a full disk) isn't foreseen: the reason says to ask for the same sub-agent
again, which goes through.

### Held prompts

A prompt sent while Claude waits on the owner is held on the daemon and typed in once Claude Code's
input box is back, so a client's message box can always send (`daemon/src/held.ts`).

- **Asked for:** `POST /api/chats/{chat}/say` with `park: true` (not with `overwrite`). Where it
  would be 409 `permit_open` (an approval, a question or a plan is open for the session) or
  `dialog_open` (a dialog or menu in the terminal instead of the input box), it's held:
  `200 {chat, addedToUpcoming: true, wasParked: true, parkedRef}`.
- **Commands while Claude works:** a command Claude Code would queue (`waitsInQueue`: anything
  starting "/name", a skill too, but not the ones below or `/model`, `/effort`, `/cost`, `/config`,
  `/help`, `/fast`, which run at once: measured on 2.1.318) is held while Claude works or anything waits in
  its queue, and goes once the session is idle. So is a message while a command waits in that queue, one
  typed in the terminal say. Claude Code hands messages over when a step ends and leaves commands for the
  turn's end, so in its queue "/clear" then a message runs the message first and then wipes it (measured
  on 2.1.316 and 2.1.318). `/clear` while Claude works doesn't stop the turn: it runs when the turn ends.
- **Order:** a prompt sent while others are held for an open session is held behind them, so they go
  in order.
- **Never held:** one of Claude Code's own commands it runs at once, while Claude works (`/btw`,
  `/status`, `/stop`… `commands/words.ts`, `isImmediateCommand`, from 2.1.314's command table): typed now,
  or the route's own 409.
- **Being edited** (`openForChange`): `PUT …/parked/{parked}` with `{openForChange: true}`, or a prompt taken out of the
  queue. It isn't sent, nor anything behind it, however ready the session is, until `{content}` or
  `{openForChange: false}`, or the session ends and its grace runs out (Dropped, below). Nothing times it out: a
  client that vanished leaves it open, shown as being edited, for any client to finish. It's kept across
  daemon restarts.
- **Without `park`** nothing changes. `sendRef` works as for any send: a repeat gets the first
  answer, and the `user` event or queue entry it becomes carries it.
- **Shown:** `chat.parked` (absent when none), and a `chat.changed` message whenever it changes.
- **Sent** oldest first, one at a time, as soon as the session is ready: no approval open for it, no
  `dialog`, not `your_turn` or `launching`, and a shared terminal Nebrio holds (or a `claude agents`
  job, through `claude attach`). How the ask was answered doesn't matter (a client, a notification,
  the terminal, a Codex auto-deny). The daemon looks when an approval is resolved or the session
  changes, and every 3 s. It's typed the way a prompt is (Shared terminals, "Typing a prompt"):
  while Claude works, Claude Code queues it (`chat.upcoming`). Never a fork or a resume.
- **Not taken** (Claude asks again, unsent text in the box, the terminal busy or starting): it stays
  first in line and is tried again 1.5 s later at the soonest.
- **In the box but not sent** (`unnoticed`, `undelivered`): it leaves the line with a notice,
  `notDelivered.cause: "handed_back"`.
- **Dropped:** when the conversation went on in another session, or the session has been `over` for
  30 s (it may be resumed at once), every held prompt goes, with a notice,
  `notDelivered.cause: "discarded"`, naming them so a client takes their text back. A session that no
  longer exists drops them silently.
- **Kept** in `<support>/held.json` (0600) across daemon restarts:
  `{sessionId: [{id, prompt, at, clientId, editing?, rename?}]}`, `prompt` as Claude Code gets it (attachments as
  @-mentions first). `rename`: a waiting rename (see Session menu), its `prompt` the `/rename`; never in `parked`.
- **Moved:** after `/clear` the line goes on under the next session, ahead of anything held there (After
  /clear). The held routes still answer under the old session's id.

#### A command and the words after it

A message after a command never becomes that command's arguments, and is never lost. Each runs as its
own turn, in order.

- **One send holding both:** `content` starting with a command that has no use for words, then words on
  the same line or the next (`splitCommand`: `/clear`, `/reset`, `/new`, `/context`, `/usage`, `/cost`,
  `/stats`, `/reload-skills`). It's the command, then the words as a message with the send's `sendRef`, held
  or typed by the rules above. Claude Code itself would record the words in `<command-args>` and drop them:
  no turn, and the session's title the two together (measured on 2.1.318). A send with files isn't one, as
  its @-mentions come first.
- **What makes one:** the "/" list in a client's box puts `/clear ` there without sending it, and a
  send that comes back goes in the box ahead of what's typed. A client now puts words already typed
  first when what comes back starts with a command (`EncloseDrafts.joined`).
- **`/clear`'s `[name]`:** Claude Code's list offers `/clear [name]`, a title for the next session. It can't
  be told from a message here, and a lost message costs more than a title: `/rename` is there for that.
- **Other commands' words are theirs:** `/compact keep the file names`, a skill's task. Typed on the same
  line, words are arguments.

#### After /clear

`/clear` goes on in the same process and terminal under a new session id (the holder's registry entry, or a
job's). The daemon knows it by the SessionEnd hook's `reason: "clear"` and the holder or job then running
another session (`cleared.ts`).

- For 10 minutes, a prompt to the old session, now ended, goes to the new one, and the answer's `chat`
  is that one, so a client that follows its answer moves there. Without this it resumed the old
  conversation in a new terminal. The window isn't kept across a daemon restart.
- After that, writing to the old session resumes it from History, as writing to any ended session does.
- The held line moves with it. A client's screen stays on the old session until something it sends is
  answered with the new one.
- **`/clear` sent alone** (`park: true`, as a client's box and the session pop-up's Clear send it) is noted
  before it's typed, so the move is taken for /clear's even when the terminal is on the next session before
  the typing returns and no SessionEnd hook says so (hooks off). The answer's `chat` is the one the
  terminal or job went on in, once it has moved (up to 8 s); held behind a turn, it's the old one.
- **What the emptied session shows** (measured on Claude Code 2.1.322, a shared terminal and a `claude agents`
  job, `clear-e2e.test.ts`): Claude Code logs `/clear` as its first line, so its chat is that one command and
  nothing of the old conversation; the old session is `over`, in History, with its title and conversation
  whole. The new card keeps the old one's title until its first message names it: a title read only from
  `/clear`, `/reset` or `/new` names nothing (`namingTitle`), and Claude Code's own name for an empty session
  (the folder and two letters, `proj-a0`, from its registry) doesn't replace it.
- **The session pop-up's Clear** is this route
  with `/clear`, offered only for a Claude Code session with a terminal Nebrio holds or a `claude agents`
  job. A session the server runs through the SDK, one with no terminal open, and one in a terminal Nebrio
  doesn't hold say why instead; what `/clear` does through the SDK wasn't measured.

#### Taking a prompt out of the queue

One entry of `chat.upcoming`, removed or opened to edit, when `upcomingEdit` says it can be.

- **A session the daemon runs, or Codex:** its line is the daemon's own, so the entry just leaves it.
- **Claude Code's queue has no way to reach one entry.** Up in an empty box gives back all of it, one
  line each, and logs `popAll` per entry (measured on 2.1.316 and 2.1.318). So under the holder's own
  typing lock (`{t:"unqueue"}`): Up, then Ctrl+U until the box is empty (Ctrl+C would stop Claude). What came
  out is read from the transcript, with no notice to anyone (`popCatch`), and what stays is typed back in, in
  order, under the same `sendRef`s. New queue ids, the same text.
- **Remove:** all but that entry goes back.
- **Edit:** what was ahead of it goes back. It and what was behind it go to the front of the held line,
  it with `openForChange`, and what's behind waits behind it, so nothing overtakes it.
- **Meanwhile:** a prompt sent while the queue is out is held behind it, and the held line waits.
- **A step ended first:** an entry Claude took isn't given back. If it's the one asked for, the answer is
  404 `no_queued` and the chat says "That message had already gone to Claude, so it wasn’t changed."
- **Back in the box refused** (a dialog came up, say): what's left goes to the front of the held line.
  Nothing is lost.
- **Won't start:** unsent words in the box (Up would move the cursor, not fetch the queue), a dialog, or an
  entry whose text wasn't logged (`upcoming_unreadable`: it couldn't be typed back). Nothing moves.
- **Not covered:** pictures pasted in the terminal into a queued prompt aren't logged, so they don't come
  back with it. A client's own attachments do, as their @-mentions are text.
- **Order at the turn's end:** two messages queued together reach Claude in one request, as two user
  messages (measured on 2.1.318). That's Claude Code's and is left alone.

### Approvals

One pending approval per tool call. A client sees it as `{topic:"permit.opened"}` and in
`Snapshot.permits`. An ask in a terminal session is also on the terminal, and the first answer
wins: when the terminal answers, the daemon sees its dialog close (or, where it can't see the
terminal, the tool finish) and sends `permit.settled` with `actor: "tty"` (see "Settled
elsewhere").

Answers (`ApprovalAnswer.verdict`, `POST /api/permits/{permit}`):

- `allow`, `refuse`: this call only.
- `remember`: allows and adds a permission rule (see "What Always covers"). A client asks first: the
  Android app's Always sheet, or a confirm with the whole command where there's no rule to show; the
  desktop's confirm, with the rule and where it goes. Notifications and the widget offer Allow and Deny only
  for a tool. A notification also answers a plan (`allow`, or `refuse` with the card's message), a
  question of one pick (`responses` with that one label), and a terminal's menu (`POST
  /api/chats/{chat}/dialog` with `shownAt`), each naming what it answers, so one that moved on is refused.
- `chat` (only where `canForChat`): allows that tool for the rest of the session. This covers
  this approval, other approvals for the same tool already waiting in that session (they resolve
  as allowed), and future ones, which the daemon answers itself without asking, subagents'
  included. Claude Code is given a session-only rule,
  `{type: "addRules", rules: [{toolName}], behavior: "allow", destination: "session"}`, so it
  stops asking too. Nothing is written to settings.

#### Nobody answers for 10 minutes

The daemon never says no for Claude Code. What happens
depends on who runs the session:

- **Claude Code in a terminal:** the hook answers with no decision, so Claude Code asks in its own
  dialog in the session's terminal. The approval's event gets `settledAs: "tty"`, and
  `permit.settled` goes out with `actor: "timed_out"`, `verdict: "unclear"`. An `plain` notice says
  so: one per session however many asks go back, its agents' included, updated in place. It reads
  "Still waiting for your answer below." once a client has the dialog as a card, else "Still waiting
  for your answer: the question is now in the session's terminal. Open the terminal to answer it."
  It goes, with `post.gone`, once they are answered: their tools finish, the turn or the asking
  agent moves on, the session ends, or the dialog the daemon watched closed (gone for two looks in a
  row).
- **A `claude agents` job** with no shared terminal on it, or one that drifted, gets `claude attach`
  at the first ask handed back (one holder for all of them), so its dialog comes as a card.
- **Codex** has no dialog to fall back to: its ask is cancelled with a no (`autoDeny: true`), the
  session gets `pausedAway: true` and an `owner_gone` blocked call, and a client shows **Carry on**
  (`POST /api/chats/{chat}/proceed`). The notice reads "Paused: nobody answered for 10 minutes, so
  Nebrio said no and stopped Codex until you're back."
- **A session the daemon runs through the SDK** (`runner.ts`) has no dialog either: the ask stays
  pending (`lapseTime: null`) and the session stays `your_turn`, with its card, for as long as it
  takes. There is no notice.

A client counts down ("9m until auto-deny") only where `autoDeny` is true.

#### In the terminal

Claude Code's own permission dialog, after the 10 minutes or brought up with no hook asking (an ask
rule over auto mode: "Ask rule Bash(python:*) overrides auto mode for this command"), is the
session's `dialog` with `permission`, wherever its terminal is shared: a holder, or a `claude agents`
job's `claude attach`. Never one that drifted to another job or the agent list.

- While it shows, the session is `your_turn`, whatever Claude Code's registry says, and held prompts
  wait.
- A permission dialog's menu id names its command, so two dialogs are two menus.
- A subagent's ask shows in its session's terminal as the same dialog, its title saying whose ("Bash
  command · from the Explore agent", kept in `permission.function`). The "1 of 3" Claude Code puts at
  the title's right while several asks are open is left out.
- A client draws it as an approval card where the asks go (the command, Deny and Allow, the dialog's
  other options as it words them) and as Deny and Allow on the Home card. A tap answers it through
  `POST /api/chats/{chat}/dialog`: Allow is its first option (Yes), Deny its last No. In auto mode without its safety
  check (below) Claude Code lists No first: Allow is then only a plain "Yes".
- **Auto mode's page** (daemon `term/auto-check.ts`): "Auto mode can't check actions in this session", which Claude
  Code 2.1.346 can open in a session in auto mode whose provider or gateway doesn't run the safety check. The turn
  waits on it, it has keys and no list, and no hook fires. It's the session's `dialog` with no `permission`: its own
  words on what is wrong, and two `alternatives`, "Stay, ask me each time" (Enter) and "Stop this turn" (Esc), with
  `backOut` false since the second is that. The third key, Shift+Tab, isn't offered: it leaves for accept edits
  mode, which runs commands such as `rm` in the session's folders without asking. After staying, the call comes as Claude
  Code's own permission dialog, also with no hook.

#### Settled elsewhere

An ask leaves `Snapshot.permits` and the session's `openPermitRefs`, with `permit.settled`
(`actor: "tty"`, `verdict: "unclear"`), as soon as Claude Code shows it was decided without the
phone, and the session stops being `your_turn` for it. Measured on Claude Code 2.1.322 in auto mode, a
`claude agents` job and a shared terminal (`daemon/test/stale-ask-e2e.test.ts`):

| What happened | The hooks Claude Code fired | What closes the ask |
|---|---|---|
| Yes in Claude Code's own dialog | PreToolUse, PermissionRequest, then PostToolUse only once the command has finished | the dialog gone from the session's shared terminal for two looks in a row (`watchMenus`, every 800 ms), while the command still runs; else the PostToolUse for that call (paired with the ask by its PreToolUse) |
| No in the dialog, or Esc | PreToolUse, PermissionRequest; no PostToolUse, no Stop | Claude Code closing the PermissionRequest hook's connection |
| Auto mode's check lets the call run, or refuses it | PreToolUse, then PostToolUse or PermissionDenied; no PermissionRequest | nothing to close: no ask opened |
| A prompt (not one queued while a tool runs), the main agent's Stop, the session ending | UserPromptSubmit, Stop or StopFailure, SessionEnd | the main agent's asks (SessionEnd: all of them) |

- **The hook isn't cancelled when the dialog is answered.** Claude Code runs PermissionRequest hooks
  beside its own dialog and keeps the hook's request open after Yes ("running PermissionRequest
  hooks… 1/2" under the running command) until the tool has finished; No, Esc and a stopped turn close
  the request. So where the daemon can't see the dialog, a Yes there leaves the approval open for the
  whole command.
- **Where the dialog can be seen:** a shared terminal Nebrio holds, or a `claude agents` job's
  `claude attach` holder. A job with no holder (nothing attached it) shows its dialog only to a
  terminal the daemon doesn't hold, so there the PostToolUse closes it. A dialog matches its approval
  by the command (whitespace aside; a block cut with "…" by its start), or, for a tool with no command,
  a dialog with none.
- **An unnamed job's `claude attach` titled itself "Claude Code"**, not the job's name (its first
  prompt), in Claude Code 2.1.322, which the daemon reads as a holder that drifted to another job: it
  reads no dialog there, for the approvals or the dialog's own card. A job with a name (`--name`, or
  /rename) titles itself with it.
- **A background agent's ask has no dialog anywhere** (seen in a job in the default mode: the agent's
  own view says "Running 1 shell command"): only the hook answers it, so it waits for the phone, or its
  10 minutes.
- **A job that ended its turn with a question in words** is `your_turn` with `inquiry` and no
  approval: `claude agents` lists it blocked. Its `inquiryWords` is Claude's question: the Android app
  and the desktop client's working panel say "Waiting for your reply" with it (two lines folded, whole
  opened; TalkBack "Waiting for your reply: …"), and Home's card shows it on its activity line under
  its ASK tag. An approval, a question card or Claude Code's own dialog keep "Waiting for you"; an
  older daemon sends no `inquiryWords`, and the client says what it said before.

#### In the log

`daemon.log` has a line when an approval opens and when it closes, by code only (never its command, input
or summary):

```
approval opened 900efa9d in 52f4d31d: tool Bash, main agent, call paired
approval closed 900efa9d in 52f4d31d: tool_ran, unknown, after 3s
approval not asked in 52f4d31d: Bash allowed for the session
```

Opened: its kind, the tool for a tool's ask, `main agent` or `an agent`, and `call paired` (its PreToolUse
named the call) or `call not paired`. Closed: how, the decision (`unknown` when settled elsewhere), and
how long it waited. How it closed: `phone`, `mac` (answered from a client), `dialog_closed` (its dialog
went from the shared terminal: answered there), `tool_ran` (its PostToolUse, or the transcript's result for
the call), `hung_up` (Claude Code closed the hook: No or Esc in its dialog, a
stopped turn, the hook giving up), `turn_moved_on` (a prompt, the main agent's Stop or StopFailure),
`session_ended`, `removed` (Remove from list), `moved_on` (anything else that ends a session's asks: a
restart, a rewind, Codex), `timeout_handed_back` (Claude Code's, after 10 minutes), `timeout_denied`
(Codex's). "Not asked" is an ask the daemon answered at once: `allowed for the session` or `allowed by
Allow & retry`.

#### What Always covers

`remember` allows and adds a rule, as Claude Code's own "Yes, and don't ask again" does: the hook's
allow (or the SDK's answer) carries it in `updatedPermissions`, and Claude Code adds it to the
session and saves it in the settings file its destination names. The daemon never writes a settings
file.

The approval carries Claude Code's suggested allow rules (`alwaysRules`) and where it would put them
(`alwaysScope`); for a command that is the project's local file. Where there are rules, a client
offers them editable, with quick widenings, and where they go. A command's prefix is written as
Claude Code 2.1.314's own suggestions write one, `Bash(npm test *)`: a space, then `*`. The older
`Bash(npm test:*)` in a file still reads as a prefix.

The answer then says `reach` and `policies` (`daemon/src/always.ts`), and Claude Code gets one
`addRules` with them:

| `reach` | `destination` | The file Claude Code writes |
|---|---|---|
| `session` | `session` | none: until the session ends |
| `project` | `localSettings` | `<cwd>/.claude/settings.local.json`, which Claude Code keeps out of git |
| `everywhere` | `userSettings` | `settings.json` in the Claude folder (`~/.claude`) |

```json
{"hookSpecificOutput": {"hookEventName": "PermissionRequest", "decision": {"behavior": "allow",
  "updatedPermissions": [{"type": "addRules", "rules": [{"toolName": "Bash", "ruleContent": "npm test *"}],
    "behavior": "allow", "destination": "localSettings"}]}}}
```

- `policies`: 1 to 20, at most 2,000 characters each, and they need a `reach` (400 `bad_scope` for
  `policies` without one or a scope that isn't above; 400 `rule_unreadable` for none, too many, or one that
  isn't a rule). A `reach` with no `policies` (or null) takes Claude Code's suggested ones to that
  scope.
- A rule is `Tool` or `Tool(pattern)`, read as Claude Code reads one: the tool a name (`Bash`,
  `mcp__github__create_issue`), the pattern closing the rule, its `(`, `)` and `\` escaped with a
  backslash. `Tool()` and `Tool(*)` are the whole tool. No control characters.
- The rest of Claude Code's suggestion (a folder to add, a mode) goes with it unchanged, but to the
  session for `session`, so "this session" saves nothing. A mode other than `plan`, `default`,
  `manual`, `dontAsk`, `acceptEdits` or `auto` is taken out of any allow the hook gives, so an Always
  can't set Bypass anywhere.
- Without `reach` (an older client, or a suggestion with no rule to show), Claude Code's suggestion
  goes as it came.
- Rules an Always added for the session show in the rules in effect as the session's own.
- Claude Code may still drop a rule it doesn't let a hook add (its own checks: a skill that asks
  each time, a hosted session's web tools), and a managed policy with
  `allowManagedPermissionRulesOnly` sets them all aside.

#### Allow these N

`POST /api/chats/{chat}/grant-all {refs}`: when a session has two or more tool asks waiting (parallel
agents), a client lists each command and allows them with one confirmation. Each is answered as its
own Allow, and no rule is added. A question or a plan needs its own answer, and a deny is always one
at a time, on its card. An id no longer waiting comes back in `vanished`.

#### Why it asked

`Approval.because` and `dialog.permission.because` are a `Why` (`daemon/src/why.ts`). The kinds:

| `category` | When |
|---|---|
| `ask_rule` | an ask rule matches |
| `trigger_script` | a hook asked for confirmation |
| `outside_folder` | the call reaches a path outside the project's folders |
| `safety` | one of Claude Code's own checks |
| `classifier` | auto mode's classifier |
| `level_rule` | plan mode |
| `no_rule` | no allow rule matches (every part of a command needs one) |
| `misc` | anything else |

What Claude Code says comes first, then the daemon's reading:

1. **Claude Code's dialog** prints the reason over its question (Claude Code 2.1.316): "Ask rule X
   overrides auto mode for this command." (an ask rule in auto mode, not the managed policy's),
   "Permission rule X requires confirmation for this command.", "Hook X requires confirmation for
   this command…", "Path is outside allowed working directories" or "…, which is outside the allowed
   working directories", a safety check's own words. The daemon reads the lines under the command.
   `comesFrom: "claude"`.
2. **The SDK** (a session the daemon runs) hands canUseTool `matchedAskRule`, `decisionReasonType`
   (`rule`, `hook`, `workingDir`, `safetyCheck`, `classifier`, `mode`, …), `decisionReason` and
   `blockedPath`. `comesFrom: "claude"`.
3. **The PermissionRequest hook carries no reason** (2.1.316: the common fields, `tool_name`,
   `tool_input`, `permission_suggestions`, an MCP tool's `mcp_server`). Its suggestion to add a
   folder (`addDirectories`) is offered only for a call outside the project's folders:
   `outside_folder`, `comesFrom: "claude"`.
4. **Otherwise the daemon's reading** of the rules in effect for the session's folder (the same
   sources as Rules in effect, `managedOnly` honoured, the session's own included; read fresh per
   ask, never sent), `comesFrom: "this_app"`, in this order: the first ask rule that matches
   (`ask_rule`, with where it's written); a file tool's path outside the folder and its
   `additionalDirectories` (`outside_folder`); an allow rule that matches anyway (`safety`: one of
   Claude Code's own checks, most likely); plan mode (`level_rule`); auto or bypass mode with no ask rule
   (`misc`); else `no_rule`. For a terminal dialog only a Bash one, once per dialog.

Matching is simplified:

- A command's parts split on `&&`, `||`, `;`, `|` and new lines. Leading `VAR=value` words are
  skipped. A program run by its path is also read by its name (`.venv/bin/python` is `python`).
- `prefix:*`, `*` wildcards. A path rule as a glob: `//` absolute, `~/` home, else the session's
  folder.
- Edit rules cover Write, MultiEdit and NotebookEdit; Read rules cover Glob and Grep.
  `WebFetch(domain:…)`. `mcp__server`.
- A deny rule isn't looked for: one that matched would have refused the call.
- Only a rule string leaves the daemon, never a settings file's other keys.

The Android app shows it on the Always sheet and in the session sheet's Permissions tab, never on
the chat's approval card (its `cause` is unchanged) nor on Home.

### Blocked calls

A session's calls refused without the owner (the Android app's session sheet). Routes:
`GET /api/chats/{chat}/stopped-calls`, `POST …/stopped-calls/{call}/again`, `DELETE …/stopped-calls/{call}`. Type:
`BlockedCall`.

- `auto_mode`: Claude Code's auto mode classifier refused it (its PermissionDenied hook, see Hooks,
  or the tool result "Permission for this action was denied by the Claude Code auto mode classifier.
  Reason: …" in the transcript, which stays the fallback; one row for both).
- `owner_gone`: nobody answered a Codex approval for 10 minutes (see Approvals; Claude Code's goes back to
  its terminal instead).
- Don't ask mode, deny rules and the owner's own no aren't listed (a retry can't get past them).
- The same call refused again is one row, the newest refusal's. A call that runs later leaves the
  list by itself. Refusals more than a day old read from a transcript aren't listed. 20 per session
  at most.
- `Session.blockedCalls` counts them, and a `chat.changed` message goes out when it changes.
- **Allow & retry:** the owner's approval is typed into the session the prompt route's way, never a
  fork, naming the call whole, so auto mode's classifier takes it as his consent: "I approve this
  call that auto mode blocked. Run it again now, exactly as it was:" (an `owner_gone` one: "I'm back, and
  I approve the call you were waiting on. …"), then `<tool>: <target>`. If Claude Code asks about
  the same call within 10 minutes, the daemon answers yes once without asking.
- Retry and Dismiss keep the call's tool_use ids in `<support>/blocked-settled.json`, so reading the
  transcript again (after a restart) doesn't bring it back.

### Rules in effect

Claude Code's permission rules for a session, read-only (`permission-rules.ts`; the Android app's
session sheet, Permissions tab): why a call asked or didn't. Route:
`GET /api/chats/{chat}/rules-in-force`. Type: `RuleFile`.

`settingFiles`, highest precedence first, as Claude Code 2.1.314 reads them (its own code):

1. **`org_policy`**: the managed policy, `managed-settings.json` in `/etc/claude-code` (Linux) or
   `/Library/Application Support/ClaudeCode` (macOS), then each `*.json` in `managed-settings.d/`
   beside it, A to Z, not dotfiles (20 at most). Left out when there's no such file. Server-managed
   settings, MDM and the Windows policy key aren't files the daemon reads.
2. **`chat`**: rules Nebrio gave the session itself, no file (`settingsAt: null`): the tools allowed
   "for this session" from a client and the rules an Always
   added for this session only (see Approvals, "What Always covers"). Left out when none.
3. **`local`**: `<cwd>/.claude/settings.local.json`.
4. **`project`**: `<cwd>/.claude/settings.json`.
5. **`user`**: `settings.json` in the Claude folder (`CLAUDE_CONFIG_DIR`, else `~/.claude`).

The last three are always listed. `<cwd>` is the session's own folder, as the daemon has it.

- `managedOnly`: a managed file says `allowManagedPermissionRulesOnly: true` (at its top or under
  `permissions`; which one Claude Code reads wasn't confirmed), so only the managed rules apply.
- Deny rules win over ask, ask over allow, wherever each is written.
- **Nothing else of a settings file leaves the daemon**: not the file, not `env`, `apiKeyHelper`,
  hooks, MCP servers or any other key, and not a parse error's words (Node's quote the text).
- A file is opened without blocking and checked to be a regular file on the open file itself.

### Working words

Claude Code's spinner says a word of its own for each turn ("✻ Pondering… (5s · ↓ 1.5k tokens)"), from its own
list or the owner's `spinnerVerbs`. `Session.verb` carries it, so the clients say it where they said "Thinking"
(`spinner-words.ts`, `spinner-link.ts`).

- **Read off the screen.** Every screen the menu watcher reads (`watchMenus`, every 800 ms) of a session that's
  `busy` gives its word: the line just above the input box that starts with one of the spinner's six glyphs
  (`·`, `✢`, `*`, `✶`, `✻`, `✽`), a space, the word, `…`, then nothing or ` (` and the hook, time and tokens.
  Measured on 2.1.326 and 2.1.327 in a throwaway home (`test/fixtures/spinner-screens/verb-*.txt`): one word for the
  whole turn, through tool calls, a new one each turn; the owner's words are drawn as written ("Odd's verb 9…").
  A tool row ("  Running 1 shell command…", "● …") is never read as one. Only the word leaves the screen: never the
  time, the tokens, the hook's name or anything else. A `claude attach` terminal that shows another job is skipped.
- **The fallback, for a session with nothing to read** (an SDK run at once; any other after 3 s without a readable
  spinner): one word picked for the turn, the same all turn (a hash of the session and its turn's start), from:
  - **the learned words**: words seen on this server's spinners that look like Claude Code's own (one word, a capital
    first, then letters, hyphens or apostrophes, 3 to 32 characters), each once, at most 200, the oldest dropped first,
    in `<support>/spinner-words.json` (`{"words": [...]}`). A word that is one of the owner's `spinnerVerbs`, or seen
    while they `replace`, isn't learned. No list of Claude Code's own is shipped;
  - **the owner's `spinnerVerbs`**, from the user's `settings.json` in the Claude folder, then the session folder's
    `.claude/settings.json` and `.claude/settings.local.json`, merged as Claude Code 2.1.327 does (measured): the
    mode of the highest file that has one, and every file's words together. `replace`: their words alone; `append`:
    the learned words and theirs. A file whose `spinnerVerbs` Claude Code would refuse (no `mode`, an empty list,
    another key: 2.1.327 then skips the whole file) gives nothing.
  With neither, there's no word, and clients say "Thinking" as before.
- **Its pace:** it changes only when the screen's word does, or at a new turn. The record drops it when the turn ends,
  in the same message. Codex sessions never get one (its own terminal says "Working").
- **Nothing else of a settings file is read out**: each is parsed in memory, `spinnerVerbs` is kept and the rest
  dropped; nothing is logged, not even a parse error. The managed policy and `--settings` aren't read for this.

### Side questions

Claude Code's `/btw <question>` ("Ask a quick side question without interrupting the main
conversation"). Routes: `POST` and `GET /api/chats/{chat}/aside`. Type: `Aside`.

- Claude Code runs it at once, beside a turn that's running, and draws the answer in a panel in
  place of the input box. It keeps the answer in memory only, so it never reaches the transcript.
- The daemon (`aside.ts`) types it, reads the answer off the terminal's screen as it reads menus,
  and keeps the last one per session (in memory: a restart forgets it). Once it has the answer it
  closes the panel with Space, never Esc: with the panel already gone, Esc would stop Claude's turn.
  So the box is back for the next prompt.
- The Android app asks from the session sheet's Commands tab and from the session's prompt box:
  "/btw <question>" typed there goes through this route, not the prompt route (the composer's text,
  never held). The chat shows its "/btw …" line where it falls in time, from the app's memory (the
  transcript never has it), and the answer in a card over the box until it's swiped away; the
  Commands tab still shows the last one.

The panel as the daemon expects it (read from Claude Code 2.1.314's code, seen live in a
`claude attach` holder 84 columns wide, `test/fixtures/btw-screens`):

- The earlier questions (`/btw …`, without their answers, five at most, under `(+N earlier /btw)`
  when there are more), the question two columns in, then the answer four in (`Answering…` with a
  spinner, or `retrying in Ns`, until it's there; wrapped a few columns short of the screen's edge),
  then a footer of hints
  (`↑/↓ to browse · c to copy · f to fork · x to clear history · Esc to close ·`), which offers
  `c to copy` once there is an answer.
- On a narrow terminal the footer wraps ("Esc to" / "close ·") and the status line's right side ("←
  4 agents") shares its rows: the daemon reads the footer's rows as one, without what sits far to
  their right.
- Seen live: `claude attach` draws the panel itself, and the answer isn't in the transcript.
- Measured on 2.1.322 and 2.1.323 alike (`btw-e2e.test.ts`, the fake provider): one question with no
  earlier ones has the footer `↑/↓ to scroll · c to copy · f to fork · Esc to close`, with `· ← for
  agents` after it in a `claude attach` holder; Space closes the panel; the request /btw sends is the
  session's own (model, effort, tools). In a job, the registry says `waiting` while the panel shows.
  A job with no name of its own (its name is its first prompt) has its `claude attach` titled
  "Claude Code" once the panel opens, which the daemon takes for another job's view (`attachDrifted`),
  so its answer comes back `unseen`; a named job's is read.
- **Never left open**: while
  reading, a panel out of sight for 3 s gets the terminal drawn for its own size (a `claude attach` another client
  drew last can't show it); every way out puts it away with Space while it shows and checks it went. A question that
  finds no input box draws the terminal for its own size, then: a panel that's done (left by an older server or typed
  elsewhere) is put away and the question typed, its answer taken when it was this session's own unread one; a panel
  still answering is refused as `dialog_open` naming its question; a menu as `dialog_open` naming its question and choices.
- Measured on 2.1.326 (`term-sync-e2e.test.ts`): Space closes the panel; a panel asked while another
  `claude attach` client draws the job is unreadable in Nebrio's holder until it's drawn for its own size.
- Not confirmed: that the panel replaces the input box rather than sitting over it (the daemon takes
  the box's going as "sent"); and that a terminal Claude Code thinks isn't in
  front doesn't hold the panel back (Claude Code then asks unwatched and reopens the panel later,
  which the daemon waits for).

### Agents and workflows

Two kinds of work can be launched by a session's main agent: agents, through the Agent tool and
nearly always in the background, and workflows made of agents, through the Workflow tool, where a
script runs agents in phases. The daemon keeps track of them in `daemon/src/agents.ts`, and its
board is in `daemon/src/agents/board/`. In clients, each one appears beneath the call that
launched it.

#### Where they are

From Claude Code 2.1.29x, an agent's turns go into a file of its own,
`~/.claude/projects/<folder>/<session id>/subagents/agent-<id>.jsonl`. Next to it, created when
the agent starts, is a small `agent-<id>.meta.json` holding `agentType`, `description`,
`toolUseId`, `parentAgentId` (set if another agent launched it) and `workflowPhase`.

A workflow's agents live in `subagents/workflows/<run id>/`, next to a `journal.jsonl` (`started`
with label and phase, then `result` or `failed`). An agent file found in neither place is looked
for deeper inside the session's own subagents folder, at most 6 levels down, without following
links; that folder has the same name as the session's transcript. A finished run leaves a summary
at `<session id>/workflows/<run id>.json`, recording its status, times, phases and totals along
with every agent's state, tokens and tool calls.

None of this is documented by Claude Code. Every field is therefore treated as optional, and
something that can't be read never causes a failure: the agent is simply left running or stopped.

The subagents folder is found from the transcript's own place, not from the session's folder. A
session resumed from another folder of the same repository (`claude --resume <id>` in a git worktree)
keeps writing its first folder's transcript, and its agents go beside it there. Its large tool results
(`<session id>/tool-results/`, named in the transcript's "Full output saved to: …") went to the second
folder's project folder on 2.1.322, and beside the transcript from 2.1.323; the daemon shows the path as
the transcript names it and reads no such file (`subagent-files-e2e.test.ts`).

#### Links

Links are read from the main transcript. An Agent call's result names its agent (`agentId`); a
Workflow call's result names its run (`runId`, `taskId`, `workflowName`); a `SendMessage` result
names an agent it woke (`resumedAgentId`); a TaskStop result names a workflow or agent it stopped
(the result's `task_id`, or failing that the call's own `task_id`). Each one ends with a
`<task-notification>` (task id, tool use id, `completed`/`failed`/`killed`/`stopped`, usage).
It is counted once, even though it appears in the log three times: as a queue entry, a hidden
user entry and a queued command.

#### What an agent does now

This is taken from the PreToolUse hooks that every subagent sends anyway (`agent_id`); no file is
read for it. An `agent_id` the daemon hasn't seen counts only once its meta file turns up in the
session's subagents folder, and the meta file is read then, for its label. Claude Code's internal
helpers (memory upkeep, summaries, prompt suggestions: forks of the main conversation) send these
hooks too, under ids that match no file (in a `claude agents` job, with its main agent's type,
`claude`), and they get no card. The main turn's Stop lists background tasks still running.
For sessions run through the Agent SDK, its `task_*` messages give the same report.

#### The folders

Every 2 s, the folders of certain sessions are checked: those that are running, that ended in
the last 15 minutes, or that still have agents or a workflow running. Meta files, journals and run
summaries are read again only if their folder or size changed. Of the agents' own files, only
those of running agents are followed, starting from their final 256 KB, to pick up activity,
tokens and report. The report is an agent's `SubagentHandback` message, or a workflow agent's
structured output.

When an agent's file stops changing (for 10 minutes in a running session, 2 after the session has
ended), the agent is done if its last word was its report, and stopped otherwise. An agent waiting
on a tool or an approval in a live session still counts as working, for up to 2 hours.

#### Waiting on its own background work

An agent that starts a background command and waits for it ends its turn: SubagentStop fires, Claude
Code marks it `completed` with the command keeping it alive, and wakes it when the command ends (in
the same file). It hasn't finished, so its `progress` stays `in_flight`, and `busyWith` says why:
"Waiting for its background command" ("… its 2 background commands", "Waiting for the agents it
started", or "Waiting for its background work" when mixed or when only Claude Code's word is to go
on). There is no new status and no change on the wire: everything that counts running agents counts
it (`busyWorkerCount`, Home, the widget).

- **What counts as waiting.** Read from the agent's own file (Claude Code 2.1.316's shapes): its
  turn has ended (its last reply's `stop_reason: "end_turn"`, the SubagentStop hook or its
  `hook_success` line), it hasn't handed back a report, it's a background agent, and work it started
  hasn't ended.
  - Started: a tool result's `toolUseResult.backgroundTaskId` (`run_in_background`, or a foreground
    command the timeout moved there), Monitor's `{taskId, timeoutMs, persistent}`, or
    `status: "async_launched"` / `"remote_launched"` (`agentId` or `taskId`: agents and workflows of
    its own).
  - Ended: a `<task-notification>` for that id with a `<status>` (an entry with
    `origin.kind: "task-notification"`, Claude Code's notice before it and several in one entry when
    they came together, or a `queued_command` attachment with `commandMode: "task-notification"`;
    not a prompt that only quotes one, and a Monitor's event has no status so isn't its end);
    TaskStop's result on that id, or "not running"; or for a shell, a Stop or SubagentStop
    `background_tasks` that no longer names it (work that began in the last 2 s is believed anyway,
    as the list came first).
  - The list's contents were read from the 2.1.316 binary: the session's tasks that are `in_flight` or
    `pending` and not foreground, so a subagent's shells are named (recorded on 2.1.317 since,
    Background commands). Were that wrong, Claude Code's word below still holds the agent.
- **Claude Code's word on it.** The main transcript gets a `<task-notification>` with
  `<status>completed</status>` and
  `<summary>Agent "…" is waiting on its own background work</summary>` (and a `<note>`). The words
  are the only signal there: the real end says `completed` too, with "… finished". That word doesn't
  end the agent or its call; it also holds an agent whose file shows nothing (its command started
  before the 256 KB followed) and brings back one a SubagentStop just took as done. A wording the
  daemon doesn't know ends it unless its file shows it waiting. Each wait and the real end each
  count, told apart by their `duration_ms`.
- **How it ends.** Woken, it's simply at work again (the notification in its file, then its next
  hook). Its report handed back ends it `finished`, at once and whatever it left running. Its turn
  ending with nothing outstanding ends it `finished`, as usual, and so does Claude Code's "finished".
- **The main turn's Stop** doesn't end it: `background_tasks` doesn't name a waiting agent, since
  Claude Code counts it as completed, only its shells (the same reading of the binary).
- **While its work still runs** it stays `in_flight` however long that takes, as Claude Code keeps it
  (measured on 2.1.334: an agent waiting on its own `sleep`s for hours): a command of its own that
  the session's background commands still have `in_flight`, or an agent of its own still running.
  Its commands count only in `shellsRunning`; the agent counts once in `busyWorkerCount`.
- **The cap.** Only when none of its work is still known to run: a waiting agent whose file has had
  no write for 2 hours, and whose work was last seen running more than 2 hours ago, ends, `finished`
  with its report in hand or last words, `halted` if Claude Code said it hadn't reported yet (it
  then has no `finalWords`). A Monitor due to run longer extends that to its end plus 10 minutes, a
  persistent one to 12 hours at most. Its next hook or notification still brings it back or says
  how it really ended, so a wrong end corrects itself. Its session ending ends it as for any agent;
  a limit on its session doesn't by itself (it needs no model while it waits).
- **A daemon restart** re-reads all this from the transcripts: the launch and the end from its file,
  Claude Code's words from the main transcript, in order, and one over the cap ends on sight. The
  daemon logs one line per agent it ends for a reason that could look wrong later (the cap, its file
  going quiet, a Stop no longer naming it), and per hook id it leaves out for having no meta file.

#### Tokens

A running agent's tokens are counted from its file as Claude Code 2.1.31x counts them for its own
footer (the number beside each agent there): the context its latest reply read
(`input_tokens + cache_creation_input_tokens + cache_read_input_tokens`) plus the `output_tokens` of
every reply.

- A reply is logged once per content block with the same `message.id`, so it counts once (its
  largest output). A line marked `isUnmetered` doesn't count.
- Claude Code's footer also adds an estimate of the reply streaming now, which the file doesn't
  have.
- An agent followed from its last 256 KB counts only the output in them.
- When it ends, Claude Code's own total (its task notification's `subagent_tokens`, the SDK's
  `total_tokens`, a run summary's `tokens`) replaces it.
- How long it has run is a client's own: now (or `closeTime`) less `launchTime`.
- A workflow's `units` while it runs is the sum of its agents' (sent again only when one of them
  changes status, so a client adds up its agents' newer counts itself).

#### Ends nobody announces

When Claude Code exits, the agents and workflows it was running in the background end too. It has
exited on a SessionEnd for any reason except `clear` or `resume` (after those the same process
carries on), or when the process has vanished: absent from Claude Code's registry and not running,
so a read that lands while its file is half-written ends nothing. The folders get one last read,
and a run summary written while it exited still counts. After that, each running agent's file is
read to the end, and the agent ends `finished` if its final word was its report, or `halted` if not.
Any running workflow ends `halted`, and the calls that launched these agents and workflows stop
too.

A workflow marked running, with none of its agents running and nothing moving (journal, folder,
agents), becomes `halted` after a quiet spell: 2 minutes if the session has ended, 2 hours if it's
live. When an Agent call returns an error or an interruption (Esc), its foreground agent is
`halted` (there will be no notification), even if the agent's meta file is only read afterwards.

On top of these come the following, so that agents that are gone never stay in the count:

- **TaskStop** on an agent running in the background ends it as `halted` straight away.
- **The main turn's Stop** carries the list of background tasks still running
  (`background_tasks`). If the daemon still has a background agent of the main agent as running
  and the list has dropped it, that agent has ended. It ends `finished` when the final word in its
  file is its report and `halted` when it isn't; a later notification still reports how it
  actually ended. This leaves out a
  workflow's agents and agents started by another agent (the list only covers the main agent's
  tasks), an agent waiting on its own background work, one started within the last 2 s, and
  everything when the Stop has no list (older Claude Code).
- **An API error** as the last line of an agent's file (a 429, the usage limit, an overloaded API)
  ends the agent as `halted` once the file has had no writes for 2 minutes, even if the agent is
  waiting on a tool. Claude Code only writes one after its own retries are spent.
- **While its session is stopped** (`heldUp` by a limit, a sign-out, credit running out or the
  provider failing; a model's own week doesn't count), any of its agents that has been silent for
  a minute ends `halted` along with it.
- **SubagentStop**, an optional hook (see Hooks), ends a running agent as `finished` and takes its
  `last_assistant_message` as the report, unless the agent is waiting on background work of its own.
  An agent that had already ended keeps the way it ended.

An agent that was ended by a guess goes back to `in_flight` at its next hook, or when SendMessage
wakes it.

#### Retries and runs started again

A workflow step run again under the same journal `key` is a retry. The earlier attempt ends `halted`
(unless Claude Code already reported how it ended), drops out of its workflow's counts, and is left
out of `…/workers`. Its `worker.changed` message has `superseded: true`, and clients remove it from
their board (an older app just ignores the field).

A Workflow call that resumes a run from where it stopped (`resumeFromRunId`; its result gives the
same `executionRef`) reopens that run, `in_flight` again under the new call. The workflow's
`callRef` and `backgroundRef` change to the new call's, and the previous call is stopped if it is
still running. The run takes on the totals Claude Code reports next, and its folder is read again
from scratch for agents it launches from then on. Its journal carries on, so steps run again count
as retries. A run summary dated before the new call belongs to the earlier attempt and doesn't end
the run; one written after the new call does.

#### Foreground agents

Only when its result says so does an Agent or Workflow call count as moved to the background (the
main turn having moved on). That result is `async_launched` or `remote_launched`, read from the
PostToolUse hook, which comes first, or from the transcript. While a foreground agent runs, its
call holds up the turn just as any other tool does, so a prompt typed meanwhile is queued.

#### History

A session a client opens later is read once, from its meta files, journals and run summaries. Full
agent transcripts are read only for `…/workers/{worker}/posts`. They are cached (8 of them, each
for 10 minutes after its last request) and then followed, so a cursor receives only changes. No
path is built until the agent id or run id has been validated (`a` plus 16 hex digits; `wf_…`),
and the file has to lie within the session's own subagents folder.

#### The working rule

`busyWorkerCount` is the session's count of running agents, and is never below 1 while a workflow is
running: between its phases, or before the meta file of its first agent has been read, none of its
agents is working, but the session is still busy with it. After the main turn ends, Claude Code
stays busy while agents run; meanwhile the daemon keeps the session `resting` (its main agent is)
until a new turn begins (a prompt, a tool call by the main agent, or a task notification that
starts a turn).

The same rule is used by every client; in the Android app it is `Session.busy`, which sits behind
its Home seam, card and notification, and the widget. As long as it hasn't ended, a session counts
as *working* if `condition` is `busy` or `launching`, or if `agentsRunning > 0` or
`monitorsRunning > 0`. `your_turn` (an open approval, or a dialog in its terminal) outranks
working. So a session whose main
agent is idle but which has 2 agents running counts as working ("2 AGENTS"), not idle, and is
counted once among working sessions. There is no "Finished" notification for a turn that ends
while agents or a Monitor are still running; the notification belongs to the turn started by the
last agent's report or the Monitor's final word. A plain background shell plays no part in this
(Background commands).

#### Approvals from an agent

Approvals from an agent carry `workerRef` and `workerCaption`. Neither a prompt nor the main turn's
Stop resolves them, since they belong to the agent, which is still waiting; the session ending does.
The Android app shows one in its session at once but notifies only if it is still pending 10 s later
(agents often resolve their own or ask again differently); the main agent's approvals notify at
once.

#### Hooks for agents

Claude Code has two agent hooks, and only SubagentStop is installed, as an optional one (see
Hooks): without it the integration doesn't look disconnected, and older installs get it when the
daemon starts. SubagentStart is left out because the meta file and the agent's first PreToolUse
already tell the daemon the same.

### Background commands

A session's commands going on in the background, as Claude Code's own status line counts them ("1
shell", "1 shell, 1 monitor"). Claude Code's sessions only. Read-only: nothing here starts or stops one.

The owner, 2026-11-03: "a feature so I could see background commands running it says in code one
shell for example I can only see what agents are running but not background commands".

Everything below was measured on Claude Code 2.1.317 in a throwaway `HOME` against a scripted
provider: interactive sessions, a `claude agents` job, a subagent, `-p`. The recorded lines are in
`daemon/test/fixtures/background-shells/`. None of it is documented by Claude Code, so every field is
optional here.

**What Claude Code writes**

- **Started.** `Bash` with `run_in_background`, or a foreground command moved there (ctrl-B, also
  `backgroundedByUser: true`): its result's `toolUseResult.backgroundTaskId`, and "Output is being
  written to: <path>" in the result's text. `Monitor`: `toolUseResult: {taskId, timeoutMs, persistent}`.
  A subagent's are in its own file only. The command and its description are the call's input.
- **Ended.** A `<task-notification>` with a `<status>` and its `<summary>` ("Background command "x"
  completed (exit code 0)", "failed with exit code 3", "was stopped"), first as a `queue-operation`
  `enqueue`. The terminal panel's stop and a process's exit only ever write that entry until a later
  turn takes it. A subagent's shell has it in the main transcript too (`remove`, `delivered_to_agent`).
- **`TaskStop`:** its result only (`{message, task_id, task_type: "local_bash", command}`), no
  notification. `BashOutput`, `KillShell` and `TaskOutput` are no longer tools in this version.
- **`Monitor` events** are notifications with no `<status>`, and end nothing. Its stream ending has
  one. Running out of time doesn't: an event, "[Monitor expired after 3s …]", and `[killed]` in its file.
- **The output file** ends with `[exited with code N]`, `[killed]` or `[process exited while detached;
  exit code unknown]`.
- **`/tasks` and `/bashes`** open the terminal's own panel and write nothing.
- **Stop and SubagentStop's `background_tasks`** (recorded, both): what is going in the whole session
  right now, each shell `{id, type: "shell", status, description, command}`, a Monitor as one too.

**What happens to a command when its session goes**

| What happened | The command | What Claude Code writes |
|---|---|---|
| `/exit`, "Exit and stop tasks" (a dialog when any run) | killed | `killed` notifications, then SessionEnd |
| `-p` killed by SIGTERM | killed | a `killed` notification |
| Claude Code killed (`kill -9`, a crash) | **lives on, orphaned** | nothing, ever |
| `claude stop` on a job | **lives on, orphaned** | nothing; SessionEnd `other` |
| `--resume` after any of these | as above | `halted`, "didn't finish before the previous session ended", for each with no end in the transcript, also the one that's still alive, and also one its own `killed` notification ended |
| `claude respawn` on a job | taken over: counted, ends with a notification | nothing about it until it ends ("exit code -1") |
| "Move to background and exit" | taken over by a new session id | the new transcript is a fork that replays the start |
| `/clear` | goes on, same process, under the new session id | SessionEnd `clear`; the new session's Stop names it; nothing in its transcript |

**What the daemon does with that** (`daemon/src/agents/shells/`)

- Each is `in_flight`, `finished`, `broke`, `halted` or `unclear`. `unclear` says nothing can tell any more
  whether it runs. It's never counted as running and has no `closeTime`.
- A notification or `TaskStop` is Claude Code's word, and always stands. "Didn't finish before the
  previous session ended" isn't that word (measured: the command was alive as it was written): `unclear`,
  unless its file says how it ended.
- Stop's list: named, it's running, whatever the daemon thought (a job's new process took it over),
  unless Claude Code's word already ended it. Not named, and it started more than 2 s ago: it has ended,
  how from its file, else `finished` until its notification says otherwise. Named and never read of (a
  subagent's whose file wasn't followed, a command moved to the background from a `!`): added, its
  `launchTime` when first seen. After `/clear`, its session's earlier start is kept (the same task id on
  another session's board).
- Its output file's last 128 bytes, read only when its size changed, only for that last line. Nothing
  else of the file is read, and nothing of it is sent or logged. The path comes from a transcript, so
  it must be absolute, with no `..`, a plain file named `<id>.output`. A command's own last line that
  looks the same reads as an end; the next Stop's list corrects it.
- A Monitor past its `timeoutMs` (plus 5 s) is `halted`; a persistent one has no such time.
- The session's process gone (SessionEnd but for `clear` or `resume`, or gone from the registry and
  no longer running) or the session ended: what's still running becomes `unclear`. A process newer than
  the command (the registry's `launchTime`), with no list naming it since, makes it `unclear` too: so a
  resumed transcript brings no old "running" back. A command this very process started goes back to
  `in_flight` if the process turns up again after one read of the registry missed it.
- A daemon restart reads it all again from the transcripts, in order. Commands aren't logged.
- `shellsRunning` counts every one running, Monitors too, so an older client reads as it did. Plain
  shells change no session's state, and a turn isn't "working" because of them: such
  a session stays in Completed, and a list says "1 shell" on its row.

**Monitors hold a session in Working** (`monitorsRunning`, part of `shellsRunning`; the working rule in
Agents and workflows). The owner, 2026-11-03: "option one plus [Monitors] and working". A Monitor is
told apart from a shell by its call's result, as Stop's list gives it as a shell. One only a list has
named reads as a shell until that result is read.

- **Measured, on Claude Code 2.1.318:** with a Monitor running and its main agent at rest, the registry
  says `status: "shell"`, not `busy`, so `condition` stays `resting`: only `monitorsRunning` says it's at work,
  and an older client sees what it saw before. Each event, and running out of time, starts a turn; the
  list at that turn's Stop no longer names one that has ended (`monitors-e2e.test.ts`).
- **What ends the hold:** as any background command: its stream's notification, `TaskStop`, a Stop's list
  no longer naming it, past its `timeoutMs` (plus 5 s), its session ending or its process going (then
  `unclear`), a process newer than it. A restart reads the same from the transcript.
- **A persistent one, or one stating no time,** holds for 12 hours at most from its start, the waiting
  agents' cap. Past that it may still run: it stays in `shellsRunning` and leaves `monitorsRunning`, so
  the session goes to Completed with "1 shell", and its row in the sheet still says Monitor, running.
- **What it holds, as agents do:** the Finished notification, Remove from list (409 `mid_round`),
  and a restart's or a rewind's asking first. **What it doesn't:** the usage spend rate and the probe (`anythingWorking`, as a Monitor
  spends nothing until it wakes Claude), `backgroundRunning` (the main agent's state: a Monitor doesn't
  keep Claude Code `busy`).

**Not known, and said so:** a command the session lost touch with is `unclear` for good, unless a later
list names it or a notification ends it. An orphan that finishes writes nothing, so the daemon can't
tell it from one still running. Masked as a tool row is, through `maskSecrets`: its first line, 300
characters at most. **SDK sessions** go through the same links, and `task_updated`; not measured there.

**Codex:** nothing. Codex isn't installed here, so what its app-server offers for this wasn't measured;
the items the daemon reads (`commandExecution`) belong to a turn. Its sessions list none.

### Codex (a second agent)

OpenAI's Codex runs alongside Claude Code (`daemon/src/codex/`, wired in through
`daemon/src/codex-link.ts`). Where Codex isn't present, the snapshot's `codex` is `null` and
sessions have no `engine` field. Types: `Codex`, `CodexModel`.

#### The connection

Codex runs its own shared app-server, and the daemon connects to it as a client. Its socket comes
from `codex app-server daemon version`; when it isn't running, `daemon start` starts it.
Nebrio never shuts it down. The daemon is connected only while `isOn`, and retries after
1 s, 2 s … up to a minute between tries.

Codex is turned on or off with `POST /local/settings {codex: boolean}` or
`POST /api/codex-engine {isOn: boolean}`. The first `POST /api/chats` with `engine: "codex"` also
turns it on. Turning it on adds the shell's `codex` function, and with it the shell block on a
server where Claude Code's integration never added one. Turning it off removes the function.

#### Which agent leads

One rule holds in all clients: Claude Code leads when `overview.claude.present`; otherwise Codex
does, when `codex.present`. In the Android app, anything that shows usage on its own follows the
leading agent; the other agent, while it is in use, gets its own usage card on Home
("Claude usage", "Codex usage"). A new session without `engine` goes to Claude Code, or to Codex if
Claude Code isn't installed.

A client's New session offers only an agent that's set up there (`AgentReady` in `:shared`), read from what
the snapshot already has: Claude Code installed,
its `identity` not `signed_out` or `plan_absent` unless another provider can run it; Codex non-null,
`present`, no `issue`, and `identity.loggedIn` not `false` (off, with no account read, counts). The other
is dimmed with a line saying why; with neither, Start stays off.

#### A Codex session

A Codex thread is a session with `Session.engine: "codex"`, `backendRef: "codex"`, and
`askMode` set to its sandbox, `read-only` or `workspace-write`; Codex asks for anything
beyond it ("on request"). `POST /api/chats` with `engine: "codex"` creates the thread and starts
its first turn straight away. A thread is never resumed before Codex has recorded it (its first
turn, or a switch's context), because Codex rejects that. If Codex rejects `thread/start`, the
reply is 502 `codex_said_no`, with Codex's message.

- **Prompts** (`POST /api/chats/{chat}/say`, `continue`): a turn or, while one is running, a place
  in `chat.upcoming` behind it (Codex itself would blend it into the running turn). Attachments are
  sent as pictures or as file mentions.
- **Stop** (`interrupt`) works like an SDK session's Stop: the turn ends, and the queue is
  discarded with a `notDelivered` notice.
- **Mode and model.** `…/ask-mode` takes `read-only` or `workspace-write`. `…/llm` takes one of
  `GET /api/codex-engine/llms` (null means the default), with an optional `depth` that the model
  offers (otherwise 400 `llm_unknown` or `depth_unknown`). Both apply from the next turn
  (`takesEffect: "following_round"` during a turn).
- **Events** are the same `Event` kinds as for Claude: the owner's messages; replies (streaming); a
  `reasoning` row for reasoning; tools (`Bash` for a command; `Read`, `Grep`, `Glob` for one Codex
  recognised; `Edit` or `Write` per changed file, with its diff; `mcp__server__tool`; `WebSearch`);
  and an `outcome_text` per turn ("Stopped." for a stopped one). The history is Codex's own, read
  once, the first time a session is opened (`GET …/posts`).
- **Approvals.** Codex's commands, file changes, questions and requests for broader access
  ("the network", "more folders", for this turn) come in as `Approval`s. They get the usual
  answers, `allow` or `refuse`, with no `remember` or `chat`. Every client on the thread receives
  each request from Codex, and the first answer wins. A terminal and a phone therefore race, just
  as with Claude, and the card on the side that loses resolves `actor: "tty"`. A secret
  question, or a form the client can't show, gives a notice telling the person to answer in the
  terminal. With no answer within 10 minutes, the answer is no and the turn stops.
- **Usage.** `GET /api/chats/{chat}/spend` gives Codex's context and tokens and its own windows,
  with no price. The meter is the snapshot's `codex.allowance`.
- **Not for Codex.** `…/go-back`, `…/backend`, `…/carry-on`, `…/dialog`, `…/depth`, `…/rules-in-force` and a
  `…/proceed` after a limit answer 409 `engine_cannot` (its effort goes with `…/llm`).
  `workers` and `checklist` are empty. Rename and Remove from list: see Session menu.
- **Terminals.** `POST /api/chats/{chat}/tty` and `open` start `codex resume` in a shared
  terminal if the session has none (409 `never_begun` before Codex has recorded the thread). For
  the Codex holder and the shell's `codex`, see Shared terminals.

### Switching agents

**Switching agents.** The other agent can take over a conversation and continue it. First the
owner chooses what to hand over, then reviews and edits that text and confirms. The other agent
then opens a session of its own in the same folder, with that text as background, and does
nothing until the next message (`daemon/src/codex/switchover.ts`, wired up in
`daemon/src/switch-link.ts`). Routes: `POST /api/chats/{chat}/move-engine/dry-run` and
`POST /api/chats/{chat}/move-engine`.

- The Android app shows the draft in an editable field with its size.
- **To Codex:** a new thread whose history gets the text as background (no turn is run), in mode
  `read-only` unless asked otherwise.
- **To Claude Code:** a new session with the text passed in `--append-system-prompt` (or as the
  SDK's appended system prompt), and passed again at every resume.
- **The two are linked:** the old session gets `movedTo` and the new one `movedFrom`.
  Prompts sent to the old one get 409 `moved_on` with `nowIn`. The Android app puts the new one on
  Home, with the earlier one beneath it under "Carried on from", and keeps the old one off Home.
- **A terminal follows:** if the old session's shared terminal is open on the server or a phone, the
  new session gets a terminal too, and the old holder sends `{topic:"tty.relocated", to}` to its
  windows and phones (see Shared terminals). If nobody is watching, it simply ends. A Codex source
  is left alone afterwards (`over`).

### Providers

Claude Code can use other providers, set up through environment variables. For a session's claude
process, a provider profile becomes the following:

| Field | Environment |
|---|---|
| `anthropic` (built in) | nothing: the owner's normal Claude Code login |
| `endpoint` | `ANTHROPIC_BASE_URL` |
| `secretKey` | `ANTHROPIC_AUTH_TOKEN`, with `ANTHROPIC_API_KEY=""` |
| `llms.main` | `ANTHROPIC_MODEL` |
| `models.opus/sonnet/haiku` | `ANTHROPIC_DEFAULT_OPUS_MODEL` / `_SONNET_` / `_HAIKU_` |

- OpenRouter's preset sets `endpoint = https://openrouter.ai/api`. Any endpoint that is
  compatible with Anthropic's API can be used with "Custom": LiteLLM, a local gateway, or another
  vendor's Anthropic-compatible API, for example.
- Keys are kept in `<support>/providers.json` (0600) and never returned to clients, which get
  only `secretStored`.
- Usage meters exist only for the built-in provider. Other providers have no 5-hour or weekly
  windows; what they report is credit, rate limits, keys and outages (`Provider.standing`, see
  Account). In the usage strip of a session on another provider there is no
  `shortWindow`/`weeklyWindow` (`SessionUsage`, `allowanceFrom: "nothing"`).

#### Addresses and keys

`daemon/src/store.ts`.

- Saved addresses are trimmed and lose a trailing `/`, `/v1/messages` or `/v1`, and any query and
  fragment. The reason: Claude Code appends `/v1/messages` to `ANTHROPIC_BASE_URL`, and
  OpenRouter's documentation gives `https://openrouter.ai/api/v1`, which would otherwise end up
  calling `/api/v1/v1/messages`.
- Allowed: `https:`, or `http:` only to this computer (`localhost`, `*.localhost`, loopback,
  `host.docker.internal`), a private network (10/8, 172.16/12, 192.168/16, link-local,
  `fc00::/7`), CGNAT 100.64/10, `*.ts.net`, or a `.local` name. Anything else gives 400
  `address_not_safe` ("The key would travel unencrypted").
- An address may not contain credentials (400 `address_wrong`).
- A key is trimmed, limited to 1000 characters, and must be printable ASCII (400
  `key_shape_wrong`), since a newline pasted in would break every request.
- A stored key never goes with the address to a different host: an edit that changes the host
  without supplying a new key removes the key (`keyLost`).
- Names are at most 40 characters (400 `handle_wrong`), spaces collapsed, and unique ("OpenRouter 2").

#### Check

The check is in `daemon/src/providers-check.ts`. Saving a changed key or address runs a test, and
the save replies only after it (up to 8 s), with the outcome as `trial`. To test without saving,
use `POST /api/backends/try`.

- A custom provider is checked with `GET {endpoint}/v1/models`, sending the key both as `x-api-key`
  and as `Authorization: Bearer`. This is free and involves no model. The reply decides the result:
  `fine`, with its model ids, for 200; `key_refused` for 401/403 (on save this also becomes the
  provider's `standing`); `credit_out` for 402; `capped` for 429; and `nothing_there` for 404/405,
  meaning something replies, but not as an Anthropic-compatible API. Any other reply, or none at
  all, means `no_route`.
- OpenRouter is checked by the balance read below (`fine` with its `credit`, `key_refused`, or
  "Saved. Couldn't reach OpenRouter to check the key.").
- Redirects are never followed, and the key and the reply are never logged or stored.

#### A deleted provider

`DELETE` is permanent, and a deleted provider never falls back to the subscription: an id that no
longer exists means a removed provider, not `anthropic`.

- Starting a session on it gives 404 `backend_missing` (`POST /api/chats`, and also for a resume or
  a move back).
- An SDK session's next prompt is not sent (notice "Not sent. Its provider was removed…").
- SDK sessions and ended sessions on it carry
  `heldUp: {cause: "backend", content: "Its provider was removed. Move this session to another provider."}`
  until they are moved.
- A terminal that's still open keeps its original provider until it ends, and the errors it runs
  into (a key refused, credit used up) belong to no one: neither the Account nor a provider
  status.

#### Balance

`daemon/src/balance.ts`; OpenRouter only.

- Request: `GET {endpoint}/v1/key`, authenticated with the stored key and sent only to the address
  saved for that provider (which gets the key from Claude Code anyway). Redirects are refused, and
  there is an 8-second limit.
- From OpenRouter's key answer: `leftOver` is `effective_budget.remaining_usd`, or else
  `limit_remaining`; `spentToday` is `usage_daily`; `freeRemaining` and `freeCap` come from
  `free_model_daily_requests`. Nothing else in the answer is kept, not even its `label`. Neither the
  key nor the answer is logged, and a balance is held in memory only. The account's own balance
  (`/credits`) would need a management key, and is never claimed.
- The balance is read at these times. One is when a key is saved: the save waits for the read
  before replying, so the editor can show "Key works · $4.20 left". Another is on
  `POST …/try`. A third is while a session on that provider is working, as soon as the previous
  reading is 5 minutes old. The last is when the provider runs out of credit: the balance is read
  immediately, then every 2 minutes for 30 minutes, then every 15 minutes, until credit comes
  back or a day has passed. Reads are never closer together than a minute (10 s for `/check`).
- A 401 gives `standing: "key_refused"` ("… refused the key").
- More than a cent remaining after a `credit_out` that began before the read ends the status
  (credit has returned, and its sessions turn ready; see Auto-continue). `leftOver: null` can't
  show this, so the status stays until a reply or an edit.

### Models

`GET /api/llms` (`daemon/src/models.ts`) gives, for each provider, what a session can be started
on, for a model picker. Each list is everything the provider offers; grouping and searching are
up to the client. Types: `ModelList`, `ModelOption`.

- **Claude (the subscription), `comesFrom: "claude"`:** Claude Code's own list, in the form its
  `/model` picker shows for this account's plan. It starts with `default` (as `setTo: null`),
  followed by the aliases (`opus`, `fable`, `sonnet`, `haiku`) and after them older versions by id
  (`earlierVersions: true`). The daemon gets the list from the `initialize` reply of an SDK process
  launched in the home folder with hooks off and no prompt, so no model is reached; the "/" list
  uses the same request, and its replies include the list too. It is cached for an hour.
- **Until Claude Code has answered** (it isn't installed, or it timed out after 15 s), the list
  is `comesFrom: "stock"` with `trouble: "no_route"`, holding Default, Opus 5.5, Fable 5.1,
  Sonnet 5.5 and Haiku 5.5.
- **The default's name:** Claude Code writes the default's model into its description
  ("Opus 5.5 · Best for…"); the daemon removes that part, and clients name the default's model
  from `llm`.
- **OpenRouter, `comesFrom: "openrouter"`:** first the provider's own models (always its `default`
  slot, as `setTo: null`, then `opus`, `sonnet` and `haiku` as those aliases), then its
  catalogue. The catalogue comes from `GET {endpoint}/v1/models` at the provider's own address,
  without the key (it's public), never through a redirect, in 8 s at most. It is sorted newest
  first and holds only models whose `supported_parameters` contain `tools` (Claude Code doesn't
  work without tools), with no `:batch` copies and 800 at most; a model already named in the
  settings isn't repeated. Only `id`, `name` (without its "Vendor: " prefix), `created`,
  `context_length` and `pricing` are read. It is cached for six hours. When a read fails, the
  list stays as it was (or holds just the settings' models) with `trouble: "no_route"`, and
  another attempt follows five minutes later.
- **Any other provider, `comesFrom: "config_file"`:** the models named in its settings, as above.
- **The default the owner set,** `setDefault`, on the subscription's list only: `model` in Claude
  Code's user `settings.json`, which the Default model card and a `/model` typed in a session write,
  read again on every ask. `setTo` as saved; `llm` and `handle` from Claude Code's list when it has
  that value (or that id), else `llm` is the value when it's a `claude-…` id (null otherwise) and
  `handle` the value. Null when none is set or it isn't a model's shape. A new session started on
  Default (no `--model`) runs it. The list's own Default row stays Claude Code's built-in default: a
  running session's picker uses the same list, where Default is `/model default`, which takes the
  setting out. Not read: a project's own `.claude/settings.json` and the `ANTHROPIC_MODEL` variable.
- **The Android app** fetches when the new-session sheet opens, once its own ten-minute cache
  there has run out (the owner's default can change without notice). It shows a model that has a
  week of its own (`Usage.perLlm`, "Fable", "Sonnet"; matched on the first word of its name)
  together with that week's meter. Its Default row and model chip take their name from
  `setDefault` if there is one, and still send no model. Codex's chip and DEFAULT mark follow the
  `isUsual` of `GET /api/codex-engine/llms`, fetched under the same cache rule.

### Agent settings

What a paired phone may see and change of Claude Code's and Codex's user-level settings
(`daemon/src/agent-settings.ts`, `agent-settings-edit.ts`;
the risks: docs/SECURITY-MODEL.md). Routes: see Routes:
agents' settings. Types: `AgentSettingsReply`, `SettingChange`.

**A strict allow-list on the server.** The keys, in this order, and nothing else:

| Agent | Key | Accepted |
|---|---|---|
| Claude Code | `effortLevel` | `low`, `medium`, `high`, `xhigh` |
| | `permissions.defaultMode` | `default`, `manual`, `acceptEdits`, `plan`, `auto`, `dontAsk`, `bypassPermissions` |
| | `showThinkingSummaries`, `autoDreamEnabled`, `includeCoAuthoredBy` | boolean |
| | `autoUpdatesChannel` | `latest`, `stable`, `rc` |
| | `inputNeededNotifEnabled`, `agentPushNotifEnabled` | boolean |
| | `model` | a model id's shape (an alias such as `opus` or `fable[1m]`, or a full id) |
| Codex | `model` | a model id's shape |
| | `model_reasoning_effort` | `none`, `minimal`, `low`, `medium`, `high`, `xhigh`, `max`, `ultra` |
| | `approval_policy` | `untrusted`, `on-failure`, `on-request`, `never` (the granular table is `unrecognised`) |
| | `sandbox_mode` | `read-only`, `workspace-write`, `danger-full-access` |
| | `web_search` | `disabled`, `cached`, `indexed`, `live` |
| | `personality` | `none`, `friendly`, `pragmatic` |

Every string value also has to be 80 characters at most and come through `maskSecrets` unchanged. A
name in a summary has to look like a name (64 characters at most: letters, digits, `_`, `.`, `-`) and
pass the same check, with 200 per list at most; the others are only counted in `notShown`.

**A file's trouble is a state.** `absent`: it isn't there (the agent's defaults). `malformed`: not JSON
or TOML, or not an object. `cannot_read`: anything else, also a folder or a pipe in its place, or a file over
4 MiB. Always a 200, each agent on its own, and never a parse error, which could quote the file.

`config.toml` is read by `daemon/src/toml-reader.ts`, a small reader of the whole syntax rather than a
dependency, so a line inside a multi-line string is never taken for a key. Codex's home is the daemon's
own `CODEX_HOME`: a value set only in a login shell doesn't reach a service.

#### Claude Code's MCP servers

`claude.mcp`. Scopes, each checked against Claude Code 2.1.316's binary and changelog, and where each
name comes from:

| Scope | Where | `project` |
|---|---|---|
| `user` | top-level `mcpServers` in Claude Code's config file, and settings.json's `mcpServers` | none |
| `local` | `projects[<path>].mcpServers` in that file | the folder's base name |
| `project` | `<path>/.mcp.json`, top-level `mcpServers`, for each key of `projects` | the folder's base name |

The config file is `.claude.json` in `CLAUDE_CONFIG_DIR` when the daemon has that set, else in the home
folder; an older `<config dir>/.config.json` with something in it wins, as it does for Claude Code.
`CLAUDE_CONFIG_DIR` set only in a login shell doesn't reach a service. Not read: `.claude-custom-oauth.json`
(`CLAUDE_CODE_CUSTOM_OAUTH_URL`), plugins' own servers, and a server's approval or trust state.

- **Only those keys.** The file also holds the account's details, OAuth data and history. It's read per
  request, 16 MiB at most, and nothing of it is kept. Only the keys of those `mcpServers` tables are read:
  never a server's command, args, env, url or headers. Names pass the check above; a bad one is counted in
  `notShown`. 200 names at most in all.
- **Folders.** A base name only, never a path, 64 characters at most (letters, digits, spaces, `_`, `.`,
  `+`, `-`) and through `maskSecrets`, else its servers are in `notShown`. The home folder, whose name is the
  username, is `~`.
- **`.mcp.json`.** 256 KiB per file, 200 folders per request and 2 seconds in all (`foldersNotRead` counts
  the rest). A link, a folder, a pipe, an unreadable file or bad JSON is skipped, costing that folder alone.
  A key that isn't a clean absolute path is skipped, and so is a folder under `.claude/worktrees/`, which
  copies its repository's file.

#### Changing one

`PUT /api/engines/preferences` takes these keys and values:

| Agent | Key | Accepted |
|---|---|---|
| Claude Code | `model` | a value Claude Code's own `/model` picker lists (`GET /api/llms`'s subscription list, its Default left out; the built-in aliases until Claude Code has answered), or null to take it out |
| | `permissions.defaultMode` | `plan`, `default`, `dontAsk`, `acceptEdits`, `auto` |
| | `showThinkingSummaries` | boolean |
| | `autoUpdatesChannel` | `latest`, `stable` |
| Codex | `model` | one `GET /api/codex-engine/llms` lists; with no list, not offered, and 409 `models_unavailable`. Or null to take it out, which needs no list |
| | `model_reasoning_effort` | `none`, `minimal`, `low`, `medium`, `high`, `xhigh`, `max`, `ultra` |
| | `approval_policy` | `on-request` |
| | `sandbox_mode` | `read-only`, `workspace-write` |
| | `web_search` | `disabled`, `cached`, `indexed`, `live` |

`loosened` says this allows more than before (`loosens()`; each choice's `loosens` is the same answer in
advance). The server flags it and logs it; confirming with the owner is the client's part.

**Each agent's default model**: `model` in `editable` has a
choice with `setTo: null` first, then the agent's list, each with its `caption`. Null takes `model` out of the file, so
the agent chooses, as `/model`'s Default does. A `/model` typed in a Claude Code session writes the same key, with no
`{topic:"preferences.changed"}`, so a client reads again before showing the choice; a switch through `…/llm` has it put back
(A session's model, "The default model stays"). Nothing here loosens anything.

| Status | Code | When (nothing is written in any of them) |
|---|---|---|
| 401 | `not_signed` | No device token, also the admin token and the local API |
| 400 | `malformed_request`, `unknown_engine`, `bad_expected` | Not that shape |
| 403 | `key_not_editable` | Any key off the list: `hooks`, `env`, a nested path, `__proto__`, a view-only key |
| 403 | `value_not_allowed` | Any value off the list: a permissive one, the wrong type, an array, an object |
| 409 | `file_changed` | The file isn't what `expected` says, also when looked at again just before the rename |
| 409 | `file_malformed` | Not JSON or TOML, or not an object |
| 409 | `unsupported_shape` | The key isn't a plain value on one line (a TOML table, dotted key, inline table, array, number or multi-line string; a JSON object or array), or the file isn't UTF-8 |
| 409 | `file_is_link`, `file_read_only`, `file_unreadable`, `folder_missing` | As they say. A link is refused, not followed; no folder is created |
| 409 | `models_unavailable` | That agent's list of models can't be had |
| 500 | `write_failed` | The write itself failed; the file is as it was |

Words a client shows, and never a quote of the file or of what it sent.

#### Effort per model

`claude.depthPerModel`, beside the fixed list so an older app sees nothing new. A row for each model of Claude
Code's own list and for any other the file already has a level
for, each with the key `modelSettings.<model>.effortLevel`. `condition` is as in `readings`: anything but the four
words is `unrecognised`, its value kept on the server. The whole of it is left out when the file is a link,
read-only, malformed, not UTF-8 or unreadable, or its folder isn't there.

`PUT /api/engines/preferences` takes such a key for Claude Code with `setTo` one of the four words, or null to
take it out (a table left empty goes too; the file's top level stays). `expected`, the reply, the backup,
`{topic:"preferences.changed"}` and Undo are as for every other key; `undo.toward` of null means not set. Off that shape,
or a model id with characters outside letters, digits, `.`, `_`, `:` and `-`, or a name every object already
has: 403 `key_not_editable`. Another word: 403 `value_not_allowed`, and null on any other key is the same.
Nothing here loosens anything, so no confirm.

#### The write

Only that value's bytes change: JSON and TOML alike are edited in place by position, then parsed again and
compared with the old file. A TOML key that isn't there goes on a new line after the last top-level key,
before the first table; a JSON one after the last member of its level, in that level's layout. A backup of
the old bytes first, once per change (`<support>/settings-backups/<agent>-<timestamp>`, 0600, the last 20 per
agent). A temporary file in the same folder, on disk, then a rename, keeping the mode and owner. A new file
holds the one key, mode 0600. One log line: `agent settings: <agent> <key> <old> -> <new>`, with `(not set)` or
`(unrecognised)` for an old value that can't be shown, and no file contents.

#### Undo

`POST /api/engines/preferences/revert` restores the backup, or removes a file the change made, if the file is still
what that change wrote. One step. 409 `file_changed` otherwise, `nothing_to_undo` with nothing to undo, and
`undo_refused` when what was there is something a phone can't set: a permissive value, `rc`, a word this
server doesn't know. Those stay in the backup, for doing by hand.

#### The Android app

`ui/settings/AgentSettings.kt`. A key it has no words for shows its raw name. A row in `editable` opens a
picker of its choices; one whose choice `loosens` confirms first. `model` isn't in that list: it's the Default model
card first on the page, by the choice's `caption` with the value under it, the agent's default when it isn't set, and a
tap reads the settings again before its picker ticks one. A server that sends no `model` for Claude Code has no card. On a 404 to the GET it
says the server needs updating; on a 404 to a change, the same, and its rows stay view-only. The MCP row groups
`claude.mcp`: "On this server" (user), then each project's by name (local and project), with 12 names per
group, 12 projects and "n more". An older daemon's reply has no `mcp`: the row shows `gist.mcpServers`. An
older app ignores `mcp` and reads that list as before.

### A session's MCP servers

`GET /api/chats/{chat}/tool-servers` (`daemon/src/agent-settings.ts`). The
Home card's menu, MCP servers. Read-only. Type: `SessionMcpReply`.

**Which servers**, as Claude Code 2.1.316's binary finds them for a folder:

- **Project:** `.mcp.json` in the session's folder and each parent, up to but not including the filesystem's
  root. The nearer file wins a name.
- **Local:** the config file's `projects[<path>].mcpServers` for that exact folder and, since Claude Code files
  it there, for the repository's root (the main checkout's, from a linked worktree). A folder's own entry
  below a root is listed too, though Claude Code 2.1.316 reads the root's.
- **Not the user-level ones:** `everyWorkspace` counts them, with settings.json's. Plugins' servers aren't
  known here.

A name set in both scopes is listed in each. Whether a server is connected isn't known to the daemon, so
nothing here says it: this is what's set up, and a project's server may still be waiting for approval.

**Each detail from an allow-list.** Never args, env, headers, `headersHelper`, OAuth settings or a whole URL.
`launcher` passes as a name does, is left out when it says the username, and is cut to its base name. `hostname`
comes from a parsed `http(s)` or `ws(s)` URL, with no port, path, query or credentials, in a host's shape and
through `maskSecrets`, else it's left out. `.mcp.json` follows Agent settings' rules: 256 KiB, no links, a regular
file. Each read is per request and nothing is kept.

The Android app (`ui/home/SessionMcp.kt`): a sheet from the Home card's menu, for a Claude session with a folder,
and not from the chat's session sheet, whose MCP tab is A session's MCP connections. Empty: "No MCP servers for this folder". On a 404 other than `chat_missing`
it says the server needs updating. A Codex session has no such item: its binary names a trusted repository's own
`.codex/config.toml` for a project's MCP servers, not `~/.codex/config.toml`, and this doesn't read that file.

### A session's MCP connections

`daemon/src/mcp-session.ts`, `mcp-screen.ts`. The session sheet's MCP tab. "An agent's MCP servers" below asks a process of its own and doesn't reach a running session; this is that session's own.

| `category` | What it is | How it's asked | Actions |
|---|---|---|---|
| `tty` | A shared terminal | `/mcp` typed, read off the screen, closed with Esc while its dialog shows | `/mcp reconnect\|enable\|disable <name>` typed, at once while Claude works too |
| `backgrounded` | A `claude agents` job | The same through `claude attach`, as a prompt goes | The same, on the job's process |
| `round` | An SDK session in a turn | `mcpServerStatus()` on that turn's process | `reconnectMcpServer()`, `toggleMcpServer()` on it |
| `remainder` | An SDK session between turns | It has no process: a process of the daemon's own, `fromRunning: false` | The folder's list, `following_round`. No reconnect |
| `codex` | A Codex thread | `mcpServerStatus/list` with its `threadId` on the daemon's connection; not loaded or no connection: Codex's own list, `fromRunning: false` | `isOn` in its one list, and `config/mcpServer/reload`. Reconnect is that reload, offered only for what's down |
| `watched` | A terminal not shared | A process of the daemon's own, `fromRunning: false` | None: 409 `not_here` |
| `over` | Ended | The same | None: 409 `not_here` |

**A look.** One at a time per terminal, and `watchMenus` leaves it alone meanwhile. Nothing's typed over words in the box or a dialog: `missedNote`, or that refusal. A list too long for the screen is paged through. A project's servers it never started (`/mcp` doesn't list them) come from `heldBack` as `queued_up` or `turned_down`, with no actions. A name the screen cut is made whole from the files, else `trimmed`.

**A server's message.** Claude Code 2.1.329 shows a remote server's refusal, its JSON-RPC error's message, as "Server message" on that server's page, and only where it needs sign-in; the list doesn't have it. So a look, and the read-back after an action, open the page of each row that needs sign-in (at most 6) with Enter, read it and go back with Esc, nothing else pressed there; a tools look and a list with none open no page for it. Its wrapped lines are joined whole (a word longer than the column is broken mid-word, so a line that reaches the edge goes on with no space), masked, at most 600 characters (Claude Code itself cuts at about 500 with "…"). It's `serverMessage` on the row. A `round`, `remainder`, `codex`, `watched` or `over` row has none: the SDK's `mcpServerStatus()` doesn't carry it (measured on 2.1.329: a needs-auth row with no error), nor does Codex.

**What may leave.** Only what `mcp-screen.ts` picks out: a row's name, status and count, a page's options and its server message, a tool's name and hints. A page's command, URL, file and issue lines are never read. Words of Claude Code's and errors go through `maskText`. Screens aren't logged. A `/mcp` the person opened in the terminal themselves isn't a session's `dialog` either (`mcpOwnMenu`): the phones aren't offered it as a question. A menu with the shape of its page ("MCP server" over a `Status:`, `Command:`, `URL:` or `Config location:` row), its tools or its list is held back by those words alone, so a reworded key hint (2.1.341 lower-cased them) leaves the MCP tab unable to read the terminal but never offers a page's command line.

**What it leaves.** A typed action is a local command in the transcript, as in a terminal, so it shows in the chat and the model sees it under Claude Code's caveat. A look writes nothing to the transcript. Each goes in that terminal's ↑ history, and anyone at the terminal sees `/mcp` flick.

**Signing in** is `POST /api/engines/tool-servers/signin` with the reply's `directory`, then a reconnect here, since a session takes a new sign-in only when it reconnects.

The Android app: `ui/session/McpTab.kt`, `SheetTab.Mcp`, the sheet's tab after Agents. It looks as it opens and at Check again, and tools when they're opened. Shared with Settings: `ui/mcp/McpParts.kt`. A 404 `nothing_there` says the server needs updating, with no retry.

### An agent's MCP servers

What a paired phone may see and change of an agent's MCP servers (`daemon/src/mcp-routes.ts`, `mcp-view.ts`,
`mcp-edit.ts`, `mcp-probe.ts`, `mcp-client.ts`, `mcp-codex.ts`;
the risks: docs/SECURITY-MODEL.md). Routes: see Routes: agents' MCP
servers. Types: `McpList`, `McpStatus`, `McpServerPage`, `McpTools`, `McpForm`.

#### Folders

A folder on the wire is an id and a base name, never its path: `home` is the home folder. It must be one the
daemon knows: the home folder, Claude Code's projects, the daemon's projects, a session's, or a parent of one.
Else 404 `folder_missing`. Where a body or query has no folder, it's the home folder.

#### What may leave

Values of env vars and headers never do: their names only, and a name that looks like a secret isn't sent
(Claude Code's are counted in `notShown`). The form says `{handle, retain: true}` to leave a value as it is. Arguments, commands and URLs come through a
mask (`•••`), by the flag before them, a secret-named `NAME=value`, a `user:pass@`, a secret-named query value, a
`Bearer …`, or a random-looking run. It's a heuristic: a secret with no sign of being one shows. Of Claude Code's
config file only `mcpServers` and a project's MCP keys are read, per request, and nothing is kept.

#### Status and tools

**The status comes from a process in that folder,** with no prompt and hooks off, which costs no tokens and
starts each server as a session would. A process under the SDK would treat every project server as approved, so
each one not approved is named to it as rejected and doesn't start; the reply lists those as `queued_up` or
`turned_down`. Names come from the `.mcp.json` of the folder's real path and each parent. If one of those can't be read here (a link, over 256 KB, unparsable,
too slow), Claude Code may still read it, so that process is told to read no MCP config at all: the reply then lacks that file's servers and the user's. Its flag settings also name the user's own `apiKeyHelper`, or none, so a folder's doesn't run. It waits up to 12 s for a server still `pending`. Nothing here reaches a running session, which holds
its own connections.

**A tool's detail comes from the server itself** (`mcp-client.ts`, for stdio, Streamable HTTP and SSE): it's
started as Claude Code would, asked for its lists, and stopped, kept a minute per version of its entry, forgotten
at any change. Never for one that's off (`whyNot: "disabled"`) or not approved (`permit`). A scope no file holds
is `no_direct`: its env isn't in a file this reads, so the status's names are all there is. `needs_auth`,
`too_slow` and `broke` are how the talk went.

#### The form

Checked here, not only in the app. A name is at most 64 characters; a command 1,024; at most 64 arguments and 64
pairs; a value 8,192, with no line breaks or control characters; an env var's name letters, digits and `_`, a
header's a valid token, 128 each at most; a URL http or https, or anything holding a `${VAR}`, which is Claude
Code's to expand; the whole entry 64 KiB. What the form doesn't speak of carries over on `PUT` of the same type: `alwaysLoad`, a helper, a timeout.

**What's still masked stands for the real value.** An argument the same as one the page gave out, a command or URL
holding a mask, each means what's on the server. A mask this server didn't give out is 400 `masked_unknown`, never
written as three dots. `retain` with no value there is 400 `nothing_to_keep`.

For Codex an `oauth` that says anything is 400 `codex_no_oauth`, with nothing written (one that's empty or all nulls is
ignored), and `waitLimit` is written as `tool_timeout_sec`, in seconds, kept on a `PUT` that doesn't speak of it. What's in a
server's table that `codex mcp list --json` doesn't show (an `oauth` table from `codex mcp add`, a tool's `approval_mode`) is
kept through a `PUT`, a remove and Undo, and never leaves. A `PUT` to `stdio` drops `oauth`.

`oauth.clientId` or `.callbackPort` null takes it out; a port is 1 to 65535. On a stdio server `oauth` is 400
`bad_oauth`. A client secret goes as `MCP_CLIENT_SECRET`, not on the command line. Everything else in a Claude Code
form is on `claude mcp add-json`'s command line for a moment.

`.mcp.json` as a link or unreadable, in project scope, is 409 `file_is_link`.

#### What a change runs

Adding or changing a stdio server, approving a project's, and an Undo that puts one back all run a program on the
server, sooner or later. **The server can't see who pressed what: `confirmRun` is the client's claim of a confirm**, and
it refuses with 403 `confirm_run` without it. It asks when `launcher`, `arguments` or `variables`
would change, or when a server becomes stdio; not for an http or sse server, a remove, a toggle or a reconnect.

Writes go one at a time. Claude Code's go through its own commands (`claude mcp add-json`, `remove`, `login`, `logout`,
`reset-project-choices`) and `toggleMcpServer()`; `claude mcp get` isn't run, since it prints env values. What a failed
command said comes back in one line, with what was sent and what looks secret taken out.

**Undo** is kept as a settings backup is: the whole entry, secrets too, 0600 in a 0700 folder under `<support>`.
It's offered in the list only while the entry is what that change left. It's per agent, one step.

#### Approving

Yes or no to a project's server, written to `enabledMcpjsonServers` or `disabledMcpjsonServers` in the folder's
`.claude/settings.local.json`, where Claude Code's own dialog writes it: in place, atomically, a link refused, against
what was read. A no anywhere wins; the user's own settings count at once; a folder's own only once the folder is trusted.
So yes on an untrusted folder is 409 `not_trusted`: the phone doesn't accept the trust dialog, which covers much more than
servers. It's a session there that asks. No needs neither `confirmRun` nor trust.

#### Signing in

`mcp login <name> --no-browser` needs a terminal to take the pasted address, so one runs on the server that nobody
sees. `…/signin` answers the page to open, and an id. The browser ends at a localhost address that doesn't load on a
phone; the client sends that address to `login/finish`, and it's typed in. Only a local address goes in. A sign-in left
open is ended at the next `…/signin` after 10 minutes. Tokens stay with the agent. Where `node-pty` can't load: 409
`tty_missing`.

#### For Codex

The same routes with `engine=codex`, from `codex mcp list --json`, filtered here since it holds values, and a short-lived
`codex app-server` of its own: `mcpServerStatus/list` for status and tools, `config/value/write` for changes, so no secret
goes on a command line and the file's comments stay. One scope, the user's `config.toml`: `reach` is `user`, `directory` is
`home`, and a trusted repository's own `.codex/config.toml` isn't read or written. A plugin's server shows in the
status, and on its page as `reach: "plugin"`, not editable.

`POST .../approval` and `.../reset-choices` are 409 `not_for_codex`. `connectVia: "sse"` is 400 `bad_transport`. A form's
`bearerEnv` is a variable's name, else 400 `bad_bearer`. `oauth` and `waitLimit` are checked and then not used, as Codex's
table has no place for them here. Fields the form doesn't have carry over on an edit: `enabled`, the timeouts, the tool
lists, and for the same type `env_vars`, `cwd`, `env_http_headers`, `bearer_token_env_var` and the helper. Its answer has
no prompts. `authStatus` is passed on as Codex says it.

#### The Android app

`ui/settings/McpScreens.kt`, `Screen.McpServers`: Providers and agents › an agent's Settings › MCP servers, then a server's
page, then the form. A 404 `nothing_there` is an older server, which it says needs updating; any other 404 is about the thing
asked for. Calls go through `Station.agentExt`, so a refusal's words are the server's.

### An agent's plugins

(`daemon/src/agent-extras.ts`; the risks: docs/SECURITY-MODEL.md.) Routes: see
Routes: agents' plugins. Types: `PluginList`, `PluginCatalogue`, `PluginDetail`. Each action is the agent's own command
(`claude plugin …`, `codex plugin …`) or Codex's app-server, one write at a time, and what leaves is named fields:
`claude plugin list --json` carries a plugin's whole MCP setup, env included, so only its server names are kept.

#### What needs the claim

Installing or updating a plugin and adding a marketplace are someone else's code on the server: 403 `confirm_run` without
`confirmRun`, as for an MCP server. So is updating a marketplace **for Codex**, where that also moves its installed plugins to
their new versions. Not for Claude Code, where it only fetches: what's installed stays until the plugin is updated. Not enable,
disable, uninstall or removing a marketplace, which run nothing at that moment. A plugin's code runs from the next session on.

A plugin that installs by running a command (Claude Code's): the answer is `{success: false, needsAccept: {invocation, sha256}}`,
with nothing done. The client shows the command, confirms, and sends the hash back as `acceptCommand`, 64 hex digits, else
400 `bad_accept`. Only tested with a stand-in. A `needsAccept` answer
goes out as `{topic:"preferences.changed"}` like any other.

#### Where it runs

A `user` scope runs in the home folder, anything else in `directory` (none: home), so a project's or local install shows from
its folder. `reach` is `user`, `project` or `local`.

#### Options

Claude Code's: `claude plugin configure --json` to read and `--values-stdin` to write. A sensitive option is write-only: it says
it's `applied`, and `setTo` is never there. Text from `claude plugin details` is parsed: if its wording changes the lists come back
empty, rather than wrong.

#### Claude Code's own plugins

Claude Code 2.1.332 and newer lists plugins of its own, from its `builtin` marketplace, a name no other marketplace may take.
Each has `shipped: true`; no other plugin has the key. (2.1.332 lists them after the owner's; the daemon keeps its order.) Their details read as any
plugin's. Every change that names one (install, uninstall, enable or disable, update, options) is refused with 400
`built_in_stays` and a sentence, before Claude Code is asked. Claude Code itself does turn one on and off; the apps show them
read-only by the owner's choice.

#### For Codex

One scope; it needs `plugin@marketplace` to install, else 400 `bad_plugin`; no `…/upgrade`, `…/options` or `…/tidy` (409
`not_for_codex`). On and off is the `plugins.<id>.enabled` key through its writer, so a change there can fail as the app-server
does, not `cli_failed`. What a plugin brings comes from its own `plugin/read`, with apps too; 404 `no_plugin` when its
marketplace isn't listed.

#### The Android app

`ui/settings/PluginScreens.kt`, `Screen.Plugins`: Providers and agents › an agent's Settings › Plugins.

### An agent's skills

(`daemon/src/agent-extras.ts`.) Routes: see Routes: agents' skills. Type: `SkillList`.

**Claude Code: four states, per folder.** `enabled`; `name-only`, listed without its description, so it costs almost no context;
`user-invocable-only`, hidden from Claude while `/name` still works; `inactive`, hidden from both. The list is Claude Code's own
`/skills` menu, from a process in that folder (`get_skills_dialog`, marked internal in its protocol, so a later version may
change it; a state it doesn't name reads `enabled`). A change goes through `claude edit-skill-overrides`, into the folder's
`.claude/settings.local.json`. `lockedBy` is passed on as Claude Code says it; the server doesn't refuse a change because of it.

**Codex: on or off, everywhere,** through `skills/list` and `skills/config/write`, into `config.toml`. `directory` isn't looked at.

A skill's own file isn't shown or changed here.

The Android app: `ui/settings/SkillScreens.kt`, `Screen.Skills`: Providers and agents › an agent's Settings › Skills.

### An agent's environment variables

(`daemon/src/agent-env.ts`; the risk: docs/SECURITY-MODEL.md, 20.) Routes: see Routes: agents' environment variables. Type: `EnvList`.

**Claude Code: the `env` table of `settings.json`, in each scope:** user, project (`.claude/settings.json` in the folder), local (`.claude/settings.local.json`). Local beats project beats user, and any of them beats the shell (measured on 2.1.316). A row says where it's from, and `overriddenBy` when another scope wins that name, compared in capitals as Claude Code does. The home folder's project file is the user's own, so it isn't listed twice. Managed settings aren't read, so an organization's value wouldn't show.

**Codex: `shell_environment_policy.set` in `config.toml`.** It reaches the commands Codex runs, not Codex itself or its MCP servers. One scope. Read and written by its app-server: `digest` is its layer's `version`, sent back as `expectedVersion`.

**When it applies, measured.** Claude Code: a new session reads them; one already running (a real one with a stand-in API, its Bash tool) saw a new or changed value at its next command, and **kept a deleted one** until it restarted. Codex: a new process reads them; a running app-server's `command/exec` didn't see the change.

**What leaves.** A value under a secret-named name, or that looks like one, doesn't: `isHidden` is true and there's no `setTo`, or, for a URL, `setTo` with only the secret part masked. A flag's value (`1`, `0`, `true`, `false`, `yes`, `no`, `on`, `off`, in any of their cases) is shown under any name, and a count under a `*_TOKENS` name. A name that itself looks like a secret, or isn't a variable's name, isn't sent (`notShown`).

**A flag** has `isToggle`, and `POST` with `flip: true` swaps it, keeping the form the file has (`1`/`0`, `True`/`False`, a JSON `true`). 409 `not_a_flag` otherwise. The app sends `1` for a name added with no value.

**Guarded names** (`guardOf`): setting or removing one needs `confirmRun`, else 403 `confirm_run`, whose message is the exact change (`PATH: /a → /b`) with secrets masked. **Refused names** can't be set at all, 403 `env_refused`, confirmed or not; they can be removed, and Undo won't put one back. The lists: docs/SECURITY-MODEL.md, 20.

The Android app: `ui/settings/EnvScreens.kt`, `Screen.AgentEnv`: Providers and agents › an agent's Settings › Environment variables.

### JSON mode

(`daemon/src/agent-raw.ts`; the risk and every key's class: docs/SECURITY-MODEL.md, 21.) Routes: see Routes: JSON mode. Type: `RawFile`.

Claude Code's three `settings*.json` files, named by scope (user, project, local). No other file can be asked for, and `~/.claude.json` stays closed. **Not Codex** (409 `not_for_codex`): its `config.toml` has inline tables the TOML reader doesn't look inside, so a secret in one couldn't be masked, and its writer changes one key at a time.

**What leaves.** The file's own text, with `maskText` (`<hidden on the server>`) spliced in by position over: a top-level `env` value the environment list would mask; every value in any other `env` or `headers` table; a string under a secret-named key; a string that looks like a secret, an element of a list whose flag before it says so (`--token`, `across`). A key that looks like a secret becomes `<hidden on the server 1>`, with everything under it. Everything else is byte for byte. A file that doesn't parse sends no text, because nothing could be masked in it: `condition: malformed` with `rowNumber` and `column`.

**On save,** in this order, nothing written unless all pass: it parses (400 `unparsable_text`, "Line 3, column 8: …", never quoting the text) and is one object; `expected` is the file's hash (409 `file_changed`); each placeholder is where a hidden value is stored, and goes back as it (400 `placeholder_unknown`, naming the path; in a list, by index); the change is allowed. Then a single atomic write of what was sent, with the secrets back, keeping everything typed as typed, unknown keys too. Saving exactly what was shown is `altered: false` and leaves the file alone.

**What's allowed.** The old and new documents are compared key by key. A change that would turn on bypass is refused, 403 `raw_refused`, with the key named, confirmed or not; the same key unchanged isn't a change, and moving off one is fine. A change that runs code or widens a permission needs `confirmRun`, else 403 `confirm_run`, whose message lists each path with its new value, secrets kept back. Any key not on the plain list counts, so a key this daemon has never heard of asks.

The Android app: `ui/settings/RawScreens.kt`, `Screen.AgentRaw`, from the List and JSON switch on Claude Code's settings screen. Folding is the app's alone (`data/JsonFold.kt`): what's saved is always the whole text.

### Permission rules

(`daemon/src/agent-rules.ts`, `daemon/src/rule-text.ts`; the risk: docs/SECURITY-MODEL.md, 25.) Routes: `GET /api/engines/rule-lists`, and `PUT /api/engines/preferences` with `policy`. Type: `AgentRules`.

Claude Code's `permissions.allow`, `ask` and `deny` in the user-level `settings.json`, and nothing else of any file. For the rules in effect in one session, project ones included, read-only: "Rules in effect". Codex has no such lists: `canEdit: false`, and how many `*.rules` files are in its rules folder, never what's in them.

**What leaves.** Each rule through `maskedRule`, with a numbered `<hidden on the server 1>` over each secret: what a tool row masks (`Secrets.maskCommand`), plus a URL's parameters and secret-named flags. If the pieces don't line up, the whole rule is one placeholder.

**A change.** `{engine: "claude", expected, userSure?, asTyped?, policy}`, `policy` being one of:

| `policy` | What it does |
|---|---|
| `{operation: "insert", pile, content}` | Trimmed, then put at the end of `pile`. Already there: `altered: false` |
| `{operation: "reword", pile, position, content}` | A placeholder goes back as the secret it stands for. The same rule: `altered: false` |
| `{operation: "delete", pile, position}` | Takes it out; a list left empty stays as `[]` |
| `{operation: "shift", pile, position, toward}` | Takes it out of `pile` and adds it to `toward`, unless `toward` has it |

`pile` and `toward` are `grant`, `confirm_each` or `refuse`. `position` is `RuleRow.position`, which means what the client saw because `expected` is the file's hash. The answer is `SettingChange`, with `field: "permissions.rules"` and `setTo: null`. Only that element's bytes change; the rest is compared afterwards, with the backup, one-step Undo, `{topic:"preferences.changed"}` and log line as for any key. The log says which list and what was done, never the rule.

**What loosens,** decided here: anything added to Allow; any edit; a delete from Ask or Deny; a move from Deny to Ask, or to Allow from either. Without `userSure: true` it's 403 `confirm_needed`, whose message says what it does, naming a broad rule's reach (`broadWords`), and a client shows those words on a plain confirm. Everything else tightens, and asks nothing. Undo is judged the same way, from the two files: `undo.needsConfirm` says so in advance.

| Status | Code | When (nothing is written in any of them) |
|---|---|---|
| 400 | `malformed_request`, `bad_expected` | Not that shape |
| 400 | `rule_unreadable` | Claude Code would skip it, or an edit would repeat a rule in that list. For the first, `asTyped: true` keeps it as typed, and its row then has `issue` |
| 400 | `setting_wrong` | Over 8 KB, or control characters other than a tab or a new line |
| 400 | `masked_value`, `placeholder_unknown` | It has `•••` in it, or a placeholder this rule never gave out |
| 403 | `confirm_needed` | It loosens, without `userSure` |
| 409 | `not_for_codex` | Codex |
| 409 | `file_changed` | The file isn't what `expected` says, also just before the rename; or `position` isn't a rule |
| 409 | `unsupported_shape` | `pile` or `toward` isn't a list in the file |
| 409 | `file_malformed`, `file_is_link`, `file_read_only`, `file_unreadable`, `folder_missing` | As for any key |
| 500 | `write_failed` | The write failed; the file is as it was |

**What's judged** (`judgeRule`): Claude Code's own check, `Tke` in 2.1.317, held to `claude doctor` by `test/rules-e2e.test.ts`. A bad rule in the file is skipped by Claude Code on its own and the rest of the file holds, but a list that isn't a list makes it skip the whole file.

The apps: `sharedui`'s `ui/settings/AgentRulesParts.kt`, framed by `ui/settings/AgentRulesScreen.kt` (`Screen.AgentRules`) on the phone and `desktop/ui/RulesScreen.kt` on the desktop. On a 404 to the GET they say the server needs updating.
### The settings form

(`daemon/src/agent-settings-form.ts`, `agent-settings-classes.ts`; the risk: docs/SECURITY-MODEL.md, 25.) Every one of an agent's user-level settings as rows, generated from the schema shipped in `daemon/src/schemas/`. A new setting needs no client code. Fixtures: `rest-settings-form*`. All three want a paired device. **An older daemon answers 404** to each, and the screen says it's older.

**`GET /api/engines/preferences/all-fields?engine=claude|codex`**

```
FormReply = {
  agent, scope: "user",
  source: { from, licence, fetched, checkedAgainst },
  placeholder: "<hidden on the server>",
  state: "ok" | "missing" | "malformed" | "unreadable",    // malformed: no rows, and nothing of the file
  hash: string | null,                                     // send it back as `expected`
  whyNot: "link" | "read_only" | "no_folder" | "unreadable" | null,   // link, unreadable: no rows. Otherwise rows are shown and nothing can change
  undo: { key, asks: boolean } | null,                     // only for the form's own last change
  hiddenKeys: number,                                      // keys of the file whose names don't go out
  rows: FormRow[],                                         // in the groups' order
}
FormRow = {
  key, group, groupTitle, title, description,              // `permissions.defaultMode` for a part of permissions
  control: "switch" | "pick" | "text" | "number" | "list" | "json" | "link" | "readonly",
  state: "set" | "unset" | "opaque",                       // opaque: there, in a shape that doesn't leave
  value?,                                                  // masked; a secret's place holds `placeholder`
  text?,                                                   // json and readonly rows: value laid out, or where an editor starts
  hidden?: number,                                         // places kept back in value
  default?,                                                // the schema's, when it has one; only ever shown as unset
  of?: { value, label?, asks }[],                          // all a pick offers. Bypass and the like are never here
  rules?: { min, max, above, integer, minLength, maxLength, pattern, minItems, maxItems, unique, itemMinLength },
  asks: "runs" | "loosens" | "reach" | "unknown" | null,   // null for a pick whose `of` says each way
  readOnly?: "managed" | "not_offered" | "shape" | "too_big",
  removable: boolean,
  screen?: "rules" | "mcp" | "plugins" | "env" | "effort", // control is link, and nothing of the value is sent
  notRead?: true,                                          // the checked agent's own check doesn't know this key here
  notInSchema?: true,                                      // in the file, not in the schema: control json for Claude Code, and it asks
  applies?: "new_sessions" | "maybe_new_session" | "next_update" | "new_threads" | "new_threads_unchosen",   // absent: not known
}
```

Enterprise-only keys are left out unless the file has them, then `readonly`. Codex's tables and lists are `readonly`, `opaque`, with no value: the TOML reader can't see inside to mask.

**`PUT /api/engines/preferences/all-fields`** `{ engine, field, setTo | valueJson, expected, sure? }`. `setTo: null` takes the key out. `valueJson` is a JSON editor's text, so its keys stay in the order typed. Answer: `{ success, engine, field, altered, digest, undo }`, and `preferences.changed` is broadcast when it changed.

| Refused | Status | When |
| `confirm_needed` | 403 | It runs code, loosens or changes what's reached, and `sure` isn't `true`. Its message: the key, a blank line, what it does. Never the value |
| `value_not_allowed` | 403 | Not what this offers, or `classify()` calls it refused, nested too. The confirm doesn't help |
| `managed_only`, `own_screen`, `read_only_here`, `key_not_editable` | 403 | Those rows, or a key in neither the schema nor the file |
| `setting_wrong`, `unparsable_text`, `placeholder_unknown` | 400 | Not what the schema takes; not JSON, with its line and column; a mask where nothing's hidden |
| `file_changed`, `file_is_link`, `file_read_only`, `file_malformed`, `unsupported_shape`, `folder_missing` | 409 | As "Agent settings", "Changing one" |
| `models_unavailable` | 409 | Either agent's `model` with no list of its models. Claude Code's `model` is a pick of its own `/model` list, never free text |

A value left as its `maskText` is `altered: false`, and nothing is written.

**`POST /api/engines/preferences/all-fields/revert`** `{ engine, expected, sure? }`. The form's last change, the file back byte for byte, if it's still what that wrote. Judged as a change: `confirm_needed` if putting it back would be; `undo_refused` (409) if it would restore a permissive value, with the backup staying on the server; `nothing_to_undo` for a change the list made. The list's own Undo refuses a form change of a key it has no rule for.

Clients: `data/SettingsForm.kt` (the wire and the logic), `ui/settings/SettingsForm*.kt` in `sharedui` (the rows), `ui/settings/SettingsFormScreen.kt` on the phone (`Screen.AgentForm`), `ui/AgentFormPane.kt` on the desktop.

### Updating an agent

Providers and agents › an agent's Settings › Version, one server at a time. The code: `daemon/src/agent-update.ts`.

**Looking** runs the program's `--version`. **Checking** is on a tap, kept 5 minutes, and once a day by itself (below). It never installs anything. It asks the program how it was installed, keeping only named fields, and what's newest:

| | How it was installed | What's newest |
|---|---|---|
| Claude Code | `claude doctor`'s `Running:`, `Package manager:`, `Auto-updates:` and `Auto-update channel:` lines, in the home folder. If they aren't there, where its file is. | The file `claude update` itself reads, `downloads.claude.ai/claude-code-releases/<channel>`: the daemon fetches it, with no account and no token. It has no way to ask without installing. |
| Codex | `codex doctor --json`: `checks["updates.status"].details["update action"]`. | The same report's `"latest version"`: Codex looks, at npm's registry, Homebrew's API or GitHub by how it was installed. |

**The daily look** is that same check, run by the daemon, so Claude Code's channel is `claude doctor`'s line read each time (a Homebrew install follows its cask).

- **When.** The first is 15 minutes after the daemon starts, never at once. Then every 30 minutes the daemon asks whether one is due: a day since the agent's last daily look began, and since its last check from a tap. Each agent's last daily look is `dailyAt` in `<support>/agent-updates.json`, written before the look starts, so a restart, a restart loop or a crash mid-look doesn't bring one sooner. A clock moved back by more than an hour makes one due rather than waiting out the gap.
- **Which.** Claude Code wherever it's installed. Codex only while it's on for Nebrio (`settings.codex`). Neither while its update is running.
- **At most one request per agent per day** to anything outside: the release file for Claude Code, Codex's own doctor for Codex.
- **A look that finds no newest version** (the release file can't be reached, Codex's doctor doesn't say, a Codex older than `CODEX_MIN`) changes nothing a client sees: the last check stays as it was. The daemon's log gets one line with a word for why (`release_list`, `no_latest`, `not_checkable`, `error`) and nothing the program printed. The next try is the next day: there's no retry.
- **It never updates anything.** The update needs a client's confirm, as before.

**The notice.** `Snapshot.claude.upgrade` and `Snapshot.codex.upgrade` (AgentUpdateNotice) say what the last check found when it's newer than what's installed now: Claude Code's installed version follows its own updates (`installedClaudeVersion`), Codex's is the snapshot's `codex.release`. A check from a tap, the daily look, and an update starting or ending each send `{topic:"claude.changed"}` or `{topic:"codex.changed"}` when the notice changed, and each 30-minute tick sends one when an agent updated itself since. There's no new message and nothing to poll. An older server sends no `upgrade`, and an older app ignores it.

**What the app shows.** Providers and agents shows the notice in that agent's section: `Version 2.1.320 is available.`, then **Update to 2.1.320** where it can update from here, `Updating to 2.1.320…` while it runs, or the command to copy. Update reads `GET /api/engines/release` first (only `--version` runs), then opens the same confirm as the Version section and sends the same `POST /api/engines/release/upgrade {confirmRun: true}`. If that fresh read can't update from here, it opens the agent's Settings, whose Version section says why. The Settings tab has a small dot in the accent while any server's agent has a notice; Settings shows every paired server, so the dot does too.

**What runs, by install.** Only ever `claude update` or `codex update`, with no argument, from the home folder, with the program's own bin folder first on `PATH`, so npm's update reaches the `npm` of the Node it's under. Never `sudo`.

| Install | From the phone | Otherwise |
|---|---|---|
| Claude Code, native | `claude update` | |
| Claude Code, npm global, in a folder this user can write | `claude update`, which runs `npm install -g @anthropic-ai/claude-code@<version>` | `cant_update`, `npm install -g @anthropic-ai/claude-code@latest` |
| Claude Code, npm local | `claude update` | |
| Claude Code, Homebrew | | `brew upgrade claude-code` or `claude-code@latest`, the cask it's in. `claude update` only prints this and exits 0 |
| Claude Code, apt, dnf, apk | | Their upgrade command, as its docs give it: they need root |
| Claude Code, pacman, mise, asdf, another manager, a development build, `DISABLE_UPDATES` | | Says why, no command |
| Claude Code, can't tell | | `claude update`, for a person to read what it says |
| Codex, npm | `codex update`, which runs `npm install -g @openai/codex` | Not writable: `cant_update`, `sudo npm install -g @openai/codex@latest` |
| Codex, bun, pnpm, Vite+, Homebrew, standalone | `codex update`, which runs its own command (standalone: `curl … install.sh \| CODEX_NON_INTERACTIVE=1 sh`) | |
| Codex, "manual or unknown", or a later word | | Says why, and points at its guide |
| Codex older than `CODEX_MIN` | | Neither `doctor` nor `update` runs, as 0.39.0 takes both for a prompt. npm's: `npm install -g @openai/codex@latest` |

**An update** needs `confirmRun`, as a plugin's does: the phone shows what changes and what happens to what's running on a confirm. The server sees only the claim. It needs a check first, so the confirm has something to say. One at a time per program: 409 `upgrade_under_way`, whichever phone asks.

It runs apart from any connection and from the daemon: its own process group, its output to `<support>/agent-updates/<agent>.log` (0600), which is read for `chore.printout` and deleted at the end. So leaving, a dropped connection or the daemon restarting doesn't stop it (the service's `KillMode=process`), and a new daemon finds it by its pid in `<support>/agent-updates.json` and waits. After 15 minutes the group gets SIGTERM, then SIGKILL.

**How it ended is what the version says, read back,** not the updater's words or exit code. `updated`: it moved. `as_before`: it exited 0 and didn't. `broke`: it exited otherwise and didn't move, or the program won't say its version now, or it ran out of time. A move with a bad exit is `updated`, and says so. `sentence` quotes the line that tells most. When it starts and after it ends, `{topic:"claude.changed"}` or `{topic:"codex.changed"}` carries the state and its notice (the version moves too after it), then `{topic:"preferences.changed", engine}`. There's no message of its own: the app asks again every 2.5 s while its page is open and an update is running.

Output goes through `scrubText` (`daemon/src/debug-scrub.ts`), as the debug log does: colours, keys, tokens, URLs past their host and paths go. So does the daemon's log line.

**Older sides.** An older server answers 404 and the app says to update it first; an older app never asks. An older server sends no notice, so there's no dot and no Update on Providers and agents; an older app ignores `upgrade`.

### Claude Code's status

A server's page in Settings, on the phone and the desktop, shows what Claude Code's own `/status` says on that server.
The code:
`daemon/src/claude-status.ts` and `daemon/src/claude-status/`.

**How it's read.** As the usage probe reads `/usage`: Claude Code in a hidden shared terminal in its own folder,
`<tmp>/nebrio-probes-<uid>-<hash>/status-probe` (outside the home and any git work tree, so no project's settings
count there; `daemon/src/probe-place.ts`), never listed as a session, with the flags of any process that isn't a person's session
(`guardArgs` in `mcp-probe.ts`: hooks off, no project server that isn't approved, the user's own `apiKeyHelper` only), the
probe's environment (no auto-update, telemetry or error reports, English) and its own session id. It's 400 columns by 120
rows, so nothing wraps and the whole tab fits. The only text typed is `/status`; the only key pressed is one Esc at the end.
No dialog is answered but the folder-trust question, which the terminal answers itself. The Status tab is taken once it has
been there 2.5 s and not changed for 1.2 s (the diagnostics come a moment after the rows), waiting up to 12 s more while the
MCP row says `pending`. Then Esc, the terminal ended (SIGTERM if it won't go) and the session's transcript deleted, on every
path. **No turn is made, so no usage, and nothing reaches a provider** (proven against the stand-in provider: no
`/v1/messages`). One read at a time: an ask while one runs gets that one.

**When.** Only when asked: a client opening the page (`GET`, kept 5 minutes), Read again (`POST`), and the phone's Home,
which asks each connected server with Claude Code at most once every 30 minutes, so its notice can show (the same `GET`, so
a server reads at most every 5 minutes for it). Nothing reads on a timer.

**What's read.** The Status tab's rows as label and value, a long value carried on under it joined to it, and each `⚠`
item under "System diagnostics". 2.1.327 lists there what's broken in agent, skill, command and style files, keybinding
errors and settings it ignores (at most 10, then `… +N problems`), after the installer's own warnings (which 2.1.326 shows
too). Each problem's `document`: a path when it starts with one; `/name` (a command or skill) told from Claude Code's folder,
`skills/<name>/SKILL.md` then `commands/<a>/<b>.md` for `/a:b`, else null; `Keybindings` is `keybindings.json` and
`User settings` is `settings.json` there. On 2.1.326 and older `problemsShown` is false: the app says problems aren't shown
by that version, never that there are none.

**What's never sent.** The rows about the hidden terminal itself (`Session name`, `Session ID`, `Cloud session ID`,
`Session kind`, `Peer address`, `cwd`, `tmux session`, `Channels`) and who the account is (`Email`, `Organization`,
`Gateway account`): the server sends the account's email to no client anywhere else either, but for the saved accounts' list (Saved accounts), which
shows the email of each account the owner saved. Everything else goes through
`maskText` (`mcp-view.ts`), as tool rows and MCP servers' words do: a key's shape, a URL's password, a secret-named flag.

**What the app shows.** Under the server's card, "Claude Code": **Problems** first, amber, each its file (a long press copies
it) and Claude Code's words, wrapping; or "No problems"; or, on an older Claude Code, that they aren't shown by it. Then the
facts: version, how it's signed in, model, settings in effect, MCP servers, Memory when there is one, and the other rows.
Then "Read a moment ago" and Read again. On the phone, Home shows a notice for a server whose last read has problems; swiped
away, it stays away until the problems change.

**Older sides.** An older server answers 404, and the page says to update it; Home shows nothing. An older app never asks.

### Session menu

The Home card's long-press menu in the Android app. Routes: `POST /api/chats/{chat}/retitle`, `stop`,
`respawn` and `restart`, `DELETE /api/chats/{chat}`, `POST /api/background-jobs/relaunch`.

A session has `runsAsJob` (the job id) when it is a `claude agents` job (settings.claudeAgents). With
that setting the daemon lists every job `claude agents --json --all` shows, finished ones too
(`resting`, on Home rather than History; one blocked on the owner is `your_turn`; one resumed with no prompt,
which that list calls blocked, is `resting`), so Home has every row `claude agents` has but for what was
removed here and a rewind's replaced original. Home also has what that list's screen doesn't: a plain
`claude` in a terminal, a shared terminal's, the daemon's own, Codex's, one a restart cut short. Neither Home nor History lists a `claude -p` or Agent SDK run the server didn't start (`entrypoint` `sdk-cli`, `sdk-ts` or `sdk-py` in its registry entry, else its transcript; none, from an older Claude Code, is listed), and its hooks are answered `{}`, so it asks and notifies nothing (`daemon/src/headless.ts`). `nebrio setup`
turns the setting on while settings.json doesn't say, never over a `false`, and a client turns it on
or off (`POST /api/claude-engine {asJobs}`); the daemon takes it without a restart (each poll reads it).

**Ready for review.** Claude Code 2.1.332's agents view sorts jobs into Ready for review, Needs input, Working
and Completed, and Home groups them in that order. A job is ready for review by Claude Code's own rule
(`daemon/src/pr-review.ts`): not working, failed, stopped or waiting on the owner; not one that wakes itself (a
routine, a self-wake, a scheduled wake, a `/loop` prompt); and one of its pull requests open with a failing
check or changes requested, or still pending or needing review and not approved. The pull requests' statuses
are the ones Claude Code keeps in `<claude dir>/gh-pr-status-cache.json` (it fetches them with `gh`); the daemon reads that file, again when it changes, and never the network. The session
carries `reviewPrCount`, re-read on each registry poll; an older app ignores it.

- **Rename:** Claude Code's `/rename <name>`, typed into its terminal (a `claude agents` job through
  `claude attach`, which wakes a stopped one). Asked for while an approval, a question or a menu is open, it's
  taken at once (`pending: true`) and waits in the session's held line (Held prompts): typed once the prompt is free
  by the held prompts' own rule, however the ask was answered, never into a dialog, and in the order asked among
  held messages. A later rename replaces one still waiting, so only the newest name is typed. While it waits the
  session has `pendingHeading`, and the apps show it with "renames after you answer" on the Home card and under
  Rename in the menu and the session sheet. Kept across a daemon restart in `held.json`, as held prompts are. If the
  session ends first, it goes after their 30 s grace with a notice (`notDelivered.cause: "discarded"`, no drafts: no
  text goes back into a box). Typed but not sent: a `"handed_back"` notice, no drafts.
- **End session:** the Android app offers it while the job works, waits on the owner, or idles with
  `engineBusy`; not for one done or stopped (`false`). An older daemon doesn't send
  `engineBusy`.
- **Restart (`respawn`):** Claude Code updates itself, and a job keeps its binary until then. The
  Android app offers it, asked first, only with `chat.engineOutdated`.
- **Restarting on the newest default** (`daemon/src/follow-default.ts`; owner, 2026-12-21). Claude Code resumes a
  conversation on the model it last used, so after an update that changes the default, a restarted session on Default
  stays on the old one (measured, 2.1.353 to 2.1.354). `GET /api/engines/claude/follow-default` answers
  `{isOn: boolean}` and `PUT` with the same body sets it (400 `setting_wrong` for anything but a boolean): off unless
  turned on, kept as `followDefaultLlm` in `<support>/settings.json`. On, `relaunch`, `reboot` and Restart all move a
  Claude Code session on the subscription that's on Default to what Default is now: the `model` saved in the owner's
  `settings.json` where that's another model, else Claude Code's own. A shared terminal starts with `--model`. A job is
  respawned, the request is answered, and then `/model` is typed into it with "Switch model?" answered Yes, one job
  after another; one with a dialog open or unsent words is tried again for 5 minutes. On Default means: a terminal
  started here without a model, or set back to Default, with no `/model` naming one typed in it since; a job without
  `--model` in its `respawnFlags`, where Claude Code keeps a pick too, and the
  owner's saved `model` when the job was started under one: a name such as `opus` is the newest of its kind at each
  respawn anyway. One that can't be told, such as a session opened
  by hand in a terminal, stays as it is. The next message reads the whole conversation again (no prompt cache). An
  ended session opened again isn't a restart and keeps its model. An older server is 404, and an app then shows no switch.
- **Speech** (`daemon/src/speech.ts`, `daemon/src/speech/`; owner, 2026-12-21 and 2026-12-22). Voice typing read by the
  owner's own server. A recogniser that's already on the machine and speaks the Wyoming protocol (Home Assistant's
  `wyoming-whisper` and the like) is used when it answers; else the server's own is, once it has been fetched.
  `GET /api/speech` answers `{at: "host:port", isReady: boolean, by: "other" | "own" | null, model}`: where it looks for the
  first, `127.0.0.1:10300` unless set, whether either can listen now, and which. `model` is its own:
  `{condition: "absent" | "fetching" | "ready", got, bytes, cannot: string | null, trouble: string | null}`, the bytes
  come and in all (at `got` = `bytes` it's being unpacked), why this server can't have it (a system it isn't made for,
  under 4 GB of memory) and why the last try failed. `PUT /api/speech` with `{at: "host:port" | null}` sets the place (400
  `setting_wrong` for anything else; null is the usual one), kept as `speechAt` in `<support>/settings.json`.
  `PUT /api/speech/model` with `{isWanted: boolean}` fetches its own, or stops that and takes it away, and answers as the
  `GET` does, at once (409 `speech_cannot` with the sentence). It's sherpa-onnx's engine from npm's registry and NVIDIA's
  Parakeet TDT 0.6b v2 from sherpa-onnx's GitHub releases, about 490 MB, 670 MB in `<support>/speech`; each file's
  checksum is in `speech/files.ts`, and one that differs is thrown away. English only. It runs in a process of its own
  (`speech/reader.ts`) that starts with a take and ends 10 minutes after the last, 1 to 2 GB while it runs. The socket is `GET /api/speech/live`, signed in as
  `/api/live` is. The app sends the sound as binary messages (16-bit little-endian, one channel, 16 kHz) and
  `{"topic":"speech.done"}` at the end. The server sends `{"topic":"speech.ready"}` at once,
  `{"topic":"speech.words", firm, tentative}` while the owner talks (`firm` won't change any more), then
  `{"topic":"speech.over", words}` with every word and closes. `{"topic":"speech.failed", cause, message}` ends it:
  `speech_unavailable` (two readings in a row failed) or `occupied` (four are listening already). The sound is
  read twice over. Quick readings, at least 200 ms of new sound apart, take only what was said since the last short
  pause, and are only ever `tentative`. A careful one takes the whole piece at each pause of half a second and puts
  `tentative` right. From 15 s a piece is settled into `firm` at its next pause, by 28 s at its quietest moment. What
  `speech.over` has comes from careful readings alone. Silence from the app for 30 s ends the socket. Neither the
  sound nor the words are logged or written to disk. An older server is 404, and an app then uses its own recognizer.
- **Restart session (`restart`):** so its MCP servers and settings load afresh. A shared terminal
  closes and the same conversation opens in a new one with `claude --resume <id>`: the same id, one
  card, the transcript untouched, its mode (never bypass), the model it was started on and its effort
  kept. Its held prompts wait; an approval it held goes with the old claude, and the agents it ran in
  the background end. A job goes as `respawn`, which the Android app keeps using for jobs, so an older
  server restarts them too.
- **Remove from list (`DELETE`):** takes it off Home, into History. A job's `claude rm`, or, for a session
  that is no job, once it's at rest (`resting`, `over` or `broke`, no agents at work), its shared terminal
  closed first; then `{topic:"chat.changed"}`, ended. Nothing kills a terminal Nebrio doesn't hold: one at rest
  goes to History with that terminal and its claude left running, untouched (`removeLeavesOpen` says a
  server does this; `deleted-sessions.json` keeps `open: true` beside its claude's pid). While that claude
  rests it stays in History, its hooks ignored; a new prompt typed there (its `UserPromptSubmit` hook), or
  Claude Code's registry saying it's `busy` or `waiting` again, brings it back to Home. Either way
  the transcript stays, and `<support>/deleted-sessions.json` (the name is from when it hid a session
  everywhere; lines from then show in History too) keeps it ended after a restart (`deleted.ts`). Late
  hooks about it and the claude on its way out are ignored. A prompt typed into it, `…/pick-up`, or a
  claude started since (`claude --resume`, `--bg`, /resume in the agent view) makes it an
  ordinary session again and takes its line out. A `claude rm` in a terminal goes to History too. **No
  route deletes a transcript or a thread for good.**
- **End session, remove and restart of a job:** the `claude attach` holder ends first.
- **Restart all (`POST /api/background-jobs/relaunch`):** Home shows "N jobs run an older Claude Code" with
  Restart all (asked first: a job at work is interrupted), swiped away until another job falls
  behind.

#### A Codex session

`daemon/src/codex/core.ts`. It takes rename and stop over Codex's app-server, with or without a
terminal. The Android app offers Rename always and Remove from list while it's on Home. It never offers End
session, which would only stop the turn as the working panel's Stop does (owner, 2026-12-07), nor Restart (409
`not_job_mode`, for `respawn` and `restart` alike).

- **Rename:** Codex's `thread/name/set {threadId, name}`, so `codex resume` shows it too.
  `persisted: "codex"`. `persisted: "this_app"`: the name is in `codex-threads.json` only, for a thread Codex
  never wrote down or a Codex that doesn't know the call.
- **End session:** not offered; the `end` route still answers with the `interrupt` route's Stop (the turn ends, the
  queue comes back named).
- **Remove from list:** its shared terminal ends and a running turn is stopped; the thread stays in Codex
  (`codex resume` finds it) and in `codex-threads.json`, and the session is ended, in History. `…/pick-up`
  follows it again (`thread/resume`), with no turn. History lists the threads Nebrio knows, not the
  whole of `codex resume`'s list.
- Codex's `thread/deleted` (a `codex delete` elsewhere) makes the daemon forget the session the same
  way.
- Smart's swipe removes a Completed Codex card as any other, asked first.

#### A job that died

`daemon/src/job-deaths.ts`. Claude Code's job state file (`~/.claude/jobs/<job>/state.json`) ends
`done` (finished), `stopped` (`claude stop`, a signal) or `failed` (died: crash, error exit, process
gone mid-turn, an API error, Claude giving up), with the reason in `detail` (seen in Claude Code
2.1.316). The daemon reads it for each job the list doesn't show `working` or `blocked` (again only
when the file changes) and takes `failed` from either.

- The session has `died: {cause}` while the job is failed; it goes when the job works again.
- `job.died` goes out when a job last seen alive is failed now, once. Each job's last state is kept
  in `<support>/job-states.json`, so a restart of the daemon doesn't repeat an old death and does
  say one that came while it was down; a job first seen already failed says nothing.
- Never for the owner's doing: a job stopped, deleted or restarted through these routes in the last
  minute isn't a death, whatever it ends as; `claude rm` takes it off the list.
- A failed job whose detail ends `; respawning` (Claude Code starts it again) is said only if it's
  still failed a minute later.
- The Android app: a banner, or a notification in Session events (as a session stopping on an
  error: "<name> hit an error", the reason under it, a tap opens it); the Completed card's
  line `Stopped with an error` in red. Nothing in the chat.

### A session's model

`Session.llm` is the model the session is using now. It is kept up to date for every client (the
chip, the usage strip):

- **Every reply:** the model named on the main agent's most recent reply. If the session began with
  an alias (`opus`), the real id it runs (`claude-opus-5-5`) takes the alias's place. Clients
  abbreviate ids on chips.
- **A /model in the terminal,** once run, is picked up at once, from two places. One is its output
  ("Set model to Sonnet 5.5 (claude-sonnet-5-5)"). The other is the status line, which Claude Code
  repaints immediately (`model.id`, polled every 3 s); it is used when the value changes and is more
  recent than the transcript's last word. The `[1m]` from the status line is kept: replies never
  carry it, and a model with it and the same model without it count as one model.
- Each change is sent as a `chat.changed` message.

**Switching it:** `POST /api/chats/{chat}/llm`. To change provider instead, move the session
(`…/backend`). The new model appears on the session straight away (the option's id, when known) and
is broadcast. What happens next depends on the kind of session:

- **A shared terminal:** `/model <value>` (for example `/model default`) is typed in the same way as
  a prompt. Claude Code takes it even mid-work and applies it from its next request. This gives
  `takesEffect: "following_round"` if the session is working or starting, and `"immediately"`
  otherwise. If it can't be typed, the answer is 409 `occupied`, with `obstacle` one of
  `permit_open` (an approval is open), `dialog_open` (a dialog or menu), `unsent_text` (unsent text,
  returned in `unsentText`), `still_launching` or `tty_occupied`.
- **A `claude agents` job** (`runsAsJob`), a stopped or finished one too: through
  `claude attach <job>`, as the effort route does (it wakes a stopped job), then `/model` typed as
  above. Never typed into an attach holder that shows another job or the agent list
  (`attachDrifted`): a fresh attach takes over, and one that shows another session too, or an attach
  that doesn't open, is 409 `occupied` with `obstacle: "tty_occupied"`, nothing typed and nothing
  recorded (the session keeps the model it had). The Android app offers the model picker for such a
  job, as the mode and effort ones.
- **A session the daemon runs (Agent SDK):** the next query uses the new model
  (`takesEffect: "following_round"` during a turn, otherwise `"immediately"`).
- **A terminal Nebrio doesn't hold:** 409 `tty_llm`.
- **An ended session:** it resumes on that model (`takesEffect: "following_round"`). For a session
  the daemon didn't start, the model is held in memory until it resumes. A `claude agents` job is
  the exception: it goes via `claude attach` (above), as its resume would.

Off the subscription a session costs money, so switching requires `okToPay: true` (without it, 409
`paid_needs_ok`). A free model (price 0) is the exception.

**The default model stays** (`daemon/src/keep-default.ts`). Claude Code's interactive `/model` saves
its pick as `model` in
the user `settings.json`. Around each `/model` this route types (a shared terminal, a job's attach),
the daemon notes that `model`, present or absent, and once Claude Code has saved the pick (up to 20 s
after), writes the noted value back, absent as absent. The running session keeps its pick (Claude
Code doesn't load the file's `model` into it) and a new session starts on the noted one. Left alone:
a `model` that's neither the noted value nor a pick in flight, and any change of `model` through
Agent settings in between. Two switches close together share the first one's noted value. Nothing on
the wire changes: the answer comes once a save already made has been put back. A `/model` typed in a
terminal, or sent as a message, saves as Claude Code does.

**Claude Code asks first** ("Switch model?"; `daemon/src/model-confirm.ts`). After `/model`, Claude
Code 2.1.321 shows its own dialog when the conversation's prompt cache may still be warm (a reply
within the cache's lifetime, output since the owner last agreed, a model other than the last
reply's), and when a PreModelSwitch hook asks: "Your next response will be slower and use more
tokens … Switching to Opus 5.5 means the full history gets re-read", with "1. Yes, switch to Opus
5.5" and "2. No, go back" (Enter or 1 is Yes; 2, Esc, or ↓ then Enter is No). Its menu reader
doesn't read it as a menu: it draws no footer and no light rule above it. So, on a shared terminal
and on a `claude agents` job's attach alike:

- After typing `/model`, the daemon watches the screen for it (1.5 s at most, less once Claude
  Code's answer line is under the command). None: as above.
- It shows and `okToSwitch` isn't set: answered "No, go back" at once (arrows to it, checked,
  then Enter), so the terminal is never left waiting, read again until it has closed, nothing
  recorded, and 409 `confirm_switch` with `heading` ("Switch model?") and `caution` (its paragraphs,
  wrapped lines joined) read off the screen. `sentence` carries the same words for a client that
  doesn't know the code.
- It shows and `okToSwitch: true`: answered Yes, and only once it has closed is the model
  recorded and the answer 200. No dialog this time (the cache went cold): as above.
- It didn't close: 409 `occupied` with `obstacle: "dialog_open"`; someone at the computer answered first:
  `obstacle: "tty_occupied"`; Yes didn't take: `obstacle: "tty_occupied"`. Nothing recorded in each.
- While the daemon answers it, the menu watch leaves the terminal alone (`menusQuiet`).
- **The clients:** the session's model picker stays open for the answer and shows `heading` and
  `caution` over its list, wrapped, with Switch (the same request with `okToSwitch: true`) and
  Keep (nothing more is sent; the picker closes). A client from before the code shows `sentence` as
  any refusal.

### A session's effort

Claude Code's reasoning effort: `low`, `medium`, `high`, `xhigh` or `max` (`claude --help` of
2.1.314). Codex's is its models' own and goes with `…/llm` (see Codex).

- **Starting with one:** `NewSession.depth`. A shared terminal and a `claude agents` job get
  `--effort <level>`; a session the daemon runs passes it as the Agent SDK's `effort` with every
  query. None: nothing is passed, Claude Code's own default. Anything else is 400 `depth_unknown`,
  before anything starts.
- **The Android app** remembers the last one started with, as it does the model. It offers an effort
  on the Claude subscription only (`backendRef` null or `anthropic`): none is sent for OpenRouter or
  a custom provider, and their sessions' sheet has no Effort row.
- **Resuming:** a shared terminal started again on a conversation (`--resume`, or `--session-id` for
  one never written down) gets `--effort` with the effort it last had (`Session.depth`, else what
  it was started with or set to), on the subscription only; none known, none passed. An ended
  terminal session the daemon goes on with itself (no shared terminals) keeps that effort for the
  SDK's `effort`, which goes with every query, resumes included.
- **`Session.depth`** is what Claude Code's status line last said (`effort.level`, read every 3 s
  with the model; it reports the default too, and a /effort typed in the terminal), else what the
  session was started with or last set to from a client. A status line written before a client's
  last change doesn't take it back. Null until one is known, and for Codex.

**Changing it:** `POST /api/chats/{chat}/depth`. The session shows it at once, then:

- **A shared terminal:** `/effort <level>` is typed into it as `/model` is (see A session's model):
  `takesEffect: "following_round"` while it is working or starting, else `"immediately"`; the same 409 `occupied` reasons.
- **Claude Code asks first** ("Change effort level?", the same dialog as "Switch model?", handled the
  same way: see A session's model, "Claude Code asks first"). Claude Code 2.1.321 shows it after
  `/effort` while the prompt cache may be warm, only on a model whose effort isn't per turn: measured
  against the fake provider, Opus 4.6 and Sonnet 4.6 ask, Opus 5.5, Sonnet 5.5 and Haiku 5.5 change at
  once. Its words: "Change effort level?", "Your next response will be slower and use more tokens",
  "This conversation is cached for the current effort level. Switching to low means the full history
  gets re-read.", with "1. Yes, switch to low" and "2. No, go back" (the level as typed, lower case).
  Unconfirmed, it's answered "No, go back" (Claude Code then says "Kept effort level as high"),
  nothing is recorded, and 409 `confirm_switch` carries `heading` and `caution`; with `okToSwitch:
  true` it's answered Yes and only then recorded. The same `busy` reasons when it stays up, is
  answered at the computer first, or doesn't take Yes. A shared terminal and a `claude agents` job alike.
- **The clients:** the session sheet's effort picker and the "/" list's `/effort` helper stay open for
  the answer and show `heading` and `caution`, wrapped, with Switch (the same request with
  `okToSwitch: true`) and Keep (nothing more is sent). A client from before the code shows
  `sentence`, which carries Claude Code's words, as any refusal.
- **A `claude agents` job** (`runsAsJob`): through `claude attach <job>`, as the mode route does (a
  stopped job wakes); never typed into an attach holder that shows another job or the agent list
  (`attachDrifted`): a fresh attach takes over, and one that shows another session too is 409 `occupied`
  with `obstacle: "tty_occupied"`, nothing typed.
- **A session the daemon runs:** its next query takes it (`takesEffect: "following_round"` while a turn runs,
  else `"immediately"`).
- **A terminal Nebrio doesn't hold:** 409 `tty_depth`.
- **An ended session:** 409 `not_open`.

There is no way back to "default" from here: the Android app offers the five levels.
### Account

Whether Claude is able to reply on this server and, if not, why: a usage limit, credit used up,
signed out, the plan ended or a hold. Code: `daemon/src/account/` (wired in via
`daemon/src/account.ts`); the classifier: `daemon/src/blockers/` (wired in via
`daemon/src/blockers.ts`). Type: `Account`.

#### Where it comes from

When an API call fails, Claude Code logs the error in the transcript as if it were its own reply
(`message.model` `"<synthetic>"`, `isApiErrorMessage: true`). The entry carries `error`, `apiError`,
`apiErrorStatus` and, for a quota, `apiErrorParams.rate_limit_info` (`status`, `resetsAt` in
seconds, `rateLimitType`, `overageStatus`, `overageResetsAt`, `overageDisabledReason`,
`isUsingOverage`).

The daemon reads:

- those entries (where a subagent's entries are left in the main transcript, they only inform the
  account);
- the StopFailure hook, immediately, before the line reaches the transcript;
- from the SDK: the assistant's `error`, a `rate_limit_event` with `status: "rejected"`, a `result`
  with `terminal_reason: "blocking_limit"` or with an `api_error_status` of 401, 402, 403 or 429,
  and `auth_status.error`;
- Claude Code's limit notices (below);
- in a shared terminal, the dialog "Your Claude Code trial has ended."
- checks.

The kind of problem is decided from the fields, because Claude Code's wording differs between the
terminal and the SDK, and from one version to the next. The text itself is displayed, and is parsed
only when there is nothing else: the StopFailure hook lacks `rate_limit_info`, so its "resets 2am
(Europe/Moscow)" is parsed.

#### What each says

| Claude Code says | Built-in provider: the account, and the session's `heldUp` | Another provider |
|---|---|---|
| `rate_limit` with `apiError: "usage_limit_reached"`, or `rate_limit_info.status: "rejected"`, or a quota line ("You've hit your session limit · resets 2am (Europe/Moscow)") | `capped`; `cap_hit.bucket` from `rateLimitType` (`short_window`, `weekly_window`; `seven_day_opus`, `_sonnet`, `_overage_included` → `model`; `overage` → `prepaid`), `refillTime` from `refillTime` (else the line's "resets …"); blocked `cap_hit` (`model` for a model's limit) | `status: "capped"` (until its `refillTime` or the line's "resets …", else 3 hours), blocked `backend` |
| the same with `overageDisabledReason: "out_of_credits"`, or "You're out of usage credits" (even while it ran on credits) | `credit_out` (`credit_spent`), window `prepaid`; blocked `credit_out` | |
| the same with a spend cap (`org_level_disabled_until`, `org_spend_cap_reached`, "…spend limit") | `credit_out` (`spend_limit`) | |
| the same with `isUsingOverage`, while the credits take it (`overageStatus` `allowed` or `allowed_warning`, or none) | `capped` with `onCredits`; not blocked | |
| `model_requires_usage_credits`, `long_context_credits_required`, "Fable 5 requires usage credits." | unchanged; blocked `model` | |
| a 429 marked transient, "…(not your usage limit)", or one naming no quota | unchanged; a `alert` notice (Claude Code retries) | |
| `authentication_failed` ("Please run /login · API Error: 403 …", "Not logged in", "Login expired", "OAuth token revoked", "Failed to authenticate…") | `signed_out`: `lapsed`, `withdrawn`, `signed_out`, else `turned_down` (the plan may have ended); a check; blocked `signed_out` | `standing: "key_refused"`, blocked `backend` |
| `oauth_org_not_allowed` | `plan_absent` (`org_blocked`); a check | `key_refused` |
| `account_on_hold` | `paused_now` (its text keeps the appeal link); blocked `paused_now` | |
| "Claude Opus is not available with the Claude Pro plan…" | unchanged; blocked `model`; a check (the plan) | |
| `billing_error`, "Credit balance is too low" | `credit_out` (`prepaid_credit`); blocked `credit_out` | `standing: "credit_out"` |
| a 402, "Insufficient credits" | | `standing: "credit_out"` |
| OpenRouter's `limit_source` in the body: `openrouter_credits`; `openrouter_key_limit`, `openrouter_guardrail_budget` or `openrouter_workspace_budget` (402 or 403); `openrouter_in_flight_budget` | | `credit_out`; `credit_out` with `spendCap` (never `key_refused`); `capped` for a minute (or its retry-after) |
| a 429 from another provider | | `capped`, `refillTime` from `rate_limit_info.resetsAt`, else `X-RateLimit-Reset` in the body (OpenRouter puts its headers there; ms or s), else "retry after N" or "try again in N seconds\|minutes\|hours", else null |
| the old "Claude AI usage limit reached\|<epoch>" | `capped`, `short_window` | |
| `server_error`, `overloaded`, the network, anything else | unchanged: an `error` notice (`overloaded`: `alert`) | `overloaded`, a 5xx, a connection error: `standing: "unreachable_now"` (ends with a reply, an edit, or after 10 minutes), blocked `backend`; anything else: a notice |

#### Limit notices

These are `system` entries of subtype `informational` at level `notice`, plus the warnings Claude
Code prints when it gives up carrying on. Only the limit lines among them are shown, as notices,
with the endings that only make sense in a terminal removed: " · esc to cancel",
" · /rate-limit-options to re-arm", " (/rate-limit-options to …)", " · press enter to continue" and
" · send a prompt to continue".

| Line | Effect |
|---|---|
| "Usage limit reached[ again] · continuing automatically at 2am" (also "Continuing automatically …" and /rate-limit-options' "Claude Code will continue automatically at 2am.") | Sets `cap.wakeTime` to that time (or else to `refillTime`) and sets the session's resume. |
| "Automatic continue cancelled · …", "… was turned off", "… stopped …" | Sets both `cap.wakeTime` and the session's resume to null. |
| "Usage limit has reset · press enter to continue", "Automatic continue did not run …" | The session's resume becomes ready. |
| "Usage limit reset · continuing automatically" (or "… available again · continuing now") | The limit is over. |

See Auto-continue.

#### Episodes

- An episode is one state, one window and one reset; resets within 2 minutes of each other count as
  one. However many sessions hit the same limit, a single `{topic:"identity.changed"}` goes out,
  holding the first session's `beganTime`, `chatRef` and text. The other sessions only add what it
  lacked (the reset).
- A different state or window opens a new episode with a fresh `beganTime`. Clients send one
  notification per `beganTime`.
- Signing out during a limit leaves the limit underneath. On signing back in, the limit returns with
  its `beganTime` unchanged (so there is no second notification), provided its reset hasn't passed.
- Episodes are stored in `<support>/account.json` (0600), so they survive a restart.
- Information that is out of date is ignored. That covers a limit whose reset has passed; an error
  from before the account last succeeded (a sign-in, or a reply to a request sent after the error);
  and a sign-in or plan error that only came to light more than 30 minutes after it happened (a
  history opened late), which a check settles instead.
- Nor does history a session inherited, though it still appears in the chat: a fork's copy of its
  parent's lines (Claude Code marks them `forkedFrom`, and the parent's reading already informed the
  account), or a session's lines from before it switched provider (these are interpreted as the
  provider it was on then).

#### Clearing

The account clears on:

- the built-in provider genuinely replying to a request that was sent once the episode had begun.
  When the limit belongs to one model, only that model's reply can clear it. A limit Claude is
  running past on usage credits (`onCredits`) never clears through replies, since replies are
  exactly what the credits pay for;
- "Login successful" (/login), which ends a sign-out;
- the "Usage limit reset" notice;
- the reset time going by (checked every 30 s). A limit for which Claude Code gave no reset lasts 6
  hours at most.
- a check (below).

A provider's status clears on a reply from that provider, or when the provider is edited or deleted.
In addition, `capped` ends at its reset, or 3 hours after it started if there is no reset;
`unreachable_now` ends after 10 minutes; `credit_out` ends once the balance shows credit; and
`key_refused` ends once a balance read succeeds (see Providers).

#### Sessions

An API error that halts a session sets the session's `heldUp` and leaves it `resting` rather than
`broke`. This holds for SDK sessions too: there is no failed result row. Since the error arrives as
a `heads_up` with `holdup` and never as an `assistant` event, `latestWords` still holds Claude's own
words.

`heldUp` is removed by a genuine reply in that session, or as soon as it stops being true: when its
reset has gone by; when the account or provider works again; for a 5-hour or weekly limit, when a
later request on the account has succeeded; or, for a limit or credit, when the account has been ok
since the moment that stopped the session (its reset, or "Usage limit reset").

#### Usage

When a request is rejected for the 5-hour or weekly window, that window is set to full
(`percentUsed: 100`) and given the rejection's reset. No status line from the same window can lower
it again, and after a restart it is restored from `account.json`. In the states `signed_out`,
`plan_absent` and `paused_now`, `Usage.comesFrom` is `"outdated"` and the last known numbers are
kept.

#### The check

The check runs `claude auth status --json` (10 s limit) and reads only `loggedIn`, `authMethod`,
`apiProvider`, `subscriptionType` and `accessLapseTime`. The email address and organisation it
prints as well are never stored, logged or sent.

A check is triggered by the daemon starting, by a sign-in or plan error, by a sign-in (made here, or
with /login in a terminal) and by `POST /api/identity/verify`. One also runs after a 30-minute
stretch in which the status line has carried no limits from any built-in-provider session that wrote
one recently. While the account is neither ok nor limited, the check repeats every 30 minutes. In
any state, one runs once a day has gone by since the last check started, and one runs once after
`accessLapseTime` has passed, unless a check has started since. The last two are decided on the
account's 30-second tick, without a timer of their own.

#### When the sign-in ends

`Account.accessLapseTime`: Claude Code 2.1.318 added the date a stored claude.ai sign-in ends to
`claude auth status --json` (`accessLapseTime`, an ISO date in UTC, or `null`). Its code takes it from
the stored refresh token's end, only for a claude.ai sign-in to Anthropic's own API, and says the
sign-in may end up to 3 days before it ("ends between <date − 3 days> and <date>"); renewing the token
doesn't move it, signing in again does. Each check sets it: the date when signed in with
`authMethod` `claude.ai` and a first-party `apiProvider`, else `null`; a check that fails keeps it.
Kept in `account.json` and through a limit or a sign-out an API error reported; a check that finds
it signed out clears it. A different date is a different `Account`, so `{topic:"identity.changed"}` goes out.
Only the date reaches a client, never the token. Clients show it in Settings, and on Home within 10
days of it (Claude Code's own warning window), amber in the last 2.

- Signed out: `signed_out` (`signed_out`).
- Signed in with Claude but without a plan, when there was reason to look (a refused login, a
  sign-in a moment ago): `plan_absent` (`over`).
- Signed in, with a plan: `tier` is filled in. This ends a sign-out or a missing plan that a check
  found, or any state after a sign-in Claude Code reported ("Login successful"). It doesn't end one
  reported by an API error: the check only reads the token on the server, the API may still reject
  it, and a failed sign-in leaves the token in place.

`tier` is also filled in from the SDK's `accountInfo()`, from the process that the "/" list
launches.

#### Signing in again

`POST /api/identity/signin` runs `claude auth login` in a dedicated holder, with
`signinFlow.condition` `still_launching`. The holder is not a session; it is 500 columns wide so the
address stays on one line, and `nb ls` shows it. `signinWay` picks the kind of sign-in:
`plan_signin` uses `--claudeai` and `console` uses `--console`, which is the command's own flag for
API billing (from its `--help`, Claude Code 2.1.317). Both end at the same plain prompt, but each at
its own page (claude.com and platform.claude.com, 2.1.317). A third-party platform (Bedrock, Vertex,
Foundry) has no flag: use a provider, or a terminal.

`anew: true` is for signing in while signed in, as a /login is, to change account. The account being
fine then says nothing about this sign-in, so it isn't what ends it: a refused code starts it over
as below, and a code turned away or the time running out is `broke`, as when signed out.

**The address.** It is read from the sign-in screen into `signinFlow.link` (an `https://` link on
claude.ai, claude.com or anthropic.com, reassembled if it wraps), and the state becomes
`code_awaited`. Every sign-in has a distinct address (its `state` and PKCE challenge). The first
complete address, including its `state`, is kept. Just two kinds of later reading can replace it:
one that extends it, and one for a new sign-in, taken from an address that runs to the end of its
line the way Claude Code prints it. A new sign-in here means a `state` that is not a prefix of the
shown one, nor the shown one a prefix of it. A truncated reading never replaces it, since opening a
window on the holder narrows the screen. With `place: "computer"`, once the address is read it is
also opened in a terminal window on the server, as `POST /api/chats/{chat}/show-window` does.

**The code.** The client opens the page, and the page displays a code (`<code>#<state>`).
`POST /api/identity/signin/passcode` checks that it is a code and that it belongs to this page: a
code ending in a different sign-in's `state` gets 400 `passcode_wrong`, because Claude Code would
abort the sign-in on it. Next, the code prompt ("Paste code here if prompted >") is given at most
8 s to show up. Once it has, the code is compared with the address on that same screen and then
entered there as raw keystrokes followed by Enter; this differs from the way prompts are typed, and
the code is never logged. The state becomes `wrapping_up`. While Claude Code is checking the code, a
further code gets 409 `unprepared`.

**Claude Code's own /login.** The interactive one a session's terminal shows when /login is typed
there, or on a first run. As read from Claude Code 2.1.317 (`daemon/test/fixtures/login-screens/`):
"Select login method:" with three numbered options, for the Console a second menu ("How do you want
to sign in?"), then the address and "Paste code here if prompted >", which has no ❯ and so is no
menu. A first run has the same screens with no dialog round them and no footer, after a theme picker,
and Esc does nothing on them; in /login's dialog Esc ends it from any step ("Login interrupted").
While any of them shows, the session has `loginScreen: true`, read with the menus (`watchMenus`), with
`dialog` still set on the menu steps. The phone doesn't type a /login: it goes to `POST
/api/identity/signin` instead. `POST /api/chats/{chat}/halt` is the Esc that closes this screen.

**The answer.** Instead of the interactive /login screen, `claude auth login` shows a plain one-line
prompt, and it has no error page (Claude Code 2.1.300; the same prompt on 2.1.317 and 2.1.322).
While that prompt waits, the terminal's echo is off (raw mode; measured on 2.1.319, 2.1.321 and
2.1.322). A typed code therefore can't be seen, and the reply shows up on the prompt's own line,
after it (`Paste code here if prompted > Login successful.`;
`daemon/test/fixtures/login-screens/auth-login-*.txt`). The reply is read from the prompt's line
after its `>`, taking only words that contain a space (where a terminal does echo, what's there is
the code), and from the lines underneath:

- A code missing one of its two halves gives "Invalid code…", and the prompt waits for a new one
  (the state becomes `code_awaited`, with `trouble`).
- A code Anthropic's server rejects ends the command ("Login failed: …", exit 1).
- So does a request that never got an answer, in the same words: measured on 2.1.322 and 2.1.323
  against a stand-in server on loopback, `Login failed: getaddrinfo EAI_AGAIN platform.claude.com`, `…
  connect ECONNREFUSED …`, `… proxy refused the connection`, `… socket hang up`, `… Request failed with
  status code 500`, `… timeout of 30000ms exceeded`. The daemon reads every one as a refused code and
  starts over. Where the server takes the request and never answers, the words show after 30 seconds
  but the command doesn't exit (2.1.322 and 2.1.323 alike, still running after 150 s), so the sign-in
  waits for its own time limit. 2.1.323's better sign-in errors are in the interactive /login only
  ("OAuth error: Couldn't get an answer from the sign-in service (timed out). …", "… (HTTP 500). Try
  again in a moment."), whose words the daemon doesn't read.
- Even a correct code can lead to exit 1 without any "Login failed". This happens when the account
  may not sign in, because of a hold or an organisation's policy.
- The command's reply is read underneath its prompt, on its final screen (carried by the holder's
  `exit`), including after a code the owner pasted into a terminal window by hand.
- Only "Login successful." counts as signed in. The exit code alone matters only when the screen is
  unknown: a command ended by a signal, by Ctrl-C or by running out of time also exits with 0.

**What follows.**

- Nothing changes after a rejected code ("Login failed", or, after a code the daemon typed, a failed
  exit with nothing readable), so the daemon runs no check. Unless the account starts working again
  in the meantime (a /login in a terminal, a reply), the daemon immediately begins a new sign-in in
  a new holder at a new address: `launching`, then `code_awaited`, with a `trouble` telling the
  person to open the page again, since the old page's codes are used up. It does this at most three
  times in a row; a fourth rejected code ends it.
- If the daemon entered the code and the reply is something else again, the state becomes `broke`
  and `trouble` holds what Claude Code printed. There is no retry, since a fresh attempt would fail
  identically.
- Otherwise, a check runs when the holder exits. It ends a sign-out that the API reported only after
  "Login successful". No longer signed out: `signinFlow: null`. Still signed out: `broke`, with
  `trouble`.
- Once 10 minutes pass, the holder is ended (`broke`, timed out); each new sign-in starts those 10
  minutes again. Calling `DELETE` also ends it (`signinFlow: null`). When the daemon starts, it ends
  any holder left running from before it restarted.

**The log.** Each step of a sign-in is a line in `daemon.log`, by the holder's id and words of the
daemon's own, never the address, the code, a `state`, a token or what Claude Code printed:
`sign-in started`, `sign-in address shown` (`for a new sign-in`), `sign-in code turned away (<why>)`
(`not running`, `not a code`, `not whole`, `another sign-in`, `already on its way`, `prompt not
shown`, `not answering`), `sign-in code typed`, `sign-in code not accepted, the prompt waits for
another`, `sign-in ended: <id> exit <code>, answer <signed in|login failed|other words|none>, code
typed <yes|no>, timed out <yes|no>`, `sign-in check after it: account <state> <reason>`, then
`sign-in finished`, `sign-in started again after a refused code`, or `sign-in failed: <id> exit
<code> (<why>)`; `sign-in timed out` and `sign-in cancelled` as they happen.

#### Another provider

`POST /api/chats/{chat}/backend`:

- An SDK session switches with its next prompt, and its model reverts to the provider's default.
- An idle shared terminal started from a client restarts on the same conversation (`--resume`) with
  the new provider's environment, since Claude Code only reads that at start. The session is not
  treated as ending when the old claude ends. Until 15 s after the new claude starts, SessionEnd
  hooks (which SIGHUP triggers) are ignored, and so, by pid when that is known, is the old claude's
  registry entry. Background agents it was running end with it. If the new claude fails to start,
  the session is `over`.
- Sessions begun from a server-side terminal, or currently open in one not held by Nebrio: the
  move creates a fork (`branchedOff: true`), and the fork is what to use from then on. On servers
  without shared terminals, an SDK session is forked when its first prompt arrives.
- An ended session resumes on the new provider.

The session's `heldUp` is cleared. A resumed session stays on the provider its record names. A
session stopped by a limit can move even while its terminal shows Claude Code's limit dialog. It is
still `occupied` while an approval or any other dialog is open, and while a move has not yet
finished, which lasts until 15 s after the new claude starts.

### Saved accounts

Owner, 2026-12-20: "add the ability to add multiple accounts to Claude Code and Codex and switch between them … add as many as you
want, then there's one main, and you can switch between them". Of three ways offered (a token for each session, a folder for each
account, or swapping the live sign-in in place) the owner chose the last. The code: `daemon/src/logins/` (`core.ts`, `engines.ts`,
`book.ts`, `route.ts`), the command `daemon/src/cli/accounts.ts`; the apps' part is Settings › Claude Code › Accounts. Everything but
the sign-in (history, settings, plugins, MCP servers, projects) stays shared, since only the sign-in changes.

**What it does.** For each agent the server keeps as many saved accounts as the owner adds, each under a name the owner gives, one of them
main. *Save* keeps the sign-in that is live now under a name (the owner signs in to another account the usual way, then saves that
too). *Switch* makes a saved account the agent's live sign-in on this server. *Rename*, *Make main* and *Remove* work on the saved
list only. Where they're kept: `<support>/logins/<agent>/<id>.json`, one file for each account holding its sign-in's files whole, and
`main.json`; the folders 0700, the files 0600, read by the server's own code only. A sign-in is never sent to an app, never put in a
view, an error or a log: the log says "accounts: saved claude <id>", with no name, email or word of a sign-in.

**Which one is live.** Told from the sign-in's own account, never from what was last switched to. For Claude Code: `oauthAccount.accountUuid`
in its config file; for Codex: the account and user in `auth.json` and its id token's claims, or, for an API key, a hash of the key. A
sign-in done outside Nebrio shows as **not saved yet** (`live.state: "unsaved"`, with its email), with Save current as…. When the
files don't say whose the sign-in is (`unknown`), it can't be saved, and it is never replaced.

**A switch**, one at a time on the server, in this order:
1. Everything that can refuse does, before a file is touched: not available here, the account isn't there, the live sign-in isn't saved or
   can't be told (both refused: it would be lost), or the config file isn't JSON.
2. The server asks (403 `confirm_needed`, nothing written) with its own words: from which account to which, **how many sessions of the agent run
   now**, and that **a switch changes the account of every running session of that agent on this server the next time it renews its sign-in or starts
   again; none is stopped or restarted**. The apps show those words and send `sure: true` only on a yes (as in risks 18 to 22, the confirm is the client's own card).
3. The live sign-in is saved back into the slot of the account it belongs to: it may have been renewed since it was saved, and a copy that is never
   refreshed goes stale. A renewal made between two switches is kept this way. If that can't be written, nothing else is.
4. Claude Code's lock files in its config folder (`.oauth_refresh.lock`, `.storage-write.lock`) are looked at: one touched in the last 30 seconds means
   a renewal is under way, which is waited for up to 3 seconds and then refused (`renewing`). The live files are read again, and if they changed
   since step 3 it is redone (up to 5 times).
5. The chosen sign-in is written into the live place, each file by a temporary file in its own folder and a rename, **with the file's own
   permissions** (a new file: 0600), through a link to the file it names. Claude Code: the credentials file whole, then only the `oauthAccount` key of
   its config file (read, changed, written whole: the file also holds the owner's MCP servers and projects, and Claude Code rewrites it often,
   so what's read back is compared and a change over a write of Claude Code's is made again). If the second write fails the first is put back.
6. The live sign-in is read again: it must be the chosen account's. If not, the one that was live is written back and the switch is refused (`not_verified`).

If anything fails, the live sign-in is left as it was; the answers say so. Switching to the account that is already live changes nothing but keeps
its renewal (`did: "already"`). **Remove** refuses the live account and the main one while others are saved; the first account saved is made main, and
**Switch to main** is `{main: true}`.

**Running sessions.** Nothing is stopped or restarted. Whether a running Claude Code or Codex notices a changed sign-in file without a restart
isn't checked (below), so the words promise only "the next time it renews its sign-in or starts again". Isolated sessions use their own token
(`CLAUDE_CODE_OAUTH_TOKEN` from a 0600 file) and aren't touched by a switch, nor counted as running.

**On a Mac.** Claude Code is recalled to keep its sign-in in the macOS keychain (a "Claude Code-…" item), not in a file; Nebrio doesn't swap
the keychain (nothing here could check that on a real Mac), so on a Mac **Claude Code's accounts refuse with a reason** (`available: false`, 409
`unavailable`), and Codex's, which are a file, work. Also refused: a Claude Code with `.credentials.json.sealed` or `.credentials.json.overflow` beside
the credentials file, or with `CLAUDE_CODE_OAUTH_TOKEN` in the server's environment (a saved sign-in wouldn't replace it); a Codex whose
top-level `cli_auth_credentials_store` is `keyring` or `auto`.

**What was checked, and what wasn't** (Claude Code 2.1.353 on Linux, in a throwaway home with made-up tokens, every other request sent to a dead proxy; nothing of
the real `~/.claude`, `~/.claude.json` or `~/.codex` was read or written):
- *Checked.* Claude Code reads its sign-in from `<config dir>/.credentials.json`, the config dir being `CLAUDE_CONFIG_DIR` or `~/.claude`: a file
  `{"claudeAiOauth": {accessToken, refreshToken, expiresAt, scopes, subscriptionType}}` made `claude auth status --json` say signed in with `claude.ai`,
  `subscriptionType` and `storedClaudeAiLogin: true`, and the file was not rewritten. The account (email, organization) comes from `oauthAccount`
  in the config file, which is `<CLAUDE_CONFIG_DIR>/.claude.json` when that variable is set (with it set, the account in `~/.claude.json` was ignored) and
  `~/.claude.json` when not (as `claudeConfigFile` has it for the MCP servers). Even `claude auth status` rewrites that file (it added `firstStartTime`,
  `machineID` and the like and a copy in `<config dir>/backups/`), keeping the file's mode, so it can't be replaced as a whole.
- *Not checked.* **What a renewal rewrites**: an expired fake access token with a fake refresh token made no request to a local stand-in of the OAuth
  server (the variables `USE_LOCAL_OAUTH` and `CLAUDE_LOCAL_OAUTH_*` are in the binary's strings; they didn't redirect it, or `-p` didn't try),
  so a renewal was never seen. It is taken to rewrite the credentials file (the tokens and expiry are nowhere else); the save-back copies the whole
  file, so whatever it changes is kept. The lock names above are the binary's strings, never seen held. **Whether a running session notices a
  swapped file.** **Whether Claude Code corrects `oauthAccount` itself** if it ever disagreed with the tokens: a sign-in done by hand (`/login`) is
  taken to set both, so the live account is told right; if it didn't, a save-back could put one account's tokens in another's slot (the sign-in is
  recoverable by signing in again; nothing else is lost). **A real Mac, the keychain.** Codex: **nothing**, there is no Codex here. `auth.json` in
  `CODEX_HOME` (else `~/.codex`) with `OPENAI_API_KEY`, `tokens` (`id_token`, `access_token`, `refresh_token`, `account_id`) and `last_refresh`, a
  renewal rewriting its tokens in that file, and `cli_auth_credentials_store` (`file`, `keyring`, `auto`) are from Codex's documentation and memory.
  If the id token is in another shape the account can't be told, and Codex's save is refused (`no_identity`) rather than guessed at. Whether Codex's
  app server, which the server is a client of, takes up a swapped `auth.json` while it runs isn't known either.
- *Never checked by a real sign-in:* any of the above against a real account. The first real switch should be tried by the owner with an
  account they can sign in to again.

**The command.** `nebrio accounts list | save <name> | switch <name> | switch --main | main <name> | rename <name> <new> | remove <name>`, with
`--engine claude|codex` (default `claude`), `list --json`, and `switch --yes` to go ahead without asking (docs/LINUX.md). It asks the same
routes with the admin token on the local port, shows the server's own ask, and with nobody to answer (not a terminal) and no `--yes` changes nothing.

**Older sides.** An older server answers 404: the apps show no Accounts. An older app never asks. A server whose agent can't swap (a Mac's Claude Code) says why.

### Auto-continue

Whether a session stopped by a limit resumes on its own (`daemon/src/resume/`). It is exposed as
`Session.heldUp.pickUp` (type: `Resume`).

- **Who decides.** For its own terminal sessions on the subscription, Claude Code decides. Unless
  its setting `autoContinueAtUsageLimit` is false, it carries on 30–90 s after the reset, at most
  twice in a row and within 24 hours. Its notices (see Account) set the state; until one
  arrives (5 s), the resume is null.
- **What the daemon carries on** is what Claude Code can't:
  - SDK sessions, 30–90 s after the subscription's 5-hour or weekly window resets. A single model's
    limit doesn't count, and the same setting, the 24 hours and the two re-arms apply.
  - A session on another provider that is `capped`, with a reset that provider gave (+5–20 s).
  - A session whose Claude Code exited while waiting (`inactive`, `quit`); switched on, it carries
    on in a new shared terminal.
- **Its text.** On the subscription, Claude Code's own words: "Your claude.ai usage limit has reset.
  Continue the task you were working on when the limit was reached; do not repeat work that is
  already complete." For other providers: "The rate limit has passed. Continue the task you were
  working on when it was reached; do not repeat work that is already complete." Such a prompt, and
  Continue's ("You can carry on now. …"), appears in the chat as a notice row ("Continued by itself
  after the limit", "Continued after the limit"), never as a bubble from the owner.
- **Never by itself:** out of credit, a rejected key, and every other case apart from a sign-out
  (`pickUp: null`; sign-outs have rules of their own, see After signing in again). When no reset is
  given for a rate limit, or a provider is `unreachable_now`, the result is `inactive` with
  `no_refill`; it can't be armed, and the card offers Retry. In an observed terminal (not
  shared) the state is displayed, yet both switches are off.
- **Firing.** It fires at `moment` if the session is idle with no approval, menu or dialog open, and
  otherwise 20 s later:
  - account or provider still limited, now with a reset further off: postponed to that new time;
  - if by then it's out of credit or the key is rejected: never;
  - more than 30 minutes late (the server was asleep, the daemon down): `due`, `suspended`;
  - unsent text in the terminal: `due`, `discarded` (it never types over it);
  - limited again within 15 minutes of resuming: re-armed, at most twice, then `inactive`,
    `again_said`.
- **Ready.** Once whatever stopped it is over and nothing is armed, the block stays with
  `condition: "due"`. `because` keeps `called_off`, `suspended`, `discarded`, `again_said` or
  `quit`, and is `"returned_here"` when a provider recovered (credit again, a working key, a
  finished limit). Even if the session's block had already cleared, one is created by Claude Code's
  "has reset · press enter" and "did not run" notices. A prompt, a turn or a reply removes it, as do
  the session moving provider and 12 hours passing.
- **The switch in a terminal** (`actor: "claude"`): one per session at a time. Three things must be
  true for it to work. Claude must be idle (the session not working or starting, Claude Code's
  registry not saying busy, no spinner; otherwise 409 `cap_not_hit`, because it has just resumed and
  no key is pressed). No approval or other dialog may be open. The input box must be empty or
  contain only Claude Code's "continue".
  - The current state (armed or not) is what the most recent limit line printed over the input box
    says. After a cancel, the earlier armed notice is still visible in the conversation, so an "esc
    to cancel" seen there doesn't on its own mean armed.
  - Off: one Esc while armed. In every other case, and always to switch it on, it types
    `/rate-limit-options` (after deleting "continue" with Backspace, never Ctrl+C) and chooses
    "Don't continue automatically" or "Wait here, then continue automatically …" in the menu headed
    "What do you want to do?". A menu Claude Code opened by itself is answered where it is. If the
    menu offers the other option, it is already set that way: the menu is closed with Esc, and the
    switch matches it.
  - The change is confirmed by Claude Code's notice, or by a limit line appearing on screen that was
    absent before, within 4 s; if neither comes, 409 `ok_missing`. The log entry leaves out what the
    screen showed.
- **Continue after a limit in a terminal** (`POST …/proceed {cause: "cap_hit"}`): Claude Code's own
  "continue" sitting in the box (its "press enter to continue" after the server slept past the
  reset) is deleted with Backspace and the continuation is typed in its place. Any other text in the
  box gives 409 `unsent_text`, as with a prompt.
- Stored in `<support>/resume.json` (0600), so a restart keeps whatever is armed, off or ready.

#### After signing in again

A session the lost login stopped (`heldUp.cause: "signed_out"`) carries on by itself once the account
is back, with `settings.loginContinue` on (the default; `POST /api/claude-engine`, Settings → the server's
page, or Settings' switch for all servers, which sets each connected one). The same machinery as a
limit's (`daemon/src/resume/`), with an entry marked `login`; `heldUp.pickUp` stays null until
there's a `due` to show.

- **Back means:** the account isn't signed out any more and says `fine`: "Login successful" from a
  sign-in (the phone's, or `/login` in a terminal), a check that finds one, or a reply to a request
  sent after the sign-out began. A sign-in that failed changes nothing, so nothing moves.
- **Still under a limit** (`Account`, signing in during a limit brings it back): nothing moves until
  the account is `fine`, at its reset. One whose reset was over 24 hours off when it came back says to
  Continue then, as a limit's own carrying on wouldn't have run. On usage credits: no wait. On hold,
  out of credit or no plan: it waits on.
- **What moves:** only sessions with such a block from this sign-out (no earlier than a minute before
  it began), on the built-in provider. Not one the owner stopped, one that ended, a `claude agents`
  job listed `stopped`, `done` or `failed`, one on another provider, one a limit stopped (its own
  schedule stands), nor one where someone wrote since it stopped (a prompt or a command; `/login`
  doesn't count): that one's entry goes. Codex has its own login and isn't covered.
- **When:** the first 5 s after the sign-in, the next 4 s apart, oldest stop first. At its moment
  it's checked again: signed out again or a limit since, it goes back to waiting; written in since,
  it's left; an approval, menu or dialog open (`your_turn`), 20 s later.
- **What it types:** "Your Claude Code login is back. Continue the task you were working on when the
  login was lost. Any agents you started that failed because of it have stopped: continue them with
  SendMessage, or run them again if you can't; do not repeat work that is already complete." It's a
  notice row in the chat ("Continued by itself after signing in again"), never the owner's bubble,
  and no notification, as after a limit. A `claude agents` job is typed into through `claude attach`.
- **Once.** The entry stays `fired` for 15 minutes. Stopped by the login again in that time, the login
  is flipping: it won't carry on by itself again, however many sign-ins come, until 15 minutes after
  that continuation. Kept in `resume.json`, so a restart doesn't send it twice, and a sign-in the
  daemon was down for is noticed at its first look.
- **Says to Continue:** with the setting off, after a flip, with unsent text in its terminal, or with
  no way to type (a terminal Nebrio doesn't hold): `blocked: {kind: "signed_in", resume: {state:
  "ready", …}}` (`why` `dropped` for the unsent text). Continue (`POST …/continue {cause: "cap_hit"}`)
  types the same words after "You can carry on now: …", a notice row "Continued after signing in
  again". It goes with a turn, or after 12 hours.
- **While it waits its moment** nothing shows: its block is over and the session is idle.
- **A `claude agents` job** says `state: "blocked"` and `needs: "login required — run /login · API
  Error: …"` in its state file until its next prompt (Claude Code 2.1.317). Once the account isn't
  signed out it's idle here, not `your_turn`.
- **Sub agents.** A sub agent the login stopped ends as failed; nothing in Claude Code resumes it by
  itself. Only its session can, which is why the words above ask.

### Session usage, the to-do list and Rewind

Three features of the chat: the usage strip, the checklist pinned at its top, and "Rewind the chat here"
(`daemon/src/session-usage.ts`, `todos.ts`, `rewind.ts`). The server never pushes these. The Android
app fetches usage on opening a session and again 1.5 s after the transcript goes quiet, and fetches
the to-do list whenever a to-do tool starts or finishes. Types: `SessionUsage`, `Todo`.

- **Reading.** Every transcript (the session's, plus its agents' under `<session>/subagents/`) is
  read in full once, then only for additions. Claude Code logs a message once per content block,
  repeating its usage each time; that usage is counted once. The status line file
  (`<support>/statusline/<id>.json`, interactive sessions only) supplies the true window size and
  Claude Code's own cost. It is trusted for 6 hours, and only for the model it names.
- **Prices** are the rates Claude Code itself uses, so the estimate matches `/cost`. Rates are per
  million tokens, for five kinds: input, output, cache writes lasting 5 minutes, cache writes
  lasting an hour, and cache reads. A web search costs $0.01.
- **The to-do list** is the list written by the last successful TodoWrite or, failing that, the
  tasks created with TaskCreate (the id taken from its result, "Task #3 created successfully") and
  modified with TaskUpdate (`deleted` removes one). An empty list counts as none. The Android app
  shows it only during a turn and only while something remains.

#### Rewind

Copies, for every kind of session alike, and the copy replaces the original (`rewind.ts`,
`rewound.ts`). Claude Code's own `/rewind` typed
in a terminal is another thing: Reading transcripts, "A rewind in the terminal". A client asks for it from a
message's menu or from the session pop-up's Rewind…, which lists the owner's messages to pick from: the same
route and the same `postRef` either way.

- **The copy.** With the Agent SDK's `forkSession`, the transcript is copied into a new session,
  stopping at the entry that precedes the message (its `parentUuid`). Where the daemon logged a
  prompt itself under its own id, that prompt is found by its words, taking the same occurrence of
  the same text. No claude process runs for this and nothing is typed in a terminal. The copy
  belongs to the daemon: a shared terminal resumes it with its first prompt where the server runs
  those, otherwise the SDK does. From the original it takes the title exactly, along with the
  folder, permission mode, model, effort, provider, `madeTime`, carried-over context,
  switch-of-agents link, "this session" rules and `dollars`, while `recentTime` becomes now. Claude
  Code's file checkpoints are not copied, and files Claude changed are left as they are. Since
  nothing comes before the first message, asking for it gives 409 `needs_opening_words` and touches
  nothing.
- **The original stops**, the way Stop and Delete stop one: its holder first (`endTermAndWait`),
  then `claude stop` for a `claude agents` job with a process, or the SDK's interrupt. Its asks are
  resolved (`permit.settled`), its agents end.
- **It's off every list:** `{topic:"chat.gone", ref, replacedBy}`, no card, no History, no search,
  no restart's discovery, nothing a late hook or `claude agents --all` says about it.
  `<support>/rewound.json` (0600), `{oldId: {to, at, pid}}`, is what hides it. The snapshot's
  `supersededBy: {oldId: newId}` (each old id to the session it is now) tells a client that was away.
- **The old transcript stays on disk**, untouched, at `~/.claude/projects/<folder>/<oldId>.jsonl`,
  and the daemon's log has a line naming both ids in full and that path ("rewound <old> to before
  <uuid> as <new> its transcript stays at <path>"). To bring it back: drop its entry from
  `rewound.json` and restart the daemon (it's in History), or `claude --resume <oldId>` in its
  folder: a claude started after the rewind makes it an ordinary session again (`stoppedProcess`
  tells it from the one stopped). A session the daemon ran through the SDK isn't read from the
  registry, so only the file brings that kind back.
- **The old id is followed:** `/api/chats/{oldId}…` is about the session it is now, except
  `DELETE`, which is 404 `chat_missing`.
- **A stop that fails** (the terminal didn't close, `claude stop` failed, an open terminal no holder
  has, or 20 s went by, under the Android app's 30 s): the answer is still 200, `originalStays` says
  why, and the original stays as it is, with nothing in `rewound.json`.

### Per-model weeks (the usage probe)

The daemon first asks the agent SDK's usage call, and reads the hidden `/usage` screen below only when that gives nothing usable (`daemon/src/usage-api.ts`, `usage-probe.ts`). What reaches a client is the same either way.

Only two figures come from Claude Code's status line (as of 2.1.302, `rate_limits.five_hour` and
`seven_day`): the 5-hour window and the week across all models. The weeks that belong to particular
models can be seen only on its `/usage` screen: "Current week (Sonnet only)" (on Max and Team plans)
and a "Current week (<model>)" for every model that has a limit of its own, Fable 5.1 for example.
The daemon takes them from that screen (`daemon/src/usage-probe.ts`, `usage-screen.ts`) and puts
them in `Usage.perLlm`.

Official readings also come from the first two rows of the screen: "Current session", which is the
5-hour window, and "Current week (all models)". They matter because a status line only updates while
its session's main agent is in conversation with Claude. When agents work in the background, or the
main session is waiting on them, no readings come, and the spend pace (`Usage.pace`) would go flat.
The probe's looks fill that gap.

- **The probe** is Claude Code started in a hidden shared terminal, 100 × 50, in a folder of its own,
  `<tmp>/nebrio-probes-<uid>-<hash>/usage-probe` (beside the status probe's folder,
  `daemon/src/probe-place.ts`), with `--settings '{"disableAllHooks":true}' --strict-mcp-config` and
  a fresh `--session-id`. This turns hooks off and the status line off, so no client receives
  anything from it, and turns MCP servers off, so a plugin's server (a Telegram bot, say) doesn't get
  a second copy. Its environment adds `DISABLE_AUTOUPDATER=1`, `DISABLE_TELEMETRY=1`,
  `DISABLE_ERROR_REPORTING=1` and `LANG`/`LC_ALL=en_US.UTF-8`, so that no update is downloaded only
  to be killed seconds later, and so that the screen is in English. A look goes like this: answer yes
  to "trust this folder?" (it is the probe's own folder); wait for the input box (30 s limit; if any
  other dialog appears, give up without pressing anything); type `/usage`, then Enter; read the
  screen until the rows have appeared and "Loading usage data…" is gone (20 s limit; a
  "Refreshing…" over the previous numbers gets 8 s, after which those numbers are used); press Esc;
  end the terminal. The model receives nothing, no login token is read or passed on, and nothing but
  `/usage` is typed.
- **Hidden:** a marker file (`.nebrio-hidden`) sits in the folder. Any terminal, registry entry
  (`~/.claude/sessions/<pid>.json`) or transcript whose folder contains it is never treated as a
  session (it is not in the list, History or `nb ls`), whichever daemon comes across it. After every
  look the probe **deletes its own transcript**, precisely this file:
  `<Claude config folder>/projects/<scratch folder, every character but letters and digits as "-">/<its session id>.jsonl`
  (`CLAUDE_CONFIG_DIR` is honoured, and the path is checked to be that file inside that folder;
  otherwise nothing is deleted), plus the project folder if the probe created it and it is empty.
  The probe leaves everything else belonging to Claude Code alone, though the `/usage` it types does
  put a new line in Claude Code's prompt history, in that one folder only.
- **Reading:** each row is a title, a meter with "N% used", and "Resets <when> (<time zone>)" (below
  62 columns, the reset sits on the title's line). Every row is read, credits included. Each
  "Current week (…)" row apart from "(all models)" counts as a model week and takes the name the
  plan gives its model ("Fable", or "Fable 5.1"; "Sonnet only" turns into "Sonnet"). A reset is
  interpreted in whichever time zone is written beside it. Accepted forms: "7pm" and "6:20am" (the
  next occurrence); "Oct 21, 10am" and "Jan 2, 2027, 10am" (a date without a year takes the year
  closest to now); should a version write them, "Thu 10am" (next Thursday), "Thu, Oct 22, 10am" and
  "Oct 21 at 10am"; and from other locales "19:00", "21 Oct" and "21 Oct, 19:00". Within one window,
  a screen value less than a point below the known reading is taken as equal to it (the screen
  rounds down, a status line doesn't), so the meter never goes backwards. For the pace, a
  rounded-down percent is taken as its midpoint (41 becomes 41.5). Claude Code 2.1.302 rounds down
  and gives resets to the minute (the session's as a time of day, the weeks' with a date).
- **The 5-hour window and the week:** when a look has read the screen with freshly fetched numbers
  (not the earlier numbers Claude Code left under a "Refreshing…" that never finished), both rows
  are offered as official readings, valid at the moment of reading. The same rules then combine them
  with readings from status lines. Of two resets, the later one wins. Within one window the newest
  reading wins, whether or not it is lower. When Claude Code hit a limit, that limit holds until a
  newer reading arrives, and for as long as the account remains limited in that window it holds
  until the reset. Status lines give the reset to the second, so if a new reset falls within 2
  minutes of the window's known reset, the known one is kept. A row with no reset, or with a reset
  that is impossible for such a window (further off than the window's length), borrows the known
  window's reset as long as that window is still running; otherwise the row isn't offered.
  `Usage.comesFrom` is `"from_anthropic"`, and `seenTime` moves forward with them just as it does
  with a status line.
- **No 5-hour window**: a look whose
  screen has the all-models week and no "Current session" row, or a status line whose `rate_limits`
  has `seven_day` and no `five_hour`, says there is none: `Usage.shortWindow` becomes `null`, unless
  the account is stopped at a 5-hour limit now. A 5-hour reading no newer than that one (an idle
  session's status line still carrying the old window) is passed over; a newer one brings the window
  back. A weekly limit Claude Code hit, which carries only the week, says nothing about it. The log
  line says "no 5-hour window".
- **When**, while any client is connected (the admin-token feed counts):
  - Every 2 minutes while some session on the subscription is working or its agents are running
    (that is what `Usage.pace` is based on). Sessions on other providers don't use up these
    windows. Not while at a 5-hour or weekly limit, whose meter is full and has no pace. So three
    looks within four minutes give a pace.
  - idle, every 15 minutes while a phone is connected, else hourly;
  - On `POST /api/allowance/recheck`, which the Android app sends when the chat's usage breakdown is
    opened, at most once every 5 minutes. The app doesn't wait for the answer, which arrives as an
    `allowance.changed` message either way.
  - 5 s after the account becomes `capped` (the start of a new episode).
  - After each look that failed to read the screen, the interval doubles (up to 4 hours) until a
    look succeeds. After three failures in a row, `Usage.sampler` reports it (`success: false`,
    `beganTime`) and `perModelOld` becomes true.
  - None while the account is signed out, has no plan or is on hold, and never two at once. The
    probe's own Claude Code is never counted as working: its folder is hidden, so it never becomes
    a session.
  - Cost: one look takes about 4.5 s of wall time and 2.4 s of CPU, nearly all of it spent
    launching Claude Code. At the 2-minute pace that is around 2% of a single core whenever work is
    going on. Each look leaves one more `/usage` entry in the prompt history of the probe's folder.
- **The result:** a successful look replaces `perLlm` completely (a missing row means that week no
  longer exists) and sends an `allowance.changed` message with `perModelSeenTime` (the time of
  reading) and `perModelOld: false`. A failed look changes nothing. A screen may be present yet show
  "Per-model breakdown unavailable (…)" (rate limited) or "Partial usage data". In that case the
  rows survive: the last good ones remain, together with their `perModelSeenTime`; `perModelOld` is
  set to true; and the following look comes 2 minutes later rather than 15. Once a week's reset has
  passed, it shows 0% with the next reset (a week on), the same as `weeklyWindow`, until the next
  look.
- **Status-line files** (`<support>/statusline/<session>.json`, one per session that the status line
  has reported at any time) are cleared out at start and every 6 hours after that, for any session
  that has gone 7 days without being seen.
- **Clients** draw each model week as one more meter next to the 5-hour window and the week. The
  client doesn't wait for the next look when Claude Code hits a model limit ("Fable limit",
  `Account.cap.bucket` `"llm_window"`): it shows that model's week as full straight away and keeps
  it so until the limit resets. Limit and week are paired by their first word. A daemon that sends
  no `perLlm` means there are none.
- **Screens for the tests:** `daemon/test/usage/probe/fixtures/` holds screens drawn by hand after
  the layout 2.1.326 uses for the tab (a real screen needs a subscription). The real screen ought
  to be captured into `max-fable.txt` with hooks off, in a scratch folder where the model is never
  called.

### Dictation

Speech to text isn't on the server: no route, field or message is left of it. A client dictates
with what its own device has, and `inputMethod: "dictation"` only counts that (see
Activity).

### Attachments

A client uploads each file as soon as it is picked, with `POST /api/uploads`, and then sends the
paths it got back along with the prompt in `uploads`, 10 at most (more gives 400
`upload_list_wrong`; one that has gone gives 410 `upload_missing`).

- **Kept** in `<support>/attachments/<12 hex>/<name>` (folder 0700, file 0600), removed after 30
  days, as long as Claude Code keeps transcripts. A message still waiting to be sent keeps its files
  past that (see Deferred messages), until it's sent or cancelled.
- **The name:** its last path part; quotes, `:`, control and text-direction characters become `-`;
  leading dots and spaces go; at most 120 characters, keeping an extension of up to 12; an empty one
  is `document`.
- **To Claude Code** they are passed as @-mentions placed before the text:
  `@"<path>" @"<path>"\n\n<text>`; with no text, `@"<path>" ` (with a trailing space). Claude Code
  opens any file mentioned this way on its own, with no permission prompt, even when it lies outside
  the project; it takes an image as an image and a PDF or text file as content. Whether it is typed
  into a shared terminal, sent through the Agent SDK or used as a new session's first prompt, this
  one prompt works the same.
- **Mentions go first**, and the reason is the input box: once a prompt ends in an @-mention, it
  pops up its file suggestions, which would take the Enter intended to send the prompt. For the
  same reason, the holder adds a space to an owner's prompt that ends in a mention, and reports it
  sent only once the input box is empty.
- **PDFs:** images and text arrive inline with their mention; PDFs don't. Claude opens a PDF with
  the Read tool, so Read on a file inside the attachments folder is approved in advance: the
  PreToolUse hook replies `allow` (on the SDK path, `canUseTool` does the same). Claude also likes
  to ask for `pages`, which needs poppler's `pdftoppm`. If that is missing, the first read of each
  attached PDF has `pages` removed through `updatedInput`, so the PDF comes through whole as a
  document. Should Claude try again with pages, that request is left as it is, which means a PDF
  too long to read whole can't set off a loop.
- **Reading a transcript,** the daemon separates these mentions from the prompt again: the `user`
  event gets just the text, plus `documents`.
- **Files already on the server** (the phone's Add files, Any file, On the server): no upload and no field
  of their own. The phone puts their mentions in `content` itself, in the same form (`@"<path>" @"<path>"\n\n<text>`,
  or `@"<path>" ` with no words), each a path the files routes listed and with no `"`, line break or
  control character in it; uploads keep going in `uploads`, and their mentions land ahead of these.
  The daemon passes them on as it does any text, so an older daemon reads them the same way. They
  aren't under the attachments folder, so reading a transcript leaves them in the `user` event's text.

The Android app scales photos to 2048 px on the long side and re-encodes them as JPEG, and keeps PNG
screenshots as they are. An image pasted into a box with a paperclip, the session's prompt box or the
New session sheet's (the clipboard's, or a keyboard's image such as a screenshot suggestion), is
uploaded the same way, copied into the app's cache first while the keyboard's grant lasts. A clip
needn't say it's an image: a file with no specific type is read, and its first bytes decide
(`data/Pasted.kt`). A file that can't be read or isn't an image says so; other pasted content stays
text, and an image with words of its own keeps both. The server sees only an ordinary upload.

### Client logs

A client's debug log (Settings → Debug logging), sent to a server only
when its owner taps Send logs and picks that server. Lets him say "check the logs" to an agent there.

- **What's sent:** one text file: a heading, the crash file if there is one, then the log, oldest first
  (about 5 MB of log and 64 KB of crashes at most). It goes by `POST /api/phone-logs` over that server's
  own link, the route every other request takes, with the device's token and, on the local route, its
  certificate. **Nothing is sent by itself**, at any time.
- **Kept** in `<support>/client-logs/<device>/<time>-<6 hex>.log`, folders 0700, files 0600. The server
  chooses the whole path: `<device>` is the id its own token is for, and nothing in the request's query or
  headers counts. It takes its name only once it's all here, so a stopped upload never looks like a log.
- **Untrusted text:** the daemon stores the bytes. It never parses or runs them, never serves them and
  never writes them to its own log, which only says one came in, from which device and how big.
- **One way:** no route reads one back, or lists them. A `GET` is an unknown route.
- **Limits:** 6 MB (413 `oversized`, by its length or as it passes that), plain text only (415 `binary_file`,
  before anything else is read), 10 tries a device an hour (429 `too_many_logs`, kept in memory only).
- **Removed:** past the newest 5 per device, at each save; past 30 days, at the daemon's start and every 6
  hours, a stopped upload's leftovers too. Forgetting a device leaves its logs until then.
- **Finding them:** `nebrio client-logs` lists them on the server, newest first, with their paths,
  never what's in them (`--latest`: just the newest's path; `--json`).
- **A server older than this:** 404, and the app says that server needs updating. Share and, on a desktop,
  Open folder still work.

What a log holds and what keeps secrets out: `docs/SECURITY-MODEL.md`, "Client debug logs".

### Files

Clients can browse folders (`GET /api/listing`), view a file (`GET /api/document`), and save or
share a file (`GET /api/document?download=1`). All of them use the device token
(`daemon/src/files/`, wired in through `daemon/src/files.ts`).

#### What may be browsed

- The projects folder (`Snapshot.computer.workspacesBase`), always.
- When **Browse outside projects** is on (the setting `openBeyondWorkspaces`, off unless turned
  on): every session's own folder inside the home folder and everything below it, and the home
  folder as well. This is read-only: it can be listed, viewed and downloaded, but never written to.
- Never any folder outside the home folder (a session started in `/`, `/etc` or `/tmp` stays closed
  whatever the setting), never the home folder's key places, and never a file with keys.
- The projects folder may not be the home folder or any folder that contains it, nor a folder that
  contains, or lies within, the daemon's state or Claude Code's.

Every path is resolved before anything else: links are followed, `..` is folded away, and on a Mac
each name takes the disk's own spelling, so that neither a link inside a session's folder nor a
different letter case can reach a key place. Only then is it checked.

`Session.canOpenFolder` says whether that session's folder can be browsed right now; it follows the
setting live. `Session.beyondWorkspaces` says its folder is inside the home folder but outside the
projects folder, that is, a place the setting would open. With `canOpenFolder`, the Android app
shows the Folder button, the files-changed chips and links in tool rows. If only `beyondWorkspaces`
is set, the Folder button appears muted; its page gives the reason and suggests two next steps,
**Open projects** and **Turn on in Settings**.

On a Mac, folders in places that macOS protects (Desktop, Documents, Downloads, Pictures, Movies,
Music, iCloud Drive and other cloud storage, `/Volumes`) aren't examined until a client asks for
them, because examining one would pop up a dialog on the server. Such a folder is assumed to be
there, and its listing replies `computer_privacy` when macOS refuses the service.

#### The key places

They are defined in `daemon/src/files/keep-back.ts` as `keyPlaceList` (the rest of the daemon sees
the list as `KEY_PLACES`, through `secretfiles.ts`). These are inside the home folder, and case
doesn't matter:

- Keys and cloud tools: `.ssh`, `.gnupg`, `.aws`, `.azure`, `.config/gcloud`, `.config/gh`, `.kube`,
  `.docker`, `.password-store`, `.config/op`, `.terraform.d`, `.vault-token`, `.oci`, `.fly`,
  `.config/doctl`, `.wrangler`, `.cargo/credentials(.toml)`, `.gem/credentials`, `.claude.json`.
- Other tools' sign-ins: `.codex`, `.gemini`, `.config/github-copilot`, `.config/configstore`,
  `.config/rclone`, `.config/hub`.
- On macOS: `Library/Keychains`, `Cookies`, `Mail`, `Messages`, `Safari`, `Accounts`, `Calendars`,
  `IdentityServices`, `HTTPStorages`, `WebKit`, `Containers`, `Group Containers` and
  `Application Support` (the last holds browser profiles, password managers, chat apps' tokens and
  iPhone backups).
- Linux: browsers' profiles (`.mozilla`, `.config/google-chrome`, `.config/chromium`,
  `.config/BraveSoftware`, `.config/microsoft-edge`, `.config/vivaldi`, `.config/opera`),
  `.thunderbird`, `.local/share/keyrings`, `.config/Bitwarden`.
- The daemon's state (`<support>`) and Claude Code's (`~/.claude` or `CLAUDE_CONFIG_DIR`), in
  whatever location they sit.

In a listing of the folder that contains one, a key place appears as a locked row
(`guardedBy: "directory"`). Listing, reading or downloading one always fails (403 `folder_shut`),
and previews never serve a file from inside one. There are two exceptions, both view-only, described
below: "Agents' plans" and "A session's pictures".

#### The setting

The routes are `GET /api/computer/browsing` and
`POST /api/computer/browsing {openBeyondWorkspaces: boolean}`. The setting also appears as
`computer.browsing` in the snapshot and as `files` in `/local/status`, and the admin token sets it
with `POST /local/settings {openBeyondWorkspaces}`. A change is saved and sent at once as
`{topic:"browsing.changed", browsing}`, and every session whose `canOpenFolder` flips is sent as
`{topic:"chat.changed"}`. Before turning it on (but not when turning it off), the Android app asks
for confirmation and explains what it opens.

#### Files with keys

These never leave the server, wherever they are, ignoring case: `.env` and `.env.*` (except
`.env.example`, `.env.sample`, `.env.template`, `.env.dist` and `.env.defaults`), `.envrc`,
`.npmrc`, `.pypirc`, `.netrc`, `.git-credentials`, `.pgpass`, `.my.cnf`, `.s3cfg`, `.boto`,
`.dockercfg`, histories of shells and tools (`.zsh_history`, `.bash_history`, `.sh_history`,
`.python_history`, `.node_repl_history`, `.psql_history`, `.mysql_history`, `.sqlite_history`,
`.irb_history`, `.lesshst`), `credentials(.json)`, `id_rsa`, `id_dsa`, `id_ecdsa`, `id_ed25519`
(and their `.pub`), `*.pem`, `*.key`, `*.p12`, `*.pfx`, `*.jks`, `*.keystore`, `*.kdbx`, `*.ovpn`,
`*.ppk`, and everything in `.ssh`, `.aws`, `.gnupg`, `.kube`, `.docker` and `.config/gcloud`.

Listings do show them (`guardedBy: "private"`; a folder of them is `guardedBy: "directory"`), yet
none of them is ever read, previewed or downloaded. Links are judged by their destination, and one
leading outside what a client may open shows as `guardedBy: "beyond"`. Opening a file uses the very
path that passed the check; a link placed there later is never followed (404 `nothing_there`).

#### Agents' plans

The one way into a key place, for viewing alone: a regular file named `*.md` (any case) whose real
path is in or under `~/.codex/plans/` or `<CLAUDE_DIR>/plans/`, `GET /api/document` without `download=1`.
The rule is `isReadablePlan` in `daemon/src/files/keep-back.ts` (`isAgentPlan` through
`secretfiles.ts`), and `findFile` in `daemon/src/files/core.ts` checks that it's a regular file.
"Browse outside projects" has no say in it, on or off, and neither does the session's folder.

- The answer carries `Watch-Only: 1`, and a `oversized` refusal `viewOnly: true`, so a
  client doesn't offer Share, Save or Open with. The viewer's limit applies as for any file.
- Still 403 `folder_shut`: `download=1`, every listing (`/api/listing`, `/api/directories`) of the plans
  folder, of a folder inside it and of the folder above it, a preview, and everything else in those
  folders, such as `auth.json`, `config.toml`, credentials, sessions and databases.
- It's judged on the real path. A link named `x.md`, a folder link in `plans`, or a `plans` that is
  itself a link opens only if what it leads to is a plan by this rule, and `..` is folded first. A
  link from elsewhere that leads to a plan opens that plan; one that leads anywhere else in the
  folder doesn't. A `.md` that `isSecretFile` turns away (`.env.md`, `plans/.ssh/x.md`) stays closed.
- A plan that isn't there is 404 `nothing_there`, as any file gone.
- Everything else in the daemon still counts these files as in a key place: `checkPath`,
  `allowedPath`, `workPath`, `reach` and `keyPlace` are unchanged.

Claude Code's default is `<config dir>/plans` (its `plansDirectory` setting moves plans into the
project, where a project's rules apply). Codex 0.164.0's binary names no plans folder, so what writes to
`~/.codex/plans` isn't Codex by itself: a skill or a prompt, as far as can be told.

#### A session's pictures

The second way into a key place, for viewing alone (2026-11-09): a picture in a session's own temporary
folder, `<CLAUDE_DIR>/jobs/<id>/tmp/`, at
any depth below `tmp`, by `GET /api/document` without `download=1`. The rule is `findFile` in
`daemon/src/files/core.ts` (`sessionPicture`), tried after an attachment and a plan and before the
ordinary rule. All of these must hold, on the real path (links followed, `..` folded):

- it's inside `<real CLAUDE_DIR>/jobs/<id>/tmp/`, `<id>` one folder, the folders' own case, read fresh on
  every ask;
- its name ends `.png`, `.jpg`, `.jpeg`, `.gif` or `.webp`, in any case, with something before the dot,
  and isn't a file with keys;
- it's a regular file, and its first bytes are a PNG's, a JPEG's, a GIF's (`GIF87a`, `GIF89a`) or a
  WebP's (`RIFF` … `WEBP`), read without following a link. The `Content-Type` is what the bytes say, so
  a `.png` holding a JPEG is `image/jpeg`.

What it answers and what stays the same:

- `Watch-Only: 1`, and a `oversized` refusal (over 20 MB) carries `viewOnly: true`, as for a
  plan.
- Anything that fails a test above is judged by the ordinary rule, so it's 403 `folder_shut` like the
  rest of `~/.claude`, with no word about why: a `.png` that isn't a picture, a picture anywhere else in
  `~/.claude`, `.credentials.json` however it's asked for. A link in `tmp` is judged by where it leads:
  outside the allowed folders it's `beyond_workspaces`, elsewhere in a key place `folder_shut`. A
  picture-named path that isn't there is 404 `nothing_there`.
- Still 403 `folder_shut`: `download=1`, a preview, and every listing (`/api/listing`, `/api/directories`) of
  `tmp`, of a folder inside it and of every folder above it. `checkPath`, `allowedPath`, `reach` and
  `keyPlace` are unchanged.
- A moved Claude Code folder (`CLAUDE_CONFIG_DIR`) moves this with it: `~/.claude/jobs/…` then isn't it.

#### Viewing and downloading

Limits apply to `GET /api/document`: 500 MB is a safe default, and the owner can change it. The
Android app saves a download straight to a file rather than to memory, and resumes an interrupted
one with `Range` (and `If-Range`).

#### Errors

An error's body is `{refusal: {cause, sentence, …}}`. The `sentence` is written in words, never
Node's own text.

| Status | `cause` | When | A client's next step |
|---|---|---|---|
| 403 | `beyond_workspaces` | Outside the folders listed above. Carries `workspacesBase`, plus `preference: "browseOutsideProjects"` when turning that setting on would open it (a session's folder in the home folder) | **Open projects**, and with `preference` also **Turn on in Settings** |
| 403 | `folder_shut` | Inside a key place, or the key place itself, however it was reached | Nothing: it remains on the server |
| 403 | `private_file` | A file holding keys, or a folder within `.ssh` or similar | Nothing: it remains on the server |
| 413 | `oversized` | past the limit; carries `byteCount` and `upper` (bytes), and `viewOnly: true` for an agent's plan or a session's picture | **Download** for a view over 20 MB, unless `viewOnly`; else none |
| 404 | `nothing_there` | No longer there (within a folder a client may open) | Go up one folder |
| 404 | `upload_missing` | One of the client's attachments, deleted after 30 days | None |
| 400 | `file_not_folder` / `folder_not_file` | A folder was requested as a file, or a file as a folder | Open it as the other kind |
| 403 | `computer_privacy` | Mac only: macOS's Files and Folders protection blocked the service (Documents, Desktop, iCloud Drive, an external disk) | "Allow on the Mac": System Settings → Privacy & Security → Files and Folders (or Full Disk Access) → node |
| 403 | `cannot_read` | The service can't read the folder or file | None |
| 500 | `failure_inside` | any other failure to open it | "Try again" |

"Try again" is only worth offering when the server couldn't be reached (no network, a timeout, a
5xx).

`POST /api/chats` checks its folder the same way first, and answers 409 `computer_privacy` (also
when the check hasn't come back within 3 s, which means macOS is asking on the server) or
`cannot_read` before anything is started.

#### The folder browser

`GET /api/directories` (`listFolders`) is the new-session sheet's way to pick any folder for a session.
Names only: never a file, a size or a date.

- Inside the projects folder always; anywhere else, `/` included, while Browse outside projects is
  on.
- Never a key place or a folder of keys (`.ssh` and the like), asked for (403 `folder_shut`) or as
  a row (left out).
- A link is a row when it leads to a folder, judged by where it leads.
- Dot-folders only with `dotfiles=1`.
- A session can start in any existing folder the browser picks (`POST /api/chats {workspacePath}`).

#### The projects folder on first run

If it is the default `~/Projects` and that folder doesn't exist, the daemon picks, from the usual
places, the one that holds the most git repositories: `~/Developer`, `~/Programming`, `~/code`,
`~/Code`, `~/src`, `~/dev`, `~/repos`, `~/GitHub`, `~/git`, `~/workspace`, and, when not on a Mac,
`~/Documents/GitHub`. It never picks a place macOS protects, such as Documents. If none of them
qualifies, it creates `~/Projects`. `POST /local/settings {workspacesBase}` changes it, to a folder
that exists.

### Artifacts and previews

`POST /api/share-link {location}` returns a signed URL, good for 12 hours, that needs no header, so
a WebView can load it: `<base>/p/<token>/<file name>`. `<base>` is the route the request came in on
(on the local network, a link meant for the app's own WebView: see Local network (direct HTTPS)).
When asked with the admin token, it is the loopback phone API.

- Relative links in an HTML file work: the token maps to the file's folder. Absolute paths a
  previewed page asks for carry the `hn_preview` cookie, which serves them outside `/api/`.
- The link has no token in it, so dotfiles (`.env`, `.git`), files with keys and anything inside a
  key place (see Files) are never served from it; asking for them gives 404. What decides for each
  file is where it leads, checked within the preview's folder (for a folder, its `index.html`; for a
  link, its target), and the file is sent from exactly the path that was checked.
- The source of a preview must be a file a client may open or one of that client's attachments; a
  folder too broad to share (the home folder) can never be one.
- With `{listenOn}`, the same is done for a dev server the agent launched (`npm run dev` on 5173,
  for instance), by proxying `http://127.0.0.1:<port>/`. `Host`, `Authorization` and `Cookie` are
  not passed on.
- `GET /api/document` is another way to get a picture or a text file, without a preview.

The Android app titles a preview with what was tapped (`localhost:5173`, or the file's name) and the
page's own `<title>` under it when it has one, never the server's address the URL goes through. A
502, 503 or 504 from a `{listenOn}` preview reads "Port 5173 isn't answering on your server. Start its dev
server again.".

### What changed

`GET /api/chats/{chat}/git-status` gives the files that differ from the latest commit, within the
session's folder only. It works this out with `git status` and `git diff` limited to that folder,
and never writes anything (`daemon/src/changes.ts`). Git runs with hooks pointed at nothing, submodules
ignored, and every filter, diff and merge driver the folder's configuration names emptied, so nothing a
folder's own files name is run. For a folder a running isolated session can write, git runs inside that
session's container (see Isolated sessions).

- `reach: "chat"`: only files written by the session's own edit tools (Edit, Write…), with
  `elsewhereCount` giving the number of the rest; `everything=1` includes those. `"whole_folder"`:
  the whole working tree (when nothing is known to have been touched, for example after edits made
  through Bash).
- `git: false`: the folder isn't a repository.
- `notShown` counts changed credential files (`secretfiles.ts`), which are never listed.
- 300 files at most (`beyondShown`).

The git line beside them (`upstream`, `ahead`, `trailing`, `uncommitted`, `worktree`): `ahead` and `trailing`
are as of the last fetch, and nothing is fetched. Read with `for-each-ref`'s `upstream:track` and
`rev-parse --git-dir --git-common-dir`, 3 s at most (then left out; the files still come), kept 5 s
per folder and branch.

The Commit button has no endpoint. The Android app sends a prompt asking Claude to commit
(`POST /api/chats/{chat}/say`), and the button is disabled while a turn runs, so the repository's
own conventions are followed.

### The app update

`Snapshot.computer.latestApk` identifies the APK the server offers (`{build, release}`), and a
`latest_apk.changed` message repeats it whenever it changes. An update is a `build` above the
running app's. "Get the update" happens inside the app (`data/AppUpgrader.kt`, with its rules in
`data/UpgradeSteps.kt`), never in a browser, because a browser can't verify the listener's own
certificate; only the app pins it. The Android app shows it as a banner once per version, a
notification when the app is closed, a card in Settings, and Settings → About's
"Update available · 0.6.0" row with **Update**. Its steps are shown as: downloading (with a
percent), checking, Give permission, Install now, Retry.

1. **Allowed to install, once.** If Nebrio lacks "Install unknown apps"
   (`canRequestPackageInstalls`; the app declares `REQUEST_INSTALL_PACKAGES`), the banner and the
   card explain this and open the system's settings page for it. On returning to the app, the update
   carries on by itself.
2. **The download, over the app's own route.** `GET <route base>/download/android/Nebrio.apk`,
   using that route's own client: for Local, the listener's address with the pinned certificate
   plus the device certificate; for Remote, the paired base URL as it is. The file is stored in the
   app's cache (`cache/update/`), and progress is shown in whole percents in the banner and the
   card. Should the body fall short of its `Content-Length`, the download counts as failed, and no
   install of it is ever attempted.
3. **The check.** `PackageManager.getPackageArchiveInfo`: the package has to be this app's and have
   a `versionCode` higher than the installed one. If not, it is rejected and deleted
   ("isn't Nebrio", "no newer", "isn't an app Android can read").
4. **The install.** A `PackageInstaller` session (`MODE_FULL_INSTALL`); each time, Android shows its
   own "Do you want to update this app?". The result goes to a receiver that isn't exported: it is
   shown if the app is on screen, and otherwise kept until Install is tapped. Cancel keeps the file,
   and Install asks again; a failure gives its reason. Android refuses an APK signed with a key
   other than the installed app's (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`, shown as
   "signed with another key"): this is what makes the update trustworthy, whichever route brought it.
5. **After.** Android closes the app to replace it. When this app was the one that gave Android the
   update, `MY_PACKAGE_REPLACED` posts "Nebrio is updated" (tapping it opens the app). The
   downloaded file is deleted on the outcome (installed, failed or put away) and at the next start,
   and leftover installer sessions are abandoned.

The card keeps "Open in browser" only when the server's page is one a browser can open, which means
an `https://` name. A bare address never qualifies, since only the app pins its certificate.

#### Where the offered APK comes from

The APK in `<support>/android/` (`nebrio.apk`, with its note `nebrio.json`
`{versionCode, versionName}`; no note, no offer) is either an admin's (put there by hand or by a tool on the server; a dev build in a
checkout's `dist/` counts when `<support>/android/` has none) or the latest GitHub release's, which
the daemon fetches itself (`daemon/src/releases.ts`):

1. **The release.** `GET https://api.github.com/repos/ljmerza/Nebrio/releases/latest`, no token,
   30 s after start and every 6 hours, with `If-None-Match` (the last ETag: a 304 means the same
   release, and its note isn't read again). A 403 or 429 with `X-RateLimit-Remaining: 0` (until
   `X-RateLimit-Reset`) or `Retry-After`: no request until then. Offline, a 5xx, a 404 (no release):
   a line in the log, the next look in 6 hours; never a failure of the daemon.
2. **The note.** The release's `nebrio-<tag>.json` asset (the release workflow attaches it,
   docs/RELEASING.md): `{versionCode, versionName, sha256, serverSha256}`, `sha256` the APK's and
   `serverSha256` the server package's (hex). A release without a note offers nothing.
3. **Newer only.** Its `versionCode` must be higher than the APK handed out now; else nothing is
   downloaded. So an admin's build with a higher versionCode (versionCodes are build
   minutes) is never replaced by an older release, nor an equal one.
4. **The APK.** The release's `nebrio-client-<tag>-android.apk`, else, for a release without that
   name, `nebrio-<tag>.apk` (the same file; docs/RELEASING.md, "Names"), into
   `<support>/android/.nebrio.apk.<pid>.download` (256 MB
   at most, its size as the release lists it), its SHA-256 counted on the way. A different SHA-256
   than the note's: deleted, nothing offered, tried again at the next look. The versionCode handed
   out is read again (an admin may have published meanwhile).
5. **Published** in place: the old `nebrio.json` goes, the APK is renamed into
   place, then the new note (`{versionCode, versionName, sha256, tag, source: "github"}`) is renamed
   into place; each rename is atomic in the same folder, so no note ever names another build's file.
   Then `latest_apk.changed` goes out.

The setting `releaseCheck` (default on; `POST /local/settings {releaseCheck}` or `settings.json`)
turns it off; turned on, it looks at once. `NEBRIO_GITHUB_API` points it at another API (tests
use a fake GitHub on a local port). `NEBRIO_APK_URL` names a published build, which beats
anything of the server's as the download address.

### The server's debug log

Off by default, and off by itself within 24 hours (what it
writes: docs/LINUX.md, "The debug log"; docs/SECURITY-MODEL.md). State: `ServerDebug`, as
`Snapshot.computer.tracing` and the `tracing.changed` message; absent from an older daemon, where a client offers no switch.
Changed by `POST /api/computer/tracing {engaged}`, `nebrio debug on|off`, or `POST /local/settings {debugLog,
debugHours?}`, where `debugHours` is more than 0 and up to 24 (default 24; else 400 `bad_value`, and nothing
in that request changes). `settings.debugUntil` keeps it through a restart. The lines stay on the server.

### The server's own update

On unless the owner turns it off (`selfUpgrade`):
`POST /api/computer/upgrade {selfUpgrade}`, `nebrio auto-update on|off`, or
`POST /local/settings {selfUpgrade}`. The release check above hands each release it reads to
`daemon/src/server-update.ts` after the APK's part (it looks while `releaseCheck` is off too, for
this alone), so clients are offered the release's app before the server restarts. State:
`ServerUpdate`, as `Snapshot.computer.upgrade` and the `upgrade.changed` message.

1. **Only an install the installer manages:** Linux, not in a container, this daemon running from
   `<app>/daemon` (`NEBRIO_APP`, else `<support>/app`), which `nebrio setup` put there from a
   release's package: its `install.json` says `{"source": "package"}` (setup writes `checkout` when
   it installs from a git checkout: `scripts/install-linux.sh` in a clone; an
   install from before the marker has none), started by its systemd user service (`INVOCATION_ID`,
   and `nebrio.service` running this daemon's `main.ts`), with `systemd-run` there. Anything else
   is `present: false` with its reason, in the log once. A Mac is that too, on purpose: it has never
   updated itself, so its `cause` says to run the install's `curl` line again by hand
   (docs/INSTALL.md, "On a Mac").
2. **Newer only.** The release's tag (`vX.Y.Z`) must be a higher version than the daemon's
   (`release`); an equal, older or other tag installs nothing.
3. **The package, checked.** The note's `serverSha256` (the release's
   `nebrio-server-<tag>-linux.tar.gz`; a release with none installs nothing, logged); the package
   (128 MB at most, its listed size) into `<support>/updates/`, its SHA-256 counted on the way,
   unpacked with `tar` into a new folder there, which must hold one `nebrio-<version>/` with
   `scripts/install-linux.sh` and a daemon whose version is the tag's.
4. **No waiting**: what sessions are doing
   holds nothing up. Turned off during the download: nothing.
5. **The install,** in a transient systemd unit of the user's
   (`systemd-run --user --unit=nebrio-update`, `daemon/src/server-update.sh`, its output in
   `<logs>/update.log`), with the service's environment: a copy of the installed daemon is kept,
   then the package's own `scripts/install-linux.sh --from <it> --yes --no-claude` installs it as a
   manual update does (the new daemon swapped in only once its terminal module works, the service
   written again and restarted). The new daemon must answer `/v1/health` within 60 s (a service
   still on the old process is restarted first); else the copy goes back and the service restarts on
   it. The unit writes `<support>/updates/result.json` `{tag, code, at}`: 0 updated, 3 no copy could
   be kept, 4 went back, else the install's own exit (the server as it was).
6. **After.** The waiting install is kept in `<support>/server-update.json`. The new daemon, at
   start, finds itself its version, logs "this server updated itself from A to B", sets `previous` and
   looks at the releases 5 s after start (rather than 30 s). The old daemon, or one restarted on it,
   reads a failed result (or an install not back within an hour) as a failure.
7. **Failures** (a download, a checksum, the package, the install) leave the running server as it
   was, are logged and in `failure` (`upgrade.changed` goes out), and wait before the same release is tried
   again: 1 hour, 6, 24, then not again until the setting is turned off and on or a newer release
   comes.
8. **Across the restart.** The daemon is down for a second or two (the long steps are before the
   swap). Sessions go on in their holders or Claude Code's own background daemon, and a hook that
   can't connect fails at once without blocking them. An ask a hook was holding isn't denied: its
   connection drops and Claude Code's own dialog, on the terminal's screen all along, is what's
   left. The new daemon has no approval for it; the session has `dialog.permission` (Approvals, "In
   the terminal") once the dialog is read: a holder's at the next looks, a `claude agents` job's
   after `claude attach`, which the daemon runs 4 s and 20 s after every start for a job the
   registry says is `waiting` with no ask held. A job's `needs` then starts with Claude Code's
   "PermissionRequest hook failed: socket hang up · ", which is left out. Codex keeps its request
   and sends it again when the daemon rejoins the thread.

**The Android app** shows the switch only from a daemon that sends `computer.upgrade`, with its line: what
it does, or `cause`, or what it's doing, or what failed, and `previous`. When the daemon's version
changes between two snapshots, its connection log says so ("the server updated: A → B"). A `failure`
is a banner on screen and a notification off it, per server, once when a release first fails and
once when `remedy` is null, a tap opening that server's section of Settings; the notification goes
once `condition` is idle with no `failure`. An approval a snapshot no longer has, its session still
`your_turn`, is said again as waiting.

### Reading transcripts

Sessions that live inside Claude Code itself (shared terminals and plain terminals) take their
events from Claude Code's transcript file, `~/.claude/projects/<folder>/<session id>.jsonl`. An
event's id is the entry's `uuid`, with three exceptions: a tool's id is its `tool_use` id, Claude's
text is `t:<message id>`, and a queued prompt uses its `source_uuid`. So reading the same file a
second time changes nothing. The reading and the masking live in `daemon/src/normalize/`;
`daemon/src/normalize.ts` wires them into the rest of the daemon under the names used further down.

#### A rewind in the terminal

Claude Code's own `/rewind`, typed in a session's terminal, is not the app's Rewind (see Rewind):
nothing is copied and the daemon isn't asked. What it does, measured on 2.1.322 against the fake
provider, in a session where Claude changed no files:

- **The menu:** `/rewind` lists the owner's messages, newest at the bottom ("(current)"); Up and Down
  pick one, Enter. Then "Confirm you want to restore to the point before you sent this message:" with
  1. Restore conversation, 2. Summarize from here, 3. Summarize up to here, 4. Never mind. Restore
  puts that message back in the input box.
- **The session id and the file stay.** The registry keeps the same `sessionId`, and no hook fires.
- **Nothing is written at the rewind.** The next line (the next message, or the caveat before a
  command) has as its `parentUuid` the entry that came just before the message rewound to. The turns
  after that point stay in the file, off the conversation. Claude Code's `/resume` shows the
  conversation from the newest entry back through the parents, so it leaves them out.
- **The daemon follows the parents too.** When a `user` line goes on from an earlier entry than the
  last one, and a message of the owner's stood after that entry, every event after it is taken out:
  `{topic:"post.gone"}` for each, gone from `posts`, and the card's `latestWords` is the last reply left.
  The title stays. Lines that point back with no message of the owner's in between (results of tool
  calls made in parallel, hook lines) change nothing. A restarted daemon reading the file gets the
  same.
- **Until the next line, the card still shows the later turns:** Claude Code writes nothing to say it
  rewound. The next message, typed in the terminal or sent from a client, takes them out.
- **The mode goes back too.** Restore conversation puts the session in the mode the message rewound to
  was sent in (a session switched to Accept edits after it was sent, rewound to it, is in Manual), on
  2.1.322 and 2.1.323 alike (2.1.323's binary also has a path that makes the switch through its own
  checks, behind a flag: read, not measured). No hook fires, so the
  card keeps the mode from before until the next message's hook says the new one.
- **Rewound to before the very first message,** 2.1.322 logs the next one after the old last entry,
  so its own `/resume` shows the earlier messages before it, and so does the app.
- **Summarize from here / up to here** write a compaction (a `compact_boundary` with a null parent,
  then a summary), as `/compact` does: the later messages stay in the chat, as after any compaction.
- **What isn't followed:** agents started in the turns taken out keep their cards, History's search
  reads the file as it is, and the session's cost counts them (it was spent).
- **`/clear` and `/resume` in the terminal** are new session ids or another session's: the terminal's
  registry entry names the session it runs, and the card moves with it (Shared terminals, "Reading the
  screen"; After /clear). `/resume` of a session goes on in its own file, from its newest entry.

#### Hidden entries

Some entries are left out entirely: meta entries (`isMeta`: for example the caveat line before a
command, a skill's body, a prompt command's expanded text, and skills the model loads on its own);
the summary written after a compaction; system reminders; task notifications (these are read, but
only to learn how agents ended; see Agents and workflows); and subagents'
entries (`isSidechain`; user, assistant and system ones all count). Claude Code 2.1.29x puts
subagents' entries in each agent's own file, which is read separately. "[Request interrupted…" isn't
shown as the person's words: it becomes the stopped turn's line (Stopped turns). A call Claude Code skipped (2.1.345
and newer: the reply's other calls, when a question in it pauses the reply) never ran, so it's left out too, in every
kind of session: its row shows until its result comes, an error starting "[Tool call skipped:", and then goes
(`{topic:"post.gone"}`), and the activity totals don't count it.

#### Stopped turns

A turn that was stopped (Esc at the keyboard, the app's Stop, another session, Claude Code itself)
has one quiet line in the chat: a `heads_up` with `content: "Stopped."`, `mood: "plain"` and
`haltedBy`, the only event that carries it. Two things make it, and a turn gets one line either way:

- **The transcript:** Claude Code writes a user entry starting "[Request interrupted" (`… by user]`,
  `… by user for tool use]`). In a session's own transcript (not an agent's file) it becomes the line,
  its `ref` the entry's `uuid`, with `haltedBy: "unclear"`, unless the turn (the events since its
  last `mine`) already has one. Claude Code writes no such entry when a turn is stopped before Claude
  has answered anything.
- **The Interrupt hook** (Claude Code 2.1.335 and newer; Hooks): the daemon first reads what the
  transcript has added (Claude Code writes the entry a few milliseconds before it calls the hook),
  then marks the turn's line with who stopped it, or, when the turn has none, adds one at the end
  with a `ref` starting `halt:`. A line that already names someone keeps it.

| `source` in the hook | `haltedBy` |
|---|---|
| `user`: Esc in the terminal (`via: "terminal"`), and so also the app's Stop, which presses Esc in the session's terminal; or a client's Stop (`via: "client"`) | `person` |
| `session`: another session's Claude | `other_chat` |
| `system`: Claude Code itself (for example a refused permission that ended the turn) | `claude_code` |
| anything else, or no hook (Claude Code 2.1.334 and older) | `unclear` |

The daemon can't tell the app's Stop from Esc pressed at the computer: both are Esc in the same
terminal. A line marked by the hook is the daemon's own: read again from the transcript (a daemon
restart), it says `unclear`, and one with no transcript entry is gone. A session the daemon runs
through the SDK keeps the daemon's own "Stopped." notice, which has no `haltedBy`.

#### Agent and Workflow calls

When a call is launched in the background, its result's `status` reads `async_launched` or
`remote_launched`; such a call is kept `in_flight`, and carries no output, until its agent or
workflow finishes. Claude Code's launch note is internal, so it isn't shown. The call then becomes
`finished`, or `broke` if it failed, and its summary becomes the output. For a Workflow call, `gist`
is the workflow's name.

#### Slash commands

Claude Code records a command as a set of tags: `<command-name>/effort</command-name>`,
`<command-message>` and `<command-args>`, sometimes with `<skill-format>` and `<command-contents>`
as well. The tags sit inside a user entry, or inside a `system` entry with subtype `local_command`
(/rename, /color…). The daemon reads these records as follows:

- Parsing a record matches the way Claude Code reads it. The record is taken from the entry's final
  text block; pictures pasted along with a command are separate blocks, and are dropped together
  with it. Each tag may appear at most once, in any order, with only whitespace between the tags. A
  tag's body stops at its first closing tag, except `<command-args>` when it is the last tag: then
  it runs to the end. A `<skill-format>` that is present reads as `true`.
- Anything that isn't a complete record (say, tags the owner pasted into a prompt) is treated as a
  normal prompt and shown as typed. A complete record whose name has no "/" means the model loaded a
  skill on its own, and it is hidden.
- Every command becomes one `user` event. Its `content` is the command as typed, name plus args
  (`"/effort ultracode"`), so a client spots what it sent just as it spots a prompt; the event also
  gets `slashCall`. Its `category` is `local` for Claude Code's own commands (the record begins with
  the name), and `words_sent` for prompt commands and plugin commands (the record begins with the
  message, and Claude replies).
- Args are kept exactly as typed, tokens and all. Clients never log them, and titles mask them (see
  "Titles").

**Skills:** after a skill's record, Claude Code writes a meta user entry whose parent is the record
and whose text begins "Base directory for this skill:". When the daemon reads that entry, the
command's `category` becomes `ability` and its event goes out again, with the same `ref`. A skill
the model runs through its own tool comes from a tool use and changes nothing here.

**Their output**, what a command printed (`<local-command-stdout>`, `<local-command-stderr>`, in a
user or system entry whose parent is the command), becomes a `heads_up` whose `slashCall` is the
command's event id. Its tone is `error` if there is stderr or the output begins "Command failed",
and `plain` otherwise. Colour codes are removed, and long output keeps its last 8,000 characters. No
event is sent when a command prints nothing, and the output that repeats the summary after a manual
/compact is dropped. A few commands leave no trace at all: an unknown command (it leaves only a
warning), a full-screen view, or a picker that Esc closed. So clients must not wait indefinitely for
an echo.

#### "!" mode

A final text block that is exactly `<bash-input>ls</bash-input>` becomes a `user` event with the
text `"!ls"` and `slashCall: {handle: "!", arguments: "ls", category: "shell_command"}`. If more
text follows the tag, it is a prompt instead. Its output (`<bash-stdout>`, `<bash-stderr>`,
`<bash-exit-code>`) becomes a notice carrying `slashCall`: stdout first, then stderr and `exit N`
(only when it isn't 0), each on lines of their own. HTML entities are decoded, and long output keeps
its last 4,000 characters. The tone is `error` on failure or a non-zero exit, and `plain` otherwise.

#### Pasted text

Since Claude Code 2.1.299, a long or multi-line paste is logged whole, between tags carrying an id
of 4 hex characters that is identical on both tags. This covers clients' prompts as well, because
the daemon types them in as pastes. The tags turn up in user entries, queue entries and queued
prompts alike, for example
`typed\n\n<pasted_content id="d6ee">\n…the paste…\n</pasted_content id="d6ee">\n\nmore typed`. One
prompt can contain several pastes, with typed text and @-mentions around them. When the paste is the
whole prompt, the prompt starts with the two line breaks, though a queue entry logs it trimmed.

The first thing the daemon does is remove the tags, the way Claude Code itself reads them back. An
opening tag ends its line; the paste runs to the first closing tag with the same id; up to two line
breaks on either side belong to the tags. As a result, a paste containing line breaks ends up on its
own lines, and a one-line paste stays inline wherever spaces separate it from typed text. Tags the
owner typed or pasted in are escaped by Claude Code (`<\pasted_content`) and are not touched, and
neither is anything malformed (a missing closing tag, or ids that differ).

Events, `chat.upcoming`, `notDelivered` and titles carry the text with its tags taken out, so a
client can match its own copy of a long prompt by its text.

#### The prompt queue

Prompts typed while Claude is working wait in Claude Code's queue. Claude receives one when its
current step is over, together with the step's tool results, or as a fresh turn if the turn finishes
first.

`queue-operation` entries are written the moment the queue changes (`operation`, `timestamp`,
`content`, no uuid). A step's own lines appear only once the step is over, which can be minutes
later (after a compaction, for instance). That is why these entries are what keeps `chat.upcoming`
up to date:

- **`enqueue`** adds the prompt to the queue. Its `content` is the prompt as typed, with @-mentions
  included and pasted text inside its tags; a "!" line appears without its "!"; pasted pictures are
  not included.
  - Content beginning with `<` (task notifications, messages from other sessions) isn't the owner's
    and is skipped, except when the `<` opens a paste's tag.
  - An SDK prompt has no `content`, and neither does a prompt queued at a moment when no model turn
    is running: as a session starts, as a turn finishes, or behind a "!" line that is running. Such
    a prompt still keeps its position in the queue. If a client's send is being typed into that
    terminal, the send lends the entry its text and `sendRef`, and the entry shows in
    `chat.upcoming`; a prompt typed straight into the terminal stays unseen until it runs. Its text
    is named only by a `remove` or `popAll` of that one entry alone. A prompt leaving the queue
    whose text matches no entry is taken to be the oldest of these (see `dequeue`).
- **`remove`** with `reason: "absorbed_mid_turn"` (`content`, `commandUuid`): Claude has received
  the prompt. Its `user` event is built from the `attachment` entry of type `queued_command` that
  follows the step's final lines (`prompt`: text or blocks; `source_uuid` equal to `commandUuid`;
  `origin.kind: "human"`; `commandMode: "prompt"`), which places it after whatever Claude wrote
  before it. Those lines often arrive just after the `remove`. If they are delayed (for minutes,
  after a compaction), the daemon shows the prompt from the queue entry after 3 s, under that id,
  and the attachment then adds nothing. The prompt stays in `chat.upcoming` until its event has gone
  out (3 s at most), so there is no moment when it is missing.
  - The reasons `cleared_on_cancel` and `dropped_by_hook` mean the prompt never reached Claude: a
    notice of tone `alert`, carrying `notDelivered`, reports it. Any other reason is about agents
    and tasks.
- **`dequeue`** (no other fields): the oldest queued prompt begins the next turn. It leaves the
  queue together with its user entry, which comes after (task notifications produce a run of
  dequeues, followed by their entries).
  - The `promptSource` of that user entry doesn't reveal that it came from the queue. In Claude Code
    2.1, an SDK prompt is marked `"sdk"`, task notifications and Claude Code's own prompts are
    marked `"system"`, and the owner's prompts are marked `"typed"` or carry no value at all
    (`"queued"` exists in its code but has not been observed). So the daemon keeps a count of
    dequeues, and each following prompt or command consumes one. A hidden entry with a
    `promptSource` consumes one too: a task notification, or one of Claude Code's own prompts.
  - A prompt or command that consumed a dequeue and whose text matches no entry takes the oldest
    entry that has no text (for example a command at the start of a session), never an entry holding
    different text. A hidden one takes no entry, since its own enqueue normally had content, which
    the queue skipped. Pictures in a prompt read as `[image]` there, and the matching ignores them.
- **`popAll`** (`content`): the prompts go back to the input box so the owner can edit them (with
  the Up arrow, or with Esc while no turn is running). A notice of tone `plain`, carrying
  `notDelivered`, reports it. Entries without text are included only when the entries that have text
  don't account for the whole of `content`.

**Matching.** Entries are paired by text; between two identical prompts, the earlier goes first. A
prompt sent from a client claims its entry, and the prompt's `user` event then has the send's
`sendRef`:

- The send that claims an entry is the earliest of the daemon's sends typed into that terminal
  within 60 seconds whose text is identical (whitespace and a leading "!" don't count). An entry
  without text is claimed by the earliest send recorded no later than the entry's timestamp: the
  daemon records each send just before typing it, Claude Code timestamps an entry when Enter is
  pressed, and both use one shared clock. Being claimed gives the entry the send's text and
  `sendRef`.
- A send that ran straight away, or that failed, is forgotten. Because a queued send's entry is
  logged as Enter goes in, the send can be claimed only in the 5 s after the holder answers; a
  prompt that someone types in the terminal later on never gets its name.
- A prompt that started a turn is no queue entry's: only its own user entry claims it, within 20 s,
  and only one Claude Code marks `promptRewritten` (a hook of its own changed the text on the way
  in, such as a spellcheck plugin's "clip board" to "clipboard", so a client can't match it by its
  text): the oldest typed at or before it.
- A loan is only a guess. If the send's own entry is later logged with its text, then another prompt
  (a task notification, for instance) was queued without text while the send was being typed, and
  started a turn. The text and `sendRef` then move over to the send's own entry, and the borrowing
  entry goes back to being a textless entry nobody sees.
- In both cases each prompt leaves by its text: a client's event gets its `sendRef`, and a prompt
  typed in the terminal gets none. A "!" line claimed this way appears in `chat.upcoming` with its
  "!", so it is drawn as one; one typed in the terminal appears without the "!" until it runs.
- The `source_uuid` serves as a queued prompt's id, and the user entry for that prompt holds the
  same value. The prompt is therefore shown once, whichever of the two arrives first.
- An idle Claude Code has nothing queued. So entries still present 3 s into a quiet idle spell, or
  found on the first reading of an idle session's history, are discarded: their exit took a form the
  daemon can't recognise.
- Queued messages from anyone but the owner (task notifications, other sessions, `isMeta`) are
  excluded.

#### Tool output

A `Read` shows only its line count ("57 lines"). Reading a background command's output file
(`…/tasks/<id>.output`) is the exception: there the last 4 KB read are kept, which helps with a dev
server's address, for instance. A `Bash` command running in the background has no output yet
(`toolUseResult.stdout` is empty and `backgroundTaskId` is set). Its `printout` is the line of its
result that gives its ID and output file ("Command running in background with ID: b8f…. Output is
being written to: …"), preceded by whatever it had printed when it was sent to the background after
a timeout.

#### An MCP call's summary

For a tool named `mcp__<server>__<tool>`, Claude Code's or Codex's, `gist` is what it was called
with (`normalize.ts`, `eventSummary`):

- Its first argument among `entity_id`, `query`, `url`, `path`, `file_path`, `name`, `id`, `title`
  (in that order; a number, or a list's first item with `+N` for the rest, counts there), else its
  first other string argument of up to 120 characters on one line.
- Never one whose key reads like a secret (`token`, `passw…`, `secret`, `key`, `auth…`, `cookie`,
  `credential`, `bearer`, `signature`, `private`, in any case), never a `data:` URL or a blob (40 or
  more base64 characters with a digit and no spaces).
- What's left is its first line, spaces tidied, masked as titles are and cut to 80 characters with
  "…".
- Nothing qualifies: the server's name (`"home-assistant"`).

So `mcp__home-assistant__ha_get_state {entity_id: "light.kitchen"}` is `"light.kitchen"`. An older
daemon sends `"home-assistant · ha_get_state"`; a client shows neither that nor the server alone as
the call's target. Approvals' `gist` (`"mcp__…: home-assistant · ha_get_state"`) and agents'
activity don't follow this rule.

#### Charts

Claude Code 2.1.330 has a built-in mod, easel, that gives Claude a chart tool, `mcp__easel__chart`,
and draws the chart in its terminal (its changelog: "Added easel, a built-in mod that draws charts
when asked and under MCP metrics results"). What its call holds, read from the binary's own schema:
`data` (records, or a table as text, or the id of an earlier tool result; left out, the result just
before the call), `x`, `y` and `by` (column names), `form` (`line`, `columns`, `bars`, `sparks`,
`share`), `combine` (`sum`, `mean`, `max`, `min`), `top`, `unit`, `zone` (`utc`, `local`), `log`,
`marks` (`{at, label}`, at most 12) and `title`. Its result is a short summary for Claude ("bar chart
"Fruit" · 3 bars · from CSV" and a line per series), or "Not drawn. …" when it refused; the chart
itself is never in the transcript. The tool's not offered to a throwaway Claude Code with no
account, so a real call hasn't been recorded: the test fixtures are written as other tool calls are.

The daemon (`daemon/src/charts.ts`) gives the call's event a `graph` (Chart, above) when Claude
Code drew it (a result that isn't an error and doesn't start "Not drawn") and its table can be
read:

- **The table:** the call's whole input (the daemon keeps it until the result comes; the event's own
  `toolArgs` is trimmed), or the output of the tool named by `data`'s id, or the newest tool output
  before the call since the owner's last message. An output the daemon cut ("…" first), a `Read`
  (only its line count) or data over 64 KiB isn't read.
- **What it reads:** JSON records, a list of records inside JSON (the one with the named columns when
  there are several), Prometheus' `matrix` and `vector` answers, tab-separated, pipe or Markdown
  tables, CSV (quoted fields, `1,234` in quotes), semicolon-separated, and columns aligned with
  spaces. Numbers may carry a unit (`412ms`, `45%`, `$4.50`, `1.5 GB`); a column mixing time units
  or byte units is put in the unit most of it uses; other mixtures aren't read. Times: ISO dates and
  times, `2026-W37`, "7 Sep 2026", "Sep 7, 2026", and epoch seconds or milliseconds in the column
  along the chart.
- **The form:** `form`, else a line over times and bars over names; line, columns and sparks over
  names are bars. With no `x`, the one column of times, else the one column of names; with no `y`,
  every column of numbers left. Times that repeat beside one column of names split into a series
  each, as the tool does.
- **What's kept:** bars 24 unless `top` says more, 40 at most, largest first; lines 8 series;
  columns 4 series when stacked, else 3; sparks 24, 40 at most; a share's 8 largest parts and the
  rest summed; at most 400 labels (thinned evenly, the first and the last kept) and 8,000 values.
- **Masked:** every word in it (title, unit, x, labels, series names, mark labels) as titles are,
  on one line.

Nothing is drawn for easel's automatic charts under an MCP result: they have no call of their own
in the transcript.

#### Warnings and API errors

- `system` entries with subtype `informational` and level `warning` or `error` ("Unknown command:
  /effot. Did you mean /effort?") become notices of tone `alert` or `error`.
- Claude Code writes its usage-limit lines at level `notice` ("Usage limit reached · continuing
  automatically at 2am · esc to cancel"). These, and no other `notice` lines or levels, are shown,
  as notices of tone `plain` (see Account).
- A `compact_boundary` becomes the notice "Conversation compacted".
- An `assistant` entry with `isApiErrorMessage` (model `"<synthetic>"`) holds Claude Code's error
  rather than Claude's words. It becomes a `heads_up` (tone `alert` for a limit, `error` otherwise),
  with `holdup` when it stopped Claude. It never becomes an `assistant` event and never
  `latestWords` (see Account).

#### Titles

The order of precedence is a custom title (/rename), then the AI's title, then the first prompt.
Three things count as the first prompt: a plain prompt, a "!" command (`"! ls"`), and a skill or
prompt command given args (`"/some-skill make a page"`). Any other command (`"/effort high"`, a bare
`"/review"`) names a session only if there's nothing else. History reads the same thing from the
file's start and end.

A title taken from a prompt or command (in this case, and also for a Nebrio session's first
prompt) has anything that looks like a key replaced with `•••`:

- Telegram bot tokens; `sk-…` API keys; GitHub tokens (`ghp_…`, `github_pat_…`), Slack ones
  (`xox…-`) and AWS ones (`AKIA…`).
- Long random-looking strings: at least 32 characters, all hex or base64, with mixed case plus
  digits.
- A URL's password.
- Inside a curl or wget command, whatever value follows `-u` (`-u user:pass`, `-su …`, `--user=…`),
  `-U`, `--proxy-user`, `--oauth2-bearer`, and wget's `--user`. Only flags that take no value can
  share the dash of `-u`, so `-XPUT` doesn't count. The command ends at an unquoted `;`, `&`, `|` or
  a line break, and a quoted string of up to 600 characters counts as one piece. Elsewhere `-u` is
  left alone (`docker run -u 1000:1000` stays).
- A credential that follows a key's name (`TOKEN=`, `X-Api-Key:`, `"api_key": `, `--password `,
  `Authorization: `). To count, a name must contain TOKEN, SECRET, PASSWORD, PASSWD, API_KEY or
  AUTHORIZATION, or have AUTH tied to something more by `_` or `-` (`AUTH_TOKEN`, `X-Auth-Key`,
  `BASIC_AUTH`). On its own, "auth" never qualifies. Also a credential after a bare `Bearer `. The
  name itself is kept.

What counts as a credential:

- After a name, a value is a credential if it is at least 8 characters long and has a digit, or if
  it is at least 16 long and made of token characters (letters, digits, `._~+/=-`), with capitals
  and small letters both present.
- When the name is followed by an Authorization scheme word (one of Bearer, Basic, Token, Bot,
  Digest, OAuth, ApiKey; for example `Authorization: Token …`), the scheme word itself stays visible
  and the value is whatever token characters come next, at least 8 of them.
- After a bare `Bearer`: 16 or more token characters that include a digit or both cases.
- A number that follows a name ending in the plural "tokens" (digits with `,`, `.` or `_` between
  them) is read as a count rather than a credential, so `output_tokens: 12,345,678` is left alone.
- A value never includes curly quotes (“ ” ‘ ’). One that opens right after the `=` or `:` is left
  with the name (`PASSWORD=“•••”`), and punctuation that closes a sentence is left in place as well.

Ordinary prose therefore keeps its words, for instance "the auth flow", "Bearer of bad news",
"password reset page" and "Authorization: Bearer header missing". The masking runs in linear time on
any line, because each repetition in the rules after a name, a URL, curl or `-u` is bounded.

Agents' reports get the same masking, and so does the Android widget (a single rule; WidgetState.kt,
Secrets). Events hold the text exactly as typed. `latestWords` only ever holds Claude's text.

#### Agent SDK sessions

No transcript is read for these sessions. What a client sent still gets the same `slashCall` on its
`user` event. For `"/name args"` the kind is `local` when the name is one of Claude Code's own
(known from the commands list once `GET /api/shortcuts` has fetched it), and `words_sent` otherwise;
`"!line"` gives `shell_command`.

Each prompt runs in its own claude process, so a prompt sent during a run waits in `chat.upcoming`
until the whole reply is done. Its `user` event arrives when it begins, with its `sendRef`. Like a
terminal, Stop discards what is waiting rather than running it next. A single notice, "Stopped. 1
queued message wasn’t sent.", lists the discarded prompts in `notDelivered`, and the Android app
restores their text to its message box.

### History search

History finds a session by its title, project and last line on the client alone. From 3 characters,
once typing has paused for 300 ms, the Android app also asks the server for the words inside the
conversations (`daemon/src/search.ts`) and shows both, each session once, by day. See
`GET /api/past/find` and `SearchHit`.

- **What matches:** every word of `q` (split on spaces, at most 8 of 64 characters each) somewhere
  in the conversation, not necessarily in one message; any case. The snippet is from the first
  message with all the words, else the first with any.
- **What is searched:** the owner's prompts (a "!" line and a command with its arguments too, as the
  chat shows them; a prompt queued while Claude worked) and Claude's replies. Never tool calls or
  their output, a command's output, Claude Code's notes (`<system-reminder>`…), meta entries,
  compaction summaries, API errors or subagents' lines (they read as `normalize.ts` reads them).
- **Whose:** the Claude Code sessions the daemon lists (the snapshot's `chats`, Home and History
  alike), whose transcript is in Claude Code's own `projects` folder; nothing else is read. Codex's
  sessions aren't searched (no transcript there).
- **Bounded:** each transcript is read in 1 MB steps, in its first 64 MB only, lines over 8 MB
  (pictures pasted into a prompt) skipped; tool results and tool-call-only lines are never parsed. A
  search stops after 2.5 s with `incomplete: true`, and when the client hangs up or the same device
  asks again. One search runs at a time.
- **Cache:** the text read from each transcript is kept in memory (24 million characters at most,
  the least recently searched dropped first) with its size, mtime and inode. A transcript that grew
  is read on from where it ended; one rewritten or smaller is read afresh. So a search cut short
  goes further the next time, and typing on searches the text already read.
- **The Android app** shows "Searching inside conversations…" while it waits, a hit's snippet in
  place of its last line with the words in the accent, and "Partial results…" with `incomplete`. A 404
  (an older daemon) turns the full-text search off for that server until History is opened again;
  offline, or any other failure, leaves its own filter alone. Home's search asks the same route the
  same way and keeps the hits on its own sessions, History only those on its ended ones. Tests:
  `test/search.test.ts`, Android `HistoryFind*Test`, `HomeSearchTest`.

### Activity

How much work the agents did on this server over a period, for the app's activity screen.
Claude Code's part comes from the transcripts it writes, so every session counts however it started.
Codex's and a few counts only the daemon sees are reported to the ledger as they happen.

`GET /api/stats` answers:

```ts
ActivityReport = {
  span: "today" | "last7" | "last30" | "sinceJanuary" | "lifetime",
  periodStart: number, periodEnd: number, computedTime: number,   // epoch ms; periodEnd is now
  firstWorkDay: string | null,      // "YYYY-MM-DD"
  localCountsSince: number,         // from when the daemon-only counts began
  timeUse: {summedMs: number, elapsedMs: number, helperMs: number},
  unitTotals: {newUnits: number, outUnits: number, reusedUnits: number, cacheStored: number},   // tokens
  newChats: number, helpersStarted: number,
  prompted: {overall: number, viaApp: number, spoken: number},
  toolRuns: {overall: number, leaders: [{function: string, tally: number}]},   // 8 at most, then "Other"; MCP tools as "MCP"
  distinctFilesChanged: number,
  decisions: {overall: number, onPhone: number, onServer: number},
  limitsReached: {shortWindow: number, weeklyWindow: number, modelWindow: number},
  peakDay: {date: string, timeSpent: number, units: number} | null,
  longestRun: {ref: string, heading: string, workspace: string, timeSpent: number, launchTime: number} | null,
  runOfDays: number,
  workspaces: [{handle: string, location: string, timeSpent: number, units: number, chats: number}],   // by time, 8 at most
  trailing30: [{date: string, timeSpent: number, codexTimeSpent: number, elapsedMs: number, units: number, chats: number, prompted: number}],
                                    // the last 30 calendar days, oldest first, whatever the period
  perEngine: {
    claude: {timeSpent: number, units: number, chats: number, prompted: number, toolRuns: number},
    codex?: {timeSpent: number, units: number, chats: number, prompted: number, toolRuns: number}   // absent until Codex has done any work
  },
  earlierVersions?: {startDay: string, firstCountedDay: string, chats: number, toolRuns: number}   // see below
}
```

- **Periods** are local calendar days on the server: `today` from today's midnight, `last7` the last seven
  calendar days, `last30` the last thirty, `sinceJanuary` from January 1, `lifetime` from the first day worked.
- **`timeUse`**: `summedMs` adds every session's busy time, two sessions at once counting twice;
  `elapsedMs` is the time at least one was busy; `helperMs` adds what sessions' sub-agents did.
- **`prompted`**: `overall` is the prompts the owner sent, from anywhere; `viaApp` those a paired device sent,
  of which `spoken` were spoken (`inputMethod: "dictation"` on `POST /api/chats` or `POST /api/chats/{chat}/say`).
  The admin token's aren't `viaApp`.
- **`decisions`**: approvals answered through Nebrio, split by a paired device (`onPhone`) or the
  admin token (`onServer`).
- **`earlierVersions`** covers days before the daemon first counted anything, from `<claude config>/stats-cache.json`:
  only `chats` and `toolRuns`, kept apart from every other number. It's absent when it adds nothing.
- **Kept.** The ledger keeps finished days in `<support>/activity.json`, so a period can reach back after
  Claude Code deletes old transcripts. On its first start it reads `<support>/stats.json` and
  `<support>/codex-stats.json` to continue from earlier versions' counts, and leaves those two files as
  they were. A report is reused for 15 s.

### Deferred messages

A message held on the server until a condition is met, then sent to its session as if the owner had sent
it then, or used to start a new session (below, "A new session"). It holds one message and one condition:
there are no steps. Kept in `<support>/deferred.json`.

```ts
When = {category: "resting"}                                  // when this session next finishes what it's doing
     | {category: "cap_hit"}                                 // when the usage limit stopping work resets
     | {category: "once", moment: number}                        // once, at an epoch-ms time
     | {category: "weekly", weekPattern: number[], clock: "HH:MM"} // days 0 (Sunday) to 6, local time

Deferred = {
  ref: string,
  chatRef: string | null,      // null: it starts a new session instead
  startChat: {directory: string, engine: "claude" | "codex", askMode: string | null, heading: string | null} | null,
  lastChatRef: string | null,  // the session it last started, when it starts one
  content: string,                  // its words, apart from its files; "" for a message of files alone
  documents: Attachment[],           // [] with no files
  schedule: When,
  progress: "queued_up" | "due" | "stalled" | "delivered" | "broke",
  because: string | null,            // a short code for held and failed: see below
  madeTime: number, revisedTime: number,
  dueTime: number | null,         // the next time it could go, when one is known
  deliveredTime: number | null, timesSent: number, failuresInARow: number
}
```

- **`queued_up`**: its condition hasn't happened. **`due`**: it has, and the message goes as soon as the
  session can take it (not during a turn, an open approval or question, or a limit). **`stalled`**: something
  needs the owner first: `needs_person`, `capped`, `lapsed` (an `once` more than 12 hours overdue after
  the server was off), `unknown_delivery` (the server stopped during a send and can't know),
  `repeat_stopped` (a repeat failed three times running). `stalled` for `needs_person` or `capped` goes by
  itself once cleared. **`broke`**: `chat_gone` or `delivery_failed` (after four tries).
  **`delivered`**: one-time only, kept for 24 hours.
- **Sending** is the prompt route's own: a session that has ended resumes, and permission modes and
  approvals are untouched: a message never gets past an approval and never changes how a session may
  act. It's never sent as a fork of a session open in a terminal Nebrio doesn't hold.
- **Files** go as a prompt's do: the same @-mentions before the words (see Attachments), so the prompt
  is the one a normal send with those files would have typed. The server keeps them as those mentions
  in the item's text and clients never see one: every answer and `{topic:"later.changed"}` carries `content` and
  `documents` apart. A file that has gone by then stops the message going rather than letting it go
  without: delivery is refused and tried again as any failed delivery is, ending in `broke` with
  `delivery_failed` (or `parked` with `repeat_stopped` for a repeat) while the file stays gone.
- **Limits** per session and overall: 20 unfinished per session, 200 altogether. Text is 1 to 100,000
  characters, counting the mentions of its files.
- **Notifications.** An item that becomes `parked` or `broke` sends a `{topic:"notice.raised"}` once, with none of its
  words.

**A new session.** An item may instead name a `startChat`: when its condition is met, the server starts a
session there with the text as its first message, through `POST /api/chats`'s own path: the same folder
and mode checks, a shared terminal or a `claude agents` job or the SDK as settings say. It's an ordinary
session, with nothing marking it. Its conditions are `once`, `weekly` and `limit`: `idle` has no session to
wait for (`bad_when`). Its failure code for a folder that's gone is `folder_gone`.

- **With nobody watching.** This is an agent starting on its own, so it takes only what's already
  approved (`approvedMcp` in `mcp-view.ts`): a server
  in a `.mcp.json` not yet approved or turned down is off for this session and nothing stops to ask; a
  `.mcp.json` that can't be read means no MCP servers at all (`--strict-mcp-config`). What was held back
  is said in the session's chat every time, and in a `{topic:"notice.raised"}` when the words change. Codex reads MCP
  servers from its own user file only, so there's nothing of a folder's to hold back there.
- **Its mode.** `askMode` null is the agent's own default for a new form (`start-modes.ts`, the
  mode the form opens on), so it can never become Bypass unless the owner chose Bypass for this item.
- **Each firing starts its own session:** a repeat keeps no conversation between runs, and
  `lastChatRef` names the newest.
- **Limits:** one at a time across new-session items; held `capped` while a limit stops the account
  (`identity.condition` limited or out of credit, not a single model's limit or usage credits still paying)
  and released at the reset. A Codex item under a Codex limit is held the same way when it comes to go.

### Notifications

The Android app's own, and nothing on the wire: a phone chooses what reaches it, the server doesn't
know, and it works while a server can't be reached (`data/NotificationPrefs.kt`,
`ui/settings/NotificationControls.kt`).
What the feed sends doesn't change.

- **Which ones.** A master switch, and a switch per group, one set for all servers, all on until the
  owner says otherwise. The master off is nothing from any server; otherwise each group's switch
  decides, whichever server a notification is from.
- **The groups.** Needs your answer (`permit.opened`s: tool, question, plan). Finished. Waiting for you.
  Errors (`job.died` too). Limits and account (`identity.changed`, and a low `power.changed`).
  Waiting messages (`notice.raised`s). Updates (`latest_apk.changed`, a `failure` in `upgrade.changed`, and the app having replaced
  itself).
- **Only alerts follow them.** Cards, the session screen, the widget and the banners in the open app
  show everything. Nothing silenced is said later, except a new app version with Updates off.
- **Isolated sessions** (owner's choice, 2026-12-20; only the server's half is built). An isolated session's end of turn
  and its questions already reach the phone through "Finished" and "Needs your answer", as any session's do: a tool's
  ask never does there, since the server answers it (see Isolated sessions). The server also sends
  `{topic:"isolated.ending"}` when a run has its last 10 minutes left. **Not built yet:** a group of their own in the
  settings with a switch for each of the three, words that name the isolated session, a notification for
  `isolated.ending`, and none for a session on screen. They need changes to files that are sealed, so the phone says
  nothing for `isolated.ending` and the three still follow "Finished" and "Needs your answer".
- **Always shown:** the connection service's permanent notification, the media notification while the
  phone reads aloud, and a reply from a notification that failed.
- A choice that would leave a paired server silent about approvals asks first.

### Mac-only features

The daemon is a command-line program. It runs on a Linux server or PC (docs/LINUX.md) or on a Mac
(docs/INSTALL.md, "On a Mac"). On Linux the features that need a Mac are absent, and rather than
failing, the daemon reports it (`daemon/src/platform.ts`): `Snapshot.computer.os` is `"linux"`
(`"darwin"` on a Mac), and `Snapshot.computer.missingFeatures` lists each missing feature with a
single sentence a client can display. On a Mac that is `{}`, so the routes below behave there as
their own entries describe. Daemons from before this send neither field.

The Mac's side has run on GitHub's Mac runners, not yet on a person's own Mac: what a real battery,
reboot and macOS's privacy prompts do is written from the code and from before the Mac app left
this repository.

A Mac doesn't update itself: `Snapshot.computer.upgrade` says `present: false` and why (see The server's
own update).

| Key | Missing | Sentence |
|---|---|---|
| `power` | The Mac's battery; `computer.power` is `null` | "Battery level is shown only when the server is a Mac." |
| `showWindow` | A terminal window opened on the server's own screen | "There's no display on this server to open a window on. Use nb attach in a terminal instead, over SSH for example." Under WSL: "Only a Mac server can open a window. On Windows, use nb attach in a WSL terminal instead." |

Clients that know a key hide that feature, or show it disabled with its sentence. A client that
doesn't know the field still works, because every route gives a plain answer when asked anyway:

- `POST /api/chats/{chat}/show-window` and `POST /api/identity/signin {place: "computer"}` give 501
  `feature_missing` with `{capability: "showWindow"}`. Sign-in with `place: "handset"` still works.

The sentences in `missingFeatures` are in English, as all the daemon's messages are. For a key it
recognises, a client is free to word the sentence its own way.

Stay awake (2026-11-09) is no longer here: no field, route or
message is left of it.

### Battery

The Mac's own battery, so a client can say when a Mac in a backpack runs low. Linux has none (see
Mac-only features). `daemon/src/battery.ts`. Type: `Battery`.

- **`null` means no battery:** Macs without a battery (Mac mini, iMac, Mac Studio, Mac Pro) send
  `null`, and clients then show nothing at all for it, not an empty or "unknown" battery. Only the
  Mac's internal battery counts; a UPS on USB does not, though `pmset` lists it the same way. `null`
  is also what is sent before the first reading, briefly after start.
- **How it is read:** from `/usr/bin/pmset -g batt` and `/usr/sbin/ioreg -rn AppleSmartBattery`,
  read together, at start and then every minute by the wall clock, so after the Mac wakes the first
  reading arrives within 10 s. Each read takes 5 s at most, never blocks, and runs one at a time. A
  failed read leaves the previous reading in place; if `pmset` is missing altogether, the battery is
  `null` permanently. pmset's line has this shape:
  `-InternalBattery-0 (id=…)\t84%; discharging; 5:12 remaining present: true`. From it come
  `charge`; `plugged`, true for "charging" and "finishing charge" (false for "charged" and for "AC
  attached; not charging", where optimised charging is holding it back); and `onMains`, from "Now
  drawing from 'AC Power'". `present: false` gives `null`.
- **Minutes left:** the time comes from the battery's own estimate, ioreg's `AvgTimeToEmpty` when
  discharging and `AvgTimeToFull` when charging (65535 means no estimate yet and gives `null`;
  `Time=` in `pmset -g rawbatt` carries the same number). Each estimate covers only its last minute
  and moves with the load, so the daemon takes the readings of the last five minutes in the same
  state, averages their pace (percent remaining divided by minutes), and applies that pace to the
  percent remaining now. Plugging in or unplugging, a full battery, or a gap (sleep) starts this
  over. pmset's own time is macOS's power-source estimate, capped at 20 hours (observed on macOS 26
  before the fork). It is used only when ioreg's numbers are absent, and then "(no estimate)",
  "0:00" and "20:00" (the cap) all mean no time.
- **Sent** as `{topic:"power.changed"}`; `Snapshot.computer.power` always has the latest reading.

### After a restart of the Mac

Restarting or shutting down the server kills every shared terminal, so every conversation open in
one stops at once without anyone ending it (and the daemon is often killed without stopping cleanly
too). The wire value `closedBy: "computer_restart"` applies to Linux as well.

- **The record of open sessions:** the file `<support>/open-sessions.json` (0600), shaped
  `{at, open: [sessionId], cut: {sessionId: bootAt}}`, is rewritten whenever the list changes.
  `open` lists the sessions that aren't `over` (leaving out the daemon's own SDK sessions), plus
  each session that ended, for one more minute. During a shutdown the system ends every claude a few
  seconds ahead of the daemon, and those endings must not be taken for the owner quitting.
- **What happens at start:** when the file was last written before the server booted, up to 10
  sessions from `open` are marked **cut short** (`closedBy: "computer_restart"`), namely the most
  recent of those active in the 48 hours before the boot and not since. The boot time comes from the
  system's uptime; in tests `NEBRIO_BOOTED_AT` (epoch ms) replaces it. Restarting only the daemon
  marks none, since terminals survive it. At the very first start there is no file yet, so the
  daemon takes as open the client-started shared-terminal sessions whose last activity falls in the
  48 hours before the boot.
- A session stays marked for 48 hours counted from the boot, and daemon restarts don't clear it (it
  is kept in `cut`). The mark is dropped early if the session is used again: a prompt resumes it in
  place, as `claude --resume` in a fresh shared terminal with an unchanged session id. Otherwise it
  expires at 48 hours, and clients are sent the `chat.changed` message once more.
- The Android app keeps a cut-short session on Home, not in History. Opening it shows the whole
  history from its transcript; writing in it resumes it.
- What is left over from before the boot doesn't count as running: a holder's meta (`createdAt`) or
  a Claude Code registry entry (`startedAt`) dated before the boot is stale even if its pid is
  alive, since that pid belongs to another process now.
- **History** is what /resume would offer, across every project on the server. At start the daemon
  reads the 300 transcripts
  written most recently within the last 30 days, plus a client session's own however old, located by
  its id in any project folder. Right after that, a few at a time so the daemon stays responsive, it
  reads every remaining transcript /resume would offer and every line of `deleted-sessions.json`,
  never one that a rewind replaced. `resume-offer.ts` decides as Claude Code 2.1.316 does. Excluded
  are an agent's or a teammate's transcript, its service's own, one from `-p` or the Agent SDK, a
  /loop session, a file with no message, and one that carried on in another session. After that a
  single new `{topic:"overview.full"}` goes to every phone, rather than one message per session; the
  snapshot costs about 800 bytes per session. As before, anything among the first 300 stays the way
  /resume shows it. The daemon reads each transcript from the start until it knows the folder and
  the first prompt; past 256 KB the folder alone is enough, and it reads 8 MB at most, since a first
  prompt carrying pasted pictures can be a single line several megabytes long. From the end of the
  file it takes the title, Claude's last reply (`latestWords`, so that a card shows where things
  stopped before anyone opens it) and the folder, if the start didn't supply it.
- **Opening one starts nothing** (`…/posts` reads its transcript). **Writing in it resumes it**
  (`…/say`): the same id, in a new shared terminal, back on Home; 409 `folder_gone` when the folder it
  ran in has gone, and it stays in History. In the Android app the box's hint says so on an ended session.
- **What was a job comes back as a job.** Writing in an ended session that was a `claude agents` job,
  with settings.claudeAgents and on the subscription, starts it as `…/pick-up` does (`claude --bg --resume
  <id> --name <its title>`, the same id and transcript, and `claude agents` lists it) and types the words
  in through `claude attach`, so they're never on a command line. How it's known: Claude Code stamps
  `sessionKind: "bg"` on each message a job writes (as seen on 2.1.316, not documented), and the daemon
  reads the transcript for that as it's written in (`ranAsJob`). `runsAsJob` won't do, as it goes with
  `claude rm`. The stamp stays through a `claude rm` and on the lines of a job later resumed in a plain
  terminal; a `--fork-session` copy has none, and nor does a session whose only time as a job took no
  prompt. No stamp, or a Claude Code that stops stamping: a shared terminal, as for anything else.
  `branchedOff: true`, a copy's id, when Claude Code says it runs somewhere already. A `claude --bg` that
  fails is a 409 that says so; one that started but whose `claude attach` didn't open is 409
  `tty_occupied`, a job by now, so writing again attaches rather than starting another. Not for a held
  prompt, which only goes into a terminal. A session on another provider or carrying a switch's context
  goes in a shared terminal.
- **`POST /api/chats/{chat}/pick-up`** resumes with no prompt, so no turn, for a client that wants that.
  With settings.claudeAgents and on the subscription it's a job again (`claude --bg --resume <id>
  --name <its title>`, and `claude agents` lists it), as /resume in the agent view; else a new shared
  terminal; with no shared terminals, the daemon's own at its next prompt.
- Resuming a session for which Claude Code never wrote a transcript (its claude ended before taking
  a prompt) starts it fresh under the same id (`--session-id`), because `--resume` refuses an id it
  doesn't know.

### Claude Code's SDK (fetched, not bundled)

Anthropic's Agent SDK (`@anthropic-ai/claude-agent-sdk`) is what the daemon uses to drive Claude
Code in three cases: sessions the daemon runs itself (where shared terminals aren't possible, or
Claude Code's hooks aren't installed); the "/" list (`GET /api/shortcuts`, which also brings Claude
Code's model list); and Rewind (`forkSession`). The SDK belongs to Anthropic ("All rights
reserved"), so it isn't shipped. Installing fetches the version the daemon's lockfile pins, together
with everything else `npm ci` installs (docs/INSTALL.md). It is loaded the first time one of
those three needs it
(`daemon/src/sdk.ts`). The daemon starts and serves without it, and Codex, shared terminals,
approvals, usage and all the rest keep working.

- **Said:** `Snapshot.claude.hasAgentKit` (`false` while it is missing) and `/local/status`'s
  `claude.sdk: {installed, version, wanted}`, where `wanted` is the version this daemon pins, from
  its `sdk-version` line or its lockfile. It is checked again at most every 5 s, so an SDK fetched
  while the daemon is running gets used without a restart.
- **When the SDK is missing:** a request that needs it gets 409 `agent_kit_absent`, whose message
  says how to get it: "Claude Code’s SDK isn’t installed on this server. Run nebrio setup again:
  it installs the daemon’s packages with npm." On a Mac the message says "this Mac".
  `GET /api/shortcuts`, `POST /api/chats/{chat}/go-back`, and `POST /api/chats` or `…/say` for a
  session the daemon would run itself give this answer before anything is created or queued. A
  prompt that reaches such a session by another path (auto-continue) isn't sent: the session
  receives an error notice "Not sent. <the message>" and stays idle. The model list falls back to
  the built-in one.
- **What a client should do:** display the message. Until the server has the SDK, there is no point
  in the client retrying. While `claude.hasAgentKit` is `false`, a client that understands it may
  hide Rewind and the "/" list.

### Hooks

Installed by the integration step (`POST /local/integration/install`). `daemon/src/hooks/` (connected
in `daemon/src/hooks.ts`).

An allow comes only from a person's answer: no paired device, nobody answering in time, the
terminal answering, Claude Code hanging up, or an answer the daemon doesn't know is no decision
(`{}`), never an allow. The one allow the daemon gives by itself is PreToolUse's, for Read of an
attached file.

**Global `http` hooks** are registered in `~/.claude/settings.json`, each one pointing at
`http://127.0.0.1:47322/hooks/<secret>`. Entries are recognised by that URL prefix, so uninstalling
removes precisely those entries and no others. `SessionStart` alone is a `command` hook, recognised by its script's name (below).

| Hook | Timeout (s) | Required | What it does |
|---|---|---|---|
| PermissionRequest | 660 | yes | An approval (see Approvals). For a plan approval, the answer echoes the plan back as `updatedInput`, because an interactive plan dialog closes only that way. |
| PreToolUse | 10 | yes | For a Read of a file that was attached, answers `allow` (see Attachments). While “Always use isolated agents” is chosen, answers `deny` to Claude Code's sub-agent tool (see Sub-agents sent to isolated sessions). For everything else it only observes. |
| PostToolUse, PostToolUseFailure, UserPromptSubmit, Stop, Notification, SessionEnd | 10 | yes | Observes |
| SessionStart | 5 | yes | A `command` hook. The answer is the isolated sessions' note, or nothing (see The note at a session's start) |
| StopFailure | 10 | no | Claude Code fires it instead of Stop when an API error ended the turn (with its `error`, `error_details`, `last_assistant_message`). The session stops `resting` with `heldUp` (see Account); because its message is Claude Code's error, `latestWords` is left unchanged. |
| SubagentStop | 10 | no | An agent's turn ended (`agent_id`, `last_assistant_message`, `background_tasks`). It ends that agent, unless it waits on its own background work (see Agents and workflows) |
| PermissionDenied | 10 | no | Matcher `*`; auto mode's classifier refused a call (`tool_name`, `tool_input`, `tool_use_id`, `reason`). The call goes on the session's Blocked tab (see Blocked calls), and the daemon answers `{}` |
| Interrupt | 10 | no, and only on Claude Code 2.1.335 or newer | The main agent's turn was stopped (`source`: `user`, `session` or `system`; `reason`; `via`: `terminal` or `client`). The turn's line in the chat says who (see Stopped turns), and the daemon answers `{}`. A subagent's is ignored |

- **Matcher:** `*` on PermissionRequest, PreToolUse, PostToolUse, PostToolUseFailure and
  PermissionDenied.
- **SessionStart** runs `<support>/bin/nebrio-session-start.sh`, since Claude Code calls no `http` hook there (measured on
  2.1.348: "HTTP hooks are not supported for SessionStart"). The script posts the event to the same address with `curl`, for at
  most one second, and prints the answer only when it's whole and exactly a `SessionStart` one with `additionalContext`; else, and with
  the server or `curl` or the script itself gone, nothing, with exit code 0. The secret is in the script (0700), not in the settings
  file or on a command line. An install from before, whose `SessionStart` is an `http` entry, counts as installed, and is brought up
  to date when the daemon starts, where every required hook is still there (not by a daemon on its own `NEBRIO_SUPPORT`):
  whoever took one out keeps it out. Uninstalling deletes the script.
- **Optional hooks** are installed together with the others, and added to an older install when the
  daemon starts (at the same moment the shell block is rewritten; not by a daemon running on its own
  `NEBRIO_SUPPORT`). The integration counts as installed even without them, so an older install
  never looks disconnected.
- **Interrupt** is named only while the installed Claude Code knows it: 2.1.334 and older open a
  "Settings Warning" dialog at start, waiting for a key, for a settings file that names a hook event
  they don't know. Installing adds it when the installed Claude Code (its file's name, else
  `--version`) is 2.1.335 or newer, and takes ours out when it is older, keeping anyone else's. The
  daemon checks again when it starts and every minute after, so an update or a downgrade is followed
  (not by a daemon running on its own `NEBRIO_SUPPORT`). When the version can't be read, the entry
  is left as it is.
- **SDK sessions:** the daemon knows the ids of the sessions it runs through the SDK and disregards
  any hook call naming one, since the SDK itself already delivers those sessions' events and
  approvals.
- **Subagents:** hooks from a subagent (`agent_id` set; `session_id` is its main session's) say what
  that agent is doing (see Agents and workflows). They create no tool events of their own.

**The shell function.** Integration adds a marked block to the owner's shell startup file:
`~/.zshrc` for zsh (inside `ZDOTDIR` if set) and, on Linux, `~/.bashrc` for bash (`platform.ts`,
`shellRc`); other shells get nothing. The block defines a `claude` function that runs `nb run "$@"`
when stdin and stdout are both a terminal, and plain `claude` otherwise, or when `nb` exits with 97.
`NEBRIO_OFF=1` or `command claude` bypasses it. On a Mac the block also adds `~/.local/bin` to
`PATH`, which a Mac doesn't do on its own. At start-up the daemon rewrites the block so it points at
the daemon's own `nb`; uninstalling removes it byte for byte.

**The status line tap** writes the status JSON of each session to
`<support>/statusline/<session_id>.json`, whatever status line the owner has:

- For a bash script that reads `input=$(cat)`, a marked block goes in right after that line.
- Every other kind of status line command (for example ccstatusline started with npx, a Python
  program, a one-line inline command, or a script that takes its input some other way) is put inside
  `bash "<support>/bin/statusline.sh" --then <the command, base64>`. The wrapper copies the incoming
  JSON, hands that same JSON to the owner's command, and prints whatever the command prints.
  Uninstalling puts the original command back unchanged.
- With no status line at all, Nebrio's own silent one is used.

**`settings.json`** first gets a backup in `<support>/backups`, and is then written back via its
real path, so a dotfiles symlink remains a symlink. Its previous mode is kept (it can contain `env`
keys and the hook secret); a newly created file gets 0600. At start the daemon also moves hooks that
point at it but carry a different secret (a lost `hook-secret` file, an image built with one) over
to the current secret, at the same time as it adds the optional hooks (not for a daemon on its own
`NEBRIO_SUPPORT`).


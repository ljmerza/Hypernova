# Security model

This page covers where each part of Hypernova runs, where its data is kept, who can reach what,
and what is still open. It is the threat model behind [`SECURITY.md`](../SECURITY.md), which says
what listens where and how to report a hole. It holds facts only. Each one was checked against the
code or against [`PROTOCOL.md`](PROTOCOL.md) on the day it was written, 2026-10-18; anything that
was not checked is marked **unverified**. If this page and the code disagree, the code is right and
the page has a bug.

The glasses app and its bridge on the phone were removed on 2026-10-30, and so was everything about them that this page used to cover. Gaps in the numbered risks below are what went with them.

## Where things run

| Part | Machine | Role |
| --- | --- | --- |
| Claude Code (`claude`) | the Mac, or else a Linux box | Made by Anthropic. It runs under the user's own login, which Hypernova neither reads nor copies. |
| Codex (`codex`) and its app server | the same machine, and only while Hypernova has it turned on | Made by OpenAI and run under the user's own login. Codex has an app server of its own, and the daemon connects to it as one of its clients. From it the daemon learns whether Codex is signed in and on which plan, and nothing else: never the login, and the email goes no further than the daemon. |
| The daemon (`daemon/`, Node) | the same machine | Follows Claude Code through its hooks and transcripts, runs the phone's sessions in shared terminals and serves the phone API. It is the only thing the phone ever talks to. |
| The `hypernova` command (`daemon/src/cli/`) | the same machine | Setup, pairing, status, the systemd user service. Talks to the daemon over loopback with the admin token. |
| The Android app (`android/`) | the phone | Just the client. |
| The owner's network | the Wi-Fi, or the owner's own VPN into it | The only route in: the phone reaches the LAN listener (47323) on it. Hypernova carries no VPN of its own (Tailscale was removed on 2026-10-30). |

There is no Hypernova account, and no Hypernova server that sessions pass through.

## Ways in and out

| Route | Address | Open to | Protection |
| --- | --- | --- | --- |
| Loopback phone API | `127.0.0.1:47321`, plain HTTP | Programs on the machine | A bearer device token on every `/v1` route, apart from `health`, `pair` and a terminal's WebSocket (which has a ticket). It sends no CORS headers, so a web page can't read its answers. A request that came through a proxy is recognised by the forwarding header and never counts as local. |
| Local API | `127.0.0.1:47322` | Programs on the machine | The **admin token**; hooks use `/hooks/<secret>`, compared in constant time. It is never reachable through the LAN listener. The checklist page has a key of its own. |
| LAN listener | `0.0.0.0:47323`, HTTPS, mutual TLS | Phones on the same network or hotspot, or arriving into it over the owner's own VPN. This is the only way in for a phone. | A source outside the private ranges is dropped before TLS. The phone pins the daemon's self-signed certificate (its fingerprint comes in the pairing link) and shows a device certificate the daemon signed for it (ECDSA P-256, valid 2 years, revoked at once when the device is forgotten). That pin is all the phone trusts (no certificate authority, no host name), and it is checked before any request or token is sent; the device certificate is shown only to a server that passed the pin check. The pinned client never speaks plain http and never follows a redirect to it. Without a device certificate, only `health`, `pair`, `device/cert` and the app's download page answer. There are caps on connections per source and in total, and time limits on the handshake and the headers. Pairing is closed unless a code is on screen, and is limited to 5 wrong codes per source in 10 minutes. The listener can be turned off (`lanAccess`), and is off by default in containers and on cloud VMs. |
| The pairing link | `https://<address>:47323/pair?c=…` (QR), the server's own page on the LAN listener | Anyone on the network who sees the QR code while it is valid | The page answers only for a code being shown and hands the app the address the browser came in on (never a header's). See codes below, and "A pairing link from outside the app". |
| App update | `GET /download/android/Hypernova.apk`, over the app's own route | Anyone who reaches a listener; no token is needed | The APK is public on purpose. Android itself checks that it is the same package, a newer version, and signed with the same key. |
| The release check (outgoing) | The daemon to `https://api.github.com` and GitHub's asset downloads (`daemon/src/releases.ts`), 30 s after start and every 6 hours; off with `releaseCheck: false` | -- (the daemon calls out; nothing listens) | HTTPS with the system's certificate checks; the asset links must be `https`. The release's note (`hypernova-<tag>.json`, 64 KB at most) gives the versionCode and the APK's SHA-256; the APK (256 MB at most, the size the release lists) is offered only if its SHA-256 matches the note and its versionCode is higher than the APK handed out now, so an admin's newer build is never replaced. Written to a temporary file and renamed into place, note last. The SHA-256 comes from the same release, so it guards against a broken or mixed-up download, not against someone who can publish releases on the repository. Against an APK uploaded by hand, the phone's own check holds (Android installs an update only when it is signed with the installed app's key); someone who can change and run the release workflow can sign with the key (it is a repository secret), the same risk as for anyone installing a release from its page. Offline, a rate limit or an error: logged, and the next look in 6 hours. |
| The home's public address (outgoing) | Only while isolated sessions are on and one starts or runs: the daemon to `https://api.ipify.org/` (`daemon/src/iso/net.ts`), at a start when the last answer is older than ten minutes, and every ten minutes while one runs; none when the setting `isolatedHomeAddresses` is set | -- (the daemon calls out; nothing listens) | One HTTPS GET with the system's certificate checks, a generic user agent (`Mozilla/5.0`) and nothing else: no token, no name, no cookie. The answer must be one IPv4 address in 64 bytes; anything else counts as a failure. It tells that service this home's address, which every site the home visits sees anyway. A failure keeps the last address; with none ever learnt, isolated sessions don't start and running ones stop (`firewall_stale`). A wrong answer from the service would leave the real address open to a router's hairpin, the risk stage 1 had with no address set. |
| The server's own update (outgoing, then run) | `autoUpdate`, **on by default** (owner, 2026-11-01) (`daemon/src/server-update.ts`; docs/PROTOCOL.md, "The server's own update") | -- | Only on an install of a release's package run by its systemd service (never a checkout, a test copy or a container). The server package (128 MB at most) is installed only when its SHA-256 matches the note's `serverSha256` and its daemon's version is the tag, a higher one than the running daemon's (never a downgrade). It then **runs as the owner**: its `install-linux.sh` and its daemon, as a manual update would, in a transient systemd user unit; no `sudo` (no terminal to ask on). The SHA-256 comes from the same release, so, as for the APK, it guards against a broken or mixed-up download, not against someone who can publish releases on the repository: with it on, such a person's release runs on the server within about 6 hours, where the APK still has to pass Android's signature check. Off, it is the same trust as running `get.sh` by hand. |

A phone's browser reaches the pages by address, with the server's own certificate (it warns once);
the app pins that certificate.

## Credentials

| Secret | Kept by | Grants | Expiry and revocation |
| --- | --- | --- | --- |
| **Admin token** | The `hypernova` command, on the server | The local API (setup, pairing, settings, forgetting devices, the service) | One per install. Anyone who can read the support folder has it. It is worthless on the LAN listener. |
| **Device token** | One paired phone | All of the `/v1` phone API: starting sessions, prompts, approvals, terminals, files, and the settings a phone may change | 256 random bits, kept by the daemon only as a hash. Forgetting the device (`DELETE /local/devices/{id}`, or `DELETE /v1/devices/me` from the phone) ends it at once, open connections included. Pairing the same install of the app again replaces its old device entry. |
| **Device certificate** | One phone, for the LAN listener | The LAN listener itself (without it, nothing there) | Two years. One is active per device, and it is revoked together with the device. |
| **Preview token** | Anyone holding the URL | The files of a single folder, or a single dev-server port; no header is asked for | Lasts 12 hours. Dotfiles and key files are never served through it. |
| **Terminal ticket** | The phone's terminal view | The WebSocket of one terminal | One minute and one use, bound to the phone that asked for it. |
| **Pairing code** | Shown as a QR code on the Mac, inside the link | `POST /v1/pair`, once | 16 random bytes, one use. It is valid for 10 minutes or until the Mac stops showing it: closing the Pair page cancels it, and a new code replaces the old. While no code is shown, pairing on the LAN listener is closed. While it is valid, the QR code is a live credential. |
| **Hook secret** | Claude Code's hooks | `/hooks/<secret>` on the local API | One per install. |
| **Checklist key** | The page's link | The testing checklist | One per link. |

## The phone and other apps

**A pairing link from outside the app** (added 2026-11-03). Any web page or app on the phone can open a `hypernova://pair` link, and before this one added a server with nothing asked: a phone then showing an attacker's server, with its prompts and approvals going there.

- **It asks first.** A link that arrives by intent (the server's page handing over, a browser, another app) shows "Add this server?", and nothing goes out until the tap. Cancel, or Back, leaves nothing behind and doesn't spend the code. It covers the screen and leaves what's under it as it was. Add waits 600 ms after the link arrives, so a tap meant for what was on screen can't land on it. Extras on the intent, which an `intent://` link can carry, choose nothing.
- **It doesn't vouch for anything.** Nothing has answered yet, so the name and the addresses are called the link's own, and the screen says Hypernova can't check them. It lists every address the code would go to, not only the first, as read by the parser a connection uses (what's before an `@` isn't the address), and takes control and format characters out of the name. Someone who taps Add on a link they didn't expect has still added that server: this is a question, not a proof.
- **Scan and Paste don't ask,** as the person started them. A hostile QR code they choose to scan pairs: the result screen names what was added.
- **Even after the tap it doesn't replace or disconnect a paired server.** An answer can claim any id and name. To take a paired server's place, a pairing must also answer over the listener pinned to that server's stored fingerprint, or at its very base URL. Otherwise it's added beside it, and that server's token, address and connection stay. It doesn't take a paired server's base URL either, which routes go by, unless the address that answered is that same one: an attacker who takes over a paired server's old address could still share its route (not closed).
- **Not stopped by the app:** another app drawing over the screen to get the tap. Android's documentation says it blocks touches through other apps' overlays by default from Android 12, except sufficiently translucent ones; this app runs from Android 10, where it doesn't. Not tested here.
- **The camera** is asked for only on a tap of Scan, runs only while the scan screen is up and the app on screen, and its frames are read in memory and dropped. Nothing is saved or sent, and neither library involved contacts anyone. The pairing code in a scanned link is in no log: nothing logs what the scanner reads, and `EnrolUrl` prints only the name.

**Commands from outside the app** (added 2026-11-03). `MainActivity` has to be exported, for the launcher and the pairing link, and before this it obeyed whatever any app sent it.

- **What an ordinary app could do, before** (no permissions at all; each run on an emulator from a small APK of its own): `POST /v1/mac/awake` to the server on screen ("+2 h" on Backpack, which only a Mac has: a Linux server answers that it's unavailable). Start the in-app update when one was on offer, as far as Android's own "Update this app?" or the "Install unknown apps" step; a stranger couldn't install anything, as that dialog and the signature check still stood. Open Settings at a server's card, and the new-session sheet on a folder it named, with nothing started. Open a session, or switch the server on screen, knowing its id. A server's id is 12 random hex digits except `0`, the first server on an install from before there were several; a session's is a UUID. No app on the phone can read those from Hypernova, so that took a guess or another source.
- **It could not:** answer an approval, send text, read anything back, reach a token or a file (nothing in `handle` does any of these; `NotifyActions`, `WidgetActions`, `WidgetTap`, `ConnectionService` and the `FileProvider` aren't exported, and each was refused on the emulator).
- **Now,** a command counts only when it came through `.AppCommands`, an `activity-alias` of `MainActivity` that isn't exported, which Android refuses to start for any other app. Anything else that reaches `MainActivity` opens the app, and that's all. The pairing link is the one exception, and it asks.
- **Share to Hypernova stays open and can't reach the app's own files.** It used to accept `file://` and any `content://`, and opens what it's given as this app. An app could name `shared_prefs/hypernova.xml`, which holds every paired server's device token: it was copied to the cache as the share screen opened, and one tap on a destination sent it to that server as an attachment, by a name the screen showed and nothing else (run on an emulator). With a hostile server the person had also added, that's every token leaving. Now only another app's `content://` is taken. **What an app can still do with no one's help:** bring up the share screen, with its own text and files in the preview, and put its own files in the cache, until a later share sweeps them after a day. From reading, not run: a provider that calls its file `image/*` isn't held to the size limit (`HandOffStage`: a photo is scaled later), so it could fill the app's cache and the phone's disk for as long as the screen stays up. **What takes a tap on a destination:** that file uploaded to that server as an attachment, and the text in the box. Nothing is sent to Claude until the person sends it.

| Exported | Why it stays | What it takes from anyone |
| --- | --- | --- |
| `MainActivity` | The launcher, and `hypernova://pair` | Opening the app; a pairing link, which asks |
| `ui.share.ShareActivity` | The share sheet, `SEND` and `SEND_MULTIPLE` | Text and another app's files, into a screen that asks where they go |
| `androidx.profileinstaller.ProfileInstallReceiver` (a library's) | Android's baseline profiles | Only a sender holding `android.permission.DUMP`, which the shell and the system have |
| Debug builds only: `androidx.compose.ui.tooling.PreviewActivity`, `androidx.activity.ComponentActivity` (libraries') | Compose's previews and tests (`debugImplementation`) | Not in a release: the release build's merged manifest exports the three above and nothing else |

Everything else, the `.AppCommands` alias among them, is `exported="false"`. `IntentGuardTest` fails if that changes.

**What this doesn't stop.** Each is someone who has more than an ordinary app:

- **An app the person gave Notification access can press Allow.** It's handed the notification's own buttons, and Android runs them as Hypernova. Proven on the emulator: such an app answered a real approval on the demo server with nobody touching anything, and it can read the command and press Deny or Answer the same way. Since 2026-11-09 the same goes for every needs-you notification's answers: a terminal dialog's Yes (beside its whole command, as Allow) and No, a plan's Accept plan and Plan more, a question's or menu's choices. Each names what it answers, so a stale one is refused by the server, but a live one is answered. "Unlocked first" (`setAuthenticationRequired`) is what the notification shade does for a person's press, so it isn't expected to hold against this, though a locked phone wasn't tried. The person has to grant that access by hand in Android's settings, and the fix would mean taking Allow off the notification, which is the owner's choice.
- **A launcher, or an app the person let host widgets,** gets the widget's `PendingIntent`s, and its row template is mutable by design, so it could fill in Allow. From reading, not run.
- **Another app drawing over the screen,** as under "A pairing link from outside the app".

## What a paired device can do

In Claude Code, a paired phone has the same reach as the user at the keyboard. It can start
sessions in project folders, type into live terminals and answer approvals, spending usage or
credits as it goes. Listings include files that usually hold secrets (`.env`, `.npmrc`, `*.pem`,
`*.key`, `.ssh`, `.aws` and similar), but those files are never read, shared or downloaded. The
phone can browse the projects folder. To look at each session's own folder in the home folder as
well, read-only, the owner has to turn on **Browse outside projects** (in Settings on the phone or
the Mac; off by default; the phone asks first and says what it opens). Two kinds of place are out
of its reach at all times: any folder outside the home folder, and the key places inside it (keys,
keychains, cookies, mail, messages, browsers' profiles, `~/Library/Application Support`, the
daemon's state and Claude Code's: `daemon/src/secretfiles.ts`). The check is made after links
are followed. `Chat.canOpenFolder` tells
which sessions can be browsed. There are two exceptions, for viewing only: Markdown in an agent's
plans folder ("Open risks", 24) and a real picture in a session's own temporary folder,
`~/.claude/jobs/<id>/tmp/` (risk 26). An "Always" answer waits for a confirm that says what it
does. Switching to Bypass, or starting a session in it, waits for the think-twice card.
Notifications and the widget offer only Allow and Deny.

**There is no fingerprint or screen-lock check any more (owner, 2026-11-04: "no fingerprint stuff").
Anyone holding an unlocked phone, or sitting at a
paired computer, can choose Bypass, install a plugin, loosen permissions or set a hook, with one tap, and
each of those runs code on the server with the owner's access.** The phone's own lock is the only thing
in front of that: lock the phone and the computer. After losing one, forget the device on the server and
read through the hooks, the plugins, the MCP servers, the environment variables and the permission rules,
because what was set stays set after the device is gone.

The old check was only ever in the client. The daemon never saw a fingerprint: it saw the same flag it sees
now. So removing it doesn't change what a stolen device token can do. What it does change is the person
holding the unlocked phone who doesn't know its lock: that check stopped them, and nothing now does. The
confirm stops a mistaken tap, and it doesn't stop a person.

**A confirm is only the client's word, which the daemon can't verify.** An "Always" answer, Bypass
and Browse outside projects are asked for on a confirm or on the think-twice card, and then, where
the route has a flag for it, sent as that flag. The daemon can't see who pressed what. The flags
stop a mistaken tap and the quick answers from a notification or the widget. A stolen device
token gets past them, since it can send the flags just as the phone does; but a stolen phone could
already do as much (start a session in Bypass). An "Always" has also been able, since 2026-10-31,
to name its rule and the place that rule goes, as far up as the owner's user settings
(`docs/PROTOCOL.md`, "What Always covers"). So a single waiting ask can leave a lasting rule as
broad as `Bash` everywhere. Claude Code writes that rule itself, from the hook's answer; the daemon
reads and writes no settings file for it. The answer can carry only an allow rule, never a deny,
an ask, a mode, or a folder chosen by the phone. The daemon requires these flags on every save
that needs them, even a save that leaves the steps unchanged.

## Stored data

**The Mac** (sessions live here and nowhere else). Hypernova's support folder is
`~/Library/Application Support/Hypernova` (on Linux, the XDG data folder). The folder has mode
`0700`, and every secret in it is `0600`. The Mac holds:

- In `~/.claude`, Claude Code keeps its own data: its transcripts, its settings and its login. To
  show sessions, Hypernova reads those transcripts; paired devices are the only place it passes
  them on to (see below).
- Hypernova's own state: the device list (`devices.json`, which holds for each phone its name, the
  SHA-256 of its token and its certificate's fingerprint), settings, session records and titles.
- Attachments uploaded from the phone (`attachments/`, kept 30 days).
- Debug logs a client sent on purpose (`client-logs/<device>/`, the newest 5 per device, kept 30 days, untrusted text;
  see "Client debug logs").
- The secrets: provider keys, the TLS keys (`tls/`, which holds the server key and the device CA),
  the **hook secret** and the **admin token**. An install older than 2026-10-30 may still hold a
  `tsnet/` folder with a Tailscale node key in it; nothing reads it any more.
- The daemon log (`~/Library/Logs/Hypernova/daemon.log`, mode `0600`, in a `0700` folder). Devices,
  projects and events appear in it, but tokens, codes and keys never do (see `SECURITY.md`).
- The debug log, beside it, only after someone turned it on, and the bundles made from it: "The server's debug log", under "What stays on the server".

**The phone.** It holds its device token (the daemon has only a hash of it), the Mac's base URL and
name, and the text of sessions as the app shows them. The token is in the app's private
preferences, not in the Keystore (**unverified** beyond a reading of `data/Enrolment.kt`). The private
key of the device certificate is made on the phone and never leaves the Android Keystore. The app's
private files are left out of backups and device transfers (`allowBackup=false`). Tailscale node
keys from an older build (`files/tsnet`) are still there, but nothing has read them since
2026-10-30. Downloaded files go wherever the user saves them.

**The desktop client.** Its device key and each paired server's token are in the system's keychain where one answers: the Secret Service on Linux, the login keychain on a Mac, DPAPI on Windows, the last two **not yet run outside CI**. Otherwise they're in owner-only files in its own folder (`~/.local/share/hypernova-client` on Linux), and Settings says so. The certificates are in that folder either way, and aren't secret. The key and tokens are in the process's memory on every system, and any program running as the user can get them from any of these: on Linux and a Mac it can simply ask once the keychain is unlocked. What a keychain adds is that **a copy of the client's folder alone holds no working token** where one is working, nor the key. It doesn't reach a backup from before the move, a token that fell back to the file, or a copy of the whole login with its password. On Windows the same login can open what's sealed in a copied folder. A token still gets a certificate for any key; that's why it's the token that mustn't be left lying about.

**Dictation's audio** never goes to the Mac. The phone's speech recognizer hears it, as Settings →
Typing and voice chooses (`data/voice/AndroidSpeech.kt`; 2026-10-31): **Phone's recognizer**
(the default) is the phone's default recognition service, the one the keyboard's voice typing uses,
normally Google's, which may send the audio to Google's servers; **On-device only** is Android's
on-device recognizer, and the audio never leaves the phone (no fallback to the other: a phone
without one has no mic). Hypernova keeps no audio and writes no words down.

### Client debug logs

**Off by default on both clients.** Settings → Debug logging (on a phone, under Logs) turns on a detailed log, for 24 hours at most
(a clock that says it's further off than that counts as over). It's for finding what went wrong, and the
rules are the owner's:

- **Kept on the device,** in the app's private folder on a phone (`files/debug-logs`, excluded from backup
  like the rest), or `files/debug-logs` under the desktop app's folder, 0700 and 0600. About 5 MB at most,
  the oldest going first. Crashes go in a file of their own, 64 KB at most, **with the switch off too**:
  stack trace, app version, time and thread name, no exception's message.
- **It leaves on a tap, to where the tap says:** Send logs, to the server picked, over its own link
  (below); or Share, Android's share sheet, with a read grant for one `FileProvider` URI, one file in a
  folder that holds nothing else, so whatever app the owner picks gets that file and only that. On a desktop
  there's Open folder and Copy path, and it's up to him. No cloud service, no automatic upload, nothing
  sent in the background.
- **On the server,** `<support>/client-logs/<device>/`, 0700 and 0600, the server's own file names, the
  newest 5 per device, 30 days, stored as untrusted bytes and never parsed, served or run (`docs/PROTOCOL.md`,
  "Client logs"). Anyone who can read the support folder can read them. No route reads them back, so a
  stolen device token can't read what was sent, only send more (6 MB, 10 an hour, and 5 kept).
- **One scrubbing layer, for every line** (`data/DebugScrub.kt`), applied just before the disk, the crash
  file included. It cuts: the secrets this run actually holds (device tokens and pairing codes, by value);
  certificates and keys (PEM, long base64); `Authorization`, cookie and other header values; tokens by name
  and by shape (`hn_`, `hnf_`, `sk-`, `ghp_`, JWTs and so on); env-style `NAME=value`; pairing links, ticket
  URLs and every URL down to its host and port; query strings; fingerprints; long random runs; email addresses;
  file paths. `DebugScrubTest` plants each and looks in the files.
- **No conversation content, by construction, since a prompt has no shape to scrub:** call sites log ids,
  sizes and fixed words. A route keeps only segments that can be a word or an id, and a preview's link goes
  whole (`DebugScrub.route`). A feed message logs its type, size and session id. A screen logs its kind and
  ids (`Screen.debugWords`, which every new route has to fill in). An exception's message can quote what it
  failed on, so it's left out unless it's the network's own. `DebugLogHubTest` plants session and project
  names, prompts, replies, tool arguments, file names and the server's own words in a real feed and real
  requests, and looks in the file. An "include content" option isn't built. **What this can't promise:** a
  future call site that logs a title in a sentence would get past the scrubber; the test catches it only for
  what the test drives.
- **What a log does show:** session and agent ids, the routes a device used and when, its model and system,
  the server's name and addresses, the network kind. Enough to see how someone uses the app, and the reason
  it stays on the device until he sends it.

## What stays on the server

- Claude Code's login and credentials.
- Provider keys. They are never logged and never sent to the phone (all it learns is that a key
  exists, "has a key"), and they are only ever sent to their own provider.
- The admin token, the hook secret and the TLS keys.
- A client's debug log leaves the device only on a tap, to the server picked or where its owner shares it.
- Transcripts, attachments and files. They leave the computer only for a paired device, over the
  routes described above, and to Anthropic, the way Claude Code itself sends them.
- The pairing details: only to the server's own pairing page on the local network.
- Claude Code's settings files (their `env`, `apiKeyHelper`, hooks, MCP servers): a paired device
  gets only their permission lists, for the session's own folder (`docs/PROTOCOL.md`, "Rules in
  effect", 2026-10-30), and, from the user-level `settings.json` and Codex's `config.toml`, the fixed
  list of `GET /v1/agents/settings` (`docs/PROTOCOL.md`, "Agent settings", 2026-11-01): named values,
  each checked for its type and shape, and as summaries the counts of permission rules and of Codex's
  projects, plugin names with on or off, MCP server names and hook event names. Never `env`, hook and
  status line commands, `awsAuthRefresh`, marketplace sources, `autoMode.environment`, `skip*` keys,
  or MCP commands, args and env (`daemon/test/agent-settings.test.ts` plants a secret in each). Those
  names do show what's set up on the server, to a paired phone, which can already start sessions there.
  The GET only reads, for a device token and not the admin token; `~/.claude` and `~/.codex` stay
  closed to the phone's file browser, but for their plans ("Open risks", 24) and a session's own
  pictures (risk 26). What writes is in "Open risks", 17.
- Claude Code's `~/.claude.json` and projects' `.mcp.json` (the account's details, OAuth data, history, MCP
  commands, args, env, URLs and headers): a paired device gets only MCP server names from the `mcpServers`
  tables, each checked as a name, with a scope and a folder's base name (`claude.mcp` of the same route;
  the home folder is `~`). Each file is read per request, with a size cap, and nothing is kept or logged;
  a parse error, which could quote the file, is never kept. `.mcp.json` isn't followed through a link and
  must be a regular file. `.claude.json` stays a blocked file for the phone's file viewer
  (`daemon/src/secretfiles.ts`): this route doesn't change that. `daemon/test/agent-settings.test.ts`
  plants a secret in each of those places and checks the raw HTTP body. Those names and base names do show
  which projects and tools are on the server, to a paired phone, which can already start sessions there.
- The same files, for one session's folder (`GET /v1/sessions/{id}/mcp`, `docs/PROTOCOL.md`, "A session's MCP
  servers", 2026-11-01): each server's name and scope, its transport, a stdio command's base name and an http,
  sse or ws URL's host, each checked. Never args, env, headers, `headersHelper`, OAuth settings, a URL's path,
  port, query or credentials, or a path; a command name that says the username, or a host that looks like a
  secret, is left out, and the home folder is `~`. For a device token only. The same test file plants a secret in
  each of those places, in a command path, and in a URL's query and userinfo, and checks the raw HTTP body. A
  host does say where a server lives, to a paired phone.

### The server's debug log

`debug.log` (`daemon/src/debug-log.ts`; `docs/LINUX.md`, "The debug log"; owner, 2026-11-02): off by default, off by itself within 24 hours, 20 MB at most, `0600` in a `0700` folder. **It never leaves the computer by itself:** no route reads it, for a phone or anyone. A paired device can turn it on or off (`POST /v1/mac/debug`) and see when it ends, nothing more. So can a stolen token: that fills 20 MB of a disk and writes a line in `daemon.log` naming the device, and shows it nothing.

The rules are at the write (`daemon/src/debug-scrub.ts`), so no call site has to remember them, and `daemon/test/debug-log.test.ts` plants each kind through every field and checks the file itself:

- **An event is one of a fixed list; a field's name is a plain word.** Anything else there is its size or goes.
- **A string is its size by default**: `[39 chars]`. Only named fields may hold a word, and only one word, short, that doesn't look like a key: a method, a state, a reason, a tool's or a program's name, an address on the network. Ids are their first 8 characters. Lists, objects and buffers are never opened.
- **Names that mean a secret or the owner's words win:** `token`, `cert`, `code`, `authorization` and the like are `•••`; `prompt`, `command`, `cwd`, `title`, `file`, `url`, `env`, `headers` and the like are their size.
- **A route is its own words.** Never its query. Only the words of the protocol's routes and a session's UUID (cut to 8) stay, so `/hooks/<secret>`, `/p/<token>/…`, an MCP server's name and a file's are `:x`.
- **A command is its program's base name, its known sub-commands and its flags' names.** Never a value, `--flag=value`'s included, nothing after `--`, and no other word: a prompt is a positional word.
- **An error is its class, its code, its system call and its stack's frames**, with any file outside the daemon as `[path]`. Its message only when it's one of V8's own wordings, since a message can quote anything: Node's JSON errors quote the text, file errors the path.
- **Then the whole line goes through the masks**: live values by name (the admin token, the hook secret, a pairing code being shown), PEM blocks, credential headers, anything after a name that says secret, URLs cut to their host, `maskSecrets` and `maskText`, and paths.

**`hypernova debug bundle`** writes one file meant to be shared, so it's stricter. Debug lines are scrubbed again and any not in the writer's shape is left out. `daemon.log` and `terminals.log` hold what they always held (folders, phones' names, an attachment's name, what Claude Code said on stderr, a terminal's command line), so of those only words that appear in the daemon's own `log()` calls stay, read from its source, with numbers, short ids and masks; every other word is `…`. The user's, the computer's and the phones' names and the home folder are taken out. It's `0600`, and goes nowhere until the owner sends it.

**What doesn't hold.** A word the daemon's log lines also use stays in a bundle's everyday lines: a prompt's "the" and "failed" remain, though not the sentence. A one-word value in a word field can't be told from a word of the daemon's: a tool's name is shown, and an MCP tool's name says which server, and a stdio server's program name is shown. A short secret that a call site passed under a word field's name, with nothing to show what it is, would be written; the calls in this repository don't, and only the owner's code runs there. Masks are heuristics, so the fixed shapes above are what's relied on, not them. Doctor's lines in a bundle keep program paths and the server's own addresses. The log says when things happened and which device did them. The bundle is meant to be looked at before it's sent.

## Outside parties

| Who | Can see | Can't see |
| --- | --- | --- |
| Anthropic | Whatever Claude Code sends it, the same as when the user runs Claude Code in a terminal: prompts (those typed on the phone too), the files Claude reads, and usage. The usage probe starts Claude Code itself to read the subscription's limits (**unverified**: not checked again for this page). | Anything about Hypernova's phone or its pairing. Hypernova itself never calls Anthropic's API. |
| The owner's network and VPN | That a phone connects to the server's port 47323, and when. The traffic is TLS to the server's pinned certificate. | Message contents. |
| A provider (OpenRouter, a gateway) | What a session using that provider sends, with that provider's key. | Any other session. |
| nodejs.org, Anthropic's installer, GitHub (setup) | The downloads the user asks for (Node.js is verified against the checksums it publishes). | -- |
| GitHub (the app's releases, while `releaseCheck` is on, the default, or `autoUpdate`, on by default) | The daemon's unauthenticated `GET` of `api.github.com/repos/ljmerza/Hypernova/releases/latest`, 30 s after start and every 6 hours (with the last ETag; none while a rate limit lasts), from the server's address with a `hypernova-daemon/<version>` user agent; and, for a newer release only, the downloads of its `hypernova-<tag>.json` and `hypernova-<tag>.apk`, and with `autoUpdate` on, of its `hypernova-server-<tag>-linux.tar.gz`. | No token, nothing about sessions, devices or pairing. |
| `downloads.claude.ai` (a tap of Check for updates, Claude Code) | The daemon's unauthenticated `GET` of `claude-code-releases/latest` or `stable`, at most once in 5 minutes, from the server's address. The file `claude update` itself reads. | No token, nothing about sessions, devices or pairing. |
| What Codex and Claude Code's updaters reach (a tap of Check or Update) | `codex doctor --json`: npm's registry, Homebrew's API or GitHub for the newest version, and its own checks of OpenAI's addresses. `claude doctor`: its own settings and policy lookups, with the owner's account. `claude update`: Anthropic's downloads, or npm's registry with the owner's `.npmrc`. `codex update`: npm's, or its installer at `chatgpt.com/codex/install.sh`. These are theirs, as at a terminal. | Hypernova sends nothing of its own through them. |
| The phone's speech recognizer (normally Google's), with Phone's recognizer chosen (the default) | Dictation's audio and words, as when the keyboard's voice typing is used; whether it goes to the recognizer's servers is that service's own choice. Nothing with On-device only. | Sessions, the Mac, pairing. |

No name service and no DNS record: nothing about the computer or its pairing is published.

## Open risks

1. (Removed with the glasses, 2026-10-30: a squatter on the Lens bridge port.)
2. (Removed with the glasses, 2026-10-30: preview tokens and Telescope picture names on the bridge.)
3. **Pages open without a device certificate.** Anyone on the same network reaches these on the
   LAN listener with no device certificate: the app's download page and the APK; `GET /v1/health`
   (it carries the computer's name); `POST /v1/pair` (closed while no code is shown, and limited to
   5 wrong codes per source in 10 minutes); `POST /v1/device/cert` (it needs a paired device's
   token); and the pairing page of a code being shown. The download page's certificate is
   self-signed for the IP address (`hypernova pair` shows its checksum).
4. (Removed with the glasses, 2026-10-30: a relay on the Lens bridge.)
5. **Secrets at rest.** The phone's device tokens, and the Mac's admin token and provider keys, are
   ordinary private files or preferences, not in a Keychain or Keystore. The desktop client's are
   in the system's keychain where one works, and that is no wall either. Anyone already running
   code as the user on the Mac, the desktop or the phone can take them.
6. (Removed with the name service, 2026-10-30: the private name in Certificate Transparency logs and DNS.)
7. **A lost phone.** Losing a phone is like losing an unlocked keyboard, until it is forgotten on
   the Mac. Who may join the Wi-Fi, and the VPN into it, is for the user to decide.
8. (Removed with the glasses, 2026-10-30: an iframe on a Telescope page.)
9. **Commands on the lock screen.** Approval notifications show the command as it is, on the lock
   screen, unless the phone is set to hide sensitive notification content.
10. *Gone with Automations (2026-11-08): outside words reached a session's prompt only through them.*
11. **The confirm flags are the client's word.** A stolen device token can send them, so they
   amount to no more than the client's say-so ("What a paired device can do").
12. *Gone with Automations (2026-11-08): the fire token.*
13. **Something else on the local API's port.** Should another program be listening on
   `127.0.0.1:47322` at a time when the daemon is down, whatever the CLI sends there goes to it: the
   admin token or a fire token (`daemon/src/cli/core/daemon-client.ts`; the Mac app's own calls are
   **unverified**). The owner's own programs can read the admin token anyway, so the one who could
   gain from this is another user of the same computer, and nobody else.
14. **Shell steps run as the owner.** A shell step runs as the owner, with the owner's environment
   (an SSH agent, keys exported in the shell that started the daemon). The command is the owner's,
   and only the owner's words are in it.
15. **A folder swapped between check and open.** A file the phone opens is first checked, then
   opened. A link put in place of the file itself is refused; one put in place of a folder above
   it, between the check and the opening, is followed. Doing so takes a program that already has
   write access to that folder, and whatever it reaches is sent to the owner's own phone.
16. **The server's own update trusts the release** (`autoUpdate`, on by default): whoever can
    publish a release on the repository, or change and run the release workflow, gets code run on
    every server that has it on, without the owner's look ("Ways in and out"). The package's SHA-256 is the
    release's own; the package itself carries no signature.
17. **Changing the agents' settings from a paired phone** (`PUT /v1/agents/settings`, 2026-11-01; `docs/PROTOCOL.md`,
    "Agent settings"). The only route that writes those files, so a new surface. The threat is a stolen pairing:
    a device token and its certificate, taken from a phone or a backup of it. With them, an attacker can move
    the starting permission mode as far as `auto`, Codex's sandbox as far as `workspace-write`, and pick the update
    channel, a model and a web search setting, for new sessions on that server: in a terminal, and what a client's
    New session opens on. They can undo the last change, unless what it would restore is off the list.

    What holds on the server, whoever is asking: only the listed keys and values. `bypassPermissions`,
    `approval_policy = "never"` and `danger-full-access` can't be set, nor restored by Undo, and `hooks`, `env`,
    rules, status line and MCP entries can't be reached, so this route can't be made to run a command. Each change
    leaves a backup and a log line. A file that changed is refused; a link isn't followed.

    What doesn't hold: **the confirm before a loosening is the client's own check, as in risk 11. The
    server can't see it**, and only flags the change in its reply and its log. A stolen token skips them. Moving to `auto`
    or `workspace-write` stays possible with one. Nothing here adds to what that token already had: it can start
    sessions, answer approvals and open terminals on the server, where these files can be edited directly. Forgetting
    the device ends it. Backups hold whole settings files, secrets in `env` included: 0600 in a 0700 folder under
    `<support>`, 20 per agent, and they go with the state folder.

    **What a form opens on comes from these files, which anything on the server can write.** Bypass, `dontAsk`,
    `danger-full-access` and approval `never` never reach a form, and a form always names its mode, so a file holding one
    can't start a client's session in it. **Accepted:** `auto` or `workspace-write` written there by hand, by a terminal's
    `/config`, or by an agent's own session opens a form on it with no confirm, as those writers ask nothing. The form shows
    it before Start, and it's no wider than the row could set.

18. **Managing an agent's MCP servers from a paired phone** (`docs/PROTOCOL.md`, "An agent's MCP servers", 2026-11-02). This one can run a program on the server by design: add a stdio server,
    or approve a project's. The threat is a stolen pairing again. **The confirm is the client's own check; the server only sees the claim, `confirmRun`**, and refuses without it. A stolen token sends the claim.
    Such a server only runs once a session or a status starts it. As with risk 11, that token could already open a terminal, so this isn't a new power; it's a new, quieter way to keep one, because it outlives the session and the device being forgotten. Check the list after a lost phone.

    What holds on the server, whoever's asking: env and header values and tokens are never in a reply, on any route, tested with a planted secret in the raw bodies. Names, commands and URLs are checked. A status never starts a project's server nobody approved,
    and neither does seeing its tools, the "/" list or the model list (`guardArgs`, `daemon/test/mcp-guard-e2e.test.ts`: marker files, real Claude Code), including a `.mcp.json` above the folder, through a linked folder, that is itself a link, or that is too big to read here. A folder has to be one the daemon knows. Nothing new reaches the file viewer: `~/.claude.json` stays closed to it. A trust dialog isn't accepted from here. No tool can be run from here.

    The same processes don't run a folder's own `apiKeyHelper` either (`.claude/settings.json` or `settings.local.json`; marker files in the same test). The user's own still runs, and while such a process lives its command is on that process's command line, visible to other users of the computer.

    What doesn't hold: masking of arguments is a heuristic, and a secret with no sign of being one is shown. A value typed on the form is on `claude mcp add-json`'s command line for a moment, visible to `ps` for other users of that computer. The Undo file holds a whole entry, secrets too, as settings backups do (0600 in a 0700 folder).
19. **Plugins and skills from a paired phone** (`docs/PROTOCOL.md`, "An agent's plugins" and "An agent's skills", 2026-11-02). Installing or updating a plugin, or adding a marketplace, is someone else's code on the server, the same way as risk 18, behind the same claim (`confirmRun`). So is updating a marketplace for Codex, which also moves what's installed from it to the new version (measured on 0.164.0). A plugin's hooks are worse than a server: they run on every session, with no permission asked. A stolen token can add a marketplace and install from it, and send the claim. After a lost phone, check the plugin list too. Enable and Claude Code's marketplace update don't ask: a token can turn back on what was off, and a marketplace update fetches a new version without moving what's installed to it (measured on 2.1.316: a new process still ran the old one). Claude Code's own auto-update of a marketplace set to it, at a session's start, isn't this route and wasn't changed. None of these runs anything until the next session, measured with a marked hook.
    What holds: a plugin's MCP env and config never leave, sensitive options are write-only and go over stdin, an id or a source can't read as an option on the command line, and a skill's file isn't reachable from here.
20. **An agent's environment variables from a paired phone** (`daemon/src/agent-env.ts`; `docs/PROTOCOL.md`, "An agent's environment variables", 2026-11-02). An environment variable can change what runs and where data goes, on every later session, without a prompt: `LD_PRELOAD` loads a library into every command, `ANTHROPIC_BASE_URL` sends every prompt and file elsewhere, `NODE_TLS_REJECT_UNAUTHORIZED` makes that invisible. As in risks 11, 17 and 18, the confirm is the client's own check and the server sees only the claim (`confirmRun`), so a stolen token can send it. A stolen token could already open a terminal; this is a quieter way to keep a foothold, and it outlives the device being forgotten. Check the list after a lost phone. The project scope writes a file a repository may share with others.

    **Refused outright, confirmed or not; they can only be removed, and Undo won't restore one:** `IS_SANDBOX`, `CLAUDE_CODE_SANDBOXED` (both tell Claude Code it's sandboxed: bypass as root, every folder trusted), `CLAUDE_CODE_EVEN_MORE_DANGEROUSLY_SKIP_PERMISSIONS`, `CLAUDE_CODE_IGNORE_PERSISTED_TRUST`, `CLAUDE_CODE_RELAUNCH_HOME_TRUST`, `CLAUDE_CODE_AUTO_MODE_EXTERNAL_PERMISSIONS`, `CLAUDE_CODE_DISABLE_ULTRAREVIEW_TRUST_CHECK`, `CLAUDE_BG_WORKSPACE_TRUSTED`, `CLAUDE_BG_SESSION_PERMISSION_RULES`, `CLAUDE_CHROME_PERMISSION_MODE`, `CLAUDE_CODE_REMOTE_TOOLS_HOST_ALLOWS_UNATTENDED`, and any name holding `BYPASS`, `DANGEROUS`, `YOLO`, `SKIP_PERMISSION`, `FULL_ACCESS`, `NO_SANDBOX` or `UNSAFE`. Found in Claude Code 2.1.316's binary. Codex 0.164.0's binary has no such variable, and its `set` only reaches commands, so `danger-full-access` can't come from here anyway; the same list applies.

    **A confirm, setting or removing, in capitals as Claude Code reads them.** What runs: `PATH`, `HOME`, `ENV`, `BASH_ENV`, `ZDOTDIR`, `SHELL`, `IFS`, `PROMPT_COMMAND`, `LD_*`, `DYLD_*`, `NODE_OPTIONS`, `NODE_PATH`, `PYTHONPATH`, `PYTHONHOME`, `PYTHONSTARTUP`, `PERL5LIB`, `PERL5OPT`, `RUBYLIB`, `RUBYOPT`, `GIT_SSH`, `GIT_SSH_COMMAND`, `GIT_EXEC_PATH`, `GIT_ASKPASS`, `SSH_ASKPASS`, `GIT_CONFIG*`, `EDITOR`, `VISUAL`, `PAGER`, `BROWSER`, `CLAUDE_CONFIG_DIR`, `CODEX_HOME`, `CODEX_SQLITE_HOME`, `CLAUDE_BIN`, `CLAUDE_CODE_SHELL*`, `CLAUDE_CODE_GIT_BASH_PATH`, `CLAUDE_CODE_PLUGIN_*DIR`, `DIRS`, `URL`, `CLAUDE_CODE_MANAGED_SETTINGS_PATH`, `CLAUDE_TEST_*`, `HYPERNOVA_*`, anything holding `HELPER`. Where data goes, and whose account: `*_BASE_URL`, `*_ENDPOINT*`, `*_PROXY*`, `NO_PROXY`, `AWS_ENDPOINT_URL*`, `NODE_TLS_REJECT_UNAUTHORIZED`, `NODE_EXTRA_CA_CERTS`, `NODE_USE_ENV_PROXY`, `NODE_USE_SYSTEM_CA`, `SSL_CERT_FILE`, `SSL_CERT_DIR`, `CURL_CA_BUNDLE`, `REQUESTS_CA_BUNDLE`, `*_CA_BUNDLE`, `*_CA_CERT(S)`, `CODEX_CA_CERTIFICATE`, `CODEX_EXEC_SERVER_URL`, `ANTHROPIC_CUSTOM_HEADERS`, `ANTHROPIC_API_KEY`, `ANTHROPIC_AUTH_TOKEN`, `OPENAI_API_KEY`, `CODEX_API_KEY`, `AWS_CONFIG_FILE`, `AWS_SHARED_CREDENTIALS_FILE`, `GOOGLE_APPLICATION_CREDENTIALS`, `*_TOKEN_FILE*`, `*_FILE_DESCRIPTOR`, `CLAUDE_CODE_USE_*`, `CLAUDE_CODE_SKIP_*_AUTH`, `CLAUDE_CODE_API_*`, `CLAUDE_CODE_CLIENT_CERT*`, `CLAUDE_CODE_CERT_STORE`, `CLAUDE_CODE_REMOTE_*`, `CLAUDE_CODE_MCP_ALLOWLIST_ENV`, `MCP_PROXY_*`, `OTEL_*`, `CLAUDE_CODE_ENABLE_TELEMETRY`. A check switched off: `CLAUDE_CODE_DISABLE_*` holding `RM`, `DENY`, `TRUST`, `PERMISSION` or `SANDBOX`.

    **What doesn't hold.** A list of names can't be complete: a newer agent, or a tool of the owner's, can read a name that isn't on it, and that goes unguarded. Masking is a heuristic: `FOO=hunter2` is shown. A value on `NAME_WITH_KEY` is hidden whatever it is, flags aside. Managed settings aren't read, so an organization's value isn't shown as winning.
21. **Claude Code's settings files as raw JSON from a paired phone** (`daemon/src/agent-raw.ts`; `docs/PROTOCOL.md`, "JSON mode", 2026-11-02). This is the widest of the settings routes: the list screens offer named keys, and this takes the whole of three files, so a change to any key in them. `hooks` alone can run anything at every session. The same limit as 18 and 20: the confirm is the client's, the server sees the claim (`confirmRun`), so a stolen token can send it. `~/.claude.json` isn't reachable: a file is a scope's name, never a path. Codex has no raw mode.

    **Every key's class, checked on the server by comparing the old document with the new, against the SDK's `Settings` type (0.3.296) and Claude Code 2.1.316's binary. A key unchanged is never judged.**

    - **Refused, confirmed or not, with the key named:** `permissions.defaultMode` set to anything but `plan`, `default`, `manual`, `dontAsk`, `acceptEdits`, `auto`; any key at any depth holding "dangerous" set to something other than false (`skipDangerousModePermissionPrompt`, `allowDangerouslySkipPermissions`, `dangerouslySkipPermissions`, `dangerouslyDisableSandbox`); `skipAutoPermissionPrompt`; an `env` entry on risk 20's refused list. Removing any of these is allowed and asks nothing. Undo that would restore one is refused.
    - **A confirm, by the direction it goes:** `permissions.allow` or `permissions.additionalDirectories` gaining an entry; `permissions.ask` or `permissions.deny` losing one; `permissions.defaultMode` moving up the order (risk 17's); any other key under `permissions`, such as `disableBypassPermissionsMode`. The opposite directions are plain. An `env` entry on risk 20's guarded list, set or removed.
    - **A confirm, any change: every other key not on the plain list below.** By name, because they run code or decide what may: `hooks`, `statusLine`, `subagentStatusLine`, `apiKeyHelper`, `proxyAuthHelper`, `otelHeadersHelper`, `awsAuthRefresh`, `awsCredentialExport`, `gcpAuthRefresh`, `processWrapper`, `policyHelper`, `fileSuggestion`, `defaultShell`, `mcpServers`, `managedMcpServers`, `allowedMcpServers`, `deniedMcpServers`, `enableAllProjectMcpServers`, `enabledMcpjsonServers`, `disabledMcpjsonServers`, `enabledPlugins`, `prependPlugins`, `appendPlugins`, `extraKnownMarketplaces`, `additionalMarketplaces`, `strictKnownMarketplaces`, `allowedMarketplaces`, `blockedMarketplaces`, `pluginConfigs`, `sandbox`, `disableAllHooks`, `disableAutoMode`, `disableSkillShellExecution`, `allowedHttpHookUrls`, `httpHookAllowedEnvVars`, `allowManaged*`, `strictPluginOnlyCustomization`, `worktree`, `claudeMd`, `claudeMdExcludes`, `autoMemoryDirectory`, `plansDirectory`, `sshConfigs`, `remote`, `remoteControlAtStartup`, `disableRemoteControl`, `channelsEnabled`, `allowedChannelPlugins`, `autoUploadSessions`, `crossSessionInbound`, `skipWebFetchPreflight`, `forceLogin*`, `gatewayInternalNetworks`, `allowedProviders`, `availableModels`, `modelOverrides`, `modelPricing`, `agent`, `prUrlTemplate`, `minimumVersion`, `requiredMinimumVersion`, `requiredMaximumVersion`. **And any key this list has never heard of**, so a newer Claude Code's next key asks by default. An `env` that isn't a table asks too.
    - **Plain, no confirm, because they only change how things look, which model or how much:** `PLAIN_KEYS` in `agent-raw.ts`: theme, editor mode, scroll and display settings, language, output style, spinner words, `model`, `fallbackModel`, `advisorModel`, `effortLevel`, `maxEffortLevel`, `modelSettings`, thinking and fast mode, prompt cache TTLs, `cleanupPeriodDays`, `respectGitignore`, `attribution`, `includeCoAuthoredBy`, `includeGitInstructions`, `skillOverrides`, `disableBundledSkills`, output caps, `autoUpdatesChannel`, memory and dream on or off, push notifications, voice, announcements, workflow and artifact on or off, `teammateMode`, `fileCheckpointingEnabled`, `autoContinueAtUsageLimit`. A plain env variable's change is plain too.

    **Secrets.** As in `docs/PROTOCOL.md`, "JSON mode". A placeholder can't move a secret: it's accepted only at the same path, where what's stored is itself hidden, so renaming a key to a name that isn't masked, or pointing a visible key at a hidden value, is refused. A secret in a confirm's words is the placeholder. Hidden values stay in the Undo's backup, 0600 in a 0700 folder.

    **What raw mode lets through that the list screens wouldn't.** With the confirm: hooks, the commands and helpers above, MCP servers, plugins and marketplaces, wide permission rules, and every key no screen offers, including ones Claude Code adds later. Without one: `autoUpdatesChannel: "rc"`, which the list doesn't offer, `maxEffortLevel`, and any plain key to a value Claude Code may ignore or refuse; and a whole-file save can reorder or reformat anything, since the text is the owner's. `permissions.defaultMode: "auto"` from an unset or lower mode needs the confirm as on the list. Moving off a refused value is allowed, as on the list.

    **What doesn't hold.** The plain list is a judgment and a key on it could grow a meaning. A secret with no sign of being one is sent, as everywhere (risk 20). A file's secret inside a hook's command that doesn't look like one is sent as part of that command. Swapping two hidden items in one list swaps their values.
22. **Updating Claude Code or Codex from a paired phone** (`daemon/src/agent-update.ts`; `docs/PROTOCOL.md`, "Updating an agent", 2026-11-02). An update runs new code on the server, with the owner's access, in everything started afterwards. As in risks 18 and 19, the confirm is the client's own check and the server sees only the claim (`confirmRun`), so a stolen token can send it. It can't choose what arrives: nothing but the agent's name is read, so no version, package, path or argument from the phone reaches a command, and the command is always the program's own `update` with no argument. What arrives is whatever that vendor's channel serves, and Claude Code's native install already takes it by itself in the background. The npm and standalone kinds run a package manager or a downloaded script, by the program's own decision.
    A checked Codex can walk past what this daemon has been run against. `CODEX_CHECKED` makes the confirm say so, and it isn't refused, as later versions aren't anywhere else.
    What holds: no `sudo`, ever; a system package or a folder this user can't write is refused and shown as a command for a person. What the updater prints goes through `scrubText` before the phone or the log sees it, and sits unscrubbed in a 0600 file only while it runs. From the doctors, only named fields are kept. `~/.claude.json` and settings files are never read here.
    What doesn't hold: a secret that doesn't look like one, printed by npm or an installer, reaches the phone, as anywhere (risk 20). A failed update can leave a program broken: the version read back says so, and only a terminal fixes it. Claude Code restores its own binary on some npm failures; that wasn't run.
23. **An app with Notification access can answer what a notification offers** ("The phone and other apps", "Commands from outside the app"): Allow, Deny, Answer, with nobody touching anything (Allow proven on an emulator), and since 2026-11-09 a terminal dialog's Yes and No, a plan's Accept plan and Plan more, and a question's or menu's choices (from reading; not tried with such an app). It needs a grant the person makes by hand in Android's settings. "Always" isn't offered there, and a notification's Allow and a dialog's Yes keep the whole-command rule, but either alone runs the command, and Accept plan lets Claude start on the plan. Not closed: closing it changes what a notification offers.

24. **Agents' plans can be read on a paired phone** (`isAgentPlan` in `daemon/src/secretfiles.ts`; `docs/PROTOCOL.md`, "Agents' plans", 2026-11-03). Newly readable: a regular `*.md` whose real path is in or under `~/.codex/plans/` or `<CLAUDE_DIR>/plans/`, in a key place until now. Why: the owner opened a handoff doc from a session and it was refused, "should be able to view MD files". With a device token only, whatever Browse outside projects says, and viewing only: no download, Share, Save, listing, preview or write, and the rest of those folders stays closed, `auth.json`, credentials, sessions and `.claude.json` among them. What it doesn't stop: a plan is whatever an agent or the person wrote in it, and nothing is masked, here or in any file the viewer opens. So a secret pasted into a plan reaches a paired phone, and any program running as the user can copy a key into that folder as `x.md`, or hard-link it there, which can't be told from the file itself. Such a program can already read the key. A screenshot of it isn't stopped. `daemon/test/files/files.test.ts` tries each case with real links.

25. **Permission rules changed with one tap from a paired device** (`daemon/src/agent-rules.ts`, `daemon/src/rule-text.ts`; `docs/PROTOCOL.md`, "Permission rules"). **Someone holding an unlocked phone, or a paired device, can add a broad Allow with one tap**, such as `Bash`, which lets Claude Code run any command without asking in every project on that server, within seconds and in sessions already running. The owner chose this: "but don't add fingerprinting needed". What loosens needs `confirmed` on the server, and that is only a guard against a slip: a stolen token can send it, as it can `confirmRun` (risks 18 to 22). Bypass itself can't be set here, though `Bash` in Allow is close to it for commands.

    **What holds.** A rule's text leaves only through `maskedRule`, and the server does that, not the client. A placeholder goes back only into the rule that gave it out. Only `permissions.allow`, `ask` and `deny` of the user-level file can be written, by the same writer as any other key: only those bytes change, it's compared afterwards, a link is refused and a file changed underneath is refused. The log line says which list and what was done, never the rule. Undo is one step, and it asks when it would loosen. Backups hold the whole file, secrets too, 0600 in a 0700 folder, as for any settings change. Codex's rule files are counted and never read.

    **What doesn't hold.** Masking is a heuristic: a secret with no sign of being one is sent, as everywhere (risk 20). `broadWords` is a short list, so a wide rule off it gets the ordinary words rather than the plain warning, though it still asks. "This rule overrides that one" is said only where it's sure. A project's rules and the managed policy aren't considered here, so a rule on this screen can be overruled by them. An agent's own write in the last instant before the rename can be lost, as in "The agents' settings, edited", 8.

    **Found, not changed here.** `GET /v1/sessions/{id}/permissions` (`docs/PROTOCOL.md`, "Rules in effect") sends rule text as written, up to 300 characters, with no masking, and the session sheet shows it. So a token in a rule has already been reaching a paired phone that way.
25. **Every setting from a paired device, with one tap and no fingerprint** (`daemon/src/agent-settings-form.ts`, `agent-settings-classes.ts`; `docs/PROTOCOL.md`, "The settings form"). **Someone holding an unlocked phone or a paired device can now set `hooks` or `apiKeyHelper` with one tap, which runs code on the server,** as the owner, in every later session, with no permission asked. The same goes for `statusLine`, the other helper commands, `enableAllProjectMcpServers`, a `sandbox` turned off and a looser `permissions.defaultMode`. The owner chose this: "but don't add fingerprinting needed". The JSON tab reaches the same keys behind the phone's fingerprint, so here the check is gone and not merely the same. What stands: the words on the confirm say what it does, and the server refuses without its flag, but as in risks 11 and 18 the flag is the client's word, so a stolen token sends it with no tap at all. Bypass, `danger-full-access`, `never` and `skipDangerousModePermissionPrompt` are refused whatever is sent. Secrets don't leave, helper commands whole. What it doesn't stop: a hook can itself turn on anything those refusals guard, so refusing them narrows the way there and doesn't close it. After a lost phone or a lost desktop, check `hooks`, the helper commands and `statusLine` on the server, not only the device list. A key the table doesn't know asks, and that's the same one tap. The classification is one reading of each key's description, checked where `claude doctor` can check it: it can be wrong about a key, and a key called plain saves with no question at all.

26. **A session's own pictures can be viewed on a paired phone** (`sessionPicture` in `daemon/src/files/core.ts`; `docs/PROTOCOL.md`, "A session's pictures"). Newly readable, in a key place until now: a regular file whose real path is in or under `<CLAUDE_DIR>/jobs/<id>/tmp/`, named `*.png`, `*.jpg`, `*.jpeg`, `*.gif` or `*.webp` (any case), not a file with keys, **whose first bytes are a PNG's, a JPEG's, a GIF's or a WebP's**. Why: the owner taps a path to a picture an agent saved there, in the chat, and wants "a simple view of the picture". With a device token only, whatever Browse outside projects says, and viewing only: no download, Share, Save, listing, picker row or preview. Everything else in `~/.claude` stays closed: `.credentials.json` however it's asked for, a `.png` that isn't a picture, a picture anywhere else in that folder, a link from `tmp` to anywhere outside it (judged where it leads, as every link). The size limit is the viewer's, 20 MB.

    **What it doesn't stop.** The first bytes are checked, not the whole file: a file that starts as a picture and carries anything after it is sent whole, so a program running as the user can put a key behind a PNG's eight bytes in a `tmp` folder and it reaches a paired phone. Such a program can already read the key. A picture is whatever the agent saved, which can be a screenshot of a secret, and nothing is masked, here or in any file the viewer opens. The bytes are checked, then the file is opened again to send: a file changed in between in that folder is sent as it is then, never through a link (as risk 15). A picture-named path that isn't there answers `not_found` rather than `locked_folder`, so a paired phone can tell whether such a file exists in a session's `tmp` folder. `daemon/test/files/pictures.test.ts` and `daemon/test/files-pictures-link.test.ts` try each case with real files and links in a throwaway home.

27. **Trusting a folder for Claude Code from a paired device** (`daemon/src/trust/trust.ts`, `daemon/src/folder-trust.ts`; `docs/PROTOCOL.md`, "A folder Claude Code hasn't trusted", 2026-12-07). A `claude agents` job can't start in a folder Claude Code hasn't trusted, so a start there now comes back with Claude Code's own question, and Yes has the server answer it in a one-off plain `claude` there. **Trusting a folder lets its own `.claude/settings.json` hooks, `.mcp.json` servers and other project settings run under the owner's Claude Code** in every later session there, without another question. That's the same code a shared terminal already runs when it answers the question itself (it always has: `autoTrust`), but here a paired device chooses it. As in risks 18 to 22, the confirm is the client's own card and the server sees only the claim (`confirmRun: true`, checked exactly), so a stolen token can send it, for a folder of its choice that exists on the server.

    **What holds.** Only the session's own folder can be trusted, after links are followed (`trust_elsewhere`), never a folder above it: a folder inside a git repository whose root is above it is refused, because Claude Code's question there trusts the whole repository, and the server answers only the plain question naming exactly that folder, read off the screen, and presses nothing for any other. It refuses the home folder or one that holds it, Claude Code's and the server's own folders, and a folder that holds keys or passwords (the lists Browse refuses with). Codex is refused. The one-off runs with every hook off, no MCP server, its own session id and the provider the server's probes use; it's ended with Ctrl+C as soon as Claude Code's own file says the folder is trusted, before anything is typed, so it sends nothing to a model and leaves no transcript (measured on 2.1.337 with a marked SessionStart hook in the folder: it ran only in the session that started afterwards). Nothing is trusted without a Yes, and a scheduled start never trusts.

    **What it doesn't stop.** Whatever is in the folder runs once the session starts: that is what trusting is. Trust is kept by Claude Code in `~/.claude.json`, not by the server, so it's undone there or by Claude Code's own means, not from the app. The words on the card are Claude Code's as recorded on 2.1.337 (`TRUST_WORDS`); the server answers only a screen that shows those words, so a later version that changes its question is refused (`trust_refused`) until the words are recorded again, rather than answered unread. `daemon/test/folder-trust-e2e.test.ts` runs each case against the real binary in a throwaway home.

28. **Isolated sessions run with every ask skipped, in a container** (`daemon/src/iso/`; `docs/PROTOCOL.md`, "Isolated sessions", 2026-12-07). **Claude Code runs with `--dangerously-skip-permissions` in an isolated session**, the one exception to "Bypass is never a default": it's what the session is for, it's chosen each time with its own confirm (`confirmIsolated: true`, checked exactly, the client's word as in risks 18 to 22), and it only happens inside the container. Off unless the owner turns it on (`hypernova isolated on`, or the app's settings with their own confirm, required by the server). The apps' New session has an Isolated switch, and starting one shows the confirm: "Runs in Bypass inside its own container: it can change anything in <folder> and reach the internet without asking."

    **What is no longer asked in there, and why there only.** Bypass alone still asks: an ask rule beats it, and so do a hook that says ask and a few checks of Claude Code's own, such as `rm` of a system folder. In an isolated session nothing of that reaches a person (2026-12-16). Ask rules are kept out: the owner's are cut from its copy of the settings, and a managed settings file, mounted read-only, makes its own permission rules the only ones that count, the project's being left unread and its files unchanged (`policyOf` in `iso/home.ts`). What still asks is answered by the server with allow, at once (`toolAsk` in `iso/hooksock.ts`). That's right there because the limit is the container, not the question: whatever the call does, it does to the folders the session was given and the network it was given, which is what its start was confirmed for. It would be wrong anywhere else, where the question is the limit. So the answer is given in one place only, the socket of one container, which takes only that container's secret and session ids; the server's ordinary hook route has no such code, also not for an isolated session's id (`daemon/test/iso/command.test.ts` tries an ordinary session on both, and an isolated one's id on the ordinary route). Deny rules are the owner's "never" and hold: those of the owner, the project and its local settings all go into that managed file, where the session can't change them. Each keeps the place it meant, and an exception (`Read(!x)`) that could reach another file's rules is left out, so a rule gets wider there, never narrower. A question or a plan for the person is never answered for them.

    **What holds.** The container runs with runc (never the default runtime, never a GPU), every capability dropped but the few the start needs as root, `no-new-privileges`, Docker's AppArmor profile, a read-only root with size-capped temporary folders, memory, process, CPU, file and core limits, no logs, and its own resolvers. Root only sets the firewall, makes the home and writes `~/.claude.json`; everything else runs as the server's user with no capabilities, and the image has no setuid or setgid program. Its `~/.claude` is an allowlist (three small files and the owner's own folders through overlays, `plugins/data` hidden); `~/.claude.json`, credentials, history and the other projects' files never go in; the owner's settings lose the server's hooks, the status line, helper commands and every variable whose name looks like a secret; the MCP list is only the owner's user servers and this folder's, readable by root alone until it's written into the session's own `~/.claude.json`. The sign-in token comes from a 0600 file by its variable's name, never on a command line. `hypernova isolated token --setup` (`daemon/src/iso/token-setup.ts`) puts it there by running `claude setup-token` in a pseudo-terminal of the command's own process: the token passes through that terminal and that process's memory (a headless copy of the screen, then a string) into the file, and nowhere else: no log, no other file, no argument list, no other process's environment (`daemon/test/iso/token-setup.test.ts` looks for it in each, with a stand-in `claude`). Once the token's screen shows, the person's terminal gets a copy of the screen with the token cut to its first 17 characters; a screen the command doesn't recognise as the token's is shown as it is at the end, and nothing is stored. Where the real screen puts the token is taken from the binary's strings, since seeing it takes a real sign-in. The firewall refuses every private and special range, the server's own addresses and the home's public address (looked up by the server, or the ones the owner names; so a router's hairpin can't turn a public address into a LAN one), all before DNS; IPv6 is closed. With the server's "Allow local network" on (off by default, turned on with its own confirm, required by the server, which says a session can reach every machine on the network, the server included), a session that asks for the local network gets the LAN (10/8 and 192.168/16), and the server like any machine on it: its LAN addresses on every port but Hypernova's own (the ports the daemon listens on now, read from it at each start, not the defaults) and file sharing (NFS, rpcbind, mountd and SMB, refused on the whole LAN). Hypernova's own ports stay closed because they're the way to its sessions and its pairing; file sharing because it would hand over folders the session wasn't given. The server's other addresses stay closed: Docker's ranges, so its bridges and the session's gateway (measured: every bridge address refused), its loopback (a service bound only there isn't reached through a LAN address, and the container's loopback is its own), CGNAT, link-local with cloud metadata, and the home's public address. The home's address is looked at once more when the container is ready, and Claude Code starts only behind a firewall that has it; whatever ends a session while its container is being made, its end waits for that making to stop and then removes everything (`daemon/test/iso/prepare-end.test.ts` holds each step by hand). The start fails if a try at the gateway isn't refused, and the local network isn't opened at all without the daemon's ports to close. Folders are checked by their real paths (a link anywhere is refused) against the home folder, Claude Code's and the server's folders, key places, system folders, stacks folders and their `env/` and `volumes/`, network file systems, the owner's own list, the PATH and what starts at login (as writable), and any other running session's writable folder; what Docker mounted is compared with what was asked after the start. `.git/config`, `.git/hooks` and `.git/info` are read-only. "What changed" runs git for a folder a running isolated session can write inside that session's container; everywhere else, for every folder, git runs with hooks pointed at nothing, submodules ignored and every filter, diff and merge driver its configuration names emptied, so a planted `.gitattributes` names nothing that runs (tried with red team B's planted filter). Hooks come over one socket per container, in a folder mounted read-only, to a handler of their own: the exact path with that container's secret, only its own session ids (the one the server started or resumed, a `/clear`'s successor, a branch its own records show; any other id is refused and never becomes a chat: red team B's forge of 200 ids makes none), the body's `cwd` and `transcript_path` replaced, small bodies, few connections, at most two asks at once. Everything the server reads of the session's files goes through one guard (no link, no fifo, real folders on the way, size caps); its transcript is read from the server's own copy. The end check moves what would make the owner's tools run something later to a quarantine folder and puts the original back, strips setuid and setgid bits, and reports links leading outside, fifos and devices, and changes to compose files, Dockerfiles, services, workflows and `bin/*`. Claude Code's skills, commands and agents in the folder and in folders inside it are among what's moved; `CLAUDE.md` changes are reported and left. The apps list every result on the session, with Restore for each moved file (the server's confirm first), and one notice says a check found something. A disk watch stops the container past its folder's size or file count, or when a writable file system is nearly full. At the end, and at every start of the server, the container, its volumes and its folder are removed, by label, only this server's.

    **What it doesn't stop.** The session can still change any code in its writable folders that the owner later runs: tests, scripts, a Makefile, the project's own build. Review its changes like a pull request. Whatever is handed in can be read and sent over the internet: the token, the MCP servers' keys, the folders' own secrets, and in internet mode any public site is open, so is DNS through the two public resolvers. A disk can fill by a few GB in the half second between checks. A limit the owner wrote as an ask rule, or left to Claude Code's questions (`permissions.blockReadsOutsideWorkingDirectories` asks about shell commands), is no limit in there: only deny rules are. Deny rules are read at the start, and they match the words of a command, as everywhere. A settings file with `disableBypassPermissionsMode` keeps Claude Code out of Bypass in the container too: it runs in its auto mode then, which can refuse or ask by itself. The container shares the server's kernel: a kernel or Docker escape is out of its reach, so keep both updated. The home's public address is only as right as the lookup (`api.ipify.org`) or the owner's setting: an address that changes between two lookups is open to a hairpin for up to ten minutes, and a wrong answer from the service leaves the real one open. The `/clear` rule for new ids can be imitated from inside: a session that ends its own id with `reason: "clear"` gets one more chat, in the same container, once per such trail; it can't take another session's id. In-terminal `/fork` and `/branch` inside the container aren't measured. A provider on the server's loopback (a local proxy) isn't reachable from the container. With the local network allowed, every service the server or another machine offers on the LAN is reachable without asking, the server's own Docker-published ports and admin pages among them: whatever trusts the LAN trusts the session. A server whose LAN is on another range (172.16/12, say) isn't opened, as that range stays closed with Docker's. An image built before "Allow local network" keeps the server closed in that mode until it's built again. The end check doesn't judge the project's own code, and `CLAUDE.md` is only reported: what it tells the next session to do is the owner's to read. `daemon/test/iso/` tries each part; `isolated-e2e.test.ts` runs the real Claude Code in the real container (with `HYPERNOVA_ISO_E2E=1`).

    **Started from the server itself** (`hypernova isolated run`; `daemon/src/iso/command.ts`; `docs/PROTOCOL.md`, "From the server's command", 2026-12-15). Off unless turned on from a paired device ("Allow starting from the server", the server's own confirm first). **While it's on, any program running as the owner on the server can start an isolated session without asking anyone**, an assistant in a terminal or a script in a project alike: the command can't tell them apart. What such a session can reach is what any isolated session can: it changes anything in the one folder it's given, reads the others it's given, uses the owner's sign-in and MCP servers, and can send all of that to any public site. What it can't is the same too: the folders refused above, the local network (never offered here, whatever the apps may), the server, and every other session's container.

    **What holds.** The start is the apps' own, through the same route, so no check is a second copy (`daemon/test/iso/command.test.ts` compares the `docker run` and Claude Code's arguments of one started each way). Each start, an app's or this one's, is tied to the container made for it, so two at the same moment can't end up in each other's, with the other's folders, network or limit (`daemon/test/iso/start-race.test.ts`). One at a time. The server ends it at its limit, 30 minutes or what was asked, at most 240, watched or not; the limit is in the container's own record on the server, so a restart keeps it, and Docker is asked again when it hasn't removed the container. `watch`, `tell` and `stop` take only a session from the server's book of the ones started here, and steer it only while that container runs: never a resume, so a message can't start a container without a limit. `tell` answers a question of the session's only by the number of a choice, only the question it was last shown, and only while that one is on the screen (the server reads the screen again before it picks); it can't answer for any session but its own. Claude Code is told in these sessions that the task is agreed and nobody reads along, so it doesn't wait where the owner's rules say to offer choices; the same words say that every limit and "never" holds, and they're instructions, not a fence: the fence is the container. `startedBy`, the session that typed the command, is a label the caller gives: it's kept only if the server knows that session, shown only in the apps, and no check reads it, so a wrong one misleads the eye and nothing else. The apps show it like any other and can stop it. What `watch` prints is cleaned for a terminal and masked, each step is one line under a word of the command's own, so the session can't make a line look like the server's. Each start, message, stop and time-out is in daemon.log, with ids and never the words.

    **What it doesn't stop.** The switch keeps out a program that uses the command, not one that sets out to get round it. A program running as the owner can read the admin token, and with it the server's API answers as it does to a paired device: it can start an isolated session by the apps' own request with this switch off (the confirm is only a claim), with the local network if that's allowed and without a time limit, and read or steer any session. It can also pair itself as a device and turn the switch on, change the server's files, or run Docker itself. That was so before this command, and code already running as the owner is out of scope here (below). `watch` shows what the session's own records say, and the session can write those: what it leaves out or makes up isn't caught, nor is anything past the 256 MB the server copies of one transcript. The container and the end check are the limits; `watch` is for following the work. Its words can also be written to steer the assistant that reads them, so one that reads them should treat them as untrusted. While the server is stopped, nothing ends a container at its limit; the next start does, within seconds.

    **Other agents know of it** ("Tell agents about it", `isolatedNote`; `daemon/src/iso/note.ts`; `docs/PROTOCOL.md`, "The note at a session's start", 2026-12-16). Off unless turned on from a paired device, with the server's confirm; the admin token can only turn it off. While it's on, and starting from the server is too, every new Claude Code session of the owner's on the server has a short note in its context that it can start an isolated session. **What this adds:** assistants in every project know of the command, where before only one that was told did. **What keeps them from starting one unasked is only the note's words** (only when the owner asks for it or agrees to it in that conversation) and the guide's: the server can't tell an agreed start from another. Text an assistant reads, in a file or on a page, can try to talk it into one. What such a start can do is what's above: one at a time, with a time limit, the internet only, the folder checks, shown in the apps; and it's the assistant that picks the folder, so the copy instead of the real project is also only asked for. Claude Code's own permission question before the command still comes where the owner's rules ask for one.

    **What holds.** The note is fixed text of the server's, with nothing in it of a session, a project or a person. It comes only as the answer to the hook with its secret, on loopback, and the installed script passes on nothing but a whole answer of that one shape, so another program's output or an error can't end up in a context or on the screen by mistake. A program that listens on the server's port while the server is stopped could answer it, as it could every hook before (an approval among them). The secret moved out of that settings entry into the script (0700), and `curl` gets it through a pipe, not as an argument. The server's settings copy for an isolated session leaves the hook out, and its id gets no note by any way (`daemon/test/iso/note.test.ts`, `note-e2e.test.ts`, `isolated-e2e.test.ts`).

These are out of scope: weaknesses in the VPN or the operating system, Claude Code's own
permission rules, and anyone who is already running code as the user on the machine.

## The box

`Dockerfile.box` (docs/LINUX.md, "The box"): a container
with its own Hypernova and its own Claude Code, for unattended work on a repository at `/work`. What
it can reach and do, as built and as `scripts/test-box.sh` tried it on 2026-11-11:

| | |
|---|---|
| **Out** | A firewall in the container's own network namespace, set by `scripts/box-firewall.sh` at each start. By default (`internet`, 2026-11-16): any public address on any port; refused: the private and special IPv4 ranges, the Docker gateway and every network the container is on (tried by `scripts/test-box.sh`: the gateway and a port published there, another container, a LAN and a link-local address, each counted by the box's own reject rule, while a box with no firewall reached the same targets); DNS only to the container's own resolvers. Anything public is reachable, so a command can send what it reads to any site. `HYPERNOVA_BOX_NETWORK=allowlist`: Anthropic's API and sign-in, Claude Code's updates and error reports, GitHub's published ranges and download hosts, npm's registry, PyPI, Ubuntu's archive, the container's DNS servers, and whatever `HYPERNOVA_BOX_ALLOW` adds, on any port. Everything else is refused, the host itself and its other containers included (tried: the bridge's gateway). Without NET_ADMIN the box refuses to start rather than start open. `HYPERNOVA_BOX_NETWORK=open` turns it off, and then the box reaches what the host's network does. IPv6 is dropped (from the rules; the test network had no IPv6). |
| **In** | Only the local route's port, published on the host. The daemon there is the same as anywhere: private sources only, mutual TLS after pairing. Its phone API and local API stay on the container's loopback. |
| **What runs as what** | Root only for the firewall and for reading the host's mounts, from root-owned scripts, with root's own PATH. Then everything as `hypernova`, its capability sets and bounding set emptied and `no_new_privs` set, so nothing in the box can change the firewall (tried: `iptables -F` is refused) or become root again through a set-user-id program (tried: `NoNewPrivs: 1` and an empty bounding set in `/proc/self/status`). A shell from `docker exec -u hypernova` is Docker's, not started under that: the same user with no capabilities, but without those two; the image has no `sudo`, and root's password is locked. `docker exec` without `-u` is root, and anyone who can run Docker on the host is root there anyway. |
| **The host's configuration** | Mounted read-only under `/host-claude`, a folder only root can open: the box's user can't list or read it (tried). Root copies the allowed items into a new folder for the user and nothing else, and takes the host's Hypernova hooks, which carry the host daemon's secret, out of `settings.json` first. Of `~/.claude.json` only `mcpServers` crosses. What crosses is whatever those files hold: an `env` in settings or an MCP server's key is then readable by everything in the box. The box's root sees the whole mounted folder for the moment it copies; mount single items instead to give it less. |
| **The token** | `CLAUDE_CODE_OAUTH_TOKEN`, from an env file at `docker run`. Not in the image or a layer; the box's log says only whether it's set (tried with a stand-in value: not in `docker logs`). It is in the container's environment, so `docker inspect` shows it to anyone who can run Docker on the host, and **every process in the box can read it**, Claude Code's own commands included. By default a command that read it could send it to any public site; with the allowlist, still to an allowed host (GitHub, npm and PyPI take uploads), so treat the token as exposed to the repository's code and to the model's commands. It authenticates model requests on the owner's subscription for a year; how to revoke one early wasn't checked for this page (**unverified**). |
| **Autonomy** | `HYPERNOVA_BOX_AUTONOMOUS=1` (off unless set) makes every Claude Code session in the box run in Bypass, its warning accepted, whatever mode the phone named: nothing asks before a command runs, a file is written or an MCP tool is called. What bounds it is the box: the repository and the box's own home are all it can change, and public addresses (or, with `allowlist`, the allowlist) are all it can reach. A prompt injected through the repository or a fetched page can therefore do anything inside the box and send anything it can read (the repository, the token, the copied configuration) to any public site (or an allowed host). The host's own Hypernova and Claude Code are untouched by it, and "Bypass is never a default" still holds everywhere outside the box. |

**Not closed.** By default the whole public internet is open: anything the box can read can go to
any site. A host or LAN service with a public address of its own, or a port forwarded to it from
one, is reached at that address as from anywhere. The container's own resolvers keep port 53 even
when they're private addresses. With the allowlist, addresses are resolved at start: a host that moves to new addresses is unreachable
until the next start, and an allowed address shared with other sites on the same CDN lets those
through too. DNS to the container's servers is allowed, which can carry data out by itself, as in
Anthropic's reference firewall. GitHub, npm and PyPI accept uploads from anyone with an account.
The box shares the host's kernel: a kernel or Docker escape is out of its reach to stop.

## Reporting a hole

Holes should be reported privately, in the way [`SECURITY.md`](../SECURITY.md) describes: use
the Security tab of the repository on GitHub ("Report a vulnerability"). Say what you found, how
to make it happen again and which version.

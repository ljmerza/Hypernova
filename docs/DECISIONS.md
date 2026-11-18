<!-- Modified by Leonardo Merza, 2026. See NOTICE. -->
# Decisions

What the owner and the agents agreed, newest last. Follow them, change one only on purpose, and say so
in a new section quoting the owner.

## Before the fork (summary)

Everything up to the 0.2.0 release (2026-10-22) was the original project's log. It was removed on
2026-11-15 (below, "Removing what's still the original's"). These are the rules from it that the app
still keeps, checked against the code that day. Where a later section says otherwise, it wins.

- **No "Claude" in the name,** though the app may call itself a control room for Claude Code. It's in
  English, and no screen's text is written into code: words are resources.
- **One phone, several servers.** Pairing a new one adds it to the list; pairing one already there
  takes its old place. Forget drops only the server on screen. The others are still followed: their
  notifications name them, a tap moves there, and an answer or a queued prompt reaches the server it
  belongs to.
- **Every interactive `claude` is shared.** A detached holder owns each session's terminal, so a
  closed window or a restarted daemon doesn't end it, and the phone, the desktop and any shell window
  can join. The shell function steps in only at a real terminal, lets subcommands, `-p` and pipes
  through, and hands over to plain `claude` when `hn` exits with 97 or `HYPERNOVA_OFF=1` is set. A
  holder nobody has watched for 12 hours, with no output for 2, ends.
- **The phone's text never answers a dialog.** It goes only into Claude Code's own empty prompt box.
  When unsent text is already there, the phone shows it and asks before replacing it.
- **Attachments:** at most 10 to a message, each uploaded once picked. Photos shrink to 2048 px on
  the long side, which also drops their location. The server keeps them 30 days and passes them to
  Claude Code as `@"path"` mentions.
- **A restart costs nothing.** What a server restart cut short stays on Home for 48 hours, the 10
  most recent, and writing in any ended session picks it up in place.
- **A message sent while the agent works says it's queued** until taken. The "/" list is asked of the
  installed Claude Code, so it matches its version.
- **Secrets are masked by one rule** wherever titles, agents' reports and the widget show text.
- **Auto and Bypass get a second look every time:** a real incident where an agent did harm, from
  `res/raw/incidents.json`, each one backed by two reports, with keeping the current mode as the
  easy way out.
- **A sign-in counts only when Claude Code says it worked.** A server without a battery shows none.
- **Codex is a second agent beside Claude Code.** The daemon is a client of Codex's own shared
  app-server (0.163.0 or newer), so its sessions outlive the daemon, and a server without it sees
  nothing new. Claude Code leads where it's installed, else Codex. Switching agents starts a new session
  of the other one, given the text the owner picks and linked back. The wire only gains fields for it.
- **Claude Code's Agent SDK is fetched, not shipped,** since it isn't ours to hand out. Without it
  the daemon still runs, and only what needs it answers `sdk_missing` with the way to get it.
- **Windows runs the Linux server under WSL 2 or Docker, marked experimental.** Behind WSL's NAT the
  local route is off and no unreachable address goes into a pairing link.
- **Dictation listens through pauses** until the owner ends it or two minutes pass.
- **The licence is Apache-2.0**, with the original's notices kept ("The Apache licence's notices").

## Choosing a session's folder anywhere (2026-10-29)

The owner, about the new-session sheet's project picker: "I should be able to collapse each of those
sections when choosing a folder. Really I just want a better way to choose a folder… start from my
home folder or manually type in a path, and then start showing the folders from that path… from
anywhere, whether it's my home directory or somewhere random." Before this, the part under a folder
listed only the folders the daemon already knew (sessions' folders and the projects folder's own),
and a folder picked that wasn't one of them fell back to the most recent.

1. **The picker keeps Recent first; every part opens and closes.** Recent and the part holding the
   chosen project start open, the others closed.
2. **"Choose a folder" opens a folder browser** at the chosen folder (so its own folders are one tap
   away), with crumbs back to `~` or `/`, Up, a path field (`~` works; a name typed after the last
   slash finds it among the folders there), Hidden for dot-folders, and **Use** for the folder it's
   on. A chevron on each Recent row opens the browser in that folder. Folders are by name, A to Z:
   the recent ones are already at the top of the picker.
3. **What the browser may see** (`GET /v1/folders`, docs/PROTOCOL.md "Files"): folders' names only,
   never a file and never a key place or a folder of keys. Inside the projects folder always;
   anywhere else, `/` included, only while **Browse outside projects** is on. This widens that setting
   (owner, 2026-10-18, before the fork: sessions' folders in the home folder,
   read-only): with it on, the names of any folder outside the key places now reach the phone too. A
   session could already start in any existing folder (`POST /v1/sessions`); only the names are new.
   The file browser's rules don't change.

## The session sheet (2026-10-29)

The owner, about the chat's header: no spinning planet under it and no line saying how many agents
run and which mode the session is in; the usage card stays, and a tap on it opens a Session sheet:
"it's not just usage, it's all the information about this session and what you can change."

1. **The status line keeps its words only** (IDLE, ENDED, PAUSED, where the Mac is), then the usage
   strip. Its trail (the agents and queued counts, the mode tag with its one-tap cycle) is gone; the
   strip's TalkBack sentence says them instead. The cycle went with it (owner, 2026-10-30): the
   sheet's mode picker is the one way to change the mode in the chat.
2. **A tap on the strip or the line opens the session sheet**, which replaces the line's panel and
   the strip's breakdown: usage, the model (and the other agent), the permissions (the mode; the
   blocked calls while any wait), the agents at work and each running workflow's agents done of
   started, where it runs, and the Home card's menu. This supersedes "Permission mode from the phone:
   tap the session's status line" (2026-10-14).
3. **Nothing new from the Mac**: the sheet shows what the session already carries. The phone knows no
   allow rules, so the sheet shows none.
4. **The owner's next pass (2026-10-30).** "Remove the chat/blocked buttons. The permissions section
   should live in the session's details menu": no Chat | Blocked switch over the chat and no Blocked
   tab; the calls, with Allow & retry and Dismiss, are in the sheet's Permissions part, and an amber
   "n blocked" mark after the strip opens them there (Home's card keeps its chip). "Remove the API
   cost amount": no cost on the strip, nor in the sheet. "Add weekly limit to the right of the 5 hour
   window": the strip's `7D` meter after `5H`. The sheet's model came first, then the permissions, then
   the usage (in tabs since the same day: "Session sheet in tabs"), and its usage is the plan's windows only (no context ring, Compact now, tokens table or cost; the strip
   keeps the context and its Compact chip from 85%). "The status ball back on the left of the usage
   bar": the status line's planet is back, the agents and mode stay away.

## Mermaid diagrams in the chat (2026-10-30)

The owner: "Add mermaid diagram render support in the chat." He chose to bundle mermaid.js in the
APK and draw each ```` ```mermaid ```` block in a small offline WebView, themed to the app's dark
colours, with a tap to open it full screen with pinch-zoom, a way to see the code, and the normal code
block when it can't be drawn. Nothing leaves the phone.

1. **Mermaid is bundled** (`third_party/mermaid`, `assets/mermaid`; 11.17.2 then, about 1.2 MB more APK; since 2026-11-02, "Mermaid 12").
   Its page loads only its own files: a content security policy allows scripts from itself alone, the
   app answers every other request with a 404, navigation is blocked, and mermaid runs with
   `securityLevel: 'strict'`. The source goes in as a JSON string, never as markup.
2. **One hidden WebView draws, the chat shows pictures.** A chat can hold many diagrams, so there is
   no WebView per diagram: one shared page (1 px and clear in the window, made with the first diagram,
   closed after a minute idle) draws each source once and hands back its SVG and a PNG, kept by a
   hash of the source (32 MB, least recently used first). The chat shows the PNG as an image; full
   screen shows the SVG in a WebView with JavaScript off.
3. **Labels are SVG text** (`htmlLabels: false`, off mermaid's default): a canvas that drew an SVG
   with HTML inside (a `foreignObject`) is tainted and can't be read back as a picture.
4. **Only a finished block is drawn:** while its closing fence hasn't arrived (a reply streaming
   in), it's code.

## Back from a session goes Home (2026-10-30)

The owner: "If you're in a session and you click the notification for another session to go into
that second session, when you try to go back it puts you back in the first session. I always want
Back to go back to the main menu that shows all the sessions, so I don't have a session within a
session."

1. **Never a session over another session.** Opening a session from a session's screens (its chat,
   its agents, its terminal, or files and pages opened from them) leaves Home and that session: a
   banner, a notification, "Continued from/in", a forked or moved session. Back lands on Home.
2. **From outside the app** (a notification, a widget, an automation's note) it is always Home and
   the session, as before.
3. **Within one session nothing changes:** its agents, terminal and files still go on top of it, and
   Back returns to it. The session already on screen opened again stays as it is.
4. **Elsewhere it still goes on top** (an automation's runs): Back returns there. The rule is one
   function, `sessionStack` in `data/AppModel.kt`.

## The glasses are removed (2026-10-30)

The owner removed the Even Realities G2 glasses feature, Hypernova Lens, entirely. The entries above
about Lens, the glasses and what was built for them stay as history; none of it is in the code any
more.

1. **Gone:** `lens/` and its release workflow; the phone bridge (`android/.../bridge/`, Settings →
   Glasses, the "Allow Hypernova Lens" prompt, "Glasses speak through this phone"); on the daemon the
   glasses through a phone (`X-Hypernova-Via: lens`, `/v1/devices/me/glasses`, glasses in the Mac's
   device list), the Lens guide (`/v1/guide*`), Nebula and its notes, Telescope and "Show me"
   (`/v1/sessions/{id}/telescope` and `/screenshot`, `/v1/shots/*`, `/local/telescope/*`),
   `turn=last` on events, and the CORS headers the glasses' WebView needed.
2. **Automations** lose the `say` kind ("Read aloud on my glasses"), notify's `glasses` flag and the
   `no_glasses` problem. A saved automation that still uses `say` no longer reads, and is turned off
   with its card saying so. Statistics lose their glasses counts.
3. **The Mac app is left as it is** (out of scope: it isn't built here and the owner doesn't use it).
   It may still call the routes above, which now answer 404, and still show a Lens guide entry.
4. **What only the glasses guarded is gone with them:** the daemon no longer refuses Bypass, "Always"
   or Browse outside projects to a "glasses" device, as there are none. A device that paired as Lens
   in a private build is now an ordinary device: forget it on the Mac.

## Voice stays on the phone: Soniox is removed (2026-10-30)

The owner removed the third-party (cloud) voice, Soniox, and kept the voice that never leaves the
phone. The entries above about Soniox and Hyperscribe Companion stay as history.

1. **Dictation is the phone's own, always:** the mic uses Android's on-device recognizer
   (`PhoneDictation.kt`, from 2026-10-29); a phone without one has no mic. (Refined 2026-10-31,
   "The phone's recognizer for dictation": the phone's default recognizer by default, on-device as
   a setting.) Gone: speech to text
   through the Mac (`stt.ts`, `/v1/stt*`, the snapshot's `stt`, `{t:"stt"}`), the Hyperscribe
   Companion route (`/v1/speech/companion`), the phone's streaming of its microphone, and Settings →
   Voice (the Soniox key, Language, Headset microphone).
2. **Read aloud is the Mac's own voice (`say`), or the phone's own text-to-speech** where the computer
   has none (a Linux server). Gone: Soniox's voices (`tts.ts`), the engine choice and the fallback
   note. `Speech` keeps `engine` and `using`, always `"mac"`, for clients that read them.
3. **Files left alone:** a kept Soniox key (`<support>/stt.json`) is no longer read; its owner deletes
   it. `speech.json`'s Soniox fields are not read, and go with the next save of the setting.
4. **The Mac app is left as it is** (out of scope): its Setup Voice step and Settings → Voice… now
   reach routes that answer 404.


## Onboarding is the server's three steps (2026-10-30)

The owner, about "Connect your computer": make it clear that you download and install the server
part on the server, then have it make a code you scan or a URL you go to.

1. **Three steps:** Install Hypernova on your server (where Claude Code runs; "Open the releases"
   opens the fork's latest release, with the server package), run `hypernova pair` on it (a QR code
   and a link), then scan the code with this phone's camera, or open the link or paste it.
   **Paste pairing link** stays below them.
2. **No "Mac" in the onboarding and pairing sentences.** `ComputerWords` turns "Mac" into "server"
   while a Linux one is active, which made "your Mac or server" read "your server or server" and the
   menu bar's steps read "On a server, click the Hypernova icon in the menu bar". They now name the
   server and `hypernova pair` only.
3. **From the switcher it is "Add a server"** (the switcher's row and the screen's title), with its
   own line under the title. Cancel (or, on first run, the demo) is pinned at the bottom above the
   navigation bar and the keyboard, so it never sits under the system's buttons while the steps
   scroll.

## Tailscale is removed (2026-10-30)

The owner: "remove the Tailscale integration, don't need this". His phone reaches his Linux server
on the home network (the local route) or over his UniFi VPN, which lands on the same network. The
entries above about Tailscale, the built-in nodes, `tailscale serve`, Headscale and the tailnet
hints stay as history; none of it is in the code any more.

1. **One way in: the local route.** The LAN listener (port 47323, the pinned certificate, the
   device certificate) is how a phone reaches the computer, on the same Wi-Fi or over the owner's
   own VPN into that network. The phone API stays on loopback (47321). The pairing link carries
   `fp`, `lan` and `lp`; its base URL `u` is `http://10.0.2.2:47321` (the emulator's, which a real
   phone tries once and passes over).
2. **Gone from the daemon:** its Tailscale helper (`daemon/tsnet/`, `daemon/src/tsnet.ts`), the
   Tailscale app's `tailscale serve` (`/local/tailscale/serve`, `/local/status`'s `tailscale`),
   `/local/tsnet*`, the snapshot's `mac.tailnet`, `{t:"tsnet"}`, the pairing link's `ts`, `ti`, `ta`
   and `tc`, `hypernova tailscale` and `hn tailscale`, and every Tailscale line in `setup`, `pair`,
   `status`, `doctor`, `uninstall`, the install script, the package and the Dockerfile. With the
   local route off, `pair` and `doctor` now say the phone has no way in (`hypernova lan on`).
3. **Gone from the app:** its built-in node (`android/tsnet/`, `tsnet.aar` and the gomobile build,
   `data/Tsnet.kt`), the `Tailscale` route between Local and the base URL, the computers' tailnet
   in the multi-server list (`Servers.nodePlan`, `NodeDestinations`), the sign-in and control
   server cards, Settings' Tailscale rows, "Open Tailscale" and following the computer on its
   tailnet. The routes are Local, then the base URL as it is. The build needs no Go, gomobile or NDK,
   and CI installs none.
4. **Kept as they are, unread:** the daemon's `builtInTailscale` and `tailscaleControlUrl` settings
   and its `<support>/tsnet/` folder; on the phone the stored `tailnet*` and `controlUrl` fields (they
   drop out at the next save of the list of computers) and `files/tsnet`. Nobody's files are
   deleted, and a pairing made before keeps working on the local route.
5. **The Mac app is left as it is** (upstream's, not built here): its Tailscale step and
   `mac/build.sh`'s Tailscale helper no longer work with this daemon.

## Pairing is local only (2026-10-30)

The owner: "Pairing isn't working, at least over VPN. And it still references the observer URL
from the fork. I want the pairing URL to reference the URL of the machine that has the server,
completely local only."

1. **Why a second server couldn't pair** (read from the code; not seen on the phone).
   Since Tailscale went (above), every computer's pairing
   link said `u=http://10.0.2.2:47321`, and the app keeps one route per base URL (`ActiveRoutes`).
   The app posted a new code to `u` first, through that registry: with a computer already paired
   and connected, the request went down *that* computer's local route, which answered 403
   `pairing_closed` (no code shown there), and the app took it as a bad code and never tried the
   new server's addresses. A second server paired anyway would have shared the first one's base
   URL, and so its routes. Nothing about it was the VPN: the listener lets in any private source
   (192.168.2.x into 192.168.1.x included) and the phone tries the local addresses on any network.
   The daemon logged no refusals then, so nothing showed in its log; it does now.
2. **The QR code and the printed link are the server's own pairing page**, on the LAN listener at
   the address a phone's browser is sent to: `https://192.168.1.48:47323/pair?c=…&n=…&fp=…&lan=…&lp=…`.
   A phone camera opens https links (not a custom scheme), so it works with any camera app; the
   browser warns once about the server's own certificate, then the page opens the app
   (`intent://pair?…`, falling back to the server's download page). **Paste pairing link** takes the
   same link. The page answers only for a code being shown. With the listener off, the link is the
   app's own `hypernova://pair?…`.
3. **`u` is that listener too**, so each server's pairing has its own base URL. The app pairs over
   the listener first, with the pin, and only then tries `u` as it is, on a route of its own (never
   another computer's). An older link's plain-http `u` is replaced by the address that answered.
   A base URL that is the listener is not probed as a second route.
4. **Nothing public:** no `https://hypernova.observer/pair` link and no `HYPERNOVA_PAIR_APPLINK`
   switch (local is the only behaviour); the name service is off unless one is configured
   (`nameServiceUrl` or `HYPERNOVA_NAMES_URL`; unset was `https://api.hypernova.observer`), and
   no pairing link ever uses a name. Its code stays, unused. The app has no App Link for any https
   domain; it still reads an older computer's `hypernova.observer/pair#…` link pasted into it,
   from the fragment, without fetching anything.
5. **The link's `lan` is the IPv4 addresses** whenever there is one (a smaller QR code); the
   snapshot still says them all.

## Never auto-deny (2026-10-30)

The owner: Hypernova never says no for him. The 10-minute auto-deny (Sessions, "Approvals are
answered from the phone", 2026-10-13) stays as history for Claude Code; Codex keeps it.

1. **An ask nobody answers goes back to Claude Code.** After 10 minutes the PermissionRequest hook
   answers with no decision (`hooks.ts`, `timeout` → `{}`), so Claude Code asks in its own dialog
   in the session's terminal, and the session waits there. No "no" to Claude, no `stoppedForAway`,
   no `away` row in Blocked calls; the approval resolves as `terminal` and a notice says the question
   is in the terminal now.
2. **Codex keeps the stop.** Its approvals have no terminal dialog to fall back to: after 10 minutes
   its ask is cancelled, `stoppedForAway`, an `away` blocked call and Continue, as before.
3. **The phone can always answer Claude Code's own dialog.** Wherever the session's terminal is
   shared (a holder, or a `claude agents` job through `claude attach`), the daemon reads the dialog
   off the screen (`menu.permission`: the tool, the command whole, its question) and the session
   needs you while it shows, whatever Claude Code's registry says (a `claude agents` job's stays
   "busy"). The chat shows it where the asks go, as an approval card: the command, Deny and Allow,
   and the dialog's other options as it words them; the Home card has Deny and Allow. A tap presses
   that option in the terminal (the menu route), so the same dialog shows there before and after.
   It also comes without the 10 minutes: an ask rule over auto mode ("Ask rule Bash(python:*)
   overrides auto mode for this command") brings it up with no hook asking first. Seen on the
   owner's phone the same day: the Arc session's dialog had no card at all, the session read
   "working", and his three replies sat held behind it.
4. **Never another job's dialog.** A `claude attach` holder that shows another job or the agent list
   (it drifted) has no menu for the session; answering goes through a fresh `claude attach`. Two
   dialogs for different commands are different menus, so an Allow never lands on the next one.
5. **A handed-back ask comes back as a card, with one notice.** Seen on the owner's phone the same
   day: a `claude agents` job with no `claude attach` on it gave four stacked "open the terminal"
   notices (one per ask, its agents' too), no card, and they stayed after he answered. Now the
   first ask handed back on such a job attaches it (never reading a holder that drifted), so the
   dialog becomes the card; the session has one notice, "Still waiting for your answer below."
   while the card shows, removed once the asks are answered.
6. **Left as it is:** automation runs still get Esc on a terminal menu that waits 10 minutes with no
   approval behind it (Automations, "Following"), so a run never needs you all night.
7. **Sessions the daemon runs through the SDK wait** (2026-10-30, follow-up). They still got a no
   with the away message after 10 minutes while the phone was told the ask had gone to the terminal,
   which they don't have. Now their ask simply stays pending (no timer, `expiresAt: null`): the session
   needs you and the phone keeps the card until it is answered, with no notice. An automation's own
   run keeps the stop, away (`autoDeny`, `stoppedForAway`), since automations are left as they are
   (6). The phone's band counts down ("auto-deny in 9m") only where Hypernova will say no: Codex and
   an automation's run, never the owner's Claude Code asks.
8. **Never Esc on the owner's dialog** (follow-up). An automation run that continued one of the
   owner's sessions no longer presses Esc on that session's Claude Code permission dialog (an ask
   handed back there) after 10 minutes: the run stops following it, away, and the dialog stays. The
   run's own sessions keep the Esc of 6.
9. **Automations wait too** (owner, 2026-10-30: "no 10 min no, just keep open forever"). This
   replaces 6, 7's automation exception and 8: an automation's SDK run gets no 10-minute "no"
   (`sdkAwayRule` is always `never`), a run never presses Esc on a terminal menu however long it
   waits, and the 12-hour watch spares a run while it waits on the owner (`needs_you`).

## Default mode for new sessions (2026-10-30)

The owner's new sessions kept starting in Ask: the sheet carried over only Accept edits and Plan,
and he works in Auto. He chose a setting for it.

1. **Settings → New sessions, "New sessions start in": Ask, Edits, Plan or Auto**, kept on the
   phone (`data/NewSessionMemory.kt`, `newSession.startMode`). Ask until he picks one. Choosing
   Auto there goes through the think-twice card, as everywhere; a sheet that then opens in Auto
   shows no card, since it was chosen once already.
2. **The New session sheet opens on it every time.** The last session's mode isn't remembered any
   more (this replaces "the mode unless it was Auto or Bypass"). The Mode chip still changes it
   for that one session, and that never changes the setting.
3. **Bypass isn't offered** as the default: it waits for the fingerprint or the screen lock each
   time it's chosen (Bypass mode and the think-twice card; The owner's morning answers, 2).
4. **Switching a session to Claude Code** (the agent switch sheet) starts in the same mode. Codex's
   modes are untouched: the sheet still carries Codex's last one over (Read only or Can edit).

## Session sheet in tabs (2026-10-30)

More is about to go in the session sheet (the effort, a command list with /btw, a restart job), so
the owner had its one long scroll put in tabs first.

1. **The header stays** (the name, the project and short id), and **one summary line under it is
   always in view**: the mode's glyph and words, the model's chip, how long it has run (start to last
   activity, after a stopwatch), the agents at work and the calls blocked when there are any. Drawn as
   the app's metadata is, not "·"-joined (DESIGN.md); short of room, whole parts give way.
2. **Four tabs: Overview, Permissions, Agents, Session.** Overview has the model and the plan's
   windows; Permissions the mode and the blocked calls; Agents the agents at work with the running
   count; Session where it runs and the Home card's menu. Close stays under them. A Commands tab is
   coming; until then there is none (no empty tab).
3. **It opens on Overview**, or on Permissions with the blocked calls in view from the strip's blocked
   mark. The open tab is kept while the sheet is; the next time it opens on Overview again.
4. **Nothing changes on the session's own screen.** The strip and the status line still open the
   sheet; every action in it does what it did.

## Unread and finished on Completed cards (2026-10-30)

Home, idea HM6: with many `claude agents` jobs the owner couldn't tell which finished replies he
hadn't read.

1. **An unread reply is a mint dot before a Completed card's title**, nothing more (no chip, no new
   row). Unread: its last activity (`lastActivityAt`, the card's time) is later than when he last had
   its chat on screen. Opening it, or having it open while replies come in, marks it read.
2. **Kept on the phone, per server** (`data/Unread.kt`, a preferences file per paired computer), no
   daemon change: each phone keeps its own. The demo keeps none.
3. **First run:** a session never opened on this phone counts from when the phone first kept track
   for that server, so every old job is read and only what finishes after is unread.
4. **Completed cards say when they finished** in their stamp, short: `just now`, `5m ago`, `2h ago`,
   `yesterday`, `3d ago` (hours under a day, then by the calendar). Needs input and Working keep
   `1m`. TalkBack: "Session c7, finished 5 minutes ago."
5. **Completed is newest first** (owner, the same day), by that time, the same time by name. Needs
   input and Working stay A to Z, so their cards hold still; unread doesn't change the order.
6. **Stop for idle `claude agents` jobs** (owner, the same day: he couldn't stop an idle one, only
   Rename and Delete showed). The card's menu offers Stop for any job whose process still runs, idle
   included (`claude stop`, the conversation kept); not for one done or stopped already (the session's
   `agentRunning`, docs/PROTOCOL.md, "Session menu"). An older Mac doesn't say: idle offers no Stop.

## Commands in the session sheet (2026-10-30)

A Commands tab, before Session, for asking Claude something aside while it works (IDEAS SC1) and
reaching his commands and skills without typing "/" (SC2, SC5).

1. **Ask on the side first: Claude Code's `/btw`.** A field and Ask; typed into the session at
   once, while Claude works too (never held, never queued behind the turn: that's what it's for),
   only into a terminal Hypernova holds or a `claude agents` job through `claude attach`, never a
   fork. A holder that shows another session is refused, nothing typed. One question at a time.
2. **Its answer shows in the tab, not in the chat.** Claude Code draws it in a panel and keeps it
   out of the transcript, so the Mac reads it off the screen, closes the panel with Space (Esc
   could stop Claude's turn) and the tab asks for it until it's there. Where it can't be read, or
   it ran past the screen, the tab says so with Open the live terminal. The panel's shape is read
   from Claude Code's code: a live look must confirm it (PROTOCOL, "Side questions").
3. **Then the commands and skills, as the "/" list has them:** Recent (sent from this tab, five),
   Pinned (long-press, in the order pinned), then the owner's, then Claude Code's, with a search.
   Recent and pinned are kept on the phone for every project; a project lists only those it has.
4. **A tap sends one that takes nothing; one with an argument hint opens a field under it first**
   (`<…>` needs something before Send, `[…]` or "optional" doesn't).
5. **Claude Code's commands that open a screen of their own in the terminal are marked, not
   hidden:** last, under "Open in the terminal", each with its mark; a tap sends it and opens the
   live terminal (dimmed where there's none). Claude Code's list doesn't say how a command draws,
   so the Mac keeps that list by hand (`commands.ts`, from 2.1.314's own command table); a
   numbered picker (/model, /effort with nothing after) isn't on it, since the phone answers those.
6. **Left out of the tab:** /btw (it has the field), /logout (one tap would sign Claude Code out on
   the Mac) and /stop (the Session tab's Stop). The "/" list in the session's box is unchanged.

## Restarting jobs on an old Claude Code (2026-10-30)

Claude Code updates itself, but a `claude agents` job keeps the binary it started on until
`claude respawn` (IDEAS AG4). Seen the same day: the hypernova job ran 2.1.312 with 2.1.314 installed.

1. **The daemon knows each job's version.** Claude Code writes `version` into the job's registry
   entry (`~/.claude/sessions/<pid>.json`; the process's `/proc/<pid>/exe` agrees, `versions/2.1.312`).
   The installed one is the file `claude` resolves to (`versions/<version>`), read again as it
   changes, or `claude --version` once per install for any other. Only a job with a process is
   compared: a stopped one has none, and says its version again once woken (job processes are
   `claude bg-spare` processes started ahead, so even a fresh one could be behind).
2. **The phone says it in the session sheet's Session tab only:** "Runs Claude Code 2.1.312; 2.1.314
   is installed", quiet, above the actions, with **Restart** first among them. The Home card's
   long-press menu has Restart too, for such a job only. Nothing on the session's own screen.
3. **Restart asks first,** saying a job at work is interrupted. The attach holder ends first, as for
   Stop; Claude Code's own words come back when it refuses.
4. **One job at a time.** No "restart all" yet: `claude respawn --all` restarts every job, current or not.

## Effort for Claude Code sessions (2026-10-30)

The phone offered a reasoning effort only for Codex. The owner chose both places for Claude Code's
(IDEAS.md, NS1 and SS3):

1. **New session: an Effort chip** between the model and the mode, opening a picker of Default, Low,
   Medium, High, Extra high and Max. Default passes nothing (Claude Code's own); a level starts the
   session with `--effort`. The last one started with is remembered on the phone, as the model is.
   Codex's sessions show no such chip: their effort stays on the model chip and in its picker.
2. **Session sheet, Overview: the effort under the model**, and a tap changes it while the session
   is open: the Mac types `/effort <level>` into its terminal (a `claude agents` job's through
   `claude attach`, never into a holder that shows another session). The five levels only: there is
   no "back to default" from here.
3. **What it shows** is what Claude Code's status line says (it reports the level, default or not),
   else what the session was started with or last set to.
4. **Nothing new on the session's own screen** (owner): not in the chat, not in its header.

## No name service, Mac app or website (2026-10-30)

The owner: remove the visible ties to the project this one started from; a Linux server and the
Android app, local only. The entries above about the Mac app, the name service
(`hypernova.observer`), its App Links and the project website stay as history.

1. **Removed from the repository:** `mac/` (the menu bar app), `names/` (the name service's
   Worker), `site/` (the website), their workflows (`mac.yml`, `names.yml`) and
   `scripts/release.sh` (it built the Mac app's disk image and the glasses' package). Releases are
   `android-release.yml` alone (docs/RELEASING.md).
2. **Removed from the daemon:** the private name and its certificate (`names.ts`,
   `names-client.ts`, `acme.ts`), `hypernova name`, `/local/name` and `/local/name/release`,
   `/local/status`'s `name` and `downloadAnywhere`, `?name` on `/local/pair/start`, and the
   `nameService`, `nameTermsShown`, `nameServiceUrl` and `acmeDirectory` settings (with
   `HYPERNOVA_NAMES_URL` and `HYPERNOVA_ACME_*`). The LAN listener no longer reads the TLS
   ClientHello for a name: every connection goes to the pinned server, as before for an address.
   An older `settings.json` keeps those keys, unread, and `<support>/names/` stays on disk.
3. **Kept:** the licence, `NOTICE` and the third-party notices; the package name
   `com.prudnikweb.hypernova` (in-app updates depend on it); the app still reads a pasted
   `hypernova.observer/pair#…` link from an older computer, from its fragment, fetching nothing.
4. **Links** in the app, the daemon and the docs point at `https://github.com/ljmerza/Hypernova`.

## Previews, Restart all and effort defaults (2026-10-30)

1. **A preview's title is what was tapped** (`localhost:5173`, or the file's name), with the page's
   `<title>` under it when it has one; never the server's address it is proxied through, which
   confused the owner. A dev server that stopped: "Nothing answers on port 5173 on your server."
2. **Restart all** (replaces "One job at a time" above): a quiet, dismissable notice on Home, "3 jobs
   run an older Claude Code", with Restart all, asked first (a job at work is interrupted). Each job
   is `claude respawn <job>`, its attach holder ended first; never `--all`. Nothing on a session's screen.
3. **Effort on the Claude subscription only:** no Effort chip in the New session sheet, and no
   Effort row in the session sheet, for OpenRouter or a custom provider.
4. **A resumed session keeps its effort:** started again in a terminal, it gets `--effort` with the
   one it last had; the SDK passes it with every query. Still no "Default" mid-session.

## Rules in effect (2026-10-30)

IDEAS SS5: the sheet said the phone knows no allow rules. It now shows Claude Code's, read-only, so
the owner can see why a call asked or didn't. This supersedes "Nothing new from the Mac … the sheet
shows none" (The session sheet, 3).

1. **Permissions tab, after the mode and the blocked calls: one "Rules in effect" seam, folded,**
   with the deny, ask and allow counts. Open, one line on how they weigh (deny beats ask, ask beats
   allow), then each source as a row with its counts, which opens to its rules in mono: the managed
   policy, this session's own (an automation's allow rules, "this session" answers), project local,
   project, user, in Claude Code's precedence order, highest first. A file that couldn't be read
   says so on its row; sources with no file share one quiet line. Read each time the tab opens.
   Not for Codex.
2. **Only the permissions lists leave the Mac** (`allow`, `ask`, `deny`, `defaultMode`,
   `additionalDirectories`), cut to size: settings files hold secrets (`env`, `apiKeyHelper`, MCP
   servers). Only the fixed files for the session's own folder are read; the route takes no path
   (docs/PROTOCOL.md, "Rules in effect").
3. **Read-only for now:** adding and removing rules is PA1, the owner's call. The owner made it for the user-level file: "Permission rules, edited" (2026-11-04). This part stays read-only.

## claude agents on by default (2026-10-30)

`settings.claudeAgents` was off unless written by hand into `settings.json`, which bit the owner on a
second server (his sessions there never showed as `claude agents` jobs).

1. **On for a Linux install.** `hypernova setup` writes `"claudeAgents": true` while `settings.json`
   doesn't say, before the service starts (and tells a running daemon); never over the owner's own
   `false`, nor over a `settings.json` it can't read. Running setup again on a server that never had
   it turns it on.
2. **A switch in the app:** Settings → Agents & providers → Claude Code → Sessions in claude agents
   (`POST /v1/claude {agents}`), with one line saying what it does. The daemon takes it at once,
   without a restart: each poll reads the setting, and turning it on reads the job list right away.

## /btw from the prompt box, commands as typed, pasted images, links (2026-10-30)

The owner typed `/btw I'm testing the btw` in the session's box while Claude worked: the chat drew
a skill's chip and "YOU · SENDING…", and the answer only showed in the terminal, its panel left open.

1. **"/btw <question>" in the box goes as the Commands tab asks it** (the side-question route,
   never held), not as a prompt. A deliberate exception to "nothing new on the session's own
   screen", asked for by the owner: the chat shows the "/btw …" line as a sent command, where it
   falls in time, kept in the app's memory per session (the transcript never has it; an app restart
   forgets it), and **the answer is a card that slides up over the box**, not a row in the chat and
   not a pop-up: "Answering…", then the answer (selectable), Claude Code's error words, or Open the
   live terminal where it couldn't be read or ran past the screen. Swiped sideways or pulled down,
   it goes, on this phone only; the Commands tab still has the last one. Files in the box stay
   there (a side question takes none). This updates "Commands in the session sheet", item 2.
2. **The real panel, seen on the owner's phone** (84 columns): its footer wraps beside the status
   line's "← 4 agents", which the reader didn't expect, so no answer was ever read. The daemon reads
   the footer's rows as one now (PROTOCOL, "Side questions"; `test/fixtures/btw-screens`).
3. **Claude Code's own commands read as typed**: /btw and the others Claude Code runs at once
   (/stop, /tasks…) are COMMAND rows ("/btw I'm testing the btw"), as /model and /effort were, with
   what they printed under them; skills and the owner's commands keep their chip.
4. **Commands Claude Code runs at once are never held** (held prompts): typed now, or refused as an
   unheld prompt is. Regular ones wait their turn as before.
5. **A pasted image is an attachment**, as the paperclip adds one (the clipboard's, or a keyboard's
   such as a screenshot suggestion); anything else pasted stays text. The box became a
   TextFieldState field for it (only those take a keyboard's images); its look is unchanged.
6. **Every web address in the chat is a link** (bare `https://…` and `www.…`, Markdown's
   `[words](url)`), in replies and the owner's messages; not in code blocks, tool output or an
   agent's card (a tap there does something else). **A tap asks first**: "Open this link?" with the
   whole address, its scheme and host bright (what's before an "@" dim, so a lookalike shows),
   Open (the phone's browser), Copy link, Cancel. A dev server on the Mac (`localhost:5173`) opens
   its in-app preview at once, as its pill does; Hypernova's own ports and any other scheme
   (`intent:`, `file:`, `javascript:`, `content:`) are never links.

## Argument helpers in the Commands tab (2026-10-31)

IDEAS SC3 and SC8, in the session sheet's Commands tab only. This updates "Commands in the session
sheet", item 4, for these four.

1. **A tap on Claude Code's own /effort, /model or /rename opens a helper, through its route, not
   typed:** /effort its five levels as chips under its row, the session's lit (`…/effort`, as the
   Overview's Effort part, on the subscription only); /model the Overview's model picker, over the
   sheet (`…/model`); /rename the rename sheet with the name filled (`…/rename`, where the Mac holds
   a terminal or attaches to a job). Where a route doesn't reach, the field as before. A skill of the
   same name is the owner's: its field.
2. **/compact opens a small sheet**: one line on what it does, an optional "Keep…" line, Compact.
   It sends `/compact`, or `/compact <focus>` trimmed onto one line (a line break would send it early).
3. **Recent counts a helper's command once it's sent** (an effort once set); the model picker and
   the rename sheet finish on their own, so those count once opened.
4. **The chat screen is unchanged** (owner, the same day: nothing more added to it): its "/" list,
   its box and the usage strip's Compact, which still sends `/compact` with one tap.

## Time, git and files touched in the session sheet (2026-10-31)

The owner picked ideas SS7, SS8 and SS9 for the session sheet only ("is it stuck or slow", what it
changed, which branch), compact, nothing on the session's own screen.

1. **In the Session tab, before WHERE IT RUNS:** TIME, then GIT. Overview stays the model and the
   plan's windows (the tab most opens land on, kept short), and the summary line already says how
   long it has run; the Session tab is the facts about this run, live ones first.
2. **TIME:** Started (the phone's clock: `14:05`, `Wed 9:30`, `17 Oct 8:00`), Running for (to now;
   `Ran for`, to its last activity, once ended), This turn in mint while it's in a turn (working,
   starting or waiting for an answer), Last activity (`just now`, `2m ago`, `yesterday`).
3. **This turn is the Mac's clock:** a new `turnStartedAt` on the session, set when it goes into a
   turn, kept while it waits on him within it, and cleared when it's out, so reopening the chat
   doesn't restart it. A turn already running when the daemon started counts from Claude Code's
   registry stamp for it, else from then. Home's "for 12 min" reads the same clock (below).
4. **GIT:** Branch with `↑2 ↓1` against its upstream in mint (`no upstream` dim; even shows
   nothing), Worktree when the folder is a linked worktree (git's name for it), Uncommitted files in
   the folder (`none` when clean; left out when the next line already says the same), then the line
   to What changed, `7 files touched` and `+120 −30`, which opens the What changed screen over the
   sheet (scoped to the session as before; `7 files changed` when none is known to be this
   session's). Not a repository: no GIT part. The counts are as of the last fetch: nothing is
   fetched.
5. **The daemon's git line** rides on the changes route (`upstream`, `ahead`, `behind`, `dirty`,
   `worktree`): two read-only local commands in the session's folder, 3 seconds at most (then left
   out, the changes still come), kept 5 seconds per folder and branch.

## Home cards: what it's doing, for how long, and swipes (2026-10-31)

The owner's picks from IDEAS (HM1, HM7, HM2), with the cards kept as uncluttered as they are: no
new chip, no new row, nothing on a session's own screen.

1. **A Working card's second line is what it's doing now** (HM1): the to-do under way as Claude
   words it while under way, with its tally, "Running the tests 3/7" (done of all, as the chat's
   status bar counts), else the session's activity ("Bash: npm test"). One quiet line, ellipsized,
   the tally kept. Needs input keeps its ask; Completed keeps its last line and "finished … ago".
   The daemon sends the list in short on the session (`Session.todo`, PROTOCOL), so Home asks for
   no to-do list per card.
2. **"for 12 min" at that line's end** (HM7): since the current turn started, kept while it waits
   on him within the turn; `for 1 h 5 min` past an hour, `for 1 d 3 h` past a day, nothing in the
   first minute. It's the session sheet's turn clock (`Session.turnStartedAt`, above: set as the
   session goes into a turn, from Claude Code's registry stamp when the daemon first sees it busy,
   cleared once it's idle, failed or ended); the two branches each added one, merged into this one.
   A session working only through its agents has none, so it shows none. The figure ticks on its own minute, alone: no card recomposes for it.
3. **A swipe left on a card** (HM2), a reveal with the action under the card, a haptic tick at the
   threshold, the card springing back: **Needs input opens** it; **Completed stops** a `claude
   agents` job whose process still runs (`agentRunning`, as the menu's Stop), **else deletes** it
   (`claude rm`), asking first with the long-press menu's own confirm. Working cards don't swipe,
   nor does a Completed card that isn't a job. The demo only opens. The long-press menu, the list's
   scroll and Allow and Deny work as before.

## What Always covers, and allowing several (2026-10-31)

IDEAS PA2, PA3 and PA6, the owner's picks. One constraint over all three, his words: "I don't want
to clutter the chat screen, we can't have anything else added to that."

1. **The approval card stays exactly as it was.** Deny, Always, Allow, "Allow all … this session"
   where offered, and the "Yes, and don't ask again" line. Nothing new on the chat screen.
2. **Always opens the Always sheet** where Claude Code suggests a rule: the rule (`Bash(npm test)`)
   in an editable field, quick widenings under it (the command as a prefix, `Bash(npm test *)`, a
   space then `*` as Claude Code 2.1.314's own suggestions write it, the older `:*` in a file still
   read as a prefix; its first two words as one; the whole tool, said as allowing all of it), Claude Code's own to go
   back to, and **where it goes: This session, This project or Everywhere**. It starts on Claude
   Code's rule and Claude Code's place (the project, for a command), so a plain Always allow does
   what Always did before. A rule that isn't `Tool` or `Tool(pattern)` says so and can't be saved.
   Always allow, then the fingerprint or the screen lock, which names the rule and the place. Where
   the suggestion has no rule (a mode, a folder), Always goes straight to the fingerprint as before.
3. **"This project" is the project's local file** (`localSettings`, `.claude/settings.local.json`),
   not `projectSettings`: Claude Code keeps the local one out of git, so a rule from the phone never
   lands in a commit for others; it's also where Claude Code's own "don't ask again" puts it.
   Everywhere is the owner's user settings (`userSettings`). This session saves nothing.
4. **Claude Code writes the rule, never the daemon.** The answer goes back in the hook's allow as
   `updatedPermissions` with that destination, the way its own dialog does it (checked in Claude
   Code 2.1.314). The daemon reads no settings file for this and writes none. Found on the way: the
   old Always already saved Claude Code's suggestion to the project's local file, not "for the
   session" as PROTOCOL said; now it's said and chosen.
5. **Allow these N lives in the session sheet's Permissions tab**, not in the chat and not on the
   Home card: with two or more of a session's tool asks waiting (parallel agents), "Asks waiting",
   each command listed with the agent that asks, and "Allow these 3", confirmed once in a dialog.
   Each is allowed as its own Allow, with no rule. Only Allow: a deny stays one at a time on its
   card, and a question or a plan waits for its own answer. Never automatic. Only the asks the
   phone has as approvals; Claude Code's own dialog in a terminal is answered on its card.

## Questions one at a time (2026-10-31)

The owner, on a question with two questions ("Versioning", "First version"): he "didn't see the
submit button" and couldn't "move back and forth between steps of the form". The card stacked
every question with their descriptions and put Send answers under the last, off the screen.
Only the question card's insides change; nothing is added to the chat screen.

1. **Several questions are steps**: one at a time under "1 of 2 · Versioning", a dot for each
   (filled once answered; a tap goes there), and Skip, Back and Next under it. On the last, Send
   answers sends them all at once, enabled once every question has an answer (one option, at least
   one of a multi-select, or "Other…" with words); while one is open it says which, and a tap goes
   to it. Back and Next keep every answer. Claude Code would take fewer answers (its form lets one
   go unanswered); the phone asks for all, as before.
2. **The buttons always show**: a step's options scroll past 45% of the screen, under its header
   and above the buttons; typing under "Other…" brings the buttons up above the keyboard.
3. **One question stays as it was**: pick, then Send answer (Skip beside it).
4. **Multi-select labels are joined as Claude Code joins them**: by ", ", a label with ", " or a
   quote in it in quotes, so Claude reads the list back right.
5. **The same form in the terminal** (an ask handed back after 10 minutes): its menu card gets the
   form's tabs, Back, a chip per question (✓ once answered) and Submit, Next, pressing ← and → there
   (PROTOCOL, `menu.steps` and the menu route's `move`/`step`). Which tab is open shows only in
   colour, so no chip is marked; a jump presses ← to the first, then → to it. Laid out from Claude
   Code 2.1.314's code, not a captured screen: a live look must confirm the row reads, ← and → move
   there (also from "Type something.", which gets ↑ first) and "Submit answers" shows as an option.

## Semantic versions (2026-10-31)

The owner's decision: proper semantic versions from conventional commits, no more `-ljm.N`.

1. **Each release is the next `vX.Y.Z`**, counted from the commits since the last one, as
   semantic-release does (`scripts/next-version.sh`): a breaking change (`type!:` or a
   `BREAKING CHANGE:` line) is a major, a `feat:` a minor, anything else a patch. Merge commits
   don't count, the commits they bring in do. The first is **v0.3.0**, and nothing goes under it.
2. **The files carry the version:** `hypernova-vX.Y.Z.apk` and
   `hypernova-server-vX.Y.Z-linux.tar.gz`; the APK's versionName is the version (the workflow
   passes `-PappVersion`), its versionCode still the build minute.
3. **The notes group the commits** into Features, Fixes and Other, without the `type(scope):`
   prefix, then the install, with the one-line `get.sh`.
4. **Commits are conventional from now on** (CLAUDE.md, docs/RELEASING.md, "Commits"), for anyone
   working here.
5. **The `v0.2.0-ljm.N` releases (N = 1 to 28) become `v0.2.N`**: tag, title, notes and asset names, by `scripts/rename-releases.sh` (a dry run unless `--apply`).
   The newest stays the latest until v0.3.0. The entries above that name `-ljm` tags are history.

## A notice when a job dies (2026-10-31)

Idea NT4: a `claude agents` job that crashed or ended on an error just showed as done or ended.

1. **Claude Code's own verdict decides** (`daemon/src/job-deaths.ts`): a job's state file
   (`~/.claude/jobs/<job>/state.json`) ends `done` when it finished, `stopped` when it was stopped
   (`claude stop`, the phone's Stop, a signal) and `failed` when it died: a crash or error exit
   ("exit 1 — …", "SIGKILL (137)"), its process gone mid-turn, an API error that ended it, Claude
   giving up. Its `detail` is the reason. Read for every job `claude agents --json --all` doesn't
   show at work or blocked, again only when the file changes. Found in Claude Code 2.1.316 (its
   `crashed` is on the way to `failed`); a later version may say it differently. Hypernova doesn't
   guess from a process vanishing: Claude Code's supervisor watches its own jobs, and one that was
   down says `process gone while supervisor was down` when it's back.
2. **Said once per death, never for the owner's doing.** The daemon keeps each job's last state
   (`<support>/job-states.json`): a death is a job last seen alive now `failed`, so a restart of the
   daemon neither repeats an old one nor misses one while it was down, and a job first seen dead
   says nothing. A job stopped, deleted or restarted from the phone in the last minute isn't a
   death, whatever it ends as; a deleted one leaves the list. One Claude Code is respawning
   (`…; respawning`) is said only if it's still dead a minute later.
3. **The phone says it as a session stopping on an error** (`{t:"job.died"}`, docs/PROTOCOL.md,
   "Session menu"): a banner while the app is open, else a notification in Session updates, "<name>
   stopped on an error" over Claude Code's reason; a tap opens the session. No new channel or
   toggle: the others have none either.
4. **Home's Completed card says `Stopped with an error`** in the danger colour as its line
   (`Session.died`), no new row; the session's chat shows nothing (no clutter there).

## Enter sends (2026-10-31)

The owner: "When I press Enter it [should] submit, it doesn't do new line."

1. **A setting, Settings → Typing → Enter key: Send (the default) or New line**, kept on this phone
   (`data/EnterKey.kt`, `ui/components/EnterKeyPref.kt`); a change reaches open boxes at once.
2. **On Send, Enter is the box's own Send**, the same path as its button (/btw to the side question,
   files, held prompts): the soft keyboard shows Send for Enter, and the text still wraps up to its
   lines (6 in the session's box). An empty box: Enter does nothing, no new line either. Hands-free
   dictation: Enter is Done, then Send once the words are in. A hardware keyboard's Shift+Enter is a
   new line; the soft keyboard has none then (pasted lines still paste as they are). A keyboard that
   types a new line for Enter instead of pressing Send has it taken back and sent.
3. **On New line, Enter is a new line as before** and only the button sends.
4. **Where**: the session's prompt box, the New session prompt (Enter is Start), /btw and a command's
   argument in the Commands tab, and a quick prompt being edited (Enter is Save). Left as they were:
   the automation and workflow prompt editors, the text carried to the other agent, an answer's
   "Other", the edit of a waiting prompt; one-line fields already submit on Done. Nothing new on the
   chat screen: only the key changed.

## The phone's recognizer for dictation (2026-10-31)

The on-device recognizer heard noticeably worse than the keyboard's voice typing. The owner chose a
setting, defaulting to the keyboard's recognizer. This refines "Voice stays on the phone"
(2026-10-30): dictation's audio still never goes to the Mac, and no cloud voice of Hypernova's own
comes back, but by default the phone's own recognizer may send it to Google, as the keyboard does.

1. **Settings → Voice → Voice recognition: Phone's recognizer | On-device only**, default Phone's
   recognizer, kept on the phone (`VoicePrefs`), from the next dictation on. One line says where the
   audio goes: "Phone's recognizer: as your keyboard's voice typing, may use Google's servers.
   On-device only: never leaves the phone, less accurate." Nothing new on the chat screen.
2. **Phone's recognizer** is `SpeechRecognizer.createSpeechRecognizer` (the default recognition
   service, normally Google's), without `EXTRA_PREFER_OFFLINE`. **On-device only** is
   `createOnDeviceSpeechRecognizer` with it, as before. Everything else is as it was: partial
   results (the dim live words), 4 s of quiet, no language set (the recognizer's own), Send while
   dictating, the errors.
3. **Fallbacks** (`DictationChoice.engine`): Phone's recognizer with no default service uses
   on-device. On-device only with no on-device recognizer has no mic ("Dictation isn't available on
   this phone."); it never falls back to the phone's recognizer, which would break its "never leaves
   the phone". Neither: no mic, as before.
4. **Both, from Android 13:** `EXTRA_ENABLE_FORMATTING` = `FORMATTING_OPTIMIZE_QUALITY` (punctuation
   and capitals, tuned for quality over speed) and `EXTRA_MASK_OFFENSIVE_WORDS` = false (words as
   said). Older Android gets neither. Whether a recognizer honours them is its own affair.

## The last 30 days as a bar chart (2026-10-31)

The owner: "remove the galaxy image and make this stats section a generic stats section instead.
Each section is good but make the 30 days generic like the others."

1. **The spiral galaxy is gone** (`ui/stats/Galaxy.kt`: the disc's painted arms, dust and bulge,
   the stars by size and light, the slow turn, the "TODAY" name beside the newest star) and its
   caption "One star a day: its size is the hours, its light the tokens." with it.
2. **In its place a card like the others** (DESIGN.md, Statistics): the same seam `LAST 30 DAYS`
   and trail, a GlassCard, one bar a day for the hours of work, oldest left and today right in the
   accent, a day without work a faint tick, light labels only (the first day, the middle one,
   TODAY, the scale's hours). A tap or a drag across picks a day; its line stays under the chart
   as before (`SAT 31 OCT  ⏱ 9h 17m  ⬡ 435M`), today by default. Days outside the chosen range
   stay, fainter, as the galaxy's did.
3. **Tokens are only in the day's line now**: the bars draw the hours alone (the galaxy drew tokens
   as a star's light). Same data as before (`days[]` of `/v1/stats`), no daemon change.
4. **TalkBack**: the chart says its busiest day, then the picked day; "Day before" and "Day after"
   stay as its actions.

## Rename, Stop and Delete for Codex sessions (2026-10-31)

The owner couldn't rename or delete a Codex session: the Home card's long-press menu and the
session sheet's Actions offered nothing for one. Codex's app-server has the calls (its generated
0.164.0 protocol: `thread/name/set`, `thread/delete`, `thread/archive`), so Hypernova uses Codex's
own, not a name or a hiding of its own (docs/PROTOCOL.md, "Session menu").

1. **Rename** is Codex's `thread/name/set`: the name is Codex's, so `codex resume` shows it too. A
   thread Codex never wrote down, or a Codex without the call, keeps the name in Hypernova only.
2. **Delete** is Codex's `thread/delete`, for good, as `codex delete`; the word stays "Delete"
   because that is what happens. Asked first like a job's Delete, with its own line: "Codex deletes
   the conversation for good, so codex resume won't find it either. A terminal open on it closes."
   Not `thread/archive`: that would be "Archive", and it isn't what the owner asked for. A Codex
   without the call says so and nothing is forgotten. A `codex delete` elsewhere removes the session
   from Hypernova too.
3. **Stop** is the existing interrupt (the turn ends, waiting prompts come back named), offered
   while the session works or waits on the owner. No Restart: that's `claude agents`' own.
4. **Home's swipe stays as decided** (HM2: only a job swipes): a Completed Codex card doesn't swipe
   to Delete, since that one can't be undone. The menu and the session sheet's Actions (the same
   `MenuOffer`) have it. Nothing new on the chat screen.

## No demo mode (2026-10-31)

The owner chose to remove the demo entirely. The entries above that mention the demo are history:
what they say about it no longer holds.

1. **No demo in the app**: no "Explore with demo data" on the onboarding or the "unpaired" screen,
   no Demo row in the switcher, no Demo mode in Settings. A phone with no paired server sees the
   onboarding and the pairing steps only.
2. **Gone with it**: its sample data and its own hub (`FakeHub`) with its automations, files,
   statistics, models, provider checks, dictation, chat usage, to-dos and changes; the sun's
   time warp and long press; the demo-only cron reader (a real server checks schedules itself);
   and every branch for it on the screens, which keep what they did with a real server. `Hub` has
   no `isDemo`, and `LinkState` no `Demo`.
3. **An app last left in the demo** forgets the flag it kept (`demo` in its preferences) the first
   time it starts, and opens on its paired server, or on the onboarding if there is none.
4. Nothing on the daemon was the demo's. Nothing new on the chat screen: this only removes.

## Servers fetch the app's releases; Settings offers the update (2026-10-31)

The owner: after a release nothing told the phone, and Settings showed no update. Decided:

1. **The daemon learns of releases itself.** It asks GitHub for the latest release (unauthenticated,
   30 s after start and every 6 hours, with the ETag, waiting out a rate limit), reads the
   release's `hypernova-vX.Y.Z.json` (versionCode, versionName, the APK's SHA-256; the release
   workflow now attaches it), and only when that versionCode is higher than the APK it hands out,
   downloads the APK, checks the SHA-256, and puts it in `<support>/android/` with the note
   last. Never fails the daemon: offline or an error is a line in the log.
2. **A local build wins when it's newer.** An APK an admin put there, or a dev build,
   with a higher versionCode is never replaced by an older or equal release.
3. **On by default**, the setting `releaseCheck` turns it off (`POST /local/settings` or
   settings.json). docs/SECURITY-MODEL.md says what GitHub sees and how the APK is checked.
4. **Connected phones hear of it**: `{t:"app", app}` when the offered APK changes (a release, an admin's
   APK, removed), so no daemon restart or reconnect is needed. Older apps ignore it.
5. **Settings → About** shows "Update available · 0.6.0" with **Update** under the App row while a
   newer app is offered, the same flow as the banner (downloading with its percent, checking,
   Allow, Install, Try again); nothing when there's none. The App row names the installed version as
   it really is: a local build's versionName now comes from `git describe` (`0.5.0-3-g1a2b3c4`),
   not a fixed default. The update card above stays as it was.
6. Nothing new on the session chat screen.

## The 5-hour window only when reported; the session top bar is the owner's (2026-10-31)

On the owner's Claude Max account, Claude Code's `/usage` stopped showing a "Current session" row at
2026-10-31 05:09 UTC (the usage probe's log went from "5-hour 14%, week 62%" to "week 62%"); the
owner says Anthropic dropped the 5-hour limit for Max and a new Ultra plan, and renamed the plans
Pro, Max and Ultra. We can't check that, so the rule is the data's. Decided:

1. **A 5-hour window shows only while Claude Code reports one.** No list of plans: a plan that has
   one shows it, one that comes back to one shows it again.
2. **The daemon says none, not the last one.** It kept the last 5-hour reading and rolled it into
   fresh, empty windows for ever (a 0% meter with a made-up reset). Now a reading that lists every
   window and has the week without a 5-hour one (the probe's `/usage` screen with no "Current
   session" row, a status line's `rate_limits` with `seven_day` and no `five_hour`) clears it:
   `Usage.fiveHour` is `null`. A 5-hour reading no newer than that (an idle session's status line
   still carrying the old window) doesn't bring it back; a newer one does. A weekly limit (which
   carries the week alone) says nothing about it, and a 5-hour limit the account is stopped at
   keeps it. The probe's log line says "no 5-hour window".
3. **The phone:** no 5H on Home's usage card, the session sheet's Usage part, the chat's top bar or
   the widget's footer. The sun's disk, the widget's star and their TalkBack follow the week then,
   as where Codex leads on a week-only plan. The limit and reset automation templates (Carry on
   after the limit, Do it when I have budget again, Switch provider at the limit, Night shift, Fix
   the tests while I sleep) start on the week, the Carry
   on blurb says "your usage limit", and a run's budget offers no "Of the 5-hour window" (unless
   one is set, so it can be turned off). Plan names are Claude Code's own (`subscriptionType`),
   capitalised: "ultra" is "Ultra".
4. **The session top bar is the owner's choice** (his final word the same day, over two earlier
   passes: mode and effort, agents and the turn's time in the freed space; then mode and effort
   alone). **Settings → Session top bar** lists the parts, each with a switch, in the order the bar
   shows them, moved with up and down arrows (not dragging: the list is inside Settings' scrolling
   list, and arrows work with TalkBack), kept on the phone, applied at once, with **Reset to
   default**. The parts: the context ring, mode and effort (`auto · high`; the effort only for a
   Claude session with one; Codex its mode), the 5-hour window and its reset (only when reported),
   the week and its reset, the model, the tokens, the agents at work (`3 agents`, only when more
   than none; a tap opens the session sheet on its Agents tab) and this turn's time (`4m`, only in a
   turn). **Default:** the context ring, mode and effort, the 5-hour window, the week; the rest off.
5. **Nothing drops for room:** the bar stays one line and scrolls sideways under a finger, fading
   at an edge where there's more; a tap, not a drag, opens the session sheet. TalkBack reads one
   sentence of what it shows, then the queue. This replaces the strip's give-way order (FitRow).
6. Nothing else new on the chat screen.

## Agents with no transcript, and "Mac" on a server (2026-10-31)

The owner tapped a helper agent working in a `claude agents` job's chat ("claude", CLAUDE AGENT,
one tool call) and got "That agent's transcript isn't on the Mac." on a Linux server.

1. **Claude Code's own helpers are not agents of the session.** Its forks of the main conversation
   (memory upkeep, summaries, prompt suggestions) send subagent hooks under an id that names no
   file, with no meta file; in a `claude agents` job they carry its main agent's type, `claude`. A
   hook from an agent the daemon doesn't know counts only once its meta file is found, so these get
   no card (docs/PROTOCOL.md, "Agents and workflows").
2. **An agent's file is looked for further down** its session's own subagents folder when it isn't
   flat or in a workflow's folder (up to 6 folders down, no links), and never outside it.
3. **Starting, not an error.** An agent just started (under 2 minutes) whose file isn't written yet
   answers `starting`; its screen says "Starting…" and asks again every 1.5 s.
4. **The daemon's messages name this computer**: "the server" / "this server" on Linux, "the Mac"
   on a Mac (`MACHINE`, platform.ts). Messages about a Mac-only feature (its voice, macOS' privacy
   question, opening a window, the Mac app's Setup) keep "Mac".
5. On the session chat screen, only that: those helpers' cards no longer show. Nothing new there.

## Searching Home's sessions (2026-10-31)

The owner's pick from IDEAS (HM8): History's search over Home's live sessions too, without
cluttering Home.

1. **A lens in Home's top bar**, before New session (Sessions tab only). A tap opens a search field
   under the bar, over the top of the list, with the keyboard up; Back or its cross closes it and
   clears the words, as does leaving the Sessions tab. Nothing else on Home changes while it's
   closed.
2. **What it searches:** each card's title, project, its folder's own name (when it isn't the
   project's), last line and short hex id (`c7`), any case, every word of the query, History's
   matching (`data/Fuzzy.kt`: scattered letters only when nothing has the words as words). From 3
   characters, once typing has paused 300 ms, the server's full-text search (HI1) is asked too and
   its hits on Home's sessions are merged in, each session once; a hit's card shows the snippet
   under its title, the words in the accent, as History's do. One code path for both
   (`data/HomeSearch.kt` on `HistorySearch`, `rememberFullText` and `HitSnippet` in History.kt).
3. **The groups hold the matches:** Needs input, Working and Completed keep their order (A to Z, and
   newest first for Completed), their counts are the matches, a group with none hides. While words
   are typed the cards above the sessions (account, providers, questions, the usage cards…) step
   aside until the search closes; the offline card stays. Nothing found: a quiet "No sessions
   match".
4. **No daemon change.** `GET /v1/history/search` already searches every session the snapshot lists,
   Home's and History's alike; History leaves Home's hits out on the phone by merging only into its
   ended sessions, and Home merges only into its own.
5. Nothing new on a session's chat screen.

## Card swipes in Settings (2026-10-31)

The owner wanted to set what swiping right or left does on a Home card, not only the one swipe left
decided above ("Home cards: what it's doing, for how long, and swipes", 3).

1. **Settings → Card swipes**, after Display: **Swipe left** and **Swipe right**, each one of
   **Smart**, **Open**, **Stop**, **Delete**, **Rename**, **Restart**, **Mark read**, **Nothing**.
   Smart is the swipe as decided before (Needs input opens; a Completed job stops while its process
   runs, else is deleted; Working and Completed Codex cards don't). **Defaults: left Smart, right
   Nothing**, so nothing changes until he picks.
2. **A pick that doesn't fit a card leaves that way without a swipe**, never something else in its
   place. What fits is the long-press menu's own `MenuOffer`, so a swipe never offers what the menu
   doesn't: Stop for a job or a Codex session while it works or waits (a job idling with its process
   too); Delete for a job or a Codex session; Rename for any; Restart for a job on an older Claude
   Code only; Open for any; Mark read only on a card showing the unread dot.
3. **Codex goes through its own routes** (above, "Rename, Stop and Delete for Codex sessions"):
   Delete picked on purpose deletes a Codex session too, Codex's for good, asked first. Smart still
   keeps a Completed Codex card from swiping to Delete (that decision's 4 stands for Smart).
4. **Confirms as in the menu:** Delete always asks first, Restart asks first, Stop goes at once;
   Rename opens the rename sheet. Mark read marks the reply read on this phone (data/Unread.kt).
5. **Right looks like left, mirrored:** the word in the action's colour under the card at the end it
   uncovers, the haptic tick at 38%, the card springing back. A way with no swipe gives 16dp. Both
   ways on one card don't fight the list's scroll, the long-press menu or Allow and Deny (sideways only
   past the touch slop). TalkBack lists each way's action on the card.
6. **Kept on the phone** (`ui/home/CardSwipePref.kt`, the app's `hypernova_ui` preferences), applied
   to Home at once. Nothing on the session's chat screen.

## Why it asked (2026-10-31)

IDEAS PA7: say what made Claude Code ask, the case the owner hits being an ask rule over auto mode
("Ask rule Bash(python:*) overrides auto mode for this command").

1. **Claude Code's words first, Hypernova's reading second, and said which.** Its terminal dialog
   prints the reason (an ask rule, a permission rule, a hook, a path outside the working folders, a
   safety check); the SDK hands it to a session the daemon runs; the PermissionRequest hook carries
   none (checked in Claude Code 2.1.316), only a suggestion to add a folder when the call reaches
   outside the project's. Otherwise the daemon reads the rules in effect itself: a matching ask
   rule, a file outside the folders, an allow rule that matches anyway (one of Claude Code's own
   checks, most likely), plan mode, or no allow rule. That reading ends "· Hypernova's reading" on
   the phone: it is simplified and may differ from Claude Code's (docs/PROTOCOL.md, "Why it asked").
2. **One line, the rule in mono**, in two places off the chat screen:
   - **The Always sheet**, under the command: when he is about to save an allow rule, an ask rule
     behind the ask matters most (an allow rule doesn't beat it: the next one asks again).
   - **The session sheet's Permissions tab**, next to the rules in effect it comes from: under each
     command of "Asks waiting" when two or more wait, else a small "Why it asked" part for the one
     waiting ask and for Claude Code's own dialog in the terminal (whose card has no Always sheet).
     Nothing shows when nothing waits.
3. **Nothing new on the chat screen or Home.** The approval card, the terminal dialog's card (which
   already shows the dialog's own lines) and the Home card are as they were.
4. **Rules only leave the daemon**, as for the rules in effect: a rule string, never a settings
   file's other keys. A deny rule isn't looked for (one that matched would have refused the call).

## The widget: Needs you (2026-10-31)

The owner: remove the small widget, take the images off the big one and make it a clean list of
what needs him on all his computers, with the details and Deny / Allow. Replaces "Home-screen
widgets (2026-10-15)" above.

1. **One widget.** The small sun widget is gone (placed ones disappear, as Android does when a
   widget's provider goes). The large one stays where it's placed (same provider, `SessionsWidget`)
   and is now **Needs you**.
2. **No pictures.** No sun, planets, usage meters, agents' readouts, nebula or grain: text, the card,
   the command well and the pills, in the app's colours (DESIGN.md, "Widgets"). Usage stays in the
   app and the permanent notification.
3. **Every paired computer, grouped by computer.** The one on screen and the ones watched in the
   background, in the switcher's order; each with something waiting has its name and count, a
   computer with nothing waiting is left out, and with nothing anywhere the list says "Nothing needs
   you". One row per session that needs you: its name and what it waits on (the tool and its command
   or summary; the question; "Plan to review" and the plan's first line; Claude Code's permission
   dialog in its terminal by its title and command; else "Waiting for you"), its oldest approval
   first with "+2 more" for the rest. Oldest wait first. The list scrolls; the widget resizes freely.
4. **Deny and Allow by the notifications' rule.** Deny on every tool request and terminal dialog;
   Allow only beside the whole command, exactly as it will run (`WidgetModel.answerable`, which the
   notifications and Home cards also use); otherwise Open. The answer goes to that row's computer
   (`WidgetSync.answer` with its server; the terminal dialog through the menu route, as a Home card).
   Nothing new to unlock on the home screen: the phone is unlocked there. On a locked phone (a
   lock-screen widget) the buttons answer nothing and open the session after unlocking, as a
   notification's buttons need unlocking first. "Always" stays in the app, with its fingerprint.
5. **A tap opens the session on its computer** (switching to it, `MainActivity.EXTRA_SERVER`);
   questions and plans are answered there. A computer's name opens the app on it.
6. **Offline or not heard from yet: open only.** An offline computer's rows, and a freshly started
   process's kept rows (until that computer's snapshot arrives), are dimmed and only open.
7. **Battery as before:** it redraws when what needs you changes on any computer, at most every
   1.5s, never while the screen is off, with no timer or update period.
8. **No daemon change**, nothing new on the chat screen.

## All servers on Home (2026-10-31)

The owner: "add an option to select All, and show me all servers combined into one view. In this
combined view, if I open a new session, it asks me which server I want." His choice: Home only;
History, Automations, Settings and Statistics keep working on one server and say which. Then: "I
want to be able to select the session and see the details too." Later the same day History joined
in (9): "history can be enabled because you can just search both and that's fine; automations
that's fine to disable."

1. **"All servers" first in the switcher**, only while two or more are paired. Chosen, it is kept on
   the phone (`ServerBook.all`) and survives restarts; picking one computer, or pairing a new one,
   leaves it. With one computer left it no longer shows (the choice waits for a second).
2. **Home's Sessions tab holds every computer's sessions** in its three groups and sorts (A to Z,
   newest first for Completed; the same name and id on two computers by the computer's name), the
   counts all of them. Each card names its computer in its meta line, after the project; nothing
   else on the card changes. Home search filters each computer's and asks each for its full-text
   hits, each merged only into its own (`ui/home/AllHome.kt`).
3. **Everything a card does goes to its own computer:** Allow and Deny, the long-press menu, both
   swipes, its unread mark. **Opening one** makes that computer the one on screen for the
   session's screens (chat, session sheet with its tabs, terminal, agents, files), exactly as with
   one computer, without becoming the one picked; **Back to Home** is "All servers" again and the
   one picked is back on screen (`Core.visit`, `Core.backToPicked`). A notification or widget tap
   while All is chosen opens its session the same way and All stays; their other taps switch, as before.
4. **The cards above the sessions are the one picked last's** (account,
   providers, prompts for gone sessions, outdated jobs, automation questions, the offline card),
   each saying its name: per-computer cards for everything would crowd Home, and a session another
   computer's limit or sign-out stops already says so on its own card (its PAUSED or SIGNED OUT chip).
5. **An offline computer's sessions stay, dimmed**, its tag saying `offline`, and only open (no
   Allow, Deny, swipes or menu), as the widget's rows do: what was running there is still worth
   seeing, and an answer couldn't reach it. "Offline" is any link but connected or reconnecting.
6. **New session asks which computer first**: every paired one with its link, only a linked one
   can be picked; then the New session sheet for it, its folders, models and providers. A
   launcher shortcut or Share keeps to the one picked.
7. **The chip says "All"** on the Sessions and History tabs, its moon the worst of their links;
   Automations and Settings show the one picked last, the chip naming it; Statistics' subtitle
   names it. Switching tabs doesn't leave All. (Settings no longer: "All servers in Settings" below.
   Statistics no longer: "Combined Statistics in All servers" below.)
8. **Unchanged:** notifications, the widget, the chat screen; no daemon change.
9. **History works in All servers; Automations doesn't.** History lists every computer's ended
   sessions in one list, most recent first under its days, each row naming its computer in its
   meta line (an automation's row after its name). Merged by time, not grouped by computer: the
   days are History's own groups, and a computer's group would split each day in two. The search
   and the project chips cover them all; each computer is asked for the words inside its own
   conversations and its hits are merged only into its own; "Searching inside conversations…"
   while any of them looks, "Partial results" when any ran out of time. An automation's runs fold
   on each computer on its own (the same automation id on two is two rows). Opening a row, or an
   automation's runs, makes that computer the one on screen, as a Home card does (`Core.visit`);
   Back is All again. An offline computer's rows stay, dimmed and tagged `offline`, and still open;
   a line under History's seam names the computers that are offline: their sessions are as last
   seen and the words inside them aren't searched (`ui/home/AllHistory.kt`). One computer's
   History is as it was. **Automations stays one server's**: its tab says "Automations are one
   server's: pick a server to see them." and stays where it is, and choosing All from it brings
   Sessions.
10. **The usage cards are every computer's** (owner, the same day: "a card for each Claude Code or
    Codex instance for all the servers at the bottom"; `AllUsage` in `ui/home/UsageCards.kt`): under
    the sessions, each computer's own cards by the one-computer rule (Claude's where Claude Code is
    installed, Codex's while in use, "Claude usage" and "Codex usage" only where both show there),
    in the order paired, each with the computer's name after its title. Two computers on the same
    Claude account each keep their card (the phone can't tell one account from two, and the owner
    asked for one per instance). An offline computer's stay, dimmed, `z2 offline`, as its sessions'
    cards do (the last numbers it sent, still worth seeing; dropping them would make cards come and
    go with the link). Statistics stays the one picked last's (no longer: "Combined Statistics in All
    servers" below); with one computer nothing changes.

### All servers in Settings (2026-10-31)

The owner: "it's weird that certain things are being defaulted back to Z2 when you're in all view,
this shouldn't happen ... disable whatever settings don't make sense or have them combined if that
makes sense, such as server settings, you would just see all of them one by one." Before, All
servers only hid the server's parts and left the rest on the one picked. Now nothing in Settings
acts on the one picked while All servers is on (`ui/settings/SettingsPlan.kt` decides what shows):

1. **Each server's own settings, one block per server**, in the order they were paired, each under
   its name and link (a title-sized heading with the connection chip): its card (Stay awake and the
   battery, the route and address, its daemon, Claude Code and Codex versions, Retry while it can't
   be reached, **Forget**, which forgets that server, not the one picked), **Agents & providers**
   (opening it makes that server the one on screen for those screens, as a session's does, until
   Home is back), **Read aloud** (its voices and speed; each Test its own), **Files** (Browse outside
   projects) and the testing checklist when unlocked. Each block reads and writes its own server
   only. "Turn on in Settings" from a session's files scrolls to that session's server's Files.
2. **A server that isn't connected shows its card alone**, saying "Its settings show here once it's
   connected." with its problem and Retry, and Forget: no controls from its last snapshot.
3. **Then "This phone"**: Voice recognition, New sessions, Display, Card swipes, Session top bar,
   Typing, Notifications (Stay connected in the background is one setting for every server's
   link), the connection log (once: it is the phone's, every server's lines in it) and About.
4. **About's update offers the newest app any connected server has** (the one picked first on a
   tie), downloaded from the server that offers it (`AppUpdate.server`; before, the download always
   went to the one on screen). The app is the phone's, so one row, whoever offers it; the versions
   of each server's software are in its own card.
5. **Unchanged:** Settings with one server picked; nothing on the session chat screen; the update
   banner and the update notification still follow the one on screen.

## Servers update themselves (2026-10-31; on by default since 2026-11-01)

The owner: "for the server auto updating allow it to be a setting ... default no, and then yeah the
server updates itself and then pushes to the client that needs update too." Decided
(`daemon/src/server-update.ts`, docs/PROTOCOL.md, "The server's own update"):

1. **A setting, on by default**: `autoUpdate` (unset: on; owner, 2026-11-01: "change auto update to true by default"; it was off by default the day before). On the phone it is one switch in the
   server's own section of Settings, **Update this server automatically**, with a line saying what
   it does, or why this install can't, what it's doing and the last update it installed; on the
   server `hypernova auto-update on|off`, or `POST /local/settings {autoUpdate}`.
2. **The same release check.** The look the daemon already makes for the app's releases (30 s after
   start, every 6 hours; it now runs for the server too while `releaseCheck` is off) hands the
   release on after the APK's part, so the phones are offered the new app before the server
   restarts. Only a release newer than the running daemon's version installs: never a downgrade,
   never the same version again, never a tag that isn't `vX.Y.Z`.
3. **Checked before anything is touched.** The release's note now carries the server package's
   SHA-256 (`serverSha256`, the release workflow); a note without it installs nothing (logged).
   The package is downloaded, its SHA-256 checked, unpacked into a new folder, and its daemon's
   version checked against the tag. A failure at any step leaves the server as it was and waits
   before trying that release again: 1 hour, then 6, then 24, then not until the setting is turned
   off and on, or a newer release comes.
4. **At once, whatever sessions are doing** (see Servers update without waiting; until 2026-11-01 it
   waited for a quiet moment).
5. **Installed the way `install-linux.sh --from` installs**, by the package's own script, in a
   transient systemd unit of its own (`systemd-run --user`, `hypernova-update`), not as a child of
   the daemon: the service's restart, which ends the daemon, can't cut the install off. Setup swaps
   the new daemon in only once its terminal module works and restarts the service; a copy of the
   old daemon is kept until the new one answers, and put back (the service restarted on it) when
   it doesn't. Phones, settings and keys stay where they are. Nothing new is installed with it
   (`--no-claude`; no `sudo` without a terminal).
6. **Only an install the installer manages**: a Linux install in `<support>/app` that `hypernova
   setup` put there from a release's package (its `install.json`; setup writes `checkout` for a
   git checkout, so `scripts/install-linux.sh` in a clone is never replaced),
   run by its systemd user service. A checkout, a test copy, a container, an install from before
   the marker or one without the service says "not available here" and why.
7. **The phones learn of it**: the new daemon, at start, sees the update it was waiting for and
   logs it; the snapshot's `mac.update.last` says from and to what, and the phone's connection log
   has a line when the server's version changed between two snapshots. No banner or toast, except for
   an update that failed (Servers update without waiting).

## MCP and tool runs fold like Claude Code (2026-11-01)

The owner chose option "2+": fold MCP calls and the run Claude is working in, the way Claude Code
2.1.316's own screen does ("Calling home-assistant 3 times…", then "Called home-assistant 3 times"),
in the app's own words. Before, the run Claude was in stayed open one row per call, runs of one or
two calls never folded (Claude often writes a line between MCP calls, so each was its own row), and
an MCP row said its name twice: `HA_GET_STATE  home-assistant · ha_get_state`
(`ui/session/ToolRuns.kt`, `ToolRunRow.kt`, `data/Items.kt`, `daemon/src/normalize.ts`).

1. **The run Claude is working in folds too.** Its line says **Using N tools**, keeps the planet,
   and shows the latest call under it ("ha_get_state · light.kitchen", "Read · parser.ts"); once
   done it says **Used N tools** with no hint. A tap opens it, and a run the owner opened or shut
   stays that way (`runOpen`); nothing opens by itself any more.
2. **Diffs and failed calls are never folded away**: they stand as their own rows and the run
   folds around them, before and after (a failed terminal, exit code not 0, counts as failed).
   Chosen over keeping such a run open: an open run is the long list (a) set out to fold, one edit
   would open everything around it, and a fold that opened and shut as edits came would jump. And
   it holds for finished runs too, so a diff seen while Claude worked doesn't vanish into the fold
   when the turn ends; Claude Code shows edits and errors on their own lines as well. The fold
   line's "N failed" went with it (a fold no longer holds a failure).
3. **MCP calls fold from one call**: a stretch of work made only of MCP calls, or MCP calls and
   lookups (Read, Grep, Glob, LS, ToolSearch, WebSearch, WebFetch), folds however short; one with
   any other built-in (Bash, Write…) or none of MCP keeps `MIN = 3`. Text ends a run, as in
   Claude Code.
4. **Named by server, with counts**: "Used 3 tools  home-assistant ×3", or "home-assistant ×2 ·
   Read" mixed. The server is the part of `mcp__<server>__<tool>` before the next `__`, as written.
5. **An MCP call says what it was called with** (daemon, docs/PROTOCOL.md "Reading transcripts"):
   the event's summary is its first argument among `entity_id`, `query`, `url`, `path`,
   `file_path`, `name`, `id`, `title`, else its first short one-line string; never a key named like
   a secret (token, password, secret, key, auth, cookie, credential, bearer, signature, private),
   never a blob or a `data:` URL; masked as titles are, cut to 80 characters; the server's name
   when nothing qualifies. The row reads `HA_GET_STATE  light.kitchen`. An older daemon's
   "server · tool" summary, or the server alone, is left off the row rather than repeating the
   name; an older phone shows the new summary as it shows any (free text). Approvals' summaries
   and agents' activity lines are unchanged.
6. **Unchanged:** nothing new on the chat screen (the fold line and rows are the existing ones),
   approvals and the session's other cards.

## Home filters (2026-11-01)

The owner: "add ability on agents list page to filter… one that comes to mind will be useful is just
showing the ones that are working or need approval only… I could hide completed or whatever." His
choice: a filter button in Home's top bar and a small sheet (`ui/home/HomeFilter.kt`,
`HomeFilterSheet.kt`).

1. **A filter button beside the search**, Sessions tab only: the lens's circle with three lines,
   lit mint with a dot while a filter is on. It opens a glass sheet, the switcher's kind.
2. **The sheet:** "Active: Needs you + Working" in one tap (again: every state); **State**, Needs
   you, Working and Completed, each on or off, never all off; **Agent**, All, Claude or Codex,
   only while both agents are in use or a Codex session is on Home; **Project**, All or one of
   Home's projects, only with two or more; **Server**, All or one, only in All servers. The states
   are Home's groups by Home's own rule (`homeGroup`): starting and agents still running are
   Working, an error is Completed. Every tap applies at once; Clear and Done at the bottom.
3. **The chip over the list says what's shown**, Home's one filter row (the one a project from a
   shortcut used): "SHOWING: NEEDS YOU + WORKING", then the agent, project and server after " · ".
   Its cross shows everything. Sessions that need you which the filter hides are counted beside
   it in amber, "2 need you, hidden", and that count clears it too.
4. **Never an empty list without a word:** sessions are there and the filter leaves none: "No
   sessions match this filter" and Clear. With no sessions at all, Home's empty card as before.
5. **Kept on the phone** (SharedPreferences, `hypernova_ui`), not per server, across restarts. A
   server chosen in All servers waits, kept and not applied, while one server is shown, and comes
   back with All. A project or server that's gone narrows to nothing and says so (4).
6. **Search runs within the filter**: the filter comes first, then the words, each computer's own
   in All servers.
7. **The sky's project filter stays apart** (`SkyFilter`, from a launcher shortcut or Share: it
   also picks the New session sheet's project, and Back clears it; it isn't kept). Both apply
   together; the one chip says both, the sky's last, and its Clear clears both.
8. **The top bar still fits:** the round buttons are 40dp wide (48dp tall; a touch still reaches
   48dp), so New session keeps its words on a 392dp phone at the usual font. Short of room (a
   large font, a narrower phone) New session keeps only its plus, so the chip's name ("All",
   "z2") is never squeezed out. (Since the sort button, below, it says "New" first.)
9. **Unchanged:** the widget, notifications, the session chat screen, History; no daemon change.

## Sorting Home's sessions (2026-11-01)

The owner: "also have another icon for sorting with the default the sort by session name"
(`ui/home/HomeSort.kt`, `HomeSortSheet.kt`).

1. **A sort button beside the filter**, Sessions tab only, the same round glass button: an arrow
   down beside an arrow up. Lit mint with a dot while the sort isn't by name, TalkBack saying which
   ("Sort sessions, Recent activity, newest first").
2. **Its sheet** is the switcher's glass and rows, one per sort with the one in use ticked; a tap
   sorts and closes. A glass sheet rather than a small dropdown: the app has no popup menu, and the
   sheet reads and works as the switcher and the filter do. Under the rows: "Within each group:
   Needs input, Working, Completed."
3. **The sorts:** **Name, A to Z** (the default, the owner's words); **Recent activity, newest
   first** (the time a card says); **Project, A to Z, then name**; **Server, then name** (All
   servers only; kept but not applied with one server, as the filter's server is). Every one ends
   with the name, then the id (then the server's name), so equal keys never swap. No other sort
   was added: none was clearly useful.
4. **Within Home's groups:** Needs input, Working and Completed keep their order; the sort orders
   each. With All servers, across every computer's cards together; while searching, the matches.
5. **This changes Completed's order:** it sorted newest first (owner, 2026-10-30; "Home cards"
   and "Searching Home's sessions" above); by default it is now A to Z like the other groups.
   Recent gives newest first back, in every group (cards then move as they work, which Name
   avoids: the owner's "keep swapping back and forth").
6. **Kept on the phone** (SharedPreferences, `hypernova_ui`, `home_sort`), not per server.
7. **Said by the lit button only**, not on the filter chip: the chip says what's shown and its
   cross clears the filter, and a sort there would ask whether the cross resets it too.
8. **The top bar with four round buttons:** on the tests' 392dp phone at the usual font there is
   no room for "New session" beside the filter, the sort and the lens, so New session steps down
   to "+ New" (TalkBack: "New session"), and to its plus alone when even that doesn't fit; the
   chip's name ("z2", "All") is never squeezed. At 420dp (the emulator DEV-SETUP sizes as the
   Nothing Phone 3) All servers keeps "New session" whole and one server says "New". If the owner
   wants the words back everywhere: move Sort into the filter sheet (one button fewer).
9. **Unchanged:** the widget, notifications, History, the chat screen; no daemon change.

## Combined Statistics in All servers (2026-11-01)

The owner: "when in all view the stats view should be combined of all servers too." Before,
Statistics showed the one picked last's, its subtitle naming it. Now, with All servers chosen, it adds
up every server's (`data/AllStats.kt`, `ui/stats/StatsScreen.kt`). No daemon change: the phone asks
each server's `GET /v1/stats` and does the adding.

1. **Every total is summed**: hours, by the clock, agent work, tokens by kind, sessions, prompts, tool
   calls, files, agents, approvals, limits, Claude's and Codex's parts. The header says
   "All servers · 25 – 31 Oct".
2. **The last 30 days are summed date by date**, each date as its server's calendar has it. "N days
   with work", the busiest day and the streak come from the summed days: two servers taking turns
   make one streak. For the All range, a server's own busiest day from before the last 30 days can
   still win, as its own number (others' days that far back aren't sent), and a streak that fills the
   chart is at least any server's own.
3. **Projects of the same name are one project, summed**, not kept apart under server names. It is
   the same work to the owner, a checkout on two computers, and each project's planet is seeded from
   its name, so two rows would be two identical planets. Eight at most, as on one server. Tools merge
   the same way, eight then "Other".
4. **The longest session is any server's longest**, as it is one session; it doesn't name its server.
5. **No Servers card** (owner, the same day: "not clear what this servers section tells me that's
   different from the first section, remove it."). There was one under the projects: each server that
   answered with its sessions, tokens and hours. The totals are the point here; who was left out stays
   the amber line, and the footer still names the servers these came from.
6. **Each server is asked for the same range, at once**, and the numbers change once, when all have
   answered, so they don't climb as answers come in. A half-minute-old answer is used as it is, as on
   one server. With every linked server's answer kept, they show at once while fresh ones come.
7. **A server that doesn't answer is left out and named**, in amber over the numbers: "k1 isn't
   answering: its numbers aren't in these." That covers a server not linked (not asked at all, so
   it doesn't hold the rest up for the connection's timeout) and one whose answer failed; an older
   answer of its own isn't added in, since the line says its numbers aren't there. One coming back
   is asked at once. None answering: "Couldn't load statistics" with Try again, or the last numbers
   with "Couldn't refresh", as on one server.
8. **Known limits of adding up on the phone:** "by the clock" counts two servers busy at the same
   moment twice (the answers carry no times to overlap); the same file on two servers counts as two;
   two servers on one Claude account can each count the same limit (the phone can't tell accounts
   apart, as with the usage cards); a project outside a server's own eight isn't in that server's
   answer, so a merged project can read a little low.
9. **Unchanged:** Statistics with one server, word for word and picture for picture; the session chat
   screen.

## xterm.js add-ons (2026-11-01)

The owner approved taking the phone's live terminal from xterm.js 6 with the fit add-on alone to xterm.js
6 with its useful add-ons, for now, over making the Ghostty trial the default (docs/LATER.md, L101).
Exact versions, the npm builds unmodified, in `assets/term/`.

1. **Widths: `@xterm/addon-unicode-graphemes` 0.4.0, on the page and in the holder.** Claude Code
   2.1.316 lays its screen out with `Bun.stringWidth`: one wide character for a whole emoji sequence,
   ambiguous characters narrow. xterm's default made 🚀 1 column, `addon-unicode11` makes 👨‍👩‍👧 6
   and ❤️ 1, and this add-on matched `string-width` 8.3.0 (standing in for Bun, which can't be run
   here) on 32 of 33 samples; the one miss is the Devanagari conjunct क्ष (2, not 1). Upstream still
   calls it experimental, so it's pinned. It costs nothing measurable (a 4 MiB burst: 542 ms, 541 ms
   without). See PROTOCOL, "Shared terminals", **Widths**, for how older holders keep lining up.
2. **Links: `@xterm/addon-web-links` 0.12.0, and OSC 8.** A tap reaches `HN.link`, which goes where a
   link in the chat goes (`LinkHandler`): "Open this link?" and then the browser, a dev server on the
   computer in its preview, anything else nowhere. Never in the terminal's WebView; http and https
   only, checked on the page and again in the app (`termLink`). xterm.js 6's gesture code takes taps,
   so no mouse events come: the page plays them to xterm's link finder alone, on the screen element,
   without bubbling, so a tap selects nothing and claude sees no click.
3. **Search: `@xterm/addon-search` 0.16.0, without a way to start it yet.** The page has `hn.find`,
   `findNext`, `findPrevious` and `findClear`, newest first. The terminal screen has no menu to put it
   in, so where it goes is the owner's choice (docs/LATER.md, L99). It covers the history on the page
   (a snapshot's 2000 lines and what came since, 5000 at most); in Claude Code's fullscreen view, only
   what's on the screen, since it keeps its own history.
4. **GPU drawing: left out for now** (docs/LATER.md, L100). `@xterm/addon-webgl` 0.19.0 against the
   page, 5 runs each, headless Chromium on this server's RTX 3080: 60 fps either way; a steady
   full-screen redraw 142 ms of main-thread work a second against 268, a finger scrolling 111 against
   157, but a 4 MiB burst 876 ms against 542, 247 KB more in the app. Nothing was slow to begin with,
   those numbers aren't a phone's, and the fallback only covers a lost context: a canvas that draws
   nothing goes unnoticed (the page's opaque viewport background hid it completely until overridden).
   Its one visible gain is box-drawing lines without gaps.
5. **Checked by** `daemon/test/term-widths.test.ts`, including a real holder's snapshot, and
   `scripts/term-page-check.mjs` by hand in a headless Chromium (docs/DEV-SETUP.md). Not yet on a phone.

## An agent waiting on its background command is still at work (2026-11-01)

The owner's choice. A subagent that starts a background command and waits for it ends its turn, so
SubagentStop fired, the daemon took it as done, and the app said "No agents at work" while the
terminal still listed it (seen live on 2026-11-01).

1. **It stays `running`, its activity saying why** ("Waiting for its background command"). No new
   status, so no break in the protocol: an older app shows a running agent with that line.
2. **Its own file decides, not a sentence.** Claude Code's transcripts record what started
   (`backgroundTaskId`, Monitor's `taskId`, `async_launched`) and what ended (a notification with a
   status, TaskStop). The hook's `background_tasks` says which shells really still run. Only the
   main transcript's "is waiting on its own background work" has no field behind it (`completed`
   either way), so those words are a fallback, not the rule. Checked against the 86 agents of one
   real session, 51 of which started background work: only the agent then running and 3 that had handed
   back a report were left with any outstanding.
3. **A report handed back ends it, whatever it left running.** One real agent reported and left a
   shell going for good; Claude Code still lists it, and it must not stay "at work".
4. **The cap is 2 hours with no write to its file**, then `done` with a report in hand, `stopped`
   without. In this server's transcripts, 148 times an agent went on after ending a turn (for any
   reason, a message from the main agent too, so an upper bound on the waits): the median after 18
   seconds, 95% within 17 minutes, the longest 47 and 123 minutes. 2 hours matches what a silent tool
   call gets, a wrong end corrects itself at its next hook, and too long a cap costs a wrong count
   and a held update. A Monitor running longer extends it to its end, a persistent one to 12 hours
   at most (the 12 is a judgement: the Monitors seen ran 30 minutes at most, none persistent).
5. **The server's own update waited for these agents too** until the same day: it no longer waits for
   anything (Servers update without waiting).

How it's detected and ended: docs/PROTOCOL.md, "Agents and workflows", **Waiting on its own background
work**.

## Servers update without waiting (2026-11-01)

The owner: "the daemon can just update without having to wait, because it's not actually killing the
sessions, they live in Claude Code; it would just be temporarily killing the back end server of this
application, that's fine because it happens fairly quickly, so let's not wait on agents." Before, a
busy session could hold a downloaded update for up to 24 hours (z2 held 0.13.1 for almost 3 hours on
2026-10-31). This replaces "Never in the middle of work" (Servers update
themselves, point 4), and with it the idea of a "ready, waiting" notification and an Update now
button, which the owner dropped in the same breath.

1. **No gate at all.** Once the package's checks pass (a managed install, newer only, the SHA-256,
   the package's own version) it installs. Retries and the rollback are as they were. `state:
   "waiting"` is gone from the wire; an app that doesn't know a state reads it as idle.
2. **Nothing is lost for a waiting approval, so nothing waits for one.** Checked rather than assumed,
   2026-11-01, with Claude Code 2.1.316 and a scratch test daemon (scratch `CLAUDE_CONFIG_DIR` and `HOME`, a
   scripted model on loopback), SIGTERM while its hook held the ask:
   - The ask was never denied and the call never ran: the model got no tool result, and the dialog was on
     the terminal's screen throughout (Claude Code draws it while the hook is held).
   - A session in a holder: 3 s after the restart the phone's snapshot has no approval, and
     `menu.permission` with the command and the dialog's options. Answering through
     `POST /v1/sessions/{id}/menu` ran the command. A question (AskUserQuestion) comes back the same way.
   - A `claude agents` job (how the owner runs): the ask waits in its dialog too, but it has no terminal to
     read, so **the phone would have shown no card**, and its state file reads "PermissionRequest hook
     failed: socket hang up · approve Bash: …", which the daemon took for a question in words. Both
     fixed: at start the daemon attaches a job Claude Code's registry says is waiting with no ask held
     (`attachWaitingJobs`, 4 s and 20 s after start), the same way as an ask handed back after 10 minutes,
     and reads what's after the hook's failure. Answered from the phone route, it ran.
   - The phone's own approval notification goes with the approval, so the app says the session is waiting
     once more (`askedAgain`), or `changed` does if it reconnected before the card was back.
   - Codex 0.164.0 (a scratch app-server, no account): the turn stays `waitingOnApproval` with no client,
     and `thread/resume` from a new connection gets the same `requestApproval` again; accepted, the turn
     goes on.
   - What is lost: an Always rule the phone's card would have offered with its editing sheet (the
     dialog's own "don't ask again" is still there), and a tap on the old card in the moment the daemon is
     down, which doesn't reach it (the app says so, and the dialog's card follows).
3. **Sessions keep working through the restart.** Holders run outside the service's process
   (`KillMode=process`). Hooks are Claude Code's own `http` hooks: one that can't connect fails at once
   and isn't blocking. A turn of 8 two-second commands with the daemon stopped from the third on for 25 s: gaps
   2.07 to 2.31 s between commands, against 2.07 to 2.10 s with it up. The turn finished with the daemon down;
   the terminal shows the failures ("Stop hook error: connect ECONNREFUSED"), and the restarted daemon
   read the whole turn from the transcript and had the session idle.
4. **How long it's down.** Everything long (the copy kept for going back, `npm ci` when the lockfile
   changed, the terminal module's check) is before the swap, with the old daemon serving. Then renames
   and a restart. z2's two real ones on 2026-11-01: SIGTERM to listening again in 0.47 s (03:33:28.795 to
   29.268) and 1.51 s (15:08:42.697 to 44.209). **The phone is slower than that**: its first try again goes at
   once, likely into that gap, and the next 27 to 30 s later (Retry, owner, 2026-10-31). Left as it is.
5. **A failed update is still news**, since nobody else would know: `failure` in the view, a banner on
   screen or a notification off it, once per server for a release's first failure and once when the
   server gives up on it, each opening that server's section of Settings. It goes when the update goes through
   or the setting is turned off. With auto-update off the daemon looks for nothing, so there is no news either.

## A rewind replaces the session (owner, 2026-11-01)

The owner rewound a session, saw two near-identical cards ("why do I see 2") and said it "shouldn't
make another session like this". First answer: the copy takes over and the original goes to History.
Then, the same day, on seeing that plan: "keep everything the same, like the new one completely
replaced the old", and "don't need to change title". That's the decision:

1. **The new one replaces the old on every screen.** One card, the same title exactly (a "(rewound)"
   an older version added stays as it is, no worse), with the later messages gone and the message
   back in the box. The phone lands in it.
2. **It takes on what the session shows**: title, folder and project, permission mode, model, effort,
   provider, created time, an automation's badge and rules, what a switch of agents carried over and
   where it came from, what was allowed "for this session", the cost so far. On the phone: read marks,
   the box's words and files, prompts waiting for the server, side questions. Last active: now, as a
   session just used (a Completed card it had read stays read).
3. **What can't carry over**: its running terminal or `claude agents` job (the copy gets a shared
   terminal with its next prompt, and isn't a job), its context percentage (the context is shorter
   now; it returns with the next reply), the "Agents" cards of agents it ran (their files are under
   the old id), and a block by a limit (it comes back if the limit still holds).
4. **The old one shows nowhere**: not Home, not History, not search, not after a restart. No note, no
   marker.
5. **Nothing is destroyed.** The old transcript stays on disk, untouched; `<support>/rewound.json`
   is all that hides it (Delete's `claude rm` wasn't used: it deletes the job for good, and can refuse). The daemon
   log names both ids and the transcript's path. By hand: drop its line from the file and restart
   the daemon (it's back in History), or `claude --resume <id>` in its folder (back as a running session).
   Still visible outside the app: Claude Code's own `/resume` list lists it beside the copy, and
   `claude agents` keeps a stopped job. Statistics read the transcripts on disk, so they still count it.
6. **Asks first if it's at work.** The confirm sheet says the session is still working (or waiting for
   an answer) and that rewinding stops it; for every rewind, that the conversation goes back and later
   messages are gone from the app, and that files Claude changed stay as they are.
7. **If it can't be stopped** (the terminal didn't close, `claude stop` failed, a terminal no holder
   has, 20 s passed): the rewind still stands, a toast says why, and the original stays on Home
   beside the copy, under the same title. Nothing is deleted either way.
8. **Whatever names the old id follows it.** `session.removed` carries `replacedBy`; a phone that was
   away hears it in the snapshot's `replaced`. A screen on it lands on the new one; its notification
   goes; a session route (a notification's Reply, a prompt kept offline) and an automation's saved
   target reach the new session. Delete doesn't follow: nothing should delete by an old name. Held
   prompts of the old session go with it: they came after the point it went back to.

Older versions. An older app gets all of this from the server, and nothing breaks: the card goes
(`session.removed`), a screen on it goes back, and its own sheet still says the session stays, which
is no longer true, with no working warning. A newer app with an older server keeps two cards, and its
toast says so. The copy still comes first and files still stay: putting the files back too was parked before the fork and isn't built.

## YTD in Statistics, and when All starts (2026-11-01)

The owner: "also do ytd filter", then "also have All tell me when does it start."

1. **Today, Week, Month, YTD, All.** YTD runs from January 1 of the server's own year, by its own
   calendar as the others go (`range=ytd`), through now. The header says "since 1 Jan".
2. **The chart stays the last 30 days**, as under All; a year's view wasn't worth a second chart. In
   January YTD dims the days of last year, as Week dims those before its seven.
3. **All names the year it starts**: "since 24 Sep 2026", "All servers · since 24 Sep 2026", the
   earliest of the servers that answered.
4. **A server too old for a range says so, not an error.** It answers `400 bad_range`: in All servers
   an amber line, "k1 needs updating for this range.", over the others added up (apart from "isn't
   answering": it is answering, and updating is what fixes it); with no other answer, or on one
   server, the same line in a card, with no Try again. The screen asks again each minute anyway, so
   the numbers come by themselves once it's updated. A real failure elsewhere still gets its error.

## All and YTD reach back to the first use (2026-11-01)

The owner, on All's start date, chose to backfill from Claude Code's own summary. All started on 24 Sep
because Claude Code deletes transcripts after 30 days by default, and the daemon's first look kept only
the days still there. His first use was 8 January.

1. **`stats-cache.json` fills in the days before Hypernova's first** (`daemon/src/stats-cache.ts`,
   `docs/PROTOCOL.md`, "Older days"): sessions and tool calls. Read only. With neither the
   file nor a kept copy of it (7), All means as far back as Hypernova has counted.
2. **A day has one source.** Hypernova's first counted day and all after it are Hypernova's, even where
   it saw only part of the day (24, 25 and 28 Sep on z2, short 45 sessions and 3,624 tool calls of the
   file's). Picking the higher number per field would make every day past it the file's on some counts
   and Hypernova's on others.
3. **Messages aren't prompts.** The file's `messageCount` is 33 times the prompts on overlapping days,
   so the Prompts number starts with the hours.
4. **The header says the first use, and one line what starts later**: "since 8 Jan 2026", then "Hours,
   prompts, tokens and projects since 24 Sep 2026." Only where older days are in the answer: All and
   YTD; Today, Week and Month only for a day the file alone knows. In All servers the date is the
   earliest any server has those numbers from; a server without older days has its own start.
5. **Records stay in hours.** Busiest day, longest session, streak and days with work come from
   Hypernova's days only, since a day with no hours can't claim them, and the chart makes up no bars: a
   day only the file knows reads "no hours counted".
6. **Older tokens are left out.** The file's tokens run 2.2 times Hypernova's for the same days (z2,
   29 Sep to 16 Oct), while sessions and tool calls agree within 3% (1.00 and 0.97 times). Hypernova
   counts a message once however many lines log it; why the file's run higher isn't known here. So the
   daemon doesn't read them and doesn't send them, the total tokens are Hypernova's own, and the app
   ignores `backfill.tokens` from an older server. A first version added them; the owner took them out
   the same day.
7. **The older days are kept.** All would fall back to 24 Sep if Claude Code removed the file or changed
   its format, so each active day it has is copied into `<support>/stats.json` (`backfillDays`: date to
   sessions and tool calls, only counts), apart from `days`, which stay Hypernova's own exact counts.
   Each read of a valid file adds the days not kept yet, on every answer and on the daemon's own looks,
   so a server nobody opens keeps them too. A kept day is never lost and never changes, and a day
   Hypernova has counted itself still wins, decided per answer. No `backfillFirst`: the first day is
   the map's earliest key, since a day with only messages is kept as zeros.

## The switcher keeps the page (2026-11-01)

The owner: "when I switch servers in the dropdown the current page shouldn't be changed", "only
exception is the automations view default back to sessions list." Home's tab now lives above each
computer's own Home (`rememberHomeTab`): Sessions, History and Settings stay on screen through a
switch, to another server or to All servers. Automations goes back to Sessions. Each computer's list
still starts at the top.

## Which notifications (2026-11-01)

(The per-server choice in 3, and what 4, 5 and 9 say about it, went on 2026-11-08: "Notifications for
all servers only".)

The owner: "ability to control notifications, what kind of notifications, or even notifications at all
that you would get, on a per server and all server basis." He chose the design; decided
(`data/NotificationPrefs.kt`, `ui/settings/NotificationControls.kt`):

1. **Kept on the phone, not the server.** Each phone chooses for itself, and it works while a server
   can't be reached.
2. **All servers: the defaults.** In Settings' Notifications card, a master **Notifications** switch and
   a switch per group, folded under one row ("Which ones", "All" or "5 of 7") so the tab stays
   scannable. Everything is on by default, as before.
   - **Needs your answer:** `Approval`, `Question`, `Plan`.
   - **Finished:** `Finished`. **Waiting for you:** `Waiting`. **Errors:** `Error`, a job that died too.
   - **Limits and account:** `Limit`, `Account`, and what stops the sessions on a Mac from outside:
     `Backpack` and `Power`, a new kind for its battery and sleeping soon (they were `Approval`, which
     would have put them under Needs your answer; their banner and words are unchanged). No "This Mac"
     row: Limits has it, one switch fewer.
   - **Automations:** `Automation`, notes and questions. **Updates:** `Update`, `ServerUpdateFailed`, and
     the "updated" notification after the app replaced itself (no server's: the defaults decide).
3. **Per server: an override.** In each server's card, in both modes and while it can't be reached:
   **Same as all / Custom / Off**. Custom starts from what the defaults were and shows the same switches
   for that server alone; going to Same or Off and back keeps its set. Keyed by the server's id;
   forgetting the server removes it.
4. **The rule** (`NotificationPrefs.allows(server, kind)`): master off is nothing from any server;
   otherwise the server's override wins, then the defaults.
5. **Only alerts change.** Cards, the session screen, the widget and the app's state are untouched: an
   approval still arrives and can be answered. **Banners in the open app still show**, whatever the
   switches say: the owner is already looking at the app, and the choice is about what reaches him away from it. A
   server watched in the background has no banners, so Off means nothing but its cards there.
6. **One gate, where they're posted:** `Notifier.approval`, `Notifier.notice`, `AutomationNotes.post` and
   `postAsk`, `AppUpdater.replaced`; not at each caller. `AGENT_ASK_DELAY` and the other delays run as
   before, the gate is at their end.
7. **What stays whatever the switches say:** the connection service's permanent notification (Android
   requires it), the media notification with Stop while the phone reads aloud (the owner started it), and
   a reply from a notification that failed (it answers what he just did, and Android keeps the notification
   turning until it changes). Android's own channels and the app's permission still apply on top; the
   existing ask shows when the permission is off.
8. **A switch turned off clears the shade.** Each notification carries its server and kind, read back from
   Android's own list, so it holds for ones posted before the process last ended. Silenced notices also
   take the last one's place, so "waiting" doesn't stay once its session has moved on. Allow, Deny, Reply
   and Answer go on working for one tapped a moment before.
9. **The warning.** Anything that would leave a paired server silent about approvals asks first, through
   the app's confirm, whichever switch does it (the default, a Custom set, Off, the master, or back to
   Same as all with defaults that have it off): "A prompt would then wait silently until you look, which
   is how agents can sit for hours." Already silent, or a default no server follows: no asking.
10. **Nothing is replayed.** What was silenced is not said later when the switch comes back; its card is
    there. A new app version is the exception, since it would otherwise be lost to the banner and to
    other servers: with Updates off the version isn't marked as said.

## Links out of Settings (2026-11-01)

The owner: "put a link to the GitHub repo" in About, and links to his settings for Claude Code and
Codex. About has a GitHub row. The Claude Code and Codex cards in Agents & providers each have an
Account settings row, opening the account's page on the web (`claude.ai/settings/usage`,
`chatgpt.com/#settings`, the addresses those programs link to themselves). He chose that over opening
`~/.claude` or `~/.codex` on the server: those stay closed to the phone, as they hold credentials.
All of them go straight to the browser, with no "Open this link?": they're rows, chosen on purpose.

## The agents' settings, viewed (2026-11-01)

The owner: "view the Claude Code or Codex settings on the server, a JSON or TOML file, but I probably
don't want everything because it's a very long file; look at the file and see what makes sense for us to
be able to set locally on the client." He chose a fixed list, **viewed first, then editable**. This is
step one, the view. Step two, which reverses "the daemon never edits a settings file", was his decision
and he has made it: "The agents' settings, edited", below.

1. **Where.** A Settings row on each agent's card in Agents & providers opens a read-only screen,
   `Route.AgentSettings`, for the hub whose card it is, so it works from All servers as Providers does.
   Nothing on the session's chat screen.
2. **The route.** `GET /v1/agents/settings` (`docs/PROTOCOL.md`, "Agent settings"), a paired phone only.
   Only named keys leave, each checked for its type and shape; anything else in that key is
   "unrecognised" and its value stays on the server. Words-only keys accept the words the agent's own
   schema names, so a new word from a newer agent reads as unrecognised until the list is updated: the
   safe way round.
3. **The user-level file only.** The reply's `scope: "user"` and the screen's first line say so, and that
   a project's own settings can override it.
4. **The links' reasoning still holds** (Links out of Settings, above): `~/.claude` and `~/.codex` stay
   closed to the phone's file browser. This route is the one way out, and only for the list.
5. **Plugin names without their marketplace.** The table asked for plugin names. The part after `@` isn't
   a source, but it isn't asked for either.
6. **A TOML reader, not a dependency** (`daemon/src/toml-reader.ts`). It reads the whole syntax rather than
   matching lines, so a `model = "…"` inside a multi-line string can't be taken for the key. It keeps
   nothing but what its caller asks for.
7. **What each key does**, checked on 2026-11-01 against Claude Code 2.1.316 (its schema's own
   descriptions, its docs at `code.claude.com/docs/en/settings-reference`) and Codex 0.164.0 (its binary,
   `--help`, and its docs at `learn.chatgpt.com/docs/config-file/config-reference`, which may describe a newer
   version than that):

   | Key | What it does | When it applies |
   |---|---|---|
   | `effortLevel` | Default effort for models with no saved level. **In the user file it reaches only Opus 5, Fable 5.1 and earlier**: Opus 5.5 and later ignore it there. `/effort` now saves per model under `modelSettings`, not here. | New sessions (read once at session start) |
   | `permissions.defaultMode` | The permission mode new sessions start in. `manual` is `default`. | New sessions |
   | `showThinkingSummaries` | Requests thinking summaries and shows them when expanded. Only what you see, not what the model does. | Docs don't name it; settings reload live unless listed otherwise, and it isn't listed |
   | `autoDreamEnabled` | Background memory consolidation; set, it overrides the server-side default. **In the binary only, not in the docs. Does nothing unless Anthropic's flag offers it to the account.** | Read when it's checked, not only at start (binary) |
   | `includeCoAuthoredBy` | **Deprecated since 2.0.62.** `false` drops Claude's credit from commits and pull requests; ignored once `attribution.commit` or `.pr` is set. | Docs don't name it; as `showThinkingSummaries` |
   | `autoUpdatesChannel` | Which releases auto-updates follow: `latest` or `stable`, about a week old. The schema also takes `rc`, undocumented; `claude install rc` saves it as `stable`. Homebrew ignores the key. | Docs don't name it; it only decides what updates fetch |
   | `inputNeededNotifEnabled` | **Anthropic's push to its Claude phone app**, while Remote Control is connected, when a prompt waits. Not Hypernova's notifications, despite the name. | Docs don't name it |
   | `agentPushNotifEnabled` | **The same app**: lets Claude push when it decides to. Sessions under `claude remote-control` follow the account's value, not this key. | Docs don't name it |
   | `model` | The model a thread starts on when not told otherwise. | Codex's docs don't say; new threads at least |
   | `model_reasoning_effort` | Reasoning effort; the levels depend on the model. | As `model` |
   | `approval_policy` | When Codex stops to ask. Docs: `on-request`, `never` or a granular table; **`untrusted` is unsupported as a setting and `on-failure` deprecated**, though the binary still parses them. | As `model` |
   | `sandbox_mode` | What commands may reach: `read-only`, `workspace-write`, `danger-full-access`. | As `model` |
   | `web_search` | `cached` (the default, OpenAI's index), `indexed`, `live`, `disabled`. | As `model` |
   | `personality` | **Deprecated: `friendly` and `pragmatic` no longer select a style.** Only `none` does anything, dropping the built-in Personality section. | As `model` |

   Not confirmed: when Codex's keys reach a thread already running. Its docs don't say, and the binary has
   a `reload_user_config` operation that wasn't traced, so the screen says nothing about it for Codex.
8. **MCP servers from where Claude Code keeps them** (owner, 2026-11-01: "there is a separate MCP JSON file
   that we'd need to read"). Claude Code's `mcpServers` isn't a key of `settings.json`, so that summary alone
   usually showed none. `claude.mcp` also lists names from `~/.claude.json` (user and local scope) and each
   of its projects' `.mcp.json` (project scope), with the folder's base name, beside the older list so an
   older app keeps working. Only those keys are read of a file that also holds the account's details, and
   `.claude.json` stays closed to the file viewer. Decided here: a server named in `settings.json` lists as
   user scope; a folder under `.claude/worktrees/` has its `.mcp.json` skipped, as a copy of the repository's;
   the home folder's name is `~`, because it's the username; plugins' servers aren't listed, and the row says
   so.

## A session's MCP servers (2026-11-01)

The owner: "for an agent I want to be able to see the MCPs, so when you hold down an agent card you see that
menu that pops up; add the feature that you can see the MCP details for a particular agent, not the global
ones but the ones for that folder."

1. **Where.** MCP servers in the Home card's hold menu, for a Claude session with a folder. A sheet titled with
   the session. Nothing on the chat screen, so the session sheet's copy of the menu leaves it out.
2. **The route.** `GET /v1/sessions/{id}/mcp` (`docs/PROTOCOL.md`, "A session's MCP servers"), a paired phone
   only. Project scope is `.mcp.json` in the folder and each parent; local scope is `~/.claude.json`'s entry.
   The user-level ones are only a count, as a line.
3. **A strict allow-list.** Name, scope, transport, a command's base name, a URL's host. Never args, env,
   headers, a whole URL or a path, and a command's name that says the username is left out too.
4. **Local scope isn't only the exact path.** Asked for that exact path, but Claude Code 2.1.316 files a
   folder's local servers under its repository's root, the main checkout's from a worktree (its
   `projectPathForConfig`, and the changelog's "the project entry … when run below a repository root"). The exact path
   alone would show none for a session in a subfolder or a worktree, so both are read.
5. **Set up, not connected.** The daemon doesn't know a session's live MCP status, so the sheet doesn't guess and
   says so. Showing it would mean asking the running claude.
6. **Not Codex.** The `projects` table in `~/.codex/config.toml` was only seen holding `trust_level`; Codex's binary
   names a trusted repository's own `.codex/config.toml` as the place for a project's MCP servers, and this
   doesn't read that file. So the menu has no such item for a Codex session, and the route answers 409 `not_claude`.

## Account details in the agents' settings (2026-11-01)

The owner asked for details about the account in Settings, then "in like the Claude Code and Codex
settings, another section for the account details". Each agent's settings screen starts with
**Account details**: how it's signed in and its plan, and how much of its 5-hour and 7-day windows
is used, per server. He chose what the server already sends: the email and organization still stay
on the server, so this can't say which account a server is on.

## Delete for every finished session (2026-11-01)

(Item 3 is replaced: see "Delete takes a session off Home, History brings it back", 2026-11-02.)

The owner, on k1: "I can't delete this completed session for some reason, it's pretty common for me
not to be able to do this." The card's menu showed only Rename: Delete was for `claude agents` jobs
and Codex sessions, so a finished session in a plain shared terminal had none, and nothing said why.
His rule: a completed session can always be deleted.

1. **Delete shows on every session at rest**, whatever made it: Home's Completed, ended ones too, on
   the card's menu, the session sheet's Actions (the same `MenuOffer`) and the swipes. One at work or
   waiting on him that is neither a job nor Codex has none, as before. Replaces "nor does a Completed
   card that isn't a job" in HM2: Smart's swipe deletes it, asked first. Codex's card still doesn't
   swipe to Delete (that decision's 4).
2. **Asked first, saying what it does:** a live terminal closes and Claude Code stops there; a job
   whose process still runs stops; otherwise only where it goes.
3. **It goes from Hypernova, the transcript stays.** Home, History and search, after a restart too
   (`<support>/deleted-sessions.json`). This was decided here, not by the owner: Claude Code has no
   delete of its own for a plain session, the words say plainly what happens, and a jsonl removed
   can't be got back. `claude --resume <id>` brings one back. The same for a job: `claude rm` leaves
   the transcript too, so a deleted job used to return to History at the next restart.
4. **What can't be deleted says why.** Idle in a terminal Hypernova doesn't hold: Delete is there,
   and tapping it says to close that terminal first. It isn't killed from here, as with a rewind.
5. **An older server** answers 409 `not_agents` for a session that is no job: the phone says that
   server needs updating, and the card stays.

## Pasting an image, whatever it says it is (2026-11-01)

The owner: "sometimes I can't paste a screenshot right into the text input." Then he added it by hand
with the paperclip. Nothing happened, with nothing said.

1. **A clip needn't call itself an image.** The box only looked at clips described as `image/*`, and
   at items whose resolver type was a specific image. Anything else fell through to the text paste,
   which finds no text in a Uri and does nothing. Now a file with no specific type is read: its first
   bytes decide, and name it (`.png`, not `.img`).
2. **Every box with a paperclip takes one:** the New session sheet's did not take images at all.
3. **Nothing fails silently:** a file that can't be read, or isn't an image, says so and points at
   the paperclip. A web address with no text goes in as words; an image with words keeps both.
4. Nothing else on the chat screen changes.

## Restart session (2026-11-01)

The owner: "restart or reload all MCPs of a session… hold down a session card to show the existing
menu, and it says reload MCPs, or restart session if that's what's needed to reload all of them."
A running Claude Code has no one command that reloads every MCP server: `/mcp reconnect all` only
retries those that failed or need signing in, and `/reload-plugins` is about plugins. A restart
reloads them all, so that's what it says.

1. **Restart session in the card's menu,** with one line under it: "Reloads its MCP servers and
   settings. The conversation carries on." The session sheet's Actions and the swipes have it too
   (the same `MenuOffer`). Wherever something runs that Hypernova can restart, not only an outdated
   job: a job whose process runs (`claude respawn`, as before) and a shared terminal (it closes, and
   `claude --resume <id>` opens in a new one: the provider switch's own path).
2. **The same session:** `--resume` keeps the id, so it stays one card and its transcript stays. It
   comes back in the mode it had, on the model it was started on, at its effort; never in bypass
   (the owner, 2026-10-30: no bypass for agents). A phone's open terminal view closes with the old
   terminal.
3. **Asks only if something would stop:** a turn at work, agents running, an approval waiting (a
   running turn stops), or a terminal open on it on the server (it closes). At rest and unwatched it
   goes at once with a toast. This replaces "Restart asks first" above for a job at rest too.
4. **Not where it can't be done:** none for Codex, for an ended session, or where nothing runs (its
   next prompt loads them). Idle in a terminal Hypernova doesn't hold, it's there and says why, as
   Delete does.
5. **An older server** answers 404: the phone says that server needs updating.

## The agents' settings, edited (owner, 2026-11-01)

Step two of "The agents' settings, viewed" (`docs/LATER.md`, L102). **The owner reversed "the daemon never
edits a settings file"**, with these limits. `daemon/src/agent-settings-edit.ts` is the one place it does;
`daemon/src/always.ts` says so, and the rules still go through Claude Code.

1. **A fixed list, on the server.** Anything else is refused before a file is opened. (Reversed for the form of every setting, 2026-11-04: "Every setting, from the agents' own schemas". This route keeps its list.)

   | | Editable, with these values | View only |
   |---|---|---|
   | Claude Code | `permissions.defaultMode`: `plan`, `default`, `dontAsk`, `acceptEdits`, `auto`. `showThinkingSummaries`. `autoUpdatesChannel`: `latest`, `stable` | `effortLevel`, `includeCoAuthoredBy`, `autoDreamEnabled`, `inputNeededNotifEnabled`, `agentPushNotifEnabled` |
   | Codex | `model`: what `/v1/codex/models` lists, view-only without a list. `model_reasoning_effort`: its eight words. `approval_policy`: `on-request`. `sandbox_mode`: `read-only`, `workspace-write`. `web_search`: its four words | `personality` |

2. **Permissive values stay off the phone.** `bypassPermissions`, `approval_policy = "never"` and
   `danger-full-access` can be seen and not chosen. A file holding one can only move off it. **Undo won't
   put one back**: it answers `undo_refused`, and the backup stays on the server for doing that by hand.
   Otherwise a tightening followed by Undo would be a way to set bypass from a phone. The same goes for a
   word the server doesn't know, which could be one, and for `rc`.
3. **Decided here, on evidence, narrower than the plan's table: `approval_policy` offers only `on-request`.**
   The plan ruled out `never` alone. A scratch Codex 0.164.0 refuses to start a thread on `untrusted`
   ("no longer supported; remove this setting") and reads `on-failure` as `on-request`, so offering either
   would break Codex or do nothing. The row is the way off any of them. `manual` isn't offered either: it's
   `default` under another name.
4. **Loosening asks.** One pure function, `loosens()`, on the server: Claude Code's modes in its own order
   (2.1.316's table: `plan` 0; `default`, `dontAsk` 1; `acceptEdits` 2; `auto` 3; bypass 4), approvals
   (`untrusted`, then `on-request` and `on-failure`, then `never`) and the sandbox. A key that isn't set
   counts as what it means (`default`; a scratch Codex's `on-request` and `read-only`). A value it can't
   place counts as loosening. Each choice in the reply carries the flag, so the app holds no copy of the
   order. The app confirms, saying what it allows, then `OwnerCheck`. Tightening asks nothing. The server
   can't see a fingerprint, so this is the phone's check: `docs/SECURITY-MODEL.md`.
5. **Only the bytes of one value change.** Both formats are edited in place by position, JSON too, rather
   than by the re-serialize the plan allowed: a re-serialize changes `1.0`, `\u00e9` and odd spacing. The
   new text is parsed again and compared with the old, and refused if anything else moved.
6. **The file.** A link is **refused, not followed** (`file_is_link`): a write through it would land
   wherever it points, a dotfiles repository say, and the row says so. A read-only file is refused too,
   though a rename could replace it: whoever made it so meant it. Neither agent's folder is created. A new
   file is 0600. Backups: `<support>/settings-backups/<agent>-<timestamp>`, 0600, the last 20 per agent.
7. **When each applies**, checked 2026-11-01 against Claude Code 2.1.316 (its binary; no live session, as a
   scratch config has no account) and Codex 0.164.0 (a scratch app-server with no account, its proxies
   pointing nowhere):

   | Key | The screen says | Evidence |
   |---|---|---|
   | `permissions.defaultMode` | Applies to new sessions. | **Confirmed** in the binary (read when a session's first mode is worked out) and docs. Whether it reaches a running session: not tested, not claimed. |
   | `showThinkingSummaries` | May need a new session. | **Unconfirmed.** The binary reads it at the session's start (the thinking display, set once) and again per request (a beta, a transcript mode), so neither "live" nor "new sessions" is safe to say. |
   | `autoUpdatesChannel` | Applies at the next update. | **Confirmed by reading only**: the updater asks the settings each time. Not seen running. Switching to `stable` can move back a version: Claude Code's own dialog offers to hold with `minimumVersion`, and this doesn't. |
   | `model`, `model_reasoning_effort`, `web_search` | Applies to new threads. | **Confirmed** on the scratch app-server: a file renamed over it reached `config/read` straight away, and `thread/start` for the model and effort, with no restart. `web_search` was seen only in `config/read`. |
   | `approval_policy`, `sandbox_mode` | Applies to new threads that don't choose their own. Ones started from this app do. | **Confirmed** the same way, and **`daemon/src/codex/sessions.ts` names both in its own `thread/start`**, so a phone's thread takes the mode picked on its sheet instead. |

   Not confirmed for Codex: a thread already running. The binary has `reload_user_config`, sent through
   `config/batchWrite`'s `reloadUserConfig`, which a write to the file doesn't do, but a turn can't run
   without an account, so it wasn't watched. The screen says nothing about running threads.

   Claude Code watches its settings files for atomic saves (the binary's watcher), so a rename is seen.
8. **The agents can write these too.** Claude Code's `/config` writes `permissions.defaultMode` and
   `autoUpdatesChannel`, `claude install <channel>` writes the channel, and any of its own settings writes
   rewrites the file whole. Codex's own settings screens write through `config/batchWrite`. There's no shared
   lock. The hash looked at again just before the rename makes the gap small, not zero: an agent's write in
   that last instant can be lost. After one of theirs, the phone's hash is out of date (409, read again) and
   Undo is off.
9. **Each server has its own.** The screen is the hub whose card was tapped; All servers never changes them
   in bulk. Nothing on the session's chat screen. Per-model effort under `modelSettings` is later (`docs/LATER.md`).

## The prompt box wins over the status bar (2026-11-01)

The owner: "there's not enough room for the input. Don't allow the pull-up menu to hide the input
side."

1. **The box is measured first, the bar last.** The bar takes what the box and the rest leave it, so
   nothing it lists can push the box off or clip it, at its 6 lines, with attachments, or with the
   keyboard up.
2. **The opened bar gets 65 in a hundred of the room between the header and the box** (half until the owner's "a little bit higher", 2026-11-07), with or without the
   keyboard: a cap, worked out as it's measured, not a fold. It doesn't fold by itself when the
   keyboard opens: that would move the card under the finger, and a tap on it folds it anyway. Some
   of the chat stays in view.
3. **Short of room,** it keeps the folded bar and a row while they fit clear of the header, then the
   folded bar alone (over the header if it must: Stop is worth more than the header's words, and the
   header's back with the keyboard down). With less than that it isn't drawn.
4. **Agents and to-dos scroll as one list,** since a list each couldn't share a small panel. It follows
   the agents, not the to-dos, whose tally stays in the bar's row.
5. **The progress line stays clear:** the list stops 8dp above it whatever the scroll, and rows fade at
   an edge with more beyond it.

## The status bar closes when you leave it (2026-11-01)

The owner: "when the agents card is open in the session view … if I go to a different agent view and
then come back to that one, the menu is still open. I don't want it still open; I want it to reset
closed if I leave the view."

Leaving the session's chat closes its opened bar: to an agent's screen, another session or Home, and a
process restart starts it closed. Opening the keyboard isn't leaving, and neither is a configuration
change that recreates the screen (a font size, a split screen; the app is held to portrait, so not a
rotation). This replaces the bar staying open across a visit, which it did as saved state.

## No estimate of when usage runs out (owner, 2026-11-01)

The owner: "the estimated time left until you run out, based on the usage you're using, doesn't seem
accurate, let's remove it." He saw a red "2d 2h" on Home's usage card, with a red notch at the bar's
end, at only 12% of a week just after it reset.

This overturns part of the "spending drawn" decision of 2026-10-18 (the projection meters and the
sun's ring, in `docs/DESIGN.md`, and "The meter stays the source of truth" above). The spending stays
drawn. What it no longer draws is a guess.

1. **A meter shows facts:** how much is used and when the window resets, with its glyph. A window used
   up is still full and red until its reset, along with any limit Claude Code or Codex reported.
2. **Gone everywhere it showed:** the red time-to-limit tag, the red notch at the bar's end, the faint
   fill to where the pace leads, the pace arc, notch and red number at the sun's ring, and TalkBack's
   "spending 0.8% a minute: at this pace…" sentences. The chat's top bar and the New session pickers
   use the same meter. The automation timeline's budget bar never had an estimate.
3. **The code went too.** `UsageProjection` had little left and became `UsageWindow` (used, and time to
   the reset); `ProjectionMeter` became `UsageMeter`.
4. **The daemon stopped sending the estimate, not the rate.** `Usage.rate` loses `fiveHourEtaMs`,
   `sevenDayEtaMs`, `fiveHourLimitAt` and `sevenDayLimitAt`; nothing else read them. It keeps
   `fiveHour` and `sevenDay` (% a minute): they are a reading and not a forecast, and the sun's disk
   flows with them (`DiskModel.flow`). The sky has been hidden on Home since 2026-10-30, so nothing on
   screen uses them today; they stay so the disk still works if it comes back. An older app, given a
   rate and no time to the limit, works one out itself until it is updated: nothing breaks, and the
   estimate lasts only as long as that older app.
5. **The usage probe's looks stay as they were,** every 2 minutes while something works. They also keep
   the meters fresh while no status line refreshes.

## The status line's steps (2026-11-01)

The owner: "for the workflow green bar at the bottom I like to see tiny little dividers for each step." The chat's status line draws a short gap between steps, for a workflow's agents and for to-dos alike: done ones full, the current one breathing, the rest the track. With too many steps to read (each under about three gaps long) it goes back to one line.

## No session id on the cards (2026-11-01)

The owner asked what the two characters on a card were, the start of the session's id, with `1d` reading like an age next to `21d`, and chose to remove them. Home's cards and History's rows show only how long ago; TalkBack says "Active 4 minutes ago." or "Finished …". The session's own header keeps its short id.

## The usage card says its agent and plan (2026-11-01)

The owner: "remove the word official in the usage card", and add the agent and the plan (Pro, Max,
Ultra). The trail of each usage card now says both, `Claude Code Max` or `Codex Pro`, or just the
agent while the plan isn't known. Plans come from what the server already sends, so a plan the app
has no spelling for is still shown, capitalised. "not measured" and "no numbers yet" stay on Claude's
card, and LIMITED on Codex's, since they matter more than the name while they hold.

## The server's packages (2026-11-01)

The owner: "make the CI build a deb and img or whatever is needed for Linux and Mac", and he chose the server first; the desktop client's packages come after the shared module (LATER L105). Then: "make the names of everything clear about a server vs client version."

1. **Every download says server or client** (docs/RELEASING.md, "Names"): `hypernova-server-vX.Y.Z-linux-amd64.deb`, `hypernova-server-vX.Y.Z-macos-arm64.pkg`, `hypernova-client-vX.Y.Z-android.apk`, with the desktop client's names reserved. **The old names stay published**, `hypernova-<tag>.apk`, `hypernova-<tag>.json` and `hypernova-server-<tag>-linux.tar.gz`, because servers already running look for exactly those. A current server reads the client's name first and the old one as a fallback, and fetches one. The Debian package is `hypernova-server`, its command `hypernova-server-setup`. **The `hypernova` command keeps its name**: it's used everywhere, and renaming it would break installs.
2. **The `.deb` doesn't install a server; it lets a user install one.** The install stays per-user (its own Node.js, its own node-pty build, a systemd user service, self-update replacing that user's copy), and a package installs as root. So the `.deb` puts the release in `/usr/lib/hypernova-server`, declares in `Depends` what `install-linux.sh` would otherwise ask `sudo` for, and adds `/usr/bin/hypernova-server-setup`, which a user runs for the normal install from that folder. Its scripts only say what's next. Upgrading it leaves a running server alone; removing or purging it never touches a home folder. `hypernova-server-setup` won't go back from a server that updated itself past the package without `--force`. `scripts/test-server-deb.sh` holds all this, around a running session.
3. **The server installs on a Mac, from the same one-line command**: a LaunchAgent (`daemon/src/cli/launchd.ts`) instead of the unit, `scripts/install-macos.sh`, and `status`, `doctor`, `logs`, `pair` and `uninstall` working there. No menu bar app. `AbandonProcessGroup` is KillMode=process's counterpart: launchd.plist(5) says launchd kills what's left in a dead job's process group unless that's set, and holders have a process group of their own anyway. It starts at login, not at boot, which is what a LaunchAgent can do.
4. **A Mac doesn't update itself yet.** `installKind` says "not available here" with the one-line command, until it has run on a real Mac. A broken self-update on a machine nobody can reach is worse than none (LATER L106).
5. **Tarball and an unsigned `.pkg`, no `.dmg`.** A `.dmg` is for dragging an app to Applications, and this is a background service set up per user. The `.pkg` does what the `.deb` does. It's unsigned while there's no Apple account (LATER L107): docs/INSTALL.md says what a person sees, and the `curl` line avoids it.
6. **The Mac is tested on CI's runners only, and the docs say so.** There's no Mac here. `scripts/test-macos-smoke.sh` is the one real test: install, the LaunchAgent, `status`, `doctor`, the API, restarts, a session surviving them, `uninstall`. What it can't show, what macOS asks a person at the screen, is marked as such.
7. **A package that fails never stops a release.** `android-release.yml` publishes the APK and the Linux tarball first, as before; `server-packages.yml` runs after, with `needs: apk`, and adds what passes its tests, plus `SHA256SUMS`. The release's queue moved to the `apk` job, so a Mac runner that's slow to come can't hold up the next one. The price is some minutes in which a release has only its first files.

## A shared Android and desktop module, keeping OkHttp (owner, 2026-11-01)

The first step towards a desktop app that can connect, list sessions and approve: `android/shared` holds the data layer, for
Android and the desktop JVM (docs/PLATFORMS.md, "The shared module").

1. **Android and JVM only.** No iOS or web target, so **OkHttp, org.json, `java.*` and the mutual TLS code stay as they are**: no
   Ktor, no kotlinx.serialization. This sets aside, for now, the earlier iOS research's move to Ktor (removed from PLATFORMS since); iOS would have to
   take that up again.
2. **The package stays `com.prudnikweb.hypernova.data`,** so the app's imports hardly changed.
3. **No feature changed, and nothing new on the session chat screen.** The tests moved with their code, their names and assertions
   as they were. The hub's tests run twice: off Android, and on Robolectric with Android's side of the seams.
4. **`android/shared`, not a top-level `shared/`:** Gradle's root is `android/`, and the release and CI already follow `android/**`.
5. **No desktop app and no desktop implementations yet.** That is step 2.

## An agent's row says what it's for (2026-11-01)

The owner, of the rows under `main + 3 agents`: instead of "general-purpose", "a short title of what
they're responsible for". The row's first line is the short description the agent was started with,
on a line of its own so it fits, and only the agent's kind stands in when there's none. How long it has
run and its tokens move to the second line, beside what it's doing. Its kind shows there before its
first step.

## The Apache licence's notices (owner, 2026-11-01)

The owner: "as far as the Apache license we'll have to do what legally have to do". This is a fork of
`prudnik-web/Hypernova`, forked at `c64bbf9`. Nobody here is a lawyer: this is a careful reading of the licence's section 4, and
some of its words leave room for doubt (the end of this section).

1. **4(b), a modified file says so:** one line, `Modified by Leonardo Merza, 2026. See NOTICE.`, in a comment at the
   top of each file of the original that differs now. `scripts/license-notices.sh --fix` adds it and `--check` (CI,
   `.github/workflows/license-notices.yml`) lists what's missing, so branches that merge later can't lose it. It gets its own
   workflow with no paths filter: any file can need a notice, and the Android workflow would take 40 minutes for a change to the docs.
2. **A moved file is the original's file, modified,** even with no other change. The script counts a file git pairs with an original at
   40% alike (git's default of 50% missed files that were moved and then much changed, like `ChangesModel.kt` at 48%), and one with the same
   name and parent folder as a file that's gone from where it was, however rewritten (`Voice.kt`, 9% alike). New files get no notice.
3. **Below the header in `scripts/install-linux.sh`,** not on line 2 as in other scripts: its `--help` prints lines 2 to 19 of itself. The
   script finds such scripts by that `sed` and keeps their help the same.
4. **`CHANGES.md` covers what can't hold a comment** (the two JSON files and `NOTICE`) and says that the whole project is modified.
   It's in the server packages, since `daemon/package.json` is. `third_party/`, its copies in the APK's assets, `skills/hyper-cosmos/` and
   test data are left alone: none of them has been modified.
5. **4(d), `NOTICE`:** the original's lines stay, with two lines of ours below them. The APK's copy is the same file, and the script's check keeps it so.
   The same check covers the third-party notices, `third_party/`'s licences in `assets/legal/` (the Ghostty ones had been left out) and a declared licence for each third-party asset.
6. **4(c):** the README had lost two of the original's notices that still apply, on `third_party/`'s own licences and on Codex and OpenAI. They're back. The other
   notices that are gone went with the code they were about: the Mac app, Lens, the website and the Tailscale node.
7. **Section 6, trademarks:** the name and the package name are left for the rename the owner is choosing separately.

**What stays a matter of judgement:**

- "Prominent" isn't defined. A first-line comment is the usual reading, but Markdown hides it when rendered, and it's below a long header in one script.
- Comments don't survive compiling. The APK's code and resources can't carry a per-file line, so there `NOTICE` says it for them.
- A new file can hold code from an original that was split up, too little alike for the script to pair them. `CHANGES.md`'s statement that the
  whole project is modified is what covers those.
- Rename detection is a heuristic, and "alike" isn't a legal test. The script's list is a careful one and not a proof that it's complete.

## The daemon's tests on a Mac (2026-11-02)

The owner, of the first `macos-unit` run on GitHub's Mac runner, 13 failures of 1089: sort each into a test that assumes Linux or a real bug a Mac user would hit, and don't skip to make it green without knowing why.

1. **Most were the tests' own Linux assumptions, and were reproduced here without a Mac:** a temp folder under a symlink (what `/var` is on a Mac) brings seven of them back on Linux. The daemon was right each time: it and Claude Code work in a project's real path. The two tests that hadn't taken their scratch folder's real path now do, as `speech.test.ts` and `usage-probe.test.ts` already did.
2. **The contract tests still compare everything on a Mac.** The fixtures are a Linux server's, because the phone's parsers read them. What a Mac says differently on purpose (`platform`, `unavailable`, Stay awake's default, why it doesn't update itself, "the Mac" for "the server", `say`'s own voices) is checked and then set to the fixture's value. Only the two 501 refusals, which a Mac has no reason to make, aren't run there.
3. **One real finding, not fixed:** `say --file-format=m4af --data-format=aac` hung on that runner until it was killed, and `POST /v1/speech` answered 502 after 40 seconds, while the same `say` made a play's WAV in a second or two. Nothing says why, or whether a person's Mac does it, and changing the format blind would swap a known failure for an unknown one. A play is what the app uses first, and it works there. The tests now ask the machine, and hold the 502 where it can't; `macos-unit` prints what `say` and `afconvert` can make (LATER L108).
4. **`macos-unit` keeps `continue-on-error` until a run has shown it green.** Those fixes were checked on Linux with a symlinked temp folder and with `process.platform` set to `darwin`, not on a Mac.

## Screenshots come from a demo server, not from the app (2026-11-01)

The owner wants demo data back for screenshots that show off the app, on Android now and the desktop client later: "our own data", the best six shots. He didn't want a demo mode back in the app for now.

1. **The app still has no demo** ("No demo mode", 2026-10-31, holds): nothing in `android/` or `daemon/src/` knows about any of this.
2. **Screenshots come from a separate demo server** (`demo/server.ts`, `demo/README.md`). It answers a paired phone like a real server, using the daemon's own pairing and certificate code over the real local route with mutual TLS, from made-up replies, on loopback only. It runs nothing and changes nothing. `scripts/demo-shots.sh` retakes the README's shots. It isn't in the server package or the Docker image.
3. **The data is protocol-format files** (`demo/data/`: three invented servers, one JSON file per reply, nothing of the owner's). Times are placeholders (`"@now-3m"`) so a shot never looks stale. They hold no server logic, so a later iPhone app's demo mode, which App Store review would probably need, can load the same files (`docs/LATER.md`, L105).
4. **A protocol change fails loudly:** `daemon/test/demo-data.test.ts` holds every file against the shapes in `protocol/fixtures/`.

## The sky is gone (2026-11-01)

The owner, choosing the art: "Atlas but remove the animation from the home screen that's hidden, I don't want it at all."

1. **Deleted:** the sun and its accretion disk, the planets and moons, the belt, Codex's star, the companion, the eclipse, the tilt parallax and `SkyWindow`, with what only they used: `Solar.kt`, `Disk.kt`, `CodexStar.kt`, `Companion.kt`, `SkyLayout.kt`, `SkyPlan.kt`, `SkySplit.kt`, `SkyPhysics.kt`, `NameFit.kt`, `Parallax.kt`, `CosmosState`, and their tests and the `sky` baseline. It had been hidden on Home since 2026-10-30. This replaces every decision before it about what the sky draws; those were the original's and were removed on 2026-11-15. It isn't parked in `docs/LATER.md`: he doesn't want it at all.
2. **Kept, because it still did something after the sky was hidden:**
   - **The thud for a 5-hour limit.** The hidden sky still ran its timeline, so the phone still felt a limit hit while the app was open. It's in `fx/LimitFeel.kt` now, with the same rules (fresh, not twice, not for one found later, nothing under Reduce Motion, the week outranks it).
   - **The filter by one project.** A launcher shortcut or Share to Hypernova sets it, so it isn't only the sky's. It's a plain project name now, with its chip and Browse files. The quiet ones' filter went, as only the belt set it.
   - **The far sky's thinning with the week.**
3. **Removed, though it still ran while hidden:** a limit, the week's low state or a reset scrolled Home's list to the top "to bring the sky into view". There's no sky to show, and it took you away from the usage card at the end of the list.
4. **Lost with `SkyWindow`, all since 2026-10-30, none of it new today, and only said here so that it's known:** TalkBack's one sentence about the sky (usage, projects, needs-you count), and its actions Show only a project, Show the quiet projects, Jump to usage and Show Codex's usage. Home's filter sheet can show one project; usage is at the end of the list; the mark's label opens Statistics. No notification or other path reached usage through the sky. "Tap the sun for your statistics" never showed after 2026-10-30, and went too.
5. **Nothing in the server or the protocol changed.** `Usage.rate` (`UsageRate`, how fast a window is being spent) is still sent and parsed, and the app no longer reads it anywhere on screen. The owner's testing checklist (`daemon/src/qa-checklist.ts`) still has its items about the sky.
6. **`skills/hyper-cosmos/` and `~/.claude/skills` weren't touched.** The skill is a separate, versioned design language, and it no longer matches this app: it still has `Solar.kt` and the planets, and the rule in `CLAUDE.md` about keeping it in step doesn't hold until he decides what the skill should be.

## Atlas (2026-11-01)

The owner chose Atlas's quiet version from `docs/concepts/art/` (branch `art-concepts`; that folder isn't merged). It swaps only what showed on Home: the background, the status marks, the logo and icons, and the colours. Cards, layout, type, navigation and spacing didn't change. How it looks is in `docs/DESIGN.md`, "Colour", "The chart", "Marks".

1. **The far sky went too:** `Cosmos.kt`, `Stars.kt`, `DeepSky.kt` and `SkyArt.kt`, the stars, nebulae and deep-sky pictures, for `fx/Atlas.kt`.
2. **For a later name.** The logo's constellation reads as an N, not the concept's h, because the app is being renamed. No name, app id or command changed here: the app still says Hypernova.
3. **What the concept said and this didn't do:**
   - **No visible slow turn.** The concept allowed "no frames at rest, or 5 for the turn"; this is the first. The grid jumps to one of nine places when the app comes to the front. A turn would redraw the chart and blur the bars 5 times a second, and hairlines moved by under a pixel shimmer. Burn-in with this isn't tested.
   - **Linked is a solid diamond in the connection chip**, in its tone, not the concept's grey hollow one: hollow is idle here, and the chip has its own hollow for not being paired.
   - **Stepping back behind text:** the chart is at 45% behind anything but Home, as the far sky was behind text. The concept didn't draw those screens.
4. **Replaced beyond the concept's list, so no old planet is left:** the connection chip's planet and moon, the blocked line's eclipsed sun, Statistics' project planets, the voice capsule's and the mic's sphere (their rings stay), and a project shortcut's icon. `ic_speaking.xml` isn't a planet (five bars) and `ic_speech_stop.xml` is a square: both stayed.
5. **Colours also repeat, as text, where Kotlin can't reach:** the widget's resources, the terminal's and Mermaid's pages, notifications' tints. The terminal's ANSI blues, magentas and bright reds, and Mermaid's other categorical colours, are as they were. `HN` is still fixed values: the selector (L109) still has to make it switchable.
6. **Measured, on an emulator with a software GPU (`hn-art`, Android 36, `swangle_indirect`), so these say what was asked for and not what a phone costs:** Reduce Motion: Home with four sessions working, 2 frames in 30 s; Settings, 0. Animations on: Settings, 139 frames in 30 s, the grain's own lane alone (it only moves its layer; the chart doesn't redraw for it); Home, 45, as the software GPU gives what it can to the working marks and grain. AtlasTest shows the chart's `draw` running once and not again over a minute of the clock. Nothing was measured on a real phone: no battery or heat figure.
7. **Not tested:** hairlines at low brightness on a real panel. The grid is ink at 15%: about 1.4:1 against the page by arithmetic, so it may vanish on a dim phone, which leaves the page plainer and loses nothing. There's nothing in it to band: no gradient. The emulator can't show either.

## The hyper-cosmos skill is gone (2026-11-02)

The owner: "remove skill". `skills/hyper-cosmos/`, the original project's design language as a Claude
Code skill, stopped matching the app with Atlas, and it's removed. It's in git history. There's no
personal copy on this machine to keep in step with. Older entries that name it are history, and the
sample name `/hyper-cosmos` in tests and the protocol's examples stays: any skill's name would do.

## Mode and effort apart, and the API cost, in the session's top bar (2026-11-02)

The owner, of Settings → Session top bar: "split mode and effort also add API costs as an option". The
bar's Mode and Effort are two items, each with its own switch and place. A choice kept from when they
were one keeps the effort right after the mode, on or off as it was. **API cost** is a new item, off by
default: what the session comes to at API prices, even on a plan, from `costUsd` the usage already
carries, with "≈" when it was worked out here rather than given by Claude Code. It doesn't draw where no
price applies, such as another provider.



## The desktop app (2026-11-02)

The owner: "have another agent start on the step two of the desktop app." Step 2 of the plan in "A shared Android and desktop module": a thin desktop shell, Linux first, that connects, lists sessions and approves. `android/desktop`; how it's laid out and each seam are in docs/PLATFORMS.md, "The desktop app".

1. **Compose for Desktop 1.12.1,** the version of the runtime `:shared` already uses, on Kotlin 2.4.21. The compatibility page's newest was 1.12.2 when it was read; moving means moving `:shared`, whose runtime on Android is the app's. `:app`'s runtime classpath stayed the same, compared line by line for debug and release, with the plugin on the root build's classpath.
2. **The device key started as one owner-only file,** `device-key.json` in the client's own folder, which is now the fallback behind the system's keychain ("The desktop client's key in the keychain"): EC P-256 as on a phone, the same `DeviceCertStore` and CSR, with mode 0600 from the moment the file exists (an ACL naming only the owner where there are no modes), written atomically, never through a symlink, refused where the file system won't hold the mode. The settings file, which holds the device certificates and, where no keychain has them, the bearer tokens ("The desktop client's tokens in the keychain"), is the same. The folder is never the server's, since one computer can run both.
   - **What that isn't.** Android's keystore does the signing itself, on a phone often in hardware, and the app never holds the key's bytes, so a compromised app can use the key but not carry it away. Here the bytes are in a file and in the process's memory: any program running as this user can read them, and so can whoever has the disk or a backup of the home folder, unless the disk is encrypted. Taken, the key and token let someone pass as this computer until it's unpaired on the server. The pairing, the pin and the mutual TLS themselves are no weaker; what's weaker is where the secret sits.
   - **Is a keychain worth doing? Yes, and it's done (LATER L114).** This line once said, from memory and marked so, that the JDK reaches the Mac's Keychain and Windows' certificate store "with nothing added", and that `Windows-MY`'s keys can be non-exportable. Read in JDK 21's sources, that's only half right: `Windows-MY` refuses an EC key from Java, and what `KeychainStore` holds comes back into the process. The corrected account is in that section. What it said of Linux holds: the Secret Service gives a secret to any program of the same user's session once unlocked, and isn't there at all on a headless machine.
3. **Allow only beside the whole command, for now the stricter of the phone's two rules.** A notification and the widget have Allow only when `WidgetModel.answerable` gives the exact command; the phone's Home card has it either way (owner, 2026-10-30), because a tap on that card opens the chat for the details. There's no chat here, so a tool that can't be read whole has Deny, says why, and shows what it can, masked. The rule itself moved down to `:shared` (`AllowRule.kt`, with `Secrets`), so the desktop runs the phone's rule and not a copy; `WidgetModel` calls it and Android's behaviour is the same.
4. **Plain http is refused here as Android's network security config refuses it on a phone.** A JVM has no such config, so OkHttp would have sent a pairing code and then the token in the clear to a link's `http://` address. `Net.httpsOnly` (`:shared`, off on Android, so nothing changes there) makes every request and socket of `Net.client` fail with `Problem.Cleartext`, and `problem_cleartext`'s words show. The pinned client only ever dials `https`.
5. **A desktop isn't told about sleep, the screen or the network,** so these are its nearest honest versions: the clock is `nanoTime` plus any time the wall clock moved on further (Linux's monotonic clock doesn't count a sleep), a retry checks it every second, the network is the JDK's list of interfaces read every 5 s, without virtual bridges, and "the screen came on" is the window getting the focus. There's no hotspot sweep: on a desktop a `.1` address is a Docker bridge.
6. **The words are the phone's,** read from the same `res/values` files at run time and held to `XmlStrings` for every key by `WordsTest`, with "this phone" made "this computer" and "scan the code" made "paste the link" on the way in. Words only this app has are in `desktop/src/main/resources/desktop/strings_desktop.xml`. `versionCode` is as high as an Int goes: a server offers the phone's APK by its number, which is no update for this app.
7. **Copied rather than shared, for now (LATER L115):** `Palette` and the type scale in `ui/Theme.kt` (`Tokens.kt` loads its fonts through `R`; `WordsTest` compares the colours with that file), the chart's numbers in `ui/AtlasPlate.kt` (`fx/Atlas.kt` draws on `android.graphics`), a few parts of the kit in `ui/Kit.kt`, and short rules from `HomeScreen` and `CardNow` (the groups, the sort, a Working card's line). `Marks.kt` has nothing of Android in it, so it isn't copied: the build compiles the app's own file.
8. **Left out of Atlas here, on purpose:** the grain, the blur under the bars (no Haze), the chart's jumps and its burn-in reasons, the pulse of a needs-you mark, and the phone's haptics. A monospaced command has its ligatures off, since JetBrains Mono joined `--` into one mark in the first pictures. The phone's `Type.mono` asks for nothing either way, and nobody has looked at this on the phone.
9. **Not done, and said so on screen or in the code:** no reading aloud, no updates. (Notifications were here too, until "Tray alerts on the desktop client".) A question or a plan says to answer it on the phone. Closing the window ends the process and the link: there's no background.

## Effort per model (2026-11-02)

The owner: "I should be able to edit the effort." `docs/LATER.md`, L104. Checked against Claude Code 2.1.316 by
what actually reaches the API: a real `claude -p` in a throwaway home, against a stand-in `ANTHROPIC_BASE_URL` that records
`output_config.effort` on `/v1/messages`.

| `settings.json` | Model | Effort sent |
|---|---|---|
| nothing | `claude-opus-5-5` | medium (the model's own) |
| `effortLevel: "low"` | `claude-opus-5-5`, `claude-sonnet-5-5` | medium: **ignored** |
| `effortLevel: "low"` | `claude-opus-5`, `claude-sonnet-5` | low |
| `modelSettings.claude-opus-5-5.effortLevel: "low"` | `claude-opus-5-5`, its alias `opus`, and `claude-opus-5-5[1m]` | low |
| the same | `claude-sonnet-5-5` | medium: it's per model |
| `modelSettings.opus.effortLevel: "low"` | `claude-opus-5-5` | low: a key is put in canonical form when read |

1. **What's written is what `/effort` writes:** `modelSettings.<canonical id>.effortLevel` in the user's `settings.json`
   (the binary's writer; the id is the `model` of Claude Code's own list, `GET /v1/models`).
2. **A row per model,** in a section of its own, Effort by model: Claude Code's list, and any other model the file already
   has a level for. Low, medium, high, extra high, or the model's default, which takes the key out. **`max` isn't offered**: the
   schema refuses it in a file and `/effort max` only lasts a session. A model that doesn't have a level may clamp it, as `/effort` would;
   the phone doesn't know each model's levels beyond Claude Code's list, which offers all five on every current model.
3. **Same route, same care.** `PUT /v1/agents/settings` with the key `modelSettings.<model>.effortLevel`: byte-identity, the hash, the backup and Undo as
   every other key, and `null` to take it out (`docs/PROTOCOL.md`, "Effort per model"). No fingerprint: effort lets nothing act without asking.
   The model's shape is checked on the server; the words are its list.
4. **The top-level `effortLevel` stays view-only,** now labelled for what it does: only older models read it.
5. **Beside the fixed list, not in it**, so an older app sees nothing new: `claude.effort` in the reply.
6. **When it applies:** new sessions on that model, measured. A running session that hasn't picked an effort of its own may take it when
   Claude Code reloads settings (its resolver reads the settings table); that wasn't measured, so the screen only promises new sessions.
7. **Codex** is unchanged: `model_reasoning_effort` was already editable, and it's one value, not per model.

## Managing MCP servers from the phone (2026-11-02)

The owner: "I want to be able to click on an MCP and see where they're in the global settings or agent settings, and … how it's set
up and its tools … add new MCPs … on a global or project basis … disable or enable or reconnect. All the features that you can do at MCPs, I want to be
able to do." This replaces "Names only" and "Never args" of "The agents' settings, viewed" 8 and "A session's MCP servers" 3 for this screen: those routes keep their lists as they were.

**The one place it cuts against "bypass stays off the phone":** adding or changing a stdio server, approving a project's servers, and an Undo that puts one back all run a program on
the server. The owner decided that's allowed, behind a confirm showing the whole command and his fingerprint. Enable, disable and reconnect of an existing server need neither.

1. **Where.** Agents & providers › an agent's Settings › MCP servers: `Route.McpServers`, then a server's page, then the form. Nothing on the session's chat screen. The session sheet's MCP view still lists names:
   the phone has no way there to open a screen under the sheet, so the link it may have wasn't added.
2. **What's shown.** Scope, the file, the type, the command and its arguments or the URL, the **names** of env vars and headers, OAuth client and port, timeout. Values of env and
   headers never leave, whatever they look like. Arguments and URLs are masked where they look like a secret: by the flag before them (`--token xyz`, `--api-key=…`, `-H "X: y"`), by a secret-named
   `NAME=value`, a `user:pass@` or a secret-named query value, a `Bearer …`, or a random-looking run (`maskSecrets`). Masks are a heuristic: an argument that holds a secret with no sign of it
   (`mytool hunter2`) would be shown. Only `mcpServers` and a project's MCP keys are read from `~/.claude.json`, which stays closed to the file viewer.
3. **Status comes from Claude Code, per folder.** A process with no prompt and hooks off (as the "/" list asks) answers `mcpServerStatus()`. It's asked per folder because what's on differs per folder: the screen has a
   "Seen from" row. It costs no tokens, needs no login, and starts each server, as a session would, so an answer is kept 20 seconds.
4. **A process under the SDK approves every project server** (2.1.316: `non_interactive`). So it's told, in its flag settings, that each one not yet approved is rejected, and it doesn't start.
   `daemon/src/commands.ts`'s "/" list had no such guard and did start them: closed in "What opening a list may start", below.
5. **A tool's detail comes from the server itself.** Claude Code's status gives a tool's name and hints, no description or schema (2.1.316's reply builder; its types offer a `description` it doesn't fill). So
   `daemon/src/mcp-client.ts` is a small MCP client for stdio, Streamable HTTP and SSE: it starts the server as Claude Code would, with its env and `${VAR}` expanded, asks `tools/list`, `prompts/list`, `resources/list`,
   and stops. Tools are never called. Never for a server that's off or not approved. A plugin's, an organization's or a claude.ai connector's has names and hints only: its env isn't in a file this reads.
   A server signed in through OAuth answers 401 here too, because the tokens are Claude Code's and aren't read: it shows names and hints, saying it needs signing in only if Claude Code also says so.
6. **Adding goes through Claude Code's commands:** `claude mcp add-json`, as the form's fields become its JSON, so its own validation and its writer (and lock) hold. A client secret goes as `MCP_CLIENT_SECRET`. **Other secrets are on that command's argv for a moment**,
   visible to `ps` for other local users of that computer: the CLI has no other way in, and the alternative was hand-writing a file many processes rewrite. Output from these commands is never kept: `claude mcp get` prints env values, so it isn't run at all.
   A failure's line is shown with what was sent and what looks secret taken out.
7. **Editing is remove then add**, since Claude Code has no edit. If the add fails the old entry goes back. A name can't change, nor a scope: that's remove and add. Fields the form doesn't have (`alwaysLoad`, a helper) carry over.
   Removing may drop a stored OAuth sign-in with the entry; not checked, so it may ask to sign in again.
8. **A secret is write-only on the form.** A row already on the server says its value stays, with Replace and Remove. An argument still masked stands for the real one. A mask the server didn't give out is refused rather than written as three dots.
9. **Undo** of the last add, edit or remove, one step, while the entry is what that change left. It's kept like a settings backup: the whole entry, 0600 in a 0700 folder under `<support>`.
10. **Enable and disable are per folder**, as in `/mcp`: Claude Code's writer puts the name in that project's `disabledMcpServers`. There's no global off. A session already running keeps what it has, and the page says Restart session picks it up.
11. **Reconnect** is `reconnectMcpServer()` in a fresh process: it says whether the server connects now. It doesn't reach a running session, which holds its own connections. Typing `/mcp reconnect <name>` in that session still does, and Restart session reloads them all. A per-session reconnect from this screen isn't built.
12. **Approving** writes `enabledMcpjsonServers` in the folder's `.claude/settings.local.json`, where Claude Code's own dialog writes it (it has no command for this), in place and atomically, a link refused. **Claude Code ignores a folder's own approvals until the folder is trusted**, so Approve on an untrusted folder
    says so (409 `not_trusted`): the phone doesn't accept the trust dialog, which covers much more than servers. Turning one down needs no check. `claude mcp reset-project-choices` is "Forget this folder's answers".
13. **OAuth works from the phone**, which wasn't expected: `claude mcp login --no-browser` needs a terminal to take the pasted address, so one runs unseen on the server. The phone opens the page in its browser, which ends at a localhost address that doesn't load; pasted back, only if it's `localhost`, it goes in as typed.
    Tokens stay with Claude Code. A connector of a claude.ai account is managed on claude.ai.

### Every MCP capability, and whether it's here

| Claude Code | Here |
|---|---|
| `claude mcp add`, `add-json` (stdio, http, sse; `-e`, `-H`, `--scope`, `--client-id`, `--client-secret`, `--callback-port`) | Yes, as the form |
| `add-json` of a `ws` server | Shown, not added or edited: `add` doesn't offer it and the form doesn't |
| `claude mcp list`, `get` (status) | Yes, from `mcpServerStatus()`, adding hints and tools |
| `claude mcp remove` | Yes, with Undo |
| `claude mcp login`, `--no-browser`; `logout` | Yes |
| `claude mcp reset-project-choices` | Yes |
| `claude mcp add-from-claude-desktop` | No: Mac and WSL only, and it reads another app's config |
| `claude mcp serve` | No: it makes Claude Code a server, nothing to manage |
| `/mcp`: view tools, enable, disable, reconnect, authenticate, re-authenticate, clear authentication, approve | Yes. Reconnect as in 11 |
| `/mcp`: "Connect on claude.ai", a connector's sign-in | No: it's on claude.ai |
| SDK `setMcpServers()` | No: it only changes one session's own dynamic set |
| SDK `mcp_call` (run a tool) | No: seeing a tool isn't running one, and this is what approvals guard |
| `enableAllProjectMcpServers`, `allowedMcpServers`, `deniedMcpServers`, `managedMcpServers` | Read where they affect approval; not set here |
| `alwaysLoad`, `headersHelper`, per-tool policy | Shown or carried over; not on the form |

## What opening a list may start (owner, 2026-11-02)

The "/" list and the model list came from an SDK process that approves every project server, so opening a list in a folder ran that folder's `.mcp.json`: measured, a marker file. Nobody chose to run anything by opening a list. A session a person starts keeps Claude Code's own behaviour.

1. **One guard, `guardArgs` in `mcp-probe.ts`,** for every process that isn't a session: the "/" list, the model list (the same process, in the home folder), status, toggle, reconnect, the skills list. It's worked out as the process starts, so a caller can't forget it. What isn't approved is named as rejected in the flag settings.
2. **That alone wasn't enough, for status too.** Claude Code also reads a `.mcp.json` that's a link or over the daemon's 256 KB, whose names the daemon won't read, and walks up from the folder's **real** path. All measured with marker files on 2.1.316. So names come from the real path, and a file that can't be read or parsed means `--strict-mcp-config` for that process: no servers at all, the user's too. That costs that one folder's status and list some names, and only in a case this odd.
3. **An approved server's prompts didn't list before this either.** `initialize` answers in about 0.6 s, before a server has connected, so they were never in its answer (only `alwaysLoad` waits). The list now waits up to 3 s for servers still connecting and adds `supportedCommands()`'s. A judgement call: a folder with a slow server takes up to 3 s longer the first time, then the cache covers it. What a phone sends for such a prompt (`/server:prompt (MCP)`) wasn't run, since that costs a model turn.
4. **A folder's `apiKeyHelper` (owner, 2026-11-02: closed).** Those processes ran one from the folder's `.claude/settings.json` or `settings.local.json`, trusted or not, when they start: measured. The flag settings now name the user's own helper, or `""` when there's none, and flag settings beat both of the folder's, so there's no list of files to get wrong. **The user's own helper keeps working**, tested: it still runs, and it doesn't lose to a folder's. **A list needs no sign-in at all**: with none, in a throwaway home, the list and the models answer as usual, and only the plan isn't noted. So nothing changes on the phone for someone whose helper is their only way in. `""` counts as no helper in 2.1.316's binary (`if(!e)`), so a normal login is unaffected: read there, not run, since a real login isn't used in a test. The price: a user's own helper is on that process's command line while it lives, at most 20 s for a list. A session keeps Claude Code's own behaviour, an automation's too. `awsAuthRefresh`, `awsCredentialExport`, `gcpAuthRefresh`, `otelHeadersHelper`, `statusLine`, hooks, `mcpServers` in that file, and a plugin the folder's settings name from a marketplace of their own all ran nothing.
5. **Other things that start a process.** A session from the phone and `claude --bg` are a person's choice, and stay as they were. An automation is the next section's. The usage probe has its own folder and `--strict-mcp-config`. The plugin and skill commands (`plugin list`, `list --available`, `marketplace list`, `details`, `configure`, `prune`, `mcp logout`, `edit-skill-overrides`) left no marker. `mcp-client.ts` only starts what's approved and on.

## Codex's MCP servers (2026-11-02)

The same screens for Codex 0.164.0, for what it really has, checked against the real binary in a throwaway `CODEX_HOME`.

| | Claude Code | Codex |
|---|---|---|
| Scopes | user, local, project, plugin, managed, claude.ai | **One: `~/.codex/config.toml`.** `codex mcp add` says "global". Its binary names a trusted repository's `.codex/config.toml`, not read or written here, so a server there isn't listed. Plugins' show in the status |
| Types | stdio, HTTP, SSE; `ws` shown | stdio, streamable HTTP. SSE is refused |
| Reading | `~/.claude.json`, `.mcp.json` | `codex mcp list --json`, which prints env and header values: read on the server and filtered |
| Status and tools | `mcpServerStatus()` for names; the daemon's own client for details | `mcpServerStatus/list` from a short-lived `codex app-server`: **tools in full, with schemas**, so no client of ours |
| Writing | `claude mcp add-json`, secrets on its argv for a moment | `config/value/write`, Codex's own writer, so **secrets never go on a command line**, and comments in the file stay. `codex mcp add` isn't used: it can't set headers |
| On and off | Per folder | **`enabled` in the server's table: everywhere.** There's no per-folder list, and the page says so |
| Reconnect | A fresh process's `reconnectMcpServer()` | `config/mcpServer/reload` on the daemon's connection, if it has one, then a fresh look. Reasoned, not run: no test has a live shared app-server |
| Approval of a project's servers | Yes | **None**: no such thing. 409 `not_for_codex` |
| Sign-in | `claude mcp login --no-browser` | `codex mcp login --no-browser`, the same paste; Codex takes it through the same hidden terminal |
| Prompts | Listed | Its answer has none. Resources listed |

**`oauth` and `timeout` on a Codex form (owner, 2026-11-02).** The route checked both and then dropped them, so a setting just vanished. `timeout` is implemented: Codex's `tool_timeout_sec`, written with its own writer and read back by its own list, tested on 0.164.0 (that it's Codex that then stops a slow tool isn't run: no model turn). `oauth` is refused by name, 400 `codex_no_oauth`, because it isn't simple: `codex mcp add --oauth-client-id` writes an `[mcp_servers.x.oauth]` table with a client secret in `config.toml`, `codex mcp list --json` doesn't show that table so a page couldn't say it's set, and there's no per-server port, only a `callback_url` it makes up. The app's Codex form never had those fields; neither form has a timeout, so that's for the route and for what's already in the file, which the page shows. **An `oauth` table set with `codex mcp add` now survives (owner, 2026-11-02).** That list doesn't show it and a write replaces the whole table, so one `PUT` used to drop it (measured on 0.164.0). An edit, a remove and their Undo now read what the list doesn't show from Codex's own `config/read`, the user's layer, and carry it, a tool's `approval_mode` too, and it goes nowhere but back into the file. It's dropped on purpose when a server becomes a stdio one, which has no use for a secret. The page still doesn't say a sign-in is set.

`bearer_token_env_var` is on the form for an HTTP server, as a variable's name, never a token. Fields the form doesn't have carry over on an edit (`enabled_tools`, `disabled_tools`, timeouts, `env_vars`, `cwd`, `env_http_headers`), and show on the page.
Not on the form, though the CLI has them: `--oauth-client-id`, `--oauth-client-secret`, `--oauth-client-registration`, `--oauth-resource`, `login --scopes`.

## What an automation may start (owner, 2026-11-02)

An automation runs with nobody watching, in a folder whose `.mcp.json` may have changed since it was saved, so it only gets what the owner has already approved. Measured with marker files on 2.1.316, with no login and a dead API address, so nothing reached a model.

1. **Under the SDK it started whatever was there:** the marker was written for a server nobody approved. Now it isn't, and an approved one still starts. It's worked out at each turn (`runner.ts`), so an approval since counts, and it's only for a session with `automation`: a phone's session stays as it was.
2. **In a shared terminal, the usual way here, it didn't start, and the run stopped instead.** Claude Code asked "New MCP server found in this project", trusted folder or not, with nobody to answer. That's the worse of the two, so **this went beyond the SDK runner the owner named**, in the same function, `startHeld`: the names go in a settings file beside the run's hook file, `automation-hooks-<hash>.json`, 0600, because that file holds the hook's secret and so can't go on a command line. No question, and the run goes on. How long it would have sat there wasn't timed.
3. **What it can't read.** A `.mcp.json` that can't be read here means `--strict-mcp-config` for that run, as for a list: no MCP servers at all, the owner's own too. The run says so.
4. **It says so, three ways, and still runs.** On the step, `RunStep.note`, every run, in amber in the timeline, or on the run's row when there's one step and so no timeline. To the phone, as a note, when the words change, not on every firing, since a daily automation would otherwise repeat it daily; a daemon restart says it once more. In the session's chat, as a notice. Each names the servers. One the owner turned down isn't mentioned: that isn't news to him. Whether Claude finishes the job without the server is up to its prompt, and nothing here checks.
5. **A folder's `apiKeyHelper` isn't held back here.** The list's guard isn't used whole: a folder's helper can be how that folder signs in, and hooks stay on. So an automation in a folder still runs that folder's helper, as a session there does: measured under the SDK, a marker written; not run in a shared terminal. It's his to decide.

## Codex's version on these routes (owner, 2026-11-02)

Two Codexes can be on one machine, here 0.39.0 and 0.164.0 under nvm, and the MCP, plugin and skill routes ran `codexBinary().path` without looking at the version.

1. **The floor is `CODEX_MIN`, the one Hypernova already has, 0.163.0.** There isn't a second number. What these routes use: `codex mcp list --json`, `plugin`, and an `app-server` with `mcpServerStatus/list`, `config/value/write`, `plugin/list`, `skills/list`. Measured: 0.164.0 has all of them; 0.39.0 has `mcp list` alone, says `unexpected argument` to `plugin`, and takes `app-server` for a prompt and stops with "No such device or address". **Those are the only two versions on hand, so the exact first version with all of it isn't known:** one between them could work and be refused. Finding out means fetching others, which wasn't done.
2. **A refusal, not a failure:** 409 `codex_too_old` with `version` and `min`, on every route, before anything but `--version` runs. One that won't say its version is refused too. The app shows the server's words, as it does any refusal here. They don't say `codex update`, as the older message does: 0.39.0 has no such command.
3. **Which one runs.** `findCodex` took the first it found: `~/.local/bin`, `/usr/local/bin`, `/usr/bin`, then nvm's Nodes, newest Node first. That goes by the Node's version, not Codex's: 0.39.0 on Node 24 would have beaten 0.164.0 on Node 20. This machine got the right one because 0.164.0 happens to be on the newer Node. **It now takes the newest Codex of those it finds.** `HYPERNOVA_CODEX` still wins as named, and the login shell's PATH is still only asked when none of those places has one, so a newer one only on that PATH isn't seen.

## Plugins from the phone (2026-11-02)

The owner: "since we're doing MCP management we're going to have to do plugin management as well, adding, removing, etc." Agents & providers › an agent's Settings › Plugins; nothing on the chat screen. Each action is the agent's own command (`claude plugin …`, `codex plugin …`) or Codex's app-server, and what leaves is named fields: `claude plugin list --json` carries a plugin's whole MCP setup, env included, so only its server names are kept.

1. **What runs code, measured.** A plugin's `SessionStart` hook that notes each run, watched through install, disable, enable, update, marketplace update and uninstall: it ran **for none of them**. Its code runs from the next session on.
2. **So a fingerprint for installing a plugin and adding a marketplace**: the source in full on a confirm first (the marketplace, its source, the plugin's source), because they decide what code arrives. **Not for enable, disable, uninstall, removing a marketplace**: they ran nothing. Enabling a plugin lets it run again at the next session, and doesn't ask. **Updating a plugin** didn't ask at first, then did: see 7.
3. **A plugin that installs by running a command** (a marketplace's command source, or a `headersHelper` for its archive): Claude Code reports the command and its hash and won't go on without them. The phone shows that command on a second confirm with the fingerprint and sends the hash back (`--accept-command`). **Only reasoned and tested with a stand-in**: no such plugin was to hand.
4. **A plugin's options:** `claude plugin configure --json` and `--values-stdin`, so values aren't on a command line. A sensitive option is write-only: it says it's set. Claude Code keeps those in its own credentials store.
5. **Details are parsed from text:** `claude plugin details` has no JSON. If its wording changes, the lists come back empty rather than wrong, and the page says it doesn't list anything.
6. **The full list of what can be installed** is thousands long (the official directory): it's searched on the server, 100 at a time, cached 5 minutes.

7. **The fingerprint on an update (owner, 2026-11-02).** A new version can bring new hooks, which run on every session, so updating a plugin now takes `confirmRun` and a confirm saying which plugin. **A marketplace's update was decided by what it does, measured on real git sources, and the two agents differ:**
   - **Claude Code 2.1.316: no fingerprint.** It fetches the new version into its cache, and `plugin list` still says the old one. A new process with hooks on ran none of the new version's hook or MCP server; after `plugin update`, it ran both. `autoUpdate` set on that marketplace changed nothing for this command. It has no `--accept-command`, so no declared command runs from it (reasoned from its `--help`). What it changes is what a later install or update gets, and each of those asks.
   - **Codex 0.164.0: the fingerprint.** `plugin marketplace upgrade` moved the installed plugin from 1.0.0 to 2.0.0 with its new hooks file, there and then, as Codex has no other update of a plugin. So it's a plugin's update under another name. That a Codex session then runs those hooks isn't run: it took no model turn to see the version move.
   Enable stays as it was.

| `claude plugin` / `/plugin` | Here |
|---|---|
| `list`, `list --available` | Yes |
| `details` (inventory, projected tokens) | Yes, for what's installed |
| `install` (`--scope`, `--accept-command`) | Yes. `--marketplace <source>`, `--registry`, `--config` aren't on the screen |
| `uninstall` (`--scope`, `--keep-data`), `enable`, `disable`, `update`, `prune` | Yes in the route. `--keep-data`, `disable --all`, `uninstall --prune` and `prune` have no button |
| `configure` | Yes |
| `marketplace add`, `list`, `remove`, `update` | Yes. `--sparse` and `--claudeai` aren't on the screen |
| `init`, `tag`, `validate`, `eval`, `test`, `--data-size` | No: for writing plugins, at a terminal |

**Codex's**, checked on 0.164.0 with a local marketplace: `codex plugin list`, `add`, `remove`, `marketplace add`, `list`, `upgrade`, `remove`, and `plugin/read` and `config/value/write` for what a plugin brings and for `plugins."id".enabled`. **What differs:** one scope; no `update` of a plugin; no options; no `prune` (409 `not_for_codex`); it needs `plugin@marketplace`; what a plugin brings comes from its own read, with apps too.

## Skills from the phone (2026-11-02)

The owner: "Also skills, I think you can disable and enable, and something else I don't remember." Found, in Claude Code 2.1.316's binary and Codex 0.164.0's schema:

1. **The something else: Claude Code has four states, not two** (`skillOverrides`, what `/skills` writes): `on`; `name-only`, listed without its description, so it costs almost no context; `user-invocable-only`, hidden from Claude but `/name` still works; `off`, hidden from both. All four are here, in words.
2. **The list is Claude Code's own `/skills` menu**, from a process in the folder: name, description, source (user, project, plugin, built-in…), token estimate, state, and what locks it (the skill's own author, its plugin, a managed or flag setting). The request (`get_skills_dialog`) is marked internal in its protocol and isn't in the SDK's types, so **a later version may change it**; a missing answer lists none rather than breaking. A locked one says why and has no picker.
3. **Written through `claude edit-skill-overrides`**, which is what VS Code uses, into the **folder's** `.claude/settings.local.json`: as in `/skills`, it's per folder, and the screen has "Seen from". It reads the user's and a project's too but only writes local.
4. **Codex: on or off**, through `skills/list` and `skills/config/write`, into `config.toml`, for every folder. Source: user, project, built-in, plugin, managed.
5. **Found and not built:** `disableBundledSkills` (one setting, all of Claude Code's own skills off), and a skill's own frontmatter (`disable-model-invocation`, `user-invocable`), which is editing its file. Adding or deleting a skill is a file too, and **"no new way to reach files" holds**: a skill's SKILL.md isn't shown or changed. `claude plugin init` scaffolds one at a terminal. Codex's `skills/extraRoots/set` isn't used.


## The Nebula (2026-11-02)

The owner, of the constellation N that Atlas brought in the day before: "just seems like skeleton bones", "looks very basic". Of the directions in `docs/concepts/icons/` (branch `art-concepts`; that folder isn't merged) he chose **Nebula**: two heavy arms of swept light round a hot core, on violet. How it's drawn is in `docs/DESIGN.md`, "The logo" and "The icons". It replaces "For a later name" in "Atlas" above: the logo no longer spells a letter.

1. **No raster.** The launcher, monochrome and notification icons are VectorDrawables with the concept's coordinates and gradient stops as drawn. On the emulator the launcher's icon comes within 7 levels of 255 of the browser's on average, per colour, in each ring from the core out, and no banding showed at real size or on the 192dp splash.
2. **The app's logo isn't the icon made small** (a judgement call, for him to look at). At 11 to 34dp three translucent layers would be detail nobody can see (reasoned, not tried) and violet isn't in Atlas's palette, so it's the front layer alone, from Atlas's own tokens: ink at the core, `live` at the tips. **It isn't all `live`:** that's the colour of working, and two arms round a centre in it, beside a session's working mark on an assistant's heading, would read as one. Ink at the core keeps it the app's and not a state's.
3. **The splash shows the whole icon,** not the foreground alone, as it used to: alone, the glow ended in a hard ring at the splash's mask, on the page's near-black.
4. **Shortcuts stayed as they were:** New session's plus and a project's working mark never carried the N. On the launcher New session's shows as a small square in a white circle, as `ic_shortcut_new.xml` isn't an adaptive icon: older than this, and not changed here.
5. **`docs/images/social-preview.png`** is the old picture with the N's two places redone: the icon where the large N was, and Home's real mark from the demo server in the phone. Nothing else in it changed. The README's `shot-*.jpg` still show the N until they're retaken.
6. **`NovaMark` keeps its name** for now; the rename is a later job. Its size, tap and TalkBack label didn't change, and the 47 screenshots that changed differ only where the logo is, or where it shows through a blurred bar or sheet.
7. **Seen on an emulator (`hn-art`, Android 36, `swangle_indirect`):** the launcher on plain light and dark wallpapers, themed on both, the status bar and shade, the splash, onboarding, Home and an assistant's heading, with the demo server. **Not seen:** a real phone; a launcher's own squircle mask (this emulator's launcher offers only a circle, so the squircle was seen in a Compose render of the same resources, at 48dp, and in a browser in the concept).

## Environment variables from the phone (2026-11-02)

The owner: "add ability to add and toggle environmental variables … like a list where you can edit or delete, and a lot of them are boolean, and be able to add, similar to a to-do list."

1. **A list to tick.** Agents & providers › an agent's Settings › Environment variables. Name and value on each row, a switch for a flag, a tap to edit, a cross to delete, and an add line at the end. Adding a name with no value writes `1`, because a flag is what's usually being added, and the hint says so.
2. **A flag keeps its form.** The server does the flip, so `True` goes to `False`, `on` to `off`, a JSON `true` to `false`. The phone sends `flip` and never has to say a value.
3. **The server keeps the guarded list, and the phone asks it.** The app tries a change; a 403 `confirm_run` carries the exact change in words, which goes on the confirm, then the fingerprint, then the same request says so. No copy of the list to fall behind in the app. The lists, and how each was found: `docs/SECURITY-MODEL.md`, 20.
4. **Claude Code's precedence and what a running session sees are measured**, a real `claude` with a stand-in API asking it to run `echo`: local over project over user over the shell; a running session has a new or changed value at its next command, **and keeps a deleted one**. That was a process under the SDK. An interactive one goes through the same code in the binary (`settings.env` changing re-applies env), but wasn't run. The screen says this.
5. **Codex's real equivalent is narrower.** `shell_environment_policy.set` only reaches the commands Codex runs: not Codex, not its MCP servers. So `OPENAI_BASE_URL` set here wouldn't move Codex itself. `inherit`, `exclude` and `include_only` beside it aren't touched. Codex's writer turns an inline `set = { … }` into a table when it writes, and keeps comments. Measured with `codex sandbox` and `command/exec`. There's one scope.
6. **Codex's file isn't edited byte by byte.** Claude Code's `settings.json` is, by `jsonEditPath`, with a backup per change. Codex's goes through its own writer with `expectedVersion`, so a change elsewhere is refused by Codex itself; Undo writes the value back rather than the file.

## JSON mode (2026-11-02)

The owner: "there should be like a JSON mode where instead of a nice settings view, click on JSON mode and it'll just show you the raw JSON that you can edit, and it has simple JSON validation when you try to save." And: "you should also be able to collapse JSON in the JSON view, so it's a lot easier to go through a large amount of data."

1. **Where.** A List and JSON switch on Claude Code's settings screen. JSON is its own screen, `Route.AgentRaw`, per scope: user, project, local. Nothing on the chat screen.
2. **Secrets are spliced out by position, not by re-serializing,** so what's shown is the file's own text and a save can keep every byte the owner didn't touch. Saving what was shown changes nothing. The classes and what's masked: `docs/SECURITY-MODEL.md`, 21.
3. **The server judges the change, not the text.** Parse, hash, placeholders back, then compare old and new. A key that was already bypass and hasn't changed passes: otherwise a file holding one couldn't be edited at all, and on the list screens it can move off too.
4. **Unknown keys ask.** The plain list is short, and anything off it needs the fingerprint, so a key added by a later Claude Code doesn't slip through as plain. This means some harmless settings ask. The cost is one tap.
5. **The app also validates,** with its own small strict parser (`data/JsonFold.kt`), for the folding and for an answer before sending. The server's is its own, and it decides. Each gives a line and a column; neither quotes the text.
6. **Folding only decides what's drawn.** The text is a list of rows, each a piece of it, with a folded row keeping what it hides whole beside it. What's saved is those joined, and `JsonFoldTest` holds that this is the text back byte for byte whatever's folded. While typing, the rows stay as they are; they're rebuilt only when something folds or unfolds, and then the whole text is parsed again.
7. **If it isn't valid JSON when a fold is asked for,** everything comes back as one plain row with what was folded in it and a line saying why and where, and folding returns by itself when the text is valid. Nothing typed is lost. Folding off at the moment of an edit would have moved the cursor, so a broken text with folds on just says where it stops until the next fold.
8. **A long file opens folded:** over 40 lines, the top level shows and every level below is folded, so opening one shows its children folded in turn. Short ones open open. Every fold control is 44 by 44.
9. **A file that doesn't parse isn't shown at all,** since nothing in it could be masked. The screen says the line and column, and it's fixed on the server.
10. **Codex is left out.** The TOML reader doesn't look inside inline tables, so `env = { KEY = "…" }` couldn't be masked, and Codex's writer changes one key at a time, so a whole file wouldn't go through it. Its `set` and its model and permission keys are on the list screens.

## Code blocks wrap (2026-11-02)

The owner, of an email Claude drafted in a code block: it "didn't wrap so I had to scroll", "everything
should just wrap because I can just click on it and hold to copy". A code block's long lines wrap at the
screen's edge, and the block no longer scrolls sideways. A long press still copies the text as written,
with no breaks added. Tables keep their sideways scroll when wrapping can't fit their columns.


## The week's pace in the top bar (2026-11-02)

The owner, on an idea for the session's top bar: "you could see what day you're on and if you're ahead or
behind". And, choosing which to build: "do the week pace, git and this model's week". **Week pace** is an
item in Settings → Session top bar, off by default: `Day 2/7 +10%`.

This fits "No estimate of when usage runs out" (2026-11-01), which took away a red "2d 2h" that was a guess:

1. **A meter shows facts, and this is two of them subtracted.** The day is counted from the weekly reset, and
   the figure is the percentage used less the share of the week gone. No rate (it doesn't read `Usage.rate`), no
   forecast and no time to the limit. It says where the week stands, never where it's heading.
2. **It's its own item, not a second tag on the 7-day meter,** whose one tag stays the reset.
3. **Always a neutral colour, with no words on the bar.** The removed estimate was red, and red says something's
   wrong; 10 points over an even week may be fine. "Ahead", "behind" and "overcooking" aren't on screen either.
   TalkBack has to say the sign in words: "Day 2 of 7, 10 points over an even week."
4. **Only while it's real:** while the plan's week is about this session and known, as the bar's meters
   (`planShown`), so not stale or on another provider, and never once the reset has passed, until new numbers
   come. A Codex session uses Codex's own week, as Home's Codex card does, while signed in, and shows nothing
   on a plan without a week.

With no week from the server, or one that's over with the next not in yet, the item doesn't draw (`Usage.weekReported`). It used to read `Day 1/7 +0%` off stand-in numbers. The owner agreed to that fix on 2026-11-02.

## Git in the top bar, asked at calm moments (2026-11-02)

The owner: "do the week pace, git and this model's week". **Git** is an item in Settings → Session top bar,
off by default: `⎇ main +120 −30`, from what `GET /v1/sessions/{id}/changes` already returns. No daemon change.

1. **The route isn't cheap, so it isn't polled.** Each ask spawns five to seven git processes (`daemon/src/changes.ts`:
   `rev-parse` twice, `symbolic-ref`, `status -uall`, `diff --numstat`, and the git line's two, which alone have a
   5-second cache), walks the folder, and reads each untracked file up to 1 MB to count its lines.
2. **When it's asked:** the chat opening, or the item turning on; a turn ending; an edit tool finishing during a turn, at most
   once a minute, 1.5 s after the edits settle; activity outside a turn, for a whole turn the phone slept through;
   and the link coming back. Never with the item off, not even once, and not while the Mac isn't linked.
3. **Not on a timer.** A composition stays alive with the phone in a pocket, so a slow interval would go on asking
   from there. A turn that only reads asks nothing.
4. **Why it differs from the session sheet's GIT part,** which doesn't ask during a turn at all: the sheet is opened to
   be read, while the bar is there all along, and `+120 −30` standing still for an hour-long turn would be a stale
   fact on screen. What Bash changes (`sed`, `git commit`) isn't seen as an edit, so it shows when the turn ends.
5. **Nothing when there's nothing true to say:** a folder that isn't a repository, or the route failing, draws no item and no
   error. A failed ask clears an earlier answer rather than leaving an old one up.
6. **The counts are the route's:** `totalAdd` and `totalDel`, so while it can tell, only the files this session's tools
   touched, as What changed lists them. Colours as What changed's (`+` mint, `−` red). A worktree's name is for TalkBack.

## This model's week in the top bar (2026-11-02)

The owner: "do the week pace, git and this model's week". **This model's week** is an item in Settings → Session top
bar, off by default: the week of the model the session runs, when it has one of its own (`FABLE 41% ↻ Tue 20:00`),
in the compact meter the 5-hour window and the week use, with the bar, and the model's short name as its label. The reset is as the
model's meter on Home has it: a weekday and time more than about a day off, a countdown nearer. It's matched by family
as the model pickers do (`ModelCatalog.week`). It hides on a model with no week of its own or none known yet, and whenever
the plan's windows aren't about this session (`planShown`), so never for Codex. `Usage.models` is read off Claude Code's
/usage screen every 15 minutes, so it can be that old, which Settings says; the bar doesn't ask for a fresh look.

## Delete takes a session off Home, History brings it back (2026-11-02)

The owner, reversing "Delete for every finished session", item 3 (which was decided here, not by him):
"no, delete means remove from the active agents view, but I can always pull it back from history,
otherwise how would agents go to history? The main list view should always have all items Claude agents
view would have, and history acts like the resume slash command for all." This replaces that item 3,
and in "Rename, Stop and Delete for Codex sessions" its item 2.

1. **Home mirrors `claude agents`.** Every background job `claude agents` lists is a card, whatever its
   state and however old, but for what the owner removed here and the rewind's replaced original
   ("Rewind": his decision that the new one fully replaces the old). What 2.1.316 lists (its code and
   https://code.claude.com/docs/en/agent-view): every folder in `~/.claude/jobs`, finished, failed and
   stopped ones too, until `claude rm`; a shell job (`claude --bg --exec`) goes by itself minutes after
   it ends. Two gaps closed: a job whose SessionEnd hook came before its process went stayed `ended`,
   so a stopped job sat in History while `claude agents` still listed it; and a job resumed with no
   prompt reads "blocked" there and would have asked for the owner as if Claude had a question.
   **Not fewer, kinds kept:** Home also keeps what it showed before and `claude agents` doesn't: a plain
   `claude` open in a terminal (`claude agents --json` lists those, its screen doesn't until it's
   backgrounded), a session in a shared terminal, one the daemon runs, Codex's, and one a restart cut
   short. Nothing visible today was dropped. Not on Home: `claude agents`' cloud sessions, which its
   `--json` doesn't give. With `settings.claudeAgents` off, jobs aren't read at all, as that switch says.
2. **Remove from list.** "Delete" misled now, so the menu and the swipes say Remove from list, the
   confirm says "Remove “x” from the list?", and each body says what it stops and that "the
   conversation stays in History: a tap there resumes it". What it does to a process is as before: a
   job's `claude rm` (it stops first, and takes the job from `claude agents`, and its worktree when
   that's safe; Claude Code's refusal still comes back), a shared terminal closes first, a terminal
   Hypernova doesn't hold still says to close it there. A session already in History offers none.
   `<support>/deleted-sessions.json` keeps its name and means "removed from Home": it keeps a late word
   from its stopped claude, or a restart's look at its transcript, from putting it back on Home. Clients
   get `{t:"session"}` ended, not `session.removed`. A `claude rm` in a terminal goes to History too.
3. **Codex too:** nothing here deletes a thread any more (`thread/delete` was for good). A turn running
   stops, its terminal closes, and the thread stays in Codex and in History. A `codex delete` elsewhere
   still makes Hypernova forget it: that one is gone.
4. **History is /resume for all.** Every transcript /resume would offer, from every project, however
   old: past the start's 30 days and 300, the rest come in just after the daemon starts, read a few at
   a time, then one fresh snapshot goes to the phones (`discoverOlder`). Past that reach only what
   /resume offers comes in, so `claude -p` and Agent SDK runs, agents' and teammates' transcripts,
   `/loop` sessions and files with no message don't flood it; those inside the old reach stay, as they
   were visible before. An automation's runs are as they were: one folded row per automation. Search
   covers them all. A rewind's replaced transcript stays hidden.
5. **(A tap no longer resumes: see "History's tap opens to read", the same day.)** `POST /v1/sessions/{id}/resume`:
   no prompt, no turn, and it's on Home. A `claude agents` job under the same id with the setting on (as /resume
   in the agent view: `claude --bg --resume <id>`), else a shared terminal. Resuming takes its line out
   of the file, as a prompt typed into it and `claude --resume <id>` from a terminal do. Its folder gone
   (`claude rm` takes a worktree): it says so and stays in History.
6. **What was deleted before comes back:** every line already in the file shows in History on the first
   start, however old, even one /resume wouldn't offer. The upgrade writes nothing to the file.
7. **There's no way from the phone to delete a transcript for good now.** He didn't ask for one; none
   was added.
8. **All servers:** History lists each computer's the same way, and a tap resumes on the row's own
   computer; a row offline only opens as last seen.

## The desktop app's size on a big screen (2026-11-02)

The owner, running it on Linux on a 4K LG monitor: "the text is too small, everything's too small, I wonder if it's because I'm on a 4K screen." It was: nothing told the JVM to scale, so one dp was one of 3840 pixels. `GDK_SCALE=2` doubled it, sharply, on a virtual screen of that size.

1. **The scale is worked out, first answer wins (`autoScale` in `desktop/.../Scale.kt`):** what the JVM already scales by if that's over 1 (`GDK_SCALE`, `J2D_UISCALE`, `sun.java2d.uiScale`, a Retina screen, Windows' setting), left as it is. Not Linux: 1, as a Mac and Windows tell the JVM their real scale. The desktop's text DPI (`Xft/DPI`, through AWT) if it's 144 or more, over 96. The screen's DPI (`Toolkit.getScreenResolution`) if it's 125 or more, over 96. Otherwise the monitor's short edge: 3240 pixels or more is 3, 2160 is 2, 1800 is 1.5, less is 1. The two DPI answers go to the nearest step and leave a short edge of at least 900 dp, so a 15 inch 1080p laptop stays at 1, and a screen a compositor already scales up isn't scaled much again.
2. **So a 4K panel is 2, or 1.75 at 27 inches and 1.5 at 32 where X tells the truth about its size.** X usually says 96 or thereabouts whatever the panel is, and that can't be told from a real 96, so a low DPI means nothing: a 43 inch 4K screen is 2. A DPI is one number for the whole X screen, not a monitor, so with two monitors it's rarely any use.
3. **No subprocess for GNOME's setting.** The JVM reads GNOME's whole-number scale itself, from memory of its source and not tried on a real GNOME here, and a fractional one in Mutter has no simple read. Xwayland's `Xft/DPI` under a scaled GNOME wasn't tried either.
4. **A `LocalDensity` around the content (`Scaled`), not `sun.java2d.uiScale`.** That property has to be set before AWT starts, and AWT is what measures the screen. It also couldn't change while the window is open, as zooming and a move to another monitor need. Compose lays out, draws and takes the pointer in pixels, so only what dp and sp come to changes: text is drawn at its size, not stretched, and a click lands where it's aimed. A window is still sized in the JVM's units, so its sizes are worked out from the two scales' ratio.
5. **Zoom: `Ctrl` `+`, `Ctrl` `-`, `Ctrl` `0`, in steps of 0.25 from 0.75 to 3.** Reset goes back to automatic. The level shows for a moment at the top. The choice is pixels per dp, one number, in its own settings file (`window`): it beats the automatic scale on every monitor, so with two different monitors a chosen zoom doesn't follow the move. The keys also send a character after the key, which is held back too: without that, `Ctrl` `=` typed an `=` in the pairing field, and only a real keyboard event showed it.
6. **The window:** 960 by 720 dp at the scale, centred, cut down to what's free of the screen. The smallest it goes, 520 by 420 dp, follows the scale and is cut down the same way. Moving to another monitor changes the scale of what's in it and not the window's size in pixels, as resizing under a drag fights the window manager: from 4K to a 1080p monitor it hangs over the edge until it's resized. Zooming doesn't resize it either, unless the smallest size pushes it.
7. **The pair screen and the list keep their widths (560 and 720 dp).** The small card in a huge window was the scale: on a maximized 4K window at 2 it's 1120 pixels of 3840, the proportion a maximized 1080p window has, and the first window is mostly card.
8. **The `.deb` installs where there are no menus.** It was thought to be missing `xdg-utils`, but jpackage already depends on it. The failure was `xdg-desktop-menu` exiting 3, "No writable system menu directory found", on a system with no `/etc/xdg/menus`, under `set -e` in the package's scripts, so it could be neither installed nor removed. That's a container or a bare server, not a normal desktop. `desktop/packaging/deb-menu-optional.sh` makes that call's failure a printed line, on the finished package, as Compose empties jpackage's resource folder just before running it.
8. **All servers:** History lists each computer's the same way.

## History's tap opens to read; Smart swipes Codex too (2026-11-02)

The owner took the coordinator's suggestions on what "Delete takes a session off Home" left for him.

1. **A tap in History opens the conversation to read, with nothing started.** A look shouldn't start a
   claude, and every tap would have put the session back on Home. Replaces that section's item 5. All
   servers and offline rows the same: a row opens on its own computer.
2. **Resuming is writing in it,** the way an ended session's chat already had: a prompt from the box
   (`POST …/prompt`), the same id, in a new shared terminal (one that was a job as a job: see "A resumed
   job comes back as a job", the same day), back on Home. Its line in
   `deleted-sessions.json` goes then. No button: nothing new on the chat screen.
3. **It's plain that it isn't running:** the header already says Ended, and the only change on the chat
   screen is the words of the box's existing hint on an ended session, "It isn't running. Write to resume
   it…", a deliberate small exception to that standing rule, as this is what says how.
4. **`folder_gone` says so as it's written:** `POST …/prompt` on an ended session whose folder has gone
   is 409 `folder_gone`, shown as the toast a refused send has, the words back in the box, and it stays
   in History and removed. Before this a holder was started in a folder that isn't there.
5. **`POST /v1/sessions/{id}/resume` stays** for a client that resumes with no prompt; this app no longer
   calls it.
6. **Smart's swipe no longer skips a Completed Codex card:** it removes it, asked first, since removing
   is no longer for good. Replaces "Smart still keeps a Completed Codex card from swiping" (2026-10-31).
7. **Left as they are:** no delete for good from the phone, older Codex threads not in History
   (docs/LATER.md); recent `claude -p` and SDK runs stay in History; `claudeAgents` off still hides jobs.

## A resumed job comes back as a job (owner, 2026-11-02)

The main list mirrors `claude agents`, and History works like `/resume`. Item 2 above put every session written in back in a shared terminal, so a job came back on Home and in `claude agents --json` but not on the agents screen. Now one that was a job comes back as a job.

1. **Writing in one that was a job (`POST …/prompt`, settings.claudeAgents on)** takes the path `…/resume` takes: `claude --bg --resume <id> --name <its title>`, then the words through `claude attach`. Same id, same transcript. Everything else, a plain terminal's or a phone session's, stays in a shared terminal. So do a session on another provider and one carrying a switch's context, as `…/resume` already had it.
2. **How it's known: Claude Code's own stamp, not a list of ours.** Each message a job writes has `sessionKind: "bg"`, measured on 2.1.316: a plain terminal writes none, a job later resumed in a plain terminal keeps its old lines' stamps, and a `--fork-session` copy has none. Keeping a file of job ids was the other choice, but it would miss every job from before it existed, or that came and went while the daemon was down or the setting was off, and it's more state to keep right. `agentJob` can't say, as it goes with `claude rm`.
3. **The cost of that:** the stamp isn't documented, though the daemon already reads `sessionKind` for /resume's list (`resume-offer.ts`). If Claude Code stops writing it, jobs quietly come back in shared terminals, which is today's behaviour and loses nothing. `test/resume-job-e2e.test.ts` runs the real Claude Code and fails if it does. The whole transcript may be read to answer, but only when someone writes in an ended session.
4. **One gap, left:** a plain session resumed as a job with no prompt, then removed, wrote no message as a job, so it has no stamp and comes back in a shared terminal.
5. **What stays:** `folder_gone` and the session staying in History, the words back in the box on any refusal, its line leaving `deleted-sessions.json`. A failure after the job started leaves a job: writing again attaches and doesn't start a second one. A held prompt still never resumes anything.
6. **It takes longer than a shared terminal's answer,** since the route waits for the job and for `claude attach` to show its box: about 4 s measured here, and the words are in the conversation when it answers.

## A time limit on each of macos-unit's tests (2026-11-02)

`macos-unit` hit its 25-minute job limit and lost the whole result: something hung, and nothing says what. `npm test` stays as it is for everyone. Only that job goes through `scripts/test-with-limits.mjs`.

1. **5 minutes a test (`--test-timeout=300000`).** Measured here, on 12 cores with a load of 30 to 55: of 1243 tests the slowest were 70 s (real Claude Code, skipped on CI), 65 s, 36 s, then 16 s and under. The longest limit a test sets itself is 240 s, and a test's own limit comes first, so 5 minutes doesn't cut any of them short. The Mac runner's speed wasn't measured, which is why it's about four times the slowest. It's a limit on each test, not each file.
2. **`--test-force-exit` was tried and isn't used.** It was the obvious way to stop a timed-out test's timer or socket keeping its file's process up, which otherwise leaves the runner waiting for ever. But it exits once the tests known so far are done, so a file that awaits between its tests silently loses the rest: 19 of 1243 tests vanished here, with nothing failing and the count merely lower. A check that quietly runs less is worse than a slow one. It wouldn't have been enough anyway: measured on Node 24, a leftover child holding its stdout still kept the runner reading.
3. **So the script has a limit for each file, 10 minutes, and one for the run, 19.** Past the first it ends the file's process and what that started, and anything of the run left without its parent that's as old as the limit, and the runner reports that file and goes on to the next. That covers a file that hangs before its first test too, where no test's limit runs. Only the runner's own process group is ever signalled, by pid. The run's limit stops the lot and says what was still going. Results from a file come in order, so a hung file holds back those after it until it's stopped, but they aren't lost.
4. **What can still happen:** a leftover child that started its own process group and holds a pipe to the runner isn't seen by the file's limit, so the run's limit ends it, and files after the stuck one are lost then. Nothing in the tests was found doing that (none uses `stdio: 'inherit'`). Two hung files at once take 10 minutes of the run each. The limits are checked on Linux only: the Mac run hasn't happened yet, so which test hangs is still unknown, and that a Mac's `ps` takes the options used here is from memory, not a run. If it doesn't, the file's limit does nothing and the run's limit still stops everything.
5. **19 of the 25 minutes** leaves the job's earlier steps about 5, and the summary is printed by the same step, so it can't be skipped. `continue-on-error` stays. The summary is in the log and on the run's page: passed and failed, what ran out of time and where, what failed, what was stopped, the ten slowest.

## Node's floor (2026-11-02)

The owner: "the Node minimum". The floor moves to the October 2026 security release, confirmed against nodejs.org's release index on the day: 22.23.4, 24.22.1 and 26.12.1, all dated 2026-10-20 or 21. `engines` is `^22.23.4 || ^24.22.1 || >=26.12.1`.

1. **Each line has its own floor, not one number.** "24.22.1 or newer" would have let in 25.x and 26.0 to 26.12.0, which don't have the fixes. 25 is past its end of life with no October release, so it's out.
2. **The installers and the doctor stay on 24 and up,** as they were, and the 22 line is only for running from a checkout. A server on an older 24 downloads the newest 24 at its next install or update, and `hypernova doctor` fails until then. The old one is left where it is.
3. **The download can't land below it.** `pickRelease` skips releases under the floor, and `install-linux.sh` and `install-macos.sh` check the Node they just unpacked. This only matters for a mirror (`HYPERNOVA_NODE_DIST`): `latest-v24.x` is already past it. A new floor is a change in three places, `node.ts`, both scripts' `node_ok` and `engines`, and `test/node-floor.test.ts` holds them together.

## A blank answer to a GET is a failure (owner, 2026-11-02)

`Api.json` read a blank 2xx as `{}`, so a blank `GET /v1/snapshot` (a proxy, a reply cut short) emptied the session list. Now a blank answer to any GET fails with `empty_body`, so the phone keeps what it has and reconnects. Every JSON GET in the daemon goes through `json()` and has a body, so none relies on the old reading. A blank answer to a POST, PUT or DELETE still reads as `{}`: there it says only that it's done, and callers that need more already check for it (`no_session`, `no_url`).

## The workflows' actions (2026-11-02)

The actions move to their current majors, all on Node 24: checkout 7, setup-java 6, setup-node 7, upload-artifact 7, configure-pages 6, deploy-pages 5, upload-pages-artifact 5. Their release notes were read for what breaks our use, and none does: no job pushes with checkout's saved credentials, and no job checks out a fork on `pull_request_target`; a `package.json` without `packageManager` doesn't get setup-node's automatic cache, and these jobs name `cache: npm` themselves; the Pages site has no dotfiles for upload-pages-artifact to drop.

`gradle/actions/setup-gradle` is 6 with `cache-provider: basic`. Since 6, its default cache is `gradle-actions-caching`, a proprietary component under Gradle's own terms, which using it accepts. `basic` is the MIT provider, a thin wrapper on `actions/cache`. What it costs: it has no restore keys, so a change to a build file or the version catalog starts from an empty cache and downloads everything once, and it has no cleanup or deduplication. Whether it saves only from `main` as before is only known once it has run on GitHub.

## AGP 9.5 with Gradle 9.8 (2026-11-02)

AGP 9.5.0 and Gradle 9.8.2 move together. The wrapper keeps its checksum, the one services.gradle.org publishes for that zip. The build scripts' own deprecations are gone: `directories` for `srcDir`, `android { }` for `androidLibrary { }`.

Left for AGP 10 and Gradle 10, since none of it is ours to change in a line or two: Compose's hot-reload plugin sets a `Configuration.setVisible` (gone in Gradle 11) and uses an attribute type that fails in Gradle 10, which needs a Compose Multiplatform that fixes it; and `compose.desktop.uiTestJUnit4` wants the dependency named directly.

## Mermaid 12 (owner, 2026-11-02)

The owner: "also bump up Mermaid". 12.2.0 replaces 11.17.2, its file checked against npm's published checksum.

1. **The look: ELK's layout and the `neo` look, with `neo`'s shadows and gradient off.** Compared on our dark theme against `layout: 'dagre', look: 'classic'`. ELK's edges run square and stay clear of nodes and labels, where dagre's curves cross labels. It is also narrower, and that decides it on a phone, since a diagram wider than the column shrinks along with its text: 380 wide against 461 for a small flowchart, 744 against 886 for 40 nodes, 1020 against 1132 for a long left-to-right one. `neo`'s default soft shadow reads as a glow and isn't Atlas, so it's off (`dropShadow`, `useGradient`, and CSS for the filter the sequence diagram sets itself). That filter was also a bug: on WebView 133, the picture cut the shadowed box off.
2. **The cost.** `mermaid.min.js` carries ELK whether or not it's used: 3.6 MB becomes 5.5 MB, and the release APK grows by about 0.6 MB. The page got ready in 0.8 to 1.1 s against about 0.7 s on a desktop. A slow phone may show the code a little longer before the picture; past 20 seconds, the picture waits until the chat is opened again, as before. A diagram with an explicit `layout` of its own keeps it.
3. **ELK's licence is new here:** elkjs is EPL-2.0, weak copyleft, the only such licence in the bundle. Its text is in `third_party/mermaid/LICENSES-mermaid-bundled.txt` and `THIRD-PARTY-NOTICES.md` says where its source is.
4. **An old WebView gets the code, not a blank.** Mermaid 12 is built for ES2024, and `minSdk` is 29, whose first WebView is far older, though Play updates it. A page that can't load Mermaid or `render.js` used to say nothing, so the code showed but the app waited 20 seconds each time. `frames.js`, in syntax any WebView reads, now answers every diagram as failed once the page has loaded. Tested by breaking each file in turn in current Chromium, and with `Object.groupBy` removed, where only the use case diagram fails and shows its code. A missing call inside a drawing is already a failure.

## The SDK's usage call (owner, 2026-11-02)

The owner: "try the usage API", meaning `usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET()`. It was tried, and **each look at the plan's usage now asks it first, with the `/usage` screen as the automatic fallback** (`daemon/src/usage-api.ts`, `usage-probe.ts`). The scraper stays. The phone hears no difference.

1. **What the real account showed.** Four reads over about 8 minutes: each took 0.5 to 0.8 s, cost 0, none rate limited. They matched the scraper at the same moment: no 5-hour window, week 34%, Fable 0%. Meanwhile the screen's per-model read was being rate limited every few minutes ("Per-model breakdown unavailable"), and this call wasn't. That's what decided it.
2. **It sends no prompt.** Against a stand-in for `api.anthropic.com`, the only requests were `GET /api/oauth/profile`, `/api/claude_cli/bootstrap`, `/api/claude_code_penguin_mode` and `/api/oauth/usage`, with nothing to `/v1/messages`. `persistSession: false` left no transcript. It runs in the probe's hidden folder with `settingSources: []`, hooks and MCP servers off, and `skipBehaviors: true`, so the local transcripts aren't scanned. How often it looks hasn't changed.
3. **It reads only what's documented:** `five_hour`, `seven_day`, `seven_day_sonnet`, `model_scoped`. The real answer has about 33 keys under `rate_limits`, most with internal names; those are ignored, and so is `seven_day_opus`, which the screen doesn't show. Percents are floored as the screen floors them, so a reading merges the same either way.
4. **Anything unexpected falls back, whole.** No method, a throw, a timeout, a wrong shape, `rate_limits` null (a 429 with nothing saved). So does an answer with no `model_scoped`: that's how one rebuilt from saved data looks, it says nothing else about its age, and its windows could be hours old. No partial reading is ever taken from it. If the screen can't be read either, the last good reading stands, marked stale as before. Each look logs which way it went.
5. **Its time is held back a minute.** An answer can be a snapshot up to 60 seconds old (`SNAPSHOT_MS`, read from Claude Code 2.1.316's code) with no time on it, and looks exactly like a fresh one. A reading is taken as true a minute before it was asked for, so it never overrules a newer status line. If a later Claude Code keeps snapshots longer, this number is wrong without anything failing.
6. **Under `node --test` the real call refuses to start**, so no test can reach the real account by forgetting its stand-in.


## The server's debug log (2026-11-02)

The owner: "also have a debugging mode for the server, so have two separate agents, one debugging for the server and one debugging for the clients." This is the server's. The clients' is its own (`POST /v1/client-logs`, `hypernova client-logs`, the app's Debug logging section).

1. **A log of its own, `debug.log`, beside `daemon.log`,** rolling at 5 MB through `.1`, `.2`, `.3`: 20 MB at most, the oldest first. The everyday log and its lines don't change, other than one line when it's turned on or off, and a day of debugging doesn't push them out. Times line the two up.
2. **Off by default, off by itself after 24 hours.** As he asked. `--hours` goes up to 24, not beyond, so the promise holds however it was asked for. A saved time further off than 24 hours is cut to it at start. Asking again starts the 24 hours again. A line looks at the clock, and so does a look once a minute, so it ends on time with nothing being logged and after a sleep.
3. **Three switches:** `hypernova debug on|off|status`, the setting (`settings.debugUntil`, through `POST /local/settings`, surviving a restart) and a row in the server's section on the phone. Nothing on the desktop app, which has no such screen. With the daemon down the command writes the setting for its next start: a daemon that dies at start is when this is wanted most.
4. **The rules are the write's, default-deny.** No secrets, no conversation, "code must enforce them": every string is its size unless a named field may hold a word, and that word has to look like one (docs/SECURITY-MODEL.md, "The server's debug log"). Session names and project paths count as content, so sessions and devices are their ids, cut to 8, and a folder's last part isn't used even where it could be.
5. **An error's message is its size,** unless it's one of V8's own wordings. Less to read while debugging, but a message can quote anything, and Node's own JSON errors quote the text they choke on. The stack's frames, the class and the code say where.
6. **The bundle filters the everyday logs by the daemon's own words,** read from its `log()` calls at the moment of writing. Scrubbing those logs for what's bad can't work: a prompt on stderr looks like any sentence. So it's what's known that stays, and a line reads as gaps sooner than it leaks.
7. **Writing is queued, batched and off the event loop,** with lines dropped and counted past 2 MB waiting, never waited for. Measured: 0.3 µs a line off and about 50 µs on. A real daemon flat out at about 5,000 requests a second, on a busy machine, with a line for each: no fewer requests, the loop's median delay 1.1 ms to 1.8, its 99th percentile 9 to 15.
8. **No route sends these lines to a phone.** As he asked. An agent or the owner on the server reads them, or sends a bundle.


## A debug log (2026-11-02)

The owner: "some kind of debug mode for the front end client where it logs a lot more details, and then you can pull those logs." He chose both ways to pull them: "send to the server, and share the file."

1. **Off by default, on both clients, and it turns itself off after 24 hours,** showing when. It picks up where it was across a restart, until then. A clock that puts the end further off than 24 hours counts as over.
2. **What goes in while it's on,** one line an event, in plain words where practical, through `DebugLog` in `android/shared`: the app's version, system, model and build at the head of each file and at each start and stop; the connection log's events, TLS handshakes, the live socket opening, closing and failing, network changes; each request's method, route with its ids, status, duration, sizes and a request id if there is one; each live-feed message's type and size; screens, foreground and background; errors with stack traces, caught ones too. The platforms' `Log` seam gained levels and hands its lines on, so what the data layer already logged is in it.
3. **No secrets, enforced in one place:** `DebugScrub`, for every line just before the disk, with a test that plants each kind of secret and reads the files. Device tokens and pairing codes are also cut by value.
4. **No conversation content, and no option to include it.** Prompts, replies, commands, file contents, file names beyond what a route's id shows, tool arguments and **session and project names** stay out: sizes and ids only. A prompt has no shape to scrub, so this rests on what call sites log, on exceptions' messages being left out unless they're the network's own, and on a test planting them in a real feed. Settings says all this, so he knows what a log holds.
5. **Staying local:** it goes only to the server he picks or where he shares it. No cloud service, no automatic upload, nothing without a tap.
6. **On the server:** `POST /v1/client-logs`, a device's route like any other, 6 MB, 10 tries an hour, plain text only; saved under `<support>/client-logs/<device>/`, 0700 and 0600, a name of the server's choosing; the newest 5 per device, 30 days; treated as untrusted text. `hypernova client-logs` finds them, which is what lets him say "check the logs" to an agent on that server. One way: no route reads them back. An older server gets "needs updating", and Share still works. Forgetting a device leaves its logs until they age out: they may be why it was forgotten.
7. **Crashes are saved with the switch off,** stack trace only, in a small file of their own, and go along next time logs are sent or shared. An uncaught exception handler, which hands on to the one before it whatever happens, so a crash goes as it did. A saved crash isn't removed by sending it, only by Clear: a second send still has it. Native crashes and ANRs don't reach it: Android gives a JVM handler neither.
8. **The size:** about 5 MB, five files of 1 MB, oldest first. Off the main thread: a call site queues its line without blocking, a background thread at the lowest priority does the scrubbing and the disk, flushing after each batch, so a crash loses at most what's still queued. A burst past 8,192 queued lines is dropped and counted in the log, rather than slowing the app. Off, a call site reads one volatile field and builds nothing.
9. **Share, on a phone:** one bundled file in a cache folder that holds nothing else, a read grant for its URI alone. FileProvider can't name a single file as a root (its path logic needs a folder), so the folder is the root and it never holds a second file. The log's own folder has no URI at all.
10. **A stop can't always be logged.** Android ends a process without telling it. A phone logs a stop only when its last screen finishes, and otherwise the next file simply starts again. A desktop logs one on the way out.
11. **The desktop app had no Settings, so it got one,** with this as its only section, reached from the top bar and from the pairing screen: a pairing that won't go is one of the things this is for. Open folder and Copy path instead of a share sheet.
12. **Not everything is a line of its own:** a terminal's frames aren't logged, only its socket opening and closing, and the sockets a terminal page opens itself on the base URL (no longer a route a phone normally takes) aren't seen at all. OkHttp doesn't tell an event listener about a WebSocket's upgrade, so a socket's TLS is read from its `onOpen`, and one that fails in the handshake says so through the connection log.

## A 200 from a toggle means it's in the file (2026-11-02)

`daemon/test/mcp-e2e.test.ts` failed about one run in four on a loaded machine: `POST /v1/agents/mcp/toggle` answered 200 and `disabledMcpServers` hadn't changed. So the phone could be told a server was on when it hadn't been saved yet.

1. **The cause, measured in a throwaway home.** `toggleMcpServer()` resolves before Claude Code writes: 2.1.316's handler starts the save of `~/.claude.json` and doesn't wait for it, whichever way it goes. In 30 toggles under load, 12 weren't in the file when it resolved, each there within 400 ms. Our process was then told to stop at once. **Not a lost update:** 36 toggles with a probe just stopped and a `claude mcp get` running beside them never went right and then wrong, because Claude Code's writer re-reads under a lock. Aborting straight after didn't lose one in those 30 either, since its exit flushes, but nothing promises that.
2. **The fix.** The process stays up until the file says so, polled every 50 ms for up to 8 seconds, read under the key Claude Code files a folder by (the repository's root, else the folder). If it never does, a new process tries once: the same one has the change in memory already and would write nothing. After that, 502 `not_saved`, which says the server is as it was. The test's assertion wasn't touched.
3. **The other routes of this shape, checked.** Only this one goes through a process that doesn't wait. `claude mcp add-json`, `remove`, `reset-project-choices`, `logout`, `claude plugin …` and `edit-skill-overrides` await their write before they exit. Approval and the settings files are the daemon's own atomic writes. Codex's `config/value/write` answers after it has written. Tightened anyway, since it costs a read: a remove and an Undo look at the file afterwards as an add already did; a skill's change needs Claude Code's `ok`, and Codex's `effectiveEnabled` to match (409 `not_saved` when a higher layer decides it).


## The desktop client's packages (2026-11-02)

The owner: "let's also get a proper desktop client release on the CI." `.github/workflows/client-packages.yml`; what each job does and what's proven: docs/RELEASING.md, "The desktop client's packages".

1. **Built like the server's, and for the same reason.** It's called with `needs: apk`, so a client file that fails can't stop or undo a release, turns the run red, costs only itself and leaves a "Not built" line. A pull request or a manual run publishes nothing.
2. **One `checksums` job, in `android-release.yml`, after both package workflows.** It used to be the last job of `server-packages.yml`. Two would race: each reads the release and writes `SHA256SUMS`, so the slower could leave out the other's files, and both would edit the notes. `needs` on both, with `always()` and the APK's job having passed, means it reads everything that's coming, and re-running a failed job re-runs it. Its "Not built" lines are now replaced each time (`scripts/release-not-built.sh`, tested in `scripts/test-next-version.sh`), so a file that comes late loses its line. A `.deb` or Mac file that fails on the server's side says so as before, at the end of the notes; the client's goes under Client.
3. **A Mac's version is one major higher than the release's.** jpackage refuses a first number of 0 (`CFBundleVersion.java`, read in JDK 21's source, 2026-11-02), and Compose's own check doesn't catch it, so `0.23.0` would fail late on the runner. `M.m.p` becomes `(M+1).m.p`: always ordered, simple to read back, and no two releases share one. Moving 0.x up to 1.x only would collide with the real 1.0.0. What the app says it is, to a server as it pairs, stays the release. `macOS.packageVersion` covers both the app and the `.dmg`.
4. **An `.msi`'s version stays the release's, up to a fold.** Compose's and Windows Installer's limit is 255.255.65535. With 20 minors from 2026-10-31 to 2026-11-02, 255 isn't far away, so from a minor of 255 it folds into the third number, minor-255 times 64 plus the patch: `0.256.1` is `0.255.65`, still ordered. At `0.1279.0`, or a patch of 64 in that stretch, it can't fold and the `.msi` fails to build by name, costing only itself, until a major resets it (or, for a patch, the next minor). Worked out only on Windows, and only that system's format is named to Compose, since Compose checks the version of every format named on any system, which is how a Linux build first failed on it.
5. **Installed for everyone on a Windows PC, in `C:\Program Files\Hypernova Client`, with User Account Control's question.** jpackage's per-user install goes in `%LOCALAPPDATA%\Hypernova Client`, which is already this app's data folder with the device key in it (`DesktopStorage.kt`): the two shouldn't share a folder, and `DataFolder`'s name mustn't move (a rename mustn't strand a key). A fixed `upgradeUuid` makes a new `.msi` replace the old.
6. **The names are in `android/desktop/packaging/client-names.sh`**, read by Gradle and sourced by the workflow and the scripts: `hypernova-client` and `Hypernova Client`, the second for what a Mac and Windows show. The `.app`, `.dmg` and folder names follow. What must not change with a rename, `upgradeUuid`, `bundleID` and the data folders, is said where it's set and in docs/RELEASING.md, "Names".
7. **Pairing is tested in the installed Java, on all three, with no keyboard.** The bundled runtime has no `java` to run (`lib/runtime` has `lib` and `conf`), and typing into a window needs something different on each system, each with permissions of its own. `PackageProbe`, in no package, goes in by `JAVA_TOOL_OPTIONS=-javaagent:` on the installed launcher, so the launcher, the runtime and the jars are those installed. It runs `Shell`'s real pairing against the demo server, which is mutual TLS and an EC key, and exits before the app's `main`. It reports `java.home`, which has to be in the install. Then the real app starts on that pairing, and the demo server has to say a certified device connected: a one-line log it gained for this. That's the one change outside the packaging, and the app is unchanged.
8. **No Android SDK on these jobs.** `:desktop` configures and builds without one (tried with `sdk.dir` and `ANDROID_HOME` gone), and the arm64 runner has none. Compose brings WiX 3.11 itself. `windows-latest`'s image doesn't list .NET Framework 3.5, which that WiX's own guide asks for: unknown whether it's needed, so a failed build turns it on and tries once more, with a warning that says so.
9. **Licences.** The root's `THIRD-PARTY-NOTICES.md` already had a table for the desktop client, and it needed the Java runtime (GPL-2.0 with the Classpath Exception) and what `libskiko` holds. Reading the strings in Skiko's Linux x64 library found HarfBuzz, FreeType, ICU, libpng, libjpeg-turbo, libwebp, Expat, zlib, Wuffs and PIEX inside it beside Skia, and their licences want their text in a binary's documents: `packaging/legal/LICENSES-skia-bundled.txt`, fetched from each project on that day. The fonts' licences go too, with the root's three, in each package's `resources/legal`. The runtime's are in its own `legal`. The source of the runtime is named by link, not shipped: whether that's all the GPL asks of a redistributor here is the owner's to judge, as nobody has checked it with a lawyer.
10. **The `.deb`'s dependencies are Ubuntu 24.04's names**, as jpackage reads them from the system it builds on, so `libpng16-16t64` and so on. It installs and runs on Ubuntu 24.04 and Debian 13 (tried), and `apt` refuses it on Debian 12 (tried). The tarball is for the rest: on Debian 12 it opened, once `libXi` and the like were installed. The libraries are listed in the workflow, as it would otherwise depend on the runner's image.
11. **Nothing is signed, and docs/INSTALL.md says what a person sees,** marked as from documents, as nobody here has a Mac or Windows PC. LATER L119. What a Mac's local network question does to an app with no signature of its own is unknown, and it could stand between a person and pairing: the first report from a real Mac should say.
12. **The Mac's and Windows' files are unproven until the first CI run.** They've been read and linted, and nothing more.

## Settings in sub pages (2026-11-02)

The owner: "settings page is becoming too long can have sub menus for like session top bar for example", "even a sub page for all the per server stuff in the all setting page", "a subpage for each server". Only where things live changed: no setting went or does anything new. `ui/settings/SettingsPlan.kt` says what shows where.

1. **The tab, with one server and with All servers alike:** a row per server (its name, what's on its page, its link), then **This phone**: rows for Notifications, Session top bar, Card swipes, Typing and voice and Logs, then New sessions and Display in place, the Terminal engine trial when unlocked, and About. New sessions and Display stay in place because each is one control: a page for one control is a tap for nothing.
2. **A server's own page:** its card (the link, Stay awake and battery, route, address, versions, its update and debug switches, its notifications, Retry, Forget), Agents & providers, Read aloud, Files and the testing checklist when unlocked, under its name. Each page reads and writes its own server only. The list "All servers in Settings" point 1 asked for, once per server, is now this page.
3. **One layout, not two.** A single server's Settings had the card and the rest on the page itself, All servers a block per server. Now the one server has one row and the same page. So the server's versions are always on its card, not in About. The **connection log** is always in Logs, as it was with All servers: it is the phone's, every server's lines in it, and it no longer sits inside a server's card with one server. The first line of the tab with All servers ("All servers: each server's settings under its name…") went: the heading **Servers** does its work, and the first server's name no longer reads as the page's title.
4. **What stays different between the two:** with All servers a server that isn't connected shows its card alone, "Its settings show here once it's connected." (no controls from a last snapshot); the one server on screen keeps its parts while it can't be reached, from its last snapshot, as it always has. About's update still comes from the one on screen, or with All servers the newest any connected server offers.
5. **Jumps land inside.** "Turn on in Settings" and a server's failed update ask as they did (`SettingsJump`): Home goes to the Settings tab, the tab opens the page of the server asked for (a session's own from All servers), and the page scrolls to the part, once. A part that server hasn't got, as when it isn't connected, leaves the page at its top. Back from there is the tab.
6. **The same navigation as the agents' screens:** `Route`s on the ViewModel's stack, `NavRow`s and `ScreenScaffold`, so Back, the system's gesture and the Activity being recreated behave as they do there. The app is locked to portrait, so a phone turning doesn't recreate it; a system font size change does, and on an emulator the page stayed open through one. `NavRow` gained an optional slot for the server's connection chip.
7. **Words that said where things were changed:** "the Notifications section further down" is now "the Notifications page in Settings". With no server paired, Typing and voice and Logs now hold Voice recognition and the connection log, which the page used to leave out: nothing depends on them being gone.

## Tray alerts on the desktop client (2026-11-02)

The owner: "A desktop tray alert is a later job" (LATER L113, the reason being that an approval waits unseen behind other windows). Local only: no cloud, no push service.

1. **What's worth an alert is `:shared`'s, not a new rule.** `LiveHub` already turns a request into a banner while the app is on screen and a notification while it isn't, once per approval, an agent's ask only after its wait, and `NotificationPrefs` already holds the owner's switches. `TrayNotifier` is the desktop's `Notifier` behind those, and passes on only what needs input: approvals, questions and plans, a session waiting in its terminal, and an account that needs its owner. The rest of the phone's kinds stay in the log (LATER L123). An automation's question stays out too: this window has no automations to open.
2. **"On screen" now means the window has the focus.** `Core.setVisible` used to stay true for the whole run, so `LiveHub` never called the notifier for the server on screen. `Main.kt` now follows the focus, with 2 seconds' grace (`followFocus`), so a moment on something else, or a window still on its way up, isn't "away". The link doesn't depend on it: `ProcessLink` holds it either way. What was on screen when the focus went counts as seen, as on a phone. A server that's only being watched alerts with the window in front too, as a phone's does, and a click makes it the one on screen.
3. **It says who asks, never what** ("Migrate the payments table needs you. Open the window to see what it wants."). A system's alert can sit in a history or show over a locked screen, as a phone's can, and a desktop can't tell the two apart, so the phone's lock-screen rule is the one kept. **No Allow on it, whatever the command:** rule 3 of "The desktop app" stands, and the alert only opens the window, where Allow is beside the whole command.
4. **Not twice for one request.** The hub's `seenApprovals` and `noticed`, and behind them the notifier's own list of what it has said. A restart forgets, and the window's first 2 seconds count as looking, so what's pending at a start is on the list rather than in the tray.
5. **AWT's tray, not Compose's `Tray`.** Compose's is a thin layer on the same `SystemTray` and `TrayIcon`; going direct keeps the notifier out of the composition, and keeps every way AWT can fail in one `try`. What each system does, read in JDK 21's own sources and marked by whether it has run:

   | | Where the alert comes from | A click | Run? |
   |---|---|---|---|
   | Linux with an X11 tray (`XSystemTrayPeer`: something owns `_NET_SYSTEM_TRAY_S0`) | A small window AWT draws by the icon | An `ActionEvent` | **Yes**: under Xvfb with `stalonetray`, in a container, both the alert and the icon clicked |
   | Linux with no tray: plain GNOME (no owner of that selection), and any session with no panel | Nothing: `SystemTray.isSupported()` is false | | **Yes**: Xvfb with no tray, quiet, no crash. GNOME itself hasn't been seen |
   | Windows (`awt_TrayIcon.cpp`, `NIN_BALLOONUSERCLICK`) | The system's own balloon or toast | An `ActionEvent` | **No**, not until CI opens one, and CI doesn't click |
   | Mac (`CTrayIcon`, `NSUserNotificationCenter`) | The system's notification, through an API Apple has deprecated | `CTrayIcon.m` hears no click on the notification, only on the menu bar's icon. What macOS does with one is unknown here | **No**, and an unsigned app may not be allowed to post at all |

6. **With no tray, it's quiet.** No icon, no alert, nothing thrown, a line in the debug log. Settings says plainly that this desktop can't show one. **The window's title counts what needs input,** "(2) Hypernova", on every system, since it's the one thing left on a desktop with no tray and it reads in any window list. `Taskbar.requestUserAttention` doesn't help here: `XTaskbarPeer` only says it's supported under Unity. GNOME's own notifications would reach it, and are LATER L122.
7. **Closing the window still ends the process, so alerts only come while the app is running.** Settings and docs/INSTALL.md say so: minimize it instead. A background that outlives the window would be a bigger change, and nobody has asked for one.

## The desktop client's key in the keychain (2026-11-02)

LATER L114: the client is packaged for strangers now, and the owner asked for the difference from Android's keystore to be said plainly. "The desktop app", rule 2 still says what a file doesn't protect from. **What this buys is less than a phone's, and is said as such:** the key is no longer lying readable on the disk or in a backup of the home folder. On none of the three does it stop another program running as the same user. **The key alone never closed a stolen folder: the tokens' move does, in "The desktop client's tokens in the keychain", which is the section to read with this one.**

1. **The choice: each system's own program, spoken to on standard input, holding the same text as the file. Nothing bundled.** All three are small and have the same shape (`Keychain.kt`), and a key that's refused or locked falls to the same one path.

   | | Chosen | What it protects from | Non-exportable? | Proven |
   |---|---|---|---|---|
   | **Linux** | The Secret Service through `secret-tool` (libsecret-tools; the `.deb` recommends it). GNOME Keyring, and KWallet since Frameworks 5.97 by its release notes | At rest: encrypted under the keyring's password, so not readable in a backup. Once unlocked, any program on the session bus can read it: CVE-2018-19358, which GNOME disputes because untrusted programs shouldn't have the session bus at all | No, nothing offers it | **Yes**, real `gnome-keyring` 46 in throwaway containers (Ubuntu 24.04, Debian 13). KWallet not tried |
   | **Mac** | The login keychain through `/usr/bin/security`, as a generic password | At rest. Its man page: "the application which creates an item is trusted to access its data without warning", and that's `security`, so any program of this user can ask `security` for it | No | **No: unproven until CI**, written from Apple's man page. Nobody has run it on a person's Mac |
   | **Windows** | DPAPI (`ProtectedData`, `CurrentUser`) through Windows' PowerShell, the sealed bytes in `device-key.dpapi` in the owner-only folder | At rest, tied to this user's login: another user or a copied disk can't undo it without that. Any program of this user can | No | **No: unproven until CI**, written from Microsoft's documents |

2. **The alternatives, per system, and why not.** From the sources themselves (JDK 21u's `src`, libsecret's `tool/secret-tool.c`, Apple's `security.1`, the libraries' own READMEs), except where marked.

   **The JDK's own stores** looked like the simple answer, and aren't:
   - **`KeychainStore` on a Mac** (`apple.security.KeychainStore`, in `java.base`). `engineGetKey` exports the key to a PKCS12 bag and hands the process the bytes on every read, so it's no less exportable than `security`. It only finds a key again as a `SecIdentity`, a key with a certificate, and the JDK has no public way to make the first certificate before the server has signed one. Its item's list of who may read it would name this app: with an ad-hoc signature that's what changes at each update, which would mean a prompt after every update (that part from memory, not tried). So: more code, more prompts, nothing more protected.
   - **`Windows-MY`** (`sun.security.mscapi.CKeyStore`). `engineSetKeyEntry` takes `RSAPrivateCrtKey` only, and anything else throws `UnsupportedOperationException`, so **Java can't put a P-256 key there**, and the protocol's key is P-256. It can *use* one, with `CPrivateKey.getEncoded()` null and `SHA256withECDSA` in `CSignature`, so one imported by `Import-PfxCertificate` would be truly non-exportable (Microsoft's page: "If this parameter is not specified, then the private key cannot be exported"). This is the only real non-exportable key on offer. It would take a self-signed certificate written by hand, a PFX holding the key on disk for a moment, and a TLS handshake through a key handle, all first run on a system nobody here has. Worth it later: LATER L125.

   **A library**:
   - **`java-keyring`** (BSD), one API over all three: brings JNA (Apache-2.0 or LGPL-2.1, with its own native library per system; not in the package today), a D-Bus stack, `jkeychain` and slf4j. Its own README says that with `jpackage`, which is what builds these, it gives "no additional security beyond ordinary user file security" on Windows, and needs a Developer ID signature to mean anything on a Mac. So it would add most of what's bundled for what these programs do already.
   - **`de.swiesend:secret-service`** over `dbus-java` (both MIT), Linux only: no need for `secret-tool` to be installed. Its README's current version is `2.0.0-alpha`, it wants its own slf4j, and it would be the one new dependency for one system. A tarball person who has no `secret-tool` gets words on Settings instead.
   - **D-Bus by hand** on the JDK's Unix sockets: nothing bundled, and a few hundred lines of wire format, authentication and prompt handling to get wrong, where `secret-tool` is a dozen.

   **Hardware:** the Secure Enclave wants a signed app with entitlements (from memory: not looked into, since there's no Apple account, LATER L119). A TPM: not looked into.

3. **The packages' own Java doesn't come into it.** This uses `ProcessBuilder`, in `java.base`. `includeAllModules` stays for what it was there for, and the alternatives above that lean on `jdk.crypto.mscapi` or `Apple` would have had them.
4. **No new dependency, so no new licence.** `secret-tool` isn't in the package. It's recommended by the `.deb`, so `apt` brings it along; a tarball's owner installs it or stays on the file.
5. **An existing install keeps its pairing.** At the first start the file's key goes to the keychain, is read back, must have the same public half and sign a random challenge that checks out against the file's. Only then does the file go. Any failure leaves the file as it was. **The file wins:** it exists only because the keychain hadn't taken the key, so a crash at any step loses nothing, and what's in it is always the newest. Deleting a file doesn't scrub the disk, and **an older backup of the home folder still holds that key**: unpair and pair again if that matters.
6. **A locked or missing keychain never stops a connection.** The key can't be had, so the app makes a new one in the file and connects with it. The token is still good, so the server issues a certificate for it, as it does for a lost one (`POST /v1/device/cert`, which replaces the old). When the keychain answers at a later start, the file's key moves over the old one. To make this hold, `DeviceCertStore.identity()` won't present a certificate for another key than the one there now (through `DeviceKeys.publicKey()`, a new default that says nothing on Android, so nothing changes there): the handshake could only fail, and with nothing presented the server asks and the hub gets a new one. The certificate's signed for each server separately, so every paired server gets there by itself.
   - **`secret-tool lookup` can't tell locked from empty, and `search` can.** With a keyring locked and its prompt not answered, `lookup` exits 1 and says nothing, as for no item at all (seen in a container). This once read as "nothing there" until `store` was refused. A token can't be made again, so since "The desktop client's tokens in the keychain" `search --all` is asked as well: it lists a locked item with no secret, and nothing where there's none.
   - **A prompt is why the first look is before the window** (`prepare`, on the startup thread, for up to 20 s). It's asked once per run: after it doesn't answer, nothing asks until the next start. What's left is pairing's first key, on the event thread, if a keyring locks after the first look and its prompt then waits: the window stalls for at most those 20 s.
7. **Settings says where the key is, in plain words,** and why when it's in the file: locked or not running, no `secret-tool`, or a keychain that didn't give it back. In amber, with what the file doesn't protect from.
8. **Never in a log.** A secret goes to a helper on standard input and never on a command line, where other users of the computer could read it. A helper's output is never logged or put in an exception. `Found` and `HelperResult` have no `toString` that holds it. The private key is given to `DebugScrub.remember`, so it's cut from every debug-log line, and with that from what `POST /v1/client-logs` can send, whatever shape a line makes of it. `KeychainPairingTest` reads every file in the app's folder, the debug log with it on included, and `scripts/test-client-package.sh` looks for the first key in its logs and in the throwaway keyring's files.
9. **Each folder has its own item** (a hash of its path), so a test copy's `HYPERNOVA_CLIENT_HOME` never sees the real client's key, or replaces it. `HYPERNOVA_CLIENT_KEYCHAIN=off` keeps a key in the file, and `:desktop:test` sets it for every test, so running them can't touch the keychain of whoever runs them.
10. **What this didn't close by itself: the bearer token.** It stayed in the owner-only settings file, and `POST /v1/device/cert` is open on the local listener to a paired device's token, for any key (`daemon/src/http.ts`), so a thief with a copy of the home folder could get a certificate of their own and pass as this computer until it was unpaired. It would have shown: the real client's certificate is dropped as the new one's made. L114 was the key. LATER L124 was the token, and it's done: the next section. Where a token is still in the file, because no keychain could take it, this still holds.

## The desktop client's two panes (2026-11-02)

The owner: "the desktop app in my mind has 3 columns of cards", then "I like the double view of agents list and session details in one. maybe that instead of 3 columns". LATER L116. So two panes, and no third column.

1. **The left pane is the list, in the phone's three groups and order. The right is the chosen session.** Choosing keeps the list: a row is the same height chosen or not, its ring and tint draw over what's there, and nothing scrolls for a click. A row only moves when its group changes, as before.
2. **Allow and Deny moved from the list to the pane, so answering takes a click more than it did.** This is rule 3 of "The desktop app": Allow only beside the whole command. A row's line is one line and can be cut, so it can't carry an Allow. What it says is masked as the card's was. The arrows make the click cheap.
3. **Nothing chooses itself.** The window opens on nothing chosen, a session that comes to need an answer doesn't take the pane, and when the chosen one goes the pane says so and waits. An Allow should never appear under the pointer for a session nobody picked. The one exception is a rewind's copy, which goes on as the session it replaced. Each server keeps its own choice for as long as the window is open, and Settings comes back to it. It isn't saved.
4. **What the pane shows is what the list already has:** its project, name and state, what it's doing or asking in full, why it's stopped (Claude Code's own line), how many more asks wait behind this one, then its folder, model, permission mode, where it runs, agent, agents at work, queue, context and times, in the phone's session sheet's words and rules. Nothing is fetched, so nothing new can fail. A question or a plan still says to answer on the phone. Below it, plainly: "The chat and the terminal aren't in this app yet. Open this session on your phone for those." Cost is left out: the list's figure is only sometimes there, and on a plan it isn't money spent. Git isn't there either, as it takes a request of its own.
5. **Narrow is under 760 dp: one pane at a time.** The list, then the session with a Back, and Back finds the list where it was. It goes by dp, so it follows the scale and the zoom: a 4K window at 2 has room to spare, and 1080p at 3 is one pane. The list is 340 to 460 dp, the pane at most 800, and the two stay together in the middle of a very wide window. The smallest window stays 520 by 420 dp.
6. **The keys work with nothing clicked first:** up and down choose as they go, Escape lets go. In one pane the arrows move a mark instead, since choosing would take the list away, and Enter opens. Rows aren't Tab stops, so Tab goes from the top bar to Deny and Allow. An arrow pressed on a pill changes the session and presses nothing. The focus sits on the screen itself (`SessionsScreen`) and comes back there when what had it goes, such as a pressed pill. `Main.kt` isn't involved. That focus is one silent stop as Tab comes round.
7. **Not done:** the chat, the terminal, and anything else from the session sheet that needs a request. A person doesn't get the list's position back after closing the window.

No delay on new Deny and Allow pills. With two asks waiting on one session, the next ask's pills come up where the last ones were, so the second click of a double-click could answer one nobody had read. A 600 ms delay was built and taken out at the owner's word (2026-11-03: "remove the 500ms delay too", "600ms I mean"), so don't add one back without asking.

## The desktop client's History (2026-11-03)

The owner: "got the desktop app up and running and connected to the k1 server ... it shows like all of them in history it looks like it doesn't actually filter out the ones that are closed in the [claude] agents terminal let's keep working on the desktop version to have [feature] parity with the Android app". The filter (`Session.onHome`) left ended sessions with no home on the desktop, so History came first. His rule stands: "history acts like the resume slash command for all".

1. **The phone's rules, not a copy of them.** What's listed, the search, the merge with the server's full text, the fold of an automation's runs and the days all run the phone's code, which moved to `:shared` whole where it was plain: `Session.inHistory`, `HistoryEntry`, `foldRuns`, `HistorySearch.rows`, and `rememberFullText`, which draws nothing. The phone's `AllHistory` calls them.
2. **The same two panes.** Sessions and History are two pills in the top bar, and History takes the left pane. Each list keeps its own choice and scroll for each server while the window is open, so going to look at History loses nothing. The arrows, Escape and one pane in a narrow window work as they do on Sessions. From the search box too: the arrows choose from there, and Escape empties it first.
3. **The search and the chips stay put over the list,** where the phone scrolls them away. The chips wrap instead of going sideways: a mouse has no sideways drag.
4. **Opening one starts nothing and fetches nothing,** until the chat came ("The chat on the desktop" 13: it now reads the transcript, starts nothing, and only writing resumes). The pane was its details, from what the list already has, and said plainly: "Reading it, and writing in it to resume it, aren't in this app yet." Reading a transcript needs the chat, which is being changed elsewhere and moves to a shared module afterwards, so no transcript view was built here.
5. **An automation's row has no runs to open** with no automation screens here. It says how many runs and Auto, and choosing it shows its newest run, with a line saying the others are on the phone.
6. **One server at a time.** The phone's All servers History waits for an All servers here.

## The desktop client's Remove from list and Rename (2026-11-03)

The rule is the owner's from "Delete takes a session off Home, History brings it back": Remove from list moves a session to History, and the transcript stays. `:shared` now holds what the menu offers (`DeleteKind`, `RestartKind`, `MenuOffer`), so both clients go by one rule and the phone's confirm keeps its words.

1. **Buttons in the pane, not a menu.** There's no long-press, and a pane has room. Rename, Stop and Remove from list come after the facts, so Tab still reaches Deny and Allow first and rule 3 of "The desktop app" isn't touched: nothing here is near an Allow.
2. **The phone's confirm and words,** for each kind: what closes, that it goes from `claude agents`, that the conversation stays in History. A terminal Hypernova doesn't hold says why it can't. Stop goes at once, as on the phone. The focus starts on Cancel, since Enter presses what has the focus here and a phone has no such stray key. Escape and a click outside are Cancel.
3. **No Rename in History, which is stricter than the phone.** The server's rename types `/rename` into the session (`daemon/src/http.ts`), and writing in an ended one resumes it: `undelete`, and a claude started. On a phone that's reached only from an opened chat's session sheet, and the phone does the same there, unchanged here. In this pane, which starts nothing, a Rename that starts a session would be a surprise. The owner may want it the other way.
4. **What goes stays on screen.** After Remove the pane keeps the session, now ended, and says it's in History: nothing chooses another, and the list's row is gone.
5. **Restart session and MCP servers aren't here,** and Stop and Restart aren't offered in History, which has nothing running.

## The desktop client's New session (2026-11-03)

For the same parity work: a folder, a prompt, the agent and the mode, in the right pane. What it remembers, the folder's choices, the agent's rule, what's sent and the refusals are `:shared`'s (`NewSessionMemory`, `ProjectPick`, `FolderPick`, `AgentLead`, `Hub.start`).

1. **Bypass isn't offered here, and the words say why.** On the phone it's never a start mode (`NewSessionMemory.START_MODES`): it's chosen each time, through the think-twice card and then the fingerprint or screen lock (`OwnerCheck`; the owner, 2026-10-18, before the fork: "Everywhere a phone can give either"). The server asks nothing more for a new session than that it isn't running as root, so that check on the client is the only one. A desktop has nothing to stand in for it: a confirm anybody at the keyboard can click would be the weaker thing the owner said no to. **This is the owner's to change,** if he wants it with some check of the desktop's own.
2. **Codex has its two modes,** read only and can edit (`AgentKind.CODEX_MODES`). `danger-full-access` and approval `never` aren't reachable from here, as on the phone. The server's own rules stay what they are.
3. **Auto keeps its think-twice card, every time, with one of the same real cases** (`res/raw/incidents.json`, which the build copies in). "Keep asking" has the focus. The story's link isn't there: the case's own two sentences are on the card instead.
4. **Skills after a prompt work as on the phone:** the box's words go as typed, lines and all, and the server makes them the skill's arguments (docs/FEATURES.md, N8). The phone's "/" list is in `ui/session/`, being changed elsewhere, so it isn't here yet.
5. **Enter starts it, Shift+Enter is a new line,** the phone's default (`EnterKeys`, there being no Typing setting here). Two Enters start one. The arrows stay in the box while the form is up.
6. **A session started is the one thing that chooses itself,** since someone just asked for it and waited: the form goes and the pane shows it. If the form was put away while it started, nothing moves and it's only in the list. This is the one further exception to "Nothing chooses itself". The words typed stay for next time, as on the phone, through Cancel, Escape, or choosing a row.
7. **The default model and effort, said on the form.** No pickers yet. A subscription at its limit starts on the provider that can take it and says so, as on the phone, since that one may bill.
8. **Not here:** attachments, the "/" list, dictation (none on this app), the model and effort pickers, All servers.
9. **The top bar's lines go by the window's width alone.** With New session and History it no longer fits beside a long link word at 900 dp, and as it wrapped when the chip grew to "Reconnecting…", the panes moved under the pointer as the link changed, Allow with them. A test caught a click landing where Allow had just been. Now it's one line from 920 dp, two under that, and a long server's name gives way. The offline card still moves them when it comes: that's a stale list, and it was already so.

## New sessions start in, per server and agent (owner, 2026-11-03)

**Replaced by "One starting mode, the agent's own", below:** where it lives (point 2), the two rows (3), its row (8) and the move of the old value (6). What each agent offers (1), and the sheet following agent and server (7), stand.

The owner: "for the settings new session starts in this doesn't make sense as a global configuration anymore on the phone it should be a per server per provider configuration shouldn't it because [Claude] code and codex have different settings for these so go ahead and move this". This replaces where the older "New sessions start in" section kept it and chose it, what that section says the sheet opens on, and "Settings in sub pages", point 1, where it says New sessions stays on the tab. Bypass's rules don't change.

1. **What each agent offers,** from what really starts them. **Claude Code:** Ask, Edits, Plan, Auto (`default`, `acceptEdits`, `plan`, `auto`). **Codex:** Read only, Can edit (`read-only`, `workspace-write`): `daemon/src/codex/sessions.ts` starts every phone thread with approval `on-request`, so there's no second thing to pair it with, and asking isn't offered. Auto goes through the think-twice card as it's chosen. Can edit asks nothing here, as the sheet's own Can edit doesn't: this only says what the sheet opens on.
2. **Where it lives: the daemon's settings on that server,** `settings.startModes`. Weighed:
   - **The agent's own file** (`permissions.defaultMode`, `sandbox_mode`). Both are already on the fixed list, and it's one less setting. But a terminal's `claude` would follow it, which is more than he asked for, and moving his old value would mean writing Auto into `~/.claude/settings.json` on every server unasked, where "Loosening asks" says a confirm and a fingerprint, per server. A file that's a link can't be written at all. And the agents write these keys themselves, and the file can hold `dontAsk` or bypass, so the sheet would be reading something it doesn't own. Not this.
   - **The daemon's settings.** Simple, one value per server and agent, reaching the snapshot's `claude` and `codex` as `loginContinue` does, so the phone and the desktop read the one value with no second copy and no second parser. **This.**
   - **The phone's prefs, keyed by server and agent.** No protocol, but the desktop wouldn't share it, which is the copy he asked not to have.
3. **So there are two rows that sound alike, and the words separate them.** "New sessions start in" is this; "Starting permission mode" is the file's, now said to be what a session started in a terminal begins in. The same for Codex's Sandbox, whose line already says ones from this app choose their own.
4. **Nothing can widen.** The server saves only an agent's own modes and refuses the rest (400 `bad_mode`, nothing in that body saved). It reads back only those too, so a stale or hand-edited settings file is Ask or Read only rather than what it says. Each client checks again as it reads (`NewSessionMemory.startsIn`), so another agent's word can't cross either. `POST /v1/sessions` checks what it's sent as before, and doesn't use this. Bypass is still chosen each time in the sheet, behind its fingerprint, and goes with that server's sheet: a pick there doesn't come along to another server's.
5. **An older server** sends no `startMode`. For Claude Code the sheet and the form open on the old setting if that server is still owed it (point 6), else Ask; for Codex on that device's last mode. Each is only its own agent's. The row says "needs updating" with nothing to choose, and nothing is sent. With Settings' section gone, the old value can't be changed on the phone any more until that server is updated.
6. **The old value moves once, to Claude Code only, and only to the servers paired when the phone first runs this.** A brand-new server shouldn't quietly start sessions in Auto. `Core.init` writes the list once, as one prefs key beside the old value (`newSession.startModeOwed`, `NewSessionMemory.noteStartModeServers`). Nothing adds to it after that, so a server paired later has nothing saved: Ask on Claude Code, older or not. `LiveHub` moves it as each listed server's snapshot says it can hold it, with `moveStartMode`, which only takes where the server has nothing, so a value chosen meanwhile, or from another phone, stays. So an older one on the list takes it after its own update. A failure tries at the next snapshot. A server forgotten leaves the list at the next start. **When the list is empty, the old value and the list are deleted,** so nothing is left to read and later starts do nothing. Ask (what unset means anyway), Bypass and Codex's words aren't moved and are deleted at the first start. Codex gets nothing from it. **Codex's last mode isn't moved:** it wasn't a setting, so a server with nothing set opens Codex on Read only, narrower than the last one used, until Can edit is chosen on its row. Forgetting a listed server and pairing it again gets it no second time if it keeps its id; with a new id it's a later server.
7. **The sheet, the form and the switch sheet open on it, and follow.** What's shown is the session's own pick if there is one, else that server's value for the agent on screen, so changing agent shows that agent's, a late snapshot or another client's change shows through, and a pick changes nothing kept. With All servers the sheet is the picked server's already. On the desktop, as on the phone, opening in Auto shows no card: it was chosen once, on the row. Picking Auto in the form still asks.
8. **The row is on each agent's Settings on the server's page** (`ui/settings/StartModeRow.kt`), above what's read from the file, so it's there whatever state the file is in. The Settings tab no longer has New sessions. There's no `hypernova` command or `/local/settings` key for it, and the desktop has no row: it only reads the value. **Not run on a real phone or server:** the tests are real routes in the daemon and a real hub against a fake, as elsewhere.

## Updating Claude Code and Codex (owner, 2026-11-02)

The owner: "also add ability to check and update Claude code and codex". Agents & providers › an agent's Settings › Version: what's installed, Check for updates, Update. One server at a time, nothing on the session's chat screen, nothing automatic. `daemon/src/agent-update.ts`; `docs/PROTOCOL.md`, "Updating an agent". Checked on 2026-11-02 against Claude Code 2.1.316, Codex 0.164.0, their binaries and `code.claude.com/docs/en/setup`. **No real update ran.** Measurements used copies in a throwaway home with stand-in `npm`, `curl` and `brew`, and proxies pointing nowhere.

1. **Three ways, and the one built.**
   - **The program's own updater, its result read back (built).** A fixed `claude update` or `codex update`, its output to a file, then `--version`. The vendor keeps deciding what each install needs, and this keeps working when that changes. It can't pick a version, and can't stop Codex at a ceiling.
   - **The daemon as installer:** `npm install -g …@<version>`, or Anthropic's signed manifest and its checksums. That gives version choice and a ceiling. It's a second installer to keep correct for every kind, it steps around Claude Code's lock and its own cleanup of old versions, and it puts a version string on a command line.
   - **A shared terminal with the command typed in.** Least code, and the person sees everything. It has no check, no read-back and no "can't update here", the result is a scrollback to read, and it would run with no fingerprint unless one were added.
2. **The updater's words and exit code prove nothing, so the version is read back.** Measured: `claude update` printed "Successfully updated from 2.1.316 to version 2.1.999" and exited 0 when a stand-in `npm` did nothing. It exits 0 when Homebrew manages it, when updates are off, and, from its code, when another Claude holds its lock. `codex update` printed "Update ran successfully!" when the installer it piped was empty. So `updated` means the version moved, and `unchanged` says it didn't.
3. **What each kind does, measured.** `claude doctor` runs without a terminal and says `Running: native|npm-global|package-manager (…)`, with `Package manager:` beside it. Its update:
   - Native: it reads `downloads.claude.ai/claude-code-releases/<channel>`, takes a lock, downloads and moves the link (from its code). Offline it says "Failed to fetch version…" and exits 1 (measured).
   - npm: `npm view @anthropic-ai/claude-code@latest version --prefer-online`, then `npm install -g @anthropic-ai/claude-code@<version>`, with whichever `npm` is on `PATH`. So the program's own folder goes first on `PATH`: on nvm that's the right Node's. Not measured with a service's real `PATH`.
   - Homebrew: prints `brew upgrade claude-code`, updates nothing, exits 0. **So the phone shows the command rather than run `brew`**, keeping to "only the program's own updater". Claude Code does have `CLAUDE_CODE_PACKAGE_MANAGER_AUTO_UPDATE` for this; it's the owner's to turn on and wasn't run.
   - apt, dnf, apk: from its docs and its code, which only prints. Not run: no such install here.

   Codex's `doctor --json` says `update action`: measured `npm install -g @openai/codex` on the wrapper, `standalone installer` for a copy laid out under `packages/standalone`, and `manual or unknown` for a bare binary and for one under a Linux Caskroom. Its update then ran `npm install -g @openai/codex`, `sh -c 'curl -fsSL https://chatgpt.com/codex/install.sh | CODEX_NON_INTERACTIVE=1 sh'`, or exited 1 with its guide's address. `brew upgrade --cask codex`, `bun`, `pnpm` and `vp` are only words in the binary: run on none. A Mac's Homebrew wasn't run.
4. **Where "latest" comes from.** Codex's doctor asks by itself (it answered 0.166.0 on npm, and its probe is GitHub's for a bare binary), so the daemon calls nothing for Codex. Claude Code has no dry run, and its doctor doesn't say, so the daemon fetches the same file `claude update` reads. It's one address for every kind, so an npm or package-manager install may hear of a version a little before it's there: its docs call that a known issue, and the read-back says what really happened. The channel is the doctor's line, or the Homebrew cask's name. **A check runs on a tap and is kept 5 minutes.** Opening the page only runs `--version`, following "What opening a list may start": `claude doctor` reads settings, and the server's outside calls should be somebody's choice. So no card says an update is waiting until someone looks: a real tradeoff, and a periodic check could be added.
5. **Running sessions: nothing is killed. Each measured on real binaries with no account, so no model turn ran.**
   - **An interactive Claude Code, and real holders (`term/holder.ts`) over Claude Code and Codex:** with the program's file deleted under them, each process lived on, and `/help` and `/doctor` still answered, which load code from the file. On tmpfs. This is what npm's in-place update does; a native one doesn't even touch the running file.
   - **`claude agents` jobs:** with a job running on 2.1.314, the launcher moved to 2.1.316. Within a minute the background service logged `shutting down (cause=upgrade…)`, restarted on 2.1.316 and `adopted=1`. The job kept its pid and its old version. Deleting 2.1.314 outright didn't touch it either. Home's existing mark and Respawn take it from there.
   - **Codex's app server:** `codex app-server daemon start` copies Codex to `<CODEX_HOME>/packages/app-server-daemon/releases/<version>` and runs from there, with an update loop of its own, so npm's update can't touch its file. With the npm package's binary really replaced, by a stand-in, `codex update` left the server's pid alone. So after an update **the app server stays on the old version until it restarts,** the result says so, and Hypernova still never restarts it. `codex app-server daemon update` is the command that says it "may interrupt running work", and it did restart the process; the daemon doesn't run it. The binary also holds "Updating the local background server…", which didn't run from `codex update` here: it may be a terminal's `/update`, so **a real version change could behave differently.** A new `codex` opening against an older app server is unproven too, as no second version was on hand.
   - **A network disk:** Claude Code's docs warn that a running session reads its file as it works, and that npm's in-place update can crash sessions on another machine. statfs finds one and the confirm says so. It isn't refused, and it wasn't tried on one.
6. **The fingerprint as for a plugin:** a confirm saying what changes and what happens to what's running, then `OwnerCheck`, then `confirmRun`, which the server requires. A check needs none. The update needs a check first, so the confirm isn't empty.
7. **Which version counts.** `CODEX_MIN` stays the floor, and below it neither `doctor` nor `update` runs, as 0.39.0 reads them as a prompt. **The new `CODEX_CHECKED`, 0.164.0, the newest actually run against these routes:** an update past it says so on the confirm, and isn't refused, since Codex has no ceiling anywhere else and the handshake still tells. A person could refuse at that point, and **whether it should be a hard stop is the owner's call.** Raise the number when a version is checked. **The Agent SDK:** every use passes `pathToClaudeCodeExecutable` with the `claude` the daemon finds, so its bundled binary isn't used, and SDK 0.3.316 (built for 2.1.316) already meets whatever Claude Code's own background updates bring. An update from the phone adds no new risk there, so it says nothing. It wasn't tested against a newer `claude`.
8. **Two installs.** The daemon updates the one it runs: the first of `CLAUDE_BIN` and its usual places for Claude Code, the newest it finds for Codex. Another stays as it was, and `claude update` prints a warning naming both. In the throwaway home, after an npm-kind update there, the native launcher at `~/.local/bin/claude` was gone. It wasn't traced, and `findClaude` prefers the native one, so that path needs an odd setup.
9. **Not done.** A container's install would be lost when it's recreated, and nothing says so here.

## The desktop client's tokens in the keychain (2026-11-03)

LATER L124. A paired device's token can get a certificate for any key, so with the key in the keychain and the token in a file, a copy of the home folder could still pass as this computer. **After this, a copy of the client's folder alone holds no working token where a keychain is working.** That's all it claims. Read rule 7 before saying more.

1. **What the client keeps that authenticates anything, and where it is now.**

   | What | Was | Is | Why |
   |---|---|---|---|
   | Each paired server's token, `servers[].token` in `prefs/hypernova.json` | The settings file | **Its own keychain item, one per server.** The entry in the file says `tokenInKeychain` | It's the bearer credential, and it can get a certificate for any key |
   | The single pairing's `token` key (a phone's, from before the list; `ServerBook` still writes it for the server with id `0`) | The settings file | The same item as that server's, and never written to the disk while the list has it | A second copy of the same token. A desktop folder shouldn't have one, and nothing proves none does |
   | The device key | `device-key.json` | The keychain, already (L114) | |
   | The certificate and the CA, `prefs/hypernova.cert[.<id>].json` | The settings folder | **Stayed** | Not secret: a server shows them to anyone, and they're no use without the key |
   | The pairing code | Only in memory (`Shell.link`, `PairLink`), gone once spent | **Stayed in memory**, never on the disk | It works once and lasts 10 minutes. `Pairing` and `PairLink` no longer print what they hold |
   | `installId`, `deviceId`, `macId`, the listener's fingerprint | The settings file | **Stayed** | They name things, and prove nothing without a token or a code |
   | An automation's webhook token | Only in memory, on a phone: a desktop has no automation screens | Not persisted | |

2. **One item per server, not one item holding all of them.** Forget takes exactly one item, a failed write can't touch another server's, and nothing grows with the list. The cost is a helper run per server at each start: nothing to speak of on Linux, and a PowerShell start per server on Windows (not measured, as it hasn't run there). The item's name is a hash of the folder's path and the server's id (`Keychains.accountOf`), so a test copy never touches a real one, and an id from the settings file can't become a word of a command. On Windows the sealed files are in the folder, named by a hash of the id alone, so they move with it.
3. **The data layer doesn't know, so Android doesn't change.** `ServerBook` keeps writing its list through `Prefs`, as on a phone. `DesktopTokens` stands between that file's memory and its disk: `prepare` puts tokens in what the app reads, `seal` takes them out of what's written, on the thread that writes settings. So the window never waits on a helper, whatever `Core` saves on the event thread, and every save after the first is no helper at all. Considered and not done: a token seam in `:shared`, which would change a phone's code for a desktop's problem. `:shared` got two small things: `Core.restored`, which no phone calls, and `toString` on `Pairing` and `PairLink`, which printed a token and a code.
4. **The move is the key's** ("key in the keychain", 5). Written, read back, the same text, and only then is the file written without it. Any failure leaves the file as it was. **A plain token in the file wins:** it's only there because the keychain hadn't taken it, so it's the newest, and a new pairing made while it was locked goes over the old item when it's back. A crash at any step loses nothing. A half-written settings file left beside it goes with the move. **A new pairing's token never touches the disk** where a keychain takes it.
5. **What happens when the keychain holds the token and is locked at the start. This is where a token isn't a key: it can't be made again.** The choice:
   - **The server waits, and says so.** The window has "Waiting for your keychain": what's wrong, Try again, and that nothing is lost. It's the whole window if there's nothing else to show, and above the rest if there is. **It's never the pairing field,** which would read as being unpaired.
   - **The other servers carry on.** `Core` isn't given a server it has no token for, so no hub dials with nothing, and a token in the file still connects. So does a new pairing, on the file, with a new key.
   - **Nothing is discarded or written over.** The entry stays on the disk exactly as it is whatever else is saved meanwhile, its item is never written, and Forget isn't implied by a save. `DesktopTokens.withheld` is what holds that.
   - **Try again** asks the keychain, brings the server back with no restart, in its place in the list, and moves whatever's in the file across, the key too. It only asks when someone clicks: asking on a timer would put a password prompt up again and again. A start with it unlocked does the same with no click.
   - **A keychain that locks while the app runs changes nothing.** The tokens are in memory by then, and only a start asks for them.
   - **Only the owner ends it.** "Forget <server>" is there for a keychain that's truly gone. It takes the entry and the certificate, and the item when the keychain next answers (`tokensToRemove`, in the settings). Pairing the same computer again does the same, as the server has replaced that device anyway.
   - **Not chosen:** dropping to the pairing field (that's the forced re-pair); keeping a plain copy "for when it's locked" (that's the file again, and the whole point gone); holding back the whole window until it answers (one locked item stops a server whose token is in the file); treating "not there" as lost (a keychain that can't tell would cost a good pairing).
6. **"Not there" is said in words that don't assume.** `secret-tool search --all` tells locked from empty (key section, 6), by gnome-keyring 46 in a container, and `KeychainRead.Missing` is only said after that. **KWallet isn't tried:** if it answers differently, a locked one reads as "no token here", and those words still say to try unlocking it, and Try again stays. A folder that moved, or a home folder restored at another path, looks like this too: **its item's name came from the old path, so it pairs again** (on Linux and a Mac). That's the price of each folder keeping its own.
7. **What this protects, and what it doesn't.**
   - **It does protect** a copy of the client's folder taken alone: a backup, a sync, a folder handed to something, a home folder on a disk that isn't encrypted. Run for real: a copied folder, beside the same keyring, connects to nothing.
   - **Any program running as the user can still ask for the token, on Linux and a Mac, once the keychain is unlocked.** The Secret Service gives it to any program on the session bus (CVE-2018-19358, disputed), and the Mac's item trusts `security`, which any program can run. On Windows any program of this user can undo DPAPI. This doesn't stop malware running as you, and nothing here could.
   - **The token is in this process's memory while it runs.** So is the key.
   - **A copy of the whole login isn't closed.** A disk with the keyring file and the password for it (or the login, for DPAPI) has all of it. The keyring's file is encrypted with the login password, which is only as strong as that password. On Windows a copy that also has the user's profile and their password can undo the seal.
   - **On Windows, same login, the sealed files in a copied folder still open:** there's nothing to tell a copy from the original. What DPAPI stops is another user, or another computer without that login.
   - **Older copies aren't reached.** A backup from before the move still holds the plain token, and so can the disk's free space. Unpair and pair again if that matters. A settings file kept aside as `.corrupt` isn't rewritten either.
   - **Where it fell back to the file, none of this holds,** and Settings says so in amber until it moves.
   - **The server isn't changed.** A token still gets a certificate for any key; it's the token that's harder to take now.
8. **Going back to an older client after the move means pairing again.** An older one finds an entry with no token, drops it and opens on the pairing field, and the item stays in the keychain until something removes it by hand. Not worth more: the client has no updates of its own that would ever take it back.
9. **Size.** A token is `randomToken(32)`, tens of bytes. On Linux `secret-tool store` takes it on standard input: 4 KB came back whole in a container, and **at 8,192 bytes it cuts the rest and still exits 0**, saying "password is too long" on standard error. On a Mac it's hex in one command line of `security -i`, about 300 bytes for a real token. The line's limit there is remembered as 4,096 bytes, from memory, not checked. On Windows it's base64 on standard input. No limit needs checking at the time, as a token that doesn't fit doesn't come back whole, and then it stays in the file.
10. **Never logged, and on no command line.** The same rules as the key (key section, 8): a secret goes to a helper on standard input, nothing a helper says is logged, and each token is given to `DebugScrub.remember` as it's read, so it's cut from every debug-log line and with that from `POST /v1/client-logs`. The tests read every file of the folder with the debug log on.
11. **Proven and not.** Linux: the real package against a real `gnome-keyring` in throwaway containers, the locked case with the password given while the app runs. A container has no display for the keyring's own prompt, so **nobody has yet seen that prompt come up for this on a real desktop**, GNOME's or KDE's. **A Mac and Windows are unproven until CI:** the `security` and PowerShell lines are checked against stand-ins, which proves what's sent and nothing about what they do with it. KWallet isn't tried.

## Scan in the app (2026-11-03)

The owner: "when setting up a new server there's a Code but I don't need that code ... there's the URL that shown which I can copy paste but then there's the QR code which is just the URL ... right now I have to copy and paste the entire URL but it should be automatic where I scan the QR code ... and it opens up and authenticates". "the URL showing will still be normal URL just in case you're just copying and pasting it into the desktop ... the QR code will always be for a phone". "I want the setup to be very easy on the phone so one click if possible".

1. **A Scan button in the app is the main way to pair.** First-run steps and Add a server both have it, fixed above the navigation bar so it's on screen however the steps scroll. Tap Scan, the camera opens, the code is read with no other tap, and pairing starts down the path a pasted link takes. It needs no confirm, as the person started it, and the result screen names the server added. A code that isn't a pairing link leaves the camera for the pairing screen's existing "That link didn't work", whose Back returns to Scan. Paste stays as the fallback.
2. **The QR code still holds the server's own page, unchanged.** Why it isn't simply an app link: the notes of 2026-10-18 say cameras and Google Lens don't open `hypernova://` from a QR code. That hasn't been tried on the owner's phone since, and he may try it later (docs/LATER.md, L126). So a phone's own camera keeps working as it did, and changing this later is one line, as Scan reads either kind.
3. **The camera is asked for on the tap and nowhere else.** Refused: it says so, Paste comes down beside Scan, and nothing asks again until another tap. `android.permission.CAMERA` is in the manifest with `android.hardware.camera` and `.autofocus` not required (`aapt2 dump badging`: both "not required"), so a phone with no camera installs, and shows only Paste. CameraX stops with the screen: the scanner's composable leaving is what unbinds it. If the camera won't start, it says so and offers Paste.
4. **The scanner: ZXing's core with CameraX.** The project's rule is no cloud and nothing public, and the APK is sideloaded, so the questions were what each sends anywhere and whether it needs Google Play services.

   | | What it sends anywhere | Needs Play services on the phone | Licence | APK size |
   |---|---|---|---|---|
   | **ZXing core 3.5.4 + CameraX 1.6.2 (chosen)** | Nothing found. ZXing's POM has no runtime dependencies, and its only `java.net` use is `URLDecoder`, in a class this doesn't use. CameraX's POMs bring no Google Play, Firebase or transport library, the release APK's dependency list has none, and the merged manifest adds only CameraX's own disabled metadata service. Read from the artifacts, not watched on a network. | No | Apache-2.0 (POMs, and ZXing's README). ZXing's NOTICE is copied into our notices. | **Measured +1.29 MB**: 8.87 to 10.16 MB, release build with R8 |
   | ML Kit's bundled model, `com.google.mlkit:barcode-scanning:17.3.0` | Images stay on the phone, but Google's terms say "The ML Kit APIs also send metrics about the performance and utilization of the APIs in your app to Google", and its data disclosure lists device information, latency and API configuration, without saying it can be turned off. Its `common` POM brings `transport-backend-cct` and `firebase-components`. **Fails the rule.** | Not for the model, which is in the APK. Its POM still brings `play-services-base`. | ML Kit Terms of Service, not open source | Docs say about 2.4 MB. Its AAR holds a native library per processor (3.2 to 6.1 MB each, 20 MB in all) and this APK carries all four, so likely far more. Not built here. |
   | Google's code scanner, `play-services-code-scanner:16.1.0` | Docs: "All image processing occurs on the device and Google doesn't store the results or image data". The same disclosure page lists the same metrics for it. **Fails the rule.** | **Yes**, "delegating the task of scanning the code to Google Play services", and it downloads its module the first time. Wouldn't work on a phone without them, which a sideloaded APK can't rule out. | Google's terms, closed | About 0.3 MB for the AAR, plus its dependencies. No camera permission needed, its one real advantage. |

   ZXing's README says the project is in maintenance mode. That's fine for a decoder of a fixed standard, with the code all on the phone; it's the reason to swap it if a QR bug ever needs fixing upstream. Sources, 2026-11-03: developers.google.com/ml-kit (vision/barcode-scanning/android, vision/barcode-scanning/code-scanner, android-data-disclosure, terms), developer.android.com/jetpack/androidx/releases/camera, github.com/zxing/zxing, and the POMs and AARs from Maven Central and Google's Maven.
5. **Proven against what `hypernova pair` draws, and what wasn't.** `protocol/pair-qr.json` holds the daemon's own half-block lines, held to its encoder by `linux-cli.test.ts` then (now `test/cli/qr.test.ts`). `QrFramesTest` turns them into camera-like frames and reads them with the same `QrFrames` the camera's frames go through. What that found:
   - **A single dead-straight frame can miss a perfect code.** 3 of 60 sample links failed ZXing's detector with every module exact, though all 60 read in its pure-barcode mode, so the daemon's encoder is right. With a little turn and blur each read on most frames (57% to 100% a frame in 30 random poses), and never as anything wrong. A hand never holds still, so the test asks for several frames, not one.
   - **Light-on-dark reads too.** A pipe or a log has no colours of its own, so it tries inverted as well.
   - **Stripes from a terminal's line spacing break detection,** at 1.1 spacing in every pose. Each third frame is also tried with the rows closed up, which reads the usual link near straight, at 1.1 and 1.2 spacing. The longest sample, with four addresses, at those spacings still doesn't read reliably: Paste is there for that.
   - **On an emulator, the release build read one and paired, through CameraX itself.** Android 16's `hn-demo`, the demo server, and `-camera-back imagefile:` with a code the daemon's encoder drew: from a fresh install, Scan, Android's question, Allow, and "Paired with atlas." with the camera closed after. Its image camera crops oddly and leaves about 3 pixels a module, so a small code was needed, and on it the viewfinder stays black though frames reach the decoder; on the emulator's other, fake camera the viewfinder shows. That's the emulator's, as far as can be told, and only a phone can say.
   - **No real phone's camera has read a real screen yet.** Focus, glare, moire and a shaking hand are all unproven; the owner's checklist has it, `mac-pair-code`.
6. **A link from outside the app asks first (a security fix).** `HubViewModel.handleLink` paired at once, so any web page or app that opened a `hypernova://pair` link added a server with nothing asked. `MainActivity` now calls `offerLink`, which shows one screen, **Add this server?**, with the link's name and every address the code would go to, and pairs only on that tap. Words matter here: `n`, `u` and `lan` are the link's own claims, so the screen calls them that and says Hypernova can't check them. docs/SECURITY-MODEL.md, section 6, has the details:
   - **Every address, not the first.** A link can name a friendly listener nobody answers on and send the code to `u` next.
   - **Add waits 600 ms after a link arrives,** so a tap meant for what was on screen doesn't land on it. A newer link takes the place of the one on screen, as a rescan with a fresh code should, and resets the wait.
   - **Extras choose nothing.** An `intent://` link can carry `S.server=<id>`, which would have switched the server on screen.
   - **A link it can't read says so only if nothing else is on,** so a junk link can't cover a pairing under way.
   - **It stays over the screen rather than replacing it,** so Cancel leaves a chat's draft and place as they were. With nothing paired it takes the steps' place, so no camera runs behind it.
7. **A pairing no longer replaces a server on its word alone.** This was the hole left after the tap: an answer can say any `mac.id` and name, and `Servers.withPairing` took the place of whichever paired server matched, dropping its token. Now it must also have answered over the listener pinned to that server's stored fingerprint, or at that server's very base URL (`Servers.takesPlaceOf`). Otherwise it's added beside it. A fingerprint in the link alone proves nothing, as the link can carry the real server's and be answered elsewhere, so `Pairer.pair` says where it was pinned (`Pairing.pinnedAt`, never stored).
   - **What this costs:** the same server paired again whose certificate changed, or that was paired before there were fingerprints, comes up as a second entry, and the old one is Forgotten by hand. A `--purge` reinstall already did that, with its new id. A moved address, the usual case, is proven and replaces as before.
   - **A new server doesn't take a paired one's base URL** (the routes go by it: `ActiveRoutes`): it takes the address that answered.
   - **Not closed:** a server that answers, pinned to its own certificate, at the very address a paired server's base URL names (it took over that address) still shares that base, and so its route. Making the routes go by id instead is a bigger change. `DesktopTokens.replaceWithheld` also still goes by `sameComputer` alone, so on the desktop, with the keychain locked, a pairing claiming a waiting server's id drops that server's token. The desktop only pairs from a pasted link, and was left as it is.
8. **`hypernova pair` says Scan first.** The `Code:` line is gone. Nothing asked for it: no screen takes a typed code, and neither `daemon/test`, `docs/` nor `scripts/` read that line. The code is still in the link, and `code` stays in the `/local/pair/start` reply as asked: `daemon/test/lan.test.ts` reads it from `startPairing`, and nothing in the product does. The https link stays under the QR code for pasting on a desktop, and the desktop client doesn't change.

## The client in one line (owner, 2026-11-03)

The owner: "for the release there should also be a simple [Bash] script that I can run to install the client so there's a server Bash like get server and then a client get client or I could just run a curl on a URL and pipe it to bash".

1. **`scripts/get-client.sh`, at `https://ljmerza.github.io/Hypernova/get-client.sh`.** On each system: a `.deb` through `apt` with sudo, on Linux with `apt`; the tarball under the home on Linux x86_64 without it, or with `--tarball`; the `.dmg`'s app on a Mac; on Git Bash the `.msi`'s address. Linux on arm64 without `apt` has no package, and it says so. The whole script is functions with the call on its last line, so a connection dropped halfway through runs nothing. `test-get-client.sh` cuts it at bytes all the way along and checks.
2. **`get-server.sh` is a second address for `get.sh`**, the same file, from `pages.yml`. `get.sh` stays for good, and existing docs keep it, as installs out there use it. Only README's short version mentions the pair.
3. **The tarball goes in `~/.local/share/hypernova-client-app`, not `~/.local/share/hypernova-client`.** That second one is where the client keeps its key and pairing (`DataFolder`, `DesktopStorage.kt`), so an install replacing it would lose them. A test holds this.
4. **Each install of the tarball is a new folder, and a link, `current`, moves to it in one step,** with `mv -T`. At any moment there's a whole copy to open. A folder only goes once nothing running comes from it (`/proc/*/exe`), so an open copy isn't pulled from under itself. On a Mac the old `.app` is moved aside and the new one moved in, on one disk. Stopped between those two, it puts the old one back.
5. **Nothing is installed unchecked.** `SHA256SUMS` missing, not listing the file, or not matching all stop it. `android-release.yml` publishes in stages, so this happens for real: on 2026-11-03 the run asked at the moment v0.26.0 had its `.deb`s and no `SHA256SUMS`, and that was the answer. The sums come from the same place as the file, so they catch a bad download, not a tampered release: nothing here is signed.
6. **The `.deb` is downloaded in a folder under `/tmp` opened to all to read**, and not `$TMPDIR`, as `apt` reads a local file as its own user, `_apt`. Given a file it can't read, it says "Download is performed unsandboxed as root" and carries on. Run with a umask of 077 and a private `TMPDIR`, no such line.
7. **What a file fetched with `curl` carries, on a Mac: no quarantine flag.** The sources:
   - Apple's Information Property List Key Reference, `LSFileQuarantineEnabled`: `false` is "(Default) Files created by this app are not quarantined by default."
   - Howard Oakley, "Who decides to quarantine files?" (eclecticlight.co, 2025-12-08, on macOS 26 Tahoe): "The default rule for apps that don't run in a sandbox ... is that all new files they create don't have a quarantine xattr attached to them", and of `curl`, "It's simple to demonstrate that the download then doesn't have any quarantine xattr attached to it". "One notable exemption is the command tool `curl`, which is also used by malware to escape quarantine."
   - Oakley, "Launching apps in Sonoma 14.6.1: Full security" (2024-08-27), an ad-hoc signed app with no flag: "Gatekeeper assessment continues, with an XProtect scan", then "Launch then proceeds", with the first-launch prompt described only for quarantined apps.
   - Apple's Platform Security guide, "Gatekeeper and runtime protection": "all software in macOS is checked for known malicious content the first time it's opened".

   So we don't expect "Apple could not verify" after this script, and the script says that, says nobody has seen it on a person's Mac, and points at the steps if it's wrong. **Apple doesn't state any of this for `curl` by name**, and the launch itself was read about on macOS 14, not 26. The `.dmg` keeps no flag to pass on to what's copied from it. The script doesn't run `xattr` or `spctl`, or change a setting: it has nothing to strip, and wouldn't. `test-client-package.sh --get-client` looks at a file from a real `curl` on the Mac runners, so a macOS that changes this turns the run red.
8. **On Windows it prints the `.msi`'s address, not `msiexec`.** Windows asks to allow it and warns as it's unsigned, and the person should be looking at that, not a script that can't see it, and nothing here could try it. There's no PowerShell one-liner: what finds the latest release's file isn't small, and it would be one more unproven thing. WSL is treated as Linux, with a plain note first.
9. **A test-only way in:** `HYPERNOVA_CLIENT_DIR` takes the files and a `SHA256SUMS` from a folder, so CI can prove the script on a package no release has yet, by the same check. `HYPERNOVA_CLIENT_APPLICATIONS` stands in for `/Applications`, so the stand-in tests stay out of a real one on a Mac runner.
10. **In CI, after the package is attached.** A fault in this script turns the run red and costs no file.
11. **Proven and not.** Linux: piped as a person does against the real v0.25.0 files in Ubuntu 24.04, Debian 13 and Fedora containers, and `test-client-package.sh --get-client` (window, pairing, mutual TLS, through the tarball's link too) on the real v0.26.0 `.deb` and tarball in the first two. That took v0.26.0 as the probe has to come from the same commit as the package. **A Mac and Git Bash are unproven until CI:** stand-ins prove what it decides, and nothing about `hdiutil`, `ditto`, `pgrep` or Windows. Nobody has run it on their own Mac.

## Commands only from the app itself (2026-11-03)

A security fix, from a read of `MainActivity` that was reported unverified and then checked. `MainActivity` is exported, as the launcher and pairing links need, and `handle` obeyed any intent: any app could switch the server on screen, open a session, start the update or press "+2 h" with no pairing link. All of it was run from a separate, ordinary APK on Android 16's `hn-demo` before the fix, and refused or ignored after it.

1. **What was real, and what wasn't.** docs/SECURITY-MODEL.md, "Commands from outside the app", has the list. In short: the report was right about the door and overstated what's behind it. **"+2 h" went to the server with nothing asked** (`POST /v1/mac/awake` seen by the demo server; only a Mac has Backpack, and a Linux server answers that it's unavailable). **The update started** (`Idle -> NeedsPermission` in the log), but Android's own "Update this app?" and its signature check still stood, so "no question asked" holds for the download and not the install. **Switching server and opening a session needed an id** no other app can read, except `0` on an old install. No path through it answers an approval, sends text or reads anything back.
2. **A non-exported alias of `MainActivity` is the way in for commands.** The manifest's `.AppCommands`. The app's notifications, widget and shortcuts name it (`MainActivity.command`), `handle` checks the intent's component (`MainActivity.isCommand`), and from any other way in only a pairing link does anything. The choice, Android 10 up:

   | | Holds against another app? | Notifications and widgets already out | Cost |
   |---|---|---|---|
   | **`activity-alias`, `exported="false"` (chosen)** | Yes: Android refuses to start it for another app (a `SecurityException`, seen from an ordinary APK and from the shell), and nothing else can put that component on an intent | Fall through to opening the app | One manifest entry and one `if`. No hop, no window, the same `singleTask` activity |
   | A separate non-exported activity that forwards to `MainActivity` | Not on its own. What it forwards goes to the same exported activity, which still can't tell it from a stranger's, so it also needs state in the process or a secret | The same | An extra activity, a hop for every tap, and a second mechanism |
   | A secret per install, as an extra | Yes while it stays secret | Hold no secret, so the same | `shortcuts.xml` can't hold one, so static shortcuts would have to be dropped or exempted. It would have to be stored, and sits in every `PendingIntent` and shortcut. One leak is permanent until it's rotated, which breaks those |
   | Asking who sent it (`getLaunchedFromUid`, `getCallingPackage`, `getReferrer`) | No, on Android 10 | -- | `getLaunchedFromUid` is API 34 (`api-versions.xml`). `getCallingPackage` is null for a plain `startActivity`. A referrer is the caller's to set |
   | `android:intentMatchingFlags="enforceIntentFilter"` on `MainActivity` | Partly, on Android 16 only | -- | Doesn't stop an extra on the launcher's own action |
   | Moving the launcher to an exported alias, and making `MainActivity` itself not exported | Yes | The same | The launcher's component changes, which is what pinned icons go by. The same `if` is still needed for the alias, so nothing's gained |

   Why it holds on Android 10, from reading, as there's no Android 10 image here: `activity-alias` and its `exported` are API 1, and "If "false", the target activity can be launched through the alias only by components of the same application as the alias or applications with the same user ID" (developer.android.com, activity-alias). `ActivityRecord` in `android10-release` keeps `intent = _intent` and works out the real component separately, so the intent keeps the alias's name. On Android 16 that was watched: a notification's tap reached the running activity and a new one through the alias, and obeyed. **If some phone's Android dropped the alias from the intent, commands would stop and each tap would just open the app:** it fails harmless, not open.
3. **Shortcuts don't need the target exported.** They're started as the app that published them. `LauncherAppsService` says so in `android10-release` and on `main`: "Note the target activity doesn't have to be exported." Watched on Android 16: `START ... cmp=.../.AppCommands ... from uid` Hypernova's, for New session and for a project's. Android's docs don't say it, so it's the source that's relied on.
4. **What happens to what's already out, on the update.**
   - **Notifications: on Android 16 they're gone.** `adb install -r` took every posted Hypernova notification away at once. The app came back by itself (`MY_PACKAGE_REPLACED`) and posted approvals again from the snapshot, through the new code. A note that isn't in the snapshot, like the finished session's tried here, doesn't come back. Only `adb install` was watched, not a real in-app update, and no other Android.
   - **Where one survives** (not seen): its tap names `MainActivity`, the path a stranger's intent takes, so it opens the app and does nothing else. Allow, Deny, Reply and an automation's answers name `NotifyActions`, which didn't change, so they'd work as before.
   - **A widget already placed keeps working.** Placed under the old build, then updated in place: its rows, the computer's name, Allow, Deny and the header all did their jobs. Its rows go through `WidgetTap`, which didn't change; only where that goes next did.
   - **Shortcuts:** a static one is read again with the package and a project's republished, both seen naming the alias in `dumpsys shortcut`. A project's shortcut someone pinned earlier wasn't tried: at worst it opens the app.
5. **Share to Hypernova takes only another app's content.** Checking the share filters found a worse hole than the one reported, in the part meant to be open: it accepted `file://` and any `content://`, and opens them as this app. From an ordinary APK, `file:///data/data/<app>/shared_prefs/hypernova.xml` was in the cache as soon as the screen opened, and one tap on a destination sent `POST /v1/attachments?name=hypernova.xml` to that server. That file holds every server's device token. Now `readShared` refuses `file://` and this app's own providers, a `0@` user prefix included, which Android's own lookup ignores. **What this costs:** nothing that worked. The app has no storage permission, so a `file://` could only ever reach what's private to it, and senders have used `content://` since Android 7 made `file://` an error for them. No real `content://` share from another app was run on the emulator; `ShareTest` lends through a test provider.
6. **Not changed, on purpose: Allow on a notification, for an app with Notification access.** Found on the way, and proven on the emulator: a `NotificationListenerService` the person has granted access pressed Allow on a real approval, with nobody touching anything. A notification's buttons are handed to such apps and run as Hypernova, and "unlocked first" is the shade's rule for a person's press. The person has to grant that access by hand in Android's settings. Stopping it means taking Allow off the notification, or having the receiver ask, and either changes what a notification offers, so that's the owner's to decide. docs/SECURITY-MODEL.md says so.
7. **What the tests do and don't show.** `IntentGuardTest` runs each command through the real activity, `Core`, hubs and scripted daemons, by `create` and by `onNewIntent`, both ways in. Its manifest tests fail if anything new is exported, in the source or merged. A source scan fails if anything sends a command through the exported name. **Robolectric doesn't enforce `exported`,** so that Android does comes from the manifest plus the emulator. **The emulator's proof is from an ordinary APK of its own uid and no permissions,** because `am start` runs as the shell, which holds permissions no app has. The shell was refused the alias too, which is the stronger of the two. **Android 16 only.** There's no Android 10 to 15 image here; item 2 says what stands in for it. The desktop client has none of this: it has no intents, and `android/shared` doesn't name `MainActivity`.

## The time over the chat (2026-11-03)

The owner: "be nice to have time stamps on when somebody talked about something but I don't want it to take up more space ... if I leave a session running completed for a long time I come back to it I'm not sure when's the last time I had talked to it but then also like going back and figuring out like oh this conversation was two days ago for example way up here in the session I need to figure out a way to know like generally what time a message was but then not take up even more space". He chose this, proposed to him as "the floating label". **A deliberate exception to "nothing new on the session's own screen", asked for by the owner:** the label and one line on the message menu, and nothing else.

1. **While scrolling,** a small label over the chat says when what's at the top of the screen was said: `Today · 9:14 PM`, `Yesterday · 9:14 PM`, `Mon Nov 2 · 9:14 PM`, and with its year once it's an older one, `Mon Nov 3, 2025 · 9:14 PM`. "At the top" is the first row not wholly under the top bar; a folded run goes by its first call. It stays while a finger holds the list, and fades a second after the scroll stops.
2. **Only for the owner's own scroll.** The list moves by itself all the time, following Claude's output, and a label flickering over every reply would be worse than none. So it shows only while the list scrolls and the chat isn't following its tail, which a drag ends at once. A scroll by TalkBack or a mouse wheel ends the following only when it stops, so its first scroll shows nothing.
3. **On opening a session that's been quiet, the same label says so for 4 seconds:** `Last message 5 hours ago`, `Last message yesterday`, `Last message 2 days ago`, past 30 days the day itself, `Last message Sep 14`. Under a day it counts hours and after that the calendar, as a Completed card's stamp does.
   - **Quiet means 3 hours.** Lunch or a meeting isn't worth a word, an evening is, and at 3 hours "when did I last talk to this?" starts being a real question. It's one constant, `QUIET_AFTER_MS`.
   - **"Last message" is the newest of the owner's messages and Claude's replies** (a side question's line too), not a tool call or a notice.
   - **Not for a session at work,** or with agents at work or a prompt on its way, however long since a message: that isn't quiet.
   - **Once for each opening.** Coming back from a screen opened over the chat (an agent, a file) is the same opening, as for where the list lands.
   - **Not until it can be true:** while the server isn't linked or the history is loading it says nothing, and it waits half a second after, as a reload may bring something newer. If something newer comes while it shows, it goes at once. A scroll takes its place.
4. **The long-press menu's first line is the exact time,** to the second, in mono dim: `Mon Nov 2 · 9:14:07 PM` (always the date, never "Today"; the year when older). A line and not an action. TalkBack hears "Monday, November 2 at 9:14:07 PM".
5. **What has no real time shows none; nothing is made up.**
   - The Mac's `ts` missing (`Wire.event` falls back to this phone's clock so events still order, and marks it `WEvent.tsGuessed`) or 0: no time. That fallback isn't changed: approvals, running terminals and the copies of sent prompts all order and time by it.
   - A prompt on its way or queued has no event yet: no time. It hasn't been said.
   - Over a row with no time ("Show earlier", a queued prompt) the label goes by the next row on screen that has one. That's a real time of something on screen. With none on screen it doesn't show; a menu with none has no line; a chat with none has no quiet line.
   - A side question's line (`Asides.KEY`) has one: `askedAt`, the Mac's clock (for its first moment, while it's only on this phone, the phone's own).
6. **It takes no room and no touches.** It's a sibling of the list in the screen's `Box`, drawn over it, offset below the top bar, with no pointer input, so a tap, a long-press or a drag on it reaches the chat under it. `ChatTimeLabelTest` measures every row with and without it, and fails if it's moved into the header (tried: its rows moved 43 px; and given a pointer input, the touch and drag tests fail). The bars draw after it, so it can't cover the top bar, and the jump pill, the answer card and an opened status panel, all in the bottom bar, go over it rather than under: nothing there needed moving.
7. **The words follow the phone:** `DateFormat.is24HourFormat` and `getBestDateTimePattern` for its locale, with the comma after the weekday taken out to read as the owner's example does (`Mon Nov 2`, not `Mon, Nov 2`).
8. **Scrolling stays as it was.** No item gets a new field: `Hub.chatTimes` is a map from an item's key to its time, built from the events only when something asks, which nothing does until a scroll or an opening, and kept while the events are the same list. The label reads the list's layout in a `derivedStateOf` only while it shows, to the minute, so it recomposes itself when its words change and never the list (`aScrollRecomposesNothingOfTheListForIt`: each row composed once through 30 steps of scrolling, the screen around it once). On this computer's JVM, not a phone: with 6,000 events, building the map once 2 ms, finding the top row's time 0.2 µs, its words 13 µs. A 6,000-event demo session opened, dragged and said the right times on an emulator; its software GPU took seconds a frame, so that says nothing of smoothness, and **nobody has felt it on a real phone yet.**
9. **Reduce Motion:** it appears and goes at once, as other pop-ups do. **TalkBack doesn't hear it:** hidden from accessibility and no live region, so a fading label never interrupts; the times are on each message's menu.
10. **Not there:** an agent's own screen (it has no menu and isn't what was asked), the desktop client (it has no chat yet). **No server change.**

## The tabs on Settings' pages (2026-11-03)

The owner: "when in any setting some page I want the bottom navigation bar and to always show otherwise you have to keep clicking back when you're deep and nested also if somebody clicks settings again when you're in deeply nested it just takes you back to the main settings page". This changes point 6 of "Settings in sub pages" only in that the pages now have the tabs: they are still `Route`s on the stack, and Back is still one level.

1. **Which pages:** everything in `Route.isSettingsPage` (`data/Navigation.kt`): the server's page, Notifications, Session top bar, Card swipes, Typing and voice, Logs, the Connection log, Agents & providers, a provider's form, an agent's settings, its MCP servers and MCP form, plugins, a plugin and the plugin list, skills, environment variables and raw JSON. The `when` is exhaustive, so a new route has to be decided on. A web page opened from one of them keeps the tabs too (the testing checklist, a link on a page), and sits above them. Settings is the selected tab on all of them.
2. **Not over a session or an automation.** `inSettings` needs only Settings' pages over Home. A chat, its agents, its terminal, its files and an automation's editor have no tabs, and neither does Agents & providers opened from a chat's "Add a provider" or the editor's: Back goes straight back to what it's a detour from, and a tab would throw that away, an editor's unsaved words among them. A page opened over Home from elsewhere (a provider card, the offline card's connection log) has them, since it's over nothing that could be lost; Back from there is still the tab it came from, one level up.
3. **A tab goes straight there, and Settings is always its main page from the top.** From any depth, in one tap, and the same rule for coming back after another tab, rather than the place kept: that's what the owner's second sentence asks, one rule is simple to say, and a kept place would make the same tap mean two things. Back keeps the main page where it was, as it always has. The stack empties and a counter (`settingsFresh`) keys `SettingsTab`, so its saved scroll isn't what comes back. It has to count every tab, not only Settings: Home's saved state holds the list's old place until the tab is next drawn.
4. **Why a second bar over the screens, not the pages inside Home's Settings tab.** The pages are routes pushed over Home, in `AnimatedContent`, and Home draws the tabs. Drawing the pages inside Home would mean Home staying composed under them, its top bar hidden, its Statistics and its four Back handlers each told about the pages, and a second transition inside it. Moving the bar out of Home for good would drag Statistics with it. So `SettingsPageBar` (`home/TabBar.kt`) is the same `BottomTabs` Home draws, in the same place, drawn in `Screens` outside `AnimatedContent`, so it doesn't fade and scale with each page. From Home it appears at once over Home's own, which it hides; going back it fades over the one coming in. The cost is one blur input that isn't per screen (`BlurredBottomOverScreens`): as a page changes it sees both screens' lists for that moment, under the blur.
5. **Clearing the bar.** `screenBottom()` (`components/Kit.kt`) replaces the navigation bar's height in the pages' padding: the bar's measured height, which stands on the navigation bar, so that's never counted twice, and a large font is measured rather than guessed. Pages keep their own 32dp below their last row. Screens that aren't Settings' are unchanged.
6. **The keyboard.** The window doesn't resize (`enableEdgeToEdge`), so the keyboard comes up over the tabs, as it does over Home's: the tabs don't move and never sit over a field. Seen on an emulator: the tab stays at the same place with the keyboard open. **What was already so and isn't changed here:** nothing lifts a field near the bottom of a page above the keyboard. On a provider's form the same tap on the Sonnet slot leaves it under the keyboard in the build before this and in this one (same bounds, both builds).
7. **Unsaved words: a tab does what Back does.** Raw JSON is the one page that asks ("Leave without saving?", `leaving`), so a tab asks with the same words through `AskBeforeTabs`, and Cancel keeps the words and the page. A provider's form keeps what's typed in saved state when it's left, by Back or by a tab, and shows it again when reopened. The rest (MCP form, environment variables' add row, a plugin's marketplace) lose what's typed on leaving and don't ask, on Back and on a tab alike. Back's arrow on raw JSON asks but the system's back gesture doesn't: that was already so, and isn't changed here.
8. **Automations with All servers** says why not, as on Home, and the page stays. `rememberHomeTab` is unchanged: the tab it keeps is the one the tap sets.
9. **Sheets and dialogs** are windows of their own (`GlassWindow`), so they cover the tabs with nothing changed. **A jump** (`SettingsJump`) lands as it did, and the page has the tabs.
10. **The desktop client has no such bar,** and `inSettings` is unused there.

## Compact in the session sheet (2026-11-03)

The owner: "add a compact button to the session top bar menu somewhere". The bar's Compact chip only shows from 85% context, so the sheet the bar opens has a Compact row on Overview, at any fullness, for a Claude Code session that can change. It sends `/compact` as the chip does, once for a double tap, and closes the sheet. Codex sessions have none, as with the chip. The Commands tab's Compact, with its "Keep…" line, stays as it is.

## Carrying on after signing in again (2026-11-03)

The owner: "when my login expired all the sub agents through all my sessions stopped possibly not all of them but ones that hit the login let's make it away so there's a toggle pair [per] server or all where we automatically continue resume any sessions or sub agents once the authentication it's approved again default on". The rules are in docs/PROTOCOL.md, "After signing in again".

1. **What Claude Code does at a lost login, as measured** (2026-11-03, Claude Code 2.1.317, the real binary in a temp `HOME` and `CLAUDE_CONFIG_DIR` against a scripted API on loopback answering 401 `authentication_error`, in `-p`, in a terminal, and as a `claude --bg` job; a fake token, no real login expired, no model called):
   - **The sub agent ends as failed:** "Agent terminated early due to an API error: Please run /login · API Error: 401 …". Its transcript under `<session>/subagents/` has the error, with `isSidechain`.
   - **The parent doesn't stop because of that.** It gets a task notification with `<status>failed</status>`. Every sub agent in these runs came back as "Async agent launched" at once, also with `run_in_background: false`, so the parent was never waiting inside the Agent call.
   - **It stops at its own next request.** That's what really happens when a login is lost: the parent's request after the launch, or the one the notification wakes it for, gets the same 401, and the main transcript has `authentication_failed`, `isSidechain` false. So the session is `blocked: logged_out`, and that's what the daemon carries on. If the API had let the parent's own request through it carried on, with the failed notification in its context, and nothing here is needed.
   - **The process stays.** A terminal shows "Please run /login"; a `claude --bg` job stays alive with `state: "blocked"` and `needs: "login required — run /login · …"`. Only `-p` exits (1).
   - **It takes up a new login by itself.** With `.credentials.json` swapped by rename while the process ran, its next request used the new token, with no restart.
   - **A failed sub agent can be resumed, by its parent only.** `SendMessage` to its id answered `{"success":true,"message":"Resuming agent …","resumedAgentId":…}`, and it then finished `completed`. The launch result and the failed notification both say so ("The user can send it another message and resume it"). There's no command or setting for the daemon to do it from outside, as far as this looked.
   - In auto mode, a tool call whose safety check hits the 401 is "Not run · auto mode's check had no usable answer", so a sub agent can fail to start at all; the parent then hits the same 401.
   - **All of it together, once:** a second daemon in a temp `HOME` with `claude agents` on, real Claude Code, two jobs on a fake API, the first with a sub agent. Both went `blocked: logged_out`, the first also `needs_you` with "login required — run /login". With the login swapped on disk and a prompt in the second, a reply made the account `ok`; 5 s later the first was typed into through `claude attach`, its chat had one row "Continued by itself after signing in again", it called `SendMessage`, the sub agent finished, and it ended idle with nothing blocked. The second, where the prompt was typed, got no continuation.
2. **So it's the parent that's continued, and its words ask it to take up the sub agents:** "continue them with SendMessage, or run them again if you can't". Whether it does is Claude's reading of those words on the day. In the test above the fake API chose SendMessage, so the mechanism is measured and the choice isn't.
3. **How much of "sub agents" this covers:** those of sessions the login stopped, through their parent, once. A sub agent whose parent wasn't stopped gets nothing from this; its parent already knows it failed.
4. **Reuse.** An entry in `resume.json` like a limit's, with `login`. It waits in the existing `hidden` state, fires through `fire()`, keeps its rules on approvals, menus, unsent text and `fired`. No edit in `account.ts` at all: `resume.ts` reads the account when a block clears and at each look, so the sign-in path is untouched.
5. **A reply counts as back,** not only `clear(at, 'login')`. A `claude auth login` in a plain shell tells the daemon nothing, and the check can't end a sign-out an API error reported (docs/PROTOCOL.md, "Signing in again"), so without this he'd have to speak in one session and find the others not moving. A reply to a request sent after the sign-out began is better proof than a sign-in.
6. **Spacing: 5 s, then 4 s apart.** A limit's jitter is random across 30–90 s, there to miss the reset's rush; here the login is back for one person's sessions, so they only need not to land together, and sending in order is simple to test.
7. **A flip: one continuation per session per 15 minutes,** stricter than a limit's two re-arms: a limit passes by the clock, while a login that fails again won't be mended by trying, and each try is a request.
8. **Off, or held back, it says to Continue:** the ready card a limit uses, with its own title ("You're signed in again"), so nothing new is drawn on the chat screen but that title and the notice row. Before this, a session just went idle after a sign-in, with nothing saying it could go on. It needed a kind of its own, `signed_in`: `logged_out` would keep saying "Signed out" on Home and on the desktop client, which isn't changed here.
9. **The switch.** On the server's page (`LoginContinueRow.kt`), stored in that daemon's `settings.json`. For all at once, one row under the list of servers on the Settings tab, shown with two or more: the phone sets each connected server. Not "Same as all / Custom / Off", which is for what's kept on the phone: here each server holds its own, and a third state would have to live somewhere no server can see. One not connected keeps what it has, and one too old says it needs updating.
10. **Codex isn't covered:** it has its own login, and its sessions never have this block.
11. **Not proven:** a real login expiring, and a real `/login` or sign-in from the phone followed by this. Those are read through the existing "Login successful" and check paths, tested with stand-ins. A real expired token may read differently from the 401 used here (Claude Code tries to refresh first, and a refresh wasn't possible in these runs).

## Signing in from a session (2026-11-03)

The owner: "being able to log in didn't fully work I was able to select the subscription or the API I saw that but then after that I didn't show me the long URL to click to be able to login much less the input in order to paste the code that will get back on time authenticated".

1. **What he reached.** Reproduced with real Claude Code 2.1.317 in a signed-out scratch home, a test daemon and this app on an emulator. The app's own Sign in has no such menu, so that was a /login in a session. Its first screen, "Select login method:", is a menu, so it drew as buttons, under the transcript's banner as a title because the dialog's heavy top line wasn't read as one. The next screen, the address and "Paste code here if prompted >", has no menu, so the phone said "Claude is waiting in the terminal. It's asking something only the terminal shows." The live terminal does show the address, on nine lines, with its code prompt, but nothing said so. That he was on this route is inferred from his words: nobody saw his phone.
2. **A /login goes to the app's own sign-in.** From the box and the Commands tab, a sheet over whatever is open (`SignInSheet`) instead of typing into the terminal. A sheet rather than a page, as it's a detour from the chat. Codex's sessions keep their own slashes. `/login` left the "opens in the terminal" list, so the Commands tab doesn't say that any more. What the panel has to say (a code turned away, nothing to paste) is said in the sheet, in red: the app's toasts draw behind a sheet, as seen on the emulator.
3. **Subscription or API, then the existing screen.** Everywhere: Home's card, the blocked card and the sheet ask first, in place, then show the address and the code box as before. API is `claude auth login --console`, checked in its `--help` and on screen; nobody has finished one (5). Bedrock, Vertex and Foundry aren't offered, as there's no flag for them and they're providers here already. A failed sign-in's Try again keeps the choice.
4. **Signed in already is allowed.** A /login while signed in is someone changing account, and was the likeliest case for the owner, whose server is signed in. The sheet says it changes the account, and asks with `again`. Refusing it would have left that person worse off than the terminal did.
5. **What can't be proven here.** No real login can run: a Console sign-in's end, what `claude auth status` says after one (`applyCheck` treats any method but a subscription without a plan as fine), and whether a session already open picks up a sign-in made in another holder. On a first run, the session's own screen stays after the app's sign-in, since Esc does nothing there; restarting the session is the way on. A first run's theme picker, before the sign-in, isn't a sign-in and has no footer, so it isn't read as a menu or this: the session says Starting with no card, and the way on is the top bar's terminal. Not changed here, as Home's card offers Sign in while that shows.
6. **Claude Code's own sign-in on a terminal's screen, one card.** Typed in a terminal on the server, in a job, or a first run: `session.loginScreen`, and one card instead of its menus and the generic waiting card: **Sign in here** (Esc, then the sheet) and **Open the live terminal**. Buttons for its menus would only lead to the prompt no card can finish. Reading the address into a card instead was not done: it would put an address on the session and a second way to type a code, and `claude auth login` already does both with their rules.
7. **Sign in on the Mac only where there's a window.** The blocked card's panel offered it on Linux too, where it's refused with 501; Home's card already checked. Seen on the emulator while reproducing this.
8. **The desktop client has no sign-in,** and a `/login` typed there still goes to the terminal: for its parity list. `Hub.signIn` and `loginScreen` are in the shared module, so it would be a screen's worth of work.

## A keyboard over Settings' pages, and raw JSON's back gesture (2026-11-03)

Two things point 6 and 7 of "The tabs on Settings' pages" left as they were.

1. **A field low on a page scrolls clear of the keyboard.** Settings' pages (`Route.isSettingsPage`) now end where the keyboard starts (`imePadding`, in `App`), so a focused field scrolls above it with Compose's own bring-into-view. It's one place rather than a line on every page, and pages padded for `screenBottom()` are unchanged, which leaves a little more room under the very last row while the keyboard is up. The tab bar is drawn outside it and stays put, behind the keyboard. Other screens aren't touched.
2. **Raw JSON's system back asks as its arrow does**, with the same words. **The MCP form and environment variables' add row still lose what's typed without asking,** on Back and on a tab alike: that's the plan the owner has, not an oversight.

## Taking a photo asks for the camera first (2026-11-03)

The owner: "trying to take a picture crashes the app". Scan added the camera permission to the manifest, and Android refuses `ACTION_IMAGE_CAPTURE` with a SecurityException to an app that declares that permission without holding it, as far as Android's documents say. So a photo for an attachment crashed in v0.26.0 for anyone who hadn't allowed the camera. Camera now asks for the permission first, says so if it's refused, and catches the exception as a backstop.

## The chat on the desktop (2026-11-03)

The owner: "let's keep working on the desktop version to have [feature] parity with the Android app". Offered ways to start, he chose the chat on the desktop, reusing the phone's code, its drawing moved into a shared module so later features land on both, with the phone looking and behaving as it does now. Then, while it was being built, he made maintainability across operating systems the priority, with many features and customisation to come: no copies left beside the shared code, and each operating system's part behind a small named interface. This replaces "A question or a plan says to answer it on the phone" and "There's no chat here" in "The desktop app" 3 and 9, and "A question or a plan still says to answer on the phone" and "Not done: the chat" in "The desktop client's two panes" 4 and 7. It closes LATER L115 but for the chart.

1. **A shared Compose module, with the phone's classpath the same.** L115 warned that JetBrains' Compose UI on Android resolves to AndroidX's, at its own version, and that this had to be avoided or be chosen. A dependency report before anything moved: at 1.12.1 it resolves to the same AndroidX versions the phone's BOM has, through six pointer modules with no jar in them. `compileOnly` in common code keeps those off too: `:app`'s runtime classpath is the same list of modules, debug and release, plus `:sharedui`. The release APK went from 10163069 to 10179521 bytes. How it's laid out and each seam: docs/PLATFORMS.md, "The shared drawing".
2. **The package names of the kit and the tokens stayed, the chat has its own.** Nothing on the phone's screens changed for the kit. The chat moved to `ui.chat`, so `:app`'s files that use it, tests among them, have an import that says so; no test's name or assertion changed.
3. **Only `commonMain`, with one interface out.** It began with `expect` and `actual` in the module's own Android and desktop folders, and moved to `UiPlatform`, implemented in `:app` and `:desktop`, because `R`, `Str.id` and `MermaidBlock` are the app's anyway and a test or a reader can then see all of what's asked in one file.
4. **Rule 3 stands: a tool's ask is on the card, not in the chat.** The phone's approval card has Allow beside a command cut at 12 lines, and Always, and neither fits "Allow only beside the whole command". So a tool's ask still waiting isn't a row here; once answered it goes or, denied, folds, as on the phone. Questions and plans have nothing to run blind, so they're the phone's own card, in the chat, at its end. There's still no delay on Allow and Deny.
5. **The card stays in view, the facts went to the head of the chat.** The card with what's asked is over the chat, its command scrolling past 40% of the pane so Deny and Allow never leave. The facts as they were, ticking, are the chat's first row: a short conversation has them on screen and a long one is a scroll up, which is further than before. A fold or a third pane would have asked more of the window; say if it's the wrong way round.
6. **Selecting is per message and per terminal, as the phone's long press is, not one selection over the whole list.** A text under a selection takes the mouse's press, so one selection over the list would have stopped the rows' and the pills' words being clickable. So a drag can't cross from one message to the next. Ctrl+C and the right-click menu copy.
7. **The keys.** Tab goes from Deny and Allow straight to the box, not through every message on screen; Shift+Tab from the box comes back through them. Page Up and Down move the chat from wherever the keys are. Up, Down and Escape in the box stop there, so nothing chooses another session under words being typed: Escape leaves the box, and the next one lets go of the session as before. A selection's focus on an ask's command is only there after a press, so Tab still goes from the top bar to Deny.
8. **Each session's words wait while another is read, for as long as the window is open.** Not saved.
9. **A link asks first, as on a phone,** then the system's browser, Copy or Cancel. A dev server's address on the server says it's on the phone: on this computer `localhost` is some other program.
10. **A diagram says what it is and shows its source.** Mermaid is a bundled web page on a web view, and the desktop has no web view. Nothing draws it here.
11. **Settings has the Enter key too.** The same two choices and words, kept on this computer, with the phone's default of Send.
12. **What changed on the desktop for one kit:** pills are 44 dp by default rather than 40, its link mark is the phone's at 20 dp rather than 16, and the marks read the phone's clock. Hover and the focus ring are `UiInput`, nothing on the phone.
13. **An ended session has the chat too.** It's what the phone does and the owner's rule: "history acts like the resume slash command", a tap opens it to read and writing resumes it. So one chosen in History reads its transcript and starts nothing, and only sending from the box resumes it. The box says "It isn't running. Write to resume it…", and a note at the chat's start says it's in History. A session that ends while it's being read keeps its chat and what's typed. Rename stays out of History, as "The desktop client's Remove from list and Rename" 3 left it.
14. **Not proven.** Nothing was measured on a real GPU: the scroll's only numbers are from a JVM with none. Xvfb's window has no real browser and runs on software rendering. Nothing has run on a Mac or on Windows, and the phone has only had its tests and baselines, not a person's hands. Times in the label use English's order in other locales here (docs/PLATFORMS.md, `UiClock`).

## Background commands in the session sheet (2026-11-03)

The owner: "a feature so I could see background commands running it says in code one shell for example I can only see what agents are running but not background commands". Idea SS12. What Claude Code really says, measured on 2.1.317, is in docs/PROTOCOL.md, "Background commands".

1. **Under the agents, on the session sheet's Agents tab,** as their own part: "Background commands", with how many run. No part at all when a session has none, or an older server doesn't say. Each row: the command's first line, masked as a tool row is, how it stands, and how long.
2. **The count goes in the top bar's existing agents item:** `2 agents 1 shell`, or `1 shell` alone, and a tap opens the same tab. It reads cleanly because the bar already scrolls sideways and the item only shows while there's something to count, so nothing crowds it. It's off by default as before. Nothing new on the chat screen beyond that.
3. **"Shell" is Claude Code's word, and a Monitor counts as one.** Its footer says "1 shell, 1 monitor", its panel "2 active shells", and its Stop list gives a Monitor as a shell. The row says "Monitor, running". One count, for a one-line bar.
4. **Never a stale "running".** A command can outlive its session (measured: after a crash and after `claude stop`, and nothing is ever written about it), so when a session's process goes with no word on a command, the row says "Started 2h 5m ago, not known if it's still running", with no time ticking and no count. That also goes for Claude Code's own "stopped" on a resume, "didn't finish before the previous session ended", said in the measurement about a command that was still alive. A later Stop's list or notification settles it either way.
5. **Claude Code's list is believed over the daemon's reading:** each turn's Stop names what still runs, so an end that left no line (a Monitor running out, a subagent's) can't stay "running" past the next turn.
6. **It doesn't make a session busy.** Agents at work hold a session in "working"; a dev server left running for hours mustn't, nor keep Stay awake on, nor hold back the Finished notification. The count is only a count.
7. **The last 5 ended ones stay listed,** newest first, under those running: "running or finished" was asked for, and a long session's whole history would be clutter.
8. **Read-only, and no output viewer.** No stop button: from the phone it could only go through the model (`TaskStop`) or the terminal's panel, so it's left for the owner to ask for. The output file is read only for its last line, on the daemon, and isn't sent: the chat has nothing that would show it without a new route.
9. **Codex:** nothing. Not measured (Codex isn't installed where this was built).
10. **Not proven:** a real model's session (the measurement scripted the provider); the Agent SDK's sessions; a Mac (paths and `/private/tmp`); other Claude Code versions, which may word these differently. A shape not recognised shows nothing, or only what a Stop's list says.

## Agents' plans on the phone, and Markdown raw first (2026-11-03)

The owner, on a file he opened from a session, `~/.codex/plans/handoff-….md`, refused as a key place: "tried to view a handoff doc and got this. should be able to view MD files", "in formatted and raw view", and then "raw by default".

1. **A narrow exception, not an open folder.** A regular `*.md` whose real path is in or under `~/.codex/plans/` or `<CLAUDE_DIR>/plans/` can be read. The rest of those folders stays closed. One small function says so (`isAgentPlan`), and every other check in the daemon still counts these files as in a key place (docs/PROTOCOL.md, "Agents' plans"; docs/SECURITY-MODEL.md, section 8, risk 24).
2. **Reading only: no download, Share, Save or Open with,** though a project's Markdown has them. A download is one more way out of a folder that holds sign-ins, and he asked to view. The server says view only, and the phone leaves those buttons off with one line on why. The owner can widen this.
3. **No listing.** The viewer has Back and no breadcrumb, so it never needs the folder's names.
4. **Browse outside projects has no say.** It opens sessions' own folders, and this isn't one. A tool row in a session whose folder is closed opens a path that looks like a plan too (`mayBeAgentPlan`), and the server decides.
5. **Judged on the real path.** A link from elsewhere that leads to a plan opens that plan, the same file anyone may read at its own path. One that leads anywhere else stays closed, and so does a `plans` that is itself a link.
6. **Raw first, everywhere the viewer opens Markdown.** Every opening starts on Raw, with the switch to Formatted, for any `.md` or `.markdown`, not only plans. The viewer keeps nowhere a last choice or a per-file one, and none was added. Before this the viewer only had the raw lines, so nothing assumed formatted first.
7. **Formatted is the chat's Markdown,** the same drawing, a block to a row of a list so a long document scrolls. No second renderer. A file over the viewer's 512 KB of text is cut, in both views, with the line it already had.
8. **Where plans really are.** Claude Code's binary (2.1.317) defaults to `<config dir>/plans`; its `plansDirectory` setting has to stay inside the project, where a project's rules apply. Codex's (0.164.0) names no plans folder, so what writes to `~/.codex/plans` isn't Codex by itself: a skill or a prompt, as far as can be told. `CODEX_HOME` isn't followed: the exception is the key place's own `~/.codex`.
9. **Not proven.** Nothing has run on a real phone or a Mac's disk. A Mac's mixed case rests on its native realpath, as the key places do, and on a Linux test that another spelling is another folder.

## What's new, on the restart notice (2026-11-03)

The owner: "add link to specific release on the update provider notification with restart button". Home's notice about jobs on an older Claude Code has a link beside Restart all, "What's new in 2.1.317", to that version's page on Claude Code's GitHub releases. The version comes from the server, so it only goes into the address if it reads as a version. It goes straight to the browser, as Settings' links do. Only Claude Code has this notice, so there's no Codex link.

## The session sheet's MCP tab (2026-11-03)

The owner: "in the session top bar menu that pops up there should be a new tab for MCPs for us to manage the MCPs like reload them or disconnect whatever you can do in the terminal." (Dictated, "NPCs" in the original.) It replaces "Nothing on the chat screen ... the session sheet's copy of the menu leaves it out" of "A session's MCP servers" 1 only for the sheet: the chat screen itself has nothing new. Routes: `docs/PROTOCOL.md`, "A session's MCP connections".

### What was measured first

Claude Code 2.1.317 in a throwaway home, against the fake provider and a tiny real server that notes each start with its pid and parent's pid. Codex 0.164.0 in a throwaway `CODEX_HOME`, with a real thread and no turn.

| | Measured |
|---|---|
| Settings' reconnect (`POST /v1/agents/mcp/reconnect`) | **Doesn't reach a running session.** It connects from a process of its own and says "connected"; the session's server keeps its pid. Killed under the session (`kill -9`), it stays gone after Settings' reconnect |
| Settings' toggle | **Doesn't reach a running session either.** The file says off; the session's process keeps running and its `/mcp` says connected. Its `/mcp enable` then answers `"x" is still available in this session, but another session disabled it`, and its `/mcp reconnect` `x was disabled in another session — disable and re-enable it in /mcp, or restart, to reconnect` |
| `/mcp`'s screens | The list (`✔` connected, `✘` failed, `◯` off, `…` connecting, `⚠` needs sign-in, with a tool count, by scope, `↓ n more` past the screen, a name cut with `…` when narrow), a server's page (status, **its whole command or URL, its file**, then View tools, Reconnect, Disable, or Authenticate, or Re-authenticate and Clear authentication), and the tools (names and read-only or destructive) |
| What those options do | Reconnect ends the server's process and starts a new one; tools it added since reach the model at its next turn (a deferred-tools note, seen in the request). Disable ends it and adds the name to the folder's `disabledMcpServers`; Enable starts it and takes the name off. Another running session in that folder isn't touched |
| Typed forms | `/mcp reconnect <name>`, `/mcp enable <name>`, `/mcp disable <name>` do the same with no menu, names with spaces too, and answer in words (`Successfully reconnected to x`, `Failed to reconnect to x`, `MCP server "x" disabled`, `is already disabled`, `not found`, `x requires authentication`). `all` means every server. `/mcp reconnect all` only retries what's down |
| Busy (a 40 s turn) | **`/mcp` opens and every typed form runs at once, beside the turn, never queued.** The answer shows for a moment in the row above the box, right-aligned. Esc closes the dialog and the turn goes on; with no dialog up, Esc would stop the turn |
| What it leaves behind | A typed action is a local command in the transcript (`/mcp disable x`, its answer), so it shows in the chat as one, and goes to the model at its next turn under Claude Code's "run directly" caveat, as in a terminal. Opening `/mcp` and closing it writes nothing to the transcript. Each one goes in that terminal's ↑ history |
| A dead server, by itself | Killed under a session, its `/mcp` still said connected, 2 tools, while nothing was running: Claude Code's own view, which this can only repeat. A reconnect fixes it |
| A `claude agents` job | Through `claude attach`, the same screens and forms, on the job's own process (the new server's parent) |
| An SDK session | Each turn is one process. In a turn, `mcpServerStatus()`, `reconnectMcpServer()` and `toggleMcpServer()` all work on that process, though it was started with a string prompt; the toggle reaches the file too. After the turn the same call fails: there's nothing between turns, and the next turn connects afresh and honours the file. **Such a turn also starts a project's server nobody approved**: measured, and the known `non_interactive` rule of "Managing MCP servers" 4 |
| Sign-in | `claude mcp login` (Settings' way) changes nothing in a running session until `/mcp reconnect <name>` there, which then connects. `/mcp`'s own Authenticate shows the address and takes the pasted one on its screen |
| Not reaching a running session | A server added to the file: not listed, `MCP server "x" not found`, until a restart. A project's server approved after it started: the same. A server removed from the file: it keeps it, and reconnects it. **A changed definition in the file is what the next reconnect or enable runs** |
| Codex | `mcpServerStatus/list` with a `threadId` gives `runtimeStatus`, that thread's connection (`failed` for one killed under it, the rest `connected`). `config/value/write` then `config/mcpServer/reload` reach a loaded thread: off stops the server, on starts it. The reload brings back what's down and left a healthy server's pid alone, and there's no reload of one server. A thread not loaded is `thread not found` |

### The ways it could go

1. **Settings' routes, with the tab as a second door.** Cheap, and what's measured above says it would say "reconnected" while the session stays broken. Out.
2. **Drive `/mcp`'s menus by keys for everything.** It works, but each action is a walk through a list that scrolls and resets its cursor on the way back, past a page that prints the command, while another person may be at that terminal.
3. **Each kind through what reaches it, picked.** In a terminal or job, `/mcp <action> <name>` typed by `typeInto`, as `/btw` is; `/mcp` opened and read off the screen only to look (status, tool counts, a tool list), then closed. In an SDK turn, control requests on that turn's process. At rest, the folder's list, said to count from its next turn. Codex, the thread's own status and the reload. The menu is walked only for View tools, which has no typed form.

**Why 3:** it's the only one where the session's own state comes back, the typed forms are Claude Code's own interface for this and work while it's busy, and they need no walk past the page that prints a command.

### What was decided

1. **Never saying what didn't happen.** After every action the state is read back and that decides the `outcome`: `/mcp`'s own words alone never make it `done`. Connected and no answer on the screen is `unconfirmed`, since it isn't known to be a new connection. An older answer on the screen isn't this one: answers are counted first.
2. **What each kind offers,** decided on the server so a client can't get it wrong: reconnect and off or on for a terminal, a job or a turn; off or on at rest, for its next turn, with no reconnect; off or on for Codex, reconnect only for what's down; nothing for a terminal not shared or an ended session, which show what a new session in the folder would get and say that's what it is.
3. **Off and on count further than the session:** the folder's list, so new sessions there too, and the tab says so, as Claude Code's own does. Other running sessions keep theirs. For Codex it's everywhere, and it says that.
4. **Off in the file but on in the session** (another session, or Settings) is said on the row. "Keep on for new sessions" only changes the list, through Settings' own toggle, since `/mcp enable` won't and the connection needn't drop.
5. **A look opens `/mcp` in that terminal for a moment,** so the tab looks once as it's opened and at Check again, never on a timer, and a tool list only when it's asked for. Anyone at that terminal sees it flick. While it's up `watchMenus` leaves that session alone, or the phones would be offered it as a question.
6. **Esc only while a dialog of `/mcp` is on the screen,** checked just before it's pressed: with none, Esc would stop Claude's turn. There's still a moment between the look and the key.
7. **It won't type over anything.** Words in the box, a question or a menu up, a session still starting: nothing's typed, and it says why with Open the live terminal.
8. **Sign in is Settings' own sheet,** then a reconnect in the session, read back: signing in reaches a session only then. At rest it says its next turn connects. A claude.ai connector has no sign-in here.
9. **A name the terminal cut** is made whole from the files that name it. If it can't be (a plugin's on a narrow terminal), the row has no actions and points at the terminal, since a guessed name could be another server. A server called `all` is refused, as `/mcp` takes that for every server.
10. **Adding, removing and changing stay in Settings,** behind their fingerprint, with a link there. The tab's actions are those of "Managing MCP servers from the phone": enable, disable and reconnect of an existing server need no check. **The cost of that:** a reconnect or an enable runs what the file says now, so a definition changed outside Hypernova since the session started runs without one, as it would at Claude Code's next start or its own reconnect. The daemon doesn't know what a session started with.
11. **Nothing on the screen goes further than `mcp-screen.ts`:** a row's name, status and count, a page's options, a tool's name and hints. A page's command and file line are never read, and screens aren't logged. `claude mcp get` still isn't run and `~/.claude.json` stays closed.
12. **One place for what's shared:** `ui/mcp/McpParts.kt` has what Settings' screens and the tab say alike, status words, tool rows, the sign-in sheet, moved out of `McpScreens.kt`. `sessionMcp`'s allow-list says how each runs. The Home card's read-only sheet stays as it was.

### Not proven

A real provider's OAuth page from a phone, a plugin's or a claude.ai connector's row (the section words are from the binary, no such server here), and Codex through the daemon's real connection to a live shared app-server: its calls were measured on an app-server of the test's own, and the route's are tested with a stand-in. No real phone yet.

## The status bar's number, and its details when opened (2026-11-03)

The owner: "[between] my app and then the terminal there's two different timings so like it says that it's something working there's how long it's been working and how many tokens and what you're doing I'd like all these details but I don't want the bar to be bigger than default it just expandable to see all these other details at all times like you can see in the terminal". His two screenshots of one moment: the bar `Running cd ~/projects/_worktrees/… 0:09`; the terminal `Moonwalking… (8m 16s · ↓ 2.9k tokens)` under `Running 6 shell commands · 2m 13s…`, three messages queued.

1. **Why 0:09.** The bar's clock was the phone's: it counted from when the bar appeared on this screen, so opening the chat, coming back to it, or the bar going away and back (an approval with nothing else on) restarted it, whatever the comment said. `turnStartedAt` was right all along; the bar never read it. The queue wasn't it.
2. **What was measured** (Claude Code 2.1.317 in a throwaway home against the fake provider, `daemon/test/status-details-e2e.test.ts`): neither the spinner nor `turnStartedAt` restarts across tool calls. A prompt typed while a tool runs is taken in at the next tool's end, the same turn to both. One still queued when the last reply ends starts a turn of its own, both clocks and the spinner's tokens from 0. The spinner's `↓` is every reply's output tokens added up. **The spinner leaves out a dialog:** 6s before one that stood for 25 seconds, 7s after, where `turnStartedAt` is 32 seconds old. And `Running 6 shell commands`' 6 is a run of calls, finished ones too, `Ran 6 shell commands` when it ends, not six at once.
3. **The folded bar's number is the turn's time as the terminal counts it:** from `turnStartedAt`, less the stops for his answer (`Session.turn`), still `8:16` by its old format. A stop going on holds it still, amber. This replaces "through a stop for your answer" (2026-10-17) for the bar, or the two would differ by every dialog. The session sheet's "This turn", the top bar's stopwatch and Home's "for 12 min" stay on `turnStartedAt`, wall clock with the stops in, as they were agreed; they can read more than the bar after a dialog.
4. **Only its agents at work is no turn:** there the number is how long the oldest of them has run. A workflow keeps its own time and tokens. Only a Mac too old to say when the turn began gets the old count from the bar's appearing.
5. **Nothing new folded.** The same height and contents. This is the one exception to "nothing new on the session chat screen", and it's the opened panel only. So a plain line gets no chevron until it's open: one would take 20dp from the words and change the folded bar. A tap on it opens it, TalkBack hears "Show the details", and a bar with to-dos or agents keeps its chevron. With nothing to say (an older Mac, Thinking) it doesn't open.
6. **Opened, first in the list as one scroll with the agents and to-dos:** what it's doing whole (the command, its lines kept, wrapped, masked by the existing rules; a file tool's line with its whole path), then only what's known: This turn `8m 16s`, Tokens `↓ 2.9k tokens`, This step `2m 13s`, At once `6 commands`, from two up. It opens on them, and follows agents only as they move on. A long command is cut at the 2,000 characters a tool event keeps.
7. **Structured first.** The clock, the step and the count come from the session's state and tool events, and the app ticks them itself. The spinner is read only for tokens while a reply is being written, ahead of the transcript, at one reading in 5 seconds at most and through the look at each terminal the daemon already makes; wording it can't read is no number. So there's no broadcast per spinner frame, and no asking while the panel's open.
8. **"At once" is what's running now, not Claude Code's 6:** started (PreToolUse) and not finished. Six in one reply it runs in turn count as one each.
9. **By kind of session:** a shared terminal has all of it. An SDK session has all of it from the transcript, tokens once a reply is whole. Codex has what it's doing, the turn, the step, at once and its own token count, none of it from a screen. A Mac older than this shows the activity line and the turn's time, with the stops in.
10. **Background commands stay out** (the session sheet's Agents tab, another branch); a row of theirs would go last in the panel.

## The logo goes home (2026-11-03)

The owner: "the top left icon always goes to stats but I'm not a big fan of this it should always just go straight to the sessions list screen no matter where you are so that you can always just reset back to the quote unquote home screen we can move the stats into the settings or the stats link into the settings". This replaces "Tapping the sun opens Statistics" and every later line that says the mark opens them.

1. **What it does:** Sessions, at the top of its list, from whichever tab is on. Tapped on Sessions it's still the top of the list. Tapped elsewhere the list doesn't come back where it was left.
2. **What it leaves alone:** the server chosen, All servers included (he asked for that). **A judgement call, for him to look at: Home's filter and sort stay.** They're his kept choices ("Home filters", 5), a filter would be lost with no way back, and the chip over the list says it's on, with its cross one more tap away. A search does close: it's typed words, and leaving the tab already closes it.
3. **Where it is:** Home's bar on all four tabs, as it was, and now Statistics' bar, which has room. Statistics has the tabs too, so there it's a second way home, kept because it's the one page people came to through the logo. On the desktop, its top bar, and its Settings, which goes over the top bar and had no logo. Tab doesn't stop on it: the desktop's Tab goes from the list straight to the buttons, as it did, so a keyboard's way home is the Sessions button.
4. **Where it isn't, and why:** Settings' pages have the tabs, so Sessions is already one tap ("The tabs on Settings' pages"), and two controls doing that on one screen is clutter. The chat stays clean ("Rules that stand"), and an agent's own screen goes with it. A terminal, a file, a web page, What changed and an automation's runs are titled by what's open, a path or a page's name, so a bar there has no room to spare, and they are short detours with a Back. An automation's editor holds unsaved words, and a tap that throws them away shouldn't look this harmless.
5. **Statistics moved to Settings' tab**, a row of its own under the servers, not on a server's own page: statistics follow what's on screen, one server or All servers added up, and a server's page is bound to that one server. Its line says which ("Hours, tokens and projects on z2", "Every server's hours and tokens, added up"). Nothing paired: no row.
6. **It's a page of Settings now** (`Route.Statistics`, `isSettingsPage`), so it has the tabs and Back is the tab. Before it was a screen inside Home with its own fade and Back handlers, and all of that left Home.

## Statistics, written new (2026-11-03)

The owner: "part of the rewrite in order to push this off the fork license we have to rewrite a lot of the stats anyways right if we do then just go ahead and try to figure out something I like the way they're laid out but maybe we can make it better it's really hard to make it better but underlying ideas that we rewrite the code so that it's one last thing tied to the Apache license".

1. **The client's screen only.** `StatsScreen.kt`, `DayBars.kt` and most of `StatsFormat.kt` are gone, written again as `ui.stats` in `:sharedui`, with the sums in `:shared` (`StatsBoard`, `DayChart`, `StatWords`). `daemon/src/stats.ts`, its wire format and `data/Stats.kt` stay as they are, and may get a pass of their own (LATER L131).
2. **How it was written, and what that's worth.** From what the screen does, not from its code: the screenshots, `docs/PROTOCOL.md` and `protocol/fixtures`, this file, `docs/DESIGN.md`, `docs/FEATURES.md` and the tests' names, with a short spec in other words first, and without opening the three old files while writing. `data/Stats.kt`'s public shape was used, and `StatsScreenTest`, which the fork wrote, was read for what it expects. **This reduces what's copied. It isn't a formal clean room:** other agents have read the old code in this repository, this one read `docs/DESIGN.md`'s close description of the old screen, and the layout and words are deliberately much the same. Only a lawyer can say what counts, and nobody has asked one. `NOTICE`, `CHANGES.md` and the Apache licence stay as they are: the project is still a fork.
3. **What stays of the old file:** `compact`, `grouped` and `hoursSaid`, in a 38-line `ui/stats/StatsFormat.kt`, because `ui/session/` calls them and another piece of work is moving that folder. It was cut down by a script that listed only its declarations' names, and its bodies weren't read. They can go once it's moved, to `StatWords` (LATER L131). The words in `res/values` stay too: they're what the screen says.
4. **The numbers mean what they meant.** Nothing counted changed. No forecast and no rate was added, and no new figure from the wire. `AllStats` is untouched. A share is only ever drawn, as a split, from numbers that were already there.
5. **What changed in the design, and why:**
   - **A wide window reads across** (the owner's "fuller use"): one column under 720dp, two to 1120dp, three past that, in the same order, up to 1680dp. A chart that had one card's width has two of three columns and the row's height.
   - **Statistics on the desktop**, which is why the parts moved: a page under the top bar, across the window. They're about a server, not a session, so a list beside them would add nothing and take a third of the room. Its pill is a sixth button in the top bar: the bar now needs 1020dp for one line, not 920, and goes to two lines sooner, so a window around 600dp wide has a line less for what's under it.
   - **The hero's two notes are a small table.** "9h 2m by the clock" hid its number in a sentence at a different place each time; aligned, the three times can be compared at a glance. TalkBack still hears the sentences.
   - **The tokens by kind get a split on the track Claude's and Codex's already use.** What matters is that nearly all of it is cache, which four figures don't say until they're read.
   - **Today has no Busiest day.** It was today, with the hero's number.
   - **The hollow diamond at the top right is gone.** It sat still nearly always; a mark there now means a question is on its way, which also frees the width the logo needs.
   - **"Counted since" says what it's about:** "Phone, spoken and approvals are counted since 13 Oct."
   - **TalkBack hears times in words** in the hero, not `12h 3m`.
   - **A pointer over the bars reads a day**, as a tap does. **A failure says why** under "Couldn't load statistics".
   - **Tool calls list four at most**, chosen without the old file to compare to. **From 100 hours a time drops its minutes**, as the strings' own example `152h` suggested; a judgement call, and one line in `StatWords` if it's wrong.
6. **Older servers get what they got:** a missing `byAgent` is Claude's alone, a server without the range is told to update, one without the route too.
7. **Tests:** `StatsScreenTest` keeps its names where the behaviour is the same, with bodies fitted to the new code and new tests for the changes. `DayBarsTest`'s behaviours are now `DayChartTest`, plus `StatWordsTest`. Both of those run on both targets in `:shared`. The desktop has `StatsPaneTest`, through `FakeDaemon` over mutual TLS.

## One shared UI module, split by folder, with checks (2026-11-03)

The owner: "let's make sure that we are modularizing this correctly so shared components or whatever are properly architected I want to try to prioritize maintainability over all these different operating systems because I'll be adding a lot of features and customer ability". Of three ways, they chose one: "the option one is fine".

1. **One `:sharedui` module split by folder, with automated checks** (chosen). Simple to work in, and it can split later when build times hurt.
2. A separate module per feature: the strongest walls and faster builds at size, but too much build setup for one person, and too early.
3. Shared logic only, with each system drawing its own screens: it can't break another system, but every feature gets built twice, which is what this is meant to avoid.

The rules are in `CLAUDE.md`, "Architecture". `scripts/arch-check.py` and `:app:checkRuntimeClasspath` enforce them (`docs/PLATFORMS.md`, "The rules' checks"). Parts and state are shared; each system may lay them out its own way. Voice, the terminal, the camera, file picking and the widget stay per system.

## A Monitor is Working, a shell is a mark (2026-11-03)

The owner: "if no agents are running but there is a shell running then the list page says as complete but is it really complete or should it be [in] the working group". Offered a mark in Completed, with Monitors counting as Working: "option one plus [Monitors] and working". This changes "Background commands in the session sheet" 6 for Monitors only; plain shells keep it. What's measured is in docs/PROTOCOL.md, "Background commands".

1. **A plain background shell is a mark.** The session stays in Completed, as its turn really finished: a dev server left running for hours isn't work. The row says `1 shell`, `2 shells`, in the quiet ink, and nothing at none or once it has ended. A shell of unknown state isn't counted. Finished still comes when the turn ends, and nothing stays awake for it.
2. **A Monitor is Working,** because Claude Code will come back with what it hears. It's part of `Session.busy`, the one rule, so Home's counts, chips and order, the background notification and the chat's bar agree.
3. **Its own field, `monitorsRunning`, and `shellsRunning` keeps counting all of them.** An older app reads what it read before, and a newer app with an older server shows them all as shells. The chat's top bar stays `1 shell` for a Monitor (decision 3 above): one count for a one-line bar, and nothing new on the chat screen.
4. **It says it waits, not that it thinks:** "Waiting for its Monitor", the same words as "Waiting for its agents", on the card's line and in the status bar, with no Stop as for agents alone. The bar's time is how long the Monitor has run. With agents as well, the agents' words stand. Both a Monitor and a shell: Working, with `1 shell` for the shell alone.
5. **A persistent Monitor holds for 12 hours at most from its start, and so does one that states no time.** Then it stays counted as still running and the session goes to Completed with `1 shell`. 12 is the waiting agents' cap, a judgement: nothing has been seen running that long, and a session can't be taken off the list or finish while it's Working. Its stream ending, `TaskStop`, a Stop's list no longer naming it, or the session ending ends it sooner. A Monitor with a stated time ends then, and nothing survives a restart that the transcript doesn't support.
6. **What follows agents:** Stay awake (a sleeping server watches nothing, and the 12 hours bound it), the Finished notification, an automation's "finished", Remove from list and the asking first of a restart or a rewind. **What doesn't:** `backgroundRunning`, which is about a main agent Claude Code keeps busy, and measured a Monitor doesn't: the registry says `shell`; the usage spend rate and probe, as a Monitor spends nothing until it wakes Claude; an automation's Esc, which wouldn't stop one.
7. **The mark's place.** On the phone, after the card's chips, in words rather than a chip, on the row that's always there: the card is no taller. A card with an ask leaves it out, as its pills keep the room. On a narrow phone (320 dp, tested, with the baseline `home_card_shell_mark_narrow`) it fits beside the chip and the mode's words. Short of room the mode's words give way to their glyph, as they did; with several chips as well (AUTO, Codex, held prompts) on that width the mark is what gets cut, which wasn't tested. On the desktop, on the top line beside the short id, so the row is the same height.
8. **Not proven:** a real model's session (measured against the scripted provider, Claude Code 2.1.318); a real phone; Stay awake on a Mac, where it only applies; a persistent Monitor's 12 hours, tested with the clock moved and never lived through; the Agent SDK's sessions, which weren't measured. Codex's sessions list no background commands, so nothing here reaches them.


## A path alone on its line is a box (2026-11-04)

The owner: "paths should be in a box and press down copied like commands".

1. **A paragraph of a reply that is only a file path, or only paths, draws as a code block**, with the code block's own long press to copy. The message's menu doesn't open over it.
2. **It counts as a path with two folders or a `~/`,** so a lone `/compact` stays text. A path with a space in it isn't recognised.
3. **A path inside a sentence or a bullet stays where it is.** Boxing it would break the sentence up.

## No fingerprints or screen locks (owner, 2026-11-04)

The owner: "but don't add fingerprinting needed", then, asked about the existing ones (Bypass in the New session sheet, plugin installs, agent updates, the JSON tab): "yeah no fingerprint stuff".

1. **Every fingerprint or screen-lock prompt in the app goes.** `OwnerCheck`, the framework's `BiometricPrompt` and the `USE_BIOMETRIC` permission are gone. `scripts/arch-check.py` fails on them coming back (`no-biometric`).
2. **What stands in their place keeps the safety that wasn't the fingerprint.** Where a think-twice card or a confirm already came first, it stays, and pressing it now goes straight through. Where the fingerprint was the only step for something that loosens permissions, runs code or can't be undone, there's a plain one-tap confirm saying what it does. Nothing new where there's no real consequence: the owner wants speed.

   | Where | What it does now |
   |---|---|
   | The session sheet's mode, New session's mode, the switch sheet's mode: Bypass | The think-twice card, then it's chosen |
   | The automation editor's No asking | The think-twice card when it's picked, and the confirm below on every save |
   | The chat's Always, with Claude Code's rule | The Always sheet, with the rule and where it goes. Always allow answers |
   | The chat's Always, with no rule | **New confirm:** what Always means and the whole command |
   | Saving an automation with No asking or a shell step | **New confirm**, one for both, every save, with the commands whole. Then `confirmBypass`, `confirmShell` |
   | Browse outside projects, on | **New confirm** saying what it opens. Off asks nothing |
   | An agent's settings, loosening | The confirm saying what it allows |
   | Environment variables and raw JSON the server wants confirmed | The confirm with the server's words, then `confirmRun` |
   | MCP servers: adding, changing, approving, Undo | The confirm with the whole command, then `confirmRun` |
   | Plugins and marketplaces: install, update, adding, Codex's marketplace update | The confirm with the source, then `confirmRun` |
   | An agent's update | The confirm saying what changes, then `confirmRun` |

3. **The server's flags stay, and so does every rule of the API.** `confirmRun`, `confirmBypass`, `confirmShell`, `needsCheck` and `loosened` keep their names and their meaning, and a client still sets them after its confirm. Only the refusals' words changed ("Confirm it first."), so older clients and older servers still fit: both sides read the code, never the message. An older server's words still say "fingerprint" on the Environment variables confirm, which shows its message, until it's updated. Raw JSON's refusal never named it.
4. **The rules that stand, stand.** Bypass, `danger-full-access` and approval `never` can never be a default, and the server refuses them there. Bypass is chosen each time with its think-twice card. Allow only beside the whole command: the new Always confirm shows it uncut.
5. **With no case to show, Bypass doesn't go.** The think-twice card goes on without one for Auto if `incidents.json` can't be read. The fingerprint stood behind that for Bypass, and nothing does now, so Bypass stops there instead, on the phone and the desktop.
6. **The desktop.** It sent people to the phone because it had no fingerprint, and that reason is gone (owner's call, as "The desktop client's New session", 1, left it).
   - **Bypass in its New session form,** with the same think-twice card. Chosen each time, and never kept: not in what the form remembers, not after the form is put away, not on another server. Not for Codex.
   - **Always on an ask's card,** where the server offers it and Allow is offered. A confirm says Claude Code's rule and where it goes, or what Always means with no rule, then the whole command. It sends Claude Code's suggestion as it stands: the phone's sheet for editing a rule isn't on the desktop yet. A terminal's own dialog has no Always here.
   - Automations, an agent's settings and Browse outside projects aren't on the desktop at all, for other reasons, so nothing else was held back.
7. **What this doesn't touch.** The Android keystore key for the device's certificate never asked for the lock (no `setUserAuthenticationRequired`), and stays as it is.
8. **Notifications' Allow and Deny still need the phone unlocked, for now: the owner's to decide.** `setAuthenticationRequired` isn't a prompt the app raises and isn't what the owner was asked about: it's Android refusing a button on the lock screen, and it's the difference between someone holding an unlocked phone and someone holding a locked one. Taking it away would let anyone who picks up a locked phone press Allow, so it stays until he says otherwise. The widget's locked branch and the lock screen hiding the command stay for the same reason.
9. **The risk, stated plainly,** is in `docs/SECURITY-MODEL.md`, section 6: anyone holding an unlocked phone or at a paired device can now choose Bypass, install a plugin, loosen permissions or set a hook, with one tap, and that runs code on the server. The old check was only in the client.

**This replaces:** the fingerprint rules from before the fork (on "Always", on Bypass, and in the prompt that shows Always's rule); "Default mode for new sessions", 3, for why (Bypass still isn't a default); "What Always covers, and allowing several", for the fingerprint after the sheet; "The widget: Needs you", 4's last line; "The agents' settings, edited"; "Managing MCP servers from the phone"; "Plugins from the phone", 2, 3 and 7; "Environment variables from the phone", 3; "JSON mode", 4; "The desktop client's New session", 1; "Updating Claude Code and Codex", 6; "The session sheet's MCP tab", 10. In each of those a fingerprint now reads as the confirm. Those sections stay as they were written, and so do `docs/specs/spec-automations.md` and `docs/specs/workflows.md`, which are research.

## Permission rules, edited (2026-11-04)

The owner, of Claude Code's settings, where "Permission rules" only showed counts: "also expand on the permissions being able to add or edit, etc". And, on what it asks: "but don't add fingerprinting needed". This is the step "Rules in effect", 3, left for later. `daemon/src/agent-rules.ts`, `daemon/src/rule-text.ts`; the screen's parts are `sharedui`'s `ui/settings/AgentRulesParts.kt`.

1. **A screen, from the Permission rules row under "Also in the file".** See the rules by Allow, Ask and Deny, search all three, add, edit, delete, and move one between lists. The row keeps its counts and now opens the screen. With no file there's no such section, so the row stands alone: adding a rule is how the file gets made. Codex's says it has no such lists.
2. **User-level only:** `permissions.allow`, `ask` and `deny` of `~/.claude/settings.json`. Project rules aren't shown here. The screen says so and points at the session's sheet, which shows the ones in effect.
3. **A one-tap confirm, by the owner's choice, on the phone and the desktop alike,** as "No fingerprints or screen locks" has it for the rest. Adding to Allow, taking one off Ask or Deny, editing one, and a move towards Allow all loosen, so the server refuses them without `confirmed` (403 `confirm_needed`), with words saying what the change does. The app shows those words on the confirm. So nothing loosens by accident, and it stops nobody holding the device: `docs/SECURITY-MODEL.md`, 25. Tightening asks nothing. Undo is judged the same way, since undoing a tightening loosens. The desktop does all of it too, so it isn't sent to the phone.
4. **A broad rule says plainly what it does.** `Bash`, `Bash(*)`, a program that runs anything (`Bash(python *)`, `sudo`, `ssh` and so on), `Edit` or `Read` of everything, `WebFetch`, a whole MCP server. It's a judgment from a short list, in `broadWords`: a rule off the list asks as any Allow does.
5. **What Claude Code does with a rule, measured** on 2.1.317 and 2.1.318 in a throwaway home with a scripted API:

   | | |
   |---|---|
   | Precedence | Deny beats Ask, Ask beats Allow, whichever is the wider (`ask: [Bash]` over `allow: [Bash(x)]` asks; `deny: [Bash(x)]` over `allow: [Bash]` refuses) |
   | `deny: [Bash]` | The tool is gone: "No such tool available" |
   | A bad rule (`Bash(`, `bash`, `Bash()`, `WebFetch(https://x)`, a number) | Skipped alone, silently at the start of a session, listed by `claude doctor`. The rest of the file holds |
   | A list that isn't a list (`ask: "x"`) | "Files with errors are skipped entirely", and an interactive start stops on a dialog. So a change here refuses to touch that list |
   | A file that isn't JSON | No rules from it, nothing said in print mode |
   | Spaces round a rule | It's malformed, so the server trims what's typed |
   | `Write(path)`, `Glob(path)` | Accepted and never match; `Edit(path)` or `Read(path)` do |
   | A running interactive session | Takes a change at its next call, even between two calls of one turn, in Allow, Ask and Deny alike. On both versions it still had the old rule straight away and at 500 ms, and had the new one from about 1 second, with the file quiet beforehand. Taking a rule off Allow and calling 5 seconds later asked every time: 12 of 12 on each version. A first version of this measurement showed a session stuck on the old rule, but that stopped once the script waited for the permission dialog to close before typing again. Most likely its typing was answering the dialog, though that wasn't proven |

   The screen says: "A running session takes a change within a few seconds, from its next call." Not measured: a session under the SDK, or `claude agents` jobs.
6. **The check is Claude Code's own, written out again** (`Tke` in 2.1.317's binary) because no command answers for one rule. `test/rules-e2e.test.ts` holds it to what `claude doctor` says it skips, so a Claude Code that moves fails that test here, though not on CI, which has none. **A bad rule is refused with why, and can be kept with Save as typed**, for a syntax newer than the check. A rule that the check accepts but doesn't know the tool of is saved with a note. Refusing outright would have been simpler, but then this screen could be wrong about a newer Claude Code with no way round it. A bad Deny rule silently does nothing, which is why it isn't simply accepted either.
7. **What other lists override is said on the row, only where it's sure:** the same rule, a whole tool, a whole MCP server. Overlapping patterns aren't worked out, so a row can be overridden and not say.
8. **Secrets stay on the server.** Rule text can hold a token, so each row goes through `maskedRule`: what a tool row masks (`Secrets.maskCommand`, now also on the server as `maskCommandLine`) plus `maskText`. Each secret is a numbered placeholder, `<hidden on the server 1>`, raw JSON's words. Whatever keeps a placeholder keeps the secret; one that rule never gave out, or `•••`, is refused. Move and delete send no text. Search only sees what's shown.
9. **One writer.** `PUT /v1/agents/settings` with `rule`, through the same open, write, hash check, backup and Undo as any other key, split out as `openForEdit` and `writeEdit`. `jsonListEdit` changes only that element's bytes and compares what comes out. A link is refused and its rules are still shown; `file_changed`, read-only and the rest are as for any key. There's one Undo for the file, and a rule's is offered only on this screen.
10. **Codex has no such lists, and its screen says so.** Measured on 0.164.0: `approval_policy` and `sandbox_mode` are on its settings, and `~/.codex/rules/*.rules` holds Starlark, `prefix_rule(pattern=[...], decision="allow" | "prompt" | "forbidden")`, which `codex execpolicy check` reads. Those are programs, so an edit would mean parsing a language, and their text can't be masked with any confidence. Only how many files there are is read. `default.rules` is in its binary; a running Codex reading that folder wasn't watched, as a turn needs an account.

## One starting mode, the agent's own (owner, 2026-11-04)

The owner, on Claude Code's settings screen: "new sessions section seems redundant now that you can set their[s] in the json settings UI." This replaces "New sessions start in, per server and agent", which kept the value in the daemon and weighed the agent's own file and said not this: one release on, two rows that sound alike were worse than what that weighing feared. Each of its reasons is answered below. Bypass's rules, and "Loosening asks" in "The agents' settings, edited", don't change.

1. **The agent's own setting is the one source.** Claude Code's `permissions.defaultMode`; Codex's `sandbox_mode`. The daemon reads it from the user-level file (`daemon/src/start-modes.ts`, through the fixed list in `agent-settings.ts`, with its care: a regular file, capped, a link followed, only this key used). **The snapshot's `startMode` stays**, so the phone's sheet, the desktop's form and the switch sheet need no extra call, and older apps keep working. A change reaches clients as `{t:"claude"}` or `{t:"codex"}`: at once from a route here, within about 3 seconds from a terminal or by hand. Only a stat runs on that tick until the file changes.
2. **Safety: a form opens only on what it can honestly start.** That file can hold anything, and the agents write it. Claude Code: `default`, `acceptEdits`, `plan` and `auto` open as themselves; `bypassPermissions`, `dontAsk`, `manual`, a word it doesn't know, or a missing, malformed or unreadable file open on Ask. The client checks again as it reads. **A form always names its mode**, so the Ask on screen is what starts: `start-mode-e2e.test.ts` runs the real Claude Code with Bypass in the file and sees it stop to ask, and its control, naming no mode, sees the same file run the command unasked. Bypass stays chosen each time.
3. **Codex, mapped honestly, and it does fit.** Its keys are `sandbox_mode` and `approval_policy`; the form offers Read only and Can edit, and a thread from here always starts with `on-request`. So `sandbox_mode` says which, and `approval_policy` only guards it: **Can edit only from `workspace-write` with approvals `on-request` or not set**, which is exactly what the thread will do. Everything else is Read only: `danger-full-access`; `never`; `untrusted`, as the thread would ask less than the file says; `on-failure` and a table, which it can't place. So no Codex row stays. A terminal's `codex` still follows `approval_policy` as it always did; a thread from here doesn't.
4. **Editing the row keeps "Loosening asks" as it is:** the one-tap confirm saying what it allows, tightening asking nothing, from `loosens()` on the server. Nothing's weaker. **Can edit on Sandbox asks**, as it always did on that row; the removed row's Can edit asked nothing, and that's gone with it. So a terminal's `claude` following the row is no longer "more than he asked for": it's what he asked for, one setting, and the row says so: "in a terminal, in this app and on the desktop client". A file that's a link still can't be written, which the row already says; it can still be read.
5. **A value set in v0.27.0 is dropped, not moved.** Writing Auto into `settings.json` for him would be loosening asks without the check, which point 4 forbids. `settings.startModes` goes when the daemon starts, and the phone's `newSession.startMode` and `newSession.startModeOwed` when the app starts. **What he sees:** after updating, New session opens on what the file says, Ask if it says nothing, and Codex on what its file says, Read only if nothing. If he'd set Auto, the sheet opens on Ask until he sets Auto once on Starting permission mode, through its confirm, once per server. The app shows no notice about it.
6. **Older apps and servers.** An app from v0.27.0 reads the snapshot's value as before. Its row's `POST /v1/claude {startMode}` or `POST /v1/codex {startMode}` answers 400 `start_mode_moved`, whose words it shows, and writes nothing, so an older app can't loosen through it. Its one-time `moveStartMode` answers 200 with nothing changed, or it would try again at every snapshot, and its old value then goes. Beside a real field each is ignored, as any unknown field is. A newer app on v0.27.0's server opens on what that server kept, which the row here doesn't reach until it's updated; on an older one, Ask, and Codex's last mode on that device.
7. **A project's own settings** can override `defaultMode` in a terminal. A form uses the user-level value and names its mode, which outranks a project's (`start-mode-e2e.test.ts`, both ways), so the row says the override is a terminal's.
8. **Accepted:** `auto` or `workspace-write` written to the file by hand, by a terminal's `/config` or by an agent's own session opens a form on it with no card: those writers ask nothing, it's on screen before Start, and it's no wider than the row. `docs/SECURITY-MODEL.md`, risk 17. Picking Auto in the form still asks.
9. **Not run on a real phone, or a real server with a real login.** Codex's own binary wasn't run against these files; its keys and what they do are from "The agents' settings, edited".

## "Also in the file", only what no row manages (owner, 2026-11-04)

The owner: "also there's the plugins, mcp, etc sections in json settings section for listing these but that's redundant too since you can actually config and set all those above", and of a screenshot of it, "so plugins and mcps can go".

1. **Removed:** Plugins and MCP servers from Claude Code's card; MCP servers from Codex's; and the card of MCP names shown when `settings.json` isn't readable (`file.mcp`), since the MCP servers row is there whatever the file's state and its own screen says when `~/.claude.json` can't be read.
2. **Kept, as nothing else shows them:** Permission rules (the counts) and Hook events (the names) on Claude Code's; Projects on Codex's. So the section stays, with its heading, wherever the file reads.
3. **The hidden count stays true.** It counted plugins', MCP servers' and hooks' names as one number, so most of it would have been about names no longer listed. `hiddenHooks` is the hook events' part, and it's what the card says. Codex's only counted MCP names, so its line goes. An older server has no such count, so nothing's said there rather than a total that isn't about this list.
4. **The wire doesn't change for older apps:** `plugins`, `mcpServers`, `hidden` and `claude.mcp` are still sent, and this app still parses them. This replaces only what "The agents' settings, viewed", 8, says the row shows: what the server reads and how stands.

## A message after a command, and changing a waiting message (2026-11-04)

The owner, on a session that ended up as one COMMAND row: "something weird happened when I tried to do a slash clear command I think it cleared but then when I try to type in a second message it combined the clear with the message maybe I'm not really sure but it's in a weird State now". And: "when a message is queued up I should be able to long press it and then either delete it from the queue or edit it before it gets sent if I'm editing it shouldn't be sent". What's measured is in docs/PROTOCOL.md, "A command and the words after it", "After /clear" and "Taking a prompt out of the queue".

1. **The rule: a message sent after a command never becomes that command's arguments and is never lost.** Each runs as its own turn, in order. The server enforces it, so an older app gets it too.
2. **`/clear words` is `/clear`, then the words as a message.** Claude Code records the words as `<command-args>` and drops them, which is exactly what the owner saw. The phone's "/" list makes that text (a tap puts `/clear ` in the box without sending), and so does a send that came back ahead of what was typed. The same for commands with no use for words (`/context`, `/usage`…). Claude Code does offer `/clear [name]`, and that's given up: `/rename` names a session, and a lost message costs more than a title. `/compact keep the names` and a skill's task stay arguments, because that's what words on that line mean there.
3. **A command waits in the server's held line while Claude works, not in Claude Code's queue, and so does what follows it.** Claude Code gives messages to Claude when a step ends and runs commands when the turn ends, so `/clear` then a message ran the message and then wiped it. `/clear` while Claude works doesn't stop the turn, as it never did: the turn finishes, then `/clear`, then the message.
4. **After `/clear` a message goes on in the emptied conversation.** It used to resume the old one in a second terminal, the opposite of what was asked. For 10 minutes the old session's prompts go to the new one and the client moves there with the answer; after that, writing to the old one resumes it from History as usual. The 10 minutes is a judgement: long enough for a person still on that screen, short enough that History still works. The phone doesn't move by itself the moment `/clear` runs, as nothing new goes on the chat screen unasked.
5. **Three kinds of waiting message, one long press.** The phone's offline queue, the server's held line and the session's queue all offer Edit and Remove in the same menu, and a right click does it on the desktop. Words go in an edit sheet, the existing pattern, not the message box, whose words would mix with what's being typed.
6. **Claude Code's queue can honour it, by taking all of it out.** It has no way to reach one entry: Up gives back the whole queue. So all of it comes out and what stays is typed back in, in order. Nothing else was invented: holding every message on the server instead would have changed when Claude reads them, as a queued message reaches Claude when the step ends.
7. **Being edited is enforced where the sending happens,** not on the screen: `drain` in held.ts and `due`/`sending` in OfflineQueue skip it, and what's behind it waits behind it. It's asked for before the sheet opens. It never times out: an owner mid-sentence shouldn't have it sent for them, so a client that vanished leaves it visibly "Being edited" for any client to finish. It survives restarts of the app and the server. Closing the sheet any way but Save lets it go as it was.
8. **A choice that comes too late says so in the chat,** a line on every client, rather than failing quietly: "That message had already gone to Claude, so it wasn’t changed."
9. **Not proven:** a real phone's long press, a real model (the scripted provider with Claude Code 2.1.316 and 2.1.318), a `claude agents` job's queue being edited (its `/clear` order is tested), and the Agent SDK's line (Codex's is tested, through its fake). "NEEDS YOU" on the owner's session wasn't reproduced: here that session reads idle after a minute and more.

## The desktop's session screen (2026-11-04)

The owner: "have agents keep going for 0.28", working through desktop parity with the phone, with maintainability across operating systems first: a feature is built once. So the phone's code moved to `:sharedui`, and both use it.

1. **Moved, not copied:** the chat's list and items, the status bar, the top bar, the session sheet and its tabs, a message's menu, the "/" list and attachments. `ChatPane` no longer mirrors `SessionScreen` (LATER L130 is gone).
2. **Parts shared, layouts each system's:** the phone's screen and the desktop's pane each lay the same parts out. The sheet's content is one; the phone opens it as its bottom sheet, the desktop beside the chat from a window 1560 dp wide, over it below that. 580 dp, so all its tabs show: a mouse can't drag a row sideways.
3. **A mouse and a big window, modestly:** the other button opens a message's menu, a selection's own menu held back; Ctrl+I opens the sheet and Escape puts it away; Tab puts the best match of the "/" list in; Ctrl+V takes a picture from the clipboard. No new tooltips: a pill already lights under the pointer.
4. **Bypass stays off the desktop, and Always says to use the phone:** `UiOwner` is the fingerprint on the phone and on the desktop a check that can't pass, as "The desktop client's New session" chose. The owner has since said "no fingerprint stuff" (CLAUDE.md, 2026-11-04), which another branch is carrying out: what replaces it there replaces `UiOwner`. This branch didn't decide that.
5. **What's not here says where it is:** the desktop's `Opener` says a file, a preview, a terminal, an agent's own screen or another provider is on the phone.

## Sending never moves the chat (2026-11-04)

The owner: "if I scroll back somewhere and then try to send a command it'll automatically scroll all the way to the bottom I don't want to do this allow me to be able to send messages but it'll stay where I'm at the latest I can with this what's the latest button that appears".

1. **On both clients, a send leaves the chat where it is.** Scrolled back, the owner stays there, the message goes out, and Jump to latest stays on offer. At the end, following carries on as before.
2. **Every way of sending:** the box, voice, a quick prompt and Compact, Replace on the terminal's text card, and Allow & retry in the session sheet. None of them turns following on now.
3. **What still goes to the end:** opening a session, Jump to latest, and scrolling down to the end by hand. Continue on a paused session and a limit card's move to another provider or model do too: those are the owner asking to carry on and see it, and they were left as they were.
4. **The keyboard and a growing box** only move a list that's following already.
## CI's Android job, split in two (2026-11-04)

The owner: "is there a way to make to see how fast her for the Gradle takes almost 14 minutes maybe like a parallel runs split it in half". The one Gradle step took 816 s on GitHub.

1. **Two jobs side by side:** `phone` (the app and its tests) and `desktop` (`:shared` on both targets, and the desktop app). Nothing is dropped. `build` stays as a job that passes only when both do, so anything that looks for that name still finds it.
2. **Three desktop test classes at once.** GitHub's standard runner has 4 CPUs and 16 GB. Four forks were no faster here, and three leave a CPU for Gradle.
3. **The slowest classes go first.** Gradle deals classes to forks in turn, whatever their size. In alphabetical order, the longest fork at 2 forks would hold 93% of the work and at 4 forks 50%, worked out from one class's times. Passing the slowest first is what made more forks pay: about 310 s of wall time against 720 s for one fork, both on 4 CPUs of a machine busy with other work.
4. **The phone's tests stay in one process.** Two forks saved about 50 s of a job of several minutes, and in 8 repeats two failures came that aren't on the list of known flakes. Nothing shows the forks caused them, and it isn't worth finding out for 50 s.
5. **`org.gradle.parallel` stays off.** With the configuration cache, Gradle already overlaps tasks: `:shared`'s two test tasks took 99 s of wall time for 162 s of tests. One run with it against two without was too little, on a loaded machine, to show a gain.
6. **One cache, saved by `phone`.** `cache-provider: basic` has one key for all jobs, and the first to save wins. The desktop job on the phone job's cache needed 78 MB more; the phone job on the desktop's needs about 1 GB. So `desktop` only reads. `android-release.yml`'s `apk` job has the same key and may save first on `main`; that isn't new, and what it costs is only known from GitHub's logs.
7. **`:shared:compileKotlinDesktop` and `:desktop:compileKotlin` are no longer named.** Other tasks need them anyway: a dry run lists the same tasks with or without them.

### Not proven

These times are from a machine shared with other work, at load averages from about 13 to 49 on 12 threads. Nothing here has run on GitHub, so whether it reaches half is only known after the first push. `verifyRoborazziDebug` isn't in this workflow, and wasn't before.
## Every setting, from the agents' own schemas (2026-11-04)

The owner: "I want to be able to fully edit the settings from the ui". Offered three ways, he chose: every key gets a control, generated from Claude Code's schema, grouped, with search; the current rows keep their plain wording; complex settings open a small JSON editor for just that key. And, once it was under way: "but don't add fingerprinting needed".

**This reverses "a fixed list, on the server"** in "The agents' settings, edited", and it adds an exception to "Running new code needs the fingerprint" for this form alone. The fingerprints elsewhere stay as they are: Bypass on the sheet, plugin installs, agent updates, the JSON tab.

**What still protects things, all on the server:**

1. **One reviewed table** (`daemon/src/agent-settings-classes.ts`) says what each key takes. `test/agent-settings-form.test.ts` fails on a key of the shipped schema that isn't in it, so a refresh brings nothing in unread. A key the table has never heard of, in a file from a later agent, asks.
2. **Whatever loosens a permission, runs code or changes what's reached wants a plain one-tap confirm saying what it does,** and the server refuses without the flag that says it was given (`confirm_needed`). No `OwnerCheck`, so the desktop can do these too. That's a promise about the client's honesty, not a check on a person: `docs/SECURITY-MODEL.md`, 25.
3. **`loosens()` still decides the permission keys,** each way: tightening asks nothing.
4. **Permissive values aren't offered and are refused, confirm or not.** `bypassPermissions`, `delegate`, `rc`, `never`, `danger-full-access`: the form offers what the list offers, and `classify()`, the JSON tab's, catches a dangerous key nested in what an editor sends. A file holding one shows it, can move off it, and Undo won't put it back.
5. **Secrets stay masked,** by the JSON tab's classes and placeholder. Helper commands (`apiKeyHelper`, `awsAuthRefresh`, `awsCredentialExport`, `gcpAuthRefresh`, `otelHeadersHelper`, `processWrapper`) go further than the JSON tab: their whole text stays on the server, whatever it looks like. A mask sent back changes nothing, and one anywhere else is refused. Logs name the key and never its value. `hooks` and `statusLine` commands are shown as the JSON tab shows them, with what looks secret kept back, since editing them is the point.
6. **The same writer.** `commitEdit` in `agent-settings-edit.ts` is the list's own: those bytes and nothing else, the hash looked at again last thing, the backup, one step of Undo, a link refused. The form has no file code of its own.

**Which schema, and how it matched the real program.** Claude Code's is SchemaStore's `claude-code-settings.json` (142 top-level keys), Apache-2.0 as that repository is, with no licence of its own in the file. It's a copy in `daemon/src/schemas/`, refreshed by hand with `scripts/refresh-agent-schemas.sh`; nothing fetches it at run time. Measured against Claude Code 2.1.318 with `claude doctor` in a throwaway home, which names each invalid value, and against the binary's own settings object by name:

- 18 keys of the schema aren't in that object. Of those, 4 appear nowhere in the binary: `permissionExplainerEnabled`, `skippedMarketplaces`, `skippedPlugins`, `teammateDefaultModel`. 4 are in its global config instead: `autoConnectIde`, `autoInstallIdeExtension`, `diffTool`, `externalEditorContext`. These 8 are marked `notRead`, and the row says it may do nothing. The other 10 are checked through its feature tables or mentioned elsewhere.
- 64 keys are in the binary's object and not in the schema (`autoDreamEnabled`, `modelSettings`, `timeFormat`, `quietHours` and more). They aren't offered: its own descriptions aren't ours to ship, and several look experimental. One already in a file shows as a JSON row that asks. `docs/LATER.md`, L131.
- `permissions.defaultMode`: the schema lists `delegate` and `manual`; the binary's own error lists neither. The list's values are what's offered.
- Every value the form offers, `doctor` accepts (`test/settings-form-e2e.test.ts`). That proves it reads as valid, not that each does what its description says.

**Who holds the catalog: the daemon.** It's beside the installed agent and it decides, so an older server has no form and today's list goes on. **Not in `GET /v1/agents/settings`, as first expected:** that's read again after each change and by several screens, and the rows' words came to about 50 KB. It's `GET /v1/agents/settings/form`, and an older server's 404 says so on the screen.

**Codex: a real schema, so the same form, as far as is honest.** `codex-rs/core/config.schema.json` at tag `rust-v0.164.0`, Apache-2.0, 103 keys, the same version as the installed 0.164.0. Plain values at its top level get controls. Tables and lists show only that they're there, with no value and no editing, because the TOML reader can't see inside to mask ("JSON mode", 10).

**Enterprise-only keys are hidden, and read-only if the file has them,** with the server refusing a change (`managed_only`). A person can't get anything from them outside a managed install; `doctor` itself says so of `managedMcpServers`. The JSON tab can still take one out. Where the schema says "(Managed settings)" without "only" (`enforceAvailableModels`, `sshConfigs`, `strictPluginOnlyCustomization`), they're treated the same, though that isn't measured.

**What has its own screen stays there:** `permissions.allow`, `ask` and `deny`, MCP's approvals, Plugins, Environment variables, Effort by model. The row points there, sends nothing of the value, and the server refuses it here. `enableAllProjectMcpServers` has no screen and asks as running code. Permission rules' row opens the JSON tab until that screen lands.

**When it applies:** the rows the app has checked keep their words ("The agents' settings, edited", 7). Every other row says it isn't known. Nothing else was measured.

**User scope only.** A project's and a local file are the JSON tab's. `docs/LATER.md`, L132.

## The owner's answers on 0.28's open questions (2026-11-04)

1. **`/clear`, `/reset` and `/new` in the "/" list send at once**, and the client moves to the session the conversation went on in. "send it at once and move to the next session".
2. **An automation's session isn't carried on after signing in.** Its run was already recorded as failed. "don't continue those".
3. **Read aloud's hint says "the server's voice".** Servers are Linux now.
4. **Kept as they are:** taking Claude Code's queue out and typing back what stays; notification buttons needing an unlocked phone; Continue and a blocked call's move still going to the bottom; 10 minutes of following `/clear`; "Being edited" with no timeout; `/clear [name]` from a client's box going as a message; the logo keeping Home's filter and sort; no logo on Settings' sub-pages.
5. **For later:** LATER L140 to L143.

## A mode change says what happened in the sheet (2026-11-04)

The owner: tapping a permission mode on a phone "does nothing". The session sheet is its own window, over the toast's, so a refusal's words were drawn behind it.

1. **What a mode change has to say shows under the picker,** in the sheet, in the server's words, on both clients.
2. **The server logs a refused change by code**, with the mode and no words of the session's.
3. **Measured on real Claude Code 2.1.318:** every change on a shared terminal and on a job works in under a second. Right after it starts, the box isn't drawn yet and the change is refused as "showing something". `mode-switch-e2e` holds it. The owner's report was on another server, so what it refused there isn't known.
4. **Every other message reaches a card too.** A pop-up's window draws the app's message at the top of its card, on both clients (`PopupWindow`, `components/Popups.kt`), whichever screen said it and from where, for as long as the app shows it. A tap puts it away. The app's own timer and words stay the one source, and a message still up when the card closes carries on in the app. LATER L147.


## The session sheet starts with the mode, and the working panel opens higher (2026-11-07)

The owner, of the session sheet: "don't need session title, folder, date in the top here in this session menu. the mode, model, etc should be the first thing". Of the working panel over the chat: "make this menu that pops up a little bit higher so I can see more information in it when I expand it".

1. **The session sheet opens on its summary line** (the mode, the model, the agents, what's blocked), then its tabs. The session's name, folder and short id are gone from its top: the chat's top bar has them, right behind the sheet. On both clients, as the sheet is shared.
2. **The opened working panel may take 65 in a hundred of the room between the header and the box,** up from half. Its other rules stand: the box is measured first, a short screen still gets the folded bar and a row, and it never takes more than is left.
3. **The session sheet keeps one height from tab to tab** (the owner: "doesn't stay the same height when you change tabs it should"): a sheet's most, 640dp, shrunk to fit a short screen or the keyboard. Each tab's parts fill it and scroll in it, so a short tab leaves room under its parts and Close doesn't move. Beside the chat on a desktop, the panel already fills the window's height, and its Close stays at the bottom too.

## Statistics and send later, from code written from a description (2026-11-08)

The owner is replacing the Statistics client with code written separately from a description, to reduce what derives from the Apache-licensed original, in a new plain report design, and is adding send later.

1. **The modules are kept as they came.** `ui.activity`, `data.activity`, `ui.later` and `data.later` differ from what their authors wrote only in `package` and `import` lines. What's wrong with them goes back to the authors, and the connecting code (`ActivityHost.kt`, `LaterHost.kt`, `StatisticsScreen.kt`, `ActivityPane.kt`) is written around them.
2. **`data.later` and the activity report's `State.kt` are in `sharedui`, not `shared`.** They use Compose's `Composable`, `remember` and a composition local, which `shared-no-ui` doesn't allow in `:shared`, and the check wasn't to get new entries. `:shared`'s side of send later is the hub's calls, in the server's JSON.
3. **A long press on Send opens the send-later chooser** when the box has words and no files. It takes the place of holding Send to dictate more while that's so, on the phone's chat only. The new session sheet's mic is unchanged.

## Send later takes files (2026-11-08)

The owner: "add attachments yes with inline screenshots and explicit attachments". Connecting code only: the modules above stay as they came.

1. **A waiting message can carry files**, pasted or picked, and can be files alone. The chooser is offered once every file is on the server: not while one uploads or after one failed, as a normal send waits for them. This replaces "and no files" in the decision above.
2. **The server keeps them as the mentions a normal send would type,** in the item's text, because the store has one text field and can't be changed. Clients only ever see `text` and `files` apart. The store trims what it keeps, so delivery builds the prompt again: a prompt of files alone has to end in its space.
3. **A file that has gone stops the message going.** A message is never delivered without a file it was given. It's a refusal, retried and then failed as any other delivery is.
4. **The 30-day cleanup leaves files a message still needs,** a repeating message for as long as it repeats, and stops once the message is sent or cancelled.
5. **Words can't be blanked from the detail.** The controls' editor saves only non-blank text, so a message with files and words keeps some words unless it's cancelled and made again. The server allows it (`PUT` with `text: ""`). What's wrong with the module goes back to its authors.

## Automations are gone (2026-11-08)

The owner, of removing the Automations feature: "also do the automations now". Send later (hold Send: `daemon/src/deferred/`, `ui/later/`) replaces it, and the owner wanted the feature out entirely, server and both apps, so that nothing of it is left to carry the original's licence: this was deletion, not rewriting.

1. **Removed:** `daemon/src/automations/` and its routes, the `automations` snapshot key, its socket messages (`automation`, `automation.removed`, `automations`, `run`), the scheduling, webhook and GitHub triggers, automation hooks, the fire command (`hypernova automation fire`) and the runs' sessions and notes; on the apps the Automations tab, the editor, templates, run timeline and ask cards, its notifications, its strings, glyphs, tests and screenshots. Home's tabs are Sessions, History and Settings, three equal cells.
2. **A session an old automation started is now just a session.** It keeps its history; it has no AUTO chip, no folding of runs in History, and an old run's `allowedTools`, system prompt and Codex `approvalPolicy` are no longer read, so it asks like any other session. The sign-in check that left automations' runs alone is gone with it: a session signing in again carries on as any does.
3. **The server's old files stay and are ignored.** `<support>/automations.json`, `automation-runs.json`, `automation-secrets.json`, `automation-hooks*.json` and `<support>/bin/hypernova` are not read, moved or deleted.
4. **An older app:** it reads a snapshot without `automations` as a server with none (`AutomationWire.fromSnapshot` is null, and the tab says so), so nothing older breaks and the key is simply gone. `{t:"run"}` and the other removed messages it no longer gets; the routes answer 404.
5. **`{t:"note"}` stays.** `deferred-link.ts` tells clients a waiting message can't go through it and is a read-only product here, so the message keeps its shape, with `automationId`, `runId` and `ask` null. `data/ServerNotes.kt` is all that's left of it on the clients: a banner in the open app, else a notification (a channel of its own, "Waiting messages"; `Notice.Kind.Later`, a switch of its own under Which notifications, replacing Automations). The notes no longer catch up on reconnect: send later never put them in a snapshot.
6. **Decided while removing, for the owner to overrule:** a provider's "Costs money" switch and the Free chip went too, as only automations read them (an older `paid` in `providers.json` is ignored); `confirmPaid` on a model switch is separate and stays. The `PreCompact` hook is no longer installed; on an install from before it stays until the integration is next set up, and answers nothing. `moveSession`'s `noFork` and its "typing" check went with the one caller that used them.

## Usage in a pop-up on Home, and the new bottom navigation (2026-11-08)

The owner, on Home: "instead of having this at the bottom of the list make a new button at the top bar for usage that you can click as a pop-up for usage will probably end up putting a bit more details in this but for now just move this data that's at the bottom for usage into the pop-up with the button".

1. **The cards moved, nothing was added.** The same `UsageCard` and `CodexUsageCard` (`AllUsage`'s, every computer's with All servers) in a `GlassSheet` opened by a round button at the start of Home's top-bar buttons. The sheet draws no heading: the cards' seams say what it is, and a second "Usage" over a card titled Usage only repeated it. More detail waits for the owner (LATER L149).
2. **Nothing jumped to the cards.** `usageIndex` and `AllUsage.jumpTo` had no caller: only their own test reached them, and the code that once scrolled to a card was already gone. They are removed, and no jump opens the pop-up because none exists. The account banner still scrolls to the account card, which stays in the list.
3. **The bar keeps its way of giving way, with one step more.** The five 40dp targets don't squeeze and nothing runs over the mark. New session still steps down to its plus. Below that the buttons scroll sideways, New session first in view, as the chat's usage strip does; the 8dp before the chip goes first, so a 360dp phone at the usual font shows every button whole. On 320dp the usage button starts out of view until the row is dragged, and nothing hints at it. At 320dp the four buttons before this already ran about 9dp into the mark's target.
4. **The bottom navigation** (`ui/nav/BottomNav.kt`) was written in a sealed sandbox from a description, as Statistics and send later were, and came in with only its `package` and `import` lines changed. Its look is the phone's, in `home/TabBar.kt`: `HN.ink`, `HN.inkMuted`, `HN.accent` at 14%, `Type.small`. So the tabs are now sentence case at 13sp, not 10sp tracked caps, as the description says. The old `HomeTabBar` is deleted. The desktop has no such row and isn't changed.

## Notifications for all servers only (2026-11-08)

The owner: "remove custom notifications for each server only do all servers". This takes the per-server part out of "Which notifications"; the rest of that decision stands.

1. **Removed:** Same as all / Custom / Off, Off included, the row on a server's own page and its words. `NotificationPrefs.allows(kind)` no longer takes a server: the master, then the group's switch, whichever server a notification is from.
2. **Anyone who had a server on Custom or Off now follows the all-servers switches.** What was saved is not read, and `notifyServers` is removed from the phone's preferences the next time the app starts. So a server that was Off can start notifying again, and that's what was asked for.
3. **The warning stays.** Turning off Needs your answer or the master still asks first. As before, with no server paired there's nothing to ask about. The server's name is gone from its title, as there's no one server to name.
4. **A notification no longer carries its server for the switches' sake.** Clearing the shade only needs its kind. One already showing from an older version still clears by its kind.
5. **The desktop's alerts** follow the same switches, as they did.
## Usage without cards (2026-11-08)

The owner, on Home's usage pop-up: "probably need to redesign this to get rid of the license tie in so just like the simple sections and a divider instead of cards to make it look different".

1. **The pop-up's content is a new part, written elsewhere and kept as it came.** `UsagePanel` (`ui/usage/` in `sharedui`, its tests in `:desktop`) was written in a sealed sandbox from a description, as Statistics, send later and the bottom navigation were, and came in with only its `package` and `import` lines changed. `UsageCard` and `CodexUsageCard`, and what only they used, are gone. `AllUsage`, which picks the sections, and the `data` models stay.
2. **What it's fed is the cards' own facts** (`usageSection`, `home/UsageCards.kt`): the slots, `Usage` and Codex's usage, the 5-hour rule, each model's week as a row, the existing words for waiting, signed out, stopped and no numbers. A reset goes on a row only when it's real: stand-ins (`Usage.known` and `weekReported` false) have none, so no made-up day or reset line.
3. **Over or under pace stays, and "Runs out" is gone.** The first version also said `Runs out Sat at this pace`, which is what "No estimate of when usage runs out" (2026-11-01) took away. The owner, asked, 2026-11-08: "keep over under pace". `Day 3 of 7` and `5% over pace` are arithmetic on the window, and no date is forecast.
4. **What's different from the cards:** an offline computer's section isn't dimmed (the panel has no per-section dimming; its place still says offline); a signed-out Claude shows no rows rather than the dashes (the panel can't draw "no number", and 0% would be false); Codex limited with no window at 100% says "Limited" as its note; the words are the panel's own in English ("Day 3 of 7", "Resets"); and a real time is shown for each reset, not just a countdown.
5. **Tests:** its snapshots (`home_usage_popup`, `home_usage_popup_both`) draw the sheet at a fixed moment, as a snapshot may show no clock made from real time. `home_codex_usage` went with the card.

## Scheduling a new session (2026-11-08)

The owner: "have another agent start on the general automation stuff that we agreed upon". This is the rebuild of Automations' first part (LATER L148): a message that waits on the server can start a new session instead of going to one, from a held Start, and one page lists everything scheduled. Built from the sealed modules' new versions (the store and the controls), which came in with only their `package` and `import` lines changed; the connecting code is `deferred-link.ts`, `http.ts`'s `startNewSession`, and `ui/later/LaterHost.kt`. No steps, no webhooks, no Automations tab, and a session started this way is an ordinary session.

1. **Confirming Bypass.** The route New session uses has no confirmation field of its own: the app's think-twice card is on the client, and `POST /v1/sessions` takes `bypassPermissions` as given. A scheduled new session runs with nobody there, and the owner's rule for anything that loosens permissions is a confirm the server requires, so `POST` and `PUT /v2/deferred` ask for `confirmRun: true` beside `bypassPermissions` (403 `confirm_run` otherwise), the field the other confirmed routes use. The app sends it only after the same think-twice card. `POST /v1/sessions` is unchanged: that wasn't asked for.
2. **`permissionMode` null** is the mode a form would open on (`start-modes.ts`), so a scheduled new session names a mode and never takes a Bypass that's only in the owner's settings. A mode outside Claude Code's five or Codex's two is refused when it's scheduled, not when it comes to go.
3. **MCP servers.** Implemented afresh from "What an automation may start", without looking at the old code. Each start works out which servers are approved (`approvedMcp`, on `heldBack`): those not yet answered and those turned down go in `disabledMcpjsonServers` by a `--settings` flag; a `.mcp.json` it can't read means `--strict-mcp-config`. Nothing is held back for Codex, as Codex reads MCP servers from its own user file only. **Hooks and a folder's `apiKeyHelper` are unchanged**, as in point 5 of that section. Held back and said: named in the session's chat each time, and in a `{t:"note"}` when the words change for that folder; one turned down isn't mentioned.
4. **What was measured, on Claude Code 2.1.319 with no account and the fake provider.** Through the SDK the flag is what keeps the unapproved server off: a session started the same way without it starts the server. In a shared terminal the unapproved server didn't start and no question was asked with the flag off too, in a trusted folder and an untrusted one (holder auto-trust on), so on this version the flag there is a second guard for a behaviour that has changed before (a question on 2.1.316). A `claude agents` job was only run with the flag on, which passed.
5. **Limits.** `accountLimitedUntil` is a limit stopping new work on the account (`limited` or out of credit, not one model's window, not while usage credits pay). The store's one flag has no agent in it: a Codex item is held for a Claude limit, which is safe but sometimes needless. A Codex item is held for a Codex limit at delivery.
6. **Choices left to the owner:** the chooser posts the form's folder, agent, mode, words and files, not its model or effort, which the store has no field for (the agent's default model and effort run). A new project is created at the moment of scheduling so its folder can be named. The same row of the Scheduled list gives no server's name, as the module draws it; the owner can say if All servers wants one. `Start now` on a repeat is a one-time copy, as for an existing session.

## Continue after signing in is per server (2026-11-08)

The owner: "remove the all service setting for continuing I only want that for each server", "I mean the continuing after signing in". The switch that set every connected server at once is gone from the Settings tab. Each server's own page keeps its switch.
## Read aloud is gone (2026-11-08)

The owner: "remove read out loud ... remove everywhere". Having a reply spoken, in the server's voice or the phone's, came with the original app, and it's deleted here rather than rewritten: nothing of it is left to carry.

1. **Removed:** `daemon/src/speech.ts`, `readaloud.ts` and `mac-feed.ts` (its only use was telling the Mac app who was speaking), the `/v1/speech*` routes, the snapshot's `speech`, `{t:"speech"}`, `{t:"speech.stop"}`, `{t:"speech.progress"}` and `{t:"speaking"}`, the `macVoice` feature, and the Mac's `say`, the CI step that tried it included. In the apps: the message menu's row, the speaking wave and its bar, the Settings section, the notification and its Stop, `UiReading`, `SpeechOutput`, `Speaker`, `PhoneSpeech`, the phone's own text-to-speech, and the `WAKE_LOCK` permission, which only the player held.
2. **Voice input is another feature and stays.** Dictation, `PhoneDictation`, `VoiceInput` and the phone's recognizer use none of this. The server has no transcription to keep (`/v1/stt*` already answered 404).
3. **A reply's preview in the message menu stays.** It only ever shared a function with Read aloud; `spokenText` is `plainWords` now, the same code.
4. **What's saved is ignored, not deleted.** `<support>/speech.json` is no longer read. The phone's "Reading aloud" notification channel stays in Android's settings until the app is reinstalled, and nothing else on a phone changes.
5. **An older app on this server keeps working.** It sees a snapshot without `speech`, so its Settings has no Read aloud section. Its message menu still offers Read aloud: `POST /v1/speech` answers 404, and it falls back to the phone's own text-to-speech, as it does when the server can't speak. A newer app on an older server ignores `speech` and the old messages, which it doesn't know. No stubs were needed.

## A message's long-press menu, drawn new (2026-11-08)

The owner, of this menu and Read aloud: "remove read out loud also redesign to remove license tie in if needed". The body is `ui/message/MessageActionsBody`, written in the sandbox from a description: who said it and when on one line, a short preview, a thin line, then the actions side by side as icons with a word under each, not a list. Copy, Quote, Select text and Rewind do what they did, with Rewind in amber. Select text and the rewind confirmation stay as they were.

## Settings is always every server's (2026-11-09)

The owner: "remove the server selection in the settings screen ... always be all". The Settings tab has no server picker. It lists every paired server, each opening its own page, and Statistics and Scheduled opened from it cover them all. Sessions and History keep the picker.

## The opened bar doesn't repeat the command (2026-11-09)

The owner: "no need to add the command in the pop-up menu when it's showing in the main chat window and I can click on it to expand". The command's own row is gone from the opened status bar on both clients. Words of another kind, such as what an agent says it's doing, still show.
## Voice typing, written anew (2026-11-09)

The owner is replacing code derived from the Apache-licensed original piece by piece. Speaking into the box is the next piece: the mic and its panel, the words Android hears, and how they reach the box, written in the sandbox from a description.

1. **The modules are kept as they came.** `data.voice` (`:shared`), `ui.voice` (`:sharedui`) and `data/voice/` (`:app`, the only part that names `android.speech`) differ from what their author wrote only in `package` lines. What's wrong with them goes back to the author. What connects them is `ui/voice/VoiceHost.kt` and `SpeechSettings.kt`, which keeps the same preferences file and keys, so a saved choice of recognizer stays.
2. **Behaviour is as it was**, down to the numbers: hold 350 ms, Send held 400 ms, slide 80 dp, the last words 1.5 s, the limit 2 minutes, segmented sessions from Android 13 and a new session at each pause before that. The words the panel and notes show are new. **Words land where they always have: at the end of the box**, with the cursor placed after them, not at the cursor.
3. **Allow on the microphone note now asks Android again.** Before, a second press after "no" showed the note, and the note's Allow only showed it again, so it did nothing. A note saying the permission is off for good still opens the system page.
4. **The tip is gone:** "Keep holding Send to add more words" no longer shows (sealed change 5), since send later took the long press and holding Send only adds words while something in the box is still uploading. The owner, on the tip and on holding Send opening send later: "removed out of date voice typing holding send now is fine".
5. **`:app`'s tests take `kotlin("test-junit")`**, for the adapter's tests as written. Test scope only: `:app:checkRuntimeClasspath` is unchanged.
## Files, drawn new (2026-11-09)

The next piece of the Apache-derived code to be replaced by the sealed process, with the brief: "plain rows and thin dividers, no cards or tracked capitals, sentence case, compact styles that suit the owner's small text size, with anything tight wrapping to a new line rather than an ellipsis".

1. **The browser, a file's view and the download are a new part, written in the sandbox from a description and kept as it came** (only `package` and `import` lines changed): `ui/files/` in `sharedui`, `data/files/` in `:shared`, its tests in `:desktop`. What it replaced is deleted, with its strings and tests: the old screens, the download job, `FileProblem`, `Downloads` and the `FileEntry`, `Listing` and `FileBytes` models. Its look comes from the host (`FilesLook`, `phoneFilesLook()`), so it doesn't depend on the app's theme.
2. **The server didn't change.** The `/v1/files` and `/v1/file` routes, their answers and their refusal codes are the same; `daemon/src/files.ts` and `secretfiles.ts` were not part of this.
3. **What's still the phone's:** `app/.../ui/files/FilesHost.kt` (the top bar, the back gesture, the picture decoder that shrinks big photos, Markdown through the chat's `markdownRows`) and `PhoneHandOff.kt` (the share sheet, the save picker, opening a file in another app). `WebScreen`'s downloads use the same transfer and bar. These hosts were written by hand around the new part, not in the sandbox.
4. **The desktop doesn't show Files yet.** The part is shared and its tests run there, but opening a file on a computer still says it's on the phone. Adding it was not part of this; `docs/PLATFORMS.md` lists what's left.
5. **What's different from the old screens, besides the look:** a locked row says why under itself instead of in a dialog; the bar is in the flow at the bottom and not a floating card; a folder has `/` after its name in place of an icon; the words are new throughout (`Send to…`, `Save a copy`, `Open in…`, `Source` and `Reading`).
6. **Decided while connecting:** the part's own source-layout test (`HouseRulesTest`) wasn't copied, because it reads the sandbox's folders; `scripts/arch-check.py` and a check of the imports hold the same rules here. `FolderBrowser` became `FilesBrowser`, and the helper `Words` became `PlainWords`, through a change to the description, because those names were taken in the shells. `markdownRows` gained an optional `rowModifier` so a row can have the file view's side margins.

## Pull a pop-up down to put it away (2026-11-09)

The owner: "also should be able to swipe down too dismiss pop up cards". Every glass sheet and card follows the finger down once what's inside it has scrolled to its top. Past 96 dp, or on a quick flick, it goes, through the same call as a tap outside it. A smaller pull springs back.

## The web page, written anew (2026-11-09)

The owner is replacing code derived from the Apache-licensed original piece by piece. The in-app web page was about 83% still the original's lines, and the small part of the local route that served only it (the check of a page's certificate and whose key it gets) was all the original's. It's now a new part written in the sandbox from a description.

1. **The part is kept as it came:** `data/web/` in `:shared`, `ui/web/PageFrame.kt` in `:sharedui`, and `ui/web/PageBinding.kt` in `:app`, the only file that names `android.webkit`. Only `package` and `import` lines changed. What's wrong with it goes back to its author. What connects it is `ui/web/PageHost.kt`: the top bar, the back gesture, the picker's launcher, and a page's downloads through the Files download.
2. **The server didn't change.** Addresses, previews and the checklist are as `docs/PROTOCOL.md` has them.
3. **The security rules are written out** in the part's description and the code keeps every one: only `http` and `https` load in the page; JavaScript and DOM storage on, as dev servers and the checklist need them, and nothing else granted; no JavaScript bridge, no windows, no location, camera or microphone; no file or content access; a certificate error is always refused except the certificate the pairing recorded, on the local listener, in its dates; the device's key goes to that listener's own host and port and to nobody else; earlier client-certificate answers are forgotten before the first load on the listener; a page's download carries no token; a preview never shows the server's address.
4. **Tighter than before, on purpose:** content access is off (`allowContentAccess` was left on before), file access, mixed content and popups are set rather than left to defaults, a link in a page goes to Android only as a `BROWSABLE` view and can't crash the app, and `file:`, `content:`, `javascript:`, `data:`, `blob:`, `about:`, `intent:`, `android-app:` and `hypernova:` links go nowhere (before, they went to Android, and `file:` could crash it). A download with a `data:` or `blob:` address is ignored. Starting a new load now clears a failure, so going back after one isn't stuck behind the panel.
5. **New words throughout**, in `WebWords`, the sealed way (no `Str`). A 404 or 500 shows the page's own body, as before; the old screen's words for them were never reached.
6. **Not changed:** a preview that navigates away from what was tapped keeps the tapped name in the title bar, as before. It's noted here so it can be decided.
7. **What needs a real phone:** a page drawing, a real mutual-TLS load on the listener, the certificate-clearing call, what the picker hands the page, and a real download. Robolectric's web view has no engine (`docs/FEATURES.md`, F4).
8. **`:app`'s tests of the binding** run on Android 35 (`robolectric.properties` in their package, like the screen tests), and two small test doubles live in `android.webkit` because Android keeps those constructors package-private.
## Providers, drawn new (2026-11-09)

The next piece of the Apache-derived code to be replaced by the sealed process, with the brief: "plain sections and rows with thin dividers, no cards or tracked capitals, sentence case, compact styles that suit the owner's small text size, and anything tight wrapping to a new line rather than an ellipsis". Before this, 90% of `ui/settings/Providers.kt` was the original's lines.

1. **The agents and providers page, the provider editor and its model list are a new part, written in the sandbox from a description and kept as it came** (only `package` and `import` lines changed): `ui/providers/` in `sharedui`, `data/providers/` in `:shared`, its tests in `:desktop`. What it replaced is deleted, with its strings and tests: `Providers.kt`, `ProviderForm`, `ProviderField`, `ProviderFormTest`, `AgentCardsTest` and `ProviderWords.keyVerdict`. Its look comes from the host (`ProvidersLook`, `phoneProvidersLook()`), so it doesn't know about the kit.
2. **The server and the wire didn't change.** `/v1/providers` and its answers, `Provider`, `ProviderCheck` and the hub's calls are as they were. `ProvidersHost.kt` turns them into the part's words and back; it's the only hand-written part. Its behaviour is the old screen's, down to the rules: 40 characters for a name, which addresses are unencrypted and warned about, which refusal goes under which field, Save staying open on a refused or dropped key.
3. **The key is stricter than it was.** It's never in saved state now, so a typed key doesn't survive the app being restored by the system, and the field holds only dots, so nothing of it reaches the field's own semantics. It's still masked with no way to reveal it, and a saved key still never comes to the phone.
4. **What's different from the old screen, besides the look:** the model list opens in place of the form, not in a sheet, and Back or the back gesture returns to the form as you left it; `Delete this provider` asks in place, not in a dialog; the words are new throughout (`Test key`, `Key accepted.`, `Top up`, `Replace the key`). A verdict that arrives after the address or key has been changed is dropped.
5. **Shared out to other screens, because they used the old screen's helpers:** the plan's name on Home's usage cards, Claude Code's and Codex's account lines on an agent's Settings page, and the command line with Copy on its Version section now come from the new part, with its words.
6. **The desktop doesn't show this yet.** The part is shared and its tests run there. Adding the pages to the desktop is not part of this; `docs/PLATFORMS.md` lists what's left.
7. **Decided while connecting:** `Words` and `Line` became `PageWords` and `PageLine`, through a change to the description, because those names were taken in the shells. Typing a key ends the "stored key removed" state at once, through another change, as the old screen did.
## Shared terminals, written anew (2026-11-09)

The owner is replacing code derived from the Apache-licensed original piece by piece. The server's shared terminals (`daemon/src/term/`: the holder that owns each terminal, its socket, `hn` and the screen reader) and the phone's terminal screen are the next pieces, written in the sandbox from descriptions.

1. **What was replaced:** `daemon/src/term/holder.ts`, `shared.ts` and `cli.ts` by `daemon/src/termkeep/` (`keeper.ts`, `wire.ts`, `hn.ts`, `screen.ts`), and the phone's `ui/term/TerminalScreen.kt` and `AppSocket.kt` by `ui.term` in `:sharedui`, `data.term` in `:shared` and `PageSocket`, `PageWebView` and `TerminalInputView` in `:app`, each kept as it came (only `package` and `import` lines changed). `term/hidden.ts` stayed: it was never the original's. What connects them is `daemon/src/term-link.ts` (the old names, for the rest of the daemon, and the reason on a permission dialog from `why.ts`), `termkeep/host.ts` (the daemon's folders and helpers) and `ui/term/TerminalHost.kt`.
2. **A holder is a live process that outlives an update, so its protocol is fixed.** The socket path, the frames, every JSON message, the meta file and the spec file were described to the author as data formats and didn't change (`docs/PROTOCOL.md`, "The holder's socket"). `caps` still handles a holder older than these. `daemon/test/holder-upgrade.test.ts` runs a holder from the code before this one, out of git, over a stand-in for claude, against today's daemon and `hn`: the phone's view, a typed prompt, a mode change, attach, detach and ending it. The other direction, an older daemon or `hn` reaching a new holder, follows from the same formats and wasn't run.
3. **What stayed:** `terms.ts`, the terminal pages (`assets/term/`), `TermEngine.kt` and the routes. Only a keeper, and a keeper's words, are new; what `terms.ts` does around them is the same. **`ui/term/TerminalHost.kt` isn't clean work:** it's connecting code written by hand after reading the old screen, and about half its lines (54 of 101, leaving out imports and short ones) match it, mostly the page's bridge, the keyboard and the top bar.
4. **The words are new,** on the phone's terminal and in `hn` (`hn ls` says "window open" or "no window"), and the screen is plain: keys and quiet messages in the host's colours and type. Behaviour is otherwise as it was, numbers included: three retries by itself at 700 ms a step, ten seconds to count as a lasting connection, the phone's snapshot of 2,000 lines and a window's 5,000, a holder's 30 seconds after its last window closes and its 12 hours idle.
5. **A slight gain:** a program that isn't there is now said as one before the terminal starts (`hn run` falls back to plain `claude`), where before node-pty's child ended with code 1.

## Sections you can't miss (2026-11-09)

The owner, of Agent settings and the usage pop-up: "there's only divider and a lot of information so it's easy to look over the divider we need to somehow make sections more obvious". Offered a header band, a side stripe or tabs, they chose the band: each of Claude Code, Codex and Providers for Claude Code, and each usage section, starts on a full-width tinted band with its name, with more space above.

## Codex on the server, written anew (2026-11-09)

The next piece of the code derived from the Apache-licensed original to be replaced, written in the sandbox from a description. The owner: replace it piece by piece, through the sealed process, with the version floor and the too-old refusal, the minimum-privilege rules, and what the Activity ledger is told all kept.

1. **What was replaced:** all nine files of `daemon/src/codex/` and, because they exist only for Codex, `daemon/src/switch.ts` and `switch-links.ts`, by `daemon/src/codex/` (`core.ts`, `connection.ts`, `appserver.ts`, `install.ts`, `commandline.ts`, `timeline.ts`, `asks.ts`, `windows.ts`, `threadbook.ts`, `linkbook.ts`, `switchover.ts`, `contract.ts`), kept as they came. Its tests are `daemon/test/codex/`, written with it against its own stand-in for the daemon and a fake app-server. `daemon/test/codex.test.ts`, `codex-only.test.ts`, `codex-too-old.test.ts` and the contract tests still run it through the real routes.
2. **Connected by name.** `daemon/src/codex-link.ts` tells it where the hub, the settings, the ledger and the system are and exports it under the names the rest of the daemon uses, as `term-link.ts` did for the terminal. `switch-link.ts` does the same for switching, and registers the terminal watcher (`codex-link.ts` can't import `terms.ts`, which imports it). `switch-book.ts` is its own small file because the hub reads the links.
3. **Formats held still:** Codex's own app-server protocol, the routes and messages, and `<support>/codex-threads.json`, `codex-state.json` and `switches.json`, which keep working and keep fields they don't know (`codex-state-files.test.ts`). The handshake's name is still `hypernova`.
4. **The same rules:** a floor of 0.163.0 with the too-old refusal, nothing but `--version` run against a Codex below it; `read-only` unless asked, `on-request` always; `danger-full-access` and approval `never` never go on the wire, and a terminal's own mode is shown, never applied; Hypernova never deletes or archives a thread. The ledger is told the same three things at the same moments.
5. **Three small differences, all kept:** a `thread/start` Codex refuses is now 502 `codex_refused` with Codex's message, where it was an unlabelled error; a streamed reply or output sends one last update after its 120 or 250 ms pause, so the end of a line doesn't wait for the item to finish; and when a send fails with prompts queued behind it, the queue runs straight away instead of at the next turn's end.
6. **Not tried against the real Codex in this change:** the tests use a fake app-server and a stand-in program, so what Codex itself does on the wire rests on `docs/specs/codex-app-server.md` and on tests written earlier against 0.163.0 and 0.164.0. A real Codex run (a throwaway home, `docs/DEV-SETUP.md`) is still to do.
## Changes, drawn new (2026-11-09)

The next piece of the Apache-derived code to be replaced by the sealed process, with the brief: "plain rows and thin dividers, no cards or tracked capitals, sentence case, compact styles for the owner's small text size, tight things wrapping rather than ellipsising (a diff's own code lines may scroll sideways as they need to). Use the same header-band idea as Agent settings where a file starts, so sections are easy to see." Before this, 93.5% of `ui/changes/ChangesScreen.kt`, 97.6% of `Highlight.kt` and 63.3% of `data/ChangesModel.kt` were the original's lines.

1. **The list, one file's differences, the colouring and reading the server's answers are a new part, written in the sandbox from a description and kept as it came** (only `package` and `import` lines changed): `ui/changes/` in `sharedui`, `data/changes/` in `:shared`, its 72 tests in `:desktop`. What it replaced is deleted, with its strings, test and pictures: `ChangesScreen.kt`, `Highlight.kt`, `ChangesModel.kt`, `HighlightTest`, the old baselines. Its look comes from the host (`ChangesLook`, `phoneChangesLook()`).
2. **The wire didn't change.** The changes routes and their answers are as they were. `data/ChangesRepo.kt` (new, hand-written) makes the two requests; `app/.../ui/changes/ChangesHost.kt` (new, hand-written) is the window, the top bar and the send. `ContractTest` and the rest of the app read the answers through the new part.
3. **What the rest of the app read of the old model now reads the new one:** the session sheet's git part and the top bar's git item, by a few field names, and their tests.
4. **The chip that opened it from the session's header is gone** (`ChangesEntry`). Nothing in the app used it any more, only its test. The session sheet's git line is still the way in.
5. **The band is where a file starts**, which on this screen means the top of one file's differences: the list stays plain rows, as the brief says. The band carries the file's name and folder, so the top bar says `Changes` and the branch on both pages instead of naming the file.
6. **Code lines wrap at the edge of the screen**, as they did before. The brief allowed them to scroll sideways; wrapping keeps a long line readable without a second direction to scroll in, and nothing is cut off.
7. **New words throughout**, in `ChangesWords`, the sealed way (no `Str`), and the request sent for Commit is reworded too, asking for the same things: read the diff and the history first, match the repository's style, stage only this work, no credentials, no push. It names the files when the list is this session's own and holds 20 or fewer.
8. **The desktop doesn't show this yet.** The part is shared and its tests run there; `docs/PLATFORMS.md` lists what's left.

## Codex's live output is masked as it arrives (2026-11-09)

Secrets never reach the phone, but a command's output streamed from Codex was masked only once the command finished. Live output now goes through the same masking as it arrives, holding back the last 256 characters so a secret split across pieces is caught, and letting held text out after 2 quiet seconds. The finished item still carries the whole masked output.
## Stay awake is gone (2026-11-09)

Asked whether to delete Stay awake, the owner said: "yeah I do both". It kept a Mac awake and the owner's servers are Linux, where it only ever answered as unavailable. It came with the original app, and it's deleted rather than rewritten: nothing of it is left to carry.

1. **Removed:** `daemon/src/awake.ts`, its routes (`/v1/mac/awake`), the snapshot's `mac.awake`, `{t:"awake"}`, `{t:"mac_sleep_soon"}`, `{t:"mac_backpack_ending"}`, the `awake` key of `mac.unavailable` and the stand-ins for tests (`HYPERNOVA_SUDO`, `_SUDOERS`, `_CAFFEINATE`, `_PMSET`, `_IOREG`, `_NOTIFYUTIL`). In the apps: `ui/settings/StayAwake.kt`, `data/Awake.kt`, `data/BackpackExtend.kt`, the rows on a server's page, the crescent on the connection chip, the "+2 h" button on the banner and the notification with `MainActivity.ACTION_EXTEND`, `Notice.Kind.Backpack` and `Notice.action` (nothing else ever set one), and their strings, tests, fixtures and screenshot. Sleep on the server is now the server's own business.
2. **The battery stays.** `daemon/src/battery.ts`, `mac.battery` and `{t:"battery"}` have other users than Stay awake: the connection chip's battery, the Battery row on a server's page and the low-battery notice at 20% (`Notice.Kind.Power`). On Linux it is off (`mac.unavailable.battery`), as before.
3. **What only sounds similar stays:** the phone's and the desktop's wake and reconnect code (`RetryAlarm`, `Ticks`, the terminal's `pacer.wake`), the widget's screen-off check, waiting agents' "wakes it", `wakeAt` for waiting messages and doctor's `wsl-awake` advice about WSL's idle timeout.
4. **What's saved is ignored, not deleted.** `<support>/awake.json` is no longer read or removed. Unproven, because no Mac runs this: a Mac left in Backpack with its lid closed when the daemon is replaced keeps macOS's SleepDisabled on, since what would have put it back is gone (`sudo pmset -a disablesleep 0`). `/etc/sudoers.d/hypernova`, if someone added it by hand, stays until they remove it.
5. **An older app on this server keeps working.** Its parser reads a snapshot without `mac.awake` as null (`MacAwake.parse(null)`, the same as a daemon too old to say): no status line, no picker and no crescent, so it never asks. `{t:"awake"}` and the other two messages simply stop coming. Nothing else on the phone sends to the route but a Backpack notification's "+2 h", which can no longer appear; if it were ever sent, the answer is 404 `not_found`, which the app's usual error path (`handle`) reports without unpairing or crashing. A newer app on an older server ignores `awake` and the old messages, which it doesn't know (`else -> null`). No stubs were needed.

## The automatic resume, written new (2026-11-09)

The owner is replacing the code that came with the original app piece by piece. `daemon/src/resume.ts`, carrying on by itself after a limit or a lost login, is the next piece: about 84% of its code lines still matched the original. It's rewritten in the sealed sandbox from a description (`daemon/src/resume/`: the tracker, Claude Code's own switch in its terminal, delivery, and reading its limit lines), and `resume.ts` is now only the connecting file, under the same names, so the routes and the hub didn't change.

1. **Nothing the owner sees moved.** The wire format, the refusals, the words typed into a session, and what's read from Claude Code's screens are the same, and `resume.json` is read as it was: an entry armed before the update carries on after it, once. The tests' proof of that is an older file loaded in `resume-link.test.ts` and the restart test in `login-continue-restart.test.ts`.
2. **Decisions kept:** continuing after signing in stays a per-server setting; no "runs out" estimate; Allow only beside the whole command; nothing new on the session's chat screen.
3. **One thing is different, on purpose.** The old code, with an armed entry whose session wasn't known yet after a restart, retried on a zero-length timer in a tight loop until it was seen. The new code retries once a second.
4. **`resume-offer.ts` isn't part of this.** It decides what /resume would offer for History, isn't about carrying on, and was never in the original.
5. **`resume.test.ts` is gone with what it tested.** It was 98% the original's. Before deleting it, it was run against the new code through a throwaway adapter and every test passed. The sealed tests (`test/resume/`) replace it, and the two login tests, written for this fork, stay as they were.
## The Claude account and sign-in, written anew (2026-11-09)

The owner is replacing code derived from the Apache-licensed original piece by piece. The account record, other providers' status and signing in from the phone are the next piece, written in the sandbox from a description. `blockers.ts` and the terminal holder's sign-in terminal stay as they were: other code uses them.

1. **The module is kept as it came.** `daemon/src/account/` (`core.ts`, `signin-reading.ts`, `contract.ts`) differs from what its author wrote in nothing; its tests, in `daemon/test/account/`, only in import paths. `daemon/src/account.ts` is the connecting file, with every name its callers import, so no caller changed. `resume.ts` and `http.ts` use it as before.
2. **What's kept on disk is the same.** `account.json` has the same fields, read the same way, a file from before `replyAt` or a provider's `until` included: `account-link.test.ts` starts the real daemon code on one.
3. **The wire is the same.** `Account`, `{t:"account"}`, the account routes, their refusals and the words on the phone are the ones it had. The contract tests' fixtures did not move.
4. **Behaviour is as it was, with three small differences.** A second Enter that can't reach the sign-in's terminal now says it isn't answering, where before it went on to `finishing` and waited for the time-out. A new sign-in address on the same command clears the code marked as typed, where before that code would have blocked the next one for good (Claude Code doesn't do this today). A sign-in address followed only by spaces counts as ending its line.
5. **Claude Code's output stays as it was read:** `claude auth status --json`'s four fields, and the sign-in screen's words, are named in the description as another program's interface. The email and organization `auth status` prints are still never read.
6. **The old tests ran first.** `account.test.ts` and `account-restart.test.ts` as they were passed against the new code, unchanged. Then the tests whose subject was the replaced code went: `account.test.ts` keeps what's about classifying errors, reading transcripts and the hub.
7. **Not proven:** a real sign-in. Every test is through a fake `claude`, and the sandbox never ran the real one. A real `claude auth login` from the phone, a refused code, and a Console sign-in on the real command are for the owner to try.
8. **The debug bundle keeps these lines' words.** It lets through only words from the daemon's own `log()` calls, found by reading its source, and the new module logs through `host.log`. `debug-scrub.ts` now reads those calls too, so a line like "account: ok again" stays in a bundle. It covers every module that logs through its host, and they are all the daemon's own quoted words.

## Closing the New session sheet while it starts (2026-11-09)

The owner: "if I close it to go back to the home page it should just create in the background and pop up in the homepage and not redirect me into the chats details".

1. **Still on the sheet, the chat opens,** as before. Closed while it starts, the session is created anyway and appears in the list, and nothing moves. The desktop's form already did this.
2. **Reopening the sheet in the meantime doesn't matter:** the answer belongs to the sheet that asked, so it neither opens the chat nor closes the new sheet.
3. **The same for an ended session started again,** from History or anywhere: "same thing happened when I created a new session when I tried to take a session from history and start it again but went back to the list screen". Every "this session went on as another" comes through one call, and it moves you only while a session is still open on the phone. Back on the list, the session just appears there.

## The phone's files, written anew (2026-11-09)

The owner is replacing code derived from the Apache-licensed original piece by piece. What a phone may browse, list, view and download, and which files and places hold keys, are the next piece, written in the sandbox from a description.

1. **The module is kept as it came.** `daemon/src/files/` (`core.ts`, `keep-back.ts`, `headers.ts`, `contract.ts`) differs from what its author wrote in nothing; its tests, in `daemon/test/files/`, only in the paths to the code. `daemon/src/files.ts` and `daemon/src/secretfiles.ts` are the connecting files, with every name their callers import, so no caller changed.
2. **The wire is the same.** `GET /v1/files`, `/v1/file` (and `HEAD`), `/v1/folders`, `/v1/mac/files`, `{t:"files"}`, `Listing`, `FileEntry`, `Folders`, every refusal's code, status, words and extra fields, the headers and the limits (20 MB to view, 500 MB to download, 2,000 rows). The contract fixtures did not move.
3. **The security rules are the same, and each is proven again on real links** (`daemon/test/files/`): nothing outside the projects folder and, with Browse outside projects on, sessions' own folders in the home folder, whether by `..`, an absolute path or a link; the key places, in any case; files with keys listed and never opened; agents' plans for viewing only; a link swapped in after the check refused; a planted secret in no reply and no log line. `files-link.test.ts` proves the same through the real routes.
4. **The old tests ran first.** `files.test.ts`, `folders.test.ts`, `secretfiles.test.ts` and `contract.test.ts` as they were passed against the new code, unchanged. Then the tests whose subject was the replaced code went: `files.test.ts` keeps previews, starting a session in a folder that can't be opened, and the APK's download.
5. **Small differences.** A file is opened without waiting, to send it or to read its first bytes, so a named pipe in a project no longer holds a request open for good. A name is judged whole whatever it holds, so `a` + line break + `.pem` now has keys. `Content-Disposition`'s plain name has one `_` for each character rather than each UTF-16 unit, and a name with a broken surrogate no longer throws. An empty `If-Range` counts as none. A remembered path is still good at exactly 10 seconds.
6. **Found, not changed.** `docs/PROTOCOL.md` lists `.lesshst` among files with keys, but the rule only ever matched `.lesshst_history` and `.lesshsthistory`, so `.lesshst` itself opens, as it did. A listing's row for a link shows the size, date and text-or-binary type of what it leads to, also when it leads outside and is locked.
7. **Not proven:** a Mac (a disk that ignores case, its privacy prompts, a real `EPERM`), and a real phone browsing, viewing and resuming a download against the new code.

## The transcript reader, written new (2026-11-09)

The owner is replacing the code that came with the original app piece by piece. `daemon/src/normalize.ts` reads Claude Code's transcripts into the chat's events on every line of every session, and masks keys in titles; about 88% of its code lines still matched the original. It's rewritten in the sealed sandbox from a description (`daemon/src/normalize/`: the reader, the masking, the text helpers and the contract), and `normalize.ts` is now only the connecting file, under the same names, so none of the 18 files that import it changed.

1. **Nothing the owner sees moved.** The events, their ids and key order, the queue, the titles and the masking are the same, and no wire fixture moved. The description names Claude Code's transcript format as another program's interface, and the fields the hub, agents and runner read on a transcript's state as this daemon's.
2. **Proven the same before the old code went.** A throwaway comparison ran old and new side by side on every call the daemon's whole test suite and the old tests made (17,971 calls: 1,196 lines read one at a time, 79 whole transcripts, 14,646 masks), comparing results and the state after each, byte for byte. It also ran the repository's transcript fixtures and mutated copies of every transcript the tests use, and 200,000 random strings built from what the masking reacts to: 1.3 million comparisons. The one difference found, the order of two keys on a queue entry no client receives, was made the same. None is left.
3. **One reader for every session.** The first version kept each transcript's counts (queue ids, the turn's tokens, notifications seen) on the reader. The daemon reads every session through one, so the description was changed to keep them per transcript, with a test that interleaves two.
4. **The masking is a forward-only scanner** where the old code had regular expressions. It gives the same results, as the fuzzing above shows, and stays linear on long lines, as its tests time.
5. **Tests.** `normalize.test.ts` keeps only the tests of the hub, the terminals and the hooks around the reader: the live queue, phone sends claiming their prompts, History's titles. The reader's own tests are the sealed ones in `daemon/test/normalize/`. Run against the new code before they went, the old tests all passed but one, which read a field that's no longer public (`firstCommand`); the title it feeds comes out the same.
6. **How alike.** Measured as for the other pieces, 15.6% of the new code's lines appear somewhere in the original, against 88.5% before. Most are the fixed types, the words clients show, and one-line reads of Claude Code's fields that an exact description leaves one way to write.
7. **Not proven: real sessions.** The tests that drive the real Claude Code were skipped, with a throwaway home, and nothing new read a live transcript. Watching a long session, one with agents and a workflow, a queued phone prompt and a `/model` change, is for the owner.

## Hooks, approvals and reading API errors, written anew (2026-11-09)

The owner is replacing code derived from the Apache-licensed original piece by piece. Claude Code's hooks on the server (`hooks.ts`, about 93% the original's) and the reading of its API errors (`blockers.ts`, about 96%) are the next piece, written in the sealed sandbox from a description. Of the new code's lines, 5% match any line of the original, all short and generic.

1. **The modules are kept as they came.** `daemon/src/hooks/` (the events and approvals, the installer) and `daemon/src/blockers/` (the reading) differ from what their author wrote in nothing; their tests, in `daemon/test/hooks/`, `test/blockers/` and `test/hooks-support/`, only in paths. `hooks.ts` and `blockers.ts` are the connecting files, with every name their callers import, so no caller changed.
2. **What's on disk is the same.** The hook entries in Claude Code's `settings.json`, the status line's tap and its markers, the wrapper `<support>/bin/statusline.sh`, and the shell block's exact text and `hn:sep` marker: an install from before is read, healed and removed as it was.
3. **The wire is the same.** Approvals, the hook's replies to Claude Code, `blocked` and the account's fields, and the words of the continue prompts. The contract fixtures did not move.
4. **The rules, each proven by name in `test/hooks/security.test.ts` and `integration-security.test.ts`, and again through the real hub in `test/hooks-link.test.ts`:** Allow only beside the whole command (the ask holds the whole input, a 200,000-character command included, and a tool's allow never rewrites it); an allow comes only from a person's answer; no paired device, nobody answering in time, the terminal answering or Claude Code hanging up is no decision, as before, never an allow; the installer writes only `hooks` and `statusLine`, so it never sets a mode; no fingerprint or screen-lock words in the code; tool input, settings, the hook secret and errors' messages never reach the log.
5. **Two differences on purpose, both narrowing what's allowed.** An Always no longer passes Claude Code's suggestion of a mode other than `plan`, `default`, `manual`, `dontAsk`, `acceptEdits` or `auto`, so a suggestion can't set Bypass (before, it went through unchanged). An answer the daemon doesn't know is no decision, where the old code's fallback allowed it; the hub's types don't let a client send one, and the test shows both failing on the old code.
6. **Smaller differences.** A failure is logged by its code, never its message (a JSON or file error quotes what it read). An install or uninstall that would change nothing writes nothing, so uninstall with no `settings.json` no longer creates one, and a group or event that was already empty is left alone. Settings whose top level isn't an object get the same refusal as broken JSON. A hook with no tool name is no decision rather than a failed request, which Claude Code treats the same. Backups are 0600. The tap also refuses a session id that isn't letters, digits and hyphens a second time, in the shell, and can't stop a status line run under `set -e`.
7. **The old tests ran first.** The whole suite as it was passed against the new code, unchanged, and so did the eight end-to-end files that drive hooks from the real Claude Code against the fake provider. Then `hooks.test.ts`, `providers.test.ts` and the classifier's tests in `account.test.ts` went. `blockers-link.test.ts` keeps the owner's real limit lines and Claude Code's recorded provider errors.
8. **Not proven:** an approval answered from a real phone on a real session, the tap under a real status line, the shell block under zsh, and a Mac. Every test is with stand-in hosts, temporary files and the fake provider, and the sandbox never ran the real Claude Code.

## The `hypernova` command, written anew (2026-11-09)

The owner is replacing code derived from the Apache-licensed original piece by piece. About 71% of the code lines in `daemon/src/cli/` still matched the original. The command's work is now a new piece written in the sandbox from a description (nebrio-clean `cli-server`), and about 6% of its lines match any line of the original. Those are mostly the QR code standard's own tables and a few textbook loops, plus the help text, which is part of what the command prints.

1. **What was rewritten and what was left alone, file by file.** Rewritten: `api.ts`, `commands.ts`, `context.ts`, `doctor.ts`, `install.ts`, `node.ts`, `qr.ts`, `service.ts` and `wsl.ts` (74% to 100% the original's lines). They're gone, replaced by `daemon/src/cli/core/`. Left alone: `launchd.ts` (9%), `debug.ts` (5%) and `client-logs.ts` (0%), written for this fork. `launchd.ts` still matters: it's the Mac's server install, and GitHub's Mac runners test it on every release. The first two changed only where they read the command's context, which now has the new piece's names. `integration.ts` and the entry point `hypernova.ts` are rewritten by hand as connecting files, and `host.ts` is new.
2. **The piece is kept as it came.** `daemon/src/cli/core/` is the same as its author's files. Its tests, in `daemon/test/cli/`, differ only in import paths and the path to `protocol/pair-qr.json`. What it needs from the rest of the daemon reaches it through one object, `host.ts`: platform.ts's rules, the Mac's LaunchAgent, the debug command, the client logs, the SDK's state, and `hypernova run`.
3. **An install from before keeps working.** `hypernova.ts` stays where the installed command, the install scripts (which the server's own update runs) and the packages expect it. The command file setup writes is byte-for-byte the old one, for the same paths and variables. The unit file differs only in its comment lines. `node-path`, `install.json`, `settings.json`, `devices.json` and the marker uninstall looks for are read and written as before. `cli-link.test.ts` runs the real command as a process in a throwaway home, and `test/cli/compat.test.ts` runs setup then uninstall over an older install's files.
4. **The old tests ran first, unchanged.** `linux-cli.test.ts`, `linux-fixes.test.ts`, `mac-cli.test.ts`, `debug-log.test.ts`, `client-logs.test.ts`, `node-floor.test.ts` and `server-update.test.ts` all passed (123 tests) against the new code, through a throwaway adapter. Then `linux-cli.test.ts` went, and so did `linux-fixes.test.ts`'s test of where the program lives: both were the original's, and the new tests cover them. The others, written for this fork, now build the new context and run through the real `host.ts`.
5. **Behaviour is as it was, with two small differences.** `hypernova --version` and `-v` now print the version, as LINUX.md has always said; before, the argument reader took them for flags and printed the help. `hypernova logs -n <n>` prints exactly `n` lines; before, a log not ending in a newline gave one more.
6. **Never run against the owner's machine.** The writer's sandbox never ran Claude Code, `systemctl`, `loginctl`, `sudo` or `launchctl`, and its audit log shows it opened nothing outside its folder. Every test uses stand-ins and a throwaway home.
7. **Not proven:** a real `hypernova setup` and `uninstall` with real systemd and lingering, a real `npm ci` building node-pty, a real Node.js download from nodejs.org, a real Mac, and a real WSL. `scripts/test-linux-systemd.sh` and `scripts/test-linux-docker.sh` cover the first three in containers, and haven't been run against this yet.

## A daily look for a newer agent (owner, 2026-11-09)

The owner: "have a check once a day to make sure and also adheres to the update path so my config says latest". Of the ways offered, the owner chose: the server checks once a day; Agents & providers shows an Update button on an agent when there's one; the Settings tab gets a small dot. `daemon/src/agent-update.ts`; `docs/PROTOCOL.md`, "Updating an agent".

1. **"Nothing automatic" in "Updating Claude Code and Codex" (2026-11-02) now covers installing only.** Finding out is automatic; installing still needs a person's tap and the confirm, which the server still requires (`confirmRun`). That section's 4, "A check runs on a tap", and its tradeoff that no card says an update is waiting until someone looks, are replaced by this. The rest of it stands.
2. **The same check as the Check button.** The daemon runs that check, so Claude Code's channel is read from `claude doctor`'s "Auto-update channel" line each time, and a Homebrew install follows its cask. The owner's config says `latest`, and nothing here writes that down. Codex's newest comes from its own `codex doctor --json`, as before.
3. **When it runs.** The first look is 15 minutes after the daemon starts, never at once. After that, each 30-minute tick asks whether a look is due: a day since that agent's last daily look began, and since its last check from a tap. When the look began is saved in `<support>/agent-updates.json` before it starts, so a restart, a restart loop or a crash mid-look waits out the day as well. A restart loop gives no looks at all if each run is shorter than 15 minutes, which is fine: the next long-enough run looks. A clock moved back by more than an hour makes a look due rather than waiting out the gap.
4. **Codex only while it's on for Hypernova.** Off means the owner isn't using it here, and its doctor asks npm, Homebrew or GitHub, so nothing should run for it unasked. A tap on Check still works while it's off. Claude Code is looked at wherever it's installed. Neither is looked at while its update runs.
5. **A failed look shows nothing.** When a look finds no newest version (the release file unreachable, Codex's doctor saying nothing, a Codex older than `CODEX_MIN`), the last check stays as it was, so neither the Version section nor the dot changes. The log gets one line with a code word (`release_list`, `no_latest`, `not_checkable`, `error`) and nothing the program printed. The next try is a day later, with no retry, so there's at most one request per agent per day.
6. **How the app hears it: a new optional field, nothing renamed.** `claude.update` and `codex.update` in the snapshot (`AgentUpdateNotice`), carried by the `{t:"claude"}` and `{t:"codex"}` messages that already exist. The server sends one when the notice changes: a check, a daily look, an update starting or ending, or the agent updating itself, which the 30-minute tick notices. No new poll. An older server sends no field, so there's no dot and no button; an older app ignores it. The notice is computed against the version installed now, so Claude Code updating itself in the background clears it.
7. **Agents & providers is a sealed piece**, so its drawing changed through nebrio-clean `providers-settings` CHANGE-4: a line `Version 2.1.320 is available.`, then **Update to 2.1.320**, `Updating to 2.1.320…` while it runs, or the command to copy where it can't update from here. Its files were copied in with only package and import lines changed. The connecting code (`ProvidersHost.kt`) passes the notice and the action. The action reads the Version section's view fresh (only `--version` runs on the server) and opens the same confirm as that section, now one function (`confirmAgentUpdate`), then sends the same request. If the fresh read can't update from here, it opens the agent's Settings, where the Version section says why.
8. **The dot.** A 6 dp dot in the app's accent just after the Settings tab's word. It's there while any server's agent has a notice and gone once none does. Settings always shows every paired server, so the dot counts every one. It's drawn over the bottom nav in `TabBar.kt`, so the sealed nav piece is untouched. Screen readers hear "An agent has an update". Nothing is on the session's chat screen, and nothing needs a fingerprint.
9. **Not proven:** a real day passing on the real server, a real release file, a real Codex doctor, a real phone hearing the notice, and the dot at the owner's small text size on the device. Everything was shown with stand-ins in a throwaway home and with Robolectric.

## Back closes the New session sheet first (2026-11-09)

The owner: "if I have a pop-up pressing back shouldn't try to exit out it should try to just close the pop-up first". With the sheet open over the sessions list, the system Back went to Home's "press again to leave" handler, because Android asks the handler registered last and Home's came after the one that closes the sheet. The sheet now has its own, registered after Home's, so Back closes it, also while a session is starting (which then appears in the list). Every other pop-up is a dialog window, which takes Back itself. `SettingsNavigationTest.theSystemBackClosesTheNewSessionSheetBeforeAnythingElse`.
## The phone asks only when Claude Code asks before switching models (2026-11-09)

The owner "selected a different model and the app and it got stuck with the terminal asking are you sure". The daemon typed `/model` into the shared terminal, counted it as done and showed the new model, while Claude Code 2.1.321 sat on its own "Switch model?" dialog. Of the ways offered, the owner chose the second: the phone asks only when Claude Code asks.

1. **When Claude Code asks.** Read from its code and run against the fake provider in a throwaway home: after `/model`, while the conversation's prompt cache may still be warm (a reply within the cache's lifetime, output since the owner last agreed, a model other than the last reply's), and when a PreModelSwitch hook asks. Enter or 1 is "Yes, switch to …"; 2, Esc, or ↓ then Enter is "No, go back". Its menu reader didn't see the dialog at all: it has no footer and no light rule over it, so the phone showed nothing either.
2. **The daemon answers "No, go back" at once**, so the terminal is never left waiting, checks the dialog closed, records nothing, and refuses with 409 `confirm_switch` carrying Claude Code's own lines read off the screen, not words of ours (`daemon/src/model-confirm.ts`).
3. **The phone shows those lines in the session's model picker**, which now stays open for the Mac's answer, with Switch and Keep: wrapped, not cut, at the small text size; one tap, no fingerprint. Keep sends nothing more. Switch sends the same request with `confirmSwitch: true`, and the daemon answers Yes and records the model only once the dialog has closed. Nothing new on the chat screen.
4. **The model shown changes only once Claude Code has switched**, on a shared terminal and on a `claude agents` job through `claude attach` alike.
5. **Old and new fit.** A new code and an optional flag, nothing renamed: an older phone shows the refusal's message, which carries Claude Code's words; an older server never sends the code, so a new phone never sends the flag.
6. **Not proven:** a real model, a real phone, and the PreModelSwitch hook's wording of the dialog (read from Claude Code's code, not seen on a screen).
## A default model for each agent (owner, 2026-11-09)

The owner: "I don't see a setting to set the default model in my settings for [Claude] code or [Codex] for that matter so there's functionality is in there we need to add it and then let me select which model". Of the ways offered, the owner chose the agent's own default, in the agent's own config file, so it applies everywhere, `claude` and `codex` started in a terminal included. `daemon/src/agent-settings-edit.ts`; `docs/PROTOCOL.md`, "Agent settings".

1. **What's written.** Claude Code: `model` in the user `settings.json`. Codex: `model` in `config.toml`, which was already editable and now sits with it. Nothing else: effort stays where it was ("Effort per model").
2. **What Claude Code's `model` takes**, checked in Claude Code 2.1.321 (its binary and `claude --help`) and its schema (SchemaStore's, shipped in `daemon/src/schemas/`): the schema says only "string", described as "Override the default model used by Claude Code". The binary takes an alias, `sonnet`, `opus`, `haiku`, `fable`, `best`, `sonnet[1m]`, `opus[1m]`, `fable[1m]` or `opusplan`, or a model's full id (`claude-opus-5-5`, with a `[1m]` suffix where offered). `/model` saves exactly the value its picker's row stands for, and its Default takes the key out (`model: undefined` in its settings writer). Anything else would only fail when a session asks the API. So **the phone is offered only what Claude Code's own `/model` picker lists for this account** (models.ts, the `initialize` answer the new-session sheet already uses), or the built-in aliases until Claude Code has answered, and **Default, which takes the key out**. The server takes a value only if it's in that list at the moment it's sent; a picker, never free text. The settings form's `model` row became the same pick, for the same reason (it was free text).
3. **Measured.** `test/default-model-e2e.test.ts` writes each built-in value through the real writer and runs the real `claude -p` in a throwaway home against the scripted API: `opus` asked for `claude-opus-5-5`, `fable` for `claude-fable-5-2`, `sonnet` for `claude-sonnet-5-5`, `haiku` for `claude-haiku-5-5`, and with the key taken out, `claude-opus-5-5`. With an API key and a stand-in address, not a subscription, so a plan's own mapping wasn't seen. A new process takes it, so the card says it applies to new sessions; a running session wasn't watched.
4. **A `/model` in a session writes the same key.** Claude Code 2.1.321 says "Set model to X and saved as your default for new sessions" (its binary's words; the session sheet's model-switch work found the same with a real session). So a model switched in a session, in a terminal or from this app, changes this default too. The card says so, and the screen reads the file again whenever the card is tapped, so the picker never ticks a value from before such a switch. A save against an older read is refused (409 `file_changed`) and read again, as for every key.
5. **Codex: the same card, its own list.** `GET /v1/codex/models`, as before; with no list, the card only shows. Codex's Default takes the line out of `config.toml`, so Codex chooses. That's new for Codex, and needs no list.
6. **Where.** A **Default model** section first on each agent's Settings page, above Account: what's set, by the name the agent's list gives it with the value saved under it, what it's for, and what its default means. It isn't in the list below any more. The text wraps at any size. Nothing on the session's chat screen, no fingerprint: a model lets nothing act without asking, so nothing confirms.
7. **The path that was there.** `PUT /v1/agents/settings` with `key: "model"`, and `value: null` for Default: the hash, the backup, Undo, the refusals for a read-only, linked or malformed file, the log line. No new writer.
8. **Older phones and servers.** The server adds `model` to Claude Code's `values` and `editable`, and a null choice to both agents' `model`: nothing renamed. An older app shows Claude Code's model as a "Model" row in its list, with Codex's words for it, and its Default as "Model's default"; picking either works. A newer app with an older server shows no card for Claude Code, since none is sent.
9. **Not done here:** the new-session sheet's "Default" row still names the model Claude Code's list calls its default, not the one this sets. The desktop has no short list yet; it has the form's pick.
10. **Not proven:** a real phone, a real subscription's list (`fable[1m]`, older versions), and a session already running.
## Checklists in the terminal (owner, 2026-11-09)

The owner, of Claude Code's "3 new MCP servers found in this project" on the phone: "didn't select anything here when a menu popped up to have me select MPCs that it found I need to be able to select these and submit". The card drew it as three single picks, the last swallowing "Enable selected" as its subtitle, and a tap did nothing useful.

1. **A checklist is a card of boxes.** Each row has its box ticked as the terminal has it, a tap ticks or unticks it there, and the submit item is a button in Claude Code's own words ("Enable selected", "Submit", "Next"). Single picks stay exactly as they were. Rows wrap, never cut, for the owner's small text size. It's the same card in the same place: nothing new on the chat screen, one tap each, no fingerprint.
2. **The ticks are read, never guessed.** After a tap the daemon waits until the screen shows the row's tick changed and puts that menu on the session before it answers; the phone shows a planet on the row meanwhile, and the old tick until then.
3. **Found on the real binary first** (2.1.321, a throwaway home, stand-in servers that are `/bin/true`): Enter or Space ticks a row, Enter on the submit item submits, ↑ from the first row goes round to the last row, never to the submit item. Enter is what the daemon presses, since Space types into AskUserQuestion's "Type something" row. Two checklists showed: the MCP servers one and AskUserQuestion's question with several answers. A third, "Pick which to remove" in auto mode's review of broad allow rules, is only in the binary's code.
4. **Read beside the screen reader, not inside it.** `termkeep/screen.ts` stays as it came (Shared terminals, written anew); `daemon/src/term/checklist.ts` reads the rows, the ticks and the submit item, and takes the title, body, footer and tabs from it.
5. **New optional fields only:** `checked` on a row, `submit` on the menu. A tick doesn't change the menu's id. An older phone shows the rows without boxes, and a tap still ticks or unticks them; a newer phone on an older server shows the single picks as before.
6. **Esc stays the terminal's.** On the MCP list it's "reject all", which saves every server as off, so the card has no Cancel for it.
7. **Not proven:** a real phone, and the card at the owner's small text size on the device. The desktop shows no menu cards yet, as before.
## The phone asks only when Claude Code asks before changing the effort (2026-11-09)

The owner approved giving the effort the same fix as the model switch ("The phone asks only when Claude Code asks before switching models"). Claude Code 2.1.321 draws one dialog for both, so the model's code was made general rather than copied (`daemon/src/model-confirm.ts`: `switchDialogOf(lines, kind)`, `typeAsking`; `askedRefusal` in `http.ts`; `ChangeAskedPart` in `ModelSwitch.kt`).

1. **When Claude Code asks.** Read from its binary and measured in a throwaway home against the fake provider: after `/effort`, while the prompt cache may be warm, and only on a model whose effort isn't per turn. Opus 4.6 and Sonnet 4.6 asked; Opus 5.5, Sonnet 5.5 and Haiku 5.5 changed at once. Its words: "Change effort level?", "Your next response will be slower and use more tokens", "This conversation is cached for the current effort level. Switching to low means the full history gets re-read.", "1. Yes, switch to low", "2. No, go back". The level is said as typed, in lower case. Measured: ↓ then Enter is No ("Kept effort level as high"), Enter on Yes switches ("Set effort level to low"). 1, 2 and Esc are the same dialog's keys as the model's, read from its code, not pressed here.
2. **The same answer as for the model.** "No, go back" at once, nothing recorded, 409 `confirm_switch` with `title` and `warning`; `confirmSwitch: true` answers Yes and records the effort only once the dialog has closed. A shared terminal and a `claude agents` job alike.
3. **The phone.** The session sheet's effort picker now stays open for the answer, as the model picker does, and shows Claude Code's words with Switch and Keep: wrapped at the small text size, one tap, no fingerprint. Before, it closed and showed the new effort at once. The "/" list's `/effort` helper shows the same words under its levels. Nothing on the chat screen. Switch, Keep and "Switching to …" reuse the model's words.
4. **Old and new fit.** The same code and the same optional flag on the effort route: an older phone shows the refusal's message, which carries Claude Code's words; an older server never sends the code, so a newer phone never sends the flag.
5. **Not proven:** a real model, a real phone, and the "/" list's helper on a screen (no screen test drives it).
## The New session sheet's Default names the default the owner set (2026-11-09)

The owner approved this follow-up to "A default model for each agent", whose point 9 left it undone: the sheet's "Default" row and its model chip named the model Claude Code's own list calls its default, even when the owner had set a `model` (the Default model card writes it, and so does every `/model` in a session). It now says what a new session will really start on.

1. **Claude Code.** `GET /v1/models` adds `setDefault` to the subscription's list: the `model` in Claude Code's user `settings.json`, as saved, with the id it runs and its name from Claude Code's own list (`{value: "sonnet", model: "claude-sonnet-5-5", name: "Sonnet 5.5"}`), or null when none is set. The daemon reads the file again on every ask (`claudeSetDefault`, `models.ts`), since a `/model` changes it with no broadcast. The list's own Default row is left as Claude Code's built-in one, because a running session's model picker uses the same list, and there its Default is `/model default`, which takes the key out.
2. **Codex.** Its list already marked `config.toml`'s `model` as its default, but kept that for an hour with the list. Now Codex's own `model/list` is still kept for its hour, and `config/read` is asked again on every ask over the connection that's up (no new connection just for it). A Codex that can't be asked keeps the rows it had. That `config/read` sees a file changed under it at once was measured on Codex 0.164.0 ("The agents' settings, edited"); here it ran against the fake app-server.
3. **The phone.** The New session sheet asks both lists afresh each time it opens, past the phone's own ten-minute keep (`models(fresh = true)`, `codexModels(fresh = true)`; the latter never sends `?fresh=1`, so Codex's list isn't asked again for it). Claude Code's Default row and the model chip are named by the set default (`ModelCatalog.startingOn`), and the row says what that model is for. Codex's default row and chip follow its list's mark, as before. **What the sheet sends is unchanged:** Default still sends no model, so Claude Code and Codex start on their own setting.
4. **Older phones and servers.** One new optional field: an older phone ignores it and names the built-in default, as before. An older server sends none, and the newer phone names the built-in default.
5. **Not done:** a project's own `.claude/settings.json` `model`, and the `ANTHROPIC_MODEL` environment, which Claude Code also lets choose the model, aren't read. A Codex `model` its list hides still shows Codex's own default. Another provider's default comes from its settings, as before.
6. **Not proven:** a real phone, and a real subscription's list.

## One side margin (owner, 2026-11-09)

The owner, with a screenshot of Home: "[have] the padding on the left and right line up with the [header's] on my left and right you can see like there's a little bit more padding on the body of the app and there isn't the header of Android", then "I mean shouldn't we be making components so that things aren't copied everywhere". They chose: line up with Android's status bar, on every screen, built as one value and shared layout pieces.

1. **12dp, both sides, set once.** In the screenshot the status bar's clock starts about 13dp in and its battery ends about 11dp in; Home's cards started at 16dp and its logo and section labels at about 20 to 22dp. 12dp is an estimate from a picture, so it's one token, `Spacing.side` (`theme/Tokens.kt`; docs/DESIGN.md, "Spacing"), and changing it moves every screen.
2. **Pieces, not numbers** (`components/ScreenEdges.kt`): `screenPadding()` for a list or a scrolling column, `screenSides()` for a card, a section's label, a line or a pop-up's outer edge, and `barSides()` for a top bar, where what's drawn at the ends sits on the margin and a round button's touch target reaches 4dp into it. The existing `Seam`, `GlassCard`, `ScreenScaffold`, `GlassDialog`, `GlassSheet` and the tab bar take them; there's no near copy of any of them.
3. **What moved:** Home (its cards, its group labels, its bar's logo and chip, the search field), History, Settings and every page under it, Statistics, the chat (its rows, its bar and status line, the message box, the quick prompts lined up with the box as before), an agent's screen, the New session sheet, the floating pop-ups and the toast, the banners, onboarding, Scan, Share. Settings' section labels and lines sat 4dp in from their cards; they're on the margin now, as Home's labels are. Padding inside cards, sheets and rows didn't change. Wider cards wrap a little less, so some text reflows.
4. **The sealed screens take it from the app,** as they take their colours: Scheduled (`LaterLook`), Files (`FilesLook`), Providers (`ProvidersLook`), Changes (`ChangesLook`), a web page (`WebLook`) and the terminal (`TermLook`) each gained `side`, from a change written in functional terms and made in their sealed folders (deferred-client CHANGE-2, files-browser CHANGE-3, providers-settings CHANGE-5 and CHANGE-6, changes-view CHANGE-2, web-viewer CHANGE-1, terminal-screen CHANGE-1), copied in with only package and import lines changed. The chat's send-later rows keep their 16dp inside the chat's column. The terminal's own page (the grid of text) still runs edge to edge. Statistics, usage, the bottom navigation, the message menu and voice had no side padding of their own at a screen's edge and weren't changed.
5. **A check keeps it:** `scripts/arch-check.py`'s `screen-side-margin` fails a number at the sides of a screen's edge (docs/PLATFORMS.md, "The rules' checks"), with `MARGIN_ALLOWED` for the exceptions, each with why.
6. **The desktop** shows the same shared parts, so its pop-ups and the shared settings lists' lines follow the token; its own window (the panes and their gutters) keeps its own layout, as it has no status bar to line up with, and isn't checked.
7. **Not proven:** that 12dp really lines up with the status bar on the owner's phone, at the small text size, and on a phone with a different status bar.
## Answers on every needs-you notification (owner, 2026-11-09)

The owner: "is it possible for notifications to have approved and deny buttons", then "make all of them have them", and of the ways offered, option 1. Only a tool's ask had buttons; a question, a plan and a terminal's dialog or menu only opened the app. `android/shared/.../data/NotifyButtons.kt` decides the buttons, `app/.../data/AndroidNotifier.kt` draws them and `NotifyActions.kt` sends them.

| What needs the owner | Its buttons |
|---|---|
| A tool's ask | Unchanged: Deny always, Allow only beside the whole command |
| Claude Code's own permission dialog in a shared terminal | No, and Yes only where the notification shows its command whole (the tool ask's rule: 240 characters, 4 lines, nothing masked or hidden). They press its first Yes and last No through the menu route, as the phone's card does |
| A plan | Keep planning and Approve plan, the plan card's meanings (Keep planning sends the card's message) |
| AskUserQuestion, or a terminal's menu, one pick of 3 choices or fewer | One button per choice, in Claude Code's own words. Android may cut them; nothing here shortens or rewords them. AskUserQuestion's "Type something." and "Chat about this" rows in the terminal aren't choices and aren't counted |
| More than 3 choices, several questions, a multi-select, a checklist, a menu that scrolls, or a wait with nothing to press (a question in words) | Open, which opens the session at its card. A wait with no menu keeps Reply beside it |

1. **Choices too alike to tell apart once cut get Open, not buttons.** Two choices whose first 12 characters are the same (case aside), a choice on two lines, one with hidden or reordering characters, or one masking would change (`AllowRule.exactText`) is no button: Open instead. 12 is a guess at what fits three to a row; the real phone decides it. The expanded notification lists the choices whole either way, so a cut button can be read in full above it.
2. **Buttons replace Reply on a menu's notice.** Three may be choices, and words sent while a menu shows only wait behind it. A wait with no menu has Reply as before, and Open.
3. **Nothing answers something else.** A question's or a plan's answer names its ask, which the server refuses once answered or gone (409 `resolved`), as before. A menu's names the menu's id and, new, when that showing came up (`menu.shownAt`): the server refuses `menu_gone` when the session's menu isn't that one, so a notification from an earlier showing of the same words (the same command asked twice) never presses the new one. Refused, the notification says "Not sent: this was already answered, or it has changed" with nothing left to press. Not through, it says so and its buttons are there again, as a failed Allow's. Two identical dialogs back to back with no look between them (the watch looks every 0.8 s) still read as one showing: the same words, the same command.
4. **The rules that stand, stand.** Every button needs the phone unlocked (`setAuthenticationRequired`, "Notifications' Allow and Deny still need the phone unlocked"); no prompt of the app's own. The lock screen shows who waits, never what: a menu's notice is now private, with "Unlock to see what it asks." Answers go to the server the notification names. The notification switches still decide whether one is shown; a failed or refused answer is said whatever they say, as a failed reply is. Commands are masked as on the widget where they aren't whole.
5. **Old and new fit.** `shownAt` is a new optional field on the menu and on the menu route's body: an older server doesn't send it and ignores it, so the menu's id alone is checked as before; an older phone never sends it. The question and plan answers are the cards' own.
6. **Not proven:** a real phone (how Android cuts three buttons at the owner's small text size, and that the lock really asks before each), a real Claude Code dialog and menu answered from the shade, and an app with Notification access, which can press these too (SECURITY-MODEL risk 23).

## Image paths in the chat open the viewer (owner, 2026-11-09)

The owner: "whenever there's ... a path to an image on the server [I] click on that and it just a simple view of the picture is fine", not a web link (those open the browser). Of the ways offered, they chose the second: such a path in the chat becomes a link to the phone's existing viewer, and the server opens one narrow place in `~/.claude` for it, where agents save their pictures. This is an exception to "the session's chat screen stays clean", asked for by the owner.

1. **Which paths are links** (`Links.picturePath`, `Links.pictures` in `data/Links.kt`): absolute (`/…`, not `//…`) or in the home folder (`~/…`), the name ending `.png`, `.jpg`, `.jpeg`, `.gif` or `.webp` in any case, with something before the dot. As plain text (not glued to a word, an address or another path before it, and trimmed of the punctuation after it as addresses are), in backticks (a span that is one path whole may hold spaces), in an `@"…"` mention (spaces too), as a Markdown link's target (`[the render](/srv/out/e.png)` shows its words), and in a paragraph of paths alone, which stays the code block that copies whole. A web address stays a web address, `.../a.png` at the end of one included.
2. **A path relative to the session's folder stays text.** The renderer doesn't know the session, a reply's `logo.png` or `src/a.png` is as often a name as a place, and an agent's own folder or a worktree may not be the session's. Claude writes the pictures it saves as full paths.
3. **Where.** Claude's replies and the owner's own messages (and a prompt command's words), through the chat's one Markdown renderer, so also where that renderer already draws links: a plan's card, the message menu's text, table cells and a Markdown file's Reading view. Not tool rows, command output or the terminal, which draw no links, and not an agent's card. A link looks like the chat's web links (mint, underlined) and wraps with its text; nothing else on the chat screen changed.
4. **A tap** goes through the app's one link handler (`LinkHandler`) to `Opener.file`, the viewer Files uses, with its zoom; no confirm, since nothing leaves the phone. What the server refuses opens the viewer with the server's own reason, as Files does. On the desktop the opener says files are on the phone, as for a read row.
5. **The server: one narrow exception** (docs/SECURITY-MODEL.md, risk 26; docs/PROTOCOL.md, "A session's pictures"). For viewing only, a regular file under `<CLAUDE_DIR>/jobs/<id>/tmp/`, at any depth, with a picture's name, not a file with keys, whose first bytes are a PNG's, a JPEG's, a GIF's or a WebP's; its type is what the bytes say. Everything else under `~/.claude` stays `locked_folder`, links are judged where they lead, the viewer's 20 MB stands, it never downloads and is never listed or offered in the picker. Written in the sealed sandbox as `files-server` CHANGE-2, from a description in functional terms that said nothing may run Claude Code, and copied in with only import lines changed (`daemon/src/files/`, `daemon/test/files/`). Its run's log shows nothing outside its own folder and no Claude Code run.
6. **`~/` is the home folder** in `GET /v1/file`'s path, on the server, in the same change, since the phone doesn't know the server's home folder. An older server judges `~/…` as written and refuses it; an absolute path works on either.
7. **View only.** The answer is marked view only, as a plan's is, so the viewer offers no Send, Save or Open with, and shows the files part's own note, "Written by an agent. You can read it here, but it can't be copied or sent." Those words belong to the sealed files part and weren't changed.
8. **Not proven:** a real phone tapping a real path, the small text size's wrapping on one, and a picture Claude Code itself saved in a real session's `tmp` folder: the tests use throwaway homes and planted files.

## Voice: Discard, Edit and Send it (owner, 2026-11-10)

The owner, of talking with the mic left open: "when I'm sending there's a send it button and then I can press the check mark in the input but ... it's not very clear that what this does is stop it doesn't actually send it in my mind you would either press send it to immediately send it or [an edit] button to edit it instead". Of the ways offered, they chose the second: while listening, the panel shows three labelled buttons, Discard, Edit and Send it, and the check mark in the box goes.

1. **The buttons.** While the mic is open with no finger on it, the panel shows Discard, Edit and Send it, in that order. Discard and Send it do what they did. **Edit** stops listening, keeps the words (waiting for the last ones, up to the same 3.5 s a send waits), puts them in the box after what's there, and then focuses the box and opens its keyboard, with the cursor after the words. Nothing is sent. Edit with nothing heard still opens the keyboard.
2. **A box that doesn't send (the New session sheet) shows Discard and Edit.** Its main button said "Finish", which stopped and kept the words; Edit does that and opens the keyboard, so a third button doing the same without the keyboard would be the confusion the owner described. Start stays the way to begin the session.
3. **The key shows the mic while listening hands-free**, lit and filled as while held, without growing. Removing the tick left that face empty, and the mic is the least surprising thing there: it's what was tapped to start. A tap on it still stops and keeps the words, with no keyboard and no send, as the back gesture does. Holding the mic to talk and letting go is unchanged.
4. **TalkBack:** the panel is hidden from a screen reader (it would be transcribed), so the key's actions while listening are now the panel's: Discard recording, Edit, and Send it when the box sends. "Stop and keep words" is gone with the tick.
5. **Spacing, the app's new direction:** each button is a full 48 dp target, 12 dp apart and 12 dp under the words, the three sharing the panel's whole width (under the loudness mark too), all as tall as the tallest. Their labels are words that wrap at any text size, never cut. The panel already sits on the shared side margin in both boxes (the chat's bottom column and the sheet's prompt column take `screenSides()`), so its edge didn't change.
6. **Made in the sealed folder,** as voice-typing CHANGE-6, written in functional terms and saying nothing there may run Claude Code, and copied in with only `package` lines changed (`data.voice`, `ui.voice` and their `:desktop` tests). Its run's log shows nothing outside its own folder and no Claude Code run. The host's part is hand-written: `VoiceBox.focus` goes on each box's field, and `BoxVoice.editBox` focuses it and shows the keyboard.
7. **Not proven:** a real phone (the keyboard really opening after Edit, the words from Google's speech landing first, the buttons at the owner's small text size under a real finger) and TalkBack itself.
## Remove from list leaves a terminal it doesn't hold open (owner, 2026-11-10)

A `claude` started in a plain terminal on the server and left at an empty prompt ("New session") showed "Can't remove … yet: It's open in a terminal on the server that Hypernova doesn't hold, so it can't close it from here. Close it there, then remove it." Of the ways offered, the owner chose the first: "do option one for the removal". Remove takes it off Home and into History on the server, and leaves that terminal and its `claude` running untouched; if that `claude` gets a new prompt, or otherwise works again, the session comes back to Home. This replaces, for such a session, "a terminal Hypernova doesn't hold still says to close it there" in "Delete takes a session off Home, History brings it back" (2), and "What can't be deleted says why" (4) of "Delete for every finished session".

1. **Nothing is signalled or closed.** The route only writes the session's line in `deleted-sessions.json` with its claude's pid and `open: true`, as for any removal. A session at work, or waiting on the owner, is still refused (`at_work`), as before.
2. **It stays in History while that claude rests.** The registry's looks pass over the same claude (its pid), and its hooks are ignored, as for any session taken off Home, so a late word or the daemon's restart doesn't put it back.
3. **What brings it back:** a new prompt typed there (its `UserPromptSubmit` hook), or Claude Code's registry saying that claude is `busy` or `waiting` again (a turn of its own, a task's notification, a dialog). Either one takes its line out. A new `claude --resume` of it brings it back as before. `/clear` there is a new session, as always.
4. **It's the server's list,** so every client sees it go and come back.
5. **The confirm says it plainly:** "The terminal on the server stays open, and Claude Code keeps running there. It goes from this list into History, and comes back here when it gets a new prompt there." On the phone's menu and swipe and in the desktop's pane alike (`DeleteKind.LeaveOpen`, from `:shared`).
6. **Old and new fit, with one new optional field.** A newer server marks such a session `removeLeavesOpen: true`; the clients offer this only then. An older server sends nothing, so a new phone shows today's "Can't remove" dialog and sends nothing. An older phone on a newer server shows that dialog too.
7. **Not proven:** a real `claude` in a real terminal (the tests use a process they start in place of it, with a hand-written registry entry and hooks), and a real phone.

## Only an agent that's set up can be picked (owner, 2026-11-10)

The owner: "when starting a new session if codex or Claude isn't set up for that server you shouldn't be able to even select the button". The New session sheet showed Claude Code and Codex wherever both were installed, whatever state either was in, so a session could be started on an agent that couldn't run it. One rule, in `:shared` (`AgentReady`), for the phone's sheet and the desktop's form.

1. **What "set up" means.** **Claude Code:** installed (an older server that doesn't say always had it), and its account isn't signed out or without a plan, unless a provider other than the subscription can run it, as the sheet's provider choice already allows (`healthyOther`). A limit, a hold or no credit isn't "not set up": the sheet says those as before and lets a session wait or go elsewhere. **Codex:** installed, not older than Hypernova needs, signed in, no problem reported by the server. **Codex being off for Hypernova still counts as set up:** its first session turns it on by design (docs/PROTOCOL.md, Codex, "The connection"), and while it's off the server reads neither its account nor a problem. On, with its account not read yet, nothing says it isn't, so it counts too.
2. **The choice shows where both are installed,** an old Codex too (before, a Codex too old wasn't offered at all, with nothing said). A server with one agent installed looks as before, with no choice, unless that one isn't set up.
3. **One that isn't set up is dimmed and can't be picked,** with one short line saying why in existing words: "Claude Code is signed out on k1", "Your Claude plan may have ended", "Codex is signed out on k1", or the server's own sentence for a Codex too old or in trouble. New words only where none existed: "Claude Code isn't installed on k1", "Codex can't be used on k1 right now" (a problem with no sentence). Lines wrap at any text size. While the sheet is on Claude Code, the subscription's own line below says Claude Code's part, with Add a provider, so it isn't said twice.
4. **The sheet starts on the agent that's ready,** and a remembered pick of the other one falls back to it. Only opening the sheet changes nothing kept: until a session starts, the remembered pick stays, so once that agent is set up again the sheet opens on it. A session started on the fallback is remembered as any start is. The same while the sheet is open, as a snapshot changes.
5. **With neither ready it says so and Start stays off:** "Nothing can start here until Claude Code or Codex is set up on k1." This is new for a server with Claude Code alone, signed out and with no other provider: before, Start was on and the server refused.
6. **All servers:** the sheet is the chosen server's, so its agents are that server's.
7. **No wire change.** Everything is read from what servers already send (`claude`, `codex`, `account`, `providers`), so an older server is judged by what it says.
8. **Not proven:** a real phone at the small text size, and real sign-outs: the tests use fake servers' states.
## The Console look (owner, 2026-11-10)

Of four mockups of a new look (on `design-mockups`), the owner chose D, "Console, spaced", "but for the background keep the space background that I currently have with the Stars and stuff". Then, of the ways to build it, option 1: new pieces written through the sealed process, Home and the chat first, other screens later in batches (LATER L152). docs/DESIGN.md, "The Console look", has the look, its pieces and its tokens.

1. **The pieces are a sealed part,** `ui/console/` in `sharedui`: written in nebrio-clean's `console-kit` from a description in functional terms (its `SPEC.md`, with D's pictures beside it, saying nothing in the sandbox may run `/opt/claude`), and copied in with only their `package` lines changed. Three changes followed, written the same way while connecting it: a key's and a tab's tap carries its label, as screen readers and the app's tests find them (CHANGE-1); the message box is never taller than the room it's given, so a long message above the keyboard scrolls inside it instead of pushing it under the keyboard (CHANGE-2); a key can be described by its state while its tap keeps saying what it does, "Filter on" and "Filter sessions" (CHANGE-3). The four runs' logs show every file read or written inside its own folder and no `claude` program run. Its 41 tests came in to `:desktop`. A change to a piece is a `CHANGE-n.md` there, never an edit here.
2. **The star chart stays behind every screen,** as the owner asked, instead of D's flat warm grey, and nothing about the chart changed. The boxes are filled bg900 at 90%, so words never sit on the chart's stipple, and the chart shows between the cards and faintly through them; their outlines are stronger than Atlas's hairline, which all but vanished over the grid.
3. **D's colours were for its warm grey; these are Atlas's tokens** (amber, the mint accent, the red, the inks), through `atlasConsoleLook()`, so a theme moves them too. Decided while building, for the owner to overrule: D's greener Allow and warm inks weren't carried over.
4. **The app's words, in its own case.** The mockup wrote everything in lower case (`needs you`, `sessions`, `deny`); the build keeps the app's sentence case for names, groups, tabs and buttons (`Needs input`, `Sessions`, `Deny`), with the tags in capitals and the state's words in lower case as D has them (`ASK needs you to allow`). The logo stays the Nebula, not D's `hn:~`: it's the way home and the owner's chosen mark. Both decided while building, for the owner to overrule.
5. **Each card shows the model and the effort** (LATER L151), with the mode: `model opus-5.5 effort high mode ask first`. The model is the session's own (`Session.model`, as the model chip names it, in lower case with dashes); the effort is `Session.effort`, the reasoning effort the server reports for a Claude session (`default` while it hasn't said; none for Codex); the mode is `Session.mode` in the app's words. To make room the card dropped what D drops: the seam with its planet and hairline, the state chip (now the tag and its words on the first line), the mode's glyph, the CODEX and count chips (now keys and values, `agent Codex`, `blocked 2`, `waiting 1`, `held 1`, `shells 1`), and the title's larger face. Nothing else on the card went: its age, the unread point, the search's snippet, a limit's line, a died job's line, and the computer's name, now `project@z2` on every card.
6. **Everything is a full 48dp to the touch, with room round it,** and nothing ellipsises at the owner's small text size: titles, commands, state words and lines wrap. The bar's keys keep their targets and close their gaps when short of room, then wrap onto a second line; nothing scrolls sideways or is squeezed. The computer's chip on Home's bar drops its route's glyph (TalkBack still says the route) so the bar fits a 392dp phone on one line, with gaps under the full 18dp there; at 420dp they're full. On a 360dp phone the chip goes to a second line of the bar, and the list starts under it. A background shell's mark is `shells 2` among the keys and values, so on a narrow phone the card may grow by a line for it: this replaces "A Monitor is Working, a shell is a mark", 7's "the card is no taller". The chat's status band wraps instead of scrolling sideways, and its agents, blocked calls and Compact are keys of their own.
7. **What behaves as before:** the swipes, the long-press menu, Allow and Deny on the card (Allow 1.5 times as wide as Deny, on the right, 28dp away), Answer for a question, the filter, the sort, the search, All servers, the usage pop-up, the offline, account and provider cards, the Settings tab's mark for an agent's update, and in the chat every part of Settings → Session top bar, its order and its taps. The messages were left alone: another branch is redrawing them.
8. **Not proven:** a real phone (how the boxes read over the chart on its OLED and at its brightness, the small text size's wrapping, the 48dp targets under a thumb), and the desktop, which doesn't use the pieces yet.
## The chat's messages, drawn new (owner, 2026-11-10)

The owner chose the app's new look from four mock-ups: D, "Console, spaced", on today's star background (as relayed to this branch: "the app's new look is D, 'Console, spaced', on today's star background"). In D the chat reads like Claude Code's own terminal: one monospaced font, a `>` before the owner's message, a dot before Claude's reply and before each tool row (`Read(src/parser.ts)`), square boxes for code, no rounded corners. This change is the chat's messages only, written in the sealed sandbox as the next piece of the Apache-derived code to go. The chat's frame (its top bar, status line and message box) and Home are another branch's.

1. **The owner's messages, Claude's replies and tool rows are a new part, written in the sandbox from a description and kept as it came** (only `package` and `import` lines changed): `ui/reply/` in `sharedui`, `data/reply/` in `:shared`, its 155 tests in `:desktop` (`nebrio-clean/chat-render`, SPEC.md and two changes). It reads Markdown (paragraphs, headings, lists, bold, inline and fenced code, tables, rules, closed mermaid blocks, paragraphs of paths alone), finds links, and draws the three kinds of row. Its look comes from the host (`ChatLook`, `chatLook()` in `ui/chat/ChatRender.kt`: colours, the monospaced styles, the side margin, Reduce Motion) and what a tap or a copy does too (`ChatCalls`, `rememberChatCalls()`). What it replaced is deleted, with its unit tests: the old messages, `markdownLite`, the block reader, the code block and tool row in `Transcript.kt`, `MarkdownTable.kt`, `Linked.kt`, `data/Links.kt` (now `data/reply/LinkRules.kt`, which `LinkHandler`, the phone's browser, the terminal and the desktop read), `pathsAlone` and `cellMarkdown`, and LinksTest, PictureLinksTest, LinkedTextTest and MermaidTest's block tests. Before they went, they all passed against the new part, through import aliases and, for the two that called `markdownLite` and `linked`, a throwaway shim of those names over the new part (deleted with them). 58% of the code lines this removed matched the original's; 5.7% of the new part's lines (38 of 661) appear anywhere in the original, the longest run 5 lines, mostly Compose's own idioms (`modifier: Modifier = Modifier`).
2. **Every behaviour stays.** Web links ask first; a picture's path opens the viewer (the rules of "Image paths in the chat open the viewer", unchanged); a dev server's address opens its preview; code copies whole on a long press and as TalkBack's action; tables scroll sideways only when even wrapped they can't fit, their rows one stop each with Copy table; text selects; nothing is cut off at the small text size (the part's tests run at font scales 0.85 to 2.0 at 320dp).
3. **What the look is**: docs/DESIGN.md, "The chat's messages, Console, spaced". The owner's message is on a band that reaches the screen's edges (the desktop's pane gives it 4dp, `LocalChatSide`); a command leads with its name, `> /effort high`, and a shell line is `! npm test`; a folded run is a tool row, `● Used 3 tools Read ×3 · Bash ×2`.
4. **Gone with the old look:** the `YOU` and `CLAUDE` labels (the marks say whose a row is, and TalkBack hears "You" and "Claude" from them), the command chip, the tracked capitals on tool rows and table headers, the middle ellipsis on a long path, and naming only the first reply after a message (`ToolRuns.labelled`): every reply has its dot. The plan card, the message menu and Files' Reading view draw Markdown through the same part, so they're monospaced too.
5. **Changes made in the sandbox while connecting** (`CHANGE-1.md`, `CHANGE-2.md`): a code box's words take their own width, so a tap at their middle lands on them (the old picture-path test found it); and every tool row is at least 32dp tall, tappable or not, so a short row that can't be tapped never hands its words to the enlarged touch target of a tappable row above it (FilesScreensTest found that one).
6. **Decided while connecting:** `:desktop` is now a friend of `:shared` too, as `:app` is, so the part's reading tests run there with the rest of its tests. Tests of the frame that read the old look's words were changed to the new ones (`USED 3 TOOLS` to `Used 3 tools`, `SENDING…` to `Sending…`, a tool row's text whole, `Read(main.ts)`), and the conversation test finds "You" and "Claude" on the marks.
7. **The run:** the sealed process's first run stopped on an expired login and was resumed with the same description. Its log shows nothing opened outside its own folder and no Claude Code run.
8. **Not proven:** a real phone at the owner's small text size, a long streaming reply (a table arriving row by row, the dot blinking), TalkBack reading the marks, and the desktop at a real window: the tests are Robolectric's and the desktop's test window.

## A job drawn for another size takes typing (owner, 2026-11-10)

The owner, on a rename from the phone refused as "Claude is showing something in the terminal (a question or a menu)": "I couldn't rename this session I think was happening as it's saying the auto complete and thinking that I need to answer". The terminal showed an idle box holding Claude Code's dim prompt suggestion, a `recap:` line above it and a status line of several lines below.

1. **The suggestion wasn't the cause.** Measured on Claude Code 2.1.322 against the fake provider (`prompt-suggestion-e2e.test.ts`): a box holding only a suggestion already read as empty (its first letter inverse, the rest dim), and a rename and a prompt went in, with a recap, a session name in the rule, the owner's 84 by 59, a status line of three lines, Claude Code's fullscreen view, a scrolled history and a background agent too.
2. **The cause:** the session was a `claude agents` job. Claude Code draws a job for one size, the last of its `claude attach` clients to attach or resize, and sends all of them the same frames. A holder of another size then holds a frame with its box below its last row and nothing to answer, so typing found no box (`no_input`). Opening its terminal on the phone resized it, Claude Code drew it again, and the box and suggestion showed: what the owner saw. The server had two `claude attach` holders on one job that afternoon (its terminal log). With two of the same size both kept their box; of different sizes, every route was refused (`waiting`) on the one not drawn for: rename, prompt, effort, mode, model and /btw.
3. **The fix is the daemon's** (`terms.ts`, `redrawAttach`): a `claude attach` holder that answers `no_input` while Claude Code's registry doesn't say it waits is made to say its size again (a phone connection for a moment, one row shorter and back), and the typing is tried once more when a box shows. /model, /effort and /mcp, which read the screen before typing, do it first. A real dialog still refuses, unsent words still say so, a plain `claude` is never resized. The holders and the screen reader were right, so nothing sealed changed, and the owner's running terminals get it as soon as the daemon is updated, without restarting a session.
4. **What it costs:** for that moment the session's terminal counts one phone more and the holder is a row shorter; another client of the job is then the one drawn for another size, until it's used.
5. **Not proven:** the owner's own phone and terminals; /mcp and a queue edit on a job drawn for another size (they go through the same code); who opened the second holder on the owner's server.
6. **Reading the suggestion itself, for later** (nothing built): its words are on the screen, the first letter inverse and the rest dim in the box's first row, and read whole there (`fixtures/suggestion-screens`). Claude Code's other dim hints in the box, such as "Press up to edit queued messages", are drawn the same way, so the words alone don't say which it is.
## A rewind typed in the terminal (owner, 2026-11-10)

The owner, on a card whose chat didn't match its terminal: "the conversation and terminal and the one in the app don't match up in fact the conversation in the app is from a different session I'm not sure if this is related but I went to the terminal and did a rewind on this". He had typed Claude Code's own `/rewind` in that session's terminal. What Claude Code 2.1.322 does is in docs/PROTOCOL.md, "A rewind in the terminal".

1. **What was wrong.** Claude Code's rewind keeps the session's id and file, writes nothing when it rewinds, and logs the next message as going on from the entry before the one it went back to. The turns after that point stay in the file. The daemon read the file top to bottom and showed every line, so the chat kept the turns the terminal had dropped, with the new messages after them. The card never read another session's file: the terminal's registry entry and the hooks named the right session and file in every case tried (two sessions in one folder, the other written last; `/rewind`, `/clear`, `/resume`). The chat in the owner's picture asks about "the five PR descriptions from my previous message", the same session's subject, which fits turns rewound away rather than another session's. That's a reading of the picture, not something measured on his server.
2. **The card follows the conversation the terminal is in,** as "A rewind replaces the session" says a rewind does, with what a rewind in the terminal allows: one card, the same title exactly, the turns after the point it went back to gone from every client (`event.removed`), its last words the last reply left. It's the same card because Claude Code keeps the same session: there is no old one to hide, and nothing is copied or stopped.
3. **Taken out when the next line comes,** from the terminal or a client. Claude Code writes nothing at the rewind itself, so until then the chat still shows the later turns. Decided while building, for the owner to overrule: the other way, reading the terminal's screen for the rewind's menu, would guess from words on a screen another branch is changing.
4. **Only a step back past one of the owner's messages counts,** so tool results and hook lines that point back, which Claude Code writes in normal turns, change nothing. Rewinding to before the very first message, 2.1.322 logs the next one after the old last line, and its own `/resume` then shows the earlier messages: the chat shows what `/resume` shows. "Summarize from here" is a compaction and is shown as one.
5. **The transcript reader is a sealed piece,** so the reading changed through nebrio-clean `normalize-server` CHANGE-3, in functional terms, saying nothing in the sandbox may run `/opt/claude` or work outside `/job`. Its log shows every file it read or wrote under `/job` and no `claude` run, apart from one backup it wrote to the sandbox's own empty `/tmp` and deleted at once, which it reported itself. `contract.ts` and `reader.ts` came in unchanged, its tests with only their import paths changed. The hub takes back what the reader names and keeps the card's last words right (`hub.ts`).
6. **`/clear` and `/resume` in the terminal already followed** and are now tested with the real Claude Code: the card moves to the session the terminal runs, and a session resumed there shows the conversation from its newest entry back. The Clear button coming next relies on the same.
7. **The server on k1 (0.28.2) reads transcripts the same way,** top to bottom, so it has the same cause. A release with this fixes it there. The updated server reads each transcript again from its start, so a session rewound before the update comes out right once a message has followed the rewind; with none yet, the next one puts it right. Whether a phone that kept the old chat shows it again before reloading the session wasn't tried.
8. **Not proven:** the owner's own session on k1 (its Claude Code version wasn't known, and the rewind was only measured on 2.1.322), a rewind that also restores files, and a real phone. Agents started in the turns taken out keep their cards, and History's search reads the file as it is.
## A Font setting (owner, 2026-11-10)

The owner: "have an agent [create a] setting that I can change the font have this one or allow me to have the original one that we had before the UI design and then maybe one other". So Settings → Display has **Font** under Text size, with three choices, and a pick shows at once on every screen. docs/DESIGN.md, "Type", has the table of which face is where.

1. **Console**, the default, so nothing changes until the owner picks: JetBrains Mono for the Console pieces' and the chat's words, as the Console look has it, and Manrope where the screens are still Atlas's.
2. **Original**: the fonts from before the Console look, read off the code before it (`4838f228`): Manrope for words everywhere (titles, group names, tabs, buttons, the state's words, messages, headings) and JetBrains Mono for code, commands and paths. The Console layout and boxes stay; only the faces change, at the Console look's sizes and weights.
3. **Noto Sans**, the third, chosen while building, for the owner to overrule: a humanist sans with a large x-height, open shapes and screen hinting, so it reads well at the owner's small text size, and it looks unlike both Manrope and the monospace. Lato was the other candidate; its x-height is smaller (0.506 of the em against Noto Sans's 0.536 and Manrope's 0.54). Both files (Regular and Bold) are Noto Sans 2.004, unmodified, under the SIL Open Font License 1.1, taken from the Ubuntu package `fonts-noto-core` (nothing downloaded); the licence is `third_party/fonts/OFL-NotoSans.txt`, copied into the APK's `assets/legal/` and the desktop's packages with the others. They add about 1 MB to the APK and the desktop client.
4. **Code stays monospaced in every choice:** the chat's code boxes, inline code, tool rows, a command's name and a `/command` or `!` line; the exact command on a Home card; every path, id and meter (`Type.mono`); the terminal.
5. **One place, no per-screen code:** the choice is one state in `sharedui` (`ui/theme/Faces.kt`), and `Type`'s words styles, the Console pieces' look (`atlasConsoleLook()`) and the chat's (`chatLook()`) read it as they draw. Two exceptions, both because a style was kept before it was drawn: the mode's words and a seam's trail on a session's strip (`SessionMeta.kt`) are read as they draw now, and a card's swipe words are measured again when the face changes. The phone keeps the choice beside the text size; the desktop has no Font setting yet and stays on Console.
6. **The chat's part needed a change, written in the sealed sandbox** (nebrio-clean `chat-render`, `CHANGE-3.md`), because it couldn't tell code from words: every face was assumed monospaced and inline code differed only by colour. `ChatLook` now takes a `code` style for code boxes and tool rows, inline code and a command's name take its face at the words' size, and `OwnerLine` has `command` for a command or shell line. With the same face for both, nothing drawn changes. The run's log shows nothing opened outside its own folder and no Claude Code run; its files came in with only `package` and `import` lines changed, with its tests (165 there).
7. **The Console pieces needed no change:** their look takes one face, so the host gives the words' face to every piece and a copy of the look with JetBrains Mono to the command box (`consoleCodeLook`). Another branch was changing `console-kit` at the time. If the Console pieces later show other code (a path, an id), a `code` face in `ConsoleLook` would be the cleaner way, as a `CHANGE-n.md` there.
8. **Not proven:** a real phone (how Manrope's and Noto Sans's thinner strokes read over the chart at the small size), TalkBack, and the desktop. Mermaid diagrams keep Manrope and the home screen widget the system's fonts.
## Pop-ups in the Console look (owner, 2026-11-10)

The owner, on the phone with 0.28.113, after Home and the chat's frame moved: "I don't think all the buttons were adjusted like the attachment buttons or the session drop down to a lot of the windows". This is the second batch of "The Console look" (LATER L152): every pop-up, sheet and menu window, over the star background, with the owner's further words that afternoon on Home's cards, its bar, the chat's band and Jump to latest. docs/DESIGN.md, "The Console look", has what each looks like now.

1. **One frame for every window.** `GlassDialog` and `GlassSheet` (and the chat sheets, which are `GlassSheet`s), on the phone and the desktop alike, are a square box of the page's colour with a 1dp outline, on the side margin. **It's solid**, so a pop-up opened over another (a picker over the session sheet, a confirm over the long-press menu) hides the one under it: before, the glass at 93 to 95% let the lower one's words show through. The blur and dim of the app behind, swipe-down, Back closing the pop-up first, a tap outside and the toast drawn on the window are unchanged. The names `GlassDialog` and `GlassSheet` stay, so nothing calling them changed.
2. **The window provides the look, and the kit follows it.** Rather than rewrite some forty pop-ups part by part, the window provides the Console look as a composition local (`LocalConsole`, `popupConsoleLook()` in `ui/theme/ConsoleAtlas.kt`), and the kit's own parts draw in it where it's provided: words in the one face at the Console sizes, wrapping whatever their line limit; pills as `ConsoleButton`s; seams and picker headings in sentence case with no planet or rule; cards, choices, fields, the search field and picker rows as square boxes; segments as `ConsoleChoices`; switches and ticks as `ConsoleSwitch` and `ConsoleCheck`; rows and a sheet's actions as `ConsoleRow`s; state chips as tags. Outside a pop-up nothing changed, so Settings, History and the rest stay Atlas's until their batch, which can provide the same local. `ui.console` became a kit layer beside `ui.components` (`scripts/arch-check.py`, `sharedui-layers`) so the kit can draw with its pieces. Decided while building, for the owner to overrule.
3. **New pieces went through the sealed module,** nebrio-clean `console-kit`, each written in functional terms and copied in with only `package` lines changed: CHANGE-4 (`ConsoleRow`, `ConsoleChoices`, `ConsoleSwitch`, `ConsoleCheck`, a long press on `ConsoleButton`, and the status band on one line), CHANGE-5 (`ConsoleTitleLine`, a pair with no key, a pair at the end of the row), CHANGE-6 (a line held to a few lines), CHANGE-7 (a smaller key and a bar that keeps to one line) and CHANGE-8 (a heading that folds its group). Two other sealed parts took a change of their own for their frames: message-actions CHANGE-1 (each action a square box with room between) and voice-typing CHANGE-7 (`TalkLook.square`: the panel, its buttons and the note square). Every run's log shows each file it read or wrote inside its own folder (apart from Claude Code reading back its own saved tool output in the sandbox's home, which is that folder's `.home`), and no `claude` program run.
4. **The windows the owner named:** the session sheet (its tabs wrap onto a second line rather than scrolling, each whole; its links and agents are rows; Overview, Permissions, Agents, MCP, Commands and Session as before), its model and effort pickers and their Switch and Keep, the attachment choices (three square buttons sharing the row, 48dp tall, 12dp apart; the paperclip and the waiting files in the box square too), the New session sheet (the same solid box; the agent choice as `ConsoleChoices` with the one not set up dimmed and its reason under it; the chips, the prompt box and the foot square, the chips keeping their whole words and going onto a second line when they don't fit, where before the project's name was cut; Start filled, held to schedule as before), the long-press menu and its confirms, the message menu and its rewind confirm, the shared confirm, the usage pop-up's frame (its body, the sealed `usage-panel`, keeps its own look inside it, rounded section headings and Manrope included: its frame and margins don't clash, so no change was made there; a `usage-panel` CHANGE can square it when its batch comes) and the voice panel.
5. **The chat's status band stays on one line** (owner: "don't like that the top session bar also wraps now if there's not enough room then you need to let it scroll left to right but really we don't need the word model that's obvious and then that effort we don't need the word effort either"). Too long, it scrolls sideways, fading over 24dp at an edge with more beyond it; TalkBack hears the whole sentence as before. The model is its name (`Opus 5.5`) and the effort its word (`high`); `ctx`, `mode`, `5h`, `7d`, `tokens`, `cost`, `turn`, `pace` and `git` keep their keys, since `42%` or `ask first` alone would read less plainly. So they're in view on the one line, the blocked calls' key now comes straight after the state, and Compact straight after the context's share (after the state when that's off): decided while building.
6. **Home's cards, shorter** (owner: "it's probably a bit redundant to put ask and need you or run and working we could just have like run or ask and that's enough context and then fill that space with the name of the session at server name so that we can consolidate these cards a little more", then "yeah we can get rid of the folder name in the session list"). The first line is the tag, the title with `@z2` after it, quieter, and the age; the state's words and the `project@server` line are gone, so a card is two lines shorter. TalkBack still hears the state in words (a Working card's "working for 12 minutes" too), the title, the project on its server and the age. A working card no longer shows how long its turn has run, only its age; the chat's status band still does.
7. **The model and effort on a card** (owner: "for the model and effort we probably don't need the labels model in the effort in the sessions list we can just say the model name / the effort level so [opus] 5.5 / high for example", then "and then the mode will be right aligned we don't need the mode label"): `Opus 5.5 / high` by the model's display name, the model alone until Claude Code says the effort (and for Codex), then the counts (`blocked 2`, `waiting 1`, `held 1`, `agent Codex`, `shells 1`, keeping their keys), and the mode's words against the end, on a line of their own when they don't fit. TalkBack hears "Model: Opus 5.5. Effort: high." and the rest, then the mode.
8. **What a card is doing, at most two lines** (owner, of a card with a 13-line command: "this has [too much] details [in] the session list view make it at most 2 or 3 lines I don't know it's just too big"): its working line, its last reply or a question's line shows two lines, cut with "…". The owner's one exception to "wrap, never ellipsise", for that line on the list only; the chat and TalkBack keep it whole. An ask's exact command stays whole, since Allow is only ever beside the whole command ("Rules that stand").
9. **Folding a group** (owner: "if I select on one of the groups headers like working or needs input then it should collapse that section"): a tap on a group's heading folds its cards away and a second opens them; the heading keeps its count and a small triangle saying which, is a 48dp target, and TalkBack hears "Working, 4 sessions." with "collapsed" or "expanded". Kept on the phone for each view of Home (All servers and each server, `data/HomeFolds.kt`); a session arriving in a folded group leaves it folded and counts it; search and the filter apply inside.
10. **Home's top bar on one line** (owner: "don't put the servers drop down in a new line keep it all on one line at the top make the spacing a little smaller", then of the ways offered, "do whatever you recommend"). At 378dp there are 354dp between the margins, and the mark, five 48dp keys and the chip didn't fit. The keys are now 44dp targets with 32dp squares (`ConsoleKey(small)`), the chip keeps its short name and its count, and the bar keeps to one line (`ConsoleBar(oneLine)`) from 378dp up, with about 3dp between targets there, growing back to 6dp on a wider phone; a name too long wraps inside the chip, never cut. This is the one place a target is under 48dp. Narrower than 378dp, where even 44dp keys can't fit beside the mark, the keys still wrap rather than run off the screen.
11. **Jump to latest above the working panel** (owner: "jump to latest should be above the menu not in the middle"): the messages, Jump to latest, the panel, the box. It still shows only when scrolled back.
12. **A card on the default model** said `model default-model`: with no model from the server the session's model was the word "default model", which the card turned into an id. It's now marked (`Session.modelDefault`) and the card names what the server says the default is, as the New session sheet's Default row does (`ModelCatalog.defaultName`: the default the owner set, `setDefault`, else the model the subscription list's Default row runs; Codex's list's default for Codex), or the plain word `default` when the server hasn't said, never the word as an id. Elsewhere that word shows as words, not an id: the chat's band and the session sheet say "default model" until the server's usage names the model. Asked once per server per Home, kept by the hub ten minutes.
13. **Not proven:** a real phone (the boxes over the chart on its OLED, the owner's small text size, a 44dp key under a thumb, the band scrolled by a finger, a fold kept across a real restart), TalkBack itself, and the desktop at a real window; the tests are Robolectric's and the desktop's test window.

## Home's cards, one height (owner, 2026-11-10)

The owner, on Home's pictures: "add the effort level to each card [on] the right side of the model", then "I want all the cards to be the same height so it's easy to see them all" and "just easier [than] this growing up and down if all the cards are the same height". The owner left the open questions to the recommendation that came with it. This changes 6 to 8 of "Pop-ups in the Console look" for the list.

1. **The effort always shows,** after the model: `Opus 5.5 / high`, and `Opus 5.5 / default` while Claude Code hasn't said one (Codex: its own, else `default`).
2. **Every card is exactly one height,** whatever it holds: the tag, `title@server` and the age on one line, the title cut with "…" when it's too long; what it's doing in exactly two lines, padded when shorter and cut with "…" when longer; then `Opus 5.5 / high` with the counts and the mode on the right, on one line, the model's name giving way first and never wrapping. The owner asked for fixed heights in so many words, which wins over "wrap, never ellipsise" for these three lines of the list only; TalkBack's sentences keep every word. The phone's text size scales every card alike, so they stay one height as each other. Two console-kit pieces gained the cut, only when asked (CHANGE-9: `ConsoleTitleLine(maxLines)`, `ConsolePairs(oneLine)`).
3. **A card that asks drops its command box and its Deny and Allow.** The command takes the two-line slot after `$` (or the tool's name), and a tap on the card opens a pop-up: the session's name and where it runs, the whole command, never cut, Deny and Allow as they were on the card (a command too long to show whole keeps its summary, as the owner allowed from the card on 2026-10-30), and Open chat. A question or a plan shows its words and Open chat. Back or a tap outside closes it; it goes by itself once the ask is answered anywhere. The long-press menu and the swipes are as they were (Smart's swipe still opens the chat), and notifications keep their buttons, so an answer doesn't need the app open.
4. **The server on the top right, the age and the mode's glyph at the bottom** (owner, the same day: "does the ask first, edit and auto mode have icons instead[?] we could probably move the time stamp now or whatever to the bottom since there's space and make sure we always show the server on the top right of the card without the at symbol"). The first line is the tag, the title (cut with "…") and the server's name on the right, plain (`z2`), always, with one server too. The last line is `Opus 5.5 / high` and the counts on the left, and on the right the age (`3m`, `now`, `1h ago`) and the mode as its glyph alone, the same set the old cards and the pickers used (`modeGlyph`): the shield for ask first, the pencil for accepting edits, the checked shield for auto in amber, the struck shield for bypass in red, the list for plan, the barred shield for don't ask, 14dp. TalkBack hears the mode in words and the age with that line.
5. **Deny and Allow back on the card** (owner, after 0.28.114: "when a card needs to approve or deny then it's okay to add the buttons in line like it was before when I said that the [cards] will be the same height I really meant just when there's no buttons to push but it's okay to add the buttons in line or a separate pop-up pops up"). This changes 2 and 3 for a tool's ask: its card shows the whole command in its box (never cut, Allow only beside the whole command), then Deny and the wider Allow, then the last line, and is taller; the buttons answer at once, and a tap on the card still opens the pop-up. Every card with nothing to answer keeps the one height. A question or a plan keeps the one height too, its words in the two lines, and a tap opens its pop-up: decided while building, since the card only ever had one Answer button there, which opened the chat, as the pop-up's Open chat does.
6. **Not proven:** a real phone at the owner's small text size (the 14dp glyphs read there only by reasoning), and a thumb on the pop-up.

6. **No pop-up for an ask.** The owner, 2026-11-11, on the approval pop-up: "no pop up I either can select the buttons direct in the list view or go into the chat and select from there like the way it was". A tap on any card opens its chat; a tool ask's Deny and Allow stay on the card.
7. **An ask is taller by its buttons only.** The owner, 2026-11-11: "the [height] should be the same for all cards unless it has the buttons then it can be larger just for the buttons but we still have the 2 line rule". A tool ask's command sits in the same two lines as every card's activity, cut with "…", then Deny and Allow. Home allows beside a cut command, as it has since 2026-10-30: a tap opens the chat with all of it. Notifications and the widget keep the stricter rule.
8. **The heading's count and fold mark at the end, and no gap before the effort.** The owner, 2026-11-11: "move the [count] for each group and it's toggle icon to the right side" (console-kit CHANGE-11), and "there's extra spacing between the opus and the slash effort level [...] let's remove that": the model and the effort are one piece, `Opus 5.5 / high`, so a long model name now cuts with the effort rather than before it.

## One kit for every screen (owner, 2026-11-10)

The owner: "probably need to start componentizing things like in different inputs and containers buttons Etc so it's just easier to maintain this app". Of the ways offered, they chose a full kit, enforced, with the screens moved over batch by batch. docs/DESIGN.md, "The kit", has the pieces and their table.

1. **One piece for each kind of thing, with one look:** buttons (main, outline, danger, quiet, a key with a glyph, Deny and Allow), text boxes (one line, several lines, search, a number, each with a label, an error and a help line), containers (a card, a panel, a section with its heading, a group's heading, the sheet and the dialog), rows (with a glyph, a value or a chevron), switches, ticks, radios, segments, tabs, tags, notes (info, warning, error), an empty state and a key with its value. Each is the Console look's, takes every colour and face from a `ConsoleLook` (so the Font setting and a theme reach it), is 48dp to the touch and wraps its words at the small text size. They're thin layers in `sharedui`'s `ui/components/Kit*.kt` over the Console look's sealed pieces.
2. **What was missing was written in the sealed sandbox,** nebrio-clean `console-kit` CHANGE-10, in functional terms (saying nothing in it may run `/opt/claude` or work outside `/job`): a text box's frame, a note, an empty state, a fact, a section, rows that switch or tick, a pressed look for buttons, and a press the host can hand in (so the gallery can draw it). Copied in with only the `package` line changed, its 19 tests with the 86 before them in `:desktop`. The run's log shows every file it read or wrote under `/job`, apart from Claude Code reading back two of its own saved tool outputs in the sandbox's home (that folder's `.home`), and no `claude` program run.
3. **Enforced, and only shrinking:** `scripts/arch-check.py`'s `kit-only` fails a screen in the phone's `ui/` or `sharedui`'s `ui/` that calls `Pill`, `GlassCard`, `GlassSheet`, `GlassDialog`, `GlassWindow`, `Field` or `BasicTextField`, or draws a clickable box with its own outline and fill. Today's uses are counted per file and kind (`KIT_ALLOWED`, 59 files and 347 uses after this batch): one more fails, and one fewer fails until the count is lowered, so each batch takes its files' counts down. The kit's own files, the sealed parts (which have their own looks and can't know the kit) and the desktop's panes aren't checked. Decided while building, for the owner to overrule: the older pieces (`Pill`, `GlassCard`, `NavRow` and the rest) stay for the screens not moved yet, and a screen moved with `KitScreen` draws them in the Console look meanwhile.
4. **A gallery shows every piece in every state** (`KitGalleryTest`): default, pressed, disabled, an error and words too long for a line, at 378dp and the small text size, the buttons and the text boxes in each font, and the pop-ups' frames, so any change to a piece shows in pictures.
5. **The first batch: Settings, its pages and History,** over the star chart (LATER L152). The tab's servers, Statistics and Scheduled and the phone's pages are list rows; Display and Typing's choices segments in panels; every switch a switch row; About's build a fact (seven taps unlock the checklist, a hold copies it); a server's page its facts in a panel, Retry and Forget buttons, an older server's note a warning; Card swipes' sheet radio rows; Debug logging a section of panels and buttons. A section with a single row (Agents and providers, the checklist, the connection log) is that row, as a heading would say its name twice. History has its heading and count, the search, the projects as segments that wrap rather than scroll sideways, an empty state, its days as group headings, and a search's hit drawn as Home's card with its snippet. Words are in sentence case now (`Display`, `Today`), as everywhere in the Console look. Decided while building.
6. **The desktop's settings pane changes a little:** its Session top bar part is the shared one, so it's in the kit's look there too; the rest of that pane is its own and stays.
7. **Left for later batches** (L152): the chat's approval and terminal cards, the status and to-do panel, Statistics, the agents' pages under Settings, the connection log, onboarding and Scan, the New session sheet's pickers, Home's attention cards, the filter and search on Home, the session sheet's parts and the share screen.
8. **Not proven:** a real phone at the owner's small text size (the boxes over the chart, the 48dp rows under a thumb), TalkBack on the new rows, and the desktop's settings pane, which has no picture.
## Rewind and Clear in the session pop-up (owner, 2026-11-10)

The owner: "also add a feature in the pop-up session menu that you can clear the conversation you can already compact anytime and you can rewind and then some kind of menu pop up that you rewind figure it out UI out too". He took the recommended design: a Conversation section in the session pop-up with Compact, Rewind… and Clear…. Nothing new on the chat screen itself.

1. **The section** is on Overview, where Compact was: Compact as before (any fullness, a session that can change, `/compact` once for a double tap, the pop-up closes), then Rewind… and Clear…, each a 48dp Console row. For Claude Code sessions only: Codex has none of the three here. The server has no rewind for Codex (409 `unsupported_for_agent`), and a client's prompt to Codex goes over its app-server rather than being typed, so `/compact` or `/clear` would reach Codex as words. Whether Codex's app-server has a compaction or rollback of its own wasn't checked.
2. **Rewind…** opens a pop-up of the owner's messages in the conversation, newest first: each its first line, whole and wrapped, when it was said, and how many of Claude's replies came after it. Claude Code's own commands, shell lines, side questions and messages not on the server yet aren't listed, as the message menu doesn't offer Rewind for them; the first message is listed, dimmed, saying the conversation starts there. "Show earlier" fetches more where the chat hasn't. A pick asks "Rewind to here? Later messages leave this conversation. Files stay as they are." with the message, and what the message menu's confirm says of a session at work, in a terminal that closes, or in one that stays; Cancel and Rewind, one tap. Rewind is the existing route with that message's event id (docs/PROTOCOL.md, "Rewind"), so the message comes back into the box and the session is replaced as "A rewind replaces the session" says; the same code takes the answer for both (`rememberTakeRewound`).
3. **The existing rewind, by kind of session,** as `chat.test.ts` has it: a shared terminal Hypernova holds (its terminal closes, the copy takes over), a `claude agents` job (`claude stop`, the copy isn't a job), and a session the server runs through the SDK (its turn interrupted) are all replaced. So Rewind… is offered for each, ended sessions too. A session in a terminal Hypernova doesn't hold is offered it with the existing words that the earlier one stays on Home beside the copy.
4. **Clear…** asks "Start fresh? This conversation goes to History, and the session carries on empty here." with Cancel and Clear; while Claude works it adds that it clears when the turn ends (the server holds `/clear` until then, docs/PROTOCOL.md, "Held prompts"). Clear sends `/clear` through the prompt route as the box sends a command, and the screen follows the session the answer names.
5. **Where Clear can't go, it says why in place of the tap:** a session the server runs through the SDK, or with no terminal open now ("Clear types /clear into the session's terminal, and it has none open."), and one in a terminal Hypernova doesn't hold ("clear it there"). What `/clear` does sent through the SDK wasn't measured, so it isn't offered there; a new session does the same for that kind. Ended sessions have no Clear. Decided while building, for the owner to overrule.
6. **Refusals show in the pop-up**, under its words, in red, and it stays open to try again or cancel: the pop-up's window is over the app's toast.
7. **What the real `/clear` did** (Claude Code 2.1.322, a test daemon in a throwaway home against the fake provider, hooks off, `clear-e2e.test.ts`), in a shared terminal and in a `claude agents` job: the same terminal or job went on under a new session id; its chat was the one `/clear` line and nothing of the old conversation; the old session was ended, in History, its title and messages whole; a message sent to the old id within the window went on in the cleared one.
8. **Two things the run found, fixed in the daemon:** with no SessionEnd hook, the terminal could be on the next session before the typing returned, and the move was then never taken for /clear's, so the answer named the old session and the client stayed there (it passed twice, then failed three runs in a row); `/clear` sent alone is now noted before it's typed. With hooks on, as on the owner's server, the hook usually notes it first, which may be why it went unseen. And the emptied card was titled "/clear" (from its first line) or, until that was read, Claude Code's registry name for it, `proj-a0`. It now keeps the old title until its first message names it, as a session carrying on "here" would: decided while building, for the owner to overrule (the other way was "New session"). Claude Code itself keeps a job's name after `/clear` in `claude agents`.
9. **No new Console piece:** the rows are `ConsoleRow` (title, detail, end, enabled), the confirms the shared `GlassDialog`, the list a `GlassSheet`, all drawing in `popupConsoleLook()`.
10. **Not proven:** a real phone at the owner's small text size and a thumb on the rows, the desktop at a real window (it has the section through the shared sheet), `/clear` through the SDK, a `/clear` held behind a long turn on a real model, and Codex's own protocol.

## The box (owner, 2026-11-11)

The owner asked for "a Docker image with Claude Code and the Hypernova server built in", which installs or updates Claude Code to the latest when it starts, with a volume for a repository: "a completely isolated instance" for fully automated work, while its own server lets the phone connect and watch, and the pairing QR code and address in the container's logs. On what crosses over: "carry any kind of skills or [MCP] setting or anything easily over but ... not ... all the sessions ... we don't want to share the [Claude Code] instance we just wanted to share all the configuration settings and login settings". On the login: "I think you can share an authentication token we should probably test it with a throwaway session". He said go on the plan below. Built as `Dockerfile.box` and `scripts/box-*` (docs/LINUX.md, "The box"; docs/INSTALL.md, "The box"; docs/SECURITY-MODEL.md, "The box").

1. **Not the server in a container.** The owner's own server keeps its Hypernova installed on the host and never in a container (2026-11-01: a containerized copy ran second copies of the host's terminal sessions). The box is a separate computer to the phone, with its own daemon, its own Claude Code, its own `~/.claude` in its own volume and its own sessions; nothing of it is live on the host, and the host's Hypernova never hears of its sessions (its hooks go to the box's own loopback).
2. **The login is a token.** `claude setup-token` makes a one-year token; Claude Code reads it from `CLAUDE_CODE_OAUTH_TOKEN` (its authentication docs, "Generate a long-lived token", and the variable's name and "from CLAUDE_CODE_OAUTH_TOKEN" in the 2.1.322 binary's strings). It's passed in an env file at `docker run`, never in the image, and the box only says whether it's set. `ANTHROPIC_AUTH_TOKEN`, `ANTHROPIC_API_KEY` and `apiKeyHelper` rank above it in Claude Code, so one of those in the carried-over settings would win. A real token is tried by `scripts/test-box-token.sh`, with the owner: not run while building.
3. **The configuration is copied in at each start, read-only from the host.** `settings.json`, `CLAUDE.md`, `skills/`, `agents/`, `commands/` and `plugins/`, each replacing the box's copy, and the `mcpServers` of `~/.claude.json`, merged into the box's own. Never `projects/`, history, todos, shell snapshots, jobs, logs, `.credentials.json` or the rest of `~/.claude.json`. A missing item is skipped. Decided while building, for the owner to overrule: the host's folder is mounted whole (one line, and a missing item needs no care), under `/host-claude`, which only root in the box can open, so the box's user and its Claude Code never see the mounts; the host's Hypernova hooks, which carry its secret, are taken out before anything reaches the user; plugins' lists are pointed at the box's home.
4. **The repository is `/work`,** the projects folder, trusted in the box's Claude Code so a session there starts without the trust screen (decided while building: the box exists for that folder). The box's user is uid 1000 so a bind-mounted repository of the host's first user is writable.
5. **Claude Code updates at each start** with `claude update`; offline, the installed one runs and the log says which (tried: an offline box, and 2.1.300 brought to 2.1.322 by a restart).
6. **Pairing in the log.** Until a phone pairs, the container's output shows `hypernova pair`'s QR code and link, a fresh code when one runs out, for an hour. The phone reaches the box through a published port, so the daemon learned `HYPERNOVA_ADVERTISE=<address>[:<port>]`: the address and port it tells phones (the snapshot, the pairing link and its page) in place of the container's own, which no phone can reach. Private addresses only. The box turns the local route on at start.
7. **Autonomy is a setting, off by default:** `HYPERNOVA_BOX_AUTONOMOUS=1` runs every Claude Code session in the box in Bypass, its warning accepted, whatever mode the phone named (the box's own `claude` turns a named mode into Bypass, and its settings make Bypass the default for the rest). **This is an exception to "Bypass is never a default", inside the box only.** The daemon's code is unchanged: it still refuses Bypass as a default everywhere, the box included, and the exception lives only in the box's own scripts. What it means for safety: nothing asks before a command runs, so the box's walls are what's left. It can change only the repository and its own home, reach only the allowlist, and can't touch its firewall; but whatever it can read (the repository, the token, the copied configuration) a bad prompt can send to an allowed host. The phone shows such a session in Bypass.
8. **The internet is an allowlist by default,** after Anthropic's reference devcontainer firewall (`init-firewall.sh` in anthropics/claude-code, read 2026-11-11): iptables and an ipset of addresses resolved at start, GitHub's published ranges, everything else refused, a check that example.com fails and api.github.com answers. The box's differs: it allows DNS only to the container's own servers, not to any address; no SSH port and no host network /24 open both ways (the box's only way in is the local route's port, and it can't reach the host or other containers); PyPI, Ubuntu's archive and Claude Code's update host added, VS Code's left out; `HYPERNOVA_BOX_ALLOW` for more; IPv6 dropped; and it refuses to start without NET_ADMIN rather than start open. `HYPERNOVA_BOX_NETWORK=open` turns it off. **Amended 2026-11-16:** the default is now the open internet with local addresses refused, and the allowlist is `HYPERNOVA_BOX_NETWORK=allowlist` ("The box's internet: open, local addresses refused").
9. **Built locally,** `docker build -f Dockerfile.box`, with its own `Dockerfile.box.dockerignore`, so the server image and its `.dockerignore` didn't change. Nothing is published to a registry.
10. **Not proven:** a real token and a real model (`scripts/test-box-token.sh` is the owner's to run), a real phone pairing through the published port, real plugins and MCP servers from a real `~/.claude`, and arm64.

9. **The second batch, the rest of the phone's screens** (owner, 2026-11-10: "let's wait until all the components are done and then start on the small pieces first"): the chat's approval, terminal and menu cards (checklists included), the working panel and its to-do list, the quick prompts, the "/" list and the sent files' thumbnails; Statistics' frame and the connection log; the agents' pages under Settings (an agent's settings, MCP, plugins, skills, environment, raw JSON, rules, the settings form); onboarding, Scan and the share screen; the New session pickers' search and path boxes, Home's attention cards, its filter chip and search field. Every behaviour stays; docs/DESIGN.md, "The kit", has what each became. `KIT_ALLOWED` went from 59 files and 336 uses (as `--kit-counts` counts them) to 17 files and 36 uses, 28 of them in the session pop-up and its parts.
10. **Approval cards keep Allow beside the whole command** ("Rules that stand"): the command in full in a square box, Deny and Allow under it, Allow the widest, Always between them where Claude Code offers it. The band became the Console look's first line, `ASK` and "Needs you · Bash", the countdown and the asking agent quiet at its end, as Home's cards have it. Decided while building, for the owner to overrule.
11. **The kit grew in its own files, no sealed change needed:** `StateLine` over the sealed `ConsoleStateLine`; `ListRow` and `CheckRow` take a lead of their own (a terminal menu's number, a point while the tap goes); `TextInput` a glyph and a clearing cross, `MultiLineInput` keyboard options and Done, both a name for TalkBack where no label is drawn (`said`), since the older `Field`'s label was only heard and drawing it would have said it twice. Statistics' sealed report takes the look through its own `ActivityLook` (`rememberActivityLook(console)`), so no `CHANGE-n.md` was needed there either.
12. **Left on purpose, each counted:** the session pop-up (`SessionSheet.kt` and its parts), which another branch (`new-conversation`) was changing; the message box's and the New session prompt's text fields, which hold pasted files and voice through a `TextFieldState` the kit's boxes don't take; the JSON editor's bare lines; the pickers' choice rows (`pickRow`, the server switcher, the folder browser), whose rows hold content of their own: a choice row with content is the next piece the kit needs (a `CHANGE-n.md` in nebrio-clean's `console-kit`); the desktop's own usage strip; and `GlassWindow`, the window under the kit's pop-ups.
13. **Words in sentence case:** as in the first batch, headings the kit's look draws (`Seam` in a `KitScreen`) keep their words as given (`Account details`, `Default model`), so the tests that looked for capitals look for the words.
14. **Not proven:** a real phone at the owner's small text size and TalkBack on the moved cards and rows; the filter chip no longer tells TalkBack what a tap does (`ConsoleButton` has no click label), though its words say it; the desktop's shared parts that moved (the rules and form parts, MCP's sign-in, the working panel, the approval card) have no picture there.

## Pinch to zoom the terminal (owner, 2026-11-11)

The owner: "for the terminal View let me pinch to zoom in and out". Both terminal pages already had a pinch, from the original (7 to 20 in half steps, kept on the phone), but it sent the server a resize at every step, so Claude Code redrew the screen many times a pinch (9 resizes for one pinch out in `scripts/term-zoom-check.mjs`), and it had no way back to the default. It's now one piece, `assets/term/zoom.js`, that both pages load.

1. **Both engines,** xterm.js and the Ghostty trial: the gesture and the size live in the page, not in the sealed terminal screen, so they're the same on both and nothing sealed changed. The pages stayed out of the sealed rewrite ("Shared terminals, written anew", 3).
2. **From about 7 to 24,** in the page's pixels (the phone's dp, which at the phone's normal font scale is sp: the page doesn't scale with the phone's text size). At 7 the 420 dp wide page has 98 columns (measured), wider than a laptop's usual terminal, and smaller would be hard to read even on a sharp screen; at 24 it has 28 columns, the text about twice the default, for reading at arm's length. Claude Code still lays its screen out at 28.
3. **Steps on whole cells:** each step makes a cell one of the phone's pixels wider or narrower for xterm.js (on a 3× phone a step is about half a point of type), and one CSS pixel for Ghostty, which rounds its cells to those. So every column starts on a pixel and box-drawing lines meet without a seam. The steps' sizes are worked out from the font's own width on the phone. The kept size and the default are used as they are, so the default stays 11.5 exactly, as before.
4. **Live, then sent once.** The page draws each size at once, with the columns and rows in the bubble at the top, and holds its resizes while the fingers are down and for 300 ms after they lift; then the new size goes as the usual `resize` (docs/PROTOCOL.md, "Shared terminals", Size), once, and only if the server doesn't have it already. Claude Code redraws once, as for a rotation. Typing or a key in those 300 ms sends the size first. A state message from the server meanwhile doesn't pull the size back. Decided while building: 300 ms lets a second pinch or the second tap of a double tap come without a send between, and is short enough that the redraw follows the hand.
5. **Kept on the phone, for every session,** as before (the pages' local storage, one value for both engines), and the next terminal opens at it.
6. **Reset: a two-finger double tap** goes back to 11.5, sent the same way; a single two-finger tap does nothing. Chosen over a key in the key bar: the bar already scrolls at the owner's small text size, a reset there would take room all the time for something used rarely, and it would have been a change to the sealed key row; the gesture sits where the pinch is and works the same on both pages. It isn't told on screen: the first visit's hint ("pinch to change the text size") is the sealed screen's words and shows once.
7. **Two fingers never type, click or scroll:** the gesture stops the page's own scrolling and selection under two fingers, and the click and mouse events a browser makes after a touch, so Claude Code's fullscreen view with the mouse on gets nothing but the resize. One finger scrolls and taps links as before. As before, a pinch on a terminal shown whole at a Mac window's size takes the size for this phone.
8. **Not proven:** a real phone and its WebView (the checks run the real pages in headless Chromium at 420 × 720 at 3× with real two-finger touches, by hand, not in a suite), a real holder and Claude Code redrawing after the one resize, and how the smallest size reads on the owner's screen.
## Waiting for you with nothing to answer (2026-11-11)

The owner, with two pictures of his own `claude agents` job in auto mode, `ASK` and "Waiting for you" in its panel and nothing else to see: "says waiting for me but I don't see anything no dialogue or anything".

1. **What it was: a question in words, not an approval.** The job's turn had ended asking him something ("Do you want it installed as 0.28.119 once it's tested, or held for the next batch?"). Claude Code's own job list read that as blocked (its timeline says so from that moment until his next message), and the daemon shows a blocked job as `needs_you` with its `question` (Session menu). The chat has no card for it: the reply is a prompt like any other, so all that showed was the panel's "Waiting for you".
2. **The approval seen while looking into it was the look itself.** The snapshot read just after his message listed one approval, `needs_you` with it, for a command that had already run by the time anyone looked. That approval was the reading command's own: an ask rule (`Bash(curl:*)`) asked about the `curl` that fetched the snapshot. It was answered in Claude Code's own dialog (the transcript records the person's answer for this once, `user_temporary`; where it was tapped isn't recorded), the command ran, and the snapshot was taken while it ran, before its PostToolUse. It was the only approval in the snapshot, and it opened after his message, more than a minute after the pictures.
3. **Measured on the real Claude Code 2.1.322** (docs/PROTOCOL.md, "Approvals", "Settled elsewhere"; `stale-ask-e2e.test.ts`): No or Esc in its dialog (it closes the hook), the turn moving on and the session ending already closed the approval at once. Auto mode's check letting a call through, or refusing it, never fires PermissionRequest, so no approval opens. A background agent's ask has no dialog anywhere, so only the phone can answer it. **The gap: Yes in the dialog.** Claude Code keeps the hook's request open until the command has finished, and the PostToolUse comes only then, so a long command allowed in the terminal kept its approval, the card and `needs_you` for its whole run (a 15-second command, 15 seconds; a build, the whole build), which is what (2) caught.
4. **Fixed: a dialog that closes on the shared terminal closes its approval.** The daemon already reads each shared terminal's screen every 800 ms (`watchMenus`); an approval whose dialog it saw there (the same command) and then didn't see for two looks in a row is over (`dialog_closed`), while the command still runs, and Claude Code's dialog was what decided it, so the hook answers nothing. Where no terminal the daemon holds shows the dialog (a job nothing attached), the PostToolUse still closes it. A dialog hidden for another reason (the agent view open in the terminal) closes the approval too: the hook then answers nothing, and Claude Code's dialog, still there, is answerable as its own card once it shows again. Nothing in the hooks needed changing, so the sealed `hooks-server` has no new CHANGE file.
5. **Built: the log says when an approval opens and how it closes,** by code only, never the command (`daemon.log`: `approval opened …`, `approval closed …: dialog_closed, unknown, after 3s`). A session found waiting can now be read afterwards: whether an approval was open at all, and what closed it.
6. **Built for the tests: the fake provider plays auto mode's check.** Claude Code 2.1.322 asks the API to judge each call in auto mode and reads `safeguard_results` from the reply; without it every call is refused. A scripted reply's `verdict` and `verdictWaitMs` stand in for it (docs/DEV-SETUP.md, "Fake provider").
7. **Found, not changed:** a job with no name (one started from a client without one: its name is its first prompt) had its `claude attach` titled "Claude Code" in 2.1.322, which `attachDrifted` reads as a holder showing another job, so the daemon reads no dialog off it: neither for (4) nor for the dialog's own card. Named jobs (the owner's are) are read. Loosening that check is a safety question (never answer another job's dialog), so it's left for its own change.
8. **What the session says when a job waits on a question in words: the owner chose 1** (of: the panel says "Waiting for your reply" with the question; such a job counts as idle; it stays as it is). So:
   - It stays in Needs input, its tag ASK. The chat's working panel says "Waiting for your reply" in place of "Waiting for you", and under it Claude's question: at most two lines folded, whole when the panel is opened (a tap, "Show the whole question"), scrolling if it's longer than the room, and the to-dos under it when there are any. The panel shows for it even with nothing else going on, since no card in the chat says it. TalkBack hears "Waiting for your reply: <the question>".
   - Home's card shows the question on its activity line, under its two-line rule.
   - The question is Claude's own words: the server reads its last message (in the last paragraph that asks something, the sentences from the first that asks to the last; with none that asks, the last paragraph; markdown's marks off) and sends it as a new optional `questionText` (docs/PROTOCOL.md, Session). The server says it because only it has Claude's last words whole: Home's card has no transcript, and `lastText` is cut at 200 characters.
   - Nothing changes for an approval, a question card or Claude Code's own dialog: "Waiting for you" and their buttons. An older server sends no `questionText`, so the app says what it did before; an older app ignores it.
   - The phone and the desktop client share the panel (`sharedui`'s `StatusBar.kt`) and the hub's reading, so both have it. Pictures at the owner's width and small text size: `chat_reply_panel`, `chat_reply_panel_open`, `home_reply_card`. Nothing is added to the chat itself: the change is to words the panel and the card already had.
9. **Not proven:** the API's real check (the fake plays it), a real phone, a background agent's ask in auto mode, and a dialog answered in a terminal the daemon doesn't hold while a holder of its own also shows it. For (8): a real phone and TalkBack on it, and the desktop client's panel by eye (its code is the phone's, with no picture of its own).

## Signing in from the phone reads Claude Code's answer on its prompt line (2026-11-11)

The owner, of a server whose Home card said "Claude Code is signed out … Its login was turned down" and, after signing in from the phone, "The sign-in didn't finish. Try again." (a session there said "login required — run /login · Login reached its time limit"): "signing isn't working".

1. **What it was: Claude Code's prompt doesn't echo.** Measured on the real `claude auth login` in a throwaway home, through the phone's route (`signin-e2e.test.ts`): on 2.1.319, 2.1.321 and 2.1.322 it puts the terminal in raw mode at "Paste code here if prompted >", so a code typed there never shows and what it answers lands on the prompt's own line: `Paste code here if prompted > Login successful.` (`Login failed: …`, `Invalid code. …` the same; `daemon/test/fixtures/login-screens/auth-login-*.txt`). The sign-in code read the answer only from the lines below the prompt, so it never saw "Login successful.". The address, the prompt and the code going in all worked, for both methods.
2. **Why it said "didn't finish".** With no "Login successful." seen, the check after the sign-in wasn't one after a sign-in, and a sign-out an API error reported (the "turned down" card, reason `rejected`) is ended only by a check after a sign-in ("Account", the check's table: a token on disk proves nothing). So a right code left the card signed out and the sign-in `failed`. A sign-out a check had found ended anyway, unless a check had run in the 10 seconds before. A refused code still started over, by luck: no answer after a typed code counts as refused. An on-hold answer was taken for a refused code and started over instead of showing its words.
3. **Claude Code changed, not the rewrite.** The code before "written anew" (the commit before `d3f08047`; the tag v0.28.2 isn't in this clone) read the answer exactly the same way, so it had the same fault on these versions. When Claude Code began turning echo off isn't known: 2.1.319 is the oldest here, and `fixtures/fake-claude.sh` was written after 2.1.300, which echoed. The fake now doesn't echo, as the real one, and the existing tests of a whole sign-in failed on it until the fix.
4. **The fix is in the sealed module** (nebrio-clean `account-server` CHANGE-2): the answer is also read from the prompt's own line, after its `>`, and counts there only if it has a space in it, so where a terminal does echo (a person's own window) the typed code is never taken for the answer. Copied in with only import lines changed. The writer's run opened nothing outside its folder, never ran `/opt/claude` (it appears only in the text of the spec, the notes and the tests' guard), and listed its own home folder's names once without reading anything in it.
5. **The log says each step of a sign-in,** by the terminal's id and words of the daemon's own, never the address, the code, a `state` or Claude Code's words (`docs/PROTOCOL.md`, "Signing in again", "The log"): the address shown, a code turned away and why, the code typed, the prompt not taking it, how the terminal ended (`answer signed in|login failed|other words|none`), the account after the check, finished or failed and why. In a debug bundle a few of their words (`unknown`, `other words`, `yes`, `usable`, `finish`) show as `…`, because they're on the second line of a log call and the bundle reads only the first; the log itself has them all.
6. **Not proven:** a real sign-in to the end (never done in a test; "Login successful." on the prompt line is read from Claude Code's own source, `process.stdout.write("Login successful.\n")`), the Console's end, the server that reported it (its Claude Code version and log weren't available), and a real phone.

## Holding the server key steps to the next server (owner, 2026-11-11)

The owner: "if I hold down the server drop down button in the sessions list then it'll toggle down the list of servers … if there's three it just goes down the list of three until the cycles back up to the first one". Offered: hold repeats a step every 0.8 s; the same with "All servers" as a stop; or one step per hold. The owner: "One Step per hold don't include all".

1. **A tap on Home's server key opens the list as before; a hold (Android's long-press time) steps once** to the next paired computer and opens nothing. Holding longer does nothing more; lifting does nothing.
2. **The order is the order they were paired,** the last back to the first (`Servers.nextAfter`), never the list's active-first order, which would bounce between two of three. **"All servers" isn't a stop:** from it, a hold shows the first paired computer.
3. With one computer paired the key has no hold. Each step buzzes once; TalkBack gets a "Next server" action on the key.
4. The key's hold is the sealed console kit's (nebrio-clean `console-kit` CHANGE-12: `ConsoleKey`'s `onLongClick`, `longClickLabel`).

## A session's throwaway code opens on the phone (owner, 2026-11-11)

The owner tapped the card of `explain.py`, which a job wrote in `~/.claude/jobs/<id>/tmp/`, and got "Kept private": "I should be able to view formatted code if it's starting to write code even if it's temporary throwaway code". Offered: any text file there (1), code files by extension only (2), or 1 plus listing the folder (3). The owner chose 1 ("yes" to the recommendation), and asked: "make sure to add to read me about being able to view images and files".

1. **Text files in a job's temp folder open for viewing,** in the same place and the same way as its pictures (2026-11-09): `<agent folder>/jobs/<id>/tmp/` and below, view only, never downloaded, the folder never listed. Any `text/…` type but HTML, and JSON or XML; the first 8,192 bytes must hold no NUL. The sealed module's (nebrio-clean `files-server` CHANGE-3).
2. **Still refused:** names that hold keys (`.env`, `*.pem`, `credentials.json` …), binaries, HTML, and everything else under the agent folder (settings, the sign-in file).
3. **Accepted risk:** a key pasted into a throwaway script shows on the phone; only key-like names are caught. The owner's own phone, as for the pictures.
4. The viewer shows code in monospace with line numbers; syntax colours are only in Changes. README gained a line on opening files and pictures.

## A diff in a reply's code block, in a diff's colours (owner, 2026-11-11)

The owner, of a reply whose code block was a diff drawn all in one grey: "should have proper diff colors". Offered: only a block marked `diff` or `patch` (1); 1 and an unmarked block that is clearly a diff (2); 2 and syntax colours for every language (3). The owner: "opt 1".

1. **Only a fenced block whose language is `diff` or `patch`** (any case) is coloured; an unmarked block stays as it was, even when its lines start with `+` and `-`.
2. **Colours as the chat's Edit cards:** an addition in the chat's accent on a 7% band of it, a removal in red (90%) on a 7% red band, `@@` lines (and `diff`, `index`, `---`, `+++` before the first `@@`) dim, the rest as code. The `+` and `-` stay as written; a wrapped line keeps its colour and band; copying copies the text as written.
3. The sealed chat module's (nebrio-clean `chat-render` CHANGE-4).

## The BTW tab (owner, 2026-11-12)

The owner: "I'm trying to figure out a better way for by the way / command … a new tab and the sessions menu instead of in commands where's just BTW and you click on it and then there's an input but you do voice but also there's a way for you to be able to view past by the ways give the past questions and answers as well also … when you're typing in by the way but then a prompt comes up to stop you you have to exit out and lose your by the way sentence that you typed in it has to be some kind of way where you can answer the prompt and still be at by the way Page or at least you don't lose it". Of the three ways offered, the owner chose "opt 1": a BTW tab, the questions kept on the phone, what's typed kept per session. Not chosen: the questions kept on the server, a prompt's buttons inside the tab, and a page of its own (LATER L153).

1. **A BTW tab in the session sheet, right after Overview** (`ui/session/BtwTab.kt`). The Commands tab loses its side question and keeps its commands as they were. This updates "Commands in the session sheet", items 1 and 2: the field and the answer are the BTW tab's now. /btw stays out of the Commands tab's list (item 6), since the BTW tab has it.
2. **Every side question this phone has for the session**, asked in the tab or from the prompt box, oldest first, the newest at the foot just over the box: the question as Claude Code's command, then its answer (selectable) or how it stands (answering, Claude Code's error words, couldn't be read), with Open the terminal where the answer is there and not here, as before. **The newest shows whole; an older answer is folded to its first four lines**, with "Show the whole answer" and then "Show less". Nothing is cut with an ellipsis: the owner uses the small text size. Kept as before: in the app's memory, 20 per session, a restart of the app forgets them. While one is being read off the terminal, the tab asks for it again every 1.2 seconds, as the Commands tab did.
3. **The box at the foot: several lines, the microphone and Ask.** Voice works as in the New session sheet: the microphone's key on its own beside Ask, the panel over the box while listening, the words heard put in the box, nothing sent by voice. The sheet is shared, so it reaches voice through a small seam, `LocalVoiceTyping` (`ui/Locals.kt`), which the phone provides (`ui/voice/PhoneVoiceTyping.kt`). The desktop has no microphone, so it gives none and its box is typed in only.
4. **What's typed is kept per session** (`Asides.draft`, in memory beside the questions): closing the sheet to answer a prompt in the chat, then opening it again, keeps it; so does leaving the session and coming back, and a rewind takes it to the new session. It clears once the question is asked, unless more was typed while it went; a refused ask keeps it. A restart of the app forgets it, as it forgets the questions.
5. **With none asked yet** the tab says "No side questions yet" and what a side question is. A session a side question can't reach keeps today's words, under any questions it already has, with no box.
6. **Unchanged:** the card over the prompt box, the chat's "/btw" line, typing "/btw …" in the prompt box, and the daemon.
7. **Not proven:** a real phone (the microphone in the sheet, the sheet over the keyboard while typing), and the desktop's tab by eye. Pictures at the owner's width and small text size: `btw_empty`, `btw_three`, `btw_three_oldest`, `btw_draft`.


## One kit for every screen, the last of it (2026-11-12)

The owner: "probably need to start componentizing things like in different inputs and containers buttons Etc so it's just easier to maintain this app". The third batch moves what the second left ("One kit for every screen" 12), as a maintenance change: each screen looks the same or closer to the kit's Console look. docs/DESIGN.md, "The kit", has what each became.

1. **The session pop-up and its parts:** its tabs a `TabRow`, Close a quiet `Button`, its links (Files, Open terminal, MCP's Settings) `ListRow`s; the model's, the effort's, the agent's and the changed files' lines `ListRow`s with the part's name, its chip or counts at the end and a chevron; a blocked call a `Card` outlined in the ask's colour with Dismiss quiet and Allow & retry main; "Allow these N", MCP's actions, the rules' and the blocked calls' Try again, and the Commands tab's Cancel, Send and Compact `Button`s; a command's argument a `MultiLineInput` in mono and Compact's "Keep…" a `TextInput`. Their TalkBack words and click labels are as they were.
2. **Allow only beside the whole command** ("Rules that stand"): a blocked call's command was cut at 8 lines with "…" over Allow & retry, and "Allow these N" cut each command at 2 lines where no Console look was provided (the desktop's sheet beside the chat). Both now show every line.
3. **A pick row is the kit's `PickRow`,** for a row with content of its own: every picker's row (model, Codex's model, effort, mode, project, New project, Choose a folder), the server switcher's and New session on's rows, and the folder browser's lines. It's the card's box (`ConsoleCard`) with the chosen one washed and outlined in the accent through the look it's handed, its role (one of several, or a button), chosen state, TalkBack words and click label its own; disabled, it still says what a tap would do. No `console-kit` CHANGE was needed, where the second batch expected one. Decided while building, for the owner to overrule.
4. **The desktop changes a little:** the session sheet beside the chat had no Console look provided, so its tabs, links, rows and buttons drew in the older glass; they're the kit's now, as on the phone, and the rest of that pane is as it was. Its usage strip over the chat is a square `Card` (the same tap, words for TalkBack and agents action); nothing was added to the chat.
5. **Small moves in the pictures:** the model and effort lines fill the width, 48dp tall, the part's name in the row's bold; a pick row's words sit 2dp further in and a row with two lines is 4dp taller (the card's 12 by 10dp inside); the chosen row's outline is the card's 55% rather than 60%. The folder browser's lines are each in a box now, as every other picker row already was in the Console look.
6. **The effort's line moved with the model's,** though the check hadn't counted it (its tap was inside a `.then(...)`), so the two lines match.
7. **Left, each with its reason in `KIT_ALLOWED`:** the message box's and the New session prompt's text fields (a `TextFieldState` for pasted files, keyboard images and voice), the JSON editor's bare lines, and `GlassWindow`, the window the kit's pop-ups stand on. 43 uses in 17 files became 4 in 4.
8. **Not proven:** a real phone at the owner's small text size and TalkBack on the moved rows; the folder browser's boxed lines (no picture has them); the desktop's sheet and usage strip by eye (its tests click and read them; no picture of them is kept).

## Reading code in the viewer (owner, 2026-11-12)

The owner: "look into pretty coloring when you view codes for example python or JavaScript or Java whatever … maybe you can view mark down as a pretty View so like you view the raw but then you click on a button for you to view the pretty view … I guess I might mark down pretty view you might be able to have to scroll left and right … same thing with code pinch the zoom just whatever functionality to be able to view code easier and in a proper colorized format when you click on code and that pop up pops up". Of three options he chose the second, "whatever you recommend": colours, pinch to zoom the text, and a Wrap switch, kept for the next file. Not chosen: colours in the chat's code blocks (LATER L154). Markdown's Reading view was already there ("Agents' plans on the phone, and Markdown raw first" 6 and 7); it gains sideways scrolling and the zoom.

1. **Through the sealed part.** The viewer is `files-browser` in the sandbox, so the change is its CHANGE-4 (nebrio-clean), copied in with only `package` and `import` lines changed: `FileView` takes `colourLine`, `textZoom`, `onTextZoom`, `wrap` and `onWrap`, each defaulting to what it did before, and keeps none of them. The host stores them.
2. **Colours are the Changes screen's,** the same `codeRuns` and the same four colours (`colourCode` with the phone's `ChangesLook`): keywords in the bright accent, strings in amber, numbers in amber at 70%, comments dim, the rest the viewer's muted text. Line by line, as in Changes, so a comment or string that spans lines (a Python docstring, a `/* */` block) is coloured only on lines that show its marks. Lines over 600 characters, and Markdown, text and logs, stay plain. Only the lines being drawn are coloured.
3. **Pinch:** two fingers change the text's size, live, from 0.7× to 2× (like the terminal's, "Pinch to zoom the terminal": about half to about twice), in Source and in Reading; spaces stay as they are, and the buttons over the text don't change. The size is reported once, when the fingers lift. A two-finger double tap goes back to 1×, as on the terminal; a single two-finger tap does nothing. Two fingers never scroll or tap; one finger is as before. Pictures keep their own pinch (1× to 8×).
4. **The Wrap switch,** "Wrap lines: on" or "Wrap lines: off", sits at the end of the row over the source, beside Markdown's Source and Reading, and shows only on the source. Off: each line stays whole, and the code scrolls sideways, every line together, with the line numbers pinned at the start. On is as before.
5. **Reading's wide parts scroll sideways:** a table or a code block wider than the screen keeps its width and scrolls in its own row, starting on the margin, instead of being squeezed. A table's column is as wide as its words, up to 320 dp each at 1×, so a long cell still wraps. What fits is drawn as the chat draws it. This is the host's (`ui/viewer/MarkdownReading.kt` in `sharedui`), drawing the chat's own blocks; the chat itself is unchanged.
6. **Kept for the next file, one choice for every file:** the zoom and the wrap are kept on the device (`data/ViewerText.kt`, in the app's prefs), and every file opens with them. The defaults, 1× and wrapped, leave nothing kept.
7. **The desktop:** the part is shared and its tests run there, and the Reading rows and the kept choice are shared code, but the desktop still doesn't show files ("Files, drawn new" 4), so nothing there opens the viewer yet. A mouse has no pinch; Ctrl and the wheel weren't added.
8. **Pictures** at the owner's width and small text size: `viewer_code_wrapped`, `viewer_code_unwrapped` (scrolled to the end of the longest line), `viewer_markdown_wide_table`. Re-recorded: `file_text`, `file_markdown_raw` and `file_agent_plan` gain the switch at the end of the row over the source (a plain text file's row has only the switch, so its lines start 48 dp lower), and `file_text`'s `export` and `const` are coloured. `file_markdown_formatted` didn't change.
9. **Not proven:** a real phone's touch screen (the pinch, the double tap and sideways drags ran on Robolectric's and Compose's test input only), how the smallest and largest sizes read on the owner's screen, TalkBack on the switch, and sideways scrolling in a right-to-left layout.

## The saved state, written anew (2026-11-12)

The owner is replacing code derived from the Apache-licensed original piece by piece, small pieces first. The daemon's saved state (`store.ts`: its identity, the admin token and hook secret, paired devices, providers, settings and the sessions it started) was about 96% the original's code lines. It's now a new piece written in the sealed sandbox from a description (nebrio-clean `store-server`), and about 7% of its code lines match a line of the original: the exported names and types its callers use, the words people see, and a few one-line commonplaces.

1. **The piece is kept as it came.** `daemon/src/store/` (`core.ts`, `contract.ts`) is the same as its author's files. Its tests, in `daemon/test/store/`, differ only in the paths to it. `store.ts` is the connecting file: it opens the piece on `<support>` at import, as before, with the daemon's own file writers, and exports every name its callers import, so no caller changed.
2. **What's on disk is the same.** `daemon.json`, `admin-token`, `hook-secret`, `devices.json`, `providers.json`, `settings.json` and `sessions.json`, with the same fields and modes, read and written as before. A device's token is still kept only as its SHA-256. The error codes and their words (`bad_url`, `insecure_url`, `bad_key_format`, `bad_name`, `bad_kind`, `missing_url`, `no_provider`) didn't change, nor did the environment a provider gives Claude Code (`hypernova-no-key` for a keyless gateway included).
3. **The old tests ran first, unchanged:** `providers-store.test.ts`, `provider-env.test.ts`, `pair.test.ts`, `account.test.ts`, `http.test.ts` and the rest of the suite.
4. **Small differences, none a client sees.** A write that fails leaves the daemon's memory as it was. A state file of the wrong shape (an object where a list belongs, `null`) is read as empty instead of stopping the daemon at start. A provider record kept with a `removed` mark loses it on reading, and the subscription's record can't be deleted even without its `builtIn` mark. A provider's model names that aren't text are dropped instead of failing the save. A name's 40 characters are counted in Unicode code points rather than UTF-16 units, so most emoji count once.
5. **Not proven:** the files of a real older install read back (the tests write their own older shapes), and a Mac.

## Sessions run through the SDK, written anew (2026-11-12)

The second small piece: the sessions the daemon runs itself through Claude Code's Agent SDK (`runner.ts`: the prompt queue, one query per prompt, reading its messages into the session, asking before a tool runs, Stop, mode and effort). It was about 84% the original's code lines. It's now a new piece written in the sealed sandbox from a description (nebrio-clean `runner-server`), and about 1% of its code lines match a line of the original, all short and generic or the SDK's own option names.

1. **The piece is kept as it came.** `daemon/src/runner/` (`core.ts`, `contract.ts`, `ask.ts`, `stream.ts`) is the same as its author's files; its tests, in `daemon/test/runner/`, differ only in import paths. `runner.ts` is the connecting file that hands it the hub, the store, the readers and the SDK, and exports every name its callers import, so no caller changed. It reads the machine's name, the away message and the removed provider's words when they're used, because the daemon's modules import each other in a circle.
2. **The wire is the same.** The events a turn makes and their ids (`u:`, `t:`, `th:`, `e:`, `n:`, `r:`), the words of its notices (`Stopped.`, `Stopped. 2 queued messages weren’t sent.`, `Not sent. …`, `Claude Code stopped with an error: …`), the activity words, and what Claude Code is told when a person says no.
3. **The asking rules are kept, each proven in `test/runner/`.** Every tool goes to the phone, and only a person's answer allows it; the one exception is reading the daemon's own attachments, as before. An ask from these sessions waits for the phone however long it takes. The SDK's permission to skip asks is only the permission to switch to Bypass later: a session starts in the mode chosen for it, and a change to Bypass is never passed to a running turn.
4. **The old tests ran first, unchanged:** `model.test.ts`, `mcp-session.test.ts`, `account.test.ts`, `blocked.test.ts`, `sdk-missing.test.ts`, and with the real Claude Code against the fake provider, `mcp-session-e2e.test.ts`'s SDK session and `deferred-new-session-e2e.test.ts`.
5. **Two differences on purpose.** A Stop pressed while the SDK is still loading, or while the approved MCP servers are being read, now stops the turn before Claude Code starts; before, it was forgotten and the turn ran. A question or plan answered with a decision the daemon doesn't know is a no, where the old code took anything but `deny` as a yes; the hub never sends one, so nothing changes in use.
6. **Not proven:** a real phone answering a real session's asks, a real subscription's limits, and a Mac. Every test is with stand-ins or the fake provider, and the sandbox never ran Claude Code.
## The chat's rows, the widget's masking check and sharing in, written anew (2026-11-12)

The owner is replacing the code that came with the original app piece by piece, starting "on the small pieces first". Three phone pieces were next, each still 80 to 99% the original's lines: how the chat's rows are made from a session's events (`data/Items.kt`), the debug build's check of the widget's masking (`widget/SecretsCheck.kt`), and sharing into the app with the launcher's recent folders (`ui/share/`). Each was written in the sealed sandbox from a description in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `chat-items`, `secrets-check`, `share-in`), and came in with only its `package` and `import` lines changed. Every run's log shows each file it read or wrote under its own folder and no `claude` program run. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **The chat's rows** (`data/Items.kt` in `:shared`, its 97 tests in `:desktop`). `Items.build`, `ports`, `shortPath`, `mcpServer`, `change`, `replaced` and `Resolved` keep their names and signatures, so no caller changed. The description named the host's types exactly and the sandbox had stand-ins of them, dropped on the way in. Every older test of it (AsksLastTest, PreviewPortsTest, ApprovalChangeTest, McpRowTest, AnswersTest, WhyAskedTest, AgentCardsChatTest and the hub's) passes unchanged. **One difference:** a running command's row is no longer reused from the cache, so its elapsed time is never the one from when it was first read.
2. **The masking check** (`widget/SecretsCheck*.kt` in `:app`). The description told the masker's rules in words; the writer chose its own cases (731 checks: 142 table cases in prose and on a command line, the same through the window, a long exact case, 408 leaks across the cut in 6 shapes at 68 positions, and 36 slow shapes). `WidgetSync` calls `SecretsCheck.run()` as before. **New:** the check also runs as a test against the real `Secrets` (`SecretsCheckOnSecretsTest`, written here), and all 731 pass. The writer's first test of `run()` assumed the stand-in's failures; its CHANGE-1 made it hold on the real masker too.
3. **Sharing in** is three parts and a host: the rules, the copies, the hand-over and the delivery in `data/share` (`:shared`), the screen in `ui/share` (`:sharedui`, its own look from the host, so it's in `arch-check.py`'s sealed list), and `ShareLaunch`, `sharedContentOf` and `ShortcutPublisher` in the phone's `ui/share`, the only code that names Android. **Written here, by hand, against the part:** `ShareActivity` (the activity, the copies started while the sender lends the files, the calls the delivery asks for), `SharePhone.kt` (the look from the kit's console colours, the words from `res/values`, `ShareStage` over the copier with `Picked` and the app's file provider, `LauncherShortcuts` following the active server) and `ShareIds` (the launcher's action). `MainActivity`, `App.kt`, `NewSessionSheet` and `HypernovaApp` are unchanged. ShareTest and IntentGuardTest keep their tests, fitted to the new types where they called the old internals (the copies' `items`, `shortcutFolders`, `ShortcutFolder`). Its 108 tests are in `:desktop`.
4. **What's different in sharing:** the screen draws in its own console look: the title once (no capital label above it), square rows, New session outlined in the accent with no chevron, quieter headings, and no grain over it (`share_destinations` re-recorded). The words, the order, the limits (8 sessions, 10 projects, 3 shortcut folders) and every chip are the same. A shared file named `.`, `..` or with `\` or a NUL in it gets a safe name; an old copy that can't be deleted no longer stops the share; a sender's malformed extras read as nothing rather than crashing; the screen closes even when the copies fail; this app's own providers are recognised in any letter case. The shortcuts go through Android's own `ShortcutManager` (same ids, labels, icon and intents), and a burst of changes that ends where it started doesn't ask the launcher again.
5. **How alike, measured as before** (lines over 25 characters, against the fork point's files): `Items.kt` 89.2% before, 16.7% after (the signatures and the approval table that an exact description leaves one way to write); `SecretsCheck` 99.5% before, 0.7% after; the share files 80.1% before, 2.7% after for the sealed part, and 12.4% for the hand-written host (class names callers use and Android's own calls).
6. **Licence notices:** `Items.kt`, `SecretsCheck.kt`, `ShareActivity.kt` and `ShareLaunch.kt` sit where the original's files were, so `scripts/license-notices.sh` gave them the notice line, the one line besides `package` and `import` that differs from what the writer wrote.
7. **Not proven:** a real share from another app on a phone (a browser's page, several pictures, a file too big), the launcher's long-press menu on a real launcher, TalkBack on the new rows, and a live session's chat on a phone against the new rows.

## When the Claude sign-in ends, and /logout asks first (2026-11-12)

Claude Code 2.1.318 added "the date a stored claude.ai sign-in ends to `claude auth status` (`loginExpiresAt`) and to `claude -p` JSON results", and warns about it itself in the 10 days before. Claude Code 2.1.323 changed `/logout` in a background session: "it now signs out every session on the computer". The owner: "go ahead and make these changes and fixes as part of this new version including showing the when it's going to expire in a login".

1. **Where the date comes from: `claude auth status --json`'s `loginExpiresAt`**, the command the account check already runs. Measured in a throwaway home with no sign-in (2.1.323): it prints `"loginExpiresAt": null` signed out. The signed-in shape is read from the binary's own code, never run against a real sign-in: `loginExpiresAt` is the stored refresh token's end as an ISO date (`toISOString()`), only for a claude.ai sign-in to Anthropic's own API, else `null` (an API key or a long-lived `setup-token` has none). Nothing reads `~/.claude/.credentials.json` here: only the date leaves the command, never a token. `claude -p`'s `credential_expires_at` carries the same date but only for a run, so it isn't used.
2. **On the wire, an optional `Account.loginExpiresAt`** (epoch ms, or null): an older phone ignores it, an older server sends none and the phone shows nothing. Each check sets it, a failed check keeps it, a check that finds the server signed out clears it. The check runs as before, plus at least once a day and once after the date has passed, both asked at the account's existing 30-second tick: no new poll.
3. **The account code is a sealed piece**, so the change went through nebrio-clean `account-server` CHANGE-3, written in functional terms. The reading is in a new file of its own, `account/status-expiry.ts`, so `signin-reading.ts` (where another change to the sign-in screen's words may land) is untouched. Copied in with only the tests' import lines changed. The writer's run opened nothing outside its folder and ran no `claude`, `/opt`, `curl`, `wget` or `/home` command.
4. **The phone:** Settings › Claude Code › Account details says "Signed in until <date>" in the phone's own date format, "Sign-in ends in N hours" in the last 48 hours, "Sign-in ended on <date>" after it, and nothing when the date isn't known. Home shows a quiet notice within 10 days of the end, Claude Code's own warning window: "Claude Code's sign-in on <server> ends on <date>" (or "in N hours"), with Sign in again opening the sign-in sheet for that server; amber in the last 2 days. Swiped away it stays away until the next day, or until the date or the amber changes; like every attention card, only for as long as the app's process lives. Past the end, or signed out, no plan or on hold, it's the account's own card. With All servers each server has its own notice. The desktop has no Account details section, so no line there.
5. **Claude Code says the sign-in may end up to 3 days before the date** ("ends between <date − 3 days> and <date>"; "Renewing it does not move those dates"). The phone shows the date it's given, as asked; the 10 days and the amber 2 are counted from it. Whether to show the earlier day instead is the owner's call.
6. **`/logout` asks first**, since it now signs out every session on the server: "Sign out of Claude Code on <server>? This signs out every session on <server>, not just this one." with Sign out and Cancel, the kit's `PopupDialog`. Cancel sends nothing and keeps the words in the box. From the phone's box and the desktop's, and the Commands tab's send asks too, though that tab still doesn't list `/logout` ("Commands in the session sheet", 6), pinned or not. Codex's own `/logout` is left alone. `/login` goes to the app's sign-in as before.
7. **Not proven:** a real signed-in `loginExpiresAt` (no test signs in for real), its exact time against Claude Code's own warning, a real phone, and the desktop's confirm (no desktop test drives it).

**The earliest date (owner, 2026-11-12: "1").** Claude Code's own warning says a sign-in "ends between <date - 3 days> and <date>", and renewing doesn't move them. Offered: the earlier date (1), the range (2), the reported date (3). The phone shows the earliest, the reported date less 3 days (`LoginExpiry.earliest`), in Settings' line and Home's notice, and counts the notice's 10 days and its amber 2 from it; the server still sends the reported date.

## Claude Code 2.1.323 (2026-11-12)

The machine's Claude Code went from 2.1.322 to 2.1.323. The owner: "go ahead and make these changes and fixes as part of this new version". Each changelog entry that touches what Hypernova reads was measured on both versions, side by side (`~/.local/share/claude/versions/2.1.322` and `2.1.323`), in throwaway homes against the fake provider, every run in a network namespace with only loopback, so nothing could reach Anthropic or a model. The whole daemon suite passed on 2.1.323 before anything changed (2718 tests). **Nothing Hypernova reads moved, so no code changed;** three real-binary tests were added to hold what was measured.

1. **Sign-in errors.** 2.1.323's better words are in the interactive /login only: a request that gets no answer says "OAuth error: Couldn't get an answer from the sign-in service (ECONNRESET). Check that the proxy set in https_proxy allows connections to platform.claude.com, then try again." ("timed out" after 30 s), a server error "OAuth error: The sign-in service couldn't finish signing you in (HTTP 500). Try again in a moment." (2.1.322: "OAuth error: socket hang up", "… Request failed with status code 500", "… timeout of 30000ms exceeded"). A refused code says what it said. The daemon reads no words of /login's error page. The phone signs in through `claude auth login`, and its screens are the same on 2.1.323 for both methods up to the code prompt, a line without `#` ("Invalid code…" on the prompt's own line), a refused code, and six ways of getting no answer (measured against a stand-in token server and proxy on loopback with a throwaway certificate; docs/PROTOCOL.md, "Signing in again"). So the reader, the fixtures and the sealed `account-server` are as they were, and no account file changed.
2. **Subagent transcripts and large tool results.** With a session resumed from another worktree of the same repository, 2.1.322 kept the transcript and its agents in the first folder's project folder but put a large tool result under the second's; 2.1.323 puts it beside the transcript. Agents went beside the transcript in both. The daemon finds agents from the transcript's own place and reads no saved output file, so it found them on both. `subagent-files-e2e.test.ts` holds it.
3. **`AskUserQuestion` in SDK sessions** (2.1.321). Claude Code now checks a host's answer before taking it: a field it doesn't know, a shown field changed, or `afkTimeoutMs` set, and the question has no answer. The daemon's answer (the question's own input with `answers` added, each by its question's words) is taken on 2.1.322 and 2.1.323. `sdk-question-e2e.test.ts` holds it, and fails when an `afkTimeoutMs` is added to the answer (tried once by hand).
4. **`/btw`.** The panel and the request it sends are the same on both, in a shared terminal and a named job (`btw-e2e.test.ts`, the first test of /btw with the real Claude Code). Which sessions the entry means wasn't found, and wasn't needed: only the panel is read.
5. **Modes.** Starting with `--permission-mode auto` or `defaultMode: auto` shows "auto mode on"; with `disableAutoMode` set it shows "manual mode on" and the hooks say `default`, on both versions. A rewind sets the mode the message was sent in on both (2.1.323's binary adds a checked path for that switch). The daemon's reading of the mode line didn't need changing.
6. **`claude agents`.** `claude agents --json`, the registry and the job's state file read the same on both after a reply to a job blocked on a question and after a resume with no prompt. The workarounds stay, as asked, for older Claude Code: none of them is made unnecessary by what was measured (the report to the owner says which is which).
7. **Found, not changed** (each the same on 2.1.322, so not this version's): a rewind in the terminal changes the mode without a hook, so the card shows the old mode until the next message (Shift+Tab in the terminal the same); every "Login failed" from `auth login`, a network failure too, is read as a refused code and starts the sign-in over; a token request that is never answered leaves `auth login` running after its "Login failed", so the phone waits for the sign-in's 10 minutes; a side question to a job with no name of its own comes back unseen, as its dialogs aren't read ("Waiting for you with nothing to answer", 7).
8. **Not proven:** a real sign-in, a real model, a real phone, and the "some sessions" of the /btw entry.

## A dialog before the first prompt (2026-11-12)

The owner: "one bug I noticed that when I start a new session if the terminal under the hood has a pop-up asking for enabling new mcps then it kind of gets stuck and I need to send a message in order to display the pop-up to ask about what mcps that is found that need to be enabled".

1. **Measured first** (Claude Code 2.1.323, a throwaway home, the fake provider, a folder whose `.mcp.json` names two servers nobody approved, started through `POST /v1/sessions` with a prompt as the phone starts one). **A shared terminal** was fine: the dialog was on the session as a menu within two seconds, with nothing sent, the session `starting`. **A `claude agents` job** wasn't: Claude Code doesn't put a job blocked on that dialog in its registry until it's answered, so the start waited its 15 seconds for the registry and answered 409 ("The background session didn't start"). The job turned up on Home a few seconds later from `claude agents`' own list, needing you with Claude Code's "approve 2 new project MCP servers (alpha, bravo) — attach to respond" as a question to reply to, and no terminal, so no menu. A message then ran `claude attach`, which put the dialog on the screen the daemon reads, and was itself refused ("Claude is showing something in the terminal"). That's the owner's report.
2. **The fix, in the daemon only.** A job's own state file (`jobs/<job>/state.json`) says `blocked` and names its session before the registry does: the start reads it from there, answers at once, and runs `claude attach` for that job straight away (`createAgentsSession`, `attachAtStart` in `terms.ts`; `agentJobState` in `hub.ts`). The dialog is on the session about two seconds after the start answers. Only for a job the daemon started itself: attaching to a job the owner started in a shell would resize the screen in their own terminal.
3. **The first prompt isn't touched.** It's Claude Code's own argument (`claude --bg -- <prompt>`, `claude -- <prompt>` in a shared terminal), held by Claude Code behind the dialog and taken as the first prompt once it's answered, once, in both. Nothing is typed into the dialog.
4. **While the dialog shows, a job needs you with no question** (`applyAgentList`): the card is the answer, not "… — attach to respond". A shared terminal stays `starting`, as before.
5. **daemon.log** says "menu before the first prompt in <id> (checklist of 3, claude agents job, needs_you)" when a menu comes up on a session with no transcript yet: its kind, its rows' count, the terminal's kind and the state, never its words.
6. **The phone is unchanged:** its menu card already draws for a session in any state with a terminal and a menu, and the start now answers, so the New session sheet opens the chat as usual and the card is there.
7. **Not proven:** a real phone, and the owner's own server's setting (`claude agents` on matches the report; this was read from the symptoms, not from his settings). A shared terminal's session stays `starting` while its dialog shows, so Home doesn't say it needs you and no notification comes until it's opened; left as it was. Two `claude attach` holders could open if a message is sent in the second or two before the start's own attach is up.

## Facts that line up (owner, 2026-11-12)

The owner, of the server page's Connection box (Address, Daemon 0.28.125, Claude Code 2.1.323, Codex 0.167.0, each value starting right after its own key): "align the versioning".

1. **Facts shown together share one key column** (console-kit Change 13, `ConsoleFacts`; the kit's `FactRows`): as wide as the widest key on one line, at most 45% of the box; every value starts 16 dp after it; a longer key wraps inside the column. A plain `FactRow` is unchanged.
2. **The Connection box** draws the address and the versions as one group, so the versions sit in one column. The facts stack with no space between them beyond their own, so the box is a little shorter.
3. Not changed, on purpose: "Updated itself to 0.28.2 (from 0.28.1)" is the last official release the server took by itself; the local builds in between don't count there (owner: "that's fine").
## Reading the server's messages, written anew (2026-11-12)

The owner chose this piece ("do 1 and 2"): the app's reading of what the server sends, `data/Protocol.kt`, about 76% the original's code lines. It held the wire's types, the JSON helpers every other reader uses (`str`, `long`, `int`, `dbl`, `bool`, `obj`, `arr`, `mapObjects`, `strings`), `Wire`'s readers, and the commands as typed (`CommandRun`, `SlashCommand` and the "/" list kept per project). It's now two pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `protocol-wire` and `slash-commands`), copied in with only their `package` lines changed and the stand-ins' `import` lines dropped. Both runs' logs show every file they read or wrote under their own folder and no `claude`, `/opt`, `curl`, `wget` or `/home` command. A change to either is a `CHANGE-n.md` there, never an edit here.

1. **Two pieces, because they're two jobs.** Reading JSON is one: `object Wire` can't span files and its readers call each other, so it stayed whole with the types it builds. Recognising a typed `/command` or `!line` and keeping the "/" list has nothing to do with JSON, so it's its own file, `data/SlashCommands.kt` (same package, so no caller changed). Each description named the host's other types exactly and the sandbox had stand-ins of them, dropped on the way in. The protocol's fixtures went with the first as data to learn the shapes from.
2. **Every name and signature is kept,** so no caller and no older test changed: `ContractTest` (every fixture), `SocketEventsTest`, `LoginExpiryTest`, `AsidesTest`, `TermMenuChecklistTest`, `TermMenuStepsTest` and the rest pass unchanged. The new tests are in `:desktop`: 115 for the readers (`Wire*Test`) and 58 for the commands (`Slash*Test`). **CHANGE-1:** the first version called `JSONObject.valueToString`, which the org.json built into Android doesn't have, so `:shared` didn't compile for Android; the change kept the readers to the members Android's copy has, gave a non-text value's text as its own `toString()` (as the old code did), and tested the `Integer`, `Long` and `Double` numbers Android's parser makes.
3. **Small differences, none a client sees.** A whole number is exact beyond 2^53 when the JSON holds it as one (before, it went through a `Double`). Text read as a number must be plain decimal notation (`"12"`, `"-4"`, `"1.5e3"`). A number too large for a `Double` reads as the largest one rather than infinity. A malformed list entry is dropped on any `Exception`, but a JVM `Error` (out of memory) is no longer swallowed.
4. **How alike, measured as before** (lines over 25 characters, against the fork point's `Protocol.kt`): 75.6% before, 32.4% after (171 of 527 lines). Of those, 69 are the types' fields and the functions' signatures, which the contract fixes; 81 are one field read with the named helper and its default (`kind = o.str("kind") ?: "custom"`), the one way to write a field the description fixes; 21 are short commonplaces (`if (o == null) return null`).
5. **Licence notice:** `Protocol.kt` sits where the original's file was, so `scripts/license-notices.sh` gave it the notice line. `SlashCommands.kt` is new and has none.
6. **Not proven:** a real phone against a real server's messages (the fixtures are the server's own, recorded by its tests).
## The route and its pinned TLS, written anew (2026-11-13)

The owner is replacing the code that came with the original app piece by piece ("do 1 and 2": this is 2). `data/LanRoute.kt` decides which server the phone and the desktop trust and where their token goes: the pinned client, the device certificate, the routes and the router that keeps one current. About 92% of its code lines still matched the original. It's now two pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `lan-rules` and `lan-trust`), copied in with only their `package` and `import` lines changed.

1. **Two pieces, on purpose.** `data/RouteChoice.kt` holds the rules, with no network: the snapshot's `LanInfo`, which addresses to try, how a failure reads, when a round may settle, the back-offs, the log's words. `data/LanRoute.kt` holds the trust: `Pin`, `PinnedTls`, `NetRoute`, `ActiveRoutes` and `LanRouter`. The trust piece was written second, given the rules piece finished, so its description could be about the security rules alone and its tests could all be real TLS on loopback. Every public name and signature is as before, so no caller changed. One addition: `LanRouter` also takes the identity as a function (its tests can't make a `DeviceCertStore`); the hub still passes the store.
2. **The security rules, each proven by name** in `LanTrustSecurityTest` (34 tests, real TLS on loopback with throwaway certificates) and `RouteChoiceSecurityTest` (20):
   - The pin is the only trust: the first certificate's SHA-256 must be the pin. No system or user authority, no chain building, no hostname, no other certificate in the chain, no "trust anyway"; a malformed pin matches nothing (rule 1).
   - The pinned certificate must be inside its dates (rule 2). A refusal is a failed handshake with fixed words that hold nothing from the certificate, and nothing is sent (rule 3). The pinned trust never trusts a client (rule 4).
   - Only a pinned client skips the hostname check, and `Net.client` is never changed; the sweep's and the uploads' clients keep the same pin (rule 5).
   - The device certificate goes only to the pinned server. With no identity the client has no key manager at all, not the platform's default: a server with another certificate that asks for one never sees it (rule 6).
   - The router sends no credentials: its probes are a bare `GET /v1/health`, and it never reads the token (rule 7). Not a byte of HTTP goes out before the pin is checked: a request carrying a token to a server with another certificate fails, and that server records no request (rule 8).
   - `https` only: a pinned client speaks no plain http and follows no redirect between `https` and `http`. A local address answering plain HTTP never makes Local. The fallback is the paired base URL exactly as stored, through `Net.client` (rule 9).
   - Local is tried only at the addresses given (the snapshot's, the pairing's, the last that answered, the phone's own hotspot's /24), on the listener's port, and never without a pin (rule 10). A base URL that is the listener is never tried through `Net.client` (rule 11).
   - Failures fail closed: Local only after a 2xx through the pinned client in that round. A round that throws changes nothing. After `close()` nothing moves (rule 12).
   - The pin is the server's latest word (`lan.fingerprint`, else the pairing's), and a client never changes pin (rule 13). A web page gets the device identity only on the pinned listener's exact origin (rule 14).
   - Nothing secret reaches the connection log or the report: a host and port at most, never the token, the fingerprint, a key or a URL's path (rule 15). One server's route is its own (rule 16).
   - On the rules' side: candidates only from what was given and the hotspots' own /24, `https` listener bases, exact listener and origin matches, no listener without a 64-hex fingerprint, a pin refusal recognised however wrapped, and only an answer that came in time.
3. **The old tests ran first, unchanged:** `LanRouteTest`, `LocalFirstTest`, `RouteRecheckTest`, `MutualTlsTest`, `ConnectTest`, `TermTicketTest`, `PairLinksTest`, `DebugNetTest`, `ConnLogTest`, `ContractTest` and the hub's, on both targets, and `PairingTest`, `PlatformTest`, `TrayAlertsTest` and `PageBindingTest`. They stay. The sealed tests (`RouteChoice*Test`, `LanTrust*Test`, 168) are in `:shared`'s `commonTest`, so they run on the desktop JVM and on Android's host test.
4. **Four changes went through the sealed folder**, as `CHANGE-n.md` and a run each; the fourth only made a test name a host type through an import, as the copy changes nothing else. The whole suite found two misfits: (1) a new device certificate on the local route was swapped in by a coroutine, so the hub's very next request went without it, got 401 `device_cert_required`, and Local was held back for a minute (`MutualTlsTest` under Robolectric, and `TrayAlertsTest` alerting twice after the reconnect). It's now swapped before `identityChanged()` returns. (2) The first snapshot's listener, with the pairing's own fingerprint, threw the pinned client away, so the same route came back with a new client and the hub reconnected for nothing. The client is now kept while the pin in effect is the same. (3) A sealed test assumed exactly one round after a start; tests now count only what the rule is about, and the suite passed five times in a row there.
5. **Differences on purpose, all narrowing what's trusted.** With no identity the pinned client offers no certificate at all (before, the platform's default key store, empty in practice). The pinned client speaks TLS only (OkHttp's modern TLS, 1.2 and 1.3), follows no `https`/`http` redirect, uses no proxy (before, a system proxy would have carried Local's requests) and keeps no cookies. Probes follow no redirect at all, and an address that isn't a bare host is never probed. `PinnedTls.sweep` refuses a client that isn't pinned. `LanInfo.parse` takes a fingerprint only as a string of 64 hex digits, and a port outside 1 to 65535 as the default. A round won't settle on Local if the pin changed while it ran. A detail in the log has a URL cut to its host and port and a long key-like run cut. If the new identity can't be read, the router leaves Local and looks again rather than keep the old one.
6. **Smaller differences, none a person sees.** The network watch is made on an IO thread. `start()` twice is once. A round that throws also sets the report (nothing answered). The hotspot sweep's count in the log is of the addresses actually tried, and a hotspot neighbour answering with an error status gets a line. The pin is compared in constant time.
7. **How alike, measured as before** (lines over 25 characters, against the fork point's files): `LanRoute.kt` 91.7% before; after, `LanRoute.kt` 14.0% and `RouteChoice.kt` 28.2% (19.8% of the two). What matches is mostly the signatures, the constants, the log's words and the verdict table that the description fixed, and one-line commonplaces. A few internal lines match too (the judge's construction, a `Pinned` holder, the known addresses' sum): the description stated those steps closely.
8. **Licence notices:** `LanRoute.kt` sits where the original's file was, so `scripts/license-notices.sh` gave it the notice line, the one line besides `package` and `import` that differs from what the writer wrote. `RouteChoice.kt` is new.
9. **Not proven:** a real phone's TLS (Android's Conscrypt: every handshake here is the JVM's, and `androidHostTest` runs on the JVM too), a real network, VPN or hotspot, and a real server. The rule that a server failing the pin never sees the device certificate is proven on the JVM's TLS; on a phone it rests on TLS checking the server first.
10. **The descriptions said too much, so those parts were redone.** The agent that wrote the two descriptions reported that some of its wording was too close to the original's code. The owner said to redo those parts. A check of both descriptions (and of `RouteChoice.md` and every `CHANGE-n.md`) against the fork point's `LanRoute.kt` found that they gave the original's way of working, not just what it does. In the rules: the back-off formulas, the subnet test, the address list, the failure ladder's cause walk, the URL recipes, `choose`'s limits, the chooser's failure bookkeeping, the re-check schedule's state and steps, and the judge's `settle`, `upgrade` and `mayImprove` line by line. In the trust piece: the pin, port and known-address expressions, the router's holder for the pinned client, its publishing helper with the route built argument by argument, and `start`, the ticker, `prepare`, a round (the judge's construction included), deciding, trying Local and the base URL, the probe, `failed`, `hold` and `identityChanged` step by step, plus the interface walks. Public names, signatures, words, wire fields and the security rules are the contract and stayed.
11. **Three changes through the sealed folders.** Each one restated those parts as behaviour only (tables, outcomes, what a test can see), said the earlier wording was one way to build it and no longer required, and asked the writer for a design of its own, tests first: `lan-rules` CHANGE-1 (the whole list), `lan-rules` CHANGE-2 (the URL functions, which the first pass had still written in the old order) and `lan-trust` CHANGE-5 (the router redesigned from scratch). The trust job got the finished rules file and a `RouteChoice.md` with the same parts restated. The writers added 41 tests, each passing on the old code before the rewrite. The trust suite passed five times in a row. The copies differ from what the writers wrote only in `package` and `import` lines, plus `LanRoute.kt`'s notice line.
12. **How alike now:** `RouteChoice.kt` went from 28.2% to 21.2% (55 of 260 lines), `LanRoute.kt` from 14.0% to 10.0% (36 of 360), and the two together from 19.8% to 14.7%. The lines the report named, the judge's construction, the `Pinned` holder and the known-address sum, no longer match, and neither does any other line those descriptions dictated. What still matches is signatures, constants, the log's words, OkHttp's builder calls for the fixed timeouts, the usual way to wait on an OkHttp call from a coroutine, and short commonplaces (`if (o == null) return null`). One small helper that records a skipped route also matches; it comes from the report's required shape.
13. **No behaviour a person sees changed.** The trust piece now reads the device identity only when Local is actually tried, and writes no "the round stopped" line after `close()`.

## Mode, model and effort from a Home card's menu (owner, 2026-11-13)

The owner, of the menu a long press on a Home card opens: "allow me to change the mode model and effort level here as well". Of the three ways offered he chose "1": three rows, Mode, Model and Effort, between Rename and MCP servers, each with its current value at the end, each opening the picker the session sheet uses.

1. **The rows.** The kit's `ListRow`, a glyph before the words (the mode's own, a hexagon for the model, a dial for the effort), the value quiet at the end ("ask first", "Opus 5.5", "High"), a chevron. Words wrap at the small text size; each row is at least 48dp.
2. **The session sheet's own pickers, not copies.** The sheet's mode part moved to `ui/session/ModeChange.kt` (`ModeChangePart`) and the Permissions tab calls it; the effort picker and its "Change effort level?" handling came out of the Effort row as `EffortPicker` in `EffortPart.kt`; the model picker is `ModelPickerHost` as the chat opens it. So the same hub calls (`setMode`, `setModel`, `setEffort`, `setCodexModel`), the think-twice card before Auto and Bypass, Claude Code's "Switch model?" and "Change effort level?" with Switch and Keep, the "This costs money" card, Codex's two modes and its own model picker all behave as in the sheet. The sheet's look and behaviour didn't change.
3. **From Home, a change that's done closes it.** The mode's pop-up closes once the change went with nothing more to say; a change from Codex's or Bypass's next turn, or a refusal, is said under the picker in the server's words and it stays. The model's host stays while anything of the switch is left (its paid card, the request on its way, Claude Code's question), so nothing it has to ask is lost when the picker closes. The sheet still stays open, as it did.
4. **Where they can't change, as the sheet says.** One rule holds all three (`canChangeMode`, which the model and the effort follow): an ended session and a terminal Hypernova only watches show the rows dimmed, with the sheet's own line once under them ("It has ended. Writing in it resumes it.", "Change it in its terminal on the Mac: Hypernova only watches that one."). Effort is where the sheet has it: none for Codex (its effort is in its model picker) or another provider. An offline server's card already has no menu.
5. **All servers:** the rows act on the card's own server, as the menu's other actions do (the card's own hub).
6. **Nothing becomes a default.** Each change is the session's alone; Bypass still goes through its card each time.
7. **The phone only.** The desktop has no long-press menu ("The desktop client's Remove from list and Rename" 1): its pane shows the session sheet beside the chat, with these pickers already.
8. **Not proven:** a real phone and a real server; the paid card from Home (it's the sheet's code, and no Home test drives a paid provider).

## Agents, workflows and background commands, written anew (2026-11-13)

The owner is replacing the code that came with the original app piece by piece ("everything just do the rest"). `daemon/src/agents.ts` follows the agents and workflows a session's main agent starts, its background commands and one agent's transcript for a phone; 69% of its code lines still matched the original. It's now three pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `agents-files`, `agents-shells`, `agents-board`), copied in with only their `import` lines changed, and `agents.ts` is the connecting file under the same names, so no caller changed.

1. **Three pieces, by job.** `daemon/src/agents/files/` holds where an agent's files are (`where.ts`: the id checks, the subagents folder, the search) and the transcript a phone opens (`view.ts`: the readings kept, the cursors). `daemon/src/agents/shells/` holds the background commands (`shells.ts`, and `outputfile.ts` for an output file's last line). `daemon/src/agents/board/` holds the board: links, hooks, the SDK's task messages, the folders, following agents' files, waiting, and the ends nobody announces. The first two were written first; the board's writer got them finished, as given files to use and not change, so its description could say "hand it to the shells piece" instead of describing commands twice. Claude Code's files were described as data (`data/claude-code-files.md` in that job, with the recorded fixtures of `test/fixtures/background-shells/`), never by the old reading code. Each run's log shows every file it read or wrote inside its own folder and no `claude`, `/opt`, `curl`, `wget` or `/home` command.
2. **The connecting file is hand-written** against the pieces' own hosts: it hands the board the hub, the transcript reader's helpers, the masking and the log, wires the shells piece's `quiet` to the board's, and gives the view the board's facts about an agent. `pollAgents` also drops the agent transcripts nobody has asked for in 10 minutes. One of its 40 code lines matches a line of the original: `export function pollAgents(): void {`, a signature callers use.
3. **The wire is the same.** `Agent`, `Workflow`, `Shell`, `{t:"agent"}`, `{t:"workflow"}`, `{t:"shell"}`, `agentsRunning`, `shellsRunning`, `monitorsRunning`, `GET …/agents` and `…/agents/{agentId}/events` with its cursors and `starting`, the waiting lines and the log lines. No contract fixture moved.
4. **The old tests ran first, unchanged**, against the new code through the real hub and hooks: `agents.test.ts`, `shells.test.ts`, `monitors.test.ts`, `contract.test.ts`, and the real Claude Code in `subagent-files-e2e.test.ts` and `monitors-e2e.test.ts`. They stay: they're the proof through the real routes. `agents.test.ts` is still 64% the original test's lines; it's test code and wasn't part of this.
5. **Two changes went through the sealed folder** (`agents-board` CHANGE-1), both found by the old tests. A list ending a waiting agent's last command also forgot that Claude Code had said it hadn't reported, so an agent with no report ended `done` with its last words; now `stopped`, as before. And the board sent everything a call changed at the call's end, so `ws-agent.json` would have carried the activity and tokens that come a second later; now a status change goes out at that moment and later small changes wait for the next batch, as before.
6. **Small differences, none a person sees.** An agent's file and a command's output file are opened without following links and checked to be the file that was checked; every file the board reads must sit inside the session's own folders, links included. A line the transcript reader throws on is skipped and logged ("agent transcript line skipped") instead of ending that read. A workflow call older than the run's latest start-again changes nothing but marking its call as gone to the background. A `b…` notification in an agent's own file also ends that command (before, only the main transcript's copy did). An agent's type, model and phase from a file are masked and cut like its label. A message identical to the last one sent for the same agent isn't sent again. Several notifications kept for a command not read of yet are all applied when it is (before, the last). A list naming a known command fills its command or description when they were missing. The main turn's Stop listing a waiting agent as `completed` doesn't end it (Claude Code doesn't list a waiting agent, so this isn't seen).
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's `agents.ts`): 68.6% before (511 of 745); after, 1.6% (24 of 1,484) across the connecting file and the three pieces. What matches is the wire's field lines (`parentAgentId: string | null`, `AgentStatus`), the two id patterns the protocol fixes, `pollAgents`'s signature, and one-line commonplaces (`if (a.status !== 'running') continue`, `let fd: number | null = null`).
8. **Licence notice:** `agents.ts` sits where the original's file was, so `scripts/license-notices.sh` gave it the notice line. The pieces are new and have none.
9. **Not proven:** a real phone following a live agent, a real workflow run on the current Claude Code (the tests use recorded shapes), an SDK session's agents, and a Mac (the open-without-links check uses Linux's `/proc` where it can).
## The daemon's HTTP routes, written anew (2026-11-13)

The owner is replacing the code that came with the original piece by piece ("everything just do the rest"). `daemon/src/http.ts`, the phone API, the local API and their WebSockets, was 2515 lines, and 641 of its 1222 code lines (52.5%) still matched a line of the original. It's now five pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `http-server`, `http-pairing`, `http-send`, `http-sessions`, `http-settings`), copied into `daemon/src/http/` as they came, their tests into `daemon/test/http/` with only import paths changed. Every run's log shows each file it read or wrote under its own folder and no `claude`, `/opt`, `curl`, `wget` or `/home` command. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Five pieces, by what they answer.** `server.ts` (with `server-util.ts`) is the front door: the three listeners, who a request is, the local network's and the local API's gates, the error answer, the live feed and the terminal socket, the testing checklist's gate. `kit.ts`, written with it, is what every route piece imports: `Refusal`, `answer`, `bodyBytes`, `bodyJson`, `publicBase`, `Call` and `Route`. The other four were each given the finished `kit.ts`. `pairing*.ts`: pairing codes and links, the pairing page, `POST /v1/pair`, the device certificate, forgetting a device, the download page and the APK's version and checksum. `send*.ts`: where a message goes (`promptSession`, `promptOrHold`, `heldReady`, `dedupSend`), new sessions, resuming with no message, a session's model, effort and provider, and what held prompts and scheduled messages borrow. `sessions*.ts`: a session's other routes (its menu, mode, terminal, approvals, held and queued messages, blocked calls, side questions, rules, changes, switching, scheduled messages). `settings*.ts`: the snapshot, Claude Code's state and its broadcasts, the server's settings, agents' settings, providers, the account, uploads, files and the local API's status and settings.
2. **`http.ts` is the connecting file**, written by hand against the pieces' APIs: it hands each piece the daemon's functions, lists the route pieces in order, registers what held prompts, scheduled messages and switching borrow, and exports every name its callers import (`startServers`, `startPairing`, `cancelPairing`, `downloadUrl`, `downloadTarget`, `appInfo`, `announceApp`, `apkInfo`, `groupedHex`, `claudeHere`, `sendClaudeStartMode`, `promptSession`, `promptOrHold`, `heldReady`, `dedupSend`, `DEDUP_WINDOW_MS`, `moveSession`, `setSessionModel`, `wsTiming`), so no caller changed. 2 of its 336 code lines match the original: `startServers`' signature and a common `import.meta.url` line. It calls the debug log under other names (`debugLine`, `debugError`): the pieces call it with fixed words.
3. **The wire is the same.** Paths, methods, status codes, error codes and their words, answer shapes, broadcasts, the pairing links, the intent hand-over, the pages' words, close codes 4001 and 4002, and the debug lines' words and fields. The contract fixtures did not move.
4. **The security rules, each proven by name in `test/http/`:** the admin token counts only from direct loopback (never through a proxy header or the local network) and on the local API only as exactly `Bearer <token>`; everything but health, pairing, the download page, the checklist and previews needs a paired device; on the local network, no certificate reaches only the six open routes, `OPTIONS` reaches none, and a certificate and token of different devices are 401 `wrong_device`; no CORS header ever; the checklist needs loopback as its host, a matching origin and its key or the admin token; feeds need a paired device's token or direct admin, terminal sockets a single-use ticket of the certified device; a forgotten device's sockets close at once. Pairing codes are kept only as hashes, single use, 10 minutes; the local network refuses pairing with no code shown and limits tries per source; the pairing page names this server from the socket, never from a header, and escapes everything. Approvals take only the four decisions and an Always only after its choice is read; Allow several stays in one session; rules leave masked; a sub-agent's id is checked before it's used; nothing is typed into a terminal showing another session or while an approval waits; `noFork` and held prompts never fork; Bypass is never given back by a restart or a resume; `claude agents` jobs only on the subscription; a paid model change needs its confirmation; attachments only from the daemon's own folder; the agents' routes and log uploads only for a paired device; a saved provider key only at its own host; the sign-in code goes nowhere but the sign-in.
5. **The old tests ran unchanged and pass:** `http.test.ts`, `contract.test.ts`, `lan.test.ts`, `pair.test.ts`, `held-route.test.ts`, `dedup.test.ts`, `ws-ping.test.ts`, `client-logs.test.ts`, `releases.test.ts`, `lan-advertise.test.ts`, `mac-only-routes.test.ts` and the rest of the suite, the real-Claude-Code e2e files included. One test was changed: `debug-log.test.ts`'s source check took the pieces' host types' `dbg(area: string, …)` members for calls; it now skips a member that declares the function. The pieces' calls are all fixed words. The sealed tests are 362 (server 48, pairing 38, send 141, sessions 78, settings 57).
6. **One change went through a sealed folder:** `http-server` CHANGE-1, so its source-reading test finds the sources through `import.meta.resolve('../server.ts')` and so follows the copy (the copy changes that specifier as it changes the imports).
7. **Differences on purpose, each narrowing what's done:** a message to a session whose `claude attach` terminal shows another job, with no job to reattach, is refused (409 `terminal_busy`, "The terminal shows another session…") where the old code typed into it; a job resumed for a message that then can't be found is refused rather than started a second time; a restart that can't close the terminal puts the session's pid back; `…/model` and `…/effort` with a method other than POST answer 405 before attaching a job's terminal; the pairing and download pages also send `referrer-policy: no-referrer` and `x-content-type-options: nosniff`.
8. **Smaller differences, none a client sees:** the checklist's key is now an HMAC of the admin token (another 32 hex characters, so a checklist link saved from before needs opening again, as a bare `/qa` does by itself); a body cut off by the client is 400 `aborted` rather than a logged 500; a declared `content-length` over a limit is refused before reading; a request's own headers set before a refusal are dropped from the error answer; a URL like `//x/y` is a path, not a host; the events route's `limit=0` is no events (it was all); a code is dead at exactly 10 minutes; the moving-provider check compares the saved record's provider first; an upgrade on the local API gets a plain 401.
9. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's `http.ts`): 52.5% before (641 of 1222); after, 1.0% for the pieces (25 of 2394) and 0.6% for `http.ts` (2 of 336). What matches: the refusal's constructor and `extra` field the kit's API fixes, `wss.handleUpgrade`, `new WebSocketServer({ noServer: true, perMessageDeflate: true })` and the HTML answer's headers the description fixed, a few `return { id, forked: false }` shapes, `projectsRoot: settings.projectsRoot`, and one install step's words.
10. **Licence notice:** `http.ts` sits where the original's file was, so `scripts/license-notices.sh` gave it the notice line. The pieces are new and have none.
11. **Not proven:** a real phone over the real local network's mutual TLS against the new front door (the sealed tests used a stand-in listener; `lan.test.ts` and `contract.test.ts` ran the real one on loopback), a real browser opening the pairing page and the download page, a Mac, and a real `claude agents` job drifting under a typed message.
## The chat's cards, its approval card and the working panel, written anew (2026-11-13)

The owner: "everything just do the rest". The chat's own rows that the reply part doesn't draw (`ui/chat/Transcript.kt`: what a command printed, preview buttons, thinking, the end of a turn, notices, the terminal card, the diff card, agent and workflow cards, and the approval card) and the working panel above the box with its model (`ui/session/StatusBar.kt`, `StatusModel.kt`) were 69%, 29% and 37% the original's code lines. They're now three pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `transcript-cards`, `transcript-asks`, `status-panel`), copied in with only their `package` and `import` lines changed. Every run's log shows each file it read or wrote under its own folder and no `claude`, `/opt`, `curl`, `wget` or real `/home` command. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Three pieces, by what they do.** `transcript-cards` is `ui/chat/Transcript.kt` (where the original was: output rows, preview buttons, thinking, end of turn, notices, the terminal card, the diff card and its lines, `isWebPage`, `LocalSelectableText`) and a new `ui/chat/AgentCards.kt` (agent card, workflow card, agent row, `kindLabel`, `reportLines`, `clock`, `tokensFigure`). `transcript-asks` is a new `ui/chat/ApprovalCard.kt` (`ApprovalBlock`: a command, a change, questions one at a time, a plan, the folded line). `status-panel` is `StatusModel.kt` and `StatusBar.kt`, model and panel together as they're used together. Every public name, signature and visibility is as before, so no caller changed.
2. **The pictures had to stay the same, so the descriptions fixed the look**: every size, colour, style, line limit and order, and which of the kit's and the theme's pieces draws each part (the kit's `Card`, `Panel`, `Button`, `AnswerButtons`, `StateLine`, `CheckRow`, `RadioRow`, `MultiLineInput`; `Seam`, `Planet`, `FitRow`, `Stamp`), with today's screenshots beside them. The writers had stand-ins of those pieces with the real names and parameters, dropped on the way in. The behaviour was given as tables of inputs and outputs, the words by their string ids. The owner's rules held as contract: Allow only beside the whole command; nothing cut with an ellipsis where it wraps today; the "Console, spaced" look; the kit-only rule (a click never in the same modifier chain as a fill and an outline).
3. **Changes through the sealed folders, each found by the host's own tests.** Panel CHANGE-1: the head row and an agent's row keep their words as text for TalkBack and tests (`ReplyWaitTest`), `REPLY_TAG` on the question's text itself, `stepsFit` on each step's share, every shape on the progress line its own rounded rectangle and nothing clipped (`chat_mcp_live`'s line ends), and test fixtures. Panel CHANGE-2: a panel that has just appeared reads `0:00` however long composing took (`chat_reply_panel` showed `0:02`), and the stand-in clock given the host's constructor. Cards CHANGE-1: the rounded boxes clip first, then fill and outline (`chat_rows`' card corners). Approval card CHANGE-2 and panel CHANGE-2: no host name written out in full in the tests. CHANGE-3 for the panel and the approval card: tests that asserted how a stand-in draws (its letter case, its joined words, its Markdown, its pixels, its masking) moved to `*StandInTest.kt` files that stay in the sealed folder, with versions that hold on the real pieces kept. The panel's CHANGE-3 was read with one garbled sentence ("any others that don't assert…" for "any others like them, assert…"); its bullet points were right, and the writer moved exactly the tests the change named and others of the same kind.
4. **The tests.** Every older test ran first, unchanged, and passes: `StatusModelTest`, `ReplyWaitTest`, `SessionScreenTest`, `ChatMoreTest`, `AgentCardsChatTest`, `AskStackTest`, `AllowSeveralTest`, the desktop's `StatusBarTest`, `ApproveTest`, `ChatTest` and the rest, and every baseline. No picture changed and none was re-recorded. The writers' 212 tests that hold on the real pieces are in `:desktop` (`ui/session`: `PanelRulesTest`, `PanelViewTest`; `ui/chat`: `TranscriptRowsTest`, `AgentCardsTest`, `RoundedBoxesTest`, `HelpersTest`, `ApprovalCardTest`). Staying in the sealed folders: the tests that read their own sources (arch-check holds the same rule here) and the `*StandInTest.kt` files.
5. **Written here by hand:** the two `HostFixtures.kt` files under `desktop/src/test/.../ui/session` and `ui/chat`, the host's side of the fixtures the sealed tests call (`testSetUp` starts the desktop rig, `testWords` is its strings; for the panel `testSession`, `testOpener`, `testWorkflow` build the real types and `testHub` is a proxy answering only `agents` and `interrupt`). Written against the sealed fixture API, not the original.
6. **Kept, for the owner to decide.** The writers flagged three things in the descriptions as possibly wrong. Each is the original's behaviour, and the pictures and older tests depend on it, so each stays: (1) the opened panel's lists follow one row short of the newest agent and of the current to-do (the main list follows "agents − 1 + details", the to-dos "t + 1", which doesn't count their heading); (2) a red panel's click label is the to-do list's ("Show the to-do list") when it has no to-dos; (3) Stop is hidden while only agents or a workflow run with the main agent idle, even where the session could be stopped.
7. **How alike, measured as before** (lines over 25 characters, against the fork point's files): `Transcript.kt` 69.3% before; after, 26.0% of its three files (168 of 645: `Transcript.kt` 78 of 228, `AgentCards.kt` 58 of 196, `ApprovalCard.kt` 32 of 221). `StatusBar.kt` 28.8% before, 9.9% after (35 of 355); `StatusModel.kt` 37.2% before, 17.6% after (35 of 199). What matches is layout idioms the fixed look leaves one way to write (`Spacer(Modifier.width(10.dp))`, `verticalAlignment = …`, 97 lines), signatures, enums and constants (57), and the kit and theme calls with the arguments the pictures fix (the seam's and `FitRow`'s parts, a colour at an alpha).
8. **Licence notices:** `Transcript.kt`, `StatusBar.kt` and `StatusModel.kt` sit where the original's files were and keep the notice line, the one line besides `package` and `import` that differs from what the writers wrote. `AgentCards.kt` and `ApprovalCard.kt` are new.
9. **Not proven:** a real phone at the owner's small text size, TalkBack on the cards and the panel, the question card's buttons rising above a real keyboard (the desktop's IME inset is always 0, so no test drives it), and the desktop's panel and approval card by eye (no picture is kept there).

## The daemon's shared terminals, written anew (2026-11-13)

The owner is replacing the code that came with the original app piece by piece ("everything just do the rest"). `daemon/src/terms.ts`, the daemon's side of the shared terminals, was 64% the original's code lines (336 of 523): finding the holders and keeping a control connection to each, putting each on its session, typing into them and reading their screens, starting them, the phone's terminal view, the `hn` file and the Mac's window, watching menus, `claude agents` jobs and new shared sessions. It's now three pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `terms-holders`, `terms-window`, `terms-sessions`), copied in with only their `import` lines changed, and `terms.ts` is the connecting file under the same names, so no caller changed.

1. **Three pieces, by job.** `daemon/src/terms/holders/` is the daemon's side of the holders: discovery, the control connections, which session each runs and linking (with `/clear`), screens, typing requests, keys, ending, starting a session, a sign-in or a Codex TUI, tickets and a phone's relay. `daemon/src/terms/window/` writes the `hn` file, reads Claude Code's subcommands and opens a window on the Mac. `daemon/src/terms/sessions/` types prompts, mode changes and queue edits (with the redraw for a job drawn for another size), watches and answers menus, starts and attaches `claude agents` jobs, and starts a session in a new shared terminal. The holders piece was written first, with the keeper (`termkeep/`, sealed earlier) as given code; the sessions piece's writer got the finished holders piece, the keeper and `term/checklist.ts` as given code, and Claude Code's screens and files as data (`data/claude-code.md`, with copies of `test/fixtures/*-screens`). Each piece's tests start real holders over stand-in programs of their own.
2. **The connecting file is hand-written** against the pieces' own hosts: it hands them the hub, the store, the transcript reader's helpers, the Codex link, the debug log and the log, and exports every name its callers import. None of its 120 counted lines matches a line of the original.
3. **What had to stay was told as behaviour, each with a test:** the holder's protocol (the hello, the control role, `screen`, `paste`/`mode`/`unqueue` answered by id), the term view a session carries and its key order, Bypass only where Claude Code was started with it, the 409s and their words, the ticket (single use, one minute, the device's own), the relay's close codes and its scroll filter, the `hn` file's exit 97, and the log lines (`debug-scrub.ts` reads their quoted words, so each is still one call with literal words). The fixes recorded here are the sessions piece's "rules that were learned", each a named test: a job drawn for another size takes typing ("A job drawn for another size takes typing"), the dialog before the first prompt ("A dialog before the first prompt"), a session left `needs_you` after its dialog went, an approval answered in the terminal's own dialog closing ("Waiting for you with nothing to answer"), a handed-back ask's one `claude attach`, and never a drifted holder's menu.
4. **Changes went through the sealed folders** (`terms-sessions` CHANGE-1 and CHANGE-2), found by the whole suite and by reading the writer's notes against the callers. The first version refused to type into a `claude attach` holder that `attachDrifted` reads as showing another session, which the spec's own safety rule had asked for. But a job started with no name of its own titles that terminal "Claude Code", so it reads as drifted for good, and `prompt-suggestion-e2e.test.ts`, with the real Claude Code, was refused `waiting` on its first prompt. The callers already check and replace a drifted holder before typing, as before, so typing and the redraw check nothing; answering a menu still refuses one (a new guard, see 6). CHANGE-1 also brought back four things the first version had made stricter: the busy check reads the holder's own agent only; a start mode or argument the caller gives is passed as given, so a session can still start in Bypass, which a person picks each time with its confirm; a resumed session with no transcript Claude Code knows starts under its own id; and a provider given on a resume is a move even to the same one. CHANGE-2 took the drift check out of the redraw too, which CHANGE-1 had wrongly said to keep. A third, `terms-holders` CHANGE-1, changed only that piece's tests: one relayed a phone as soon as its stand-in's process was up and expected its first line in the snapshot, which failed once under the whole suite's load; they now wait for the line itself.
5. **The old tests ran unchanged and stay**, as the proof through the real routes: `claude-agents.test.ts`, `attach-redraw.test.ts`, `holder-exit`, `holder-move`, `holder-upgrade`, `term-scroll`, `term-widths`, `hn-cli`, `mode`, `normalize`, `usage-probe`, `model-confirm`, and with the real Claude Code against the fake provider `start-dialog-e2e`, `stale-ask-e2e`, `btw-e2e`, `prompt-suggestion-e2e` and the rest of the suite's e2e files. The pieces' own tests are in `daemon/test/terms/` (155: 42 for the holders, 31 for the window, 82 for the sessions); they differ from what their writers wrote only in import paths and in the path to the code their log tests read.
6. **Small differences, none a person sees in use.** The holders piece checks a holder's id before making a path from it, never reports one holder's end twice, answers waiting screens and requests at once when a control connection closes, stops a sign-in left from before a restart only when its pid isn't from before the boot, and treats a holder in a hidden folder as running no session. `answerMenu` presses nothing in a `claude attach` holder that has drifted since the menu was read. A scrolling list being answered must still be the same list (title and the option's label) at each look. The `.command` file on the Mac clears the screen with `printf` instead of `clear`, and an app's key is matched in any letter case. Claude Code's subcommands are written without repeats. A title from an empty prompt is "New session" (before, it was empty).
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's `terms.ts`): 64.2% before (336 of 523); after, 0.9% (11 of 1,184) across the connecting file and the three pieces. What matches is the `Typed` reasons list and `origin`'s two values (the contract), `bypassAllowed`'s first rule, `lastActivityAt: Date.now(),`, the `unreachable` answer, `{ termId: id, pid }`, the `--append-system-prompt` argument, and two `new Map<string, string>()` lines whose names happen to be the old ones (`lastTyped`, `started`), which the description never named.
8. **The sealed runs' logs** show every file each read or wrote inside its own folder and no `claude`, `/opt`, `curl` or `wget` command. Two runs listed their own home folder's names once (`ls -la .home`) without reading anything in it.
9. **Licence notice:** `terms.ts` sits where the original's file was, so `scripts/license-notices.sh` gave it the notice line. The pieces are new and have none.
10. **Not proven:** a real phone's terminal view and menu answers, a real Mac's windows (the window piece is tested through a stand-in host), a real `claude attach` on a job two clients share beyond what the e2e tests drive, and an unnamed job's dialogs, which are still not read ("Waiting for you with nothing to answer", 7).
## The session screen and its parts, written anew (2026-11-13)

The owner: "everything just do the rest". The rest of the chat's screen was still the original's in large part: the screen itself (`ui/session/SessionScreen.kt`, 48% of its code lines matching the fork point's), the switch to the other agent (93%), the agent's screen (74%), carrying on after a limit (81%), the quick prompts (83%), the chat's sheet and glyphs (79%), the files with a prompt (77%), the usage strip (20%) and the terminal screen's connecting file (54%, hand-written after reading the old screen). They're now eight pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `session-strip`, `session-cards`, `session-sheets`, `session-files`, `session-agent`, `terminal-host`, `session-box`, `session-screen`), copied in with only their `package` and `import` lines changed. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Eight pieces, by what they do.** `session-strip` is `sharedui`'s `UsageStrip.kt` (the strip, its facts and spoken sentence, the usage and git askers, the ring, the blocked mark, the sheet's Usage part, the small rules). `session-cards` is `AutoContinue.kt` (the resume line, the limit card) and a new `PromptCards.kt` (the blocked, paused, terminal-menu and waiting cards, moved out of `SessionScreen.kt` and made `internal`). `session-sheets` is `sharedui`'s `ChatSheet.kt` (the sheet, its action rows and the eleven line glyphs), `AgentSwitchSheet.kt` (the switch line and sheet) and `QuickPrompts.kt` (the saved prompts and their chips and editor). `session-files` is `sharedui`'s `AttachParts.kt`. `session-agent` is `AgentScreen.kt`. `terminal-host` is `ui/term/TerminalHost.kt`. `session-box` is a new `MessageBox.kt` (the message box: `Composer`, `rememberComposerField`, `ComposerLook`, `EnterGuard`, moved out of `SessionScreen.kt`). `session-screen` is what's left of `SessionScreen.kt`: the screen, its state and sends, the header, the bottom column, the sheets over it and `WaitingForMac`. The screen's writer was given the other pieces' finished signatures as host pieces. Every public name, signature and visibility callers use is as before (the cards went from `private` to `internal` when they moved), so no caller changed; the New session sheet still uses the box's three pieces by their names.
2. **The kit's allowance moved with the box.** `scripts/arch-check.py`'s `KIT_ALLOWED` let `session/SessionScreen.kt` have its one `BasicTextField` (the message box's `TextFieldState` field); the field is now in `session/MessageBox.kt`, so the line names that file, with the same count of 1 and the same reason. No other check changed.
3. **The pictures had to stay the same, so the descriptions fixed the look**: every size, colour, style, line limit, animation and order, and which host piece draws each part, with today's screenshots beside them; the writers had stand-ins of the host's pieces with the real names and parameters, dropped on the way in. Behaviour was given as tables of inputs and outputs and the words by their resource ids. The chat glyphs' drawings, which the pictures fix, were given as a table of points.
4. **The owner's decisions about this screen were contract**, each a rule in the screen's description with a test there by its name: nothing new on the chat screen (exactly the listed parts, no quick-prompt chips over the box and no changed-files row); Jump to latest above the working panel, not between it and the box, exactly 40 dp tall; Stop's height and the reply panel stay the panel's own, the screen only giving it the room above the box and the band's working words giving way to it; voice's Discard, Edit and Send it (the voice note and panel above the box, Edit handing the box over through its focus, a voice send the box's plain send); image paths in the chat tappable (the chat's own rows, handed the hub and session unchanged); pinch to zoom in the terminal (the page's own: the terminal's connecting file adds no gesture or touch handling over the web view and loads the engine's page as given); one side margin (the bottom column, the switch line and the waiting screen on `screenSides()`, the list's sides `Spacing.side`); `/logout` asking first.
5. **One change went through a sealed folder:** `session-screen` CHANGE-1. The first version kept a private map of the callbacks it handed out, for its tests to reach by reflection, and took "files in the box" from `canWait`, which the first stand-ins offered instead of `files`. The change took the test code out of the screen's file (the stand-ins now keep what they're handed) and made files `attach.files`.
6. **Small differences, none a person sees.** `ChatSheet` hands its arguments to the kit's `PopupSheet` (which hands them to the same window) instead of to that window directly. An unused private row of changed files and a few unused locals are gone. The `/logout` confirm is drawn after the screen rather than before it (it's a window of its own). The activity's word in the band is trimmed. With no input-method service the terminal's keyboard key does nothing at all (before, it still focused the page). These follow from the descriptions and were left.
7. **The tests.** Every older test ran unchanged and passes, with every baseline: from clean, `:app` 1,651 (SessionScreenTest, ChatMoreTest, AgentScreenTest, AgentEmptyTest, AgentSwitchSheetTest, SessionSheetTest, ChatTest, TopBarTest, UsageMeterTest, TermFramesTest, TermLinkTest, VoiceEditTest, ConsoleShotsTest and the rest) with `verifyRoborazziDebug` (no picture changed, none re-recorded), `:desktop` 2,204, `:shared` 900 on each target. `SecretsCheckOnSecretsTest` failed once on its 200 ms timing under load (202 ms) and passed alone, a known flake. The writers' tests (358: strip 55, cards 84, sheets 48, files 21, agent 25, terminal 28, box 22, screen 75) pass in their sealed folders on the stand-ins and stay there: unlike the chat's cards, these weren't brought into `:desktop`, since most of them drive the stand-ins' own test hooks (the stand-in hub's records, a usage answer, a lifecycle the test moves), and six of the eight pieces are the phone's.
8. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's files): `SessionScreen.kt` 48.3% before (227 of 470); after, 18.6% of the screen, the box and the cards together (94 of 505: the screen 58 of 304, the box 2 of 66, the cards 34 of 135). `AgentSwitchSheet.kt` 93.0% to 40.5% (51 of 126), `AgentScreen.kt` 73.7% to 25.0% (29 of 116), `AutoContinue.kt` 81.2% to 27.5% (28 of 102), `QuickPrompts.kt` 82.8% to 32.4% (22 of 68), `ChatSheet.kt` 78.9% to 16.2% (11 of 68), `AttachParts.kt` 77.3% to 14.8% (16 of 108, against the original `Attach.kt`), `UsageStrip.kt` 20.0% to 9.3% (21 of 225), `TerminalHost.kt` 53.5% to 16.7% (21 of 126, against the original `TerminalScreen.kt`). What matches is signatures, the state the descriptions gave with its starting values (`var loading by remember { mutableStateOf(true) }`), layout idioms the fixed look leaves one way to write (`Spacer(Modifier.height(16.dp))`), host calls with the arguments the pictures fix, and the decision tables' rows, a word by its id beside its condition (`st?.state == ProviderStatus.BAD_KEY -> stringResource(R.string.provider_key_line)`), which a table of cases leaves one way to write.
9. **The runs.** Every run's log shows each file it read or wrote under its own folder and no `claude`, `/opt`, `curl`, `wget` or real `/home` command. Flagged and looked at: model names (`claude-opus-5-5`) and the OpenRouter credits address written into test data; `javap` on the terminal job's own compiled stand-in, in its folder; and the box's writer listing the sandbox for a Compose library jar (`find /`) and reading that jar's API with `javap` in its own Gradle cache, to learn the text field's API. The sandbox holds only system files and the job's folder, so nothing of the original was reachable. The first strip run stopped on an expired sign-in and was run again.
10. **Licence notices:** the files that sit where the original's were keep their notice line, the one line besides `package` and `import` that differs from what the writers wrote; `PromptCards.kt`, `MessageBox.kt` and `AttachParts.kt` have none.
11. **Not proven:** a real phone at the owner's small text size, TalkBack on the moved cards and the box, a real keyboard pasting a picture into the box (Compose for desktop can't build the content receiver, so no sealed test drew the box with a paperclip), a real camera returning a photo after a restart, a real terminal page over a real holder, and a real switch to Codex.
## The hub, written anew (2026-11-13)

The owner: "everything just do the rest". The hub is the phone's and the desktop's live state for one server and the one interface every screen uses: `data/LiveHub.kt` (connecting and the socket, the snapshot and the server's messages, sessions, approvals, the chats and this device's prompts in them, every request, the caches) and `data/Hub.kt` (the interface and its small types). 62% of `LiveHub.kt`'s code lines and 48% of `Hub.kt`'s still matched the original's. It's now nine files from five pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `hub-link`, `hub-state`, `hub-chat`, `hub-calls`, `hub-assembly`), copied in with only their `package` and `import` lines changed. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Five pieces, by what each does.** `hub-link`: `Hub.kt` (the interface, as it was), `HubLink.kt` (the route, the snapshot, the socket, trying again, the device certificate), `HubFailures.kt` (a failed request in words; a 401 unpairs) and `LinkWords.kt` (`linkProblemText`, `problemText`). `hub-state`: `HubState.kt` (the server's state as last heard: the session list, approvals, the usage meters, the account, and the banners and notifications that follow) and `HubMessages.kt` (`HubMessage.read`, `removedEvent`). `hub-chat`: `HubChat.kt` (each session's transcript, its paging and agents, and this device's prompts: sending, the copies drawn until the server's own arrives, the queue, held prompts, the offline queue, changing or taking back a waiting message; `sameSentText`, `withoutEvents`). `hub-calls`: `HubCalls.kt` (every other request, what it changes, how its failure reads, the three caches, the approvals' answers). `hub-assembly`: `LiveHub.kt`, which makes the parts, connects them and routes the server's messages; it overrides every member of `Hub`. Each piece was given the finished pieces before it as code to use (link, then state, then the chat and the actions, then the assembly), so each has one clear interface to the rest.
2. **No caller changed.** `LiveHub`'s constructor and public members, `Hub` and its types keep their names and signatures. The top-level helpers that were in `LiveHub.kt` moved to the piece they belong to, in the same package.
3. **The host the sandbox saw.** One set of stand-ins for the app's own types, written here and shared by the five jobs, and the pieces already written anew as real code (`Protocol.kt`, `Items.kt`, `SlashCommands.kt`, `RouteChoice.kt`, `LanRoute.kt`). To be sure the stand-ins declared everything the hub uses, the original two files were compiled against them in a scratch folder outside every job (never inside one). The first stand-ins had a few shapes of their own (fewer `Platform` members, a debug log a test could read, a `FileRefused` with other fields, a device-certificate store that didn't touch storage), so the pieces' code compiled in the app at once but some of their tests didn't. The stand-ins were made the host's exact shapes and behaviour, and the tests followed through changes: `hub-link` CHANGE-1 to 5, `hub-state` CHANGE-1 and 2, `hub-calls` CHANGE-1 (only what Android's `org.json` has) and CHANGE-2 (a setting taken out goes as JSON null: the hub's own `SettingsCallsTest` caught Change 1 sending the text `"null"`), `hub-assembly` CHANGE-1 (assert with the host's readers, not the stand-ins'). One more run finished `hub-assembly` after its first was cut off by a lapsed login. Every run's log shows each file it read or wrote under its own folder and no `claude` program run.
4. **The old tests ran unchanged and pass:** the hub's own against `FakeDaemon` on the desktop JVM and on Robolectric (`ConnectTest`, `ReconnectTest`, `ErrorsTest`, `SocketEventsTest`, `ActionsTest`, `SessionRoutesTest`, `SettingsCallsTest`, `CodexActionsTest`, `AgentsLiveTest`, `MutualTlsTest`, `PairTest`, `MultiServerTest`, `MacOnlyTest`, `ServerUpdateNoticeTest`, `DebugLogHubTest`, `NotifyActionsTest`, `CoreServersTest`, `WidgetSyncTest` and the rest), `ContractTest`, `EventRemovedTest`, `SentTextTest`, and every screen test and picture. One of them changed (item 8).
5. **The pieces' own tests,** 579 in `:shared`'s `commonTest` (run on the desktop JVM and on Android's host test): `HubInterfaceTest`, `LinkWordsTest`, `HubFailuresTest` and `HubLink*Test` (75), `State*Test` (142), `Chat*Test` (153), `Calls*Test` (140), `LiveHub*Test` (69).
6. **Differences on purpose.**
   - A second `device_cert_required` over the local route now does hold Local back for its minute: the router is told the route failed before it is held. In the old order the router's failure bookkeeping reset the hold at once, and the next round chose Local again (`HubLinkCertTest`).
   - A socket refused with 401 `device_cert_required` goes the certificate's way, as a refused snapshot does, rather than unpairing.
   - A pairing with no device id never waits for a certificate it can't ask for (before, a refusal over Local left the link waiting for good).
   - Unpaired is final: a failure that comes after it changes nothing. From then on no new request is started for that server; one already on its way may land, and its answer changes nothing.
   - A blank activity, last text or summary counts as none on a card, so the card says its default words rather than nothing.
7. **Smaller differences, none a person sees.** The session list keeps the same list when nothing in it changed. Saving or removing a provider rebuilds the session list at once (before, its next message did). A session's "finished" or "waiting" notice waits once per session (a newer change replaces the wait; the notices are the same). `pause()` twice writes one line, and `start()` twice is once. A send-later time that isn't JSON fails on the device without a request. A server event with no command of its own is read as typed when matching it to this device's prompt.
8. **`ErrorsTest.a401OnTheSnapshotUnpairsAndNothingIsTriedAgain`** failed once under load ("no request after unpairing expected:<2> but was:<4>"). It didn't fail here in 200 runs (40 one after another, 160 eight at a time in one JVM, with a sealed run going). The test now counts only once no request has come for 300 ms (anything already on its way lands first; the hub's timers don't move until the test advances them, so nothing new starts meanwhile), and it also checks that the connection log shows no new attempt after unpairing; it now also tries the network changing and the screen coming on. Which it was is not proven: no path in the old code was found that starts a request after unpairing, and the `hub-link` writer saw two extra requests once in its own tests and traced them to OkHttp retrying a call that a mock server's shutdown had cut off, into the next test's server on the same port, which would fit here too.
9. **How alike, measured as before** (lines over 25 characters, against the fork point's `LiveHub.kt` and `Hub.kt`): 911 of 1502 (60.7%) before; after, 165 of 1990 (8.3%): `Hub.kt` 58 of 164 (its signatures, which the contract fixes), `LiveHub.kt` 2 of 203, `HubLink.kt` 25 of 240, `HubState.kt` 25 of 390, `HubChat.kt` 32 of 537, `HubCalls.kt` 22 of 360, `HubMessages.kt`, `HubFailures.kt` and `LinkWords.kt` 1 of 96. What still matches is signatures, the routes and their bodies, the session's fields copied one to one, the state words (`"needs_you" -> Phase.NeedsYou`), and commonplaces (`} catch (e: CancellationException) {`). Two helpers in `HubChat.kt` came out with the original's names (`sendNow`, `delivered`): the description's own words, "sending now" and "delivered", named them.
10. **`scripts/arch-check.py`** lists `referentialEqualityPolicy` as state: the chat's per-session state tells a change by identity, so a new list equal to the last one still redraws.
11. **Licence notices:** `Hub.kt` and `LiveHub.kt` sit where the original's files were, so `scripts/license-notices.sh` gave them the notice line. The other seven are new.
12. **Not proven:** a real phone and a real server; a real device certificate request from a phone's key store (the hub's `MutualTlsTest` covers the request and the handshake on the JVM); a screen redrawing (the pieces' tests check the identity rules screens rely on, not a composition).

## The daemon's sessions, approvals and usage, written anew (2026-11-13)

The owner is replacing the code that came with the original piece by piece ("everything just do the rest"). `daemon/src/hub.ts`, the daemon's picture of every session (the records and the view sent to clients, the events and their broadcasts, approvals, the `claude agents` list, the usage meter), was 2,168 lines, and 470 of its 828 counted code lines (56.8%) still matched a line of the original. It's now five pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `dhub-records`, `dhub-transcripts`, `dhub-approvals`, `dhub-registry`, `dhub-usage`; `hub-*` there are the phone's hub), copied into `daemon/src/hub/` with only their `import` lines changed, their tests into `daemon/test/hub/` with only import paths changed and, in the two tests that read their own piece's source for its debug calls, the path to it. `hub.ts` is the connecting file under the same names, so no caller changed. A change to any piece is a `CHANGE-n.md` there, never an edit here.

1. **Five pieces, by what they own.** `records/` holds the records and the clients: creating and changing a record, the view clients get (and only its fields), `broadcast` and its taps, the turn's clock (`turn`, `turnStartedAt`), the model and effort from their several sources, why Claude can't reply (`blocked`), and `questionText`. `transcripts/` reads transcripts into a record's parse, puts, emits and drops events, publishes and empties the queue, matches a queued prompt to the phone send it came from, follows a command's live output, and finds History. `approvals/` opens and closes approvals, keeps what's allowed for the rest of a session, hands Claude Code's asks back to its own dialog after 10 minutes with the one notice, and writes the opened and closed log lines. `registry/` reads Claude Code's process registry and takes the `claude agents` list, keeps each session's job, and does removal, replacement, restarts and the main agent's own turn. `usage/` merges the usage readings. Each reaches the others only through its host, so each was written and tested alone against a stand-in; the transcripts piece was given the sealed transcript reader (`normalize/`) and the records piece `question-words.ts`, as finished code for its tests.
2. **`hub.ts` is the connecting file**, written by hand against the pieces' own hosts: it opens the five, hands each the daemon's functions and the other pieces, and exports every name callers import. Every export is a function declaration, so a module that reaches the hub through an import cycle (`agents.ts`, `account.ts`, `hooks.ts` and others import it while it imports them) can hold on to a name before this file has run, as it could the old file's functions. The pieces' debug lines reach `dbg` through one function with each call's words fixed, as `debug-log.test.ts` reads them. It narrows a few types the pieces pass through (`Session`'s `term`, `menu`, `blocked`, `queue`, `held`, `todo`; `Usage.rate`; `HANDED_BACK` as plain strings) back to the daemon's own, and turns a switch link's nulls into absent fields.
3. **The fixes recorded here that live in the hub are each a stated rule with a named test in its piece:** a permission dialog on screen keeps a session `needs_you` ("Waiting for you with nothing to answer"; records rule 1, registry rule 3); `questionText` from Claude's last words, never while an approval or a dialog waits and never for a sign-in (records rule 2); an approval whose dialog was seen on the shared terminal and then missing for two looks closes as `dialog_closed` (approvals rule 1); a job blocked on a dialog before its first prompt is read from its state file and needs you with no question while a `claude attach` terminal shows it ("A dialog before the first prompt"; registry rule 1); a job stopped on the sign-in waits for nothing once the account is signed in again, and needs you while it's signed out ("When the Claude sign-in ends"; registry rule 2). The rest of each description's rules are the old behaviour told as tables of inputs and outputs: the view's fields, the turn's clock, the usage table, the close table and log lines of approvals, the poll's states.
4. **The old tests ran first, unchanged, through the real routes and the real hub**, and stay as the proof: the whole daemon suite, 3,915 tests with the pieces' 439 (records 92, transcripts 76, approvals 75, registry 73, usage 123), the real-Claude-Code e2e files included. The first run found two things: the connecting file's debug pass-through (fixed in the connecting file) and a job removed from Home and then resumed staying off Home (`claude-agents.test.ts`), which went through `dhub-registry` CHANGE-1: a listed job with no `pid` was passed to the mark check as `null`, which equals a removal mark's `null`. One test failed once on the final run and passed three times alone: `agent-update.test.ts`, "the notice says an update is running while it runs", a 0.4-second update script under the suite's load, which touches nothing of the hub.
5. **One change found by reading the notes against the callers** (`dhub-transcripts` CHANGE-1): a step of reading that found nothing appended did all the after-step work, every poll, so a rename from the phone (which sets the title at once and types `/rename`) would have flickered back to the old title until Claude Code wrote its own line; and `toolRunning` read a transcript nobody had read yet. Both are back to what they did: nothing new read, nothing done.
6. **Small differences, none a person sees.** A record's view is made field by field from the protocol's `Session`, so nothing private (its transcript path, parse, pid) can reach a client even by mistake. The debug log also says `session removed` when a record is dropped (a forgotten session, a rewind's replacement), with `replacedBy`. An approval closed while others of its session still wait sends the session again (its `pendingApprovalIds` changed); one whose hook was already closed when it opened closes at once (`hung_up`). A queue change counts as activity in the poll. History skips a transcript that is a link (Claude Code writes files). A registry entry needs a whole-number pid, and a job id with a slash or `..` is never made into a path. A command's output watch doesn't keep the process alive, takes the earliest-born of several output files, opens it without following links and decodes characters split across reads. A transcript line the reader throws on is skipped and the rest read.
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports aside, against the fork point's `hub.ts`): 56.8% before (470 of 828); after, 2.9% for the pieces (42 of 1,447) and 13.6% for the connecting file (45 of 331), 4.9% together (87 of 1,778). What matches in the connecting file is the exported functions' signatures, which callers fix. In the pieces: the wire's types and words (`SessionState`, `origin`, `endedBy`, the approval's `kind`, `ModelWindow`, `AWAY_MESSAGE`), a new record's defaults (`providerId … 'anthropic'`, `permissionMode … 'default'`), `setState`'s activity rules, two lines of the status line's model rule that the description told as a rule and that have one natural way to be written, and commonplaces (`const st = ensureParsed(r)` four times, `let fd: number | null = null`, `const live = new Set<string>()`).
8. **The sealed runs' logs** (seven runs: five first runs and two changes) show every file each read or wrote inside its own folder and no `claude`, `/opt`, `curl`, `wget` or real `/home` command. Three runs listed their own home folder's names once (`ls -la .home`) without reading anything in it.
9. **Licence notice:** `hub.ts` sits where the original's file was, so `scripts/license-notices.sh` gave it the notice line. The pieces are new and have none.
10. **Not proven:** a real phone through the new hub beyond the routes' and contract tests (no fixture moved), a real `claude agents` job's registry entry and state file beyond the recorded shapes the tests write, the output watch on a Mac (its folder is the Mac's `/private/tmp`, as before), and the Android and desktop suites, which weren't run: nothing under `android/` or `protocol/` changed.

## The model's name, and a row's long value (owner, 2026-11-13)

The owner sent a screenshot of the session sheet's Overview: the model read "`Fable 5.2` and saved as your default for new sessions" (backticks and all) and the row's title "Model" was squeezed into a column of single letters; then: "letters squish".

1. **The name.** Claude Code 2.1.32x writes `Set model to \`Fable 5.2\` and saved as your default for new sessions`; the reader took the whole rest of the line. It now takes a name quoted in backticks or `**`, drops an unquoted "and saved as your default…" clause, and reads older lines as before (nebrio-clean `normalize-server` CHANGE-4, 9 new tests).
2. **The row.** A title keeps at least its longest word and 30% of the room; an end value gets at most 55% and wraps onto more lines, the row growing; one-line rows look as before (no picture changed). Every row drawn this way gets it (nebrio-clean `console-kit` CHANGE-14, `ConsoleEndTest`).
3. The console-kit run read one of its own saved outputs under the sandbox's `/home/sealed/.claude` (nothing of the original was reachable); its prompts now forbid that, as the newer jobs' do.
## The daemon's helpers, the machine, the local-network listener and the checklist, written anew (2026-11-13)

The owner is replacing the code that came with the original piece by piece ("everything just do the rest"). Seven small daemon files were still mostly the original's code lines: `util.ts` (74%), `platform.ts` (94%), `services.ts` (95%), `lan.ts` (79%), `tls.ts` (98%), `qa.ts` (100%) and `qa-checklist.ts` (65%). They're now four pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `daemon-platform`, `daemon-util`, `daemon-lan`, `daemon-qa`), copied in with only their `import` lines changed. Every exported name, signature and file path is as before, so no caller changed and there is no connecting file. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Four pieces, by subject, one after another.** `daemon-platform`: `platform.ts` (where state and logs live, the Linux reasons, where programs are looked for, the shell file, public addresses, containers, cloud VMs, WSL) and `services.ts` (the status-line usage reading, projects, `sendFile`, previews). `daemon-util` was given the finished `platform.ts` as code to use: `util.ts` (the folders and ports, the everyday log and its rolling, atomic state files, the small helpers, finding Claude Code and its version, the time zone). `daemon-lan` was given the finished `platform.ts` too: `lan.ts` with `lan-address.ts` and `lan-limits.ts` (the listener on 47323, who may connect, which device a connection is, the addresses, the pairing limits) and `tls.ts` with `tls-der.ts` (the server certificate, the device CA, device certificates). `daemon-qa`: `qa.ts` with `qa-page.ts` (the results, the screenshots, the page) and `qa-checklist.ts`. The other modules these import (the store, the hub, files, the debug log…) were stand-ins with the real names and signatures in each job's `work/host/`, dropped on the way in: the copy only turned `./host/x.ts` into `./x.ts`.
2. **The security rules of the listener were stated as behaviour, each a named test over real TLS on loopback** (65 tests in `daemon-lan`): no plain listener and no second port; non-private sources dropped at accept before any TLS; the per-source and total caps; the handshake, headers, keep-alive and request clocks (a raw peer, a silent one, trickled headers getting 408, a slow body still answered); TLS 1.2 at least; a client certificate asked for and checked against the device CA alone, a connection without one still completing; a device only when the certificate passed that check, is the device's current one, names that device and the device still exists, looked up again on every request, so a forgotten or replaced certificate is cut off on an open keep-alive connection; the server identity's four files made once with their modes and kept; a device certificate only from a sound EC P-256 request naming the device, client authentication only, two years, nothing left behind; nothing secret in a log line; the pairing tries per source; `HYPERNOVA_ADVERTISE` only from the environment and only private.
3. **Wire-compatible with the phone.** The old tests ran unchanged and pass: `lan.test.ts` (the phone played by Node's client with the pin and a device certificate, through the real routes), `lan-advertise.test.ts`, `wsl.test.ts`, `pair.test.ts`, `contract.test.ts` (no fixture moved). Two more checks by hand, with throwaway homes: a certificate request built byte for byte the way the phone's `DeviceCert.kt` builds it (UTF8String name, empty attributes, SHA-256 with ECDSA) is signed and verifies against the CA; and a `tls/` folder made the old way with `openssl` keeps its fingerprint (so paired phones keep their pin) and its CA signs new certificates.
4. **The copies.** The copy script was first shown to reproduce an existing sealed copy (`dhub-records`' tests): seven of eight files byte for byte, the eighth differing only in the source-path line the hub's section names. After copying, every file differs from its sealed source only in `import` lines and, where it sits on an original file, the licence notice. Three test files were brought in and differ also in one path line each, to find the code from their new place: `test/platform/platform.test.ts` (the line listing the two sources its "no Mac in an error" check reads) and `test/util/helpers.ts` (the folder the module is in). The other pieces' tests drive the stand-ins' test controls, so they stay in their sealed folders, where they pass (services 58 with platform, lan 65, qa 37).
5. **The tests.** The whole daemon suite ran with the new code (see 12). The pieces' own tests now in the repo: `test/platform/platform.test.ts` (16 named tests) and `test/util/` (49, each importing `util.ts` only in a child process with a throwaway home, a fake `claude` and a `PATH` of its own).
6. **The checklist's words are new.** `qa-checklist.ts` was the original's prose for most items. The items written here after the fork point (the Mac section, `ph-always-scope`, `ph-allow-several`, `ph-question-steps`, the six `as-*`) were given word for word. For every other item the description gave only what it checks, as facts with the app's own screen names and on-screen words, and the writer wrote the title and steps in its own words; the ids, the order and what each checks are the same, so results already saved stay attached to their checks. The section titles are new too (sentence case, `daemon-qa` CHANGE-1, after the first run wrote them in title case). The page's words are the same, except that "Everything saves on your Mac" now names the machine ("server" on Linux).
7. **Differences on purpose, each narrowing what's done.**
   - `tls.ts` no longer runs `openssl`: keys come from Node's crypto and certificates are built and signed in the daemon, each read back with Node's own `X509Certificate` before use. The certificates have the same names, extensions, curve and lifetimes. Request parsing is strict DER. A server certificate that doesn't match its key, or a CA file that isn't a CA, gives no listener rather than being replaced (replacing it would unpair every phone).
   - A device certificate past its dates is refused on a connection that was opened while it was good. TLS session resumption is off, so every connection is checked anew.
   - Turning the local network off (or stopping the listener) also closes the WebSockets it accepted; before, an open feed or terminal over it stayed open. A listener that fails after binding also says `lan: null` to clients.
   - `lanInfo()` is `null` until the port is bound (before, it could briefly report port 0).
   - The listener keeps its own clocks for the handshake, headers, keep-alive and request limits instead of relying on Node's server timers.
   - Previews: a port given as a string is refused; the secret-file check also looks at the name asked for; a served file is opened without following a link swapped in after the check; anything but a regular file or a folder is a 404; the preview's cookie is added to a dev server's own `set-cookie` (before, it replaced it, so a dev server's cookie was lost).
   - The checklist: a status other than Works, Problem, Skip or none is ignored; item ids like `__proto__` are plain keys; an observation's text is capped like a note; a screenshot name starting with `.` or naming anything but a regular file is refused; "left" counts only checklist items (before, results for other ids could make it go below zero); the page shows "not saved" when a save fails, and sends no referrer to the font host.
   - `util.ts`: an atomic write's temporary file is hidden, synced and removed when the write fails; a log part JSON can't write is written as text instead of lost; `safeEqual` never throws.
8. **Smaller differences, none a person sees.** A status-line window with no reset time reads its reset as 0 (it was `NaN`). The Linux and WSL reasons are frozen objects. An empty `CLAUDE_BIN` counts as unset. The time zone a process started with is read once.
9. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports aside, against the fork point's same file): `util.ts` 74.0% before (71 of 96), 15.8% after (22 of 139); `platform.ts` 93.5% (101 of 108) to 21.7% (34 of 157); `services.ts` 95.3% (101 of 106) to 7.1% (15 of 211); `lan.ts` 79.1% (117 of 148) to 10.0% across its three files (29 of 290); `tls.ts` 98.4% (60 of 61) to 5.1% across its two (13 of 255); `qa.ts` 100% (97 of 97) to 2.2% across its two (7 of 313); `qa-checklist.ts` 65.0% (52 of 80) to 0% (0 of 161). What still matches: exported signatures and types, the constants and words the contract fixes (the Linux reasons, the log lines, the page's title and heading), short rules the descriptions stated and that have one natural way to be written (`if (env.HYPERNOVA_CONTAINER === '1') return true`, `return uid === 0 && env.IS_SANDBOX !== '1'`), and commonplaces (`const id = serverIdentity()`, `return JSON.parse(readFileSync(path, 'utf8')) as T`, the log file's create-and-chmod). One line in `tls.ts` (`const der = Buffer.from(String(csrBase64 ?? ''), 'base64')`) matches because the description quoted the decoding it fixed.
10. **The sealed runs' logs** (five runs: four first runs and the checklist's change) show every file each read or wrote inside its own folder and no command that runs `claude`, `curl` or `wget` or reads a real `/home` or `/home/sealed/.claude`. The `daemon-util` writer checked once whether `/opt/claude` and two system paths exist (`test -e`), without running anything, to know which of its tests to skip.
11. **Licence notices:** `util.ts`, `platform.ts`, `services.ts`, `lan.ts`, `tls.ts`, `qa.ts` and `qa-checklist.ts` sit where the original's files were, so `scripts/license-notices.sh` gave them the notice line (`qa.ts` and `qa-checklist.ts` hadn't had one). `lan-address.ts`, `lan-limits.ts`, `tls-der.ts` and `qa-page.ts` are new.
12. **Checks:** `scripts/arch-check.py`, `license-notices.sh --check`, `tsc`, and the whole daemon suite: 3,980 tests, 3,979 passed and 1 skipped (a `test/util/` time-zone case that only applies where `/etc/localtime` names no zone), with the real-Claude-Code e2e files. An earlier whole run under the machine's load had 16 failures in seven files (`termkeep/keeper`, `termkeep/typing`, `account/expiry`, `queue-edit-e2e`, `rewind-follow-e2e`, `mcp-session-e2e`, `monitors-e2e`); each passed run alone, and the final run had none. Not run: the Android and desktop suites, as nothing under `android/` or `protocol/` changed and their hub tests talk to `FakeDaemon`, not the daemon.
13. **Not proven:** a real phone over the new listener (the phone's side is played by Node's TLS client and by the byte-for-byte request above; Android's own TLS stack never met it), a Mac (`scutil`, the Mac's folders, LibreSSL no longer matters), WSL, the checklist page in a real browser (its tests compile its script and run its path and save helpers in `node:vm`; the browser here couldn't reach a loopback server), and the new checklist wording as the owner reads it.
## The data types, the API client, pairing and the connection log, written anew (2026-11-13)

The owner: "everything just do the rest". Eight of the phone's and desktop's data files were still 56 to 92% the original's code lines: the data types every screen passes around (`data/Models.kt`), the REST and WebSocket client (`Api.kt`), the model picker's rules (`ModelCatalog.kt`), other providers and Codex (`Providers.kt`, `Codex.kt`), pairing (`Pairing.kt`), the device certificate (`DeviceCert.kt`) and the connection log (`ConnLog.kt`). They're now three pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `data-models`, `data-api`, `data-pairing`), copied in with only their `package` and `import` lines changed. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Three pieces, by subject, one after another.** `data-models` is `Models.kt`: every type, constructor parameter order, default and `@Immutable` is contract (the protocol reader, the hub, the chat's rows and many screens construct them positionally), so the description gave the declarations exactly and the rules (`busy`, `goesOn`, `activeBlock`, `episode`, `healthyOther`, …) as tables. `data-api` is `Api.kt`, `ModelCatalog.kt`, `Providers.kt` and `Codex.kt`; its writer had the finished `Models.kt` as given code. `data-pairing` is `Pairing.kt`, `DeviceCert.kt` and `ConnLog.kt`; its writer had the finished `Api.kt` and the rest as given code. Every public name and signature is as before, so no caller changed and no glue was written by hand.
2. **The host the sandbox saw.** Stand-ins of the host's other types written here for each job (declarations with simple bodies), and real host code where its behaviour mattered: `Protocol.kt`, `SlashCommands.kt`, `RouteChoice.kt`, `ModelNames.kt`, `Fuzzy.kt`, `ModelWeeks.kt`, `DebugScrub.kt`, `Str.kt`, `ServerUpdate.kt`, `ServerDebug.kt`, the part of `files/Download.kt` the download uses, and for the pairing job `LanRoute.kt`, `Seams.kt` and `Servers.kt`. Several of those use the new code (`Protocol.kt` reads through `ProviderWire`, `CodexWire`, `AgentKind`; `LanRoute.kt` uses `Pairing`, `DeviceIdentity`, `DeviceCertStore`, `ConnLog`; `RouteChoice.kt` uses `ConnResult`), so the sandbox's compile already held the new files to the contract. To be sure the stand-ins declared everything, the original files were compiled against each host in a scratch folder outside every job, never inside one. Every run's log shows each file it read or wrote under its own folder and no `claude`, `/opt`, `curl`, `wget` or real `/home` command.
3. **The security rules of pairing and the device certificate, each proven by name** in `DataPairingSecurity*Test` (35 tests, real TLS on loopback with throwaway certificates): `Pairing` and `PairLink` print only the server's name; the code is named to the debug log's scrubber before it travels, and the one log line holds the base URL and whether a listener was named; the code goes only in `POST /v1/pair`'s body, only to the link's listener addresses through a client pinned to its fingerprint or to its base URL on a route of its own, never through `ActiveRoutes`; the old link domain is never an address; a listener counts only with a 64-hex fingerprint; pairing over the listener presents no certificate; a refusal from the listener is final; a silent listener that is the base URL isn't tried twice; `pinnedAt` is set only over the pinned listener and never stored; names are one line, without control or format characters, 60 characters at most; the device's private key stays behind `DeviceKeys` (only the certificates and the fingerprint are stored, per server); only a certificate for the current key is presented, and a malformed answer changes nothing; the key manager presents its own chain, only as a client; nothing secret reaches the connection log, the developer log or its file. The keystore itself was already behind `DeviceKeys` (`Seams.kt`), so nothing Android-only went into the sandbox.
4. **Two changes went through the sealed folders.** `data-api` CHANGE-1: the whole suite's `HubLinkSnapshotFailureTest` expected the connection log's line `failed: Server, HTTP 200, bad_json`; the first version gave its `bad_json` failure the JSON parser's exception as a cause, which the hub writes into that line. Now the fixed-code failures (`empty_body`, `bad_json`, `too_large`, `range`, `bad_range`) carry no cause, with a test. `data-pairing` CHANGE-1: four of its tests called `JSONObject.keySet()`, which Android's `org.json` lacks, so `:shared`'s Android host test didn't compile; they now collect `keys()`, checking the same keys.
5. **The old tests ran unchanged and stay:** `ModelCatalogTest`, `ProvidersTest`, `CodexTest`, `PairLinksTest`, `CsrTest`, `ConnLogTest`, `SessionBusyTest`, `DeviceCertStoreTest`, `PairTest`, `PairingTest`, `MutualTlsTest`, `DebugNetTest`, `ContractTest`, the hub's tests and every screen test and picture. The writers' tests (295: `DataTypes*Test` 48, `DataApi*Test` 115, `DataPairing*Test` 132) are in `:shared`'s `commonTest`, so they run on the desktop JVM and on Android's host test. From clean: `:app` 1,651 with every baseline (no picture changed), `:desktop` 2,204, `:shared` 1,774 on each target. `SecretsCheckOnSecretsTest` failed once on its 200 ms timing under load and passed alone. `MutualTlsTest` (on the known-flakes list) failed three times while the machine's load was 35 to 50, twice in the whole suite and once in four runs alone, on two of its tests, each time with a refused handshake recorded on the listener; the old code passed it six times in a row at a load of about 45, and the new code then passed it 18 times in a row at a load of 8 to 30. Whether the new code makes it flakier under heavy load is not proven either way.
6. **Differences on purpose, all narrowing what's accepted:** a link whose `u` names the old link domain is refused too, not only a web link on it; a web link's `u` counts only when it starts with `http://` or `https://`; a bracketed IPv6 host in a web link is read whole (before, its name fell back to `[fd00`); the answer's token is also named to the debug log's scrubber; entries read back from an older connection log file are scrubbed again; a repeated listener address is sent the code once.
7. **Smaller differences, none a person sees in use.** A device certificate answer that doesn't parse fails as `ApiException(Server, 200, "bad_cert")` instead of the parser's own exception (the hub logs its message and holds the local route back, as before); certificates are stored as plain base64 of their DER, which reads back the same; a stored empty base URL or token reads as no pairing; a name's non-breaking or Unicode spaces count as spaces; a control character in a log entry becomes a space; `ConnLog.clear()` also redraws; entries logged before `init` reach the file once it's read; a download's error body is read up to 1 MiB; dollars and per-token prices round through the decimal form, which gave the same text as before on two million random amounts; a few overflowing extremes (`plainShells`, `autoDenyIn`, `lengthMin`) are clamped.
8. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's same files): 635 of 827 (76.8%) before; after, 283 of 1,048 (27.0%), and 164 of 844 (19.4%) without `Models.kt`. `Models.kt` 76.1% to 58.3% (119 of 204): nearly all its matches are the contract's declarations (`val cwd: String? = null,`, the constants, the enums), plus one rule line (`healthyOther`'s built-in-or-key test). `Api.kt` 81.8% to 18.8% (28 of 149: the signatures, the fixed timeouts, `invokeOnCancellation`/`enqueue` idioms); `ModelCatalog.kt` 80.2% to 28.1% (32 of 114: signatures and the five built-in models the contract fixes); `Providers.kt` 55.6% to 16.2% (18 of 111); `Codex.kt` 92.2% to 52.8% (28 of 53: the declarations, constants and field reads with the named helpers); `Pairing.kt` 69.6% to 10.0% (21 of 209); `DeviceCert.kt` 84.1% to 19.8% (17 of 86: signatures, the DER encoders the standard leaves one way to write); `ConnLog.kt` 86.5% to 16.4% (20 of 122: signatures, the route names and the time format the log's format fixes).
9. **Licence notices:** all eight files sit where the original's were and keep the notice line, the one line besides `package` and `import` that differs from what the writers wrote. The tests are new and have none.
10. **Not proven:** a real phone's keystore and TLS stack pairing over a real network (every handshake here is the JVM's), a real Android `Uri` handing over a pairing link, an older device's stored pairing and connection log read back on a phone (the tests write the same keys and lines themselves), and what the debug log writes (the sandbox's `DebugLog` was a stand-in).

## Home and New session, written anew (2026-11-14)

The owner is replacing the code that came with the original piece by piece ("everything just do the rest"). Home (`ui/home/HomeScreen.kt`: the list, its groups, the cards, the top bar, the filter, sort and search, the notices above the cards) and New session (the phone's `NewSessionSheet.kt` and `NewSessionPickers.kt`, `sharedui`'s `ModelPicker.kt`, the desktop's `NewSessionPane.kt`) still matched the original's code lines from 24% to 77%. They're now six pieces written in the sealed sandbox from descriptions that said nothing there may run `/opt/claude` (nebrio-clean `home-cards`, `home-notices`, `home-screen`, `session-pickers`, `session-sheet`, `session-pane`), copied in with only their `package` and `import` lines changed. Every run's log shows each file it read or wrote under its own folder (one exception, below) and no `claude`, `/opt`, `curl` or `wget` command.

1. **Six pieces, by job.** `HomeCards.kt` (the card, the group heading, the older state chip), `HomeGroups.kt` (the groups and the card's model name, plain Kotlin) and `HomeWords.kt` (`modeLabel`, `ago`); `HomeNotices.kt` and `HomeNoticeRules.kt` (offline, account, sign-in, provider, deleted provider, gone prompt, empty); `HomeScreen.kt` and `HomeTopBar.kt` (the screen, the list's wiring, the bar, the usage pop-up's body); `NewSessionPickers.kt` with `ModelPicker.kt`; `NewSessionSheet.kt`, written given the pickers finished; `NewSessionPane.kt`. Home's two later jobs were given the earlier ones' contracts as stand-ins. Each writer had the console kit's sealed files read-only and stand-ins of the host's types, Android's calls and the words (`R` with the app's English text, `Str` for shared code, `Ui` for the desktop), dropped on the way in. Every public and internal name callers use kept its signature, so no caller changed; `HomeScreen.kt`'s private parts moved to the new files under the pieces' own names.
2. **The owner's decisions about Home and New session are contract, each with a test in its piece:** every card one height unless it has Deny and Allow (two fixed lines of activity, the title and the last line one line each); a tap on any card opens its chat; Deny and Allow stay on a tool's ask; a long press opens the session's menu (mode, model and effort live there); `Opus 5.5 / high` always, the age and the mode's glyph at the end, the server at the top right; a group folds from its heading with its count at the end; the server key's hold steps once, with no hold for one server; a login-expiry notice per server; the bar on one line from 378 dp; the mark back to Sessions at the top. New session: prompt first, the draft kept, closing while it starts, only an agent that's set up, never Bypass by default, Default sends no model, voice in the prompt's `BasicTextField` (still on the kit's allowlist), a held Start starts it later.
3. **The old tests ran first, unchanged, and pass,** with every picture the same: 1,651 phone tests with Roborazzi's checks, 900 on each of `:shared`'s targets and 1,992 on `:desktop`, from clean. `SecretsCheckOnSecretsTest` failed once on timing under load (a known flake) and passed alone. The pieces' own tests (449: cards 33, notices 94, screen 63, pickers 86, sheet 78, pane 93) ran in their sandboxes on Compose for desktop against the stand-ins and stay there as the writers' proof: the phone's are Robolectric tests, which a sandbox test can't become by changing only imports, and some share names with the phone's own tests.
4. **Seven changes went through the sealed folders.** `home-cards` CHANGE-1: the two-line slot converts twice a line's height from sp once (Android's conversion isn't proportional at large text sizes; only `home_filter_top_bar_large_font` differed), and the "Allowing…" words are `HText`. `home-screen` CHANGE-1: the login-expiry clock is read on every composition (`LoginExpiryScreensTest.swipedAwayItStaysAwayUntilTheNextDay`). `session-pickers` and `session-pane` CHANGE-1: their descriptions had named some working values with the original's own names (the search words, an offer, naming, the projects folder, a jump, searchable, runs); the changes restated those parts as tables and asked for a design of their own, and none of those names is left. `home-screen` CHANGE-2, `session-sheet` CHANGE-1, `session-pane` CHANGE-2: private composables renamed off names the other modules use (`arch-check.py`'s same-name rules), with a test reading the source against a list of taken names. `ProjectLine` left `arch-check.py`'s allowlist and L129.
5. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's files): `HomeScreen.kt` 42.4% before (320 of 754); after, 14.1% across its seven files (118 of 835). `NewSessionSheet.kt` 62.7% → 18.9% (63 of 334); `NewSessionPickers.kt` 48.5% → 15.8% (54 of 342); `ModelPicker.kt` 77.0% → 17.1% (19 of 111) and `NewSessionPane.kt` 23.5% → 13.7% (44 of 322), both against the original sheet and pickers. What matches is signatures, the words tables that have one way to be written (`modeLabel`, `PhaseChip`'s, the account and provider notices' `stringResource` lines), spacers and one-line commonplaces (`val context = LocalContext.current`). Not redone: a few lines of the sheet's description were close to the original's steps (the launched project looked up by path then name, the state names `providerId`, `isNew`, `onSubscription`), and those lines match.
6. **One run wrote outside its folder:** `session-pickers` wrote a scratch file to `/tmp/middle.kt`, the sandbox's own empty `/tmp`, not the machine's. Commands flagged by the audit's pattern were test data (`/home/me` as a folder in a test, `claude:` as a parameter name), none run.
7. **Licence notices:** `HomeScreen.kt`, `NewSessionSheet.kt` and `NewSessionPickers.kt` sit where the original's files were, so `scripts/license-notices.sh` gave them the notice line. The other files are new.
8. **No behaviour a person sees changed.** Small differences: the notices' dismissal keys are built differently (same inputs, so they change exactly when before), `HomeScreen.kt` now holds the bar and filter chip itself and `HomeTopBar.kt` only the usage pop-up's body (the writer's choice, as private helpers can't cross files).
9. **Not proven:** a real phone at the owner's small text size (the pictures are Robolectric's), TalkBack on a device, a real thumb on the swipes and the held keys, and the desktop's pane by eye (no picture of it is kept).
## A switch from Hypernova keeps the default model (owner, 2026-11-14)

The owner: "it's setting the default session every time I change the model in a session I don't want it to do that I just want to change the model on a session without changing the default I should set the default in the settings like I mentioned and then it stay that way unless I explicitly gone to the settings and change the [default]". Of the ways offered he chose "opt 1": Hypernova puts the default back after each switch it makes. A `/model` he types in a terminal himself keeps Claude Code's own behaviour, which saves it. This replaces point 4 of "A default model for each agent" for switches from the phone and the desktop.

1. **Why it happened.** Claude Code's interactive `/model <name>` always saves the pick as the user settings' `model` ("Set model to Opus 5.5 and saved as your default for new sessions"), and the daemon switches a shared terminal's or a `claude agents` job's model by typing just that. Read from Claude Code 2.1.325's code: the save is made whenever the session isn't non-interactive, with no flag to turn it off, and is awaited (up to 3 s) before that line is printed. Non-interactive runs switch "for this session only".
2. **Measured first**, 2.1.325 in a throwaway home against the fake provider, hooks off, a shared terminal and a `claude agents` job, both started with no `--model` and the settings' `model` at `sonnet`. The phone's switch to `opus` left `settings.json` at `opus`. Writing `sonnet` back: the running session's next request still asked for `claude-opus-5-5`, and again after 20 s more and another prompt, so Claude Code doesn't load `model` from the file into a running session. A new session asked for `claude-sonnet-5-5`. A `/model` to the model the session is already on saves it again; `/model default` takes the key out, and with `sonnet` written back the session stayed on Claude Code's own default (`claude-opus-5-5`) after 2 s and 20 s; "Switch model?" answered No saves nothing. A later save of Claude Code's own (an `/effort`, which saves `modelSettings.<model>.effortLevel`) merges with the file as it is, so `model` stayed `sonnet`. `claude -p --model opus` and `claude -p "/model opus"` ("Set model to Opus 5.5 for this session only") left the file alone. The same on the terminal and the job.
3. **How it works** (`daemon/src/keep-default.ts`, hooked in by one line in `http.ts` around `typeAsking` for the model). Before a `/model` from the session's model route is typed, the settings' `model` is noted, present or absent. Once Claude Code has saved the pick (looked at right after the switch answers, then every 100 ms for up to 20 s, since Claude Code checks a model for up to 15 s first), the noted value goes back exactly, absent as absent. Nothing is waited for when nothing could have been saved: not typed, Claude Code's question answered No, or the pick is what's saved already.
4. **Never over someone else's change.** If the file's `model` is neither the noted value nor a pick in flight, it's left: a `/model` typed at the computer, say. A change of `model` through the Settings screens in between is left too, even to the same value as the pick: their writer's last-change record says so.
5. **Two switches close together** share the first one's noted value, so the second never notes the first's pick as the owner's; whichever save lands last is put back.
6. **The write** is the settings writer's own position edit with its checks (no link, not read-only, valid JSON, only that value's bytes, the file looked at again last thing). No backup and no Undo record: what it replaces is Claude Code's save of a session's pick, and a backup of that would push the owner's own out of the 20 kept. A write that fails is logged by its code and left.
7. **The log, by code only:** "model default kept after switch", "model default left as changed", "model default not kept <code>", "model default not noted <code>". No model names.
8. **Unchanged:** the route's answer and refusals, and SDK sessions (they start each query on the model and never type `/model`). Codex wasn't looked at.
9. **Not done here:** the Default model card's words still say a switch "from this app saves it here too" (`as_dm_claude_body`); that's a phone change, and still true of an older server. `/effort` from the phone saves the effort per model the same way, and isn't kept back. A `/model` sent as a message (typed in the chat, not the model picker) goes as typed and saves, as at the computer.
10. **Not proven:** a real model and a real subscription (only an API key and the fake provider), a real phone, a Claude Code that takes longer than 20 s to save, and a `/model` typed at the computer to one of Hypernova's picks within those 20 s (it would be put back).

## Allow away from the chat, the masker, the app's update, the offline queue, a reply's line and New session's pick, written anew (2026-11-14)

The owner: "everything just do the rest". Six phone data files in `:shared`'s `data/` were still 64 to 95% the original's code lines: `AllowRule.kt` (the rule for Allow away from a chat, with `Secrets`, the masker), `UpdatePolicy.kt` (the app's own update), `MarkdownText.kt` (a reply's one readable line), `OfflineQueue.kt` (prompts kept while the server is away), `ProjectPick.kt` and `NewSessionMemory.kt` (New session's folder pick and what it remembers). They're now five pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `data-allow`, `data-update`, `data-markdown`, `data-queue`, `data-newsession`), copied in with only their `package` and `import` lines changed. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Five pieces, by subject.** The pick and the memory went together because the New session sheet uses them together; the rest are one file each. Every public name, signature and file path callers use is as before, so no caller changed (the Home rewrite's `ProjectPick`/`NewSessionMemory` APIs included). Each description named the host's types and the sandbox had stand-ins of them, dropped on the way in. The old tests ran first, unchanged, and stay: `UpdatePolicyTest`, `AboutUpdateTest`, `OfflineQueueTest`, `ProjectPickTest`, `NewSessionMemoryTest`, `WidgetModelTest`, `SecretsCheckOnSecretsTest`, `StateMovedOnTest`, `LiveHubMessagesTest` and the hub's. The sealed tests are in `:shared`'s `commonTest` (`AllowRule*Test` 136, `UpdateFlow*Test` 71, `ReadableLineTest` 82, `WaitingQueue*Test` 72, `SessionPick*Test` 77), so they run on the desktop JVM and on Android's host test.
2. **Allow only beside the whole command, stated as behaviour and proven by name.** `AllowRule.answerable` gives text only for a tool's ask whose whole input is one exact thing that runs, and only when `exactText` holds: not empty, within the limit, unchanged by the masker as a command line, and no character that hides, reorders or draws over others (every control character but the line break, format characters, line and paragraph separators, non-spacing and enclosing marks, private use, unassigned, lone surrogates, strong right-to-left and Arabic letters, the Hangul fillers), judged by code point. `AllowRuleCharactersTest` has one test per kind refused and allowed.
3. **The masker against an independent check.** The description gave the five rules (known key shapes, a password in an address, curl's and wget's credential flags, a value after a key's name, long random runs) and `shown`'s cut, each with exact examples. The sandbox also had the debug build's own masking check (`widget/SecretsCheck*.kt`, itself written sealed from a description) as an oracle; its 700-odd cases pass there and, here, `SecretsCheckOnSecretsTest` passes on the new `Secrets`. The writer used no regular expressions at all: each rule is a forward scanner with bounded look-ahead and no recursion, so a 100 000-character hostile line takes milliseconds and nothing can overflow the stack.
4. **`MarkdownText.kt` keeps only `readableLine`.** The table parser it held came down from `ui/components` and lost its last caller when the chat's messages were drawn new (`data/reply/` has its own); only `readableLine` was still called (the hub's cards and notices). So the new file is that one function, and `MarkdownTable`, `TableAt`, `tableAt`, `isDivider`, `cells`, `isRule`, `isQuantity`, `isBlankCell`, `plain` and `Align` in package `data` are gone, with nothing calling them.
5. **Changes through the sealed folders.** `data-newsession` CHANGE-1: two tests made hubs and agent states the stand-ins' way, which the host's `Hub` (abstract members) and `ClaudeState`/`CodexState` (more parameters) don't allow; they now extend the host's `LinkSmallHub` and name their arguments. `data-markdown` CHANGE-1: `<br >` with no slash is a line break again, as before (the first description's wording had left it out).
6. **Differences on purpose, none a person should notice.**
   - The queue: an `add` with an id already waiting returns that prompt instead of queueing a second copy (the id is the send's idempotency key); a change that changes nothing writes nothing and doesn't bump `version`; `all`, `get` and `due` also read `version`.
   - The masker: whitespace is Unicode's (a no-break space ends a value), and a quoted value that's hidden takes its trailing punctuation inside the bullets with it (`"s3cr3t99."` → `•••`, before `•••.`). A Glob ask with a blank path is no longer whole, so it gets Open, not Allow.
   - The update: `browserPage` ignores whitespace around the paired address.
   - The memory: `save` and `saveCodex` treat a project, provider or model literally named `bypassPermissions`, `dontAsk`, `danger-full-access` or `never` as not given; `startsIn` for Codex on an older server passes the remembered mode through `keptCodexMode` again.
   - `readableLine` collapses Unicode whitespace in what it returns.
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports aside, against the fork point's same file, or the whole fork point for the two files that weren't there): before 376 of 451 (83.4%); after 111 of 699 (15.9%). `AllowRule.kt` 93.0% → 1.6% (4 of 246: two signatures, a constant, a guard); `MarkdownText.kt` 87.8% → 2.0% (2 of 101); `OfflineQueue.kt` 82.4% → 15.1% (signatures, data class fields, the item's status line); `ProjectPick.kt` 95.5% → 16.9% (signatures, the worktree folder's name, one-line guards); `NewSessionMemory.kt` 64.5% → 35.8% (the stored keys, the data class's fields, `model`, `keptCodexMode` and the four rows of the agent table, each the one way to write a rule the description fixed); `UpdatePolicy.kt` 78.2% → 45.5% (the declarations, Android's status numbers, and the state machine's rows, which a table of states and events leaves one way to write).
8. **Licence notices:** `UpdatePolicy.kt`, `OfflineQueue.kt`, `ProjectPick.kt` and `NewSessionMemory.kt` sit where the original's files were and keep their notice line, the one line besides `package` and `import` that differs from what the writers wrote. `AllowRule.kt` and `MarkdownText.kt` weren't at the fork point and have none.
9. **The sealed runs' logs** (seven runs: five first runs and two changes) show every file each read or wrote inside its own folder and no command that runs `claude`, `/opt`, `curl` or `wget` or reads `/home/sealed/.claude`; the only flags were test data such as `/home/me/proj` and the word `claude` in notes.
10. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`, `:app:testDebugUnitTest` (1,651 tests, `SecretsCheckOnSecretsTest` and `WidgetModelTest` among them), `:app:verifyRoborazziDebug` (no picture changed), `:shared:desktopTest` and `:desktop:test` (2,212, one skipped) pass. The first full run found the queue's CHANGE-1 (a test called `JSONObject.keySet()`, which Android's org.json doesn't have, so `:shared`'s Android host tests didn't compile); after it, `:shared:desktopTest` and `:shared:testAndroidHostTest` (1,917 each) pass but for `MutualTlsTest`, a known flake under load, which passes alone. The daemon is unchanged: `tsc` passes, and `npm test` gave 3,984 of 3,987 with one skipped and two timing tests failing under load (`account/signin.test.ts` "timing out" and `codex/account.test.ts` "everyFewSeconds re-reads the account…"), both passing when run alone.
11. **Not proven:** a real phone's widget and notifications answering with the new rule, a real update installed on a phone, and a real phone's queue across a restart; all are covered on the JVM and Robolectric only.

## The default model in the Settings list (owner, 2026-11-14)

The owner, of Claude Code's settings page: "move model selector down to settings section above effort level and make description shorter".

1. **Default model is the first row of the Settings list**, above "Effort for older models", not a box of its own at the top. It shows the model by its name in the agent's list and opens the same picker; a tap reads the file again first, so a model a session's `/model` saved is what's ticked.
2. **One short line:** "What new sessions start on. Claude Code's default lets Claude Code choose." (Codex: threads), then when it applies. The old line's "Switching a session's model … from this app, saves it here too" is gone: a switch from Hypernova now keeps the default (the section "A switch from Hypernova keeps the default model").

## The kit's base pieces, written anew (2026-11-14)

The owner is replacing the code that came with the original piece by piece ("everything just do the rest"). The base drawing under almost every screen was still largely the original's code lines: `sharedui`'s `Primitives.kt` (the seam, the activity mark, the glass card, the pill, the state chip, the frosted glass, the connection chip and its moving mark, the logo, the wordmark, the hairline, the Home mark, the round glyph button), `Icons.kt` (the line glyphs), `Popups.kt` (the floating card for every dialog and sheet), `Rows.kt`, `Fields.kt` and `SessionMeta.kt` (a form's rows and fields, a session's quiet marks), `fx/Ambient.kt` (the one clock for small animations), and the phone's `Glass.kt` (the pop-ups' window and blur) and `Attention.kt` (Home's attention cards). They are now six pieces written in the sealed sandbox from descriptions that said nothing there may run `/opt/claude` (nebrio-clean `fx-ambient`, `components-icons`, `components-primitives`, `components-popups`, `components-forms`, `components-attention`), copied in with only their `package` and `import` lines changed. Every public and internal name, signature and default is as before, so no caller changed.

1. **Six pieces, by subject**, run one after another, each later one given the earlier ones finished as its host: the clock; the glyphs; the primitives; the pop-ups with the phone's window; the rows, fields and session marks; the attention cards. The writers had stand-ins of the theme, the system seams, the words, the data and Android's few pieces, all dropped on the way in, and as real given code the console kit (`ui/console`), `Marks.kt`, `ScreenEdges.kt` and, for the attention cards, the component kit (`Kit*.kt`).
2. **Pictures as the contract, checked inside the sandbox.** Every picture in the app had to stay the same, so each job got reference pictures to match pixel for pixel: the same calls (every piece in its states, both looks, both layout directions, several densities) drawn by today's code on the same stand-ins and fonts, in a scratch Gradle project outside every job folder, which was deleted afterwards. The writers saw only the pictures, never that code; a given test (`*Cases.kt`) compares them (409 pictures: glyphs 124, primitives 126, pop-ups 32, forms 106, attention cards 21). The same pictures were first shown to draw identically inside and outside the sandbox, and each finished piece was swapped into the scratch project before the next job's pictures were drawn, so later jobs matched against pieces already rewritten. The glyphs were described as geometry (points, strokes, arcs), the rest as sizes, colours, gradients and the order of modifiers. Every writer's pictures matched on its first full run.
3. **Two changes went through the sealed folders.** `fx-ambient` CHANGE-1: the description had said the clock's loop sleeps on the rate left after a frame's tick, so it went idle after every frame and the time stalled across frames (the writer's own notes found it); the loop now sleeps on the rate found before the frame and checks idleness at the next round, with the time worked out in `Float` as before, and no lock. `components-attention` CHANGE-1: the writer had fed the swipe's velocity tracker the sum of the drag amounts; it now reads the pointer's own positions, as before, so a flick dismisses a card exactly when it did. One run (`components-popups`) was cut off by a lapsed sign-in and finished by a second run.
4. **The motion of the connection chip's mark after the server is found** was described by its rules (it rests on the near side of the diamond, 0.2 to 2.95 rad, within 0.5 to 1.2 s, or swings round to the front never faster than it circled, up to about 1.7 s, smooth and never overshooting), not by the old curve: the writer designed its own glide. No picture shows it mid-glide. Everything else is drawn as before.
5. **The tests.** No test of the app changed, and every one passes from clean with every picture the same (Roborazzi: 214 pictures unchanged, none re-recorded): `:app` 1,651, `:shared` 1,774 on each target, `:desktop` 2,212 (one skipped, as before), `checkRuntimeClasspath`. The writers' own tests (178, with the picture checks) pass in their sealed folders and stay there: they run on the stand-ins and their fonts.
6. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against any line of the fork point's Kotlin): `Primitives.kt` 64.3% before (218 of 339), 27.3% after (109 of 399); `Icons.kt` 92.6% to 5.2% (8 of 154); `Popups.kt` 44.6% to 30.6% (37 of 121); `Rows.kt` 78.3% to 55.8% (43 of 77); `Fields.kt` 62.5% to 43.2% (32 of 74); `SessionMeta.kt` 80.4% to 63.5% (33 of 52); `Ambient.kt` 94.1% to 37.1% (23 of 62); `Glass.kt` 93.5% to 33.3% (18 of 54); `Attention.kt` 94.9% to 44.7% (59 of 132). Altogether 68% to 32% (362 of 1,125). What matches is the public signatures and their defaults, layout idioms the fixed look leaves one way to write (`Spacer(Modifier.width(8.dp))`, `verticalAlignment = Alignment.CenterVertically`), the host's calls with the arguments the pictures fix (`HText(key, style = Type.small, color = HN.inkDim)`), Android's window calls, and numbers the descriptions gave as rules (the clock's sleep and pulse, the card's fade as it's swiped). The small pieces of `Rows.kt` and `SessionMeta.kt` are mostly such calls, which is why they stay highest.
7. **Licence notices:** the files that sit where the original's were (`Primitives.kt`, `Icons.kt`, `SessionMeta.kt`, `Ambient.kt`, `Glass.kt`, `Attention.kt`) keep the notice line, the one line besides `package` and `import` that differs from what the writers wrote.
9. **Not proven:** a real phone (the pictures are Robolectric's), TalkBack on a device, a real thumb on a card's swipe and a sheet's pull, the blur behind a pop-up on a real Android 12 or later, the connection chip's glide by eye, and the clock's frame pacing on a real 120 Hz screen.
## The app's own update, its screens, and pairing's screens, written anew (2026-11-14)

The owner is replacing the code that came with the original piece by piece ("everything just do the rest"). The phone's self-update (`data/AppUpdater.kt`: downloading the APK from the paired server, checking it, handing it to Android's installer, its answers and the "updated" note), its screens (`ui/update/UpdateUi.kt`: the banner, Settings → About's row, the bar) and pairing's screens (`ui/onboarding/Onboarding.kt`: the first-run steps, Add a server, the pairing's own screen, "Add this server?", unpaired) still matched the original's code lines from 61% to 97%. They're now three pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `update-installer`, `update-screens`, `onboarding-screens`), copied in with only their `package` and `import` lines changed. A change to any of them is a `CHANGE-n.md` there, never an edit here. Nothing is hand-written.

1. **Three pieces, by subject.** The updater's decisions are in `:shared`'s new `data/selfupdate/` (`SelfUpdater.kt`, and `Phone.kt` with the small interfaces it reaches the phone through), with no Android in them and tested on both of `:shared`'s targets; `data/AppUpdater.kt` keeps `AppUpdater` and `UpdateStatusReceiver` with the same names and signatures and is only Android's side of those interfaces (PackageManager, PackageInstaller, the intents, the preferences, the notification). Its writer compiled against Android's real `android.jar` and androidx.core, given as compile-only libraries, and the host's own types as stand-ins with their exact names; the already-sealed `UpdatePolicy.kt` was given as finished, and every state change still goes through its `UpdateFlow.next`. The two screens' writers had stand-ins of the kit, the theme, the phone's calls (the camera permission's launcher, Back, opening a link, the clipboard) and the words (`R` with the app's English text), and the pictures. No caller changed.
2. **The update's security rules, each with a test by name** (`SelfUpdate*Test`, 81, on the desktop JVM and Android's host test, with real HTTP and HTTPS on loopback):
   - Only the paired server, only over its route: the offer's own server when it's still paired, else the server on screen, fetched from `UpdatePolicy.apkUrl(route.base)` through `ActiveRoutes.route(pairing.baseUrl).uploads` (the pinned client with the device certificate) and no other client. The offer's `url` is never contacted, whatever it says; with nothing paired the update fails as `Network` with no request at all.
   - A plain `GET` with no token, `Authorization` header or cookie of the app's own.
   - Only a whole file is checked: a size the server said and didn't send is `Network`, and nothing is kept under `update/Hypernova.apk` (a download arrives under another name and is renamed only when whole).
   - Only a checked file is installed: Android's own reading of the archive, through `UpdatePolicy.verify`, against this app's package and installed version; anything but `Ok` deletes the file and makes no installer session.
   - The installer can only update this app, with the owner's tap: a full install naming this package, the user's reason, and never a request to skip Android's "Update this app?". Android, not the app, refuses another signing key.
   - Nothing stale: this app's older installer sessions are abandoned before a new one, a session is made only from the file in `update/`, a failed session is abandoned, and `cleanUp` deletes the folder and the sessions.
   - The installer's word comes only through the app's own receiver (an explicit, mutable `PendingIntent` the installer fills in), and Android's dialog is started only while the app is on screen.
3. **The screens' rules, each with a test there:** pairing hands on what was scanned or pasted as it is (the clipboard's whole text when a link is in it); the camera is asked for only on a tap of Scan, and a refusal offers Paste and never asks again by itself; "Add this server?" can't be tapped in its first 600 ms and names every place the code would go; no screen draws a pairing code; Try again only where it can help. The banner's swipe puts a step away until the next kind of step, a swiped failure is dismissed.
4. **The old tests ran first, unchanged, and pass:** `AppUpdaterTest`, `CoreServersTest`, `AllServersSettingsTest`, `IntentGuardTest`, `SettingsTest`, `PairingScreensTest`, `OfferLinkTest`, `SettingsTabTest`, with every picture the same (`onboarding*`, `scan*`, `pair_*`, `settings_about_update`). The banner had no picture, so `UpdateBannerTest` was written first against the old code and recorded `update_banner_permission` and `update_banner_failed` there; the new banner matches them. The screens' writers' own tests (40 for the update's screens, 63 for pairing's) ran in their sandboxes on Compose for desktop against the stand-ins and stay there as their proof, as Home's did; the updater's names check (`SelfUpdateFlowNamesTest`) reads the sandbox's own folders and stays there too.
5. **Two changes through the sealed folders.** `update-installer` CHANGE-1: the flow piece named the app's `BuildConfig` for two default values, which `:shared` can't see (now a parameter, which `AppUpdater.kt` gives); the route's transfer client in the host has its own 2-minute timeouts, so one test now stalls a raw socket instead of relying on the client's read timeout; and `cleanUp` now leaves the update `Idle` (below). `onboarding-screens` CHANGE-1: its first description's words had led the writer to the original's private names for a step and the pairing's full-screen state, and their parameters; they're renamed, with a test reading the source against the list.
6. **Differences on purpose, none a person should notice.**
   - `cleanUp` while a download or check was running left the update `Downloading` for the rest of the process, so `start` and `dismiss` refused it; the app only calls `cleanUp` with nothing under way, but test teardowns do (`dismiss` then `cleanUp`): in one run a download an earlier class left under way stayed `Downloading`, and `UpdateBannerTest`'s `start` was ignored. Now the work ends as a failure and is dismissed, so it's `Idle`.
   - A "pending" answer from the installer that arrives when the update is no longer waiting for one (put away meanwhile) is ignored rather than shown. A 2xx with an empty body is `Network` (before, the empty file was checked and called damaged). The older APK goes when a new download begins writing, and a hand-over waits for deletions asked for before it, as a download does. "No space" is also found in an error's causes. `selfUpdateFrom` is written synchronously before the session's commit.
   - The banner springs back after a short swipe instead of jumping; after the update goes `Idle`, a new attempt shows the banner again even if the same kind of step was swiped away before.
   - "Add server" also ignores a press that began before it was armed and lifted after.
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports aside, against the fork point's same file): before 313 of 410 (76.3%); after 100 of 606 (16.5%). `AppUpdater.kt` 96.5% → 10.4% with `SelfUpdater.kt` and `Phone.kt` (27 of 260: the six signatures, the receiver's two extras, `openSession(…).use`, the notification builder's four calls, the `start` table's two guards, and `coroutineContext.ensureActive()` lines); `UpdateUi.kt` 73.1% → 24.8% (36 of 145: the failure words' table, the step words, the signatures, the dot and the spacers the pictures fix); `Onboarding.kt` 61.0% → 18.4% (37 of 201: the spacers, the words' `stringResource` lines and the styles the pictures fix, `BackHandler`'s one line).
8. **Licence notices:** the three files sit where the original's were, so `scripts/license-notices.sh` gave them the notice line, the one line besides `package` and `import` that differs from what the writers wrote. The `data/selfupdate/` files are new. `AppUpdater.kt` keeps one comment naming the sandbox's package for the flow piece, as written.
9. **The sealed runs' logs** (five runs: three first runs and two changes) show every file each read or wrote inside its own folder and no command that runs `claude`, `/opt`, `curl` or `wget` or reads `/home/sealed/.claude`; the only flags were test data (addresses such as `https://192.168.1.20:47323/pair?…` and the releases page's address in a test's assertion).
10. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`, `:app:testDebugUnitTest` (1,654 tests), `:app:verifyRoborazziDebug` (no picture changed), `:shared:desktopTest` and `:shared:testAndroidHostTest` (2,294 each), `:desktop:test` (2,212, one skipped) and `:app:checkRuntimeClasspath` pass, with no failure. The daemon is unchanged: `tsc` passes, and `npm test` gave 4,001 of 4,003 with one skipped and one timing test failing under load (`agent-update.test.ts` "the notice says an update is running while it runs"), which passes alone and with its file.
11. **Not proven:** a real update installed on a phone (Android's dialog, a real `PackageInstaller`, a signature mismatch: Robolectric stands in for the system, as before), a real network, VPN or hotspot during a download, a real camera, and these screens at the owner's small text size and with TalkBack on a device. Not fixed, as before: the installer's answers aren't tied to a session id, so a failure Android sends for an older session the app just abandoned would read as the current one's (the updater's writer pointed this out).

## Opening a session a usage limit stopped no longer crashes (owner, 2026-11-14)

The owner: the app crashed "when I was trying to open up a session that had [stopped] due to usage" (client log, four crashes on 0.28.129, one on 0.28.127).

1. **Cause:** the prompt box's hint for a session paused at a limit says when it resets ("…until 3:00"); the shared screens' words on the phone (`AndroidUiPlatform`'s `strings()`) were built from `Resources` alone, and a clock's words need the `Context` (the phone's 12/24-hour choice), so `timePattern` threw `IllegalStateException`. Every shared screen that tells a time had the same gap.
2. **Fix:** those words are built from the `Context`. `UiPlatformStringsTest` failed with the same exception before the fix and passes after.
3. **Release builds now keep their R8 mapping** (the deploy script copies it per version), so a crash from a phone reads at once; 0.28.129's was rebuilt from its commit to read this one.

## Usage, providers, What changed, attachments, the battery and restarts, written anew (2026-11-15)

The owner: "everything just do the rest". Ten small daemon files were still 80 to 100% the original's code lines (869 of 935 lines over 25 characters matched the fork point's same files): the usage probe and the /usage screen reader (`usage-probe.ts` 89.7%, `usage-screen.ts` 100%), one session's usage (`session-usage.ts` 100%), OpenRouter balances, the key check and the model lists (`balance.ts` 100%, `providers-check.ts` 100%, `models.ts` 84.5%), What changed (`changes.ts` 79.7%), attachments (`attachments.ts` 92.1%), the Mac's battery (`battery.ts` 100%) and the sessions a restart cut short (`reboot.ts` 100%). They're now six pieces written in the sealed sandbox from descriptions in functional terms that said nothing there may run `/opt/claude` (nebrio-clean `usage-probe`, `usage-session`, `providers-models`, `changes-git`, `attachments-server`, `machine-power`), copied in with no line changed, their tests with only the paths to the code (and, for the providers' tests, to `protocol/fixtures`) changed. Every run's log shows each file it read or wrote under its own folder and no `claude`, `/opt`, `curl`, `wget` or real `/home` command. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **Six pieces, by subject.** `daemon/src/usage/probe/` (the screen reader `screen.ts` and the probe), `usage/session/` (transcripts, the status line and the model table), `providers/` (`keys.ts`, `balance.ts`, `check.ts`, `models.ts`), `changes/`, `attachments/` and `machine/` (`battery.ts`, `reboot.ts`). Their tests are in the same places under `daemon/test/`. Claude Code's screens and files were given as data (the recorded `/usage` screens of `test/fixtures/usage-screens`, transcript lines and the status line file written out as examples), git's outputs as a recording made in a scratch repository, never the old reading code. The sandbox has no git, so the What changed piece's tests run a stand-in git of their own; the old tests (`changes.test.ts`, `git-line.test.ts`) run the real one.
2. **The connecting files are hand-written** against the pieces' own hosts, at the original paths, and export every name their callers import, so no caller changed: `usage-probe.ts` (the terminals, the hidden folder, the SDK's usage call, the hub, the two debug lines), `usage-screen.ts` (a re-export), `session-usage.ts`, `balance.ts` (it registers the balance source and starts the timers at import, as before), `providers-check.ts`, `models.ts` (it hands over the providers without their keys, since the lists never need one, and notes Claude Code's list from every `initialize`), `changes.ts`, `attachments.ts`, `battery.ts`, `reboot.ts`. `useFetch`, `useCheckFetch` and `useClaudeProbe` stay where the tests set them. `feedUsageLine` (no caller) is gone. Matching lines in them: 9 of 158, all contract or commonplaces (`PROBE_DIR`'s and `ATTACH_DIR`'s definitions, the `useFetch`/`useCheckFetch` signatures, `let fetcher: Fetch = (url, init) => fetch(url, init)`, `process.kill(pid, 'SIGTERM')`).
3. **What stayed, told as behaviour, each with a test:** the probe types `/usage` and presses one Esc and nothing else, answers no dialog but the folder-trust question its terminal answers, ends its terminal and deletes its own transcript on every path, never runs two looks at once, and keeps its timings (30 s, 20 s, 8 s, 2/15/60 minutes, doubling to 4 hours, 3 failures, 5 s after a limit); every `parseReset` form; the price table and each message counted once; a key only to its own address and never through a redirect, the catalogue read without one, nothing of a key's answer logged; What changed only inside the folder by real path, no credentials file listed or diffed, git with no optional locks, prompt, pager, external diff or text conversion, the upstream asked with `for-each-ref`; uploads written as they arrive and stopped at 30 MB with nothing left, safe names, folder 0700 and file 0600; the battery's tables and the 48-hour marks. The words people and the logs see are the same.
4. **Two changes went through the sealed folders**, each found by the old tests. `usage-session` CHANGE-1: the first version took the model from any assistant line, so a transcript whose replies carry no `usage` named a model the contract fixture `rest-session-usage.json` says is unknown; now only a counted reply sets the model and the context, as before. `changes-git` CHANGE-1: one of its tests assumed no working git on the machine (the sandbox's); its "git can't run" case now empties `PATH` itself. No module code changed for it.
5. **One older test changed:** `debug-log.test.ts`'s source check asks for more than 35 `dbg` calls instead of more than 40. The probe's two `probe-end` lines are one call in its connecting file now, so the daemon has 40 calls; the count only guards that the check found them. Every other older test ran unchanged and passes: `usage-screen`, `usage-probe` (the real terminal over the stand-in Claude Code), `usage-probe-pace`, `usage-api`, `usage-no-five-hour`, `chat`, `balance`, `providers-store`, `models`, `model`, `model-confirm`, `changes`, `git-line`, `attachments`, `deferred-link`, `held`, `battery`, `reboot`, `linux-fixes`, `contract` and the rest. The sealed tests are 476 (probe 185, session usage 44, providers 67, What changed 39, attachments 41, machine 100).
6. **Small differences, none a person sees.** A look whose 20 s run out while Claude Code still shows its last numbers under "Refreshing…" now counts as read (not fresh: the 5-hour and weekly rows aren't offered) where it was a failure. A diff of an untracked symbolic link is written by the daemon (git's own form for a new link) rather than asked of git; a link in the changed files whose target is outside the folder isn't counted in `dirty`; `.` as a file is refused as outside. An upload is written with awaited writes rather than a stream, a planted file can't be followed (`wx`), and a write that fails for the disk's sake answers 400 `aborted`. `splitAttachments` doesn't take a mention that leads out of the folder with `..`, and gives an outside file's size as 0. The safe name's 120 characters are counted in code points. A blank key counts as no key in the check and the balance. A balance read joins one under way when credit runs out.
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's same files): 92.9% before (869 of 935); after, 5.4% (100 of 1,858) across the pieces and the connecting files. By piece: the probe 4.8% (11 of 230) and the screen reader 8.3% (12 of 145), session usage 2.4% (9 of 369), providers 6.5% (30 of 459), What changed 4.1% (12 of 290), attachments 1.9% (3 of 159), the battery 11.1% (13 of 117), restarts 7.8% (7 of 90). What matches is the exported types and signatures, the constants the descriptions fixed (`PROBE_ARGS`, `PROBE_ENV`, the built-in model rows, the empty tree's id, `CUT_KEEP_MS`), and commonplaces (`const seen = new Set<string>()`, `return new Promise((resolve, reject) => {`). Two small helpers in the models piece share the old names by chance (`option`, `perMillion`); the description named neither.
8. **Licence notices:** the ten connecting files sit where the original's files were, so `scripts/license-notices.sh` gave them the notice line. The pieces are new and have none.
9. **Not proven:** a real Mac's battery (no pmset here; the readers are tested on recorded outputs), a real restart of the machine, a real OpenRouter key and catalogue, a real subscription's /usage screen (the fixtures are drawn as 2.1.302 lays it out), and a real phone uploading through the new writer.
## The settings screens, written anew (2026-11-15)

The owner: "everything just do the rest". Six settings files still matched the original's code lines: the Settings tab and a server's page (`ui/settings/Settings.kt`, 41.5%), the connection log (`ConnectionLog.kt`, 89.4%), the MCP screens (`McpScreens.kt`, 13.6%), an agent's Settings (`AgentSettings.kt`, 13.6%), the plugins screens (`PluginScreens.kt`, 22.6%) and the desktop's Settings (`desktop/ui/SettingsScreen.kt`, 33.5%), the last four only in one-line commonplaces. They're now six pieces written in the sealed sandbox from descriptions that said nothing there may run `/opt/claude` (nebrio-clean `settings-connlog`, `settings-tab`, `settings-desktop`, `settings-mcp`, `settings-plugins`, `settings-agent`), one after another, copied in with only their `package` and `import` lines changed. A change to any of them is a `CHANGE-n.md` there, never an edit here.

1. **One piece per screen file.** Each writer had stand-ins of the host's pieces: one kit file shared by all six (the theme, `Card`, `Panel`, `Section`, `ListRow`, `SwitchRow`, `Segments`, `FactRow`, `FactRows`, `Banner`, `PopupSheet`, the inputs, `ScreenScaffold` and the rest, with the kit's public signatures as they are), Android's calls, the words (`R` with the app's English text, `Ui` for the desktop), and per job the data, the hub's calls and the parts other files draw, as declarations with simple bodies. To be sure the stand-ins declared everything, each original file was compiled against its job's host in a scratch folder outside every job (`nebrio-clean/.scratch-rw-settings`), never inside one. Every public and internal name callers use kept its signature, so no caller changed and nothing was written by hand.
2. **The owner's decisions are contract, each in its description and its tests:** the server page's Connection box with the address and the versions in one aligned column (`FactRows(code = true)`); "Updated itself to 0.28.x" stays `AutoUpdateRow`'s, unchanged; the Default model is the first row of an agent's Settings list, above Effort for older models, with the short line, and a tap reads the file again before the picker opens; the sign-in's end in Account details; Agents & providers; Forget this server asking first and forgetting that server; the debug log's switch as one switch node; Continue after signing in only while connected.
3. **Four changes went through the sealed folders.** `settings-plugins` CHANGE-1: a `PluginChange` with `ok: false` was treated as a failure, so an update or install that wants a command agreed to never asked (`PluginScreensTest`); and what a plugin brings is one text per kind, its names joined by line breaks (`plugin_page` moved 2 px with a text per name). `settings-agent` CHANGE-1: a failed read shows any failure's own message (it showed only a too-old server's); the Undo row names a per-model effort by its model id, the picker by the row's name; the hooks' names are one text (`agent_settings_claude`, `_default_model` and `_default_model_picker` moved). `settings-mcp` CHANGE-1, `settings-agent` CHANGE-2, `settings-desktop` CHANGE-1: private composables renamed off names the other modules use (`Heading`, `Label`, `Gap`, `Header`, `TypingSection`; `arch-check.py`'s same-name rules), each with a test reading its source against a list of taken names. The desktop's `SendState` is gone, so it left `arch-check.py`'s allowlist and L129.
4. **The old tests ran unchanged and pass, with every picture the same** (below). The writers' tests (24 connection log, 47 Settings, 30 desktop Settings, 46 MCP, 37 plugins, 61 agent Settings) ran in their sandboxes on Compose for desktop against the stand-ins and stay there as the writers' proof; the phone's own are Robolectric tests. From clean: `:app:assembleDebug`, `:app:testDebugUnitTest` and `:app:verifyRoborazziDebug` (1,651, no picture changed), `:shared:testAndroidHostTest` (2,212), `:desktop:test` (2,212, one skipped) and `:shared:desktopTest` (2,212) pass, but for one run of `DataPairingSecurityPairingTest`'s rule 3 on the desktop JVM ("the base URL never hears it when the listener answers"), which isn't on the known-flakes list, touches none of these files, and passed alone (21 of 21). `scripts/arch-check.py` and `license-notices.sh --check` pass.
5. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against every Kotlin and TypeScript file of the fork point, since four of the six weren't there): `Settings.kt` 41.5% → 17.6% (45 of 256; 14.8% against the original's own file), `ConnectionLog.kt` 89.4% → 42.0% (50 of 119), `McpScreens.kt` 13.6% → 11.0%, `AgentSettings.kt` 13.6% → 11.8%, `PluginScreens.kt` 22.6% → 18.8%, `SettingsScreen.kt` 33.5% → 12.3%; together 27.1% → 15.7%. What matches: the word tables that have one way to be written (the connection log's kinds and routes, the mode names), signatures, the battery row and the route tag's exact calls the pictures fix, and one-line commonplaces (`val toast = LocalToast.current`, spacers). Not contract, in the connection log: the rounds' grouping came out as the obvious loop the rule leaves (four lines), and `ConnLog.version`'s re-read and the target-and-time guards (four lines).
6. **Small differences, none a person sees:** the connection log's copied header takes the time of the tap (it was the last redraw's, at most 5 s earlier) and rounds a time to tenths in whole numbers (the same text); a jump to a part of a server's page scrolls straight to that part's index instead of stepping a screen at a time.
7. **Runs:** every run's log shows each file it read or wrote under its own folder and no `claude`, `/opt`, `curl` or `wget` command; the flagged commands were a `find /` for a test jar that skipped `/home/sealed/.claude`, reading its own task's output in the sandbox's `/tmp`, and heredoc edits of its own tests. Three change runs first stopped at once on the usage limit and were run again; their empty logs stay in `audit/`.
8. **Licence notices:** `Settings.kt` and `ConnectionLog.kt` sit where the original's files were and keep their notice line, the one line besides `package` and `import` that differs from what the writers wrote. The other four weren't at the fork point and have none.
9. **Not proven:** a real phone at the owner's small text size, TalkBack on a device, a real server's MCP sign-in and plugin installs, and the desktop's Settings by eye (no picture of it is kept).

## No state tag on Home's cards (owner, 2026-11-15)

The owner, on Home: "on the sessions list for each card I don't need the run ask idle card as redundant information so remove it from the top left of each session card". Offered removing it everywhere or only where the cards are grouped, he chose "do when only grouped". Home is always grouped (Needs input, Working, Completed; sorting only orders inside each group, and All servers groups too), so Home's cards lose the tag. History's cards, which aren't grouped, keep it. This changes point 4 of "Home's cards, one height" for Home: the first line is the title, with the server on the right.

1. **The title takes the tag's place** and starts at the card's left edge. The unread point, when there is one, still comes first. Nothing else on the card moves: the line keeps the height the tag gave it, so every card stays exactly as tall as before and the height rules stand (two fixed activity lines, every card one height unless Deny and Allow show).
2. **TalkBack hears the same.** The first line's sentence still starts with the state (`console_finished`, `console_needs_allow`, `working_for_said` …), word for word what it said with the tag.
3. **Through the sealed folders** (nebrio-clean). `home-cards` CHANGE-2 gave `SessionCard` a last parameter, `stateTag: Boolean = true`. With `false`, the first line is a private line laid out as `ConsoleTitleLine` lays out its parts, with the tag and its gap taken out; the console kit is unchanged. On the phone those cards came out 1 px shorter: with the phone's fonts the tag's box ends 1 px below the title. So CHANGE-3 measures the tag's box without drawing it, and the line keeps the tag's height and baseline at every text size. `home-screen` CHANGE-3 makes Home's one card call pass `stateTag = false`; its stand-in card records what it's given. Both were copied in with only `package` and `import` lines changed. Before that, the copy reproduced the current files byte for byte, except `HomeScreen.kt`'s notice line, which `license-notices.sh --fix` puts back. Every run's log shows each file it read or wrote under its own folder, and no flagged command.
4. **Tests:** `HomeScreenTest.homeCardsHaveNoStateTagAndStillSayTheirState` (no RUN, ASK, IDLE, END, ERR or WAIT on Home; each card's sentence starts with its state), `aCardWithoutItsTagSaysTheSameAndIsAsTall` (every sample state: the same sentence, no tag drawn, the same height), `HistoryTabTest.historyCardsKeepTheStateTag`; the pieces' own tests in their sandboxes (cards 38, screen 66). 37 Home pictures were re-recorded, and in each the only change is the tag gone and the title moved to the start (two of them, `home_filter_all_servers` and `home_menu_rename`, only in the blurred Home behind a pop-up, under the pictures' tolerance). No History picture changed.
5. **Not proven:** a real phone at the owner's small text size, and TalkBack on a device.

## Other's box shows when it's ticked (owner, 2026-11-15)

The owner, on a question card of several questions: "when there's a series of questions if I select other and try to type in my own custom response then it won't let me doesn't work there's nothing typing". He confirmed it was the chat's card ("Other…" with a box), not the terminal's form.

1. **The cause.** Each step's options sit in a column that is at most 45% of the screen and scrolls ("Questions one at a time", 2). On his phone, about 378dp wide with the small text size, options with descriptions as long as Claude Code writes them fill that column. Ticking "Other…" added its box under the last row, below what the column shows, so it was hidden under the buttons. A tap where it should be landed on the buttons, nothing took the focus and no keyboard connection opened. Measured in a screen test at his size: on the second of three questions the box showed 0 of its height, and the window had no input connection after the tap. The box itself was fine. When it was in view it took typing through semantics, hardware keys and a soft keyboard's input connection with the keyboard up, in the test and on an emulator with Gboard, and Back and Next kept the words.
2. **The fix:** a tap that ticks "Other…" brings its whole box into view in the step's column. Nothing scrolls when a step is shown again with Other already ticked, when Other is unticked, on picking an option or while typing. The focus and the keyboard are left alone: the box is tapped to type, as before.
3. **Through the sealed folder.** The card is nebrio-clean `transcript-asks` ("The chat's cards, its approval card and the working panel, written anew"), so the change is its CHANGE-4, in functional terms, with the usual SAFETY lines. The run's log shows each file it read or wrote under `/job`, and no `claude`, `/opt`, `curl`, `wget` or real `/home` command. Its edits were heredoc scripts on its own files. The writer saw its two new tests fail before changing the card. `ApprovalCard.kt` and its tests (`desktop/.../ui/chat/ApprovalCardTest.kt`) came in with only their `package` and `import` lines changed. The same copy of the previous version gave today's files byte for byte first.
4. **Tests:** `QuestionOtherTest` on the phone (the owner's size, three long questions: the box shown whole, focused by a real tap, typed into through the input connection with a 330dp keyboard, the words drawn in its pixels, all sent as typed; it failed at step 2 before the fix), and the sealed tests in `:desktop` (the box inside the column's visible bounds on a later step and on one question, which failed before; no scroll on a step shown again; the words still the answer).
5. **Not proven:** the owner's own Samsung and its keyboard (none on this machine). TalkBack. A box at its 4-line height on a short phone with the keyboard up.

## Removing what's still the original's (owner, 2026-11-15)

The licence audit of 2026-11-15 found text and tests still carrying the original project's words. The owner
approved its first and cheapest step: delete what isn't needed instead of rewriting it, after checking that
nothing still in use goes with it.

1. **Dead docs are gone.** `docs/ON-DEVICE.md`, and `spec-files.md`, `spec-providers.md`, `spec-voice.md` and
   `plan-after-oct-21.md` in `docs/specs/`: research and plans for things the app no longer has or never built.
   PLATFORMS.md loses its research (the short answer, sections 0 to 4 and their sources) and keeps the owner's
   parts. DESIGN.md loses "Mac menu bar and mini app", "The Lens guide" and "Lens (G2)". LATER.md loses rows L1
   to L94, and their numbers aren't used again. Git history keeps all of it.
2. **This file's log up to 0.2.0 is now a summary,** "Before the fork (summary)" at the top: the rules from it
   the app still follows, in our own words, checked against the code. The few lines the owner had added inside
   that log (several servers, dictation) are in it too. Later sections that pointed at a removed one now say
   what they meant, and so do the code comments and docs that did.
3. **Original tests that clean suites cover are gone.** Each case was matched to a clean test first. In the
   daemon: `battery`, `reboot`, `usage-screen`, `providers-store`, `balance`, `restart`, `changes`, `util`,
   `provider-env`, `dedup`, `pair`, `holder-exit`, `holder-move`, `http`, `platform`, `mode`, `model`, `models`
   and `codex`. In `:shared`: `LanRouteTest`, `LocalFirstTest`, `RouteRecheckTest`, `PairLinksTest`, `CsrTest`,
   `ConnLogTest`, `ModelCatalogTest`, `UpdatePolicyTest`, `ProjectPickTest`, `NewSessionMemoryTest`,
   `ProvidersTest`, `CodexTest` and `SessionBusyTest`. `DataTypesSessionTest` gained one case so the last could
   go: a session still starting counts as busy, and a Monitor never outranks an ask. `docs/FEATURES.md` names
   the covering tests.
4. **Kept, until their code is rewritten:** a file with any case no clean test checks stays whole. In the
   daemon: `account`, `agents`, `chat`, `codex-only`, `codex-units`, `files`, `lan`, `linux-fixes`, `normalize`,
   `sdk`, `sdk-missing`, `usage-merge`, `usage-probe`, `usage-probe-pace`, `usage-rate` and `wsl`. In `:shared`:
   `OfflineQueueTest`, `HistorySearchTest` and `ReplacePairingTest`. Most of what they alone check is code
   that was never rewritten (`usage-rate.ts`, `sdk.ts`, `commands.ts`, `rewind.ts`, `todos.ts`,
   `term/hidden.ts`, `HistorySearch.kt`, `Navigation.kt`'s `replacesAnother`, `Attachments.kt`'s
   `AttachDrafts`, the install script) or the local-network listener.
5. **Fixtures:** the copies of the usage screens that only the deleted test read went from
   `daemon/test/fixtures/usage-screens/`. The three still read by the kept probe tests stay there, and the
   sealed probe keeps its own copies.
6. **Not deleted, and why.** The root `Dockerfile` stays: `scripts/test-linux-docker.sh` builds it, and the
   Docker route in INSTALL.md and LINUX.md uses it. The daemon-lan job's own tests weren't brought in: they
   talk to stand-in hosts with test controls (`standInLogged`, `standInSaved`, `standInBroadcasts` and the
   rest) that the daemon's real modules don't have, so they can't run against the repo's code with only their
   import lines changed.
7. **From now on, rewrites are specified by behaviour and the Console look.** Their pictures are recorded
   afresh, not matched to the old ones pixel for pixel. A spec never copies the original's code, constants,
   comments or internal names: it says what the app does and how it should look.

## CTX from the window Claude Code reports (owner, 2026-11-15)

The owner, on a session's context figure: it "is different and jumps up and down" every time he opens a session.
Offered ways to fix it, he chose "Learn windows": the daemon keeps the window Claude Code's own status line
reports for each model and uses it for every session of that model.

1. **The causes, each shown by a test that failed before the fix** (`daemon/test/ctx-window.test.ts`):
   - **Fable 5.2 wasn't in the model table.** With no fresh status line (older than 6 hours, or none), its window
     was guessed at 200,000, while Claude Code says 1,000,000. The same session read 15% or 75% depending on the
     status line's age, and dropped when its prompt passed 200,000.
   - **SDK-run sessions divided by a fixed 200,000** (`runner/stream.ts`) for the record's `contextPct`, which
     the desktop's Home cards show. An Opus 5.5 session at 300k read 100% there and 30% in its strip.
   - **The 8 MB read mattered.** The first look at a transcript over 8 MB took the context from a reply in its
     first 8 MB, then caught up over the next calls: a 10 MB test transcript read 1,000 tokens first, not its last
     reply's 150,000.
2. **The window rule**, the same for the strip (`/usage`) and the record: the session's own status line when it's
   fresh and of the same model (`exact` true, and only then); else the learned window for the model, when it's
   at least the prompt (a `[1m]` session tries `<model>[1m]` first); else the table; else the old fallback.
3. **Learned windows** are kept in `<support>/context-windows.json`: at most 64 models, written atomically
   (mode 0600) only when something changes, read once with every entry checked. They're learned from the asked
   session's status line on each look, and from the whole status line folder on the first look and then at
   most once a minute (only changed files, at most 2,000, none over 1 MiB). When two files disagree, the newer
   one wins. A broken or unwritable file is never an error.
4. **Fable 5.2 is in the table** with its 1,000,000 window and its name. Its prices aren't known, so the table
   can now hold a model with no price, and its cost stays unpriced exactly as before.
5. **A long transcript's first look** also reads its last 8 MB while catching up, for the model and the
   context only. The totals still come from reading from the start, so nothing counts twice.
6. **Through the sealed folders.** `usage-session` CHANGE-2 and `runner-server` CHANGE-1 (nebrio-clean),
   specified by behaviour, with the usual SAFETY lines. Each writer saw its new tests fail first (usage-session
   17 new tests, runner-server 4 new and 1 changed). Every Read and Write in both runs' logs was under `/job`,
   and no command ran `claude`, `/opt`, `curl` or `wget`. The `claude` matches in the logs were test model ids. Both
   copies first reproduced today's files byte for byte (25 files). After copying, the sources are identical
   and the tests differ only in import lines. Hand-written, fresh against the sealed APIs: `session-usage.ts`
   names the windows file and adds `sdkContextPct`, which chooses the asked model as `/usage` does. One line in
   `runner.ts` hands it to the runner.
7. **The wire is unchanged.** `context.exact` still means "from this session's status line". A learned or
   table window is `exact: false`.
8. **Not proven:** the owner's phone and desktop on his real sessions. Fable 5.2's window is the 1,000,000 the
   owner's status lines report, not from a published table. A last reply line over 8 MB isn't seen by the
   first look (it catches up as before).
## A roomier session sheet (owner, 2026-11-15)

The owner, on the sheet's BTW tab: "there's not really a whole lot of room here make the top and bottom padding of the
tabs a little bit smaller also the buttons for the by the way just make them in line with the close button".

1. **Shorter tabs.** The tabs inside a box (the console kit's choices with `tabs = true`; only the session sheet uses
   them) draw 40 dp boxes instead of 48 dp, the word centred. Each still answers a 48 dp touch: it reaches 4 dp above
   and below into the 8 dp gap, so two lines' targets meet and never overlap. Two lines of tabs now take 96 dp, not
   104 dp. Widths and every line running the full width are as before (console-kit CHANGE-15, and CHANGE-16, which
   fixed CHANGE-15 drawing the second line's boxes only as wide as their words).
2. **BTW's buttons in the Close row.** With BTW open, the row at the sheet's foot has the microphone at its start,
   then Ask and Close at its end; the tab keeps the questions and the box, and gains the room the buttons' own row
   took. What the box and the buttons share (the voice parts, whether a question is being sent, the asking) is made
   by the sheet while the tab is open (`rememberBtwBox`). Every other tab keeps Close alone at the end.
3. **Tests:** desktop ConsoleKitTest (40 dp drawn boxes measured by pixels in 48 dp targets, lines 8 dp apart with
   targets meeting, a tap in the reach, long labels wrapping, every line full width by pixels, `tabs = false`
   unchanged); screens/BtwTabTest.askSitsInTheCloseRowUnderTheBox (`btw_close_row`) and
   otherTabsKeepCloseAloneAtTheEnd. 21 pictures of the sheet and `kit_gallery_rows` re-recorded, each looked at.
4. **Not proven:** the owner's phone, with the keyboard up while typing a side question.
## The SDK loader, the "/" list, Rewind, the to-do list and the spend rate, written anew (2026-11-16)

The owner: "everything just do the rest". Five daemon files were still mostly the original's code lines:
`sdk.ts` (97%), `commands.ts` (58%), `rewind.ts` (50%), `todos.ts` (85%) and `usage-rate.ts` (87%), 178 of 252
lines over 25 characters. They're now three pieces written in the sealed sandbox from behaviour-only
descriptions that said nothing there may run `/opt/claude` (nebrio-clean `sdk-server`, `rewind-todos`,
`usage-pace`), copied in with only their `import` lines changed.

1. **The pieces.** `sdk-server`: the loader (`sdk.ts`, at its own path), one shared helper that starts Claude Code
   through the SDK with no prompt, asks it things and always ends it (`sdk-query.ts`, `withQuietProcess`), and the
   "/" list with the command words (`commands/`). The "/" list, the MCP probe (`mcp-probe.ts`) and the SDK's usage
   call (`usage-api.ts`) all use that helper now; in the last two only the runner changed. `rewind-todos`: the
   to-do list (`todos.ts`, at its own path) and Rewind (`rewind/`). `usage-pace`: the spend rate (`usage-rate.ts`,
   at its own path). The SDK's types were a types-only stand-in written fresh for the job; the command names are
   Claude Code's, given as alphabetical tables.
2. **Hand-written connecting files:** `commands.ts` and `rewind.ts`, written against the pieces' hosts. They hand
   the pieces the daemon's functions and keep every name callers import, so no caller changed. `rewindTo` keeps an
   optional fourth argument that stands in for the three ways of stopping a session, for the two older tests kept
   below. Neither file has a line that matches the original.
3. **What stayed the same:** the refusal and its words (409 `sdk_missing`), the state's 5-second look, `wanted` from
   `sdk-version` or the lockfile, a broken copy loading afresh; the "/" list's options, 20 s, 3 s for MCP prompts,
   3 s for the plan, 5-minute cache, one ask per folder, what's left out and what opens in the terminal; Rewind's
   codes, words, order (the copy first, the stop within 20 s, the original hidden only when it stopped) and log
   line; the to-do rules; the rate's stretches, spans and rounding. The contract fixtures didn't move.
4. **The old tests ran first, unchanged, against the new code, and passed:** `sdk`, `sdk-missing`, `chat`
   (every to-do and Rewind case, with the real SDK's `forkSession`), `usage-rate`, `usage-merge`,
   `usage-probe-pace`, `contract`, `commands-order`, `mcp-guard-e2e`, `mcp-e2e`, `usage-api`. Then they were
   replaced by the sealed tests (229: sdk 96, rewind and to-dos 88, rate 45), in `test/sdk/`, `test/rewind/`
   and `test/usage-rate/`. `test/sdk/no-sdk-e2e.test.ts` was written blind from the protocol (it skips itself in
   the sandbox) and runs the real daemon without the SDK here.
5. **Each deleted case and what covers it now.** `sdk.test.ts`: missing → `sdk-loader` "a missing package is
   refused…" and `SdkMissingError`; fetched later → "a package that appears after a missing load…"; a broken copy →
   "an entry that throws on import…"; the pinned version → `sdkLoader: wanted` and `the entry file`; the daemon's
   own state → "sdkState() describes DAEMON_DIR" and no-sdk-e2e "it says the SDK isn't there". `sdk-missing.test.ts`:
   its three cases → no-sdk-e2e's four. `usage-rate.test.ts`: every case → `test/usage-rate/`. `usage-merge.test.ts`:
   the merge cases → `test/hub/usage/offer-usage` rows 4 to 9 and `screen-usage` (resets, floors, forced limits);
   the pace from /usage looks → `screen-usage` "the pace is pct + 0.5", `offer-usage` "taking calls recordReading
   with the pace" and `test/usage-rate/`. `usage-probe-pace.test.ts`: timing, back-off, staleness, the sweep,
   "Refreshing…" and the 5-hour limit → `test/usage/probe/when`, `probe-usage`, `run-probe`; working and other
   providers → `test/hub/records` "anythingWorking…". `chat.test.ts`: the to-do cases → `test/rewind/todos` and
   `test/hub/records/turn` "refreshTodo…"; the Rewind cases → `test/rewind/rewind`, with `contract.test.ts`'s
   real-SDK rewind, `test/hub/registry` rule 6 and lifecycle, `records` "removeRecord…" and rule 4, and
   `transcripts/discovery` "replaced ones left out".
6. **Kept:** in `chat.test.ts`, the session-usage cases (not this cluster) and two Rewind cases, "a rewind stops a
   claude agents job…" and "rewinding twice…": they also check `rewound.ts` (a new claude bringing a session back,
   the first id following a chain of rewinds), which no clean test covers.
7. **Small differences, none a person sees.** The quiet process ends the wait itself once its time limit passed
   and nothing answered the abort. A late time limit during the plan step answers the list it already has instead
   of 502. A fork that answers without a session id is `fork_failed`. A to-do item longer than 120 characters is cut
   by code points. A reading's non-finite time is ignored by the rate.
8. **How alike** (lines over 25 characters, whitespace-normalised, comments and imports aside, against the fork
   point): 70.6% before (178 of 252); after, 3.7% across the 11 files (21 of 574), none in either connecting file.
   What matches: exported signatures and types (`SdkState`, `SdkLoader`, `Todo`, `TodoStatus`, `RewindError`'s,
   `paceOf`'s), the two constants the descriptions fixed (`SDK_PACKAGE`, `SDK_VERSION_FILE`), and commonplaces
   (`const FRESH_MS = 5 * 60_000`, `timer = setTimeout(() => {`, `for (let i = 0; i < n; i++) {`). `mcp-probe.ts`
   and `usage-api.ts` went from 17 to 7 matching lines.
9. **The sealed runs' logs** (four: three first runs and `sdk-server` CHANGE-1, which only completed a test's
   stand-in `initialize` answer for the real SDK's wider type) show every file each read or wrote inside its own
   folder and no command that runs `claude`, `curl` or `wget` or reads `/home/sealed/.claude`. The first run read
   its own task's output under the sandbox's `/tmp`, listed its home folder's names once, and printed the
   types-only stand-in.
10. **Licence notices:** the five files at the original's paths got the notice line from
    `scripts/license-notices.sh --fix`; the pieces are new and have none.
11. **Not proven:** a real phone's "/" list, Rewind and to-do list through the new code (the routes ran with the
    real SDK and the stand-in Claude Code), a real subscription's pace, a Mac.
## Model names, the matcher, History's search, notices and the server's word, written anew (2026-11-16)

The owner: "everything just do the rest". Eleven files that had moved into `:shared` and `:sharedui` without
being rewritten, and that earlier sealed jobs had been handed as finished host code, still carried the
original's code: `ModelNames.kt`, `Fuzzy.kt`, `ModelWeeks.kt` and `ModelWeekMeters.kt` (all but the last
100% the original's lines), `HistorySearch.kt`, `Notices.kt`, `Incidents.kt`, `ComputerWords.kt`,
`SpokenHours.kt` and `DayClock.kt`. They are now four pieces written in the sealed sandbox from descriptions of
behaviour only (nebrio-clean `shared-models-words`, `shared-history-search`, `shared-notices`,
`shared-words`), under the 2026-11-15 rules: no code, expressions, comments, internal names, constants beyond
the contract, test cases or fixtures of the original in any description, and stand-ins of the host's types
written fresh. Copied in with only their `package` and `import` lines changed.

1. **Four pieces, one after another.** The model words and the matcher went together (`ModelWeekMeters` with
   them, as it only lays out the kit's meter from `ModelWeeks`' rules); History's search second, given the
   finished `Fuzzy.kt` as host code, since it is built on it; the notices and the account's words third; the
   server's word, the spoken and short counts, the day clock and the think-twice stories last. Every public
   name, signature, stored key (`updateNoticed`, `accountNoticed`, `serverUpdateFailNoticed.<server>`,
   `computerPlatform`) and wire field is as before, so no caller changed and nothing was written by hand.
   `res/raw/incidents.json` and `docs/specs/incidents-sources.json` are content and weren't touched;
   `Incidents.kt` only reads them.
2. **The original tests are gone, each case covered first:** `ModelNamesTest`, `ModelWeeksTest`,
   `ComputerWordsTest` and `HistorySearchTest`. Their cases map to `ModelWordsChipTest`, `ModelWordsSameTest`,
   `ModelWordsWeeksTest`, `ModelWordsWeekdayTest`, `WordsForServerTest`, `HistoryFind*Test`, with
   `DataTypesSessionTest` for what History lists (`Session.inHistory`) and `ContractTest`/`StateUsageTest` for
   `Wire.usage` handing its `models` over. The sealed tests (371: `ModelWords*` 67, `HistoryFind*` 79,
   `NoticeWords*` 151, `WordsFor*` 74) are in `:shared`'s `commonTest`, so they run on the desktop JVM and on
   Android's host test. `docs/FEATURES.md` names them.
3. **Differences on purpose, none a person should notice in use.**
   - The matcher's scores are new numbers (`Fuzzy.STRONG` is 1000, not 300); the five kinds of match keep
     their order, and scattered letters now always score below `STRONG`, however long the word (before, a
     scattered match of more than about 20 letters at word starts could count as strong).
   - `ModelWeekMeters` stacks its meters in a `Column` of its own, and its default gap is 12 dp (was 14). Its
     one caller, the session's usage breakdown, already passes 12 dp, so only the test picture moved.
   - History's merge adds a session the server found once even if the server names it twice.
   - The failed server update's line treats a reason that is blank or only dots as no reason.
   - `PutAway` forgets dismissals once they can no longer quieten anything.
   - `compactCount` and `groupedCount` handle `Long.MIN_VALUE` as a number like any other.
   - `IncidentList.parse` refuses a number where text is required on every platform (Android's `org.json`
     used to turn it into text); the shipped file has only text.
4. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports
   aside, against the fork point's same file, or the whole fork point for `SpokenHours.kt` and `DayClock.kt`):
   before 170 of 317 (53.6%), after 46 of 484 (9.5%). `ModelNames.kt` 100% → 11.1% (5 of 45: the signatures,
   the four families and the blank guard), `Fuzzy.kt` 100% → 13.5% (signatures, the separators the
   description fixes, `keepStrong`'s filter), `ModelWeeks.kt` 100% → 29.4% (the data classes, `Trail`'s cases,
   signatures, the label guard), `ModelWeekMeters.kt` 54.5% → 16.7% (two lines: the empty guard and the
   spacer), `HistorySearch.kt` 33.3% → 9.4%, `Notices.kt` 31.7% → 5.3% (the five fixed addresses and ids),
   `ComputerWords.kt` 41.7% → 6.7% (the stored file and key, the state line, `reword`'s signature),
   `Incidents.kt` 76.9% → 5.9%, `SpokenHours.kt` 28.6% → 3.0%, `DayClock.kt` 37.5% → 21.4% (three `java.time`
   lines). The new tests: 6 of 1,542 lines (0.4%), each a one-line idiom.
5. **Licence notices:** the files that sit where the original's were keep the notice line, the one line
   besides `package` and `import` that differs from what the writers wrote; `SpokenHours.kt`, `DayClock.kt`,
   `Incidents.kt` and the tests are new and have none.
6. **The sealed runs' logs** (four runs) show every file each read or wrote inside its own folder and no
   command that runs `claude`, `/opt`, `curl`, `wget` or `git`, or reads `/home/sealed/.claude`.
7. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`,
   `:shared:desktopTest` (2,533) and `:desktop:test` (2,216, one skipped) pass. One picture changed,
   `home_model_weeks`: the meters sit 2 dp higher (the 12 dp gap); the words, chips and bars are the same and
   readable; re-recorded, after which `:app:testDebugUnitTest` with `:app:verifyRoborazziDebug` passes (1,665).
   `:shared:testAndroidHostTest` (2,533) failed once on `LiveHubConnectingTest.beforeTheFirstSnapshotTheHub…`
   ("nothing is asked before start()") at a load of about 36; it isn't on the known-flakes list, it passed on
   the desktop target in the same run, and it passed three times in a row run alone. Nothing it checks reads
   the files rewritten here, but that it was only the load is not proven. The daemon is unchanged and wasn't
   run.
8. **Not proven:** the new rewording, counts and clock on a real phone's locale data (the JVM's CLDR data is
   what the tests ran on), and the stored keys read back from a phone that ran the old code (the tests write
   the same keys themselves).
## The phone app's shell and its platform seams, written anew (2026-11-16)

The owner: "everything just do the rest". The licence audit of 2026-11-15 listed the phone app's shell and its platform seams among the code never rewritten: `ui/App.kt`, `MainActivity.kt`, `data/HubViewModel.kt`, `ui/settings/SettingsJump.kt`, `HypernovaApp.kt`, `BootReceiver.kt`, `ConnectionService.kt`, `data/AndroidPlatform.kt`, `data/Picked.kt` and `data/ComputerResources.kt`. Together 346 of their 672 code lines over 25 characters still matched the fork point's code (51.5%; `Picked.kt` 97.8%, `ConnectionService.kt` 80.8%, `MainActivity.kt` 71.4%). They are now four pieces written in the sealed sandbox, from descriptions of behaviour only (no code, comments, internal names, constants or test cases of the original, and fresh stand-ins for the host), each saying that nothing there may run `/opt/claude` (nebrio-clean `shell-platform`, `shell-viewmodel`, `shell-entry`, `shell-app`), run one after another and copied in with only their `package` and `import` lines changed. A change to any of them is a `CHANGE-n.md` there, never an edit here. Nothing is hand-written.

1. **Four pieces, by responsibility.** `shell-platform`: the seams (`AndroidPlatform.kt`), reading a picked file and the previews (`Picked.kt`), and the computer's wording of Android's text (`ComputerResources.kt`). `shell-viewmodel`: the screens' root state (`HubViewModel.kt`) and the Settings jump (`SettingsJump.kt`). `shell-entry`: what Android starts, `HypernovaApp`, `MainActivity`, `ConnectionService` and `BootReceiver`. `shell-app`: the root composition (`ui/App.kt`). The Android pieces were compiled against Android's real `android.jar` and androidx.core, compile-only, and keep every decision in a plain package of their own, tested on the JVM: `data/phone/` (which network change is news and the network's words, the device's name, which lines reach the debug log, a picked file's name, which pictures are re-encoded and at what size, the rewording, the caches) and `entry/` (what an arriving intent does and whether it's consumed, the command entrance, the background link's notification, the service's and the boot receiver's rules, the notification permission's ask). The view model and the root ran on the JVM and on Compose for desktop against stand-ins of the data layer, the screens and androidx (`ViewModel`, `viewModelScope`, `BackHandler`); the stand-ins were checked by compiling the original `App.kt` against them in a scratch folder outside every job.
2. **Kept as they were, as installed phones need:** every manifest class name (`HypernovaApp`, `MainActivity`, the alias `AppCommands`, `ConnectionService`, `BootReceiver`), the command actions and extras the app's notifications, widget and shortcuts carry, `ACTION_DISCONNECT`, the preference files by their own names, the keystore alias and the key's kind, the foreground service's type, and every public and internal name and signature callers use, so no caller changed. `AndroidUiPlatform.strings()`'s caching fix is untouched: `Context.strings` still gives words that can tell a time (`UiPlatformStringsTest` passes). `ComputerResources.wordedFor` had no caller and is gone.
3. **Two changes went through the sealed folders.** `shell-platform` CHANGE-1: the retry alarm's tag held the word "nebrio", which the copy refuses; it's now `hn.retry`. `shell-entry` CHANGE-1: the stand-in `UpdateState` had a simpler shape than the host's and one test named the sandbox's own class, so two of the rules' tests couldn't run in the app; the stand-in was corrected and the tests now use the host's shapes. No main code changed in it.
4. **Tests.** The old tests ran unchanged and pass: `ConnectionServiceTest`, `IntentGuardTest`, `OfferLinkTest`, `SettingsNavigationTest`, `SettingsTabTest`, `ShareTest`, `PickedTest`, `DeviceCertStoreTest`, `StringsTableTest`, `DebugLogSectionTest`, `UiPlatformStringsTest`, `CoreServersTest`, `AllServersSettingsTest`, `NotifyActionsTest`, `WidgetSyncTest`, `NewSessionSheetTest` and the rest. The rules' own tests that use nothing of the stand-ins came in with their code and run in `:app`'s unit tests: `Seam*Test` in `data/phone` (119), `Entry*Test` in `entry` (49) and `SettingsJumpTest` (8). The rest stay in their sandboxes as the writers' proof (platform 137, view model 73, entry 86, root 107), because they drive the stand-ins.
5. **Differences, none meant to be seen.** The chart behind the onboarding is dimmed while a server is being added or paired from Home (it stayed full there). A device with no maker's name is named by its model alone, with no leading space. An intent through the command alias that is also a pairing link no longer switches the computer on screen (nothing sends one). The background notification's first update isn't posted when it says the same as the notification the service started with. A failed preview's exception, not only a failed answer, becomes its toast. Home's saved-state key per computer is a hash of the pairing that keeps the token out of saved state.
6. **Pictures:** none changed (`:app:verifyRoborazziDebug` passes): the root draws only the host's pieces, and no picture test draws the root.
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against every Kotlin and TypeScript file of the fork point, since four of the ten weren't there): before 346 of 672 (51.5%); after, the ten files 103 of 727 (14.2%), and 108 of 1,018 (10.6%) with the rules' new files in `data/phone` and `entry` (5 of 291). By file: `App.kt` 39.1% → 11.5%, `MainActivity.kt` 71.4% → 29.2%, `HubViewModel.kt` 54.1% → 27.8%, `SettingsJump.kt` 66.7% → 12.5%, `HypernovaApp.kt` 33.3% → 20.0%, `BootReceiver.kt` 80.0% → 33.3%, `ConnectionService.kt` 80.8% → 16.3%, `AndroidPlatform.kt` 37.8% → 5.1%, `Picked.kt` 97.8% → 12.5%, `ComputerResources.kt` 60.9% → 13.6% (the small files are a handful of lines: `BootReceiver.kt` is 2 of 6). What matches is the contract: the classes' and overrides' signatures, the command actions, the screens' calls the wiring fixes (`ToastHost(vm.toast, onDismiss = vm::dismissToast)`, `nav.push(Route.Files(root, title))`), the edge-to-edge and cutout calls, the keystore's builder call, Android's callback signatures, and one-line commonplaces (`val scope = rememberCoroutineScope()`, `} catch (e: CancellationException) {`). A few internal names came out the same by chance (`pairJob`, a ten-second constant's name in `SettingsJump.kt`); the descriptions named neither.
8. **Licence notices:** the six files that sit where the original's were keep their notice line, the one line besides `package` and `import` that differs from what the writers wrote. `scripts/license-notices.sh --fix` also gave `shared`'s `data/Attachments.kt` one: with `Picked.kt` rewritten, git's rename detection now pairs the original's attachments file with it. The new files have none.
9. **The sealed runs' logs** (six runs) show every file each read or wrote inside its own folder and no command that runs `claude`, `/opt`, `curl` or `wget`, reads `/home/sealed/.claude` or names a real `/home`; the only flags were a test's made-up address (`https://$name`) and a heredoc that appended to the job's own NOTES.md, quoting the app's class name.
10. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`, `:app:testDebugUnitTest` (1,841), `:app:verifyRoborazziDebug` (no picture changed), `:shared:desktopTest` and `:shared:testAndroidHostTest` (2,185 each), `:desktop:test` (2,216, one skipped) and `:app:checkRuntimeClasspath` pass with no failure. The daemon is unchanged: `tsc` passes and `npm test` gave 4,348 of 4,349 with one skipped. Earlier targeted runs while the pieces came in had `SettingsTabTest` fail 20 times with `BindException` on its port (a known flake while something else held it); it passed in the next run and in the full run.
11. **Not proven:** a real phone (Android's real network callbacks, VPNs and Data Saver, the keystore, the photo picker and HEIC photos, a real boot and a real update of the app, the foreground service on Android 14 and up, edge to edge and the cutout), TalkBack, and the owner's small text size on the root's layers.

## The box's internet: open, local addresses refused (owner, 2026-11-16)

The owner, on what the box is for: "I just wanted to make it as secure sandbox for agents to be running but then it's still can connect to the app on my phone or an app on the computer ... and then also internet service". On how: "I don't want to explicitly for just my home network so I want to make it pretty generic", and "I want to keep this simple". This amends "The box" (2026-11-11), point 8: the allowlist was too narrow for research, web pages and package installs. Built in `scripts/box-firewall.sh` and `scripts/box-entrypoint.sh` (docs/LINUX.md, "The box"; docs/SECURITY-MODEL.md, "The box").

1. **The default is `internet`.** Out to any public IPv4 address, on any port. Refused at once (an ICMP reject, so nothing hangs): `10/8`, `172.16/12`, `192.168/16`, `169.254/16` (a cloud's metadata service among them), `100.64/10`, `127/8` off the box's own loopback, `0/8`, `224/4` and `240/4`; and the Docker gateway and every network the container is on, read from its routes at start, whatever range Docker gave them. So the box reaches neither the computer it runs on, nor its LAN, nor other containers.
2. **Generic, as he asked.** These are the standard private and special ranges and what the container's own routes say; nothing names one network. A LAN or host with a public address of its own is reached at that address as from anywhere, which is the internet he asked for.
3. **DNS only to the container's own resolvers,** as before: the `nameserver` lines of its `resolv.conf` (Docker's `127.0.0.11` on a network of your own, the host's servers on the default bridge, which may be private addresses: port 53 only), and on a network of your own the servers Docker forwards to (its `# ExtServers:` line), in case Docker asks them from the container. Port 53 to anything else is refused. IPv6 stays dropped: nothing needed it.
4. **Inbound is unchanged.** The local route's port comes in, and replies to it go out before any refusal, so a phone or the desktop app pairs and connects as before. The daemon still lets in only private sources there.
5. **It still refuses to start without NET_ADMIN** rather than start open, and it checks itself at start: a try at the gateway must be counted by its own reject rule, or the box doesn't start. A public site answering is only a note (offline, it doesn't).
6. **The allowlist stays,** as it was, as `HYPERNOVA_BOX_NETWORK=allowlist`, with `HYPERNOVA_BOX_ALLOW`; `open` still goes without a firewall. Any other value and the box doesn't start, saying which there are.
7. **What it means for safety:** with the whole public internet open, anything the box can read (the repository, the token, the copied configuration) a bad prompt can send to any site, where the allowlist limited that to allowed hosts. The box's walls are now its own files and the local network.
8. **Tried** by `scripts/test-box.sh` (Docker, x86_64, 2026-11-16, 60 checks): by default example.com and Anthropic's API answer; the gateway at a port published there, another container, `192.168.0.1`, `169.254.169.254` and DNS to another server are refused, each try counted by the box's own reject rule, while a box with no firewall reached the same gateway port and container; the published local-route port answers from the host and a stand-in phone pairs; on a network of its own, names resolve through `127.0.0.11`, example.com answers and both gateways are refused; the allowlist mode passes its old checks; an unknown mode and a missing NET_ADMIN refuse to start.
9. **Not proven:** a real phone or desktop app pairing to a real box through a published port on a LAN address (the test pairs over the box's loopback and reaches the published port from the host's loopback); a real token and a real model (`scripts/test-box-token.sh`, the owner's to run); a host whose Docker forwards DNS to LAN servers (this one forwards to the host's own resolver, so the `ExtServers` rule wasn't exercised); IPv6 networks; arm64.

## The phone's key is never replaced after a failed read (owner, 2026-11-16)

The rewrite of the phone's platform seams kept the original's rule that a failure reading the phone's key from
Android's keystore counts as no key, so the next certificate request made a new key under the same alias and
overwrote the old one: every paired server's certificate for the phone would stop working. Asked, the owner chose the
suggestion: "do the suggestion".

1. **A new key only when the keystore clearly holds none:** it loads, says it has nothing under the alias, and only
   then is a key made, as before (same alias, kind and curve).
2. **A failed read is tried three times** (about 100 ms, then 300 ms apart). Still failing, the request throws "the
   phone's key couldn't be read" and nothing is made, deleted or written. The certificate request fails as any other
   failure does: logged, the local route held, the other route used, and asked again later. An entry under the alias
   that isn't a private key with a certificate is never replaced either; unpairing (which deletes the key) clears it.
3. **No note on screen** for now, to keep it small: the failure shows in the phone's log.
4. **Through the sealed folder:** shell-platform CHANGE-2. The decision is a JVM-tested rule (`phone/KeyRules.kt`,
   SeamDeviceKeyTest, 8 cases against a stand-in keystore); `AndroidPlatform.kt` only translates. Copied in with only
   package, import and notice lines changed; the run's log shows every path under its folder.
5. **Not proven:** a real keystore failing on a real phone.

## The Linux install, the server package, the image and their end-to-end tests, written anew (2026-11-16)

The owner: "everything just do the rest". The licence audit of 2026-11-15 listed the Linux scripts among the
code never rewritten: `scripts/install-linux.sh`, `pack-linux.sh`, `docker-entrypoint.sh`, `test-linux-systemd.sh`,
`test-linux-docker.sh` and the root `Dockerfile` (79% to 100% the original's lines), plus the Node.js download
copied into `install-macos.sh` and the helpers copied into `test-server-deb.sh`. Two of them are live:
`pack-linux.sh` builds the server package every release and the owner's own deploy installs, and
`install-linux.sh` is what setup's packages and the server's own update run. They are now three pieces written
in the sealed sandbox from descriptions of behaviour only, each saying nothing there may run `/opt/claude`
(nebrio-clean `linux-install`, `linux-pack`, `linux-tests`), run one after another and copied in unchanged but
for the licence notice line.

1. **Three pieces.** `linux-install`: `install-linux.sh`, and the Mac's Node.js step as a fragment pasted in place
   of `install-macos.sh`'s (the rest of that file, the owner's, is untouched). `linux-pack`: `pack-linux.sh`,
   `docker-entrypoint.sh` and the `Dockerfile` (with CHANGE-1: the printed path is the logical one, as before, and
   arguments are ignored, as before). `linux-tests`: a new shared library, `scripts/test-lib.sh`, and the two Docker
   tests on it. The descriptions fixed what callers and people see (flags, exit codes, the commands run, paths,
   files and modes, the `HYPERNOVA_*` variables, the archive's layout, the image's settings) and the words that a
   test, a doc or code checks; everything else the writers worded themselves.
2. **Words kept as contract,** because something checks them: the WSL note's (`daemon/test/wsl.test.ts` copies
   `say` and `wsl_hint` out of the script and runs them), `Installing system packages:`, `Downloading Node.js v…`,
   `didn't match nodejs.org's checksum`, `macOS 13.5 or later (this is …)` (`test-install-macos.sh` and the Docker
   tests), `no apt-get here: install these yourself, then run this again` and `installing packages needs root, and
   there's no sudo` (INSTALL.md), `install-linux.sh: unknown option … (try --help)`, and `Node.js <version> at
   <path>`. The `node_ok` line keeps its one-line shape for `daemon/test/node-floor.test.ts`. Reworded: the help
   (now the script's own text, no longer its header comment), the root, sudo, machine and OS notes, the other
   refusals, and the entrypoint's one line.
3. **Shown to behave the same.** The old and the new `install-linux.sh` ran side by side in a throwaway container
   with no network, with stand-ins for `uname`, `id`, `apt-get`, `sudo`, `curl` and `node`, in 55 situations (every
   flag, `--from` as a folder, a relative folder, the daemon folder, `.tar.gz`, `.tgz`, missing and wrong; root,
   sudo, other systems, WSL; missing packages with and without `apt-get` and `sudo`; Node.js recorded, on the path,
   downloaded, with a bad checksum, none for this machine, unreachable, failing its download or the floor; every
   variable). Exit codes, every command the stand-ins saw (the `apt-get` lines, the `curl` lines, the setup line),
   and the files left (paths, modes, contents) were the same in all 55; only the reworded lines differed. The
   package built from one tree by the old and the new `pack-linux.sh`: the same 307 entries, modes, owners (0/0),
   order and bytes, one line on stdout; built from the branch's start and from its end, only
   `scripts/install-linux.sh` differs. The `.deb` built on each has the same 316 files. The image built by the old
   and the new `Dockerfile` (`CLAUDE=no`): the same user, folder, entrypoint, command, health check and
   environment, and the same files under `/opt/hypernova` and `/home/hypernova`, but for `install.json`'s
   timestamp and `entrypoint.sh` now always 755 (it took the checkout's mode, 775 under a 002 umask).
4. **Small differences, none a person relies on.** The install script now removes its Node.js download folder
   when the download or unpacking fails (the exit status is still the failing command's), reads `/etc/os-release`
   without running it, takes the first line of `node-path`, and picks a `--from` archive's top folder by name. The
   packer refuses a `package.json` with no version line (it made `hypernova-.tar.gz`) and replaces the archive in
   one step. The Mac step removes its download folder on failure too.
5. **The tests.** The library has the checks' counting and words (`tl_pass`, `tl_fail`, `tl_has`, `tl_lacks`,
   `tl_end`), JSON reading, the systemd machine in a container (its image, start, boot wait, running as the user,
   the service's pid, health), a stand-in Claude Code and a holder's screen. `test-server-deb.sh` now uses it in
   place of its copies (hand-written: the `source` line, the machine's four lines, the stand-in's two and the
   renamed calls; none of its checks changed, and no line of it matches the original's but `ROOT=`). The two
   rewritten tests had gone stale before this: the old ones gave 25 of 30 (Docker) and 21 of 32 (systemd) on this
   branch (the pairing link's form, the version line they edited, Node.js 25, and sessions going to `claude
   agents`). The descriptions said what the product does now, so they check that. The systemd test's container
   now has a cgroup namespace of its own, as the `.deb` test's has (before it shared the host's), and
   `HYPERNOVA_SYSTEMD_PREFIX` names it.
6. **Runs, all with `hn-rw-linux` names, removed after:** `test-linux-docker.sh` 33 of 33, `test-linux-systemd.sh`
   38 of 38, `test-server-deb.sh` 139 of 139 on Ubuntu 24.04, Debian 12 and 13 (the old one, 49 of 49 on Ubuntu
   24.04), `test-install-macos.sh` 42 of 42 under this bash and under bash 3.2 (as before), `wsl.test.ts` and
   `node-floor.test.ts` 15 of 15.
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments included, against
   the fork point's same file; the library and the two copied-into files against the original's scripts): 500 of
   711 (70.3%) before, 42 of 1,020 (4.1%) after. `install-linux.sh` 91.6% → 3.1%, `pack-linux.sh` 79.2% → 0%,
   `docker-entrypoint.sh` 100% → 14.3% (`hypernova integrate`'s line), `Dockerfile` 88.9% → 20.4% (the `COPY` lines,
   the entrypoint and the health check, which the description fixed), `test-linux-systemd.sh` 98.6% → 1.5%,
   `test-linux-docker.sh` 91.2% → 0.5%, `test-lib.sh` 3.0% (an `ARG`, `PATH` and the stand-in's `auth` answer),
   `test-server-deb.sh` 17.1% → 1.6%, `install-macos.sh` 38.6% → 16.5%: what still matches there is outside its
   Node.js step (its options and `--from` handling, 15 lines), which this didn't cover.
8. **The sealed runs' logs** (four: three first runs and `linux-pack` CHANGE-1) show every file each read or wrote
   inside its own folder, except the first run's read of its own task's output under the sandbox's `/tmp`, and no
   command that runs `claude`, `/opt/claude`, `curl` or `wget` or reads `/home/sealed/.claude`; one command named
   `/home/hypernova` (a path in the `Dockerfile`, in a test of its own).
9. **Licence notices:** the six files at the original's paths got the notice line; `test-lib.sh` is new.
10. **Not proven:** a real Mac (the Mac step ran only under stand-ins, with bash 3.2), macOS's `tar` (the BSD
    branch only against a stand-in), WSL, arm64, a real release built by the workflow, and the owner's own deploy
    (the same `pack-linux.sh`, built here from the same tree).
## A session's helper agents, which agent leads, the chat's own calls and three small helpers, written anew (2026-11-16)

The owner: "everything just do the rest". The licence audit of 2026-11-15 listed seven files in `:shared`'s `data/` that
had moved from the original app without being rewritten, and that earlier jobs had been handed as host code: `Agents.kt`,
`AgentLead.kt`, `ChatRepo.kt`, `Attention.kt`, `TermTicket.kt`, `UsageRefresh.kt` and `Phrases.kt`. Together 129 of their
158 code lines over 25 characters still matched the fork point's same files (81.6%). They are now three pieces written in
the sealed sandbox from descriptions of behaviour only, under the 2026-11-15 rules (no code, expressions, comments,
internal names, test cases or fixtures of the original in any description; stand-ins of the host's types written fresh;
each description saying nothing there may run `/opt/claude`): nebrio-clean `agentsdata-board`, `agentsdata-calls` and
`agentsdata-helpers`, run one after another and copied in with only their `package` and `import` lines changed (and the
notice line where the original's file sat). A change to any of them is a `CHANGE-n.md` there, never an edit here. Nothing
is hand-written.

1. **Three pieces, by responsibility.** `agentsdata-board`: the board of a session's agents, workflows and background
   commands and the cards made from it (`Agents.kt`), and Claude Code's state on the server and the rule for which agent
   leads and how Codex's usage stands in for Claude's (`AgentLead.kt`). `agentsdata-calls`: the chat's own calls (usage,
   to-do list, rewind) and their readers (`ChatRepo.kt`), and asking for fresh usage (`UsageRefresh.kt`). `agentsdata-helpers`:
   the swiped-away cards' rules (`Attention.kt`), a list read as a phrase (`Phrases.kt`) and the terminal's socket address
   (`TermTicket.kt`).
2. **Kept as contract:** every public name and signature (the data classes' parameter order, which callers use
   positionally, and `TodoStatus`'s order), `AgentBoard` compared by identity with `without` of an absent agent giving the
   same board, `Attention.settle`/`forgetChanged` giving the very same map when there is nothing to do, and every wire
   field, read as `docs/PROTOCOL.md` and `protocol/fixtures` have them (the fixtures for the board, Claude Code, the
   session's usage, its to-do list, a rewind, the refresh and the terminal were copied into the jobs as data, and the
   jobs' tests read them as the host's tests do, from the classpath). `ChatRepo`'s `contextPct` is still exactly the host's
   `int` reading of `context.pct`, as the CTX fix of 2026-11-15 relies on (`ChatWireUsageTest.pctIsTheHostIntHelper`,
   `pctNotClampedNorWorkedOut`). No caller changed.
3. **The original tests are gone, each case covered first.** `AgentLeadTest` → `BoardLeadRulesTest.everyCombination`,
   `BoardLeadClaudeStateTest` (parse, `agents`), `BoardLeadCodexUsageTest` (the windows, the sun usage, signed out);
   its snapshot case → `WireCatalogSnapshotTest` and `ContractTest` (the snapshot's `claude`, `codex.min`, a missing or odd
   `claude`). `AttentionTest` → `HelperRulesAttentionTest`. `TermTicketTest` → `HelperRulesTermTicketTest`.
   `UsageRefreshTest` → `ChatWireTypesTest.due*`. `PhrasesTest` → `HelperRulesPhrasesTest`. `ChatTest.readsTheUsage` and
   `readsTheTodoList` (its other cases test the chat's own words and stay) → `ChatWireUsageTest`, `ChatWireTodosTest`. Three
   original tests of other code went with them, their cases already covered by the clean tests of that code:
   `AnswersTest` (the battery's low rule → `DataTypesItemsTest.battery`; thinking → `ItemsThinkingTest`,
   `ItemsCacheTest.thinkingStillRightWhenReused`), `ApprovalChangeTest` (→ `ItemsChangeTest`,
   `ItemsApprovalTest.changePassedThrough`, `closedBeforeBy`, `WireApprovalUsageTest`, `WireSessionTest.trueUnlessFalse`,
   `DataTypesSessionTest`) and `SessionsTest` (→ `WireSessionTest`, `WireHelpersTest.strMissingAndNull`,
   `DataTypesSessionTest.cutByRestart`). The new tests in `:shared`'s `commonTest`: `BoardLead*` 75, `ChatWire*` 39,
   `HelperRules*` 35. The calls' own tests through the stand-ins' hooks (`Sandbox*`, 38) stay in their sandbox; the calls
   against the real host are still `ChatRepoTest` and `UsageRefreshCallTest`, unchanged. `docs/FEATURES.md` names them.
4. **Differences, none a person should see.**
   - A rewind whose answer has a blank session id fails with the usual words (an empty id was taken before).
   - A refusal whose message is blank says the app's own words (404: the server is older; else: can't reach it) instead
     of an empty message. The chat's calls and the refresh catch `Exception`, no longer `Throwable`: a JVM `Error` is
     not turned into a failed result. The person's message is wrapped with the original failure as its cause.
   - A Codex window whose percentage is NaN reads 0 (it never comes from the wire, whose reader has no NaN).
   - The limiting Codex window is told by its slot, never by comparing objects: the same `Window` object in both slots
     (which the wire never makes) no longer counts as both limits.
5. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports aside,
   against the fork point's same files): before 129 of 158 (81.6%), after 42 of 218 (19.3%). `Agents.kt` 84.6% → 19.3%,
   `AgentLead.kt` 81.4% → 17.2%, `ChatRepo.kt` 68.8% → 19.0%, `Attention.kt` 100% → 23.5%, `TermTicket.kt` 100% → 20.0%,
   `UsageRefresh.kt` 100% → 22.2%, `Phrases.kt` 100% → 33.3% (one line of three). What matches is the contract: the
   signatures, the `Hub` properties (one-line delegations), the status words and their states, the data classes, the
   wire fields read, `catch (e: CancellationException)`. Some internal names came out the same by chance in one-line
   idioms (`val out = ArrayList<AgentView>()`, `titles` and `mine` in `workflowView`); no description named them. The
   new tests: 7 of 1,003 lines (0.7%), each a one-line assertion idiom.
6. **The sealed runs' logs** (three runs) show every file each read or wrote inside its own folder, and no command that
   runs `claude`, `/opt`, `curl` or `wget`, reads `/home/sealed/.claude` or names a real `/home`; the only flags were
   test data (a `claude-opus-…` model id, a made-up `/home/me/…` attachment path) and the word "which" in a comment.
7. **Copy check:** the mapping first reproduced `shared-notices`' copy byte for byte (`Notices.kt` and its two tests);
   after copying, each of the 7 files and 12 tests differs from its sandbox source only in `package`, `import` and notice
   lines.
8. **One change went through the sealed folder.** `agentsdata-calls` CHANGE-1: three `ChatWireTodosTest` cases failed on
   Android's host test only, because a test helper put a Kotlin list into a `JSONObject`, which Android's `org.json`
   keeps as it is rather than turning into a JSON list. The tests now build JSON lists as `JSONArray`; no main code
   changed (checked by checksum), and the run's log shows every path under its folder.
9. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`,
   `:app:testDebugUnitTest` (1,849), `:app:verifyRoborazziDebug` (no picture changed: nothing here draws),
   `:desktop:test` (2,222, one skipped) and `:app:checkRuntimeClasspath` pass. `:shared:desktopTest` (2,649) had one
   failure, `LanTrustSecurityTest.rule9_…` (an empty request log); it isn't on the known-flakes list and nothing it
   checks reads these files; it passed three times run alone and in the next whole `:shared:desktopTest` (2,649, none
   failed). `:shared:testAndroidHostTest` (2,649) had only the three cases CHANGE-1 fixed; after it the new tests and
   `ContractTest` pass on both targets (151). The daemon is unchanged: `tsc` passes, and `npm test` gave 4,559 of 4,561
   with one skipped and one failure, `status-details-e2e` (a known flake under load), which passed run alone.
10. **Not proven:** a real phone and a real server for the calls (the rewind, the usage strip, the refresh); those
    run against the real host only in `ChatRepoTest` and `UsageRefreshCallTest` with `FakeDaemon`, unchanged and
    passing.
## The widget and the notifications, written anew (2026-11-16)

The owner: "everything just do the rest". The licence audit of 2026-11-15 listed the phone's home screen widget and its notifications among the code never rewritten: `widget/WidgetModel.kt`, `WidgetSync.kt`, `WidgetViews.kt`, `Widgets.kt`, `WidgetListService.kt`, the widget's layouts, drawables, values and provider info, and `data/AndroidNotifier.kt`, `NotifyActions.kt` and `NoteNotifications.kt`. Their Kotlin was 260 of 755 code lines over 25 characters matching the fork point's (34.4%; `WidgetSync.kt` 61.3%), their XML 375 of 465 lines (80.6%). They are now two pieces written in the sealed sandbox, from descriptions of behaviour only (no code, comments, internal names, constants, test cases or fixtures of the original; fresh stand-ins for the host, with the host's own `AllowRule`, `TerminalAsk` and `NotifyButtons`, which aren't the original's), each saying that nothing there may run `/opt/claude` (nebrio-clean `widget-needs`, `notify-shade`), run one after the other and copied in with only their `package` and `import` lines changed (the resources as they came). A change to either is a `CHANGE-n.md` there, never an edit here. Nothing in the app's main code is hand-written.

1. **Two pieces, as the shell's were.** Each keeps every decision in a plain package of its own, tested on the JVM, and its Android files only translate, compiled against Android's real `android.jar` and androidx.core, compile-only: `widget/rules/` (when a picture is drawn, the alarm, a picture's time, forgetting answers, answering, what each tap and broadcast does, what every part of the widget shows, how a time reads) and `data/notify/` (each notification as data: its channel, words, colour, lock-screen form, buttons, id and request codes; what the receiver does with each intent and outcome; which notes are new). The stand-ins were checked by compiling the old files against them in a scratch folder outside both jobs.
2. **Kept as installed phones need:** the class names in the manifest (`SessionsWidget`, `WidgetActions`, `WidgetListService`, `WidgetTap`, `NotifyActions`), every public and internal name and signature callers and tests use, the channel ids (`approvals`, `sessions`, `connection`, `notes`; `automations` still deleted), every notification id (an approval's id's hash, a session's notice by computer, `CONNECTION_ID`, a note's), the alarm's request code and action (so a new install finds the old one's), the intent actions and extras, the `hypernova.kind` extra `cancelSilenced` reads, the `widget` preferences (`needs`, its JSON shape, `secretsChecked`, the old `model` key removed) and `notesShown` in `hypernova`. The words are unchanged (strings are a later job).
3. **Two changes went through the sealed folder** (`widget-needs`). CHANGE-1: `WidgetSync.redraw` and `tick` look for placed widgets each time, as the old code did: the description hadn't said so, and the app's `WidgetSyncTest` found that a widget placed after the app started followed nothing (three of its tests failed); a test also wrote a sandbox package name out in full. CHANGE-2: four things seen in the pictures (below).
4. **The look is the Console's** (the owner, 2026-11-15: pictures may change). The widget had no picture tests; `WidgetPictureTest` (written here, by hand: it only draws the copied views) records four, at the owner's small text size (0.85) on a 4-cell widget, and each was looked at. `widget_rows`: each session is a square box with a 1dp amber outline (grey when its computer is offline or not heard from yet), a reversed `ASK` tag (`WAIT` for a wait with nothing to answer here) before its name, what it waits on in amber with the project quiet after it, the command in a dark box, and square buttons 48dp tall: Deny an outline in red, Allow solid mint and wider, Open an outline. `widget_empty_offline` and `widget_empty_unpaired`: the header (`NEEDS YOU`, a rule, `Last updated`) over the empty list's two lines. `widget_preview`: the picker's preview, a header and one row. Everything is in the system's monospace (the app's fonts can't reach a launcher) at the Console sizes, nothing under 11sp; the card keeps the launcher's corner radius on Android 12 and up and is square below; inside, everything is square. CHANGE-2 fixed what the first pictures showed: the tag's word sat low in its box, a row whose answer was on its way lost its bottom room, the preview's words weren't all in the same face as the widget's, and the preview was cut at its default size (it now leaves out the computer's line). Notifications are drawn by Android: no picture.
5. **Tests.** The old tests ran unchanged and pass: `WidgetModelTest`, `WidgetSyncTest`, `NotifyActionsTest`, `NotificationControlsTest`, `ConnectionServiceTest`, `IntentGuardTest` and the rest. The writers' tests came in with their code and run in `:app`'s unit tests: `Needs*Test` in `widget` and `widget/rules` (143) and `Shade*Test` in `data/notify` (108).
6. **Differences, none meant to be seen besides the look.** A tap or a broadcast that can't tell whether the phone is locked counts it as locked (nothing is answered then; before, it answered). The kept model is the picture as drawn, so an approval already past its time isn't kept. The debug build's masking check runs on a thread of its own. `AndroidNotifier.kt`, `NotifyActions.kt` and the widget's files hold small internal helpers of their own (`managerOf`, `canPostOn`, `ListItem`, `StableIds` and the like); request codes are the writer's own, each distinct per notification, computer and button, and the connection's tap keeps code 1.
7. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports aside, against every Kotlin file of the fork point): before 260 of 755 (34.4%); after, the eight files 44 of 657 (6.7%), and 52 of 1,273 (4.1%) with the rules' new files. By file: `WidgetModel.kt` 14.8% → 4.1%, `WidgetSync.kt` 61.3% → 10.1%, `WidgetViews.kt` 19.6% → 1.8%, `Widgets.kt` 43.5% → 6.7%, `WidgetListService.kt` 0% → 11.1% (2 of 18), `AndroidNotifier.kt` 36.6% → 7.1%, `NotifyActions.kt` 38.6% → 18.8%, `NoteNotifications.kt` 40.0% → 0%. What matches is the contract: class and override signatures, the actions, extras, channel ids and constants the description fixed, the screen receiver's two actions, `sameContent`'s one-line body (the rule "equal once the time is left aside" has one way to write), and `R.drawable.ic_notification`. The resources: 299 of 490 XML lines match some line of the fork point's resources (61.0%, from 80.6%), every one Android's boilerplate (`<?xml …?>`, a namespace, one attribute such as `android:layout_width="match_parent"`); no comment, word or structure of the old layouts.
8. **Licence notices:** the files at the original's paths keep their notice line (`WidgetModel.kt`, `WidgetSync.kt`, `WidgetViews.kt`, `Widgets.kt`, `NotifyActions.kt`, `widget_sessions.xml`, `widget_sessions_info.xml`, both `widget.xml`), the one line besides `package` and `import` that differs from what the writers wrote; `scripts/license-notices.sh --fix` also gave one to `widget_tag_ask.xml`, which git pairs with an old drawable. `AndroidNotifier.kt` was the original's `Core.kt` moved; the new one isn't, and the script asks for no notice.
9. **The sealed runs' logs** (four runs: two first runs and two changes) show every file each read or wrote inside its own folder and no command that runs `claude`, `/opt`, `curl` or `wget`, reads `/home/sealed/.claude` or names a real `/home`; the only flags were the widget writer's heredocs and a `sed -i` on its own resource files, and a `cat` of its own background task's output under the sandbox's `/tmp`.
10. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`, `:shared:desktopTest` and `:shared:testAndroidHostTest` (2,533 each), `:desktop:test` (2,222, one skipped) and `:app:checkRuntimeClasspath` pass; `:app:testDebugUnitTest` and `:app:verifyRoborazziDebug` (2,105) pass after one fix of the new picture test (its "Last updated" read the wall clock; it now draws a fixed date in UTC, and was re-recorded and looked at). The daemon is unchanged: `tsc` passes and `npm test` gave 4,559 of 4,561 with one skipped and `usage-probe` failing, a known flake, which passes alone (8 of 8).
11. **Not proven:** a real phone and launcher (the widget's look on an OLED, the launcher's own clipping and fonts, resizing, a lock-screen widget, the alarm firing while asleep, a process the system killed), real notifications in a real shade (the lock screen's versions, Reply's spinner, buttons cut by Android, Android 12's unlock prompt), TalkBack on the new rows, and the desktop (which has neither).
## The theme, the frame, the meters and the small rules, written anew (2026-11-16)

The owner: "everything just do the rest". The licence audit of 2026-11-15 listed the "look leftovers" among the code never rewritten: on the phone `ui/theme/Theme.kt`, `ui/fx/Grain.kt`, `ui/fx/Scramble.kt`, `ui/components/Chrome.kt`, `Kit.kt`, `Banner.kt`, `Incidents.kt`, `ui/session/ChatExtras.kt` and `ui/onboarding/RouteChip.kt`; in `sharedui` `Pace.kt`, `Countdown.kt`, `FitRow.kt`, `Thinking.kt`, `ThinkTwice.kt`, `UsageMeter.kt` and `AgentWords.kt`; and the original tests `PaceTest`, `CountdownTest` and `RowFitTest`. Together 318 of their 415 code lines (76.6%) over 25 characters still matched the fork point's code. They are now four pieces written in the sealed sandbox from descriptions of behaviour and of the Console look only (2026-11-15 rules: no code, expressions, comments, internal names, constants beyond the contract, test cases or fixtures of the original, and fresh stand-ins for the host), each saying that nothing there may run `/opt/claude`: nebrio-clean `look-rules`, `look-meters`, `look-chrome` and `look-theme`, run one after another and copied in with only their `package` and `import` lines changed. Nothing is hand-written.

1. **Four pieces, by subject.** `look-rules`: the frame paces and the heat policy (`Pace.kt`), the countdowns and a duration in words (`Countdown.kt`), and the row that gives way (`FitRow.kt`), all pure rules with Compose's common API. `look-meters`: the usage meters, the thinking label, the think-twice card with the mode picker, and the agents' names, in `sharedui` over the kit (`PopupDialog`, `Segments`, `Button`, `kitLook()`). `look-chrome`: the phone's frame, the blurred edge bars over Haze, a pushed screen's bar (`ScreenScaffold`), the bottom room and the tabs' ask, the toast and the notice banner. `look-theme`: the theme (motion, heat, text size, selection colours), the film grain, a title's reveal, the incidents list and the route chip. The Android and Haze pieces were written against stand-ins of Android's, androidx's and Haze 2.0.1's own names, written fresh with their real signatures (read off the library's classes), and compiled against the real ones on the way in.
2. **Kept as they were:** every public and internal name, signature and default callers use (no caller changed), what TalkBack hears (the meter's one sentence, Back, Dismiss, the route said in words, "Read the story: …, opens in the browser"), the words, the frame rates and heat thresholds (as rules in the description), the countdowns' rounding and when they look at the clock again, the think-twice flow (it shows every time; with no case to tell Auto goes on and Bypass doesn't), the incidents read once per process, the grain's tokens from DESIGN.md (1.1dp cells, alpha up to 90/255, overlay, 0.32) and its moving layer that redraws nothing.
3. **Gone:** `ui/session/ChatExtras.kt` (`ChatQuickPrompts`, called by nothing) and Chrome's `sheetBlur` (called by nothing). `Incidents` has `internal var loaded` for tests, so `SheetMoreTest` and `NewSessionSheetTest` set the list through it instead of reaching a private field by reflection (their one changed line each).
4. **The look, by the Console design and the owner's small text size.** A pushed screen's title and subtitle wrap onto further lines instead of being cut (the subtitle was cut in its middle); its bar has a little more room above and below. The toast and the notice banner are square boxes in the Console look (the banner's kind a filled tag, its title and text wrapping whole, its outline in the kind's colour) instead of the rounded glass. The usage meters' labels are in the app's own case with no tracked capitals, quiet as keys, the percentage as the value, the bar's ends square. The route chip is a square chip in capitals. The edge bars' blur is a little stronger and darker (a 28dp radius and a 55% tint, against 22dp and 42%), and the still fill the same shape as before.
5. **Differences, none meant to be seen in use.** A meter's percentage no longer shows one less for a float just under a whole number (29%, not 28%, for 0.29). The toast is announced by TalkBack as it arrives (a polite live region). The banner springs back from a short drag rather than snapping. The heat policy treats an out-of-range status or previous level as the nearest level. `rememberCountdownNow` doesn't restart for a recomposition with the same moments.
6. **Tests.** The old tests ran first, unchanged, against the new code and passed: `PaceTest`, `CountdownTest`, `RowFitTest`, `UsageMeterTest`, `SheetMoreTest`, `NewSessionSheetTest`, `HomeMenuChangeTest`, `AgentSwitchSheetTest`. Then the first three were deleted, each case covered. `PaceTest`: the designed rates, battery saver, stepping down and the grain's rates → `PaceBudgetTest` (the tables, `batterySaverCountsAsWarm…`, `noPaceSpeedsUpAsHeatRises`, `grainRates`, `grainNeverAboveCalm`, `liveBlurOnlyBelowCritical`); the thermal status and the headroom's margins → `PaceHeatTest`; nothing reading, the first reader waking the clock, each pace at its own rate, a reader that stops, a pace waiting its frame, a held pace, the grain alone, beside a faster tick and held still → `LanesTest` (`nothingWanted…`, `firstWantWakes…`, `twoSecondsOfTicks…`, `laneNotWantedAgainGoesIdle`, `slowNotDueBesideLiveStaysWanted`, `rateZeroLaneNeverWakes…`, `grainAloneGetsEveryTick`, `grainBesideLive…`, `grainAtRateZeroNeverTicks`) and `GrainStepsTest`. `CountdownTest`: rounding up, two clocks agreeing, the minutes' edges, a finished countdown and several at once → `CountdownRulesTest`. `RowFitTest` (all four cases) → `FitRowChoiceTest`. The sealed tests of the pure rules came in to `:desktop` (`PaceBudgetTest`, `PaceHeatTest`, `CountdownRulesTest`, `CountdownWordsTest`, `CountdownNowTest`, `FitRowChoiceTest`, `FitRowLayoutTest`, 66), with `fx-ambient`'s own `LanesTest` and `GrainStepsTest` (13, the clock's lanes, which `PaceTest` also covered). The other pieces' tests (`look-meters` 76, `look-chrome` 52, `look-theme` 55) stay in their sandboxes as the writers' proof, because they drive the stand-ins.
7. **Two changes went through the sealed folders:** `look-rules` CHANGE-1: a test's `Strings` listed only the four duration keys in a `when`, which the host's `Str` (hundreds of keys) refuses; it now answers any other key. `look-theme` CHANGE-1: the grain's tile now comes from a fixed seed, so every process makes the same one and the screenshots repeat.
8. **Pictures:** 123 changed, each looked at side by side with the old one or, where a picture only moved, checked by finding the shift that makes it match (none differed otherwise); re-recorded. 56 differ only in the edge bars' fade, by at most 3 levels in 255, which can't be seen: chat_attach_tray, chat_btw_aside, chat_console, chat_diff_block, chat_ended_reading, chat_markdown, chat_mcp_done, chat_mcp_live, chat_mcp_open, chat_plan_card, chat_question_card, chat_queued_prompt, chat_reply_panel, chat_reply_panel_open, chat_rows, chat_terminal_ask, chat_terminal_checklist, the six chat_top_bar_*, chat_voice_hands_free, console_chat_over_chart, conversation_rewind_list, the three font_chat_*, font_home_noto, font_home_original, the home_* cards, filters, sorts, tops, search and tabs (24), login_expiry_home and _amber, signin_terminal_card. 23 have a slightly stronger, darker blur under a bar or behind a pop-up and nothing else moved: agent_settings_default_model_picker, agent_settings_picker, mcp_tool and skill_sheet (the page behind the sheet sits 9px lower), chat_approval, chat_jump_above_panel, the six chat_status_panel_* , chat_time_label, console_home_over_chart, console_home_owner_width, conversation_clear_confirm, conversation_rewind_confirm, font_home_console, home_filter_active, home_top_bar_owner_badge, and onboarding, onboarding_add and scan_refused (a faint glow above the logo). 40 are pushed screens: the title is in the Console look's title style (14sp bold monospaced, smaller than before, so Changes' and a file's title are no longer Manrope), the bar has a little more room, and the content starts 6 to 9px lower: the agent_*, mcp_*, plugin*, skills_list, raw_json*, settings_form_*, provider*, connection_log, scheduled, statistics_report, login_expiry_settings, changes_list, changes_diff (with the grain from its new fixed seed), file_* and files_folder, viewer_*. settings_server_page and kit_settings_server_over_chart also have the square route chip in a 48dp row. home_model_weeks, sheet_overview, sheet_app_message and conversation_section show the new meters: the label in the app's case, quiet, the percentage bold, a thicker square fill. All are readable at the small text size the tests draw.
9. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, comments and imports aside, against the fork point's same file, or the whole fork point for `UsageMeter.kt` and `RouteChip.kt`, which weren't there): before 318 of 415 (76.6%); after, 84 of 665 (12.6%), with `ChatExtras.kt` gone. By file: `Theme.kt` 92.3% → 15.2%, `Grain.kt` 100% → 4.1%, `Scramble.kt` 100% → 8.8%, `Chrome.kt` 83.3% → 4.1%, `Kit.kt` 70.8% → 21.4%, `Banner.kt` 64.0% → 18.2%, `Incidents.kt` 70.0% → 8.3%, `RouteChip.kt` 71.4% → 15.0%, `Pace.kt` 100% → 26.7%, `Countdown.kt` 65.0% → 16.0%, `FitRow.kt` 100% → 25.7%, `Thinking.kt` 100% → 19.0%, `ThinkTwice.kt` 60.4% → 7.8%, `UsageMeter.kt` 59.1% → 3.7%, `AgentWords.kt` 40.0% → 0%. What matches is the contract (signatures and their defaults, `HeatPolicy`'s constants, `noticeLabel`'s table of words, the enter and exit transitions the descriptions fixed) and commonplaces (`val context = LocalContext.current`, `Spacer(Modifier.width(8.dp))`). A few names came out the same by chance: `asking` in `ModePicker`, `last` for the kept toast and notice, a tile of 192 cells. The new tests against the deleted ones: 22 of 207 lines of `PaceTest`'s (assertions over the contract's names, three heat vectors the thresholds make likely), none of `CountdownTest`'s or `RowFitTest`'s.
10. **Licence notices:** the files that sit where the original's were keep their notice line, the one line besides `package` and `import` that differs from what the writers wrote; the new tests have none.
11. **The sealed runs' logs** (six runs: four first runs and two changes) show every file each read or wrote inside its own folder and no command that runs `claude`, `/opt`, `curl` or `wget`, reads `/home/sealed/.claude` or names a real `/home`; the one flag was `look-chrome` reading its own background task's output in the sandbox's private `/tmp` (a path containing the word "claude").
12. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`, `:app:testDebugUnitTest` with `:app:verifyRoborazziDebug` (1,827), `:shared:desktopTest` and `:shared:testAndroidHostTest` (2,533 each), `:desktop:test` (2,301, one skipped, as before) and `:app:checkRuntimeClasspath` pass with no failure. The daemon is unchanged: `tsc` passes and `npm test` gave 4,560 of 4,561 with one skipped. A first clean run found a picture that changed from run to run (the grain's tile came from an unseeded random source, so `changes_list` differed each time): `look-theme` CHANGE-1 gave it a fixed seed, and the next clean run passed. Three pictures (`file_markdown_formatted`, `chat_status_panel_end`, `chat_reply_panel_open`) passed one verification and failed the next before they were re-recorded; they are re-recorded with the rest.
13. **Not proven:** a real phone (Android's real battery-saver broadcast, animator scale and thermal callbacks, the live blur on Android 12 and later, the grain's moving layer, a drag on the banner, the toast's announcement), TalkBack on a device, and the owner's small text size on a real screen; the pictures are Robolectric's.

## Files in Attach: on this phone or on the server (owner, 2026-11-16)

The owner: "instead of the folder button in the session View at the top right remove that and put it down in the input when you click on the attachment and then you click on files allow me to select either local or remote". Asked what the server's side should do, he chose "Pick into the message": the files are ticked in the server's browser and go with the message, nothing copied anywhere.

1. **The session's top bar has no Files key.** Back and the terminal key stay as they were, and the bar closes the gap. Browsing just to look is still the session sheet's Files link, one tap from the band. This amends "The Console look" for the chat's frame (the folder key between the title and the edge). The desktop's session view never had the key (it has no file browser yet), so nothing changed there.
2. **Attach, then Files, asks where** in the same panel: a second row of the kit's buttons, **On this phone** and **On the server**, 48 dp each, sharing the row, their words wrapping. On this phone is the phone's file picker as before. A second tap on Files folds the row away. Where the session has no folder the browser can show (`browsable` false, as for a folder outside the projects with Browse outside projects off), Files is the phone's picker at once, as before: Remote isn't offered rather than shown disabled, since that's what the attach panel already did with what doesn't apply (the camera's absence is a toast after the tap, not a disabled key). The New session sheet's own row of glyph keys shares `rememberAttach` but not the panel, and has no session, so it's unchanged.
3. **On the server opens the server's folder browser at the session's folder in pick mode** (`Route.Files` with `pickFor`, through `Opener.pickFiles`; the phone's `FilesHost.kt`). The browser's root is the session's folder, as the old key's was, so it shows what it showed then and nothing more. A tap on a file ticks or unticks it (the kit's tick at the row's end, read out as a checkbox), folders open, a locked row explains itself and can't be ticked, so a file the server keeps back (keys, the agent's config) can't be mentioned. Under the list: how many are ticked, Cancel and Add. Add puts them in the box; Back, the system's back at the top folder, and Cancel add nothing. Nothing is read, downloaded or uploaded: only the folders are listed.
4. **They're chips in the box like the phone's files**, a file's tile with its name and kind (no picture is fetched for an image, so it's never drawn as a thumbnail), removable before sending, counted in the box's ten. A name with a `"`, a line break or another control character can't go in a mention safely: ticking it says so and leaves it unticked. One already in the box isn't added twice.
5. **No wire change.** They reach Claude Code as `@"<absolute path>"` mentions before the words, the form the daemon gives uploads (docs/PROTOCOL.md, "Attachments"), but the phone puts them in the text itself (`data/ServerFiles.kt`, from `sendPrompt` and Send later), and only uploads go as `attachments`. So any daemon reads them, and a send that fails gives back the typed words and the chips, not the mentions. A queued message that comes back into the box later (a cancelled one, a rewind) comes back as its text, mentions included, and sends the same. A file mentioned this way isn't in the attachments folder, so the chat shows the mention in the message's text rather than as a sent file, and a PDF among them is read with the session's own permissions (the attachments folder's pre-approved Read doesn't cover it).
6. **Sealed changes, each through its job's `CHANGE-n.md`** in nebrio-clean, copied in with only `package` and `import` lines changed (the mapping proven first by reproducing `App.kt` byte for byte; every copied file diffed against its source after): `session-screen` CHANGE-2 (the key goes; its tests 75 to 74, all passing), `files-browser` CHANGE-5 (`FilesBrowser` gains `picked` and `pickMark` with defaults that keep browsing as it was; no "show as the other kind" step in pick mode; its tests 141, all passing, the new ones in `PickingTest`), `shell-app` CHANGE-1 (the opener's `pickFiles` pushes the picking route; its tests 110, all passing). The stand-ins for `Opener` and `Route.Files` in `shell-app` were updated by hand first, as stand-ins are. Each run's log shows every file it read or wrote under `/job` and no command running `claude`, `/opt`, `curl` or `wget` or naming a real `/home`. The hand-written parts are `Attach.kt` (the owner's original, edited), `FilesHost.kt`'s pick screen, `ServerFiles.kt`, `PromptSend.kt`, `LaterHost.kt`, `Locals.kt`, `Navigation.kt` and `DraftFile.onServer`.
7. **Tests, failing first** at the owner's size (378 dp, text at 0.85): `ServerFilesAttachTest` (13: no Files key, Files asking where, each side, Remote at the session's folder in pick mode, two ticked and Add making two chips, a chip removed, the quoted mentions sent, Cancel and Back adding nothing, an unquotable name, the box's limit, no Remote where the folder can't be browsed), `ServerFilesTest` (8), `ServerFilesSendTest` (3: the prompt's body on the wire against `FakeDaemon`), `SendLaterScreenTest.aServerFileGoesAsAMentionAndAnUploadAsItsPath`. Before the change 21 of these 25 failed; the four that passed guard what doesn't change (Back adds nothing, no Remote where the folder can't be browsed, a path with spaces is mentionable, no server files leave the words alone). New pictures: `chat_top_bar_small_text`, `chat_attach_files_where`, `files_pick_two_ticked`. Re-recorded: every chat picture with the header (the folder key's square gone, the terminal key moved to the edge where there is one) and the pop-ups over the chat (their blurred header); eleven Home pop-up pictures that differed by one level of noise were left as they were.
8. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`, `:app:testDebugUnitTest` with `:app:verifyRoborazziDebug` (2,096), `:shared:testAndroidHostTest` (2,660), `:desktop:test` (2,301, one skipped) and `:app:checkRuntimeClasspath` pass. `:shared:desktopTest` had 2 of 2,660 fail under load, `DataApiClientTest.bytesWithTypeAndViewOnly` (Unreachable) and `LiveHubUnpairTest.a401OnAnActionUnpairsTheLinkAndItStopsForGood` (request counts); both passed alone, and on the Android host target in the same run. Neither is on the known-flakes list. The daemon didn't change.
9. **Not proven:** a real phone, TalkBack on the tick and the new buttons, and a real Claude Code reading the mentioned files. A shared terminal sent only server files and no words, one of whose paths has a space, may not get the space after its last mention: the hub and the daemon trim the text, and the holder's ends-in-a-mention rule (`termkeep/keeper.ts`, `terms/sessions`) only sees a mention with no space in it; whether Claude Code's suggestions then take the Enter wasn't tried.
10. **Item 9, tried and fixed (2026-11-16).** It was broken. Measured on Claude Code 2.1.326 in a throwaway home against the fake provider, hooks off, each prompt through the prompt route into a shared terminal of its own (`mention-space-e2e.test.ts`): `@"<proj>/a b.txt" ` alone never reached the provider, and Claude Code's suggestion took the Enter and left `@<proj>/a b.txt ` in the box, unquoted, while the route answered 200 (the box no longer started with what was pasted, so the holder read it as sent); `@"<proj>/a.txt" @"<proj>/b c.txt" ` was refused `not_sent` (409). `@"<proj>/a.txt" ` alone and mentions followed by words went. Now a prompt that ends in a quoted mention, `@"…"` with at least one character and no `"` or line break inside, the `@` at the start or after whitespace, gets the space an unquoted one gets, so all four go, the last mentioned file's words in each request. Sealed changes, copied in as item 6's were: nebrio-clean `terminal-holder` CHANGE-2 (`termkeep/keeper.ts`, the holder's own rule; its tests 78, all passing, the new one "change 2: …" failing first) and `terms-sessions` CHANGE-3 (`terms/sessions/sessions.ts`, the daemon's rule for a holder started before holders did this; its tests 83, all passing, the new one "change 3: …" failing first, and its type check clean). The copy mapping was proven first by reproducing today's `keeper.ts`, `sessions.ts` and both `typing.test.ts` byte for byte; after copying, `keeper.ts` is identical to its source and the others differ only in import lines. Each run's log shows every file it read or wrote under `/job` and no command running `claude`, `/opt`, `curl` or `wget`, reading `/home/sealed/.claude` or naming another `/home`. Hand-written, failing first: `termkeep/mentions.test.ts` and `terms/sessions/mentions.test.ts` (three of seven texts without the space before the fix, each one whose last mention's path has a space) and the e2e (two of four not sent). The phone and the wire didn't change. Checks: `tsc`, `arch-check.py` and `license-notices.sh --check` pass; `npm test` had 4,558 of 4,567 pass and 8 fail under load, of which `mcp-session-e2e`, `monitors-e2e`, `status-details-e2e` and normalize's masking test passed alone, and `rewind-follow-e2e` (2) and `signin-e2e` (2) fail alone the same way on the code before this change too, against the installed Claude Code 2.1.326, so they're not this change's but are findings of their own. Not proven: a real phone, a real model, and an upload with a space in its name sent with no words (the daemon writes its mention with a space after it; whether that space survives to the holder wasn't traced).

## Claude Code 2.1.326: sign-in's wrong code and the terminal's rewind (2026-11-16)

Claude Code on the server moved to 2.1.326, and `signin-e2e.test.ts` and `rewind-follow-e2e.test.ts` failed every time, each run alone. Each was measured on the real binaries kept side by side (2.1.322, 2.1.323, 2.1.325, 2.1.326), in throwaway homes with hooks off and the fake provider, prompts titled "[Hypernova test]".

1. **What 2.1.326's `claude auth login` does now.** Its prompt is a line editor that echoes: what's typed shows after `Paste code here if prompted > `, and the answer is on the lines below, never on the prompt's own line (2.1.319 to 2.1.325 turned echo off and answered on it; "Signing in from the phone reads Claude Code's answer on its prompt line"). A line it turns away before trying it gets a sentence on the next line and the prompt again, empty: `That doesn't look like the full code. Copy all of it, including the # in the middle.` (no `#`; the old `Invalid code. …` is gone), or, new, the web-address, this-machine's-address and verification-code sentences. A code it takes gets `Signing in…`, then the outcome. A code the server refuses ends it with `Couldn't log in: …`, exit 1, where 2.1.325 wrote `Login failed: …`. The prompt's words are the same, so the address, the prompt and the code going in all still worked. Screens: `daemon/test/fixtures/login-screens/auth-login-326-incomplete.txt` and `auth-login-326-refused.txt`.
2. **What the daemon did wrong, and what the phone saw.** The test's own line with no `#` never comes from the phone (the route turns it away first); the test failed because it expected the old screen. But it showed two faults on the phone's path. **A wrong code** (whole, of this sign-in, refused by the server): the answer had no `Login failed`, so the sign-in ended `failed` with Claude Code's words, `Signing in… Couldn't log in: That code wasn't accepted. …`, and a Try again, where on 2.1.325 it starts over by itself at a new address ("That code didn’t work, so the sign-in started over…"). **A code Claude Code turns away before trying it** (one with a web address in it): none of the new sentences counted as "not accepted", so the phone sat on "finishing" until the 10-minute timeout, then "The sign-in timed out". Nothing left the phone waiting at the code prompt.
3. **How the wrong code was measured without a real sign-in.** The phone's route, a test daemon and the real `auth login` ran in a network namespace with only loopback (`bwrap --unshare-net`), so no request could leave the machine. `HTTPS_PROXY` pointed at a stand-in on loopback that answered the token exchange as a refused code (`400 invalid_grant`), through a throwaway certificate authority given by `NODE_EXTRA_CA_CERTS`. The code was made up. The stand-in saw the one token request, and nothing else was asked for. The real server's refusal body wasn't seen; Claude Code's own code maps any `invalid_grant` to the words above. Before the fix 2.1.326 ended `failed` (the subscription's sign-in) and 2.1.325 started over at a new address; after it, 2.1.326 started over for both methods, and 2.1.325 still did. A web-address code through the route, after the fix, came back to the code prompt with "That code didn’t work. Copy it again from the sign-in page." in 0.4 seconds.
4. **The fix is in the sealed module** (nebrio-clean `account-server` CHANGE-4, described as the program's behaviour): `Couldn't log in` is a refused code as `Login failed` is; the four new sentences count as "not accepted, the prompt waits", with the two old ones; `Signing in…` is never an answer. Copied in with only test import lines changed, the mapping proven first by reproducing every file of the module byte for byte. The run's log: every command inside its folder, no `claude`, `/opt`, `curl` or `wget`, nothing under `/home/sealed/.claude`. Older versions read as before (the existing tests are unchanged and pass).
5. **The rest of sign-in, checked.** The 2.1.325 "privacy" step is the Consumer Terms and privacy-settings consent after a sign-in succeeds (and a `user:privacy_consents:write` scope in the address); it isn't on the code's path, and it needs a real account, so it's unproven. In a session, 2.1.326's `/login` shows "Paste code here if prompted" over a boxed field, with no `>`; `termkeep/screen.ts`'s sign-in reading still finds it (recorded on 2.1.325 and 2.1.326), so it's unchanged. The typed code now shows on the sign-in terminal's screen, as Claude Code chose; the daemon never reads it as the answer and never logs it.
6. **The rewind changed only its confirm's heading.** 2.1.326 titles it "Rewind" over "Restore to the point before you sent this message:", where 2.1.325 and older said "Confirm you want to restore to the point before you sent this message:". The list, the four choices and the transcripts are the same. No daemon code reads that screen (the daemon follows a terminal rewind through the transcript files, and its menu reading doesn't take this one for a menu), so only the test's wait changed; the second test failed because the first left the confirm open, so `/clear` was typed into it. The test passes on 2.1.322, 2.1.323, 2.1.325 and 2.1.326. `HN_REWIND_DUMP` records its screens.
7. **Two more 2.1.326 changes, checked.** *The hint in an empty prompt after a request fails* ("Resend your message to try again", "Once fixed, resend your message", "Run /rewind to go back", dim): measured after a 403 and a 429 from the fake provider, the phone's next message was typed into the box and reached the transcript, because the holder reads only what isn't dim as typed. Claude Code shows no hint after a usage limit (measured, and read from its code), which is when "continue automatically" is worked in the terminal. The text-only reader (`boxWords`) does read a hint as words; LATER L155. *A subagent's plan approval as two choices*: the daemon has no screen reading of plan approvals (the session's own goes through the hook; any other card is read as a menu with however many choices it has). The card itself wasn't seen: it needs a team of agents and a model (LATER L156).
8. **Tests, failing first:** `signin-screens.test.ts` (three on the 2.1.326 fixtures; failed on the reading before the fix), `account-link.test.ts` › "Claude Code 2.1.326’s prompt through a real holder…" (`fixtures/fake-claude.sh` gained `FAKE_CLAUDE_STYLE=2.1.326`; before the fix it timed out waiting for the prompt to wait again), the sealed `test/account/v326.test.ts`, and `signin-e2e.test.ts`, which now takes either screen and checks the daemon reads the turned-away line as not accepted, with no answer. `signin-e2e` passes alone on 2.1.322, 2.1.325 and 2.1.326, `rewind-follow-e2e` on 2.1.322, 2.1.323, 2.1.325 and 2.1.326.
9. **Not proven:** the real server's answer to a wrong code (a stand-in gave it), a real sign-in to the end on 2.1.326, its privacy step, a teammate's plan card, and a real phone.

## Hidden gestures, a tips page (owner, 2026-11-16)

The owner: "have an agent make a tour of features like session list view how to long press session to see details or click session bar to get menu, etc. things not obvious". Of three shapes offered he chose a Tips page under Settings, in the Console look, each tip a short line and a small picture of the real screen with the spot marked, cut from the app's own screenshot tests so they stay current; and a one-time note on Home pointing to it after an update adds tips.

1. **What counts as a tip:** every hold, swipe, pinch and tap that nothing on the screen shows, found in the code (`onLongClick`, `combinedClickable`, the drag and transform detectors, `UiInput.messageMenu` and `longPressCopies`, the terminal page's touch handlers), not from memory. 22 tips in nine groups (Home, a session, the message box, the session sheet, New session, Files, the terminal, anywhere, Settings), in `ui/tips/Tips.kt`, their words in `res/values/strings_tips.xml`. Left out, with why: the Commands tab's pin (its help line already says "Long-press to pin"), the seven taps on About's build (the testing tools, not for everyday use), and taps on things that look tappable (keys, tabs, rows, a folded run of tool calls).
2. **The page** (`TipsScreen`) is built from the kit alone: `KitScreen`, `ScreenScaffold`, a quiet intro, a `Heading` per group, and a `Panel` per tip with its words over its picture. The picture fills the panel's width, and the tip's place is outlined as the page draws, a 2dp square box in the look's accent just outside it, so it's sharp at any density and follows a theme. Words wrap and nothing is cut at the small text size; TalkBack reads a tip's words and then its picture's description as one. Opening it counts every tip as seen.
3. **The pictures stay current.** Each of the 16 pictures (some tips share one, outlined in another place) is a part of a Roborazzi baseline, listed in `android/app/src/test/tips-pictures.json` with the SHA-256 of that part's pixels. `scripts/tips-pictures.py cut` cuts them to `res/drawable-nodpi/*.webp` (lossless or quality 82, whichever is smaller) and writes the hashes; `TipPicturesTest` hashes the same parts of the baselines on every build, so a screen change that re-records a baseline under a picture fails the build until the pictures are cut again. It also holds the list to the tips, each file to its cut's size, every outline inside its picture, and the total under 150 KB. One new baseline shows what no screenshot did: `tips_chat_typed` (words in the box, so Send shows, in a session with a terminal, so its key does).
4. **Home's note** is Home's notice style (`AttentionCard`, outlined in the dim accent): "Hidden gestures", how many tips are new, and Show the tips. What's seen is kept as the set of tip ids (`TipsSeen`, `tips_seen` in `hypernova_ui`), not one flag: the note shows while any tip isn't in it, so after the first install and after an update that adds a tip. Swiped away it leaves its Undo, as the other notices do, and once that runs out the tips it named are seen for good; opening the page sees them all.
5. **Where it's opened from: three sealed changes.** The Settings tab (`ui/settings/Settings.kt`, nebrio-clean `settings-tab`), the root's screens (`ui/App.kt`, `shell-app`) and Home's list (`ui/home/HomeScreen.kt`, `home-screen`) were written in the sealed sandbox, and each has an exhaustive list a new row, route or item has to join, so none could be done without a change there. `settings-tab` CHANGE-1: a row under This phone, between Typing and voice and Logs, pushing `Route.Tips`. `shell-app` CHANGE-2: `Route.Tips` shows `TipsScreen`, and `Opener.tips` pushes it. `home-screen` CHANGE-4: the note's item after the other notices, while no search is typed. The building agent drafted the three descriptions; it wasn't allowed to write in nebrio-clean, so the main session put in the stand-ins (`Route.Tips`, `Opener.tips`, `TipsScreen`, `PhonePage.Tips`, the two words, `tipsNoteShown`, `TipsNoteCard`, `TIPS_CARD` and their host-map lines), copied the descriptions in and ran and audited the three runs (every path under `/job`, nothing flagged). Each was copied in with only its `package` and `import` lines changed: the mapping reproduced the untouched `HomeTopBar.kt` byte for byte, and the diff of each copied file against its source shows nothing else besides the notice line. The host's half: `Route.Tips` (counted as one of Settings' pages), `Opener.tips`, `SettingsPlan.PhonePage.Tips` (listed always), the debug log's name for the route, the page (`ui/tips/`), the store (`ui/tips/TipsSeen.kt`) and the note (`ui/home/TipsNote.kt`, in Home's package as the sealed screen names it).
6. **The desktop doesn't get the page.** Its gestures are a mouse's (the other button where the phone holds), the pictures are the phone's, and its settings pane is sealed too (`settings-desktop`): a fourth change for a page that would be mostly wrong there.
7. **APK size:** the 16 pictures are about 78 KB together (77,818 bytes).
8. **Seen working once already:** the new Settings row moved About down in `kit_settings_over_chart`, and `TipPicturesTest` failed on `tip_about` until it was cut again from the new place. Pictures that changed: `settings_tab_one_server`, `settings_tab_all_servers`, `settings_tab_not_paired` and `kit_settings_over_chart` (the Hidden gestures row between Typing and voice and Logs, all below it lower by a row); new: `tips_page`, `tips_home_note`, `tips_chat_typed`.
9. **Not proven:** a real phone (the pictures' sharpness at its density, the small text size, TalkBack on a device), and the swipe on Home's real list (the swipe is tested on the note in a list of its own; on Home its place, words and Show the tips are).

## The daemon's test stand-ins, their recordings and the tests' shared setup, written anew (2026-11-17)

The owner: "everything just do the rest". The licence audit of 2026-11-15 listed the daemon's test fakes and recorded fixtures as never rewritten: the stand-in provider (`test/fake-provider/server.ts`, `faults.ts`, `cli.ts` and `fake-provider.test.ts`, 83% to 100% the original's lines), the Codex stand-in (`test/fake-codex/server.ts`, 95%), the two Claude Code stand-ins (`fixtures/fake-claude.sh` 51%, `fake-claude-usage.mjs` 100%), and the recordings (`permission-denied.json`, `provider-errors/`, `limit-screens/`, the three `usage-screens/` and their eleven copies in `usage/probe/fixtures/`, all 100%), plus the setup block copied into about 60 tests. The stand-ins are now three pieces written in the sealed sandbox from descriptions of behaviour only (nebrio-clean `fakes-provider`, `fakes-codex`, `fakes-claude`), each saying nothing there may run `/opt/claude`; the recordings are fresh; the setup is one new module.

1. **The pieces.** `fakes-provider`: `test/fake-provider/server.ts` and `cli.ts` (the folder still imports only itself and `node:`, so `scripts/test-box.sh` can copy it into a box alone); its tests are `test/fake-provider-tests/` (40). `fakes-codex`: `test/fake-codex/server.ts`, tests in `test/fake-codex-tests/` (40). `fakes-claude`: `fixtures/fake-claude.sh` and `fixtures/fake-claude-usage.mjs`, tests in `test/fake-claude-tests/` (41), with CHANGE-1: the sign-in address is a fixed function of the run's number, because the contract test records it (`protocol/fixtures/ws-account-sign-in.json` changed in its `url` only; the Android tests read it from the file). Every file came in unchanged but for the licence notice line, at a place where its own relative paths already held; `faults.ts` and `fake-provider.test.ts` are gone.
2. **What the descriptions fixed** (because tests, the daemon or Claude Code read them): `startFake`'s options and answer, `Scripted`, `CANNED`, the control API and its token, the log's seven keys, every fault kind with the provider words the daemon recognises (`Insufficient credits`, `Key limit exceeded`, `in-flight budget`, `free-models-per-min`/`-per-day`, `invalid x-api-key`, `Overloaded`) and Anthropic's unified limit headers, auto mode's `safeguard_results` shape, the command line's commands, flags, `FAKE_PORT`, 48279 and its refusal of 47322; `FakeCodex`'s fields and methods, the Codex wire, `no rollout found for thread id …`, `fakeCodexBin`'s `0.163.0` and the two models and the token counts (1000 in, 200 cached, 50 out per turn), which reach the contract fixtures; `FAKE_CLAUDE_STATE`, `FAKE_CLAUDE_LOGIN_EXPIRES`, `FAKE_CLAUDE_STYLE`, the state starting `FakeState` (a test looks for it), and Claude Code's own sign-in words in both styles; `FAKE_USAGE_STATE`, `FAKE_USAGE_SCREEN`, `run.json`, the registry file and the transcript line.
3. **Is `codex-server`'s `test/codex/fake-appserver.ts` a replacement for the Codex stand-in?** Not as it is: it only answers at `/rpc`, starts on a socket of its own, lists other models and counts tokens differently, so the contract fixtures (`rest-codex-models`, `rest-codex-session-model`'s `contextPct`) and `codex-only.test.ts`'s sums would all change. The Codex stand-in was written anew instead, with the same fields.
4. **Differences, none a test relies on:** `CANNED` is the writer's sentence (the old one still shows in two older screen recordings under `fixtures/model-screens/`, which nothing compares with it); the stream's events are 5 ms apart (were 15); new starting balance, OpenRouter catalogue and default retry-afters; the Codex stand-in's default reply, account, rate limits and failure words are new, and its `last` token count is the turn's own (was a running total that differed only from a thread's second turn on); the sign-in stand-in's client id, challenge, account and default expiry are new, and its addresses no longer change between runs.
5. **Recordings, fresh from Claude Code 2.1.326** in a throwaway HOME and CLAUDE_CONFIG_DIR, hooks off, against the new stand-in provider (`claude -p`, `--model fake-model`): `provider-errors/` (`credits`, `budget`, `in_flight`, `rate`: the whole transcript entries Claude Code wrote) and `permission-denied.json` (`--permission-mode dontAsk`, a scripted Bash call `make lint`, then words; the call and the refusal as the transcript has them). The tests that read them pass unchanged.
6. **Written by hand, from 2.1.326's own strings** (read from its binary), because only a real subscription makes Claude Code draw them: the seven `limit-screens/` (a 429 with the subscription's headers reaches Claude Code under the tests' API-key sign-in as `API Error: Request rejected (429)`, retried for three minutes, never as the session limit; tried) and the eleven `/usage` screens, now only in `test/usage/probe/fixtures/` (the three duplicates in `fixtures/usage-screens/` are gone; `usage-probe.test.ts` and `usage-api.test.ts` read the probe's). 2.1.326's words are used where they changed: `Usage limit available again · continuing now` (was `Usage limit reset · continuing automatically`), `Usage limit has reset · Press enter to continue`, `❯` before the person's lines, `$15.50 of $50.00 used · Resets …` for credits. The conversation, times, dates, zones (`America/Toronto`, `Asia/Kolkata`), folder and numbers are made up. Three things on the usage screens aren't in 2.1.326's strings and were kept for the reader's older rules: `Refreshing…`, `Error: Failed to load usage data` with `r to retry`, and the words in brackets after the two partial lines (`(rate limited)`); the tab line's exact form wasn't found either. The probe's sealed tests took the new screens through `usage-probe` CHANGE-1 (new values, `NOW` in India time; no code changed), copied in with only their module paths changed, the same mapping as their first copy. `resume-link.test.ts` expects the new screens' time (`4:30pm (America/Toronto)`).
7. **One shared setup:** `test/helpers/e2e.ts` (fresh code: `freePort`, `usePorts`, `scratchDir`, `findClaude`, `clearAgentEnv`, `throwawayEnv`, `addPhone`, `callDaemon`/`phoneCalls`, `sleep`, `waiter`, `CLAUDE_MISSING`), rolled out by a script that replaced only the blocks as they were copied (the free-port function, the port lines, the standard request helper and two variants, `sleep`, the `until` helpers, the real Claude Code's path, the variable clearing, the throwaway environment, the scratch folder, the test phone) in 56 test files, and their now unused imports. Each test's values (prefixes, tokens, device names, wait limits) stayed as they were. The one wording change: a wait that runs out says "gave up after … waiting for …". `call` now reads a body that isn't JSON as `null` instead of throwing.
8. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, against the fork point's same file and against all of its daemon and scripts): the stand-ins and recordings, 662 of 903 lines (73.3%) the same file's before, 53 of 3,207 (1.7%) after with their new tests (5.5% matching anywhere). By file: `server.ts` 83.0% → 4.2%, `cli.ts` 100% → 4.7%, `fake-codex/server.ts` 94.5% → 8.1%, `fake-claude.sh` 50.9% → 0%, `fake-claude-usage.mjs` 100% → 0%, the provider errors 100% → 0%, the usage screens 100% → 0% (their own lines; 9% to 43% anywhere, Claude Code's rows), the limit screens 100% → 0% to 27% (Claude Code's menu and notice lines), `permission-denied.json` 100% → 34.4% (Claude Code's own refusal text and transcript keys). What matches is contract: the log line's type with its seven keys in the description's order, OpenRouter's balance fields, `Too Many Requests`, the stream's headers, the Codex methods' signatures, and one-line commonplaces. The 56 tests: 2,551 of 13,071 lines matching anywhere in the fork point before, 1,907 of 12,314 after; what's left there is the tests' own original content, outside this rewrite.
9. **The sealed runs' logs** (five: three first runs, `fakes-claude` CHANGE-1, `usage-probe` CHANGE-1) show every file each read or wrote inside its own folder and no command that runs `claude`, `/opt`, `curl` or `wget`, reads `/home/sealed/.claude` or names a real `/home`. The `fakes-claude` first run tried how `sh` takes a TERM with a script of its own and stopped it with `pkill -f` on its own temporary path (inside the sandbox's own process namespace); its change run was told not to, and didn't.
10. **Checks:** `scripts/arch-check.py` and `license-notices.sh --check` pass (the three files at the original's paths got the notice line). `tsc` passes. The daemon's `npm test`: before, at the branch's start, 4,582 tests, 4,579 passing, one skipped, two failing under load that pass alone (`agent-update`, `changes/branch`); after, 4,695 (the 121 new stand-in tests, less the old provider test's 9, and one more probe test), 4,690 passing, one skipped, four failing at a load of about 60 that pass alone: `sdk-question-e2e`, `mcp-session-e2e`, `terms/sessions/jobs` "learned rule 4" (not on the known list; it uses nothing changed here) and `status-details-e2e`, which failed twice more alone at a load over 60 and passed at about 30, as the branch's unchanged tree did at about 40. Every test that uses a stand-in or a recording ran alone and passed: the provider's real-Claude-Code tests (`stale-ask`, `status-details`, `mcp-session`, `resume-job`, `sdk-question`, `clear`, `start-dialog`), `codex-only`, `agent-update`, `contract`, the account and sign-in tests, `usage-probe`, `usage-api`, `blocked`, `blockers-link`, `resume-link`, `permission-dialog`, `model-confirm`, `question-form`, `termkeep/screen`.
11. **Not proven:** a real subscription's `/usage` and limit screens on 2.1.326 (hand-written from strings; the tab line, the error screen and the partial lines' brackets are guesses); the stand-in provider's command line on Node 22 (it starts through `import.meta.main`); `scripts/test-box.sh` with the new provider folder (Docker, not run here).
## Resume from History, idle (owner, 2026-11-16)

The owner: "allow me to take a session out of History and put it back in [the sessions] list without having to type something in". Asked what that should do, he chose **"Resume it, idle"**: it starts again in a shared terminal with nothing sent, as Claude Code's `--resume` does, shows on Home as Idle, ready for the next message, and uses no usage until something is sent. This adds to "History's tap opens to read" (a tap still only opens to read) and replaces its item 5's "this app no longer calls it" and item 2's "No button".

1. **Where it is:** Resume in a History card's long-press menu (a sheet with the session's project and name, Resume, and under it "Nothing is sent: it waits, idle, for your next message."), and a Resume key just above the box on an ended session's screen, where the box's hint says to write to resume it. Not on a History row whose computer isn't linked (All servers). The desktop has it as a button in an ended session's pane, before Rename, Stop and Remove. The key on the chat screen is a deliberate exception to "the session's chat screen stays clean": the owner asked for it in the session as well.
2. **What it does:** `POST /v1/sessions/{id}/resume`, the route that was already there for it (docs/PROTOCOL.md). Started, the session isn't ended, so it leaves History by its state and shows on Home (Starting, then Idle); nothing hides it in a list of its own. The sheet closes with a toast, "<name> is back on Home."; the chat screen's key goes once the session is no longer ended, and its box is ready. While the server starts it the button says "Resuming…" and can't be pressed again; a refusal shows the server's own words under it in the danger colour (its folder gone, say) and the button comes back.
3. **Three changes to the route, through the sealed folder** (`http-send` CHANGE-1): **the mode is always named**, the one it had (`default`, `manual`, `acceptEdits`, `auto`, `plan`, `dontAsk`), else `default`, so a session in Bypass, with no mode known or an unknown one comes back in Ask and is never left to Claude Code's own default; **a job only if it ran as one** (`ranAsJob`, Claude Code's `sessionKind: "bg"` stamp), as writing in it already had it ("A resumed job comes back as a job"), where before every session with a transcript became a `claude agents` job when settings.claudeAgents was on ("Delete takes a session off Home, History brings it back", item 5, which this replaces for a session that never ran as a job; `claude-agents.test.ts` had it as "a removed session goes on as a job", and now its transcript is a job's, with a new test that a plain one comes back in a shared terminal in its mode, which fails on the code before); **one at a time per session**, so a double tap or two devices at once start one terminal and get the same answer (or the same refusal). Restart and a message resuming a session are unchanged: they still name no mode for a session in Bypass (left as they were, see 8).
4. **Refusals and other agents, as the route had them:** a session not ended answers as it is, 200, which is what makes a late second tap harmless (the brief asked for a refusal there; a 200 with the session as it is is kinder to a double tap and is the route's documented answer, so it stays); `folder_gone`; `sdk_missing` where there are no shared terminals (Claude Code or its hooks missing) and no SDK; with no shared terminals but an SDK, the server takes it over and it's idle at once with no terminal. Codex's comes back through its own app-server (`thread/resume`, no turn), as the route already did.
5. **The phone's call** is `Hub.reopen` (`hub-link` CHANGE-6 for the interface, `hub-calls` CHANGE-3 for the request, `hub-assembly` CHANGE-2 so `LiveHub` gives it), `postSlow`, since a job's start waits a few seconds. `Hub.resume` (`/continue`, which sends "continue" and so uses usage) is unchanged and still Continue on a session stopped while away. The screen's part is `session-screen` CHANGE-3: the key between the bottom bar's gap and the "/" list. The key, the sheet and the desktop's button share one `ReopenRun` and its button and words (`sharedui` `ui/session/ResumeKey.kt`, `ui/home/HistoryMenu.kt`); `Reopen.offered` (in `:shared`) says where it's offered: ended, and not gone on in another session after switching agents.
6. **A tip:** "Hold a session in History to resume it with nothing sent: it's back on Home, idle, ready for your next message.", in Home's group, its picture cut from `kit_history_over_chart` with the first card outlined (`tip_history`, 8,132 bytes; the pictures are 17 now, 85,950 bytes together). Home's note comes back once for it, as a new tip's should.
7. **Sealed runs:** five, one after another. Each run's log shows every file it read or wrote under `/job`, and no command running `claude`, `/opt`, `curl` or `wget`, reading `/home/sealed/.claude` or naming another `/home`. One slip: `http-send`'s writer copied `send.ts` to the sandbox's `/tmp` (a private tmpfs inside the sandbox) while breaking its own code by hand to see its tests fail, and deleted it at once; nothing outside the sandbox was reachable. The stand-ins the writers saw were put in first: `Hub.reopen` and `Str.err_reopen` in `hub-calls`' and `hub-assembly`'s hosts (their `Hub.kt` and `HubCalls.kt` are the real sealed pieces, `hub-assembly`'s `HubCalls.kt` refreshed from today's `hub-calls`, which it had been behind since that job's Changes 1 and 2), `reopenOffered` and `ResumeKey` in `session-screen`'s. Each copy was proven first by reproducing today's files byte for byte from the job's files before the run, and after it every copied file differs from its source only in `package`, `import` and notice lines. Matching lines against the fork point didn't move: `send.ts` 7 (of 628), `Hub.kt` 60 (the interface's signatures), `HubCalls.kt` 29, `LiveHub.kt` 6, `History.kt` 47 (the owner-edited original, not sealed).
8. **Left as they are, for the owner to choose:** `restartShared` and a message resuming an ended session still pass no `--permission-mode` for a session in Bypass or with no mode known, so Claude Code's own default applies there; whether Claude Code 2.1.326's `--resume` with no mode takes the transcript's mode or its configured default wasn't measured. The phone's History has no Resume for a row whose computer is offline.
9. **Tests, failing first where they could:** `test/http/send-change1.test.ts` (35, of which 15 fail on the code before the change: the mode, the job rule and the double tap; the rest hold unchanged behaviour). `reopen-e2e.test.ts` with the real Claude Code 2.1.326 in a throwaway home, the integration's hooks installed for the test daemon and turned off in that home's settings, and the fake provider: a session started in Accept edits, removed to History, then two Resume calls at once; both answer 200 in under 60 ms, one terminal is ever started, `claude --resume <id> --permission-mode acceptEdits` with nothing after it, idle with its box drawn, off the removed list, and in the 8 s after it no request reached the provider and the transcript has nothing new. That e2e also passes on the old code: through real HTTP the shared-terminal path has no await long enough for two calls to overlap, so only the unit tests (slow host calls held on purpose) show the race; on one old-code run the provider saw two `GET /` (no messages) after Resume, and none on the new code's runs, which wasn't explained. The phone: `ResumeIdleTest` (8, at 378 dp and text 0.85: the menu, busy, refused, an offline row, the chat's key, busy then refused, resumed as another session, none for a running one), the hub's `CallsEveryMemberTest` and `CallsSessionsTest` (`hub-calls`), `LiveHubDelegationTest` (`hub-assembly`), `HubInterfaceTest` (`hub-link`); the desktop's `SessionActionsTest` (two new: Resume in History's pane starts it idle with nothing sent, a refusal's words in the pane); the desktop's `HistoryTest.narrowIsOnePaneAtATimeAndBackFindsTheList` now scrolls to the pane's History line, which Resume pushed below a 640-pixel window. The writers' own tests in the sealed folders: `http-send` 176, `hub-link` 76, `hub-calls` 142, `hub-assembly` 70, `session-screen` 80.
**Checks:** `arch-check.py`, `license-notices.sh --check` and `tips-pictures.py check` pass. `npm test` (before the `claude-agents.test.ts` change above): 4,618 tests, 4,610 passed, 7 failed under load with Gradle beside it; `claude-agents`' resume test was this change's (fixed as above, the file's 80 then all passing), and alone `usage-probe`, `model-confirm-e2e`, `monitors-e2e`, `status-details-e2e` and `mcp-session-e2e` passed, and `changes/branch.test.ts` (its 200 ms git timeout, not on the known list and not touched here) failed once alone and passed the next time. The Gradle command from clean exits 0: `:app` 2,118, `:shared` 2,664 on each target, `:desktop` 2,303, and `verifyRoborazziDebug` and `checkRuntimeClasspath`. In the first run from clean `LiveHubLifecycleTest.foregroundFalseDoesNothing` and `HubLinkRetryTest.theAlarmDoesNothingOnceSomethingElseStartedTheAttempt` failed on request counts under load (neither on the known list); both classes passed alone on both targets and in the second full run.
10. **Pictures:** new, each looked at: `history_resume_menu`, `history_resume_busy`, `history_resume_refused`, `chat_resume_key`, `chat_resume_key_busy`, `chat_resume_key_refused`. Changed, each looked at in its compare: `chat_ended_reading` (the Resume key and its line above the box, the rest the same), `tips_page` (the new tip in Home's group, everything after it lower), `tips_home_note` ("23 new tips" where it said 22). No other picture moved.
11. **Not proven:** a real phone (the feel of the long press, TalkBack reading the refusal as it comes, the small text size on the device), a real model, a real `claude agents` job resumed with no prompt through this route (unit tests only), Codex's resume against a real app-server (the route's Codex branch is unchanged and has its unit test), and the desktop at a real window.
## The message menus, the "/" list, the to-do list, the chat's follow, a session's words, the terminal pages, the app build's release tasks and the Mac install's rest, written anew (2026-11-17)

The owner: "everything just do the rest". The licence audit of 2026-11-15 listed these among the code never rewritten or cut out of the original whole: sharedui's `ui/chat/ChatFollow.kt` (82% the original's lines) and `ui/session/Commands.kt` (76%), `TodoPanel.kt`, `MessageMenu.kt`, `WaitingMenu.kt`, `PlainWords.kt` (94%), `WithMessageMenu.kt`, `ChatMenuHost.kt` and `SessionWords.kt`, with their original tests (`GlideTest`, two of `ChatTest`'s cases); the terminal pages `assets/term/index.html` and `assets/term-ghostty/index.html` (48% and 42%: the Ghostty page was copied from the xterm.js one); `android/app/build.gradle.kts`'s own tasks (56%); and what was left of `scripts/install-macos.sh` and `.dockerignore`. They are now six pieces written in the sealed sandbox from descriptions of behaviour only, under the 2026-11-15 rules (no code, expressions, comments, internal names, constants beyond the contract, test cases or fixtures of the original; fresh stand-ins for the host; the look described by behaviour and the Console look, not by the original's sizes), each saying nothing there may run `/opt/claude`, run one after another and copied in with only `package` and `import` lines changed (the pages, the build fragments and the script fragments unchanged). A change to any of them is a `CHANGE-n.md` there, never an edit here. Nothing is hand-written.

1. **Six pieces** (nebrio-clean): `session-follow-todo` (`ChatFollow.kt`, `TodoPanel.kt`), `session-slash-words` (`Commands.kt`, `SessionWords.kt`), `session-menus` (`MessageMenu.kt`, `WaitingMenu.kt`, `PlainWords.kt`, `WithMessageMenu.kt`, `ChatMenuHost.kt`), `term-pages` (both pages, written against the real xterm.js, ghostty-web and `zoom.js`, tested in a headless Chromium copied into the job with a stand-in bridge of the writer's own), `app-release-build` (five fragments of the build script, tested in a stand-in Gradle project whose `android { }` and tasks have the plugin's names and types, with apksig on its classpath) and `mac-install-rest` (three fragments of `install-macos.sh` around the owner's lines and the Node.js step `linux-install` wrote, and `.dockerignore`'s comment line). Every public and internal name and signature, every TalkBack word, the menus' items and their order (Copy, Quote, Select text, Rewind to here; Edit, Copy, Remove, with Start a new session first when its session is gone), the "/" list's order and what it sends at once, the bridge's names with `TerminalHost.kt` and what crosses the socket, the gestures the Hidden gestures tips describe (pinch, two-finger double tap, drag to scroll back, tap an address), and the build's task names and output files are as before, so no caller changed. The Commands tab's pinning is `CommandsTab.kt`'s, untouched.
2. **Changes made in the sandbox while connecting:** `session-follow-todo` CHANGE-1, a to-do row keeps its words findable in the merged semantics (the first cut replaced them with its description, and `ChatMoreTest` and `SessionScreenTest` found no row); `session-slash-words` CHANGE-1, a private composable named `Loading` collided with the phone's (`arch-check`'s `phone-sharedui-same-name`); `term-pages` CHANGE-1, page keys in Claude Code's full-screen view count across drags, as they did (`scripts/term-pages.mjs` caught it: short swipes paged nothing); `app-release-build` CHANGE-1, no names written out from the `java` or `kotlin` packages (the real build's extensions of those names hide the packages; the stand-in has them now too).
3. **Tests.** Before each copy was kept, the old tests ran against it: `GlideTest`, `ChatTest`, `ChatMoreTest`, `SessionScreenTest`, `SessionSheetTest`, `SignInRoutesTest`, `CommandsTabTest`, `NewSessionSheetTest`, `HomeScreenTest`, and the desktop's `MessageMenuTest`, `ChatBoxExtrasTest` and `TableDrawTest`; with the changes above they pass. `scripts/test-install-macos.sh` passes 42 of 42 with the host's bash and under bash 3.2 (`--docker`). The pages: `scripts/term-page-check.mjs` 37 of 37 and `term-zoom-check.mjs` 38 of 38, as before them; `term-pages.mjs` 14 of 15, as before (its one failure, "background is #14110E", expects a colour the pages lost with the Atlas look). The pinch check's pictures are the same pixels on the xterm.js page, and on the Ghostty page differ only where the cursor blinks. The sealed tests that use nothing of the stand-ins came in: `ui/chat/GlideTest`, `ui/session/QuotedTest` and `PlainWordsTest` in `:app`'s unit tests, replacing the original `GlideTest` and `ChatTest`'s quote and plain-words cases (`ChatTest` keeps its strip and money cases, which aren't this cluster's). The rest stay in their sandboxes as the writers' proof: 50, 72, 138, 61 page checks (32 xterm.js, 29 Ghostty), 257 build checks and 143 install checks. `docs/FEATURES.md` C10 names the new tests.
4. **The release APK, before and after the build file's change.** `:app:distRelease` built from the commit before it and the commit with it, nothing else different, with a throwaway RSA key (PKCS12), `-PappVersion=0.0.0-compare` and `--no-build-cache`, started in the same second so `BuildMinute` gave every build the same version code; three builds at once (the base twice, the change once). `hypernova.json` is the same bytes in all. R8 itself isn't repeatable here: the base built twice gave two different `classes.dex` and mappings (one residual signature naming `Continuation` or `ContinuationImpl`), and the change's build matched one of the two exactly. Against that one: the mapping is the same bytes, and in the APK every zip entry, their order and timestamps, the central directory, the end record and the v2 and v3 signature blocks are the same bytes; the only difference is the Android plugin's dependency-information block in the APK Signing Block (8,578 bytes, encrypted afresh by the plugin on every build, so it differs between any two builds). The first pair, built together too, got different R8 variants and so differed in `classes.dex` as well.
5. **Differences, none meant to be seen.**
   - The to-do list is asked for at once when a session opens even when the chat already has to-do rows (it waited 300 ms then); its rows are a little more compact, so more of a long list shows in the opened bar.
   - The "/" list: a failure with no message says the failure's own words instead of looking as if it still loads.
   - The menus: an action, Rewind and the waiting menu treat a hub call that throws as one that failed; after a successful Rewind the button stays busy while the menu closes.
   - The terminal pages: the selection colour is the cursor's green at 28% (was a lighter green); a tap on the Ghostty page's canvas now gives the haptic tick (ghostty-web swallowed the click before); the 10 px a drag needs before it scrolls now scroll too; the size bubble shows for a second after the last change (0.9 s before).
   - The Mac install: `--from` with no path, or an empty one, is refused by the script's own words (bash's own message before); the checkout above the script is found with its real path (`pwd -P`); a package that holds no folder, or that won't unpack, is refused saying so.
   - The build: a relative `HYPERNOVA_KEYSTORE_PROPS` is taken from the root project's folder (it was the Gradle process's working folder); `git` is run only when one is on `PATH`; the properties file is read through a value source, so the configuration cache notices it change; a missing property names every one missing; the warning, the refusals and the `distRelease:` log line are worded anew (nothing reads them).
6. **Pictures:** eight re-recorded, each looked at and readable at the small text size: `chat_message_menu`, `chat_time_menu` and `chat_waiting_menu` (the sheet a few pixels taller, the same words and boxes), `chat_rewind_confirm` (the lines a few pixels higher), `chat_todo_list` (rows more compact, the lit row narrower), `chat_status_panel_open` and `chat_status_panel_keyboard` (the list's soft bottom edge), `chat_status_panel_end` (the compact to-do rows show the whole list with its heading). `TipPicturesTest` passes: none of the tips' cut pictures moved.
7. **How alike** (lines over 25 characters, whitespace-normalised, comments and imports aside, against every code file of the fork point): the nine Kotlin files 179 of 368 (48.6%) before, 60 of 509 (11.8%) after (`ChatFollow.kt` 82% → 8%, `Commands.kt` 76% → 17%, `PlainWords.kt` 94% → 5%, `TodoPanel.kt` 60% → 12%, `WithMessageMenu.kt` 64% → 15%, `ChatMenuHost.kt` 50% → 7%, `MessageMenu.kt` 35% → 16%, `WaitingMenu.kt` 33% → 19%, `SessionWords.kt` 19% → 6%); the moved tests 0 of 124; `term/index.html` 48% → 6% and `term-ghostty/index.html` 42% → 3% (26 of 578); `build.gradle.kts` 56% → 13% (what's left is the plugins, the dependencies, the `android { }` settings outside this cluster, and `checkReleaseKey`'s and `distRelease`'s names); `install-macos.sh` 17 of 101 → 2 of 117 (the Node.js step's version line and the contract's `no file` refusal); `.dockerignore` keeps its two file paths. What matches is the contract (signatures, the menu's and the list's public names, the task names) and commonplaces (`} catch (e: CancellationException) {`, `val toast = LocalToast.current`, `<script src="xterm.js"></script>`).
8. **Licence notices:** the files at the original's paths keep or got the notice line (`Commands.kt`, `MessageMenu.kt`, `TodoPanel.kt`, `WaitingMenu.kt`, `term/index.html`, `build.gradle.kts`, `.dockerignore`), the one line besides `package` and `import` that differs from what the writers wrote; the rest are new and have none. `scripts/arch-check.py` lost `TodoPanel.kt`'s margin exception, which the new list no longer needs, and its own test now uses `StatusBar.kt`'s for the stale-exception case.
9. **The sealed runs' logs** (ten runs: six first runs and four changes): every file each read or wrote inside its own folder, and no command that runs `claude`, `curl` or `wget`, reads `/home/sealed/.claude` or names a real `/home`. Flagged and looked at: a listing of `/opt` and of `/opt/node` (names only), a stand-in `curl` script a test wrote, and the writers reading or stopping their own background tasks under the sandbox's own `/tmp`.
10. **Checks:** `scripts/arch-check.py` (and `test-arch-check.py`, 72 breaches and 26 look-alikes) and `license-notices.sh --check` pass. From clean: `:app:assembleDebug`, `:shared:desktopTest` and `:shared:testAndroidHostTest` (2,660 each) and `:desktop:test` (2,301, one skipped) pass; `:app:testDebugUnitTest` with `:app:verifyRoborazziDebug` (2,136) failed only on `chat_time_menu`, the message menu again under the time label, which was then looked at and re-recorded, and the app's tests, pictures and `:app:checkRuntimeClasspath` then passed (2,136, none failing). The daemon is unchanged and wasn't run.
11. **Not proven:** a real phone (the menus under a thumb, TalkBack on the to-do rows and the menus, the pages in a phone's WebView and the Ghostty page's new tap), a real Mac (the install's fragments ran on Linux with stand-ins, under bash 3.2 too), a real release with the real key (the comparison used a throwaway one), and a Windows or Mac build of the build script.
## The transcript reader, the terminal holder, carrying on, API errors and Codex's token counts, written anew again (2026-11-17)

The 2026-11-15 licence audit (nebrio-clean `AUDIT-2026-11-15.md`, Tier 4) found that five earlier rewrites had carried the original into finished code through their descriptions: `normalize-server` walked through the original's algorithm with its helper names, `terminal-holder` gave its size formula, limits and internal names, `resume-server` its record type and pseudocode, `hooks-server` the API-error reading step by step, and `codex-server` the token-usage lines. Each piece was written again in the sealed sandbox, as a new job, from a description of behaviour only: inputs and outputs in tables, the fixed formats and words, and example lines written fresh for it. No description held code, expressions, internal names, comments, test cases or fixtures of the earlier ones.

1. **The jobs** (nebrio-clean): `apierror-v2` (`blockers/api-error.ts`), `codex-tokens-v2` (a new `codex/tokens.ts`), `holder-v2` (`termkeep/keeper.ts`), `resume-v2` (`resume/tracker.ts`) and `normalize-v2` (`normalize/contract.ts`, `reader.ts`, `text.ts` and a new `workflow.ts`). Each kept the module's exported names and signatures, so no caller changed: the reader's `openTranscriptReader` and its members, the state's fields (the hub reads and sets them), the tracker's `openResumeTracker`, the holder's socket messages, meta file and spec file, and the API error reading's two exports. The given files were the finished neighbours (`blockers/types.ts`, `words.ts`, `times.ts`; `termkeep/wire.ts`, `screen.ts`; `resume/contract.ts`, `switch-terminal.ts`, `limit-lines.ts`; `normalize/masking.ts`) and a fresh stand-in `termkeep/host.ts`.
2. **Changes, each through its folder:** `holder-v2` CHANGE-1 (its tests take their folders from the host module, so they run beside the daemon's), CHANGE-2 (the description had said the screen's lines drop trailing spaces; Claude Code 2.1.326 draws its sign-in code prompt as `Paste code here if prompted > ` with a written space, and `signin-e2e` failed until only the emulator's own right trim was used again), CHANGE-3 (its tests wait on conditions, after two failed under the whole suite's load). `resume-v2` CHANGE-1 (a replaced timer's handle is always cancelled; a login record carries "again" through its `firedAt` whatever its state; Claude Code's armed record keeps its `at` when its session ends) and CHANGE-2 (12 hours means more than 12). `normalize-v2` CHANGE-1 (six readings: a background output path needs a name, an unreadable timestamp is `NaN`, `subagent` is a word not a field, an MCP row's server name, input that can't be JSON, a `TaskStop`'s link whatever its result) and CHANGE-2 (a later "Output is being written to"). All were found by running the earlier tests unchanged against the new code.
3. **Hand-written lines:** in `codex/core.ts`, the token book is opened with the daemon's functions and three calls go to it (an update, forgetting a thread, the usage strip); the old token lines are gone. In `hub.ts`, the six section banners are now plain comments of its own; its other lines are its exported signatures, which callers import, and its imports. Neither has a line matching the original apart from those.
4. **The earlier tests ran first, unchanged, against the new code, and passed** (after the changes above): `test/blockers/api-error.test.ts`, `test/termkeep/keeper`, `typing`, `grace`, `codex` and `mentions`, `test/resume/tracker-*` and `secrets`, `test/normalize/*` (agents, content, lines, queue, tools, change1 to change4), and through the real routes `normalize.test.ts`, `test/hub/transcripts/`, `contract.test.ts`, `chat.test.ts`, `rewind-follow.test.ts`, `login-continue*.test.ts`, `resume-link.test.ts`, `holder-upgrade.test.ts`, `hn-cli.test.ts`, `test/codex/` (sessions' tokens and the usage strip). Then the sealed tests replaced the earlier sealed jobs' tests: `test/blockers/api-error/` (90), `test/codex/tokens/` (35), `test/termkeep/holder/` (92, real holder processes with stand-in agents), `test/resume/tracker/` (149) and `test/normalize/reader/` (99). `termkeep/mentions.test.ts` (the owner's fix of 2026-11-16) and the masking tests stay.
5. **With the installed Claude Code 2.1.326** in a throwaway home, hooks off, against the fake provider: `mention-space-e2e`, `rewind-follow-e2e` and `signin-e2e` pass. `status-details-e2e` and `start-mode-e2e` fail now and then with the same message on the code before this change as after it ("a turn of its own: the app says 21s, the terminal 0s"; "waited 60000 ms for its turn over"), and each passed alone on both. Run in turn against the code before (`9c59dfa3`) and after, `status-details-e2e` passed 9 of 11 times after and 7 of 7 before, and failed once more with only the holder put back; its failures bunch at busy times. What it catches: the registry poll (every 500 ms) can see Claude Code still `busy` between the Stop and UserPromptSubmit hooks of a queued prompt, and then takes Claude Code's `statusUpdatedAt`, unchanged since the first turn, as the new turn's start (`hub/registry`, "if (state === 'working' && !rec.turnStartedAt)"). That is outside this change and wasn't fixed here. `mcp-session-e2e` failed once in the suite and once alone, then passed alone.
6. **Small differences, none a person sees in use.** API errors: an empty error line with an `error` and no status isn't run through the tidier (the same words for every value Claude Code sends); a status number followed straight by a letter counts as whole; letters beyond ASCII count as word characters. Codex: a token count that isn't a number reads 0 in the strip where it read `NaN`, and a null context count is no count where it was 0 %. The holder also runs the suspend check for Ctrl+Z sent as `keys`, and a hello with only one usable dimension counts as no size yet. The tracker treats an account `limited` with no limit facts as still under a limit for a lost sign-in (it waits rather than arming and hiding again). The reader puts any event it changes in place into `changed` (the hub already re-sends those ids), accepts a numeric timestamp as milliseconds, and throws on no odd input.
7. **How alike** (lines over 25 characters, whitespace-normalised, against the fork point's file each replaces):

   | File | Before | After | What still matches |
   |---|---|---|---|
   | `normalize/reader.ts` | 92 | 18 | the record tag names, the three tool words, `if (!st.byId.has(ev.id)) st.events.push(ev)`, commonplaces |
   | `normalize/contract.ts` | 32 | 31 | the event, link and state types (the wire and the fields callers use) |
   | `normalize/text.ts` | 9 | 5 | `typeof` checks |
   | `normalize/workflow.ts` | new | 4 | `script.slice(0, 20000)`, `typeof` checks |
   | `termkeep/keeper.ts` | 48 | 22 | `process.on('SIGHUP'…)`, timers and sets, `{ ok: false, reason: 'not_sent' }`, the role line |
   | `resume/tracker.ts` | 24 | 2 | `import { readFileSync }`, `if (s.state === 'ended') {` |
   | `blockers/api-error.ts` | 25 | 8 | the six limit words, one `kind:` line, the model answer |
   | `codex/core.ts` | 31 | 26 | none of the token lines; the rest is outside this change |
   | `codex/tokens.ts` | new | 2 | `export type Window`, `new Map` |
   | `hub.ts` | 56 | 53 | 45 exported signatures and 8 imports |

8. **The sealed runs' logs** (twelve: five first runs and seven changes) show every file each read or wrote inside its own folder and no command that runs `claude`, `curl` or `wget` or reads `/home/sealed/.claude`. One listed `/opt/node` (the runtime's own folder); one read its own task's output under the sandbox's `/tmp`.
9. **Not proven:** a real phone through the new reader, holder and tracker (the routes ran with the real Claude Code and the fake provider), a real usage limit or lost sign-in carried on, a real Codex thread's token counts, the holder's 12-hour idle end, and a Mac.
## The older look's last pieces, written anew in the Console look (2026-11-17)

The owner chose "Console, spaced" for the whole app ("The Console look"), and the licence audit of 2026-11-15 ("Tier 4") found the kit's older-look branches and the chat's own cards still carrying the original's code: the specs that wrote them had transcribed it to keep every picture the same. They are now written in the sealed sandbox from descriptions of their behaviour and of the Console look only, saying nothing there may run `/opt/claude` or work outside `/job`, and copied in with only their `package` and `import` lines changed. No older-look branch is left in them: each draws the Console look wherever it is, from `kitLook()`, so the Font setting and a theme reach it.

1. **Six jobs** (nebrio-clean): `oldlook-prims` (`Primitives.kt`, `SessionMeta.kt`: the heading line, the activity mark, the card, the button, the state tag, the link chip and its moving mark, the logo, the rule, the round key, a session's quiet marks), `oldlook-forms` (`Rows.kt`, `Fields.kt`, `KitInputs.kt`, `Popups.kt`: a form's pieces, the text boxes, the pop-up windows), `oldlook-cards` (`Transcript.kt`, `AgentCards.kt`: the chat's rows and cards), `oldlook-asks` (`ApprovalCard.kt`), `oldlook-panel` (`StatusModel.kt`, `StatusBar.kt`: the working panel) and `oldlook-strip` (a new `UsageStripView.kt`: the desktop's usage strip, the context ring, the blocked mark and the usage details, moved out of `UsageStrip.kt`, whose rules stay there unchanged; the only hand edit is that cut, deletions alone). The writers had the console kit, `Marks.kt` and `QuestionSteps.kt` as real given code and fresh stand-ins of everything else, dropped on the way in. Every public and internal name and signature callers use is as before, so no caller changed; the working panel's internal model is the writer's own (only `StatusBar.kt` used it).
2. **What still drew the older look, found by a probe** before anything changed: every older-kit piece printed whether it drew with or without the Console look, and the phone's and desktop's suites ran. Without it they were drawn by the desktop's own panes (`GlassCard`, `Pill`, `Seam`, `Planet`, `CountMark`, `MacMoon`, `HomeMark`, `Field`, `popupGlass`), the desktop's session sheet beside the chat (`InfoRow`, `TagChip`, `ModeTag`, `Stamp`, `Hairline`, `Toggle`), the phone's chat (its cards and the working panel), every pushed screen's Back key (`GlyphButton`), Home's logo and computer chip, and `AtlasTest`'s marks. **Never drawn without it**, so gone with no picture changing for them: the older branches of `FieldLabel`, `NavRow`, `Segmented`, `Radio`, `CheckBox` and `Wordmark` (every caller is in a pop-up or a `KitScreen`), the pop-ups' outline with no look (their window always provides one) and `ConnectionChip`'s capsule (every caller passes `glass = false` or provides the look). **Never called**, and deleted: `ToggleRow`, `SessionStamp`, `TopHighlight`, `accentEdge`, `FieldValue` and `rememberFieldValue` (public, but only the kit's own boxes used them).
3. **What changes for the owner.** In the chat, the agent, workflow, terminal and change cards, a turn's end, notices and the working panel are in the Console look: words in the one face and sentence case (`Explore agent`, not `EXPLORE AGENT`), square boxes, no rules across a heading. Their words wrap instead of being cut: a terminal card's lines, a change's file name, an agent's label and result, the working panel's head line; long outputs and changes still fold, to their first or last lines with a line that unfolds them, and never show "…". A terminal card whose command is longer than four lines can now be unfolded too (before, its command was cut). The pushed screens' Back is a square key; state chips are tags; Home's chip badge is square; a sheet's card is as tall as its window allows. On the desktop, its own panes (the list, the session pane, settings, pairing, history, the New session and agent forms) now draw their cards, buttons and headings in the Console look, while their own words stay as they were: a step of L152's "the desktop's own panes", not all of it. At 600 by 640 the desktop's bar of buttons wraps to two lines, so its History pane's note is below the fold there.
4. **Kept, for the owner to decide:** the Font setting's **Original** choice (Manrope for words in the Console layout) is a choice he made on 2026-11-10 and is untouched; every rewritten piece takes its face from the look, so Original and Noto Sans still reach them. Removing Original would leave Console and Noto Sans only. Nothing else offered brings the older look back.
5. **Changes through the sealed folders,** each found by the app's own tests or pictures: prims CHANGE-1 (a mark and its words take the words' own width: `ModeTag` and `Stamp` were drawn one letter per line in a row of siblings), forms CHANGE-1 (a pop-up's card as tall as its window lets it be, 16dp at its sides, a long box's placeholder at its top), cards CHANGE-1 (test tags without the package's name), panel CHANGE-1 (the panel's words back in the semantics tree under each row's sentence) CHANGE-2 (the head line wraps; following scrolls no further than it must) and CHANGE-3 (the opened panel doesn't repeat the command, as decided on 2026-11-09).
6. **The runs' logs** show every file each read or wrote inside its own folder and no `claude`, `/opt`, `curl` or `wget` command; flagged and looked at: the forms writer listing its own sandbox home's `.gradle` and reading its own task output in the sandbox's `/tmp`, and two writers editing their own test files with a Python here-document.
7. **Tests.** The writers' tests stay in their sealed folders, where they pass (prims 77, forms 92, cards 82, asks 88, panel 85, strip 58): most drive the stand-ins' own test hooks (words, haptics, the window). Deleted with the code they tested, each superseded by those: `:desktop`'s `AgentCardsTest`, `TranscriptRowsTest`, `RoundedBoxesTest`, `HelpersTest`, `ApprovalCardTest`, `PanelRulesTest`, `PanelViewTest` and their two `HostFixtures.kt` and `TestSupport.kt` (the previous sealed jobs' tests, several asserting the older look's rounded corners and capitals), and `:app`'s `StatusModelTest` (the original's, Tier 2). Changed: `:desktop`'s `PanesTest`, `TokenWaitTest` and `HistoryTest` read a heading's words as given instead of in capitals, `HistoryTest` takes the first `site` (a card names its project too) and scrolls to the narrow pane's note, and `StatusBarTest` takes the panel's own "This turn" (the pane's facts say it too, and the panel's words are now in the tree). Every other test ran unchanged. From clean, `:app:assembleDebug`, `:shared:desktopTest` and `:shared:testAndroidHostTest` (2,660 each) pass; then `:app:testDebugUnitTest` with `:app:verifyRoborazziDebug` (2,059) and `:desktop:test` (2,085, one skipped as before) pass after the pictures were recorded and `StatusBarTest`'s one change; `scripts/arch-check.py` (one margin exception, the old panel's, taken out of its list) and `license-notices.sh --check` pass. No daemon file changed.
8. **Pictures,** 136 re-recorded, each looked at before and after at the owner's size (378dp, text at 0.85): **the chat** (`chat_rows`, `chat_approval`, `chat_agent_and_workflow_cards`, `agent_done`, `chat_mcp_live`, `chat_reply_panel` and `_open`, `chat_jump_above_panel`, `chat_status_panel_*` (seven), `chat_todo_list`, `chat_question_card`, `chat_plan_card`): the cards and the working panel in the one face and sentence case, square, the panel's head line wrapping, its outline in the ask's colour while it needs you; **every pop-up** (the session sheet and its tabs, `btw_*`, `mcp_tab_*`, `sheet_*`, the pickers, the menus, the confirms, the filter and sort sheets, `kit_gallery_dialog` and `_sheet`): a few pixels' move from the card's side room, the sheet's header facts (`ask first`, the model's box, the timer) in the look's body size, a dialog's title in the look's title size, choice boxes and ticks square; **Home** (`home_*`, `console_home_*`, `font_home_*`, `login_expiry_*`, `tips_home_note`): the computer chip's words at the look's size, the other servers' badge square; **pushed screens** (`file_*`, `files_*`, `changes_*`, `providers_*`, `provider_edit_checked`, `viewer_*`, `scheduled`, `mcp_add`, `mcp_tool`, `plugin_browse`, `connection_log`, `pair_*`): Back a square key, state chips and route chips square tags; **the kit and Settings** (`kit_*`, `settings_*`, `atlas_marks`, `share_destinations`, `agent_*`): state chips as tags, a multi-line box's placeholder at its top; **the tips** (`tips_page` and five pictures cut again: `tip_home_bar`, `tip_home_notice`, `tip_sheet_tabs`, `tip_sheet_top`, `tip_viewer`). None lost words; nothing is cut that wasn't (the folded reply question keeps its two lines, as decided).
9. **How alike, measured as before** (lines over 25 characters, whitespace-normalised, matching any line of the fork point's Kotlin): before 606 of 2,527 (24.0%): `Primitives.kt` 109 of 522, `Rows.kt` 43 of 88, `Fields.kt` 32 of 88, `KitInputs.kt` 31 of 109, `Popups.kt` 37 of 145, `SessionMeta.kt` 33 of 65, `Transcript.kt` 88 of 243, `AgentCards.kt` 62 of 203, `ApprovalCard.kt` 44 of 246, `StatusBar.kt` 58 of 376, `StatusModel.kt` 37 of 202, `UsageStrip.kt` 32 of 240. After 269 of 2,835 (9.5%): `Primitives.kt` 30 of 426, `Rows.kt` 9 of 65, `Fields.kt` 14 of 84, `KitInputs.kt` 6 of 145, `Popups.kt` 18 of 169, `SessionMeta.kt` 8 of 55, `Transcript.kt` 55 of 328, `AgentCards.kt` 41 of 272, `ApprovalCard.kt` 18 of 279, `StatusBar.kt` 49 of 420, `StatusModel.kt` 0 of 285, `UsageStrip.kt` 7 of 125, `UsageStripView.kt` 14 of 182. What still matches is the public signatures, the data's enum values, Compose idioms the layout leaves one way to write (`Spacer(Modifier.width(8.dp))`) and a state's colour (`LinkState.Connected -> HN.accent`).
10. **Behaviour differences, none a rule's:** an agent's report line drops one leading `- ` or `* ` (before, both of `- * x`); an approval's still-open line sits between the step's column and its buttons; the desktop's usage strip is 68dp tall (its agents' key is a full 48dp target); a heading's after-words and trail wrap rather than give way.
11. **Not proven:** a real phone at the owner's small text size (the pictures are Robolectric's), TalkBack on a device (the semantics are tested), the desktop by eye beyond its test window, and a real keyboard over the question card's Other box (`QuestionOtherTest` drives one).

## The turn clock and modes when a session comes back (owner, 2026-11-17)

The owner, of two fixes put to him: "go ahead and do the first two". One is the turn clock that sometimes showed the turn before's time (`status-details-e2e`'s "a turn of its own: the app says 21s, the terminal 0s", item 5 of "The transcript reader, … written anew again"); the other is what "Resume from History, idle" item 8 left for him: every other way a session comes back names its mode.

1. **What Claude Code 2.1.326 does with a queued prompt, measured** (a copy of the e2e's queue part in a throwaway home against the fake provider, with the daemon's debug log on and the throwaway registry read every 25 ms): a prompt typed while the last reply is written gets its UserPromptSubmit **then**, inside the first turn (so it can't start the second turn's clock). The first turn's Stop follows; the queued turn then starts with **no hook of its own** (the next is its first PreToolUse), and the registry stays `busy` throughout, Claude Code rewriting `statusUpdatedAt` for the new turn 72 ms after the Stop in that run. So the earlier note's cause was right in kind but not in its window: a registry read (every 500 ms) that lands between the Stop and that rewrite, not between the Stop and a UserPromptSubmit, sees `busy` with the first turn's stamp, and `hub/registry` gave it as the new turn's start. The window grows with load, which is why it failed more on a busy machine.
2. **The fix** (`dhub-records` CHANGE-1, sealed): the records piece remembers, beside the record and never in its view, when it last went out of a turn; coming into a turn, a stamp no later than that is the turn before's, and the clock starts now instead. A session first seen busy (no turn ended since its record was made, as after a daemon restart) still counts from the registry's stamp, and a stamp Claude Code rewrote for the new turn is taken. With the read in the window, the clock now starts at that read, at most the window's length before the turn really began. `turn-clock-queued.test.ts` puts the measured order together through the real hub and hooks with no timers: it failed on the code before ("it started 20.0s before that (turn one's stamp: true)") and passes now, with its two controls (the rewritten stamp is taken; a turn under way when first seen counts from its stamp). The writer's `change1.test.ts` has 7 (the "now" cases fail with the change reverted).
3. **Where a session came back with no mode named:** a message to an ended session resumed in place (no mode at all, whatever it had), or as a job (none for Bypass or an unknown mode); Restart (`restartShared`, none for Bypass); a move to another provider (none, restarted or started again); a fork of a session open elsewhere (none); the server taking an ended terminal session over (always `default`); the automatic carrying-on after a limit (`resume/delivery.ts`, none); and the server's own (SDK) run, which kept Bypass in its saved record when it ended and came back through Resume or a message.
4. **The rule, as Resume's:** the mode the session had (`default`, `manual`, `acceptEdits`, `auto`, `plan`, `dontAsk`), else `default`; Bypass, none, empty or an unknown word come back as `default`, and nothing is left to Claude Code's own default (auto in 2.1.326, per the brief; not measured here). In two places, so a caller can't miss it: **every resume or fork the terminal piece starts names one** (`terms-sessions` CHANGE-4: the caller's mode when it names one, else the source session's by the rule, also written on the record so the phone sees it before the first hook), and **each caller in `http/send.ts` names it** (`http-send` CHANGE-2, which also gives an ended SDK run the mode it comes back in before anything else, and takeover the session's own mode). A brand-new session asked for with no mode is unchanged. An SDK run that hasn't ended keeps its Bypass.
5. **Not covered, for the owner:** a job's Restart is `claude respawn <id>`, which takes no mode (its own help says only `<id>|--all`); which mode it brings the job back in wasn't measured. Codex's comeback is its own app-server's and has no Claude mode. The SDK's `prepareFork` (a move to another provider with no shared terminals) still saves `default` rather than the session's mode: named, but not the one it had.
6. **Tests, failing first:** `resume-modes-send.test.ts` (67: 54 failed on the code before) and `resume-modes-start.test.ts` (26: 24 failed before; the two passing are the controls, a named mode used as named and a new session unchanged), covering each path above for six kinds of mode; `resume-job-e2e.test.ts` now writes in an ended plain session that had been in Bypass, and checks the real Claude Code 2.1.326 was started `--resume <id> --permission-mode default`: on the code before it was `--resume <id> -- <prompt>`, no mode. The writers' own: `http-send` 289 (Change 2's tests in `test/http/send-change2.test.ts`, and Change 1's "still pass no mode for Bypass" now expecting `default`), `terms-sessions` 89 (`change 4:` tests in `shared.test.ts` and `jobs.test.ts`, and their resume and fork arguments now with the mode).
7. **Sealed runs:** three, one after another. Each run's log shows every file it read or wrote under `/job`, and no command running `claude`, `/opt`, `curl` or `wget`, reading `/home/sealed/.claude` or naming another `/home`; the `dhub-records` and `http-send` writers copied their file to the sandbox's private `/tmp` while reverting their change to see their tests fail, and put it back. Before the runs each copy was proven by reproducing today's files byte for byte from the job's files; after, every copied file differs from its source only in `import` lines and the tests' paths to their source. Matching lines against the fork point didn't move: `records.ts` 17, `sessions.ts` 4, `send.ts` 7.
8. **Checks:** `tsc` clean; `npm test` 5,174 tests, 5,173 passed and 1 skipped, none failed (load 4.9 at its start); `arch-check.py` and `license-notices.sh --check` pass. `status-details-e2e` after the fix: 15 of 15 in a row at load 3.4 to 12.3 (`uptime`'s one-minute figure before each), then 8 more turn about with the base commit's daemon (a plain copy of `64d25533`) at load 5.1 to 10.4: after 8 of 8, before 7 of 8 (its failure's words weren't kept). So 23 of 23 after the fix and 8 of 9 before in these runs, with the earlier notes' 2 failures in 11 before; together with the unit test that shows the cause, it's taken off CLAUDE.md's known flakes. Twenty-three passes don't rule out another rarer cause. `reopen-e2e` and `resume-job-e2e`: 5 of 5 each at load 8.9 to 13.6. No Android change.
9. **Not proven:** a real phone, a real model, and a real `claude agents` job resumed with the mode through this route (the job path is unit-tested; the e2e's resumed session is a plain one).
## The terminal view kept in step, and BTW naming the question (owner, 2026-11-17)

The owner, with a picture of a `claude agents` job open on his phone (0.28.134) against his second server, which runs an older server: "its terminal is all messed up and when I try to do it by the way or something it says there's a question and terminal but there's no f****** question I can't see anything". The page said 83 by 59; Claude Code's frames were drawn over each other, never cleared, with a column of single letters down the right edge. Later the same day: "when I'm typing by the way and then like I need you pop up pops up then I have to close by the way it does save what I've been typing but then even when I send the by the way it still saves what I've typed instead of clearing it out once it's actually submitted and I do think there's some kind of race condition where like by the way happens but then I don't pick it up so then it's blocked on the terminal but then it's not here and vice versa".

1. **The scrambled terminal: another `claude attach` client drew it last.** Measured on the real Claude Code 2.1.326 (`term-sync-e2e.test.ts`, the fake provider): Claude Code draws a job for the last of its `claude attach` clients to attach or resize, and sends every client the same frames (docs/PROTOCOL.md, "A `claude agents` job drawn for another size", measured before on 2.1.322). With Hypernova's holder at 100 columns and a second `claude attach` at 140 (the owner's own window, which Hypernova knows nothing of), the holder's own screen had its rules wrapped onto the next row, the status line pushed to the right edge and the input box gone (`test/fixtures/attach-screens/drawn-for-140-in-100.txt`). A phone opening the terminal at the size the holder already had changed nothing: the holder's size didn't change, so `claude attach` never told Claude Code, which went on drawing for the other window. The phone drew exactly what the holder had, so the page wasn't wrong; what it was given was. The 2026-11-10 refused rename (D6a) was the same second window, at 84 by 59.
2. **Fixed on the server: a phone's view of a `claude attach` holder is drawn for its own size first.** Before the relay connects the phone (and after following a `moved`), it makes Claude Code draw for the size the holder will have: the phone's when no terminal window is on the holder, else the window's. A viewer connection of its own takes one row fewer and back, as typing's redraw does, and the phone's view connects once Claude Code has gone quiet (at most about a second), so its snapshot is the redrawn screen; what the phone sends meanwhile goes on after, in order. Any other holder connects at once, as before. It's the daemon's doing over the fixed holder protocol, so holders started before the update get it too. Sealed: nebrio-clean `terms-holders` CHANGE-2 (`redrawFor`, and the relay's start); `terms.ts` exports it as `redrawAttach`, one hand-written line.
3. **Not fixed: a window that resizes while the phone watches takes the drawing back.** That's Claude Code's rule for its clients, and stealing it back on a timer would scramble the owner's window instead. Reopening the terminal, rotating or a pinch draws it for the phone again.
4. **A second cause, on the page: output and size changes out of order.** xterm.js parses what it's given in later tasks, but a resize and a reset act at once, and the app hands the page several items at a time. So output drawn for one size, followed by a `state` with another, was laid out at the new one; and a snapshot after a reconnect was written over output from before it that was still being parsed, so old lines showed through. `scripts/term-page-check.mjs` now checks both, comparing the page with a terminal that took the same items in turn: the xterm.js page failed two of the three, the 0.28.134 page (before the 2026-11-17 rewrite) the same two, so it predates the rewrite; the Ghostty page writes at once and passed. Fixed in the sealed page (nebrio-clean `term-pages` CHANGE-2): the server's size and a snapshot's reset wait for the output before them, and output after them waits behind them; the page's own resizes (fitting, a pinch, taking the size back) act at once, as before. Both pages keep the owner's gestures: `term-zoom-check.mjs` 38 of 38 and `term-pages.mjs` 14 of 15 as before (its one failure is the old background colour); the rewrite changed no resize behaviour.
5. **The refusal: a /btw panel never put away.** Measured: a side question asked while another client draws the job can't be read (the panel's rows wrap into each other: `attach-screens/btw-panel-drawn-for-150.txt`), so after four minutes it came back `unseen` and the panel stayed open; Claude Code's registry then says `waiting`, the box is gone, and typing's redraw doesn't run on a waiting job. Every side question after it was refused with "Claude is showing something in the terminal (a question or a menu)", while the phone, drawing the scrambled screen, showed none. Even with the other window gone and the panel readable again, nothing put it away. That is his "blocked on the terminal but then it's not here".
6. **Fixed: a /btw panel always ends put away or reported.**
   - While a side question is read, a panel out of sight for 3 seconds gets the terminal drawn for its own size (at most every 5 seconds), so it's read.
   - Every way out puts the panel away with Space (never Esc) while it's on the screen and the terminal is still the session's, and checks that it went, once more after a redraw. Out of time, it takes one last look first, and an answer there still counts.
   - A side question that finds no box draws the terminal for its own size, then reads what's there. A /btw panel that's done (from an older server, or typed in the owner's window) is put away and the question typed; when it's this session's own unread one, its answer is taken from it. A panel still answering is left alone and the refusal names it: "A side question is still being answered in the terminal: “…”. Ask again once it’s answered."
   - The panel of a job with no name of its own still can't be read: its `claude attach` is titled "Claude Code" while the panel shows, which reads as another job's view ("Waiting for you with nothing to answer", 7). Loosening that is still a safety question, so it's unchanged.
7. **The refusal names the question.** For a menu or dialog it says the question's first line and its choices, as read: "Claude is asking in the terminal: “Bash command: Do you want to proceed?” (1. Yes · 2. Yes, and don’t ask again for npm run build comm… · 3. No). Answer it first, in the chat or in the terminal." (a title and the line that asks; choices cut at 48 characters, six at most; `protocol/fixtures/rest-btw-refused-menu.json`). The refusal also carries `showing` (`kind` `menu` with `title` and `options`, or `btw` with `question`), optional, for a later client; phones show the words. Anything else the server can't read: "Claude is showing something in the terminal that Hypernova couldn’t read. Open the terminal to see it."
8. **On the phone, the BTW tab keeps the refusal over the box** instead of a toast: "Not asked", the server's words, and Open the live terminal (picture `btw_refused`, 378 dp at text size 0.85). Answering in place is the chat's own card for the terminal's menu, which the words point to. What was typed stays, as a refused question always kept it.
9. **The phone and the terminal agree on whether one is open.** The server keeps side questions in memory, so a restart forgot one being answered and the BTW tab said "answering" for good. Now when the server answers none, or another, for one the tab shows as being answered, it's "couldn't be read here" with Open the terminal (`Asides.heard`). The chat's card over the prompt box follows the same answers only once the tab is opened: the session screen that polls for it is sealed (nebrio-clean `session-screen`) and wasn't changed for this.
10. **What's typed, kept after sending: not reproduced.** A screen test types in the tab, closes the sheet, opens it again and asks: the box and the kept text are empty, before and after this change (`askingAfterTheSheetClosedAndOpenedAgainClearsTheBox`). What's typed is kept on purpose when a question is refused, and with (5) every question was refused, with a toast that went in a few seconds; that would look like a sent question that kept its words. The voice box only writes back the words it put there itself. Not ruled out: a real phone's keyboard re-committing words it was still composing when the box was cleared, which Robolectric can't show.
11. **For k1:** its server has to be updated for (2), (5) to (7) and (9)'s server half; the page's (4) and the tab's (8) come with the app. Until then, rotating the phone or a pinch on the terminal page (a real change of size) makes Claude Code draw for the phone, and a /btw panel left open there is put away with Space in the terminal (never Esc, which would stop a turn once the panel is gone).
12. **Tests:** `term-sync-e2e.test.ts` (real Claude Code 2.1.326 against the fake provider, not in CI): a phone opening a job a second `claude attach` drew last sees the box and exactly the holder's screen; a panel hidden by the other window's resize is read and put away; a panel left open is put away and the next question asked, and one still answering is named; a menu is named. All four failed on the code before (each on its own: "the holder drawn for its own size again", "the answer", the old refusal, the old words). `terms/holders/redraw.test.ts` (9, sealed, a stand-in `claude attach`); `aside.test.ts` (`panelOf`, the hidden panel unread, `menuWords` on real dialogs and 2.1.326's /model); `term-page-check.mjs` 43 of 43 (37 before, and six new, both pages); `BtwTabTest` (the refusal and the forgotten question failed on the tab before; the reopened sheet passed both ways); `AsidesTest`; the contract fixture both sides.
13. **Sealed runs:** `term-pages` CHANGE-2 and `terms-holders` CHANGE-2 each opened nothing outside its folder and ran no `claude`, `/opt`, `curl` or `wget` (the one command naming `claude attach` wrote NOTES.md). Copied in with only import lines changed (the page keeps its notice line; the Ghostty page byte for byte); the mapping was first proven by reproducing the earlier copies byte for byte. Against the fork point: `holders.ts` 5 of 445 lines alike (5 of 388 before; nothing new matches), `term/index.html` 9 of 301 (9 of 290).
14. **Not proven:** the owner's phone and k1 (its server version and its other window are inferred from the picture and from D6a, not seen); a real phone's WebView for the page's order; Claude Code versions other than 2.1.326 for the redraw and the hidden panel; a Needs-you dialog opening while a panel is open (the guard stays: Space only while the panel itself shows).

## No request after unpairing: the stray GET / (2026-11-17)

Since about 2026-11-16 every full Gradle run had one shared test fail on extra requests, a different one each time, and each passed alone: `LiveHubUnpairTest` ("nothing is requested after unpairing expected:<2> but was:<4>"), `HubLinkUnpairedTest` ("requests: [GET /v1/health, GET /v1/snapshot, GET /, GET /] expected:<2> but was:<4>"), `LiveHubConnectingTest`'s "nothing is asked before start()", `LiveHubLifecycleTest.foregroundFalseDoesNothing` and `HubLinkRetryTest.theAlarmDoesNothingOnceSomethingElseStartedTheAttempt`. It could have been a phone asking a server after it was unpaired.

1. **It wasn't the app: another program on the test machine knocks on new loopback ports.** Measured, not reasoned: a temporary recorder in the three fake servers (`LinkFakeServer`, `LiveServer`, `FakeDaemon`; removed after) wrote down, for each request outside `/v1/`, its headers, the TCP connections on its port with the process that owns each (`ss -tnp`), and the test JVM's threads. In one whole `:shared:desktopTest` run the two `GET /` came to a `FakeDaemon` port with `User-Agent: Go-http-client/1.1`, `Connection: close`, `Accept-Encoding: gzip`, one with `Host: 127.0.0.1:<port>` and one with `Host: localhost:<port>`, each on a connection of its own, from a long-running local helper that isn't part of Hypernova and isn't the test JVM. Its program file changed on 2026-11-16, which fits when the failures began (not proven to be why). The app's only HTTP client is OkHttp (`okhttp/4.12.0`), and `LiveHubConnectingTest`'s failing test never starts its hub. The `hub-assembly` writer saw the same program knock during its own sealed run, and Gradle logs it as "Failed connection handshake… Did not receive connection preamble" on its worker port.
2. **Not a product bug.** No path in `HubLink`, `LanRouter` or `LiveHub` asks for `/`: the route's probes are `GET …/v1/health`, and every other request is a `/v1/…` route. The rule from "The hub, written anew", item 6, stands: from unpairing on, no new request is started. The earlier one-off failure in that section's item 8 fits this cause too.
3. **The fix is in the tests' fakes: they count only the app's requests.** A request counts when its `User-Agent` starts with `okhttp/`. Any other is answered 404, changes nothing (no hook, no certificate, no socket, no set answer) and is kept apart in a new `strangers` list. A stray `GET /` from the app's own client is still counted, so a real one would still fail these tests. `LinkFakeServer` changed through `hub-link` CHANGE-7 and `LiveServer` through `hub-assembly` CHANGE-3 (sealed). `FakeDaemon` isn't a sealed file and was changed here by hand.
4. **Tests, failing first.** `StrangerLinkTest`, `StrangerLiveHubTest` and `live/StrangerDaemonTest` (3 each, written here; the last also runs on Robolectric in `:app`, as every `hubTest` does, with the knock in `live/LoopbackStranger.kt`) play the knock with a plain socket at the moment the failures showed it (after unpairing, before `start()`), and read the start of each answer before counting, so there's no timer. All 9 failed every time on the fakes before (`:shared:desktopTest` and `:shared:testAndroidHostTest`), with the reported words: "requests: [GET /v1/health, GET /v1/snapshot, GET /, GET /] expected:<2> but was:<4>". The sealed writers added `LinkFakeServerTest` (5) and `LiveServerTest` (6), on what the fakes count and answer.
5. **Sealed runs:** `hub-link` CHANGE-7 and CHANGE-8 and `hub-assembly` CHANGE-3, one after another, changed only tests: the fake servers and new tests of their own. The real program knocks during those tests too: `hub-assembly`'s writer saw it and checked `strangers` loosely from the start, while `LinkFakeServerTest` required exact lists and failed once in 35 runs here (its message was overwritten before it was read). `hub-link` CHANGE-8 made its checks of what's set aside allow for extra `GET /`; what's counted is still checked exactly. Nothing under either job's `src/main` or build files changed (checked by hash). Each run's log shows every file it read or wrote under `/job`, and no command naming `claude`, `/opt`, `curl`, `wget`, `/home/sealed/.claude` or any other `/home`. Copied in with only the `package` line changed and the stand-in host's imports dropped. The mapping was first proven by reproducing every earlier copy of both jobs byte for byte (`HubInterfaceTest` and `LiveHubDelegationTest` also map host types in subpackages to their real imports, and weren't touched).
6. **Not done: other fakes can still be knocked on.** Tests over `CallsRig` take the next request in order, and tests over `DataApiFakes`, `DataPairingFakes`, `LanTrustKit` and the self-update rigs count or take every request their server gets (`ChatRig`'s look requests up by path, which a `GET /` doesn't match). A knock that lands while one of them counts would fail it the same way, with `/` where a `/v1/…` was expected or one or two too many. Their kits are sealed pieces of their own (`hub-calls`, `data-api`, `data-pairing`, `lan-trust`, `update-installer`) and weren't changed here. One already has: in one of the three whole runs below, `LanTrustSecurityTest.rule9_aPlainHttpLocalAddressNeverMakesLocal_andTheBaseUrlIsUsedExactlyAsStored` failed on both targets at once with "expected:</[lantrust/base/v1/health]> but was:</[]>": a `GET /` on its plain base server, where the app only ever asks for `/lantrust/base/v1/health`. `LanTrustKit` also counts TCP connections (`TlsServer.connections`, `CountingSocket.accepted`), and a knock is a connection there whatever it sends, so a `User-Agent` rule can't cover those; they'd need the connection's owner checked, or the program told to leave these ports alone.
7. **Runs** (load is `uptime`'s one-minute figure). The named tests alone (`LiveHubUnpairTest`, `HubLinkUnpairedTest`, `LiveHubConnectingTest.beforeTheFirstSnapshot…`, `LiveHubLifecycleTest.foregroundFalseDoesNothing`, `HubLinkRetryTest.theAlarmDoesNothing…`, `ErrorsTest.a401OnTheSnapshot…`, the three `Stranger*Test`, `LinkFakeServerTest`, `LiveServerTest`: 31 tests) ten times on both targets after CHANGE-8: 10 of 10 green, load 5.5 to 17.7. Before CHANGE-8, 9 of 10, the one failure `LinkFakeServerTest`'s (item 5). The whole of `:shared:desktopTest` and `:shared:testAndroidHostTest` (2,685 each) three times: runs 1 and 3 green, run 2 the `LanTrustSecurityTest` failure in item 6 (load 10.2, 6.4, 4.2 at their starts). **Gradle's build cache answers a test task whose inputs haven't changed with the last results** (`org.gradle.caching=true`): a second run of the same tests reran nothing until `--no-build-cache` was added, so repeat runs need it. Every count here is from runs whose results carry their own time. CLAUDE.md's whole Gradle command from clean (load 3.1 at its start, 8.9 at its end): `:app:testDebugUnitTest` 2,099 green (`live/StrangerDaemonTest` among them, on Robolectric), `:desktop:test` 2,087 green with one skipped, `:shared:testAndroidHostTest` 2,685 green, the pictures and the classpath check pass; `:shared:desktopTest` 2,684 of 2,685, the one `SelfUpdateNetworkTest.download_aStalledDownloadTimesOutAsNetwork` ("expected:<1> but was:<3>" on its plain socket's connection count): the same two knocks on another unchanged kit (item 6).
8. **Not proven:** that the program's update on 2026-11-16 is why the failures began; how often and on what it knocks (one or two servers per whole run here); that the app never sends a stray request on a real phone (only that none of these tests' fakes saw one from OkHttp).
## The Original font becomes Plus Jakarta Sans (owner, 2026-11-17)

Manrope, the words' face since the start, came with the forked project. The owner asked for an open-source font like it and, offered candidates, said: "just do whatever one you recommend". So Plus Jakarta Sans replaces Manrope everywhere Manrope was: Atlas's words (`Type`), the Font setting's second choice, the Console pieces and the chat with that choice, Mermaid's diagrams and the checklist page. docs/DESIGN.md, "Type", has the details.

1. **Why Plus Jakarta Sans.** A geometric sans with round forms, as Manrope is, variable from 200 to 800 (so the wordmark keeps its weight 200), with tabular figures (`tnum`), under the SIL Open Font License 1.1 with no Reserved Font Name. Its x-height is 0.536 of the em against Manrope's 0.540, so text keeps its size. 25 open faces were measured against Manrope (x-height, cap height, width, features, coverage, and glyph overlap with Manrope's at the same x-height).
2. **The alternatives considered.** **Geist** (Vercel; 100 to 900, x-height 0.530, Cyrillic and Greek, 165 KB) and **Onest** (100 to 900, x-height 0.527, Cyrillic but no Greek, 189 KB). By glyph overlap with Manrope both came a little closer than Plus Jakarta Sans (Onest 0.72, Geist 0.70, Plus Jakarta Sans 0.67, of 1); the choice is the recommendation the owner accepted, not the top score.
3. **The file:** `res/font/plus_jakarta_sans.ttf`, Plus Jakarta Sans 2.071, the variable `PlusJakartaSans[wght].ttf` from Google Fonts (`ofl/plusjakartasans`; upstream https://github.com/tokotype/PlusJakartaSans), unmodified, its name table reading Plus Jakarta Sans. Its licence is `third_party/fonts/OFL-PlusJakartaSans.txt` (copied into the APK's `assets/legal/` and the desktop's packages with the others; the same OFL 1.1 text as Manrope's but for the copyright line). `manrope.ttf` and `OFL-Manrope.txt` are gone; `NOTICE` and `THIRD-PARTY-NOTICES.md` name the new face, and the server package's row now names only JetBrains Mono, the one font it ships.
4. **In code:** `R.font.plus_jakarta_sans`, the desktop's `fonts/plus_jakarta_sans.ttf` (still copied by its build from the app's `res/font`), and `PlusJakartaSans` in `Tokens.kt` with the same weights (200, 400, 500, 600, 700). Mermaid's page loads it as `PlusJakartaSans.ttf`, family "Plus Jakarta Sans".
5. **The setting keeps its three choices.** The labels name fonts ("Noto Sans"), so "Original" is now **Plus Jakarta Sans**. The stored value stays `original` (`FontChoice.Original`, key `"original"`), so a phone that had picked it keeps it with the new face; `FontSettingTest.pickingAFontShowsAtOnce` holds the label and the stored word.
6. **No `ss01`.** `Type`'s words styles asked for `ss01, tnum`. Manrope has no `ss01`, so it did nothing; Plus Jakarta Sans's swaps G I K U a f g h i j k l m n r t u y for other shapes. The styles now ask for `tnum` alone, so the letters are as the face designs them. Noto Sans has no `ss01` either, so its pictures didn't move.
7. **What it costs:** the debug APK grows by 11,526 bytes (61,300,192 to 61,311,718; the font is 176,288 bytes against 164,700, 79,125 against 67,807 compressed). Plus Jakarta Sans has no Cyrillic and only three Greek characters (Manrope had both), nor the non-breaking hyphen in "Wi‑Fi" or ↵; Android and the desktop draw those from the system's font.
8. **Two pieces needed a change in the sealed sandbox.** The update banner's line was at most two lines, ellipsised; with the wider letters, "…then try again." lost its last word at the owner's small text size. `update-screens` CHANGE-1 lets it wrap whole and the banner grow (its new test, `UpdateUiLongLineTest`, stays in the sandbox since it drives the stand-ins; 41 tests pass there). The checklist page named Manrope in its stylesheet link and CSS: `daemon-qa` CHANGE-2 names Plus Jakarta Sans (37 tests and `tsc` pass there). Both runs opened nothing outside their folders and ran no `claude`, `/opt`, `curl` or `wget`; both copies were made by a mapping first shown to reproduce the earlier copy byte for byte, and differ from their sealed source only in the notice, `package` and `import` lines. The tip "Swipe a banner…" is cut 24 px taller to hold the taller banner, and its outline follows (`Tips.kt`).
9. **Pictures:** 51 re-recorded, each looked at beside the old one: every screen with Atlas's words in the sans (in the Console choice too, where Atlas's screens still use it), the Font setting's three pictures with the new label, the Original choice's Home, chat and kit pictures, the update banner (three lines, whole), and the tips page. The tips pictures `tip_banner` and `tip_viewer` were cut again. Nothing is cut off; the letters are a little wider and the lines a little shorter where no line height is set, so some rows are a few pixels shorter. The session's status band, one line that scrolls, now reaches past the edge on the 378 dp chat picture and fades there, as designed. No phone picture draws the wordmark; the desktop's sessions screen does, and its renders (`RendersTest`) show it at weight 200.
11. **Checks**, from clean: `scripts/arch-check.py`, `license-notices.sh --check`, and `:app:assembleDebug :app:testDebugUnitTest :app:verifyRoborazziDebug :shared:compileKotlinDesktop :shared:desktopTest :shared:testAndroidHostTest :desktop:test :app:checkRuntimeClasspath` pass with no failure (`:app` 2,096, `:shared` 2,665 on each target, `:desktop` 2,087 with one skipped; none needed a rerun). `WordsTest.theFontsAndTheMarksComeFromTheApp` finds the desktop's copy of the new file. The daemon: `tsc` and the checklist's route tests (`server-qa`, `server-gates`, 16); the whole suite wasn't run, as only the page's two strings changed.
10. **Not proven:** a real phone and a real desktop (how its thin strokes and narrower word spaces read over the chart at the small size, and its "1", whose flag makes it close to an "l" at small sizes), Mermaid's diagrams in a real WebView (no test draws them), and the checklist page in a browser (Google Fonts serves the face; no test loads it).
## Claude Code 2.1.327: the /mcp screens (2026-11-17)

Claude Code on the server moved to 2.1.327, and `mcp-session-e2e.test.ts` failed its shared-terminal and `claude agents` tests every time, each run alone (`TypeError: Cannot read properties of undefined (reading 'status')`: the reply had no rows). 2.1.327's changelog says `/mcp`'s pages now "share one layout with Back entries and arrow-key navigation". Everything below was recorded on the real binaries kept side by side (2.1.326 and 2.1.327) in throwaway homes and `CLAUDE_CONFIG_DIR`s, hooks off, the fake provider, the e2e's own tiny and failing stand-in servers, prompts titled "[Hypernova test]", by a scratch recorder driving one shared terminal through the daemon's own `typeInto`, `pressKeys` and `termScreen`.

1. **What 2.1.327 changed on each screen** (fixtures `daemon/test/fixtures/mcp-screens/v327-*`, beside 2.1.326's typed answers in `v326-*`):

   | | 2.1.326 | 2.1.327 |
   |---|---|---|
   | The list's title and keys | `Manage MCP servers`, `Enter to confirm · Esc to cancel` | `MCP servers`, `Enter to view · Esc to close`; rows, marks, counts, scopes and `↓ n more` unchanged |
   | A server's page | `Tiny MCP server`; options numbered (`❯ 1. View tools`, `2. Reconnect`, `3. Disable`); `Esc to back`; Up and Down wrap | `tiny` over `MCP server`; options unnumbered at the cursor's indent, `Disable in this project`, and a last `Back`; `Esc to go back`; Up and Down stop at the ends. The status line and the command and file lines are as before |
   | The tools | `Tools for tiny`, `Esc to back` | the same rows, `Enter to view · Esc to go back`; Enter on a tool opens a detail page (`Full name: mcp__tiny__wipe`) |
   | No servers | `No MCP servers configured. …` | `No MCP servers loaded. If you just added one, restart Claude Code. …` |
   | `/mcp reconnect x` | `Successfully reconnected to x`; `Couldn't reconnect to x`; `x requires authentication. …` | `Reconnected to x`; `Couldn't reconnect to x`; `x needs sign-in. …` |
   | `/mcp enable\|disable x` | `MCP server "x" enabled`, `… is already enabled` | `Turned on MCP server "x"`, `MCP server "x" is already on` (and off) |
   | Unchanged | | `MCP server "x" not found`, `"x" is disabled — enable it in /mcp first`, the other-session sentences, the answer shown right-aligned above the box while Claude works, `MCP dialog dismissed`, Esc from a page back to the list, from the list closed, a reopened list's cursor on its first row |

   2.1.326's failed reconnect already said `Couldn't reconnect to x` (the reading knew 2.1.317's `Failed to reconnect to x`); its outcome was right, from the state read back, but without Claude Code's words in `said`.
2. **What the phone saw on 2.1.327.** Measured with the daemon's code before this change driving 2.1.327: the first look answered no rows and `unread` `unseen`, "The terminal didn't show its MCP screen. Open the terminal to look." Worse, the daemon closes `/mcp` only while it recognises its dialog, so the list was left open in the person's terminal; `watchMenus` then offered it to the phones as a question titled "MCP servers" (its scope line, with the config file's path, as an option), every later look said `waiting` ("Claude is showing something in the terminal…"), and every action was refused with it before anything was typed. Settings' MCP pages were unaffected (they ask a process of their own).
3. **The fix** (`mcp-screen.ts`, `mcp-session.ts`; neither is sealed): the list is found by either title, the bare one only with its server count under it and its keys' line below (a `/mcp reconnect all` progress box has the title and count, never the keys), the last one on the screen; a page and the tools by `Esc to back` or `Esc to go back`; a page's options numbered as before, or else the run of lines at the cursor's own indent, each only words (no path, address, colon or token punctuation), so the command and file lines, further left or further right, never join it; the tool detail counts as `/mcp`'s dialog, so it's closed too; "No MCP servers configured." or "loaded."; the answers in both wordings (a reconnect "Reconnected to x" but not "Reconnected to x, but couldn't load its tools"; the other-session sentence with or without quotes around the name). Driving: to reach View tools the cursor moves up or down by the difference and Enter goes in only once the cursor is seen on View tools (before, a page that opened lower down got Enter on another option, which could reconnect or turn the server off; never seen, as both versions open a page on its first option). The phone and the wire are unchanged: `said` carries Claude Code's own words, so a 2.1.327 server says "Reconnected to tiny".
4. **Arrow keys** ("Arrow keys on most permission prompts stop at No instead of wrapping"). Nothing the daemon answers relies on wrapping: `answerMenu` (permission prompts, questions, plan approval, the usage-limit menu, checklists) and the model and effort confirm move by the difference between the cursor and the choice and read the cursor back; the holder's trust prompt presses Down until "Yes, I trust this folder" is under the cursor, which it already is when the prompt opens; `/mcp`'s list wraps on both versions (recorded) and is walked down from its first row; the page now moves either way (3). The e2e tests that answer real menus pass on 2.1.327 (9).
5. **Sealed changes:** none. `mcp-screen.ts`, `mcp-session.ts`, `played-mcp-term.ts` and the tests aren't from a sealed job (nebrio-clean `terms-sessions` keeps copies of the 2.1.317 screens as data only), and nothing sealed reads `/mcp`'s screens.
6. **Tests, failing first:** `mcp-screen.test.ts`, six new (2.1.327's list, page, tools and detail, which screen it is, its answers; 2.1.326's answers), all six failing on the reading before; `mcp-session.test.ts`, five new (a 2.1.327 terminal read and closed; reconnect, a failed one and off by their new words; its tools through the unnumbered page; "No MCP servers loaded" with no Esc; a page opening below View tools, on 2.1.317's and 2.1.327's screens), all five failing before (the last one on 2.1.317's screens with "Enter on the page's option 2, not View tools"). The played terminal (`played-mcp-term.ts`) learned 2.1.327's indent, Up, and where a page opens. `mcp-session-e2e.test.ts` now takes either reconnect wording and waits for the box with the reader's own check; all four pass alone on 2.1.327 and on 2.1.326 (`HN_E2E_CLAUDE`).
7. **The fixtures** are the recordings with the scratch folder's name, the stand-in server's token and the machine's node path each replaced by made-up characters of the same length, so every line keeps its width.
8. **Found, not changed here (sealed `terms-sessions`):** a person who opens `/mcp` in a shared terminal themselves has it offered to the phones as a question, on 2.1.326 and 2.1.327 alike, and the server page's offer carries its whole command line in its body, a stand-in's `--token` value included (seen in the hub's session record; not followed to a phone).
9. **Checks:** `tsc`, `scripts/arch-check.py` and `license-notices.sh --check` pass. Every `test/*e2e*.test.ts`, each run alone on 2.1.327: 33 files, 88 tests, all passing, among them those answering real menus and dialogs (`start-mode`, `sdk-question`, `model-confirm`, `checklist-menu`, `start-dialog`, `stale-ask`, `mode-switch`, `prompt-suggestion`, `queue-edit`, `rewind-follow`, `signin`). `npm test`: 5,202 tests, 5,200 passing, one skipped, one failing under load: `status-details-e2e` ("after a prompt taken in: the app says 10.3s, the terminal 7s", on the known list), which passed alone twice.
10. **Not proven:** a real phone; a server needing sign-in on 2.1.327 (its list row and page weren't drawn here: the typed answer's words are from the binary); a plugin's or a claude.ai connector's row; a narrow terminal's cut names on 2.1.327; Claude Code versions between 2.1.317 and 2.1.326 other than 2.1.326 itself.

## Short Needs-you alerts (owner, 2026-11-17)

The owner, with a picture of the banner over a session showing another session's whole twenty-line Bash command: "I don't need all the details and notification like this the notification just needs to be really short probably don't even need what the actual command is". Of the ways offered he chose "Banner + notifications", and then, the same day: "I think in the Android notification allows me to allow or deny maybe we should do the same thing here too where I can either click on the notification or I click on a button to allow or deny and like a two [line] summary similar to the session list where it's just the first two lines make sure that for notifications I'm allowed to click allow [or] deny as well notifications and banners".

1. **What says "Needs you" with a command or a tool in it**, and what happened to each:

   | Alert | Before | Now |
   |---|---|---|
   | The banner over the app for another session's ask (`ui/components/Banner.kt`, placed by `ui/App.kt`) | "Needs you", the session, then the ask's whole summary (an agent's "x asks: …"), every line, no buttons | Changed (2) |
   | An approval's notification (`data/notify/ApprovalCards.kt`) | "<session> needs you", the summary, the expanded text the exact command or the summary and the ask's reason; Deny, and Allow beside a command up to 240 characters on 4 lines | Changed (3) |
   | A terminal's permission dialog's notification (`NoticeCards.kt`, a `Waiting` notice) | "<session> is waiting for you", the tool, the command and the question; No, and Yes beside the whole command (240 characters, 4 lines) | Unchanged: it's a waiting session's notice, and its Yes already sits beside the whole command. Left for the owner to say |
   | The desktop's tray alert (`TrayAlerts.kt`) | "<session> needs you. Open the window…": who, never what, no buttons | Unchanged: already short, with no command and no Allow |
   | The background connection's "1 needs you", the widget, the session's own approval card in its chat, Home's cards | | Untouched, as asked. The desktop has no in-app banner |

   No notification setting turns Allow on or off: the switches (the master, the groups, nothing per server since 2026-11-08) only decide whether an approval's notification is posted, and still do. The only "allow" in Settings is Android's own notification permission.
2. **The banner.** For an ask's notice (a tool's, a question, a plan): the "Needs you" tag with "<session> · <tool>" beside it ("Nebrio · Bash"; an MCP tool by its own part, `mcp__github__create_issue` as `create_issue`; "Question" or "Plan"), wrapping, never cut; under it one line of what it asks, the same text a Home card reads (the exact command, or the summary, the question or the plan's first line, masked and on one line), held to two lines and cut with "…" like a Home card's; then the buttons, 48 dp, square:

   | Ask | Buttons |
   |---|---|
   | A tool whose whole command fits the line (3) | Deny and Allow, the app's usual pair |
   | A tool whose command doesn't (too long, three lines or more, anything masked) | Deny and Open |
   | A question or a plan | Open |
   | An ask answered elsewhere meanwhile | Open, with the notice's own words masked on one line |

   Open and a tap on the banner open the session (Home under it, as before), where the whole command and its Allow are. While an answer goes, the buttons give way to "Allowing…" or "Denying…"; through, the banner goes; not through, the buttons come back. The answer runs in the banner host's own scope, so the banner leaving doesn't cancel it. TalkBack hears one sentence, "Needs you · Nebrio · Bash. npm test", with the buttons and the × as their own buttons. The swipe, the ×, the put-away rule and every other kind of banner are unchanged. Where the whole command shows, it shows whole, wrapping onto a third line if the phone's width needs it, never cut beside Allow.
3. **The notification of an approval:** title "Needs you · <session> · <tool>" (`needs_you_head`; with no session or no tool, `needs_you_head_plain` with the one there is; with neither, the old "A session needs you"); text the same short line, cut at 80 characters after a whole word with "…"; the expanded text only that line (and, as before, the choices' own words listed for a question, and "That answer didn't reach your computer" when it didn't): no reason, no summary, nothing longer. Buttons: Deny, then Allow when the line is the whole command, else Open, never both; a question's and a plan's own buttons as on 2026-11-09. The lock screen shows the title and "Unlock to see what it wants to run.", never the line. The channel, the id, the sound and vibration, the grouping (there's none), the sub text, the switches and what's remembered are unchanged.
4. **"The whole command" is one rule for both** (`data/NeedsYouSummary.kt` in `:shared`, new and hand-written, not from the original): Claude Code's exact input as `AllowRule.answerable` gives it, at most 80 characters (`LINE_MAX`) on at most 2 lines, unchanged by the masker. 80 is a guess at two lines of a banner or a notification at the owner's small text size on a 378 dp phone: decided while building, for the owner to overrule. It's narrower than the notification's old 240 characters on 4 lines, so a command of 81 to 240 characters that had Allow on its notification now has Deny and Open: that follows from "the whole command shown in the two-line summary" with Allow only beside it. Home's cards are unchanged and still allow beside a cut command (2026-11-11, 7); the widget keeps its own rule. Secrets: before, a notification's text was the server's masked summary; now nothing past the short line is shown anywhere, and the line is masked again here.
5. **Sealed changes** (each run's log: every file it read or wrote inside its own folder, no command running `claude`, touching `/opt`, `curl` or `wget`, reading `/home/sealed/.claude` or naming a real `/home`; the writers used heredocs and Python on their own files):
   - nebrio-clean `look-chrome` CHANGE-1, `Banner.kt`: `NoticeHost` gained `ask: NoticeAsk? = null`, drawn only with the notice whose id it names. New stand-ins for the kit's `ConsoleLine`, `ConsoleButton` and `ConsoleAnswers`, and five existing words. 65 tests there (13 new, `BannerAskTest`).
   - `shell-app` CHANGE-3, `App.kt`: one argument, `ask = needsYouAsk(vm.notice, hub, onAnswered = { vm.dismissNotice() })`. 116 tests there (`BannersTest` 23, three new).
   - `notify-shade` CHANGE-1, `ApprovalCards.kt` and `ShadeApprovalTest.kt`: the title, text, expanded text and Open above, from the host's own `NeedsYouSummary` (copied into the folder as host code, as `AllowRule` is). 113 tests there (`ShadeApprovalTest` 24).
   - Copied in with only the `package` and `import` lines changed, by a mapping first shown to reproduce the 24 earlier copies (the three jobs' main files and the shade's tests) byte for byte; each copied file differs from its source only there and in its notice line.
   - Hand-written, new rather than from the original: `NeedsYouSummary.kt`, `ui/components/NoticeAsk.kt` (what the banner is given) and `ui/NeedsYouAsks.kt` (`needsYouAsk`: finds the ask among the session's waiting asks, builds the words and the answers through `Hub.answerApproval`). No line of them matches the fork point's Kotlin (lines over 25 characters). `Banner.kt` went from 21 of 77 such lines matching to 29 of 131 (27.3% to 22.1%; the kinds' table, Compose's usual layout lines), `App.kt` stays 34 of 299, `ApprovalCards.kt` 0.
6. **Tests:** `NeedsYouSummaryTest` (12), `NeedsYouBannerTest` (9, at 378 dp and text 0.85, through the real banner and summary), and the sealed folders' own above; `ShadeApprovalTest` came in with its change. Six new pictures, each looked at: `needs_you_banner_long` (a four-line command like the one in the owner's picture: the tag, "Nebrio · Bash", two lines ending in "…", Deny and Open), `_short` (one line, Deny and Allow), `_whole` (an 80-character command wrapping onto its second line whole, beside Allow, which shows the limit holds two lines at 378 dp and 0.85), `_secret` (`DB_PASSWORD=•••`, Deny and Open), `_question` and `_plan` (Open alone). No earlier picture changed, and the tips' pictures are current (`tips-pictures.py check`; the banner tip is cut from the update banner, which this didn't touch). From clean: `scripts/arch-check.py`, `license-notices.sh --check`, and `:app:assembleDebug :app:testDebugUnitTest :app:verifyRoborazziDebug :shared:compileKotlinDesktop :shared:desktopTest :shared:testAndroidHostTest :desktop:test :app:checkRuntimeClasspath` (`:app` 2,113, `:shared` 2,697 on each target, `:desktop` 2,087 with one skipped). One failure in that run, `LanTrustSecurityTest.rule9…` on the desktop target (its stand-in server saw a request for `/` rather than its own path: something else on this machine knocks on loopback ports), passed alone (34 of 34). In an earlier, smaller run `NotifyActionsTest.aMenuAnswerThatDidntGetThroughSaysSo…` failed once ("no socket open" in the fake daemon, a terminal menu's notice, which this doesn't touch) and passed alone (26 of 26) and in the full run. The daemon is unchanged and its tests weren't run.
7. **Not proven:** a real phone. How Android's shade lays out the title and the line at the owner's text size, whether a heads-up notification shows the whole line beside Allow, the buttons under a thumb and TalkBack's sentence are reasoned from the code and Robolectric, not seen.

## Claude Code's status on each server's page (owner, 2026-11-17)

Claude Code 2.1.327's changelog: "Added a `/status` list of broken agent, skill, command, and style files, keybinding errors, and other problems". The owner, told of it: "yeah build out the status data in general". Each server's page in Settings, on the phone and the desktop, now shows what Claude Code's own `/status` says there, problems first, and Home on the phone has a notice for a server whose Claude Code reports problems. Docs/PROTOCOL.md, "Claude Code's status", has the rules; the code is `daemon/src/claude-status.ts` and `daemon/src/claude-status/`, `data/ClaudeStatus.kt` (`:shared`), `ui/settings/ClaudeCodeStatus.kt` (`:sharedui`) and `ui/home/ClaudeStatusNotice.kt` (the phone).

1. **What `/status` shows, measured.** Recorded from 2.1.327 and 2.1.326 in throwaway homes under `/tmp` against the stand-in provider, hooks off, with broken agent, skill, command and style files, two bad keybindings and a settings key that isn't one (`daemon/test/fixtures/status-screens/`, the world's folder, session id, socket and port made up at the same length). Both open on a tabbed dialog, `Settings` over `Status  Config  Usage  Stats`, Status first. The Status tab's rows: `Version`, `Session name`, `Session ID`, `Session kind`, `Peer address`, `cwd`, then how it's signed in (`Login method: Claude Max account` for a subscription, else `Auth token:` or `API key:` with where it comes from, `apiKeyHelper` only when it fails, `Profile`, `API provider` for Bedrock and the rest), `Anthropic base URL` when set, `Model`, `MCP servers` (`1 failed · /mcp`; only when there are servers), `Setting sources`, `Managed settings (remote)`, `Organization policy`, `Auto mode server`, `Features`, and, rarely, `Memory` (only while auto memory is paused). Then `System diagnostics`, one `⚠` per item: the installer's warnings (both versions), and **on 2.1.327 only** the new list: `<path> not loaded: …` and `<path> frontmatter: …` for agents and styles, `/<name> frontmatter: …` for skills and commands, `Keybindings: …`, `User settings: …` for a settings key, `Sandbox not running: …`, ten at most then `… +7 problems`, each cut at 300 characters. A broken YAML that Claude Code's fallback parser still reads isn't listed (measured: `description: [unclosed` passes). 2.1.326 closes with `Esc to cancel`, 2.1.327 with `←/→ to switch · Esc to close`; 2.1.327 also draws its narrow layout by cutting long paths and ids mid-word (`327-narrow.txt`). **There is no list of memory or CLAUDE.md files on either:** only a too-large one's warning (`Large … will impact performance`), read from 2.1.327's code, not drawn here.
2. **Read as the usage probe reads `/usage`,** as asked: a hidden shared terminal in `<support>/status-probe`, never a session, only `/status` typed and one Esc, ended and its transcript deleted on every path, one read at a time. Two differences, on purpose. It runs with `guardArgs`, the flags of every process that isn't a person's session ("What opening a list may start"), not the usage probe's `--strict-mcp-config`, so `/status` can count the user's MCP servers: that starts them for the few seconds of a read, as the "/" list already does, and starts nothing a project hasn't had approved. And it's 400 columns by 120 rows, so a path never wraps and the whole tab fits. No turn, so no usage: against the stand-in provider no `/v1/messages` came, on either version.
3. **When.** Only when asked: opening the page, Read again, and Home's own ask for its notice, at most every 30 minutes per connected server with Claude Code; the server keeps a read 5 minutes (a failed one 1 minute) and Read again within 5 seconds answers from the last. A read takes about 6 seconds. Nothing reads on a timer, so a Home notice can be up to half an hour behind; the page is always at most 5 minutes behind and says how old.
4. **What goes to the phone.** The version; the sign-in's kind and Claude Code's own words for where it comes from (`ANTHROPIC_API_KEY`, `Claude Max account`), never a key; the model; the settings sources; the MCP summary without its `/mcp`; the Memory row; the problems; every other row. **The email and organization are never taken:** the server sends the account's email to no client anywhere else ("Account details": "the email and organization still stay on the server"; Account's check "never kept, logged or sent"), so this doesn't either. The rows about the hidden terminal itself (session name and id, peer address, cwd) aren't sent. Everything goes through `maskText`, as MCP servers' words do.
5. **Each problem's file.** A path when the item starts with one; a skill's or command's `/name` told from Claude Code's folder (`skills/<name>/SKILL.md`, then `commands/<a>/<b>.md` for `/a:b`), else none (a plugin's); `Keybindings` is `keybindings.json` and `User settings` is `settings.json` there. Since the read is in the probe's own folder, a project's broken files aren't seen; a user's and a plugin's are. **On 2.1.326 and older the page says problems aren't shown by that version, never "No problems"** (`problemsShown`, from the version).
6. **The page,** built from the kit only, in the Console look: a "Claude Code" section after the server's card (the phone; `SettingsPlan.ClaudeCode`, shown where Claude Code is installed and the server isn't waiting) or after the permission rules (the desktop). Problems first in a panel edged in amber, a tag and "Claude Code reports 9", each problem a row: its file (a long press copies it, as About's build does) and Claude Code's words, wrapping, never cut; then "No problems", or "not shown"; then the facts as fact rows; then "Read 3 minutes ago" and Read again (48dp). An older server says to update it; no Claude Code says so; a first read that fails says why with Read again; a later one that fails keeps the last facts under a warning. No new hidden gesture: the long press is the one paths already have, so the Hidden gestures page didn't change.
7. **Home's notice** (the phone): "Claude Code on z2 reports 9 problems" in amber in Home's notice style, after the sign-in notices, each server's own with All servers; Show opens that server's page at the Claude Code part (`SettingsJump.CLAUDE_CODE`). Swiped away it stays away until the problems change (the dismissal is kept against a hash of the problems, not the time of the read). The desktop has no Home notices, so none there.
8. **Sealed changes, through change runs:** nebrio-clean `settings-tab` CHANGE-2 (the page's facts gain `claude`, the list places `ClaudeCodeSection`), `home-screen` CHANGE-5 (the notices' hubs named once, `claudeStatusHubs` called on every composition, one item per server) and `settings-desktop` CHANGE-2 (the section after the permission rules). Their stand-ins were extended by hand first. Each run's log shows every file it read or wrote under `/job` and no command that runs `claude`, `curl` or `wget`, names `/opt` or reads `/home/sealed/.claude`. Each file was copied in with only its package and import lines changed; before copying, the same mapping reproduced the repo's current file except for the change's own lines and the notice line `license-notices.sh` keeps. `settings-tab`'s writer changed one existing test of its own (`jumpScrollsTheAskedPartToTheTop`: the card's node is now dropped by the list after the scroll, so "gone or not displayed"), and said why.
9. **Found on the way.** The first recordings were made in a scratch folder under a home folder: Claude Code walks up from its folder and took that home's `.claude/settings.local.json` as a project's (`Setting sources: … Project local settings`), and its trust dialog named that file's permission rules. Those recordings were thrown away and every fixture was recorded again under `/tmp`. The status probe's own folder is under the support folder, which on Linux is under the home too, so a `~/.claude/settings.local.json` probably counts there as well and shows in `Setting sources` (the probe's flag settings still win over it). Not measured, since that file is the owner's and may hold secrets, and not changed here; worth knowing when reading the page. Also: the holder answers the trust question only for a program named `claude`, so the e2e links a versioned build (`HN_E2E_CLAUDE=…/2.1.326`) under that name.
10. **Tests and checks.** Daemon: `test/claude-status/` (30: the screens, the probe's rules, the routes), `claude-status-e2e` (the real 2.1.327, and 2.1.326 by `HN_E2E_CLAUDE`), five contract fixtures; `tsc` passes and `npm test` gave 5,222 tests, 5,217 passing, one skipped and four failing at a load near 30: `debug-log`'s fixed-word check, which this change broke (its event was built at the call; fixed, 20 of 20), `codex/liveoutput` (9 of 9 alone) and two of `mcp-session-e2e` (on the known list; alone they fail again on 2.1.327 and all 4 pass on 2.1.326: reading 2.1.327's `/mcp`, another branch's work, nothing here). Gradle from clean: `:shared` 2,670 on each target, `:desktop` 2,087 with one skipped and `ChatTest.showEarlierBringsTheStartAndKeepsThePlace` failing once on a Compose runtime error (not on the known list, nothing here touches it; 40 of 40 alone), `:app` 2,110 with two pictures changed and nothing else: `settings_server_page` and `kit_settings_server_over_chart` now have the Claude Code section between the card and Agents & providers, saying to update the server, as the tests' stand-in daemon has no status route; looked at and re-recorded. Then `:app:testDebugUnitTest` (2,110), `verifyRoborazziDebug` and `checkRuntimeClasspath` pass. New pictures, each looked at: `claude_status_problems`, `claude_status_none`, `claude_status_older`, `claude_status_error`, `claude_status_notice`. `arch-check` and `license-notices --check` pass. Against the fork point, no new line of the three sealed files matches (`Settings.kt` 91 of 375 lines alike, 91 of 373 before; `HomeScreen.kt` 96 of 482, 96 of 477; the desktop's `SettingsScreen.kt` isn't in it).
11. **Not proven:** a real server with a real subscription login (its `Login method` row is from 2.1.327's code; every recording used an auth token or an API key against the stand-in), a real phone, the desktop by eye (it has no picture of the section), a user MCP server that takes longer than 12 s to connect, and Claude Code versions other than 2.1.326 and 2.1.327.
## Terminal menus never carry a secret to the phone (2026-11-17)

Found while fixing Claude Code 2.1.327's `/mcp` screens (that section, 8): a person who opens `/mcp` in a shared terminal has it offered to the phones as a question, and a server's page carries its whole command line. The standing rule is "Secrets never reach a client or a log".

1. **Where it showed, measured.** The real Claude Code 2.1.327 in a throwaway home and `CLAUDE_CONFIG_DIR`, hooks off, the fake provider, a stand-in MCP server started with a made-up `--token`, prompts titled "[Hypernova test]" (`menu-secrets-e2e.test.ts`), with the code before this change. The person types `/mcp` and opens the server's page; after 2.5 s of `watchMenus` looks the token was in the hub's session record (`menu.body[2]`, "Command: … tiny --token …"), in `GET /v1/snapshot` (`sessions[0].menu.body[2]`) and on the websocket (`{t:"session"}`, `session.menu.body[2]`), so on every paired phone. Not in `daemon.log` or the debug log (on for the run). The list before it was offered too, titled "MCP servers", its scope line with the config file's path as an option. Claude Code's own permission dialogs leaked the same way: a Bash call whose description named the token had it in `menu.body[1]`, and the session's `activity` held the command's first line.
2. **`/mcp` isn't offered to the phones at all.** It's the person's own command at that terminal, not a question Claude asks; nothing here says a phone should answer `/mcp`'s menus, and "The session sheet's MCP tab" (5) already kept the daemon's own look from being offered for this reason. The MCP tab is the phone's way to act on servers, with the state read back. So the terminal's menu reader (`terms.ts`) gives no menu for `/mcp`'s list, a server's page or its tools (`mcpOwnMenu` in `mcp-screen.ts`). A permission dialog or a checklist is never taken for one, whatever `/mcp` left above it. While it's up the session has no menu, and a prompt from the phone is refused `waiting` as for any screen with no box, unchanged.
3. **Every other menu is masked by the one rule** (`maskSecrets`, the titles' and widget's), on the server, as it goes on the session: its title, body, each option's label and detail, the footer's second way to pick, a question form's step names, a permission dialog's title, question and reason. The `id` is still the screen's, so answering is unchanged. What the daemon itself reads (whether an approval's dialog is still there, why a Bash dialog asked, a trial's end) still uses the screen as read.
4. **A permission dialog's command stays whole,** as an approval's `input` does: Allow only beside the whole command. The chat's terminal card shows it whole beside Allow, as the approval card does; a notification and the widget already mask it and drop Yes wherever the mask would change it (`AllowRule.exactText`). The session's `activity` for that dialog, a line on lists and never beside an Allow, is masked. Measured on 2.1.327: a Bash call and an MCP tool call both print what runs between the dialog's dashed rules (the MCP call's arguments as `text: "…"`), so it's the `command`, not the body.
5. **A side question's refusal** that names the menu in the way (`showing`, `menuWords`) is masked too.
6. **The other menus `watchMenus` offers, checked:** permission dialogs (masked, 3 and 4); AskUserQuestion's questions and plan approval (Claude's words, masked); checklists (masked); the usage-limit menu and the sign-in menus (Claude Code's own fixed words); `/model` (offered, measured on 2.1.327: model names and prices, nothing secret); `/status` (measured: not read as a menu, so not offered; it shows the auth token's variable name, the base URL and a socket path). No log line of the menu watch ever had a menu's words; the e2e checks both logs.
7. **Found and fixed on the way:** 2.1.327's `/mcp` list with one server says "Enter to view · Esc to close", with no "↑/↓ to navigate", and `mcp-screen.ts` only took the list with the latter, so the MCP tab's look of a session with one server didn't see the list, and that list wasn't recognised as `/mcp`'s. Recorded as `fixtures/mcp-screens/v327-list-one.txt` (the scratch folder's name replaced by made-up characters of the same length).
8. **Sealed changes:** nebrio-clean `terms-sessions`, `CHANGE-5.md` (the host gains `maskText`; every menu put on a session masked, its command excepted) and `CHANGE-6.md` (the dialog's `activity` masked). Each run audited: every Read, Write, Edit, Glob and Grep path under `/job`; no command ran `claude`, anything under `/opt`, `curl` or `wget`, or named a real `/home` path; nothing under `/home/sealed/.claude` was read (the harness saved two long outputs there itself, never opened). The copy mapping was proven first by reproducing today's `sessions.ts`, `contract.ts` and every test and fixture byte for byte; after the copy only import lines differ. The glue (`terms.ts`: `maskText` and the `/mcp` reader) is hand-written against the sealed API. Change 5's tests fail on the module before it (five of six; the sixth, no secret, passes either way by design), Change 6's on Change 5.
9. **Tests, failing first:** `menu-secrets.test.ts` (in process, on CI: a stand-in program drawing 2.1.327's recorded `/mcp` screens and a permission dialog, through the hub, REST, the websocket and both logs), `menu-secrets-e2e.test.ts` (real 2.1.327: the person's own `/mcp`, a Bash and an MCP tool dialog, `/status` and `/model`), `terms/sessions/mask.test.ts`, `mcp-screen.test.ts` ("list of one server", `mcpOwnMenu`), `aside.test.ts` ("menuWords: a secret…"). Checks: `tsc`, `scripts/arch-check.py` and `license-notices.sh --check` pass; `npm test` 5,220 tests, 5,219 passing, one skipped, none failing; `menu-secrets-e2e.test.ts` all 5 passing on 2.1.327 (its first three failed before the change, the `/status` and `/model` ones passed either way).
10. **Not changed here, found:** the chat's own tool event for a call (`{t:"event"}` with `input` and `summary`, from the transcript) carries a command's token as written, and so does an approval's `summary` (also its session `activity`); neither is a terminal menu, and whether the phone masks them where they show wasn't checked. The screen reader cuts a dialog's command past 4,000 characters with "…" and the chat's terminal card still offers Allow beside it (sealed `terminal-screen`). A permission dialog with nothing between dashed rules would show its masked words beside the card's Allow: not seen on 2.1.327.
11. **Not proven:** a real phone; dialogs other than Bash and an MCP tool's (Edit, WebFetch) on 2.1.327; masking is a heuristic, so a secret with no sign of being one still goes (SECURITY-MODEL, 20).

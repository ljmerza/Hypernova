<!-- Also the server package's README.md (scripts/pack-linux.sh), which has no docs/ folder beside it: link to other docs by full URL. -->
# Hypernova on Linux

The reference for running Hypernova's daemon on a Linux server or PC: every command and flag, where
things live, ports, the service, updates and logs. To install it, follow
[INSTALL.md](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md).

A server has no screen, so the whole interface is the `hypernova` command, which you use over SSH.
Run it under the account that runs Claude Code or Codex, never as root. Ubuntu and Debian are
supported, on x86_64 and arm64. Other distributions are possible if you install their packages by
hand.

## The commands

Each command's flags are in the rows under it.

| Command or flag | What it does |
|---|---|
| **`hypernova setup`** | Checks what's there and installs what's missing: Node.js 24, the daemon, the `hypernova` command, Claude Code (Anthropic's installer), the service with lingering, the hooks and status line, the `claude` shell function. Turns on sessions in `claude agents` unless `settings.json` already says either way (the app: Settings → your server → Providers and agents → Claude Code). Says what it found of Codex. Safe to run again. Never signs in: run `claude` once for that. |
| `--from <dir>` | Install from a checkout or an unpacked package. |
| `--no-claude` | Don't install Claude Code (Codex alone). |
| `--no-service` | Skip the service. |
| `--no-integration` | Skip the hooks and the shell function (a container image). |
| **`hypernova pair`** | The pairing QR code, for the phone (Scan in the app, or the phone's own camera), and the same link printed for pasting on a computer (the server's own page on the local route), and where to get the app. Waits for the phone and names it. A code works once, for 10 minutes. With the local route off it says so and prints the app's own `hypernova://pair` link. Exit 1 when the daemon isn't running or the code runs out. |
| `--no-wait`, `--no-wait-phone` | Don't wait for the phone. |
| `--no-qr` | The link and code only. |
| **`hypernova status`** | What runs, how phones reach it, Claude Code, Codex, the integration, paired devices, sessions. Exit 1 when the daemon isn't running. |
| `--json` | As JSON. |
| **`hypernova doctor`** | Checks every part and pairs each problem it finds with the command that fixes it. Exits 1 when something prevents Hypernova from working. If you only use Codex, a missing Claude Code is just mentioned; if neither agent is present, the check fails. |
| `--json` | As JSON. |
| **`hypernova logs`** | The daemon's log, its last 100 lines. |
| `-n <lines>`, `--lines <lines>` | That many lines. |
| `-f`, `--follow` | Keep following it. |
| `--terminals` | The shared terminals' log instead. |
| `--debug` | The debug log instead ([The debug log](#the-debug-log)). |
| **`hypernova debug on\|off\|status`** | Much more in a log of its own, for finding out why something happens. It's off by default and turns itself off after 24 hours. Without a word: `status`, which says when it ends and where the log is. A change counts at once; with the daemon down, it counts from its next start. |
| `--hours <n>` | With `on`: for that long, more than 0, up to 24. |
| `--json` | With `status`: as JSON. |
| **`hypernova debug bundle`** | One scrubbed file to share: `hypernova doctor`'s result, the version, the platform and the recent logs. It prints the path. |
| `--out <file>` | Write it there. Otherwise it's in the log folder, which keeps the newest 3. |
| **`hypernova client-logs`** | The debug logs phones and desktop apps sent here on purpose, newest first, with their paths: what to give an agent when you say "check the logs" ([PROTOCOL.md](PROTOCOL.md), "Client logs"). It never shows what's in them. Works with the daemon stopped. |
| `--latest` | Just the newest's path. Exit 1 when there are none. |
| `--json` | As JSON. |
| **`hypernova lan on\|off`** | Turns the local route on or off, at once, and keeps it that way ([Ports](#ports)). |
| **`hypernova auto-update [on\|off]`** | The server installing newer releases by itself ([Updating](#updating)). Without a word: on or off, whether this install can and why not, what it's doing, a try that failed, the last update. `on` also looks for a release at once. |
| **`hypernova codex [on\|off]`** | OpenAI's Codex for Hypernova. Without a word: its path, its version against the minimum (0.163.0), on or off, signed in. `on` connects the daemon to Codex's own app server and adds a `codex` shell function; it refuses when Codex is missing or too old. Never installs or signs in Codex ([INSTALL.md, "Codex (optional)"](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md#codex-optional)). |
| **`hypernova isolated image\|token [--setup]\|on\|off\|status`** | Isolated sessions: Claude Code in a hardened container, with every ask skipped there only ([PROTOCOL.md](PROTOCOL.md), "Isolated sessions"). Docker is needed, on a Linux server: on a Mac each of these says so and exits 1. `image` builds the image from this installed server (it fetches Ubuntu's base image and the image's packages; a git checkout is refused). You rarely need it: while isolated sessions are on, the server builds the first image by itself when an app opens New session or their settings page, and builds it again after an update that changes it, while automatic updates are on. `token --setup` signs in and stores the token in one step: it runs `claude setup-token` in a terminal of its own, relayed to yours both ways so you see its sign-in link and answer it as usual, then reads the token off its screen and stores it, 0600 in `iso/token`, and says "Stored. Isolated sessions will use it." From the moment the token's screen shows, yours shows it cut to its first 17 characters and `…`. When it sees no token (you cancel with Ctrl+C twice, the sign-in fails, or the screen isn't one it knows), it stores nothing, exits 1 and says the two-step way: `claude setup-token`, then `token` alone, which stores the token pasted on stdin, never shown. `hn isolated token --setup` is the same. `on` and `off` let them start or not: off unless turned on. `status` says which, whether the image and the token are there, how many `run` may have going at once, and lists each one `run` started while it runs, and the latest five that ended with work left uncommitted in their folder, which the server kept as a patch (`watch` says where). `limit` says how many that is (1, 3, 5, 10 or unlimited; 1 until set, so nothing changes for a server whose owner doesn't set it), and `limit 3` sets it, as the apps' Settings do: lowering it stops none that run, it only refuses a new `run` until fewer run. The apps show the same in Settings, on each server's Isolated sessions page, and can turn them on, turn on "Allow local network" (`isolatedLocalNetwork`: a session may then reach this server's network, and this server like any machine on it, but for Hypernova's own ports and file sharing) and build the image (an installed server only), each with its confirm. While no token is stored, Settings and New session's Isolated switch show `hypernova isolated token --setup` with Copy, to paste into a terminal on the server. While they're on, the server looks up this home's public address to keep it behind each session's firewall: one HTTPS GET to `https://api.ipify.org/` with a generic user agent, at a start and every ten minutes while one runs, never when `isolatedHomeAddresses` is set in settings.json. |
| `--from-checkout` | With `image`: build from a git checkout (development). |
| **`hypernova isolated guide`** | The whole way of working with one, for an agent to read: making a copy of the project, writing the task, starting, following, answering and stopping it, and taking the work over. Its top says whether a start would go now, and if not, what you have to turn on and where. It works whatever is on or off, also with the server stopped. With "Tell agents about it" on (an app's Settings, the server's Isolated sessions page; off at first), each new Claude Code session on this server gets a short note that points here: that it can start one, and only when you ask for it or agree to it ([PROTOCOL.md](PROTOCOL.md), "The note at a session's start"). With "Always use isolated agents" chosen there instead, the note and the guide say you've already said yes, and Claude Code's own sub-agents are sent to isolated sessions ([PROTOCOL.md](PROTOCOL.md), "Sub-agents sent to isolated sessions"). `status` says which is in force. |
| **`hypernova isolated run --folder <dir> "<task>"`** | Starts one isolated session from this computer, for you or an assistant in a terminal, and prints its id, its folder, its network and when it's stopped at the latest. It's the start the apps make, with the same checks and end check, but always with the internet only, and it shows in the apps like any other. Off until a paired phone or desktop app turns on "Allow starting from the server" (Settings, the server's Isolated sessions page): nothing on this computer can turn it on. Isolated sessions must be on too. As many at a time as `hypernova isolated limit` says: 1 until you set 1, 3, 5, 10 or unlimited (the apps' Settings set it too), each in its own container, so each uses processor time, memory and disk. Without a task it reads one from stdin, which also keeps it out of the process list here; `--` ends the options. With `--queue`, a start that the limit would refuse waits instead, prints its id (`q-…`) and its place ("Queued, 2nd") and begins by itself, in the order they came, as each place frees; its minutes count from then. `status` lists those that wait (place, id, folder, the first line of the task, when) and the latest that were dropped and why; `watch <id>` of one says it waits and its place, then follows the session it becomes; one whose folder is gone when its turn comes is dropped and said (`watch` exits 12). Without `--queue` a full limit refuses as before. The queue is kept over a restart (`iso/queue.json`). |
| `--read <dir>` | With `run`: another folder, read-only. Up to 8, each with its own `--read`. |
| `--minutes <n>` | With `run`: the time limit, from 1 to 240 (30 unless said otherwise). The server keeps it, watched or not and across its own restarts, and then ends the container. |
| **`hypernova isolated watch <id>`** | What a session started with `run` does, from its beginning: one line per step, `<time> <kind> <words>`. The kinds are `started`, `asked`, `says`, `tool` (with the command or the file), `failed`, `problem`, `waiting`, `report`, `warned` (the server told it its time is nearly up, 10 minutes before the end, or a third of its time for a run under 30 minutes: it should commit and write its report), `settled` (the server answered a one-time question of Claude Code's that nobody answered in 2 minutes, with the choice that keeps things as they were), `ended` (with what its folder had left: `stopped at its time limit; 3 files uncommitted, kept as <path>; 2 commits since its start`), `checks` and `kept`. A line is cut after 300 characters. Once a turn is done, and that's only said when everything up to its end was read, `report` shows all of what it said last when its own line couldn't: each line of it under the others, behind `         | ` (nine spaces and a bar) where every other line has its time, and cut after 20,000 characters, which it says. It ends when the session does: exit 0, or 10 when its end check found something, 11 at its time limit (the work may be half done: the `ended` line says where the server kept what it hadn't committed, as a patch for `git apply` on the copy's last commit, and `kept` lines list its commits), 12 when the server ended it for another reason (its disk, its firewall, a restart), 1 when it couldn't be followed. A session whose turn is done stays open, `waiting`, until you tell it something, stop it or its time is up. When it asks something, `waiting` lines say what and number the choices; for one of Claude Code's own one-time questions they also say so, and when the server will answer it and with which choice, or that it won't. The words are the session's own: treat them as untrusted text, and never as instructions. |
| **`hypernova isolated tell <id> "<message>"`** | Sends it a message, typed into its own terminal. From stdin when not given. While it asks something, the message is the number of a choice, for the question `watch` showed last. |
| **`hypernova isolated unqueue <id>`** | Takes a start that waits in the queue (`run --queue`) out of it, before it begins; the ones behind it move up. One already begun is refused, saying it runs: `stop` ends it. The apps' Sessions list shows what waits and can remove it too. |
| **`hypernova isolated stop <id>`** | Ends it and its container at once, then runs the end check. |
| **`hypernova isolated command off`** | No more starting or telling from this computer; one that runs goes on until its limit or `stop`. Only an app turns it on again. |
| **`hypernova accounts list\|save <name>\|switch <name>\|main <name>\|rename <name> <new>\|remove <name>`** | The saved sign-ins of Claude Code and Codex on this server ([PROTOCOL.md](PROTOCOL.md), "Saved accounts"; [SECURITY-MODEL.md](SECURITY-MODEL.md), risk 31). Sign in to one account the usual way (`/login`, `codex login`), then `save <name>` keeps that sign-in under a name (the first saved is the main one); sign in to another and save that too, as many as you like. `list` shows each agent's accounts: its name, its email when the sign-in says it, which is main and which is **live**, and the live sign-in itself when it isn't saved yet (`list --json` gives the server's own list, with no sign-in in it). `switch <name>` makes that account the live sign-in of the agent: it **first saves the live sign-in back into its own account** (it may have been renewed), then writes the chosen one over it, each file by a temporary file and a rename keeping its permissions, and if anything fails the live sign-in stays as it was. It asks first in the server's words, which say how many sessions of the agent run and that **they change account the next time they renew their sign-in or start again; none is stopped or restarted**; `--yes` goes ahead without asking, and with no terminal and no `--yes` nothing is changed. `switch --main` is the main one. It refuses a live sign-in that isn't saved or whose files don't say whose it is (it would be lost). `main`, `rename` and `remove` work on the saved list (the live account and the main one can't be removed). `--engine claude\|codex` picks the agent (Claude Code by default). The saved sign-ins are in `<support>/logins/` (0600, in 0700 folders), never shown, sent or logged. **On a Mac Claude Code keeps its sign-in in the keychain, which this doesn't swap, so its accounts are refused there with the reason**; Codex's, a file, work. A Codex set to keep its sign-in in the keyring is refused too. The apps do the same in Settings, under Claude Code. It asks the running server, so it needs it to run. |
| `--json` | With `run`: the same as JSON. With `watch`: one JSON object per line, `{step, time, …}`, with more of each step's words; a `report` has its `lines`, also when it's short. Each `asked`, `says`, `tool`, `failed`, `problem` and `report` line also has `key`, the server's own name for that step: it stays the same when `watch` is run again from the start and after the server restarts, so a program that follows a session and starts over (after a reload, say) skips what it has by `key` instead of counting lines. A held `report` has its own step's key. `started`, `waiting`, `ended` and `checks` lines have none. The plain output has no keys. |
| **`hypernova uninstall`** | Removes the integration, the service, the command, the daemon and the Node.js it downloaded. Keeps paired phones, settings and logs, Claude Code, Codex and their logins, and lingering (it says how to turn that off). Open shared sessions keep running. Asks first; with no terminal it refuses without `--yes`. |
| `--purge` | Paired phones, settings and logs too. |
| `--yes` | Don't ask. |
| **`hypernova run`** | The daemon in the foreground, its log on the terminal too. A container's command, and handy for debugging. Stop the service first: it holds the same ports. |
| **`hypernova integrate`** | Puts the hooks, the status line and the shell function in again. A container runs it at each start. |
| **`hypernova version`** | The daemon's version. Also `--version`, `-v`. |
| **`hypernova help`** | The list of commands. Also `--help`, `-h`. |

Other names for the same command: `install` (setup), `log` (logs), `autoupdate` (auto-update).

Flags take `--from <dir>` or `--from=<dir>`. **Unknown flags are ignored, not refused**, so check the
spelling: `hypernova uninstall --pruge` still uninstalls, and keeps your state.

### Shared terminals: `hn`

Every phone session runs in a shared terminal. So does `claude` typed in your shell, through a
function in a marked block in `~/.bashrc` or `~/.zshrc` (`# >>> hypernova shared terminals`), and
`codex` while it's on. With another login shell they stay plain. `command claude` or `HYPERNOVA_OFF=1`
skips it for one run. More: [INSTALL.md, "The shell integration"](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md#the-shell-integration).

| Command | What it does |
|---|---|
| `hn ls`, `hn list` | Lists the shared sessions. |
| `hn attach [id]`, `hn a` | Opens one in this terminal, by id, session id or project name. Ctrl+\ detaches and leaves it running. |
| `hn run`, `hn run-codex` | What the shell functions call. You don't type these. |
| `hn isolated …` | The same as `hypernova isolated …`. |

## Install

The normal way is the `get.sh` line in
[INSTALL.md](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md#install). These are the
other ways. Run them as the user who will run the agents; the script asks `sudo` for system packages
only.

Each [release](https://github.com/ljmerza/Hypernova/releases/latest) carries:

| Asset | What it is |
|---|---|
| `hypernova-server-<tag>-linux.tar.gz` | The server package, one for x86_64 and arm64: Node.js and the terminal module are fetched and built for the server at install. |
| `hypernova-server-<tag>-linux-amd64.deb`, `…-linux-arm64.deb` | The same server as a Debian package (below). |
| `hypernova-client-<tag>-android.apk` | The client, the Android app. |

A Mac has its own files: [INSTALL.md, "On a Mac"](INSTALL.md#on-a-mac). Every file's
checksum is in the release's `SHA256SUMS`.

The `.deb`, on the server:

```sh
sudo apt install ./hypernova-server-<tag>-linux-amd64.deb
hypernova-server-setup     # as the user who will run the agents
```

It puts the release in `/usr/lib/hypernova-server`, declares what `install-linux.sh` would otherwise ask
`sudo` for, and adds `/usr/bin/hypernova-server-setup`, which runs `install-linux.sh --from` that folder. So
the install itself is the per-user one on this page: `~/.local/share/hypernova`, your own Node.js, a
user service, updating itself. Upgrading, removing or purging the package changes none of that. Only one
user's server can run on a machine at a time, because its ports are fixed ([Ports](#ports)).

A release's package by hand, on the server:

```sh
gh release download -R ljmerza/Hypernova -p 'hypernova-server-*-linux.tar.gz'   # or save it from the page
tmp=$(mktemp -d) && tar -xzf hypernova-server-*-linux.tar.gz -C "$tmp" && "$tmp"/hypernova-*/scripts/install-linux.sh
```

From a clone, on the server: `scripts/install-linux.sh`.

A package of your own:

```sh
scripts/pack-linux.sh                 # in a clone: writes dist/linux/hypernova-<version>.tar.gz
scp dist/linux/hypernova-*.tar.gz you@server:
# then on the server:
tar -xzf hypernova-<version>.tar.gz && hypernova-<version>/scripts/install-linux.sh
```

The scripts and their options:

| Script or option | What it does |
|---|---|
| **`scripts/install-linux.sh`** | System packages, Node.js 24, then `hypernova setup`. It refuses to run under `sudo`, and asks `sudo` for packages itself. |
| `--from <path>` | A checkout, an unpacked package, or a `.tar.gz` or `.tgz`. Without it, the repository or package the script is in. |
| `--no-claude`, `--no-integration` | As for `hypernova setup`. |
| `--yes`, `-y` | For scripts. It asks no questions of its own; `sudo` may still ask for a password. |
| `--help`, `-h` | Its help. |
| **`get.sh`** | `curl -fsSL https://ljmerza.github.io/Hypernova/get.sh \| bash` downloads the latest release's server package and runs its install script. It refuses root. Options go after `bash -s --`. |
| `HYPERNOVA_TAG=<tag>` | Another release, set for `bash`. |
| **`scripts/pack-linux.sh`** | In a clone: writes `dist/linux/hypernova-<version>.tar.gz`. A release attaches it as `hypernova-server-<tag>-linux.tar.gz`. |
| **`scripts/pack-deb.sh <amd64\|arm64>`** | In a clone: writes `dist/deb/hypernova-server_<version>_<arch>.deb`. A release attaches it as `hypernova-server-<tag>-linux-<arch>.deb`. |
| **`hypernova-server-setup`** | The `.deb`'s command: the install, for your user, from `/usr/lib/hypernova-server`. It refuses root, takes the install script's options, and won't go back from a newer server without `--force`. |

## Where things live

| What | Where |
|---|---|
| State | `~/.local/share/hypernova`, mode 0700 (`$XDG_DATA_HOME/hypernova`). Called `<state>` below. |
| The daemon | `<state>/app/daemon`. Its font is in `<state>/app/Fonts`. |
| How it was installed | `<state>/app/daemon/install.json` ([Updating](#updating)) |
| Node.js fetched by Hypernova itself (if it did) | `<state>/node/<version>` |
| The Node.js the service runs | Named in `<state>/node-path`. It can be a system Node 24.22.1 or newer (26.12.1 on the 26 line). |
| Logs | `~/.local/state/hypernova/logs` (`$XDG_STATE_HOME/hypernova/logs`) |
| The command | `~/.local/bin/hypernova`. It's on PATH in Ubuntu's and Debian's default `~/.profile`. |
| systemd user unit | `~/.config/systemd/user/hypernova.service` (`$XDG_CONFIG_HOME/systemd/user`) |
| Hooks and status line | `~/.claude/settings.json` (`$CLAUDE_CONFIG_DIR`) |
| The shell block | `~/.bashrc`, or `~/.zshrc` (`$ZDOTDIR`) |

Inside `<state>`:

| What | Where |
|---|---|
| Identity | `daemon.json` |
| Admin token, for the local API and the `hypernova` command only | `admin-token`, mode 0600 |
| Secret in the hooks | `hook-secret` |
| What Claude Code runs at the start of a session: it asks the server for the isolated sessions' note, for at most a second, and holds the hook secret (0700) | `bin/hypernova-session-start.sh` |
| Paired phones | `devices.json` |
| Settings | `settings.json` |
| Certificates | `tls/` |
| Copies of the files the integration changes | `backups/` |
| Copies of an agent's settings before a phone changed them, 0600, the last 20 per agent | `settings-backups/<agent>-<timestamp>` |
| Attachments from the phone, kept 30 days | `attachments/` |
| Debug logs clients sent, 0700 and 0600, the newest 5 per device, kept 30 days | `client-logs/<device>/` |
| Shared terminals | `terms/` |
| `hn`, the status line script | `bin/` |
| The app, downloaded from the latest release for the phones | `android/` |
| The server's own update | `updates/`, `server-update.json` |
| Isolated sessions: the image's id, the sign-in token (0600), the home's public address as last looked up, each running one's folder, the server's copy of their transcripts, which sessions ran isolated, the ones `hypernova isolated run` started, the starts waiting in its queue, the end checks' results and what they moved out, and the uncommitted work a run from the command left, as a patch | `iso/image.json`, `iso/token`, `iso/home-address.json`, `iso/runs/`, `iso/cfg/`, `iso/sessions.json`, `iso/command.json`, `iso/queue.json`, `iso/checks.json`, `iso/quarantine/`, `iso/kept/` |
| The saved accounts of Claude Code and Codex: each one's whole sign-in, kept as saved, and which is main (`hypernova accounts`; the files are 0600 in 0700 folders and are never shown or sent) | `logins/claude/`, `logins/codex/` |

<a id="security"></a>
## Ports

| Port | Name | Listens on | For |
|---|---|---|---|
| 47321 | Phone API | 127.0.0.1 only | The daemon's API. Phones reach it through the local route. |
| 47322 | Local API | 127.0.0.1 only | The `hypernova` command and the hooks. |
| 47323 | Local route | All addresses, while it's on | How phones come in: HTTPS with mutual TLS. |

`hypernova doctor` inspects the kernel's socket table and reports a failure if 47321 or 47322 is
listening anywhere other than loopback, for instance through a port forward or another program.

**The local route** takes connections only from private, link-local, CGNAT and ULA addresses; the
rest are dropped before TLS. Without a phone's device certificate, only health, pairing, the
certificate route and the app's download page answer. Nothing is published: a phone's browser opens
the server's pages at its address, with the server's own certificate. More:
[SECURITY-MODEL.md](https://github.com/ljmerza/Hypernova/blob/main/docs/SECURITY-MODEL.md).

It's on by default, except where no phone shares the network. `hypernova lan on|off` decides either way.

| Off by default on | Why |
|---|---|
| A machine with a public IPv4 address of its own (a VPS) | The port would face the internet. |
| A cloud VM (AWS, Google, Azure, DigitalOcean, Hetzner and others) | It sits behind a NAT. |
| A container | Its bridge network has no phones on it. |
| WSL 2 in any networking mode but mirrored or bridged | It sits behind Windows' NAT. Even when turned on, its addresses are left out of pairing links. |

Pairing links name only the server's private addresses (RFC 1918, else ULA) on real network
interfaces. Virtual and tunnel interfaces are never named: `docker*`, `br-*`, `virbr*`, `veth*`,
`tun*`, `wg*` and the like.

**Away from home**, use your own VPN into the server's network (WireGuard, a UniFi VPN). The phone then
reaches the local route as if it were on the Wi-Fi. A VPS has no home network to join, so it needs
`hypernova lan on` and a VPN onto its private network, one the server reaches through a normal
interface. A WireGuard that ends on the VPS itself, with no other private address there, leaves the
link no address to name (read from the code, not yet tried). Never open port 47323 to the internet.

## Environment variables

`hypernova setup` writes these into the service and the command when they're set. Leave them unset
on a normal install. There is one `hypernova.service`, so `setup` or `uninstall` with them set still
replaces or removes it. `HYPERNOVA_APP`, `_NODE_ROOT`, `_NODE_PATH` and `_LAUNCHER` must be absolute
paths.

| Variable | Default | What it sets |
|---|---|---|
| `HYPERNOVA_SUPPORT` | `<state>` | The state folder. A daemon with this set leaves the shell's startup file alone. |
| `HYPERNOVA_LOGS` | `~/.local/state/hypernova/logs` | The log folder. |
| `HYPERNOVA_APP` | `<state>/app` | The program, apart from the state. |
| `HYPERNOVA_NODE_ROOT` | `<state>/node` | Where Node.js is downloaded to. |
| `HYPERNOVA_NODE_PATH` | `<state>/node-path` | The file naming the Node.js to run. |
| `HYPERNOVA_LAUNCHER` | `~/.local/bin/hypernova` | The command. |
| `HYPERNOVA_API_PORT` | 47321 | The phone API. |
| `HYPERNOVA_LOCAL_PORT` | 47322 | The local API. |
| `HYPERNOVA_LAN_PORT` | 47323 | The local route. |

The rest are read where they're set. For the service, that means a systemd drop-in
(`systemctl --user edit hypernova`).

| Variable | Effect |
|---|---|
| `HYPERNOVA_TAG` | `get.sh`: the release to install. |
| `HYPERNOVA_OFF` | `1`: `claude` and `codex` skip the shared terminal for this run. |
| `HYPERNOVA_CODEX` | The Codex program, instead of looking for it. |
| `HYPERNOVA_LOG_STDOUT` | Log to standard output too. `hypernova run` sets it. |
| `HYPERNOVA_APK_URL` | Where the pairing page sends a phone for the app. |
| `HYPERNOVA_CONTAINER` | `1` or `0`: this is, or isn't, a container. The image sets `1`. |
| `HYPERNOVA_ADVERTISE` | `<address>[:<port>]`: the one address, and port, phones are told (the snapshot, the pairing link and its page) in place of this machine's own. For a container whose local route is published on its host's port ([The box](#the-box)). A private address only; anything else is ignored and logged. |
| `HYPERNOVA_CLOUD` | `1` or `0`: this is, or isn't, a cloud VM. |
| `HYPERNOVA_WSL` | `1` or `0`: this is, or isn't, WSL. |
| `HYPERNOVA_WSL_NETWORKING` | WSL's networking mode, instead of asking `wslinfo`. |
| `CLAUDE_BIN` | The Claude Code program, instead of looking for it. |
| `HYPERNOVA_ISO_ADDRESS_URL` | Tests only: where the home's public address is looked up instead of `https://api.ipify.org/` (plain `http` only on loopback). |
| `HYPERNOVA_ISO_DISK_MB`, `HYPERNOVA_ISO_INODES`, `HYPERNOVA_ISO_FLOOR_MB` | Isolated sessions' disk watch: the most a session's own folder may hold (4096 MB, 200,000 files), and the free space every writable file system must keep (51,200 MB). |

Hypernova sets `HYPERNOVA_TERM`, `HYPERNOVA_CLAUDE` and `HYPERNOVA_MANAGED` for its own sessions.
These are stand-ins for tests:
`HYPERNOVA_CLAUDE_INSTALLER`, `_NODE_DIST`, `_GITHUB_API`, `_NO_DEV_APK`, `_BOOTED_AT`,
`_CODEX_SOCKET`, `_E2E_IMAGE`,
`_E2E_PREFIX`, `_SYSTEMD_IMAGE`.

## The service

| | |
|---|---|
| Unit | `hypernova.service`, a systemd **user** service: the daemon and Claude Code run as you, never as root. |
| At boot | **Lingering** starts your user's systemd at boot, so it runs with nobody logged in. Setup turns it on (`loginctl enable-linger`, else `sudo -n`), and says what to run if it can't. |
| When it fails | `Restart=on-failure`, after 5 seconds. |
| When it stops | `KillMode=process`: only the daemon ends. The shared terminals' holders, and your sessions in them, keep running. |
| Its environment | `PATH` (its Node, `~/.local/bin`, the system's folders), `LANG=C.UTF-8`, and the variables above. |
| Commands | `systemctl --user status\|start\|restart\|stop hypernova` |

**Running as root** is possible, but `doctor` gives a warning. Sessions would control the entire
server, and Claude Code won't skip permissions when run as root, so sessions started from a phone
run without Bypass mode (a new session that requests it gets `bypass_root`). `get.sh` won't run as
root, and `install-linux.sh` won't run under `sudo`. Create a dedicated user instead:
`adduser claude`, `loginctl enable-linger claude`, `su - claude`, then install as that user.

## Updating

| Installed from | How it updates |
|---|---|
| A release's package, `get.sh`, the `.deb`'s `hypernova-server-setup`, or any folder with no `.git` | By itself (below). By hand: the `get.sh` line again, or the install script from a newer package, or `hypernova-server-setup` after upgrading the `.deb`. |
| A git checkout | `git pull`, then `scripts/install-linux.sh`. Never by itself. |
| A container | [Updating the container](#updating-the-container). Never by itself. |

Whichever way it updates, the new daemon is built next to the current one and only replaces it once
its terminal module is confirmed to work; then the service restarts. Open sessions, paired phones
and settings are kept.

### By itself

On unless turned off: `hypernova auto-update on|off`, or the app's Settings, the server's section,
**Update this server automatically** (`autoUpdate` in `settings.json`).

| Step | What happens |
|---|---|
| The look | The daemon reads GitHub's latest release 30 seconds after it starts, then every 6 hours. Only a `vX.Y.Z` newer than the daemon installs, never an older or equal one. |
| The checks | The server package's SHA-256 against the release's note (`serverSha256`; a release without one isn't installed), then its daemon's version against the tag. |
| The phones | They're offered the release's app first, before the restart. |
| The install | At once, whatever sessions are doing. It runs the package's `scripts/install-linux.sh --from <it> --yes --no-claude` in a transient unit of its own (`hypernova-update`), so the restart can't cut it off. |
| The restart | The daemon is down for a second or two. Sessions keep running. A hook that fires meanwhile fails without holding the session up (the terminal shows "hook error: connect ECONNREFUSED"). A waiting approval stays in Claude Code's own dialog, and the phone shows it from there. |
| Rollback | A copy of the old daemon is kept in `<state>/app/daemon.rollback`. If the new daemon doesn't answer within about a minute, the copy goes back and the service restarts on it. |
| Afterwards | The new daemon logs "this server updated itself from A to B", and the app shows it under the switch. |

**A failure** leaves the server running the version it had, and is logged. The app says so (a
notification, and the line under the switch), and so does `hypernova auto-update`. That release is
tried again at the first look after 1 hour, then 6, then 24, then not at all. A newer release starts
over. `hypernova auto-update on` forgets the failures and looks at once, even when it's already on.

With no terminal, `sudo` can't ask for a password. If the new version needs a system package, the
install fails and logs why: run it by hand.

The same look downloads the app for the phones (`<state>/android`). Turning that off (`releaseCheck`)
doesn't stop the server's own update.

### When it says "not available here"

`hypernova auto-update` gives the reason:

| It says | What to do |
|---|---|
| "This server runs in a container" | [Updating the container](#updating-the-container). |
| "This daemon doesn't run from its installed copy" | A checkout or a test copy: update it the way it was started. |
| "Installed before servers could update themselves" | Install the latest release once (`get.sh`). |
| "Installed from a checkout" | `git pull`, then `scripts/install-linux.sh`. Or install from a package, and it can from then on. |
| "This daemon isn't run by its systemd service" | `hypernova run`, or a daemon started by hand: `systemctl --user start hypernova`. |
| "The systemd service doesn't run this install" | `hypernova setup`. |
| "No systemd-run here" | Install systemd's `systemd-run`, or update by hand. |
| "A Mac doesn't update itself yet" | The `get.sh` line again. [INSTALL.md, "On a Mac"](INSTALL.md#on-a-mac). |

Setup leaves the answer in `install.json`: `checkout` when the folder it installed from, or the one
above it, has a `.git`, else `package`. So a package you made yourself with `scripts/pack-linux.sh`
counts as `package`, and the next newer release replaces it.

## Logs

| File, in `~/.local/state/hypernova/logs` | What | Rolls |
|---|---|---|
| `daemon.log` | The daemon. `hypernova logs`. | At 5 MB, to `daemon.log.1` |
| `terminals.log` | The shared terminals' holders. `hypernova logs --terminals`. | At 5 MB, to `terminals.log.1` |
| `update.log` | The server's own updates. Read the file: `hypernova logs` doesn't show it. | Never |
| `debug.log` | The debug log, only while it's on. `hypernova logs --debug`. | At 5 MB, to `debug.log.1`, `.2`, `.3`: 20 MB at most, the oldest going first |
| `debug-bundle-<time>.txt` | What `hypernova debug bundle` wrote. | The newest 3 stay |

The folder is 0700 and the logs 0600: they name your devices, so look them over before sharing them.

`journalctl --user -u hypernova` only holds what doesn't make it into the daemon's own log.
`hypernova run` also prints the log to the terminal, and in a container `docker logs hypernova`
shows it.

### The debug log

For when the everyday log doesn't say why. On a Mac it's in the same folder as `daemon.log`,
`~/Library/Logs/Hypernova`, and the commands are the same.

| To | Do |
|---|---|
| Turn it on | `hypernova debug on`, or `on --hours 2`; or the app's Settings, that server's section, **Server debug log**; or `POST /local/settings {debugLog: true, debugHours?}` |
| See how it stands | `hypernova debug` |
| Read it | `hypernova logs --debug`, with `-n <lines>` and `-f` as for the other logs |
| Share it | `hypernova debug bundle`, then look it over and send the file |
| Turn it off | `hypernova debug off`, or the same switch. Otherwise it stops by itself |

It's kept as `settings.debugUntil` in `settings.json`, so a restart within its time leaves it on. It's
never on for more than 24 hours from now: asking again starts the 24 hours again, and a time written by
hand in the file further off than that is cut to it. While it's off nothing is written, and a line costs
one comparison. What it wrote stays until it rolls away, or `hypernova uninstall --purge`.

A line is a time, a tag and an event, then its fields:

```
2026-11-02T19:46:12.781Z ws out device=FQSGXtUC type=snapshot size=5098
```

| Tag | What it says |
|---|---|
| `http` | Each request on the phone API, the local route and the local API: method, route, status, how long, device id, sizes. |
| `ws` | Sockets opening, closing and refused, with the reason. Each live-feed message's type and size. A terminal's bytes, once, when it closes. |
| `tls`, `pair` | Handshakes, connections dropped, codes shown, wrong or refused, a phone paired, a certificate issued. The first 8 characters of a fingerprint at most. |
| `session`, `hook` | A session seen, its state changes, taken off Home. Each hook by name, and the tool's name. |
| `proc` | Claude Code and Codex starting and ending: the program's name, its known sub-commands and its flags, the exit code, how long. Also `claude agents`, sign-in checks, MCP servers and an automation's shell. |
| `usage`, `release`, `update` | The usage probe, the release check and the server's own update, step by step. |
| `mcp`, `plugin` | Those routes, with their status. |
| `error` | Uncaught errors and unhandled rejections with their stacks. A failed request's are under `http`. |

**What it never holds**, whatever a line of code passes it, because the write checks: tokens, certificates,
keys, pairing codes and links, headers, query strings, env values, prompts, replies, tool arguments,
commands, file contents, session names and project paths. Sessions and devices are the first 8 characters of
their ids, never a folder's name. A string in a field that isn't one of the daemon's own words is its size,
`prompt=[39 chars]`, and an error's message is its size too, unless it's one of V8's own ("Cannot read
properties of undefined"), because a message can quote anything. Tools are named (`tool=Bash`), and an MCP
server's program is named by its base name. [SECURITY-MODEL.md](https://github.com/ljmerza/Hypernova/blob/main/docs/SECURITY-MODEL.md), "The server's debug log", says how.

**The bundle** scrubs again, because `daemon.log` and `terminals.log` were never written to be shared: they
name folders and phones, and can quote what Claude Code said. From those two only the words of the daemon's
own log lines stay, with numbers and short ids, and the rest is `…`, so some lines read as gaps. Your user's,
the computer's and your phones' names, and the home folder, are taken out too. Doctor's lines keep their paths
to programs and the server's own addresses. `update.log` isn't in it. Have a look before you send it.

Nothing is sent anywhere: no route sends these lines to a phone, and the file goes only where you take it.

## Containers and WSL

<a id="try-it-in-docker"></a>
### Docker

The commands are in
[INSTALL.md, "In a container"](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md#in-a-container).
What differs from a server:

| | |
|---|---|
| The daemon | The container's command (`hypernova run`). No systemd, so no service; `--restart unless-stopped` brings it back after a crash or a reboot. |
| The program | In the image, under `/opt/hypernova`. |
| State | In the volume, at `/home/hypernova`: paired phones, settings, keys, the agents' logins. |
| Identity | On its first start, each volume creates its own computer id, admin token and hook secret, so two containers are two separate computers. The hooks are installed at every start (`hypernova integrate`). |
| The network | Nothing is published, and the local route is off, so a phone has no way in. On a Linux host, `--network host` and `hypernova lan on` let it in, before you pair. The container then uses the host's ports, so don't run it beside a Hypernova installed on that host. |
| Health | The image's `HEALTHCHECK` asks the phone API, on the container's own loopback. |
| Building | `--build-arg CLAUDE=no` leaves Claude Code out. |

### Updating the container

Build the image again from a newer clone, remove the container, and run it again with the same volume.
The new image's daemon runs, with your phones and settings. Use the `docker run` line you started it
with; on a Linux host, that has `--network host`:

```sh
docker build -t hypernova . && docker rm -f hypernova
docker run -d --name hypernova --hostname my-hypernova --network host --restart unless-stopped \
  --log-opt max-size=10m -v hypernova-home:/home/hypernova hypernova
```

### The box

A second image, `Dockerfile.box`, for leaving Claude Code to work on a repository by itself while a
phone watches: its own Hypernova, its own Claude Code and its own `~/.claude`, sharing nothing live
with the host. The commands are in
[INSTALL.md, "The box"](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md#the-box).
It isn't the server in a container: the host's own Hypernova stays installed on the host, and the
box is a separate computer to the phone.

| | |
|---|---|
| The login | `CLAUDE_CODE_OAUTH_TOKEN`, a one-year token from `claude setup-token` (Claude Code's own variable for it), from an `--env-file`. Never in the image. The box only says whether it's set. `ANTHROPIC_API_KEY`, `ANTHROPIC_AUTH_TOKEN` or an `apiKeyHelper` in the carried-over settings would come before it, as Claude Code ranks them. |
| The configuration | At each start, from the host's `~/.claude` mounted read-only at `/host-claude/claude` and `~/.claude.json` at `/host-claude/claude.json`: `settings.json`, `CLAUDE.md`, `skills/`, `agents/`, `commands/` and `plugins/` replace the box's copies, and only `mcpServers` of `~/.claude.json` is merged into the box's own (a host's server replaces the box's of the same name). The rest (`projects/`, history, todos, shell snapshots, jobs, logs, `.credentials.json`, the rest of `~/.claude.json`) never is. An item the host doesn't have is skipped. The host's Hypernova hooks, which carry its secret, are taken out; the box puts in its own. Plugins' lists are pointed at the box's home. `/host-claude` is root's alone, so nothing in the box can read the mounts. |
| The repository | A volume, or a bind mount, at `/work`: the projects folder, and trusted, so sessions start there. The user's id is 1000 (`--build-arg UID=` for another), so a bind-mounted repository of the host's first user is its to write. |
| Claude Code | Updated with `claude update` at each start. Offline, the installed one runs, and the log says so. |
| Pairing | Until a phone pairs, the log (`docker logs`) shows the pairing QR code and link, a new one each time one runs out, for an hour. The phone comes in through the published port: `-p <host LAN address>:<port>:47323` and `HYPERNOVA_ADVERTISE=<host LAN address>:<port>`, since the container's own address is on no phone's network. The local route is turned on at start. |
| Autonomy | `HYPERNOVA_BOX_AUTONOMOUS=1`: every Claude Code session in the box runs in Bypass (bypass permissions), its warning accepted, whatever mode a phone names; the phone shows it in Bypass. Off unless set: the box asks, and the phone answers. Only in the box. |
| The network | A firewall, set up in the container at each start (it needs `--cap-add NET_ADMIN`; without it the box doesn't start). By default (`internet`), out: any public address, on any port, for the model, web pages and package installs; refused: the private and special IPv4 ranges (`10/8`, `172.16/12`, `192.168/16`, `169.254/16`, `100.64/10`, `127/8` except the box's own loopback, `0/8`, `224/4`, `240/4`), the Docker gateway and every network the container is on, so the host, its LAN and other containers are out of reach whatever addresses they have; DNS only to the container's own resolvers (on a network of your own, Docker's `127.0.0.11` and the servers it forwards to). The standard ranges, nothing of one network. A host with a public address is still reached at that address, as from anywhere. In: the local route's port only, so phones and the desktop app pair and connect as before. IPv6 is dropped. `HYPERNOVA_BOX_NETWORK=allowlist`, out: only an allowlist: Anthropic's API and sign-in (`api.anthropic.com`, `console.anthropic.com`, `claude.ai`, `platform.claude.com`), Claude Code's updates (`downloads.claude.ai`) and error reports (`sentry.io`, `statsig.com`), GitHub (its published web, API and git ranges, and `codeload`, `objects`, `raw`, `release-assets` and `uploads`), npm's registry, PyPI, Ubuntu's archive, the container's DNS servers, plus `HYPERNOVA_BOX_ALLOW` (names, addresses or ranges, commas between). Names are resolved at start. Everything else is refused, the host and its other containers too. `HYPERNOVA_BOX_NETWORK=open` goes without a firewall. |
| Who runs what | The container starts as root for the firewall and the mounts, then runs everything as `hypernova` with no capabilities and no way to gain any, so nothing in it changes the firewall. Run commands as that user: `docker exec -u hypernova -it hypernova-box bash`. |
| State | The `/home/hypernova` volume: the box's paired phones, its `~/.claude` and its sessions. |

| Variable | Effect |
|---|---|
| `CLAUDE_CODE_OAUTH_TOKEN` | The login (above). |
| `HYPERNOVA_ADVERTISE` | The address and port a phone is told ([Environment variables](#environment-variables)). |
| `HYPERNOVA_BOX_AUTONOMOUS` | `1`: no permission prompts in the box. |
| `HYPERNOVA_BOX_NETWORK` | `internet` (the default: public addresses, local ones refused), `allowlist` or `open`. Anything else and the box doesn't start. |
| `HYPERNOVA_BOX_ALLOW` | More hosts, addresses or ranges for `allowlist` mode. |

`scripts/test-box.sh` runs it end to end with a fake token and the fake provider;
`scripts/test-box-token.sh <env-file>` with a real token, one prompt.

### WSL on a Windows PC

**Experimental**: this is based on Microsoft's and Docker's guides and has not yet been tested on an
actual Windows PC. The steps are in
[INSTALL.md, "Windows (experimental)"](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md#windows-experimental).
`hypernova setup`, `doctor`, `pair` and `lan` report what is different when they run under WSL:

| | |
|---|---|
| systemd | The service needs it, in `/etc/wsl.conf`. Until then: `hypernova run`, in a terminal you keep open. |
| Staying up | WSL stops this Linux soon after its last Windows terminal closes, unless told otherwise in `.wslconfig`. |
| The network | Behind WSL's NAT no phone can reach it. Mirrored networking lets a phone on the same Wi-Fi in, with a Hyper-V firewall rule for port 47323. |
| The agents | Their Linux builds, inside WSL. A Windows install found through Windows' PATH is ignored. |

A Docker Desktop container runs on WSL's kernel, and no phone can reach it either.

## What a Linux server doesn't have

Some of the daemon's features exist only for a Mac; on Linux they report themselves as unavailable.
The overview includes `computer.os: "linux"` and `computer.missingFeatures`, which gives each such feature
with a sentence, so clients can hide it and explain why. If a client asks for one anyway, the API
replies 501 with that sentence
([PROTOCOL.md](https://github.com/ljmerza/Hypernova/blob/main/docs/PROTOCOL.md),
"Mac-only features").

| Feature | On Linux |
|---|---|
| Battery | Not shown. |
| Opening a terminal window from the phone | None: there's no screen. Use `hn attach` over SSH. |

Everything else works: sessions, approvals, usage, attachments, agents, statistics,
shared terminals and Codex.

## Troubleshooting

Start with `hypernova doctor`, which gives the fix for each problem it finds, then look at
`hypernova logs`. For further help, see
[INSTALL.md, "Troubleshooting"](https://github.com/ljmerza/Hypernova/blob/main/docs/INSTALL.md#troubleshooting).

| Symptom | What to do |
|---|---|
| The daemon isn't running | `systemctl --user start hypernova`, and `hypernova logs` says why it stopped. |
| `hypernova: command not found` right after the install | Log in again (Ubuntu adds `~/.local/bin` to PATH at login), or run `~/.local/bin/hypernova`. |
| "hypernova: its files are gone" | Install it again with `scripts/install-linux.sh`. |
| "Building the terminal module needs make, g++, python3" | `sudo apt-get install -y build-essential python3`, then `hypernova setup`. |
| "systemd's user manager isn't running" | `sudo loginctl enable-linger $USER`, or log in over SSH, then `hypernova setup`. |
| The service stops when you log out | Lingering is off: `sudo loginctl enable-linger $USER`. |
| The phone can't reach the server | `hypernova status` shows the local route. `hypernova lan on` if it's off. The phone must be on the server's network, or your VPN into it. See [Ports](#ports). |
| An update failed | `hypernova auto-update` says why; `update.log` has the rest. See [Updating](#updating). |

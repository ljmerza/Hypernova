<!-- Modified by Leonardo Merza, 2026. See NOTICE. -->
# Security

Hypernova is alpha software, as the [README.md](README.md) says. This page covers what Hypernova
can do to your computer, what is listening and where, how it protects itself, and how to report a
security hole.

The whole wire contract is in [docs/PROTOCOL.md](docs/PROTOCOL.md). The threat model is in
[docs/SECURITY-MODEL.md](docs/SECURITY-MODEL.md): what runs and what is stored where, who can see
what, every channel and every credential, and the risks that remain.

If this page and the code disagree, the code is right and the page has a bug. Please tell us.

## What you are trusting it with

A paired phone gets the same power over Claude Code that you have at the keyboard. Once Codex is
turned on for Hypernova, it gets the same power over Codex too. A paired phone can:

- open new sessions in any project folder, and, for every session on the machine, write prompts
  and reply to approvals (allow, deny, "always");
- type into the live terminals Hypernova runs, and into the agent's input box. That means anything
  the agent may do for you: run commands, change and delete files, push code, and spend usage or a
  provider's credit;
- see what each session shows, look through project folders and view the agent's changes.
  Listings do include the kinds of file where secrets tend to live (`.env`, `.npmrc`, `*.pem`,
  `*.key`, `~/.ssh`, `~/.aws` and similar ones), but their contents are never read, shared or
  downloaded (`daemon/src/secretfiles.ts`).

So losing a paired phone, or having malware on one, is as serious as losing an unlocked laptop.
Forgetting a device (`DELETE /local/devices/{id}` on the local API) cuts it off at once, even on a
connection that is already open.

Pair only phones that are yours. Keep your Wi-Fi, and the VPN into it, to people and devices you
trust.

Someone who can already run code as you on the computer is outside what Hypernova defends
against: the admin token and the provider keys sit on disk, where such a person could simply read
them.

It also doesn't make Claude Code or Codex any safer than they are. Approvals, "Bypass" mode,
Codex's sandbox and the permission rules belong to the agents. Hypernova adds a few guard rails of
its own: Auto and Bypass get a think-twice confirmation every time they are chosen, and Allow is
only ever offered next to the whole command.

There is no Hypernova server, and nothing is sent to the project. Dictation uses the phone's own
on-device recogniser, so the audio stays on the phone. A provider's key is only ever sent to that
provider.

## What listens where

| Listener | Address | Who can reach it | What it serves |
|---|---|---|---|
| Phone API | `127.0.0.1:47321`, plain HTTP, loopback | Nothing but this computer, and never the open internet | Pairing, download and preview pages, plus the `/v1` API |
| LAN listener | `0.0.0.0:47323`, HTTPS with mutual TLS; the `lanAccess` setting turns it off | Phones on the same network or hotspot, or arriving over your own VPN into that network; it is the only way in for a phone | Exactly the phone API, never the local API |
| Local API | `127.0.0.1:47322`, loopback only | On this computer, Claude Code's hooks and the `hypernova` command | `/hooks/*`, the testing checklist, pairing, status and setup |

The details that matter for each one:

- **Phone API.** Every `/v1` route needs the device's bearer token, with three exceptions:
  `GET /v1/health`, `POST /v1/pair`, and a terminal's WebSocket, which carries a ticket that is
  only good for a short time. A request that came through a proxy is recognised by its forwarding
  header, and never counts as local.
- **LAN listener.** A connection from outside the private ranges is dropped before any TLS starts.
  The private ranges are loopback, RFC 1918, link-local, carrier-grade NAT's 100.64/10 (the range
  VPNs hand out) and IPv6 ULA. The phone pins the daemon's own self-signed certificate. Each
  phone must show the listener a **device certificate**, signed for it by the daemon. A phone that
  has none can reach only `health`, `pair` and the request for a certificate. To limit what a
  hostile Wi-Fi can do, it allows 32 connections from one source and 64 in all, 10 s to finish the
  handshake and 15 s to send the headers. Pairing there is closed unless a code is on screen, and
  one source may get the code wrong 5 times in 10 minutes.
- **Local API.** This needs the **admin token**. No route through the LAN listener leads to the
  local port, and presenting the admin token there gets you nowhere. A separate key guards the
  testing checklist page, which also turns away requests from other sites.
- **Hooks.** On the local API, Claude Code's hooks send their posts to `/hooks/<secret>`, and any
  other path there answers with a 404. Because the secret (`hook-secret`) is stored in the
  installed hook configuration, it is no more and no less private than your Claude Code settings.

## Secrets: what they are, where they live

Everything is kept in the support folder (`~/.local/share/hypernova`, the XDG data folder), which
is made with mode `0700`. Every secret file in it is `0600`.

- **Device tokens.** One is made when a phone pairs: 256 random bits, given to the phone once. The
  daemon stores only the SHA-256 of each one (in `devices.json`), and compares in constant time.
- **Pairing codes.** 16 random bytes, good for one use and for 10 minutes. Only a hash of each
  code is kept, in memory. For those 10 minutes the QR code is a live credential, so never post a
  screenshot of it.
- **Device certificates.** In `tls/` you will find the daemon's own server key and its device CA
  (ECDSA P-256). Of each device's certificate the daemon holds just the fingerprint, while the
  phone's private key never leaves the phone (Android Keystore). A device has one active
  certificate, and a new one replaces the old straight away.
- **Admin token** (`admin-token`) and **hook secret** (`hook-secret`). Random, one per install, and
  used by the `hypernova` command and by the hooks. Since anyone able to read them could control the
  local API, the folder is kept private to your user.
- **Provider keys.** Kept in the support folder, readable by your user alone. They never reach the
  phone (it only learns that a key exists), and they are sent only to their own provider. Treat the
  whole support folder as secret.
- **Never logged.** The log is `~/.local/state/hypernova/logs/daemon.log`. These never go into it:
  tokens, pairing codes, the admin token, provider keys, Claude sign-in codes, and what Claude's
  account commands print. Tests check several of these; one of them is called "nothing a value
  holds reaches the log". The log does name devices, projects and events, so read it through
  before you attach it to a public issue. To share one, run `hypernova debug bundle`, which writes
  a scrubbed copy (see [docs/SECURITY-MODEL.md](docs/SECURITY-MODEL.md), "The server's debug
  log").

## Reporting a vulnerability

Please report a vulnerability privately, never in a public issue:

1. On GitHub, open the repository's **Security** tab and choose **Report a vulnerability**. This
   uses GitHub's private security advisories.
2. Say what you found, how to make it happen again, and which version or commit you used. A short
   proof is enough.

You'll get a reply as soon as the maintainer can manage. It's a small project, so allow a few
days. Please leave time for a fix before you publish anything, and never test against anyone
else's computer. You'll be credited in the fix, unless you'd rather not be.

Reports we welcome include:

- use of the phone API or the local API by someone holding no valid token or certificate;
- a connection to the LAN listener from an address outside the allowed ranges;
- a pairing code that someone could guess, or that works a second time;
- a secret showing up in a log, or in an answer meant for a phone;
- reading a file the phone shouldn't be able to read;
- the local API being driven by a web page open in a browser.

These are not in scope:

- attacks that only work once code is already running as your user on the computer;
- a paired device doing what pairing lets it do;
- weaknesses in Claude Code, your VPN or your operating system themselves. Please report those to
  their own makers.

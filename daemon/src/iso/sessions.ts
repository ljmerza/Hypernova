// Isolated sessions (docs/PROTOCOL.md, "Isolated sessions"; docs/SECURITY-MODEL.md, "Isolated sessions"): Claude Code
// in a hardened container, one container per start. This file keeps the runs: it prepares one (the session's own
// ~/.claude, the end check's snapshot, the hook socket, the overlays, `docker run`, the ready wait and the mount
// check, the disk watch), binds it to the session ids it runs, mirrors what the session writes through the guard,
// reads its own registry, and ends it (the end check, then every object and folder of it removed). The flag is
// sticky: a session that ran isolated always comes back in a container.
import { chmodSync, existsSync, lstatSync, mkdirSync, readdirSync, realpathSync, rmSync, statSync, writeFileSync, appendFileSync, openSync, closeSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { randomBytes } from 'node:crypto'
import { AsyncLocalStorage } from 'node:async_hooks'
import { execFile } from 'node:child_process'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { freshToken, loadJson, locateClaude, storeJson, workspaceSlug, HOME, CLAUDE_DIR, STATE_DIR, JOURNAL_DIR } from '../util.ts'
import { claudeConfigFile } from '../agent-settings.ts'
import { CHECKS_FILE, HOME_ADDRESS_FILE, ISO_DIR, KEPT_DIR, QUARANTINE_DIR, RUNS_DIR, STICKY_FILE, TOKEN_FILE, containerName, labelArgs, ownFilter, volumeName, LABEL_RUN } from './paths.ts'
import { CODE_MODE, prepareHome, seedTranscripts, type PreparedHome } from './home.ts'
import { docker, execArgs, mountProblems, overlayVolumeArgs, runArgs, waitReady, CLAUDE_IN, type DockerRun, type Folder, type Network, type RunSpec } from './container.ts'
import { openHookSocket, type HookSocket } from './hooksock.ts'
import { endCheck, snapshot, type FolderResult } from './endcheck.ts'
import { limitsFromEnv, startWatch } from './watch.ts'
import { listRealDir, openRecordFile, readAt, readSmall, splitCapped, LINE_MAX } from './guard.ts'
import { recordedImage } from './image.ts'
import { checkFolder, readMountinfo, type FolderContext } from './folders.ts'
import { hostAddresses, homePublic, ADDRESS_SERVICE } from './net.ts'
import { hasToken } from './token.ts'
import { addEndCheck, foundIn, noticeWords, type CheckFolder, type CheckRecord } from './checks.ts'
import { admits, noteEvent, CHILD_HEAD_MAX, type AdmitState } from './admit.ts'
import { commandWarnedTime, noteCommandEnd, noteCommandSession, noteCommandSettled, noteCommandWarned } from './command-book.ts'
import { NoticeKeeper, type NoticeMenu, type NoticeSaid } from './notice.ts'
import { gitStart, keepFolder, type GitStart, type KeptFolder } from './keep.ts'
import { Refusal } from '../http/kit.ts'
const IsoRefusal = Refusal

/** Where the server keeps its own copy of what isolated sessions wrote: a Claude Code folder of the server's. */
export const MIRROR_DIR: string = join(ISO_DIR, 'cfg')
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const JSONL = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.jsonl$/

/** A refusal the client sees (status, code, words), the server's own kind. */
export { Refusal as IsoRefusal }

// ── The sticky flag ────────────────────────────────────────────────────────────────────────────

/**
 * [startedBy]: the session that started it with the server's command, when it said so and the server knew it. A label only.
 * [start]: where its project folder's git stood when its container began, the first start the server saw (iso/review.ts counts the work from there).
 */
export type StickyEntry = { cwd: string; network: Network; folders: Folder[]; madeTime: number; startedBy?: string; start?: GitStart }
let sticky: Record<string, StickyEntry> | null = null
const book = (): Record<string, StickyEntry> => (sticky ??= loadJson<Record<string, StickyEntry>>(STICKY_FILE, {}))

export const isIsolated = (id: string | null | undefined): boolean => typeof id === 'string' && Object.prototype.hasOwnProperty.call(book(), id)
export function stickyOf(id: string): StickyEntry | null {
  return isIsolated(id) ? book()[id] : null
}
function markSticky(id: string, e: StickyEntry): void {
  if (!UUID.test(id)) return
  book()[id] = e
  storeJson(STICKY_FILE, book())
}
/** Where [id]'s project folder's git stood when its container began; undefined when the server has no record. */
export const startOf = (id: string): GitStart | undefined => stickyOf(id)?.start
/** Notes the start of run [r]'s project folder on each of its sessions that has none: the first one stands. */
function noteStart(r: Run): void {
  const at = r.starts.get(0)
  if (!at) return
  let changed = false
  for (const id of r.ids) {
    const e = book()[id]
    if (e && e.start === undefined) {
      e.start = at
      changed = true
    }
  }
  if (changed) storeJson(STICKY_FILE, book())
}
/** What the wire says of an isolated session (Session.isolation), or null. */
export function isolationOf(id: string): { network: Network; directories: { location: string; isWritable: boolean }[]; startedBy?: string } | null {
  const e = stickyOf(id)
  return e ? { network: e.network, directories: e.folders.map((f) => ({ location: f.path, isWritable: f.writable })), ...(e.startedBy ? { startedBy: e.startedBy } : {}) } : null
}
/** Session [from] goes on as [to] (a /clear): what it started names [to] from now on. The sessions that changed. */
export function starterWentOn(from: string, to: string): string[] {
  if (!UUID.test(to)) return []
  for (const r of runs.values()) {
    if (r.startedBy !== from) continue
    r.startedBy = to
    if (existsSync(join(r.dir, 'state.json'))) saveState(r)
  }
  const theirs = Object.keys(book()).filter((id) => book()[id].startedBy === from)
  for (const id of theirs) book()[id] = { ...book()[id], startedBy: to }
  if (theirs.length > 0) storeJson(STICKY_FILE, book())
  return theirs
}
/** The transcript an isolated session is read from: the server's own copy. */
export const mirrorPathFor = (cwd: string, id: string): string => join(MIRROR_DIR, 'projects', workspaceSlug(cwd), `${id}.jsonl`)

// ── What the rest of the server gives ──────────────────────────────────────────────────────────

export type IsoHost = {
  /** Whether the server knows [id] as a session (of any kind). */
  knownSession(id: string): boolean
  handleHook(ev: Record<string, unknown>, req: IncomingMessage, res: ServerResponse): Promise<object>
  update(id: string, patch: Record<string, unknown>): void
  condition(id: string): string | null
  heading(id: string): string | null
  hasPending(id: string): boolean
  /** Whether a terminal holds [id] now. */
  held(id: string): boolean
  setting(name: string): unknown
  /** The TCP ports this server listens on now, kept closed to every session (iso/image/firewall.sh). */
  ownPorts(): number[]
  log(...parts: unknown[]): void
  /** Raises one notice for the owner (an end check that found something). */
  notify?(content: string): void
  /** Says [content] in session [id]'s own chat. */
  say?(id: string, content: string): void
  /** Tells the paired devices that session [id]'s time ends at [endBy] and is nearly up (docs/PROTOCOL.md, "Time nearly up"). */
  ending?(id: string, endBy: number): void
  /** Types [text] into session [id]'s own terminal, as the server's command does for `isolated tell` (a refusal or a failure throws). */
  tell?(id: string, text: string): Promise<unknown>
  /** The menu up in session [id]'s own terminal now, or null (what Claude Code's one-time questions are read from: iso/notice.ts). */
  menu?(id: string): Promise<NoticeMenu | null>
  /** Presses [choice] (from 0) in that terminal if [menu] is still the one up; false, and nothing pressed, when it isn't. */
  pick?(id: string, menu: string, choice: number): Promise<boolean>
}
let host: IsoHost | null = null
let keeper: NoticeKeeper | null = null
export function connectIso(h: IsoHost): void {
  host = h
  keeper = h.menu && h.pick
    ? new NoticeKeeper({ menu: h.menu, pick: h.pick, condition: (id) => h.condition(id), hasPending: (id) => h.hasPending(id), log: (...p) => h.log(...p), now: () => Date.now() })
    : null
}

/** What `watch` says of [menu] up in run [run]'s session [id]: that it's one of Claude Code's own one-time questions, and what the server does about it; null when it can't be one. */
export function noticeSaid(run: string, id: string, menu: NoticeMenu): NoticeSaid | null {
  return keeper?.see(run, id, menu, runs.get(run)?.endBy != null) ?? null
}

/** The ports this server listens on now, each a real port and each once: closed to every session. */
export function ownPorts(): number[] {
  const all = host?.ownPorts() ?? []
  return [...new Set(all.filter((p) => Number.isInteger(p) && p > 0 && p < 65536))].sort((a, b) => a - b)
}

/** The network a run gets: the local network only when it was asked for and "Allow local network" is on now. */
export function runNetwork(asked: Network, allowed: boolean): Network {
  return asked === 'lan' && allowed ? 'lan' : 'internet'
}
const localNetworkAllowed = (): boolean => host?.setting('isolatedLocalNetwork') === true
let run_: DockerRun = docker
/** Tests: a stand-in for the docker command. */
export function useDocker(d: DockerRun): void {
  run_ = d
}

// ── Runs ───────────────────────────────────────────────────────────────────────────────────────

type Run = {
  ref: string
  name: string
  dir: string
  cwd: string
  slug: string
  network: Network
  folders: Folder[]
  secret: string
  ids: Set<string>
  bound: boolean
  image: string
  ready: Promise<void>
  sock: HookSocket | null
  volumes: string[]
  overlays: string[]
  stopWatch: (() => void) | null
  startedTime: number
  lastHeld: number
  ending: boolean
  /** Its container is made and its firewall has the newest address: what is run in it may be, and the ten-minute look is for it. */
  isUp: boolean
  /** Over once [prepare] no longer touches anything of it, however that went. */
  made: Promise<void>
  /** Its end, once one was asked: everything of it is gone when it's done. */
  end: Promise<void> | null
  offsets: Map<string, number>
  stoppedFor: string | null
  /** The home's public addresses its firewall refuses now; null when not known (a run adopted after a restart). */
  homePublic: string[] | null
  /** Which new session ids its hook socket may take (iso/admit.ts). */
  admit: AdmitState
  /** When the server ends it at the latest; only the server's own command sets one (iso/command.ts), null for the apps' sessions. */
  endBy: number | null
  /** The session that started it (StickyEntry.startedBy). */
  startedBy: string | null
  /** It was ended, but Docker couldn't be seen to have removed its container. */
  isLeft?: boolean
  /** Where each writable folder's git stood at the start (by its place in [folders]); only a run with a time limit has them (iso/keep.ts). */
  starts: Map<number, GitStart>
  /** The warning that its time is nearly up (checkTimeLimits): when it was typed in, null before; whether one is being typed; the earliest a failed one is tried again. */
  warn: { time: number | null; isSending: boolean; retry: number }
  /** A look for a one-time question of Claude Code's (lookForNotice) is going on. */
  isLookingForNotice: boolean
}
const runs = new Map<string, Run>()
const runBySession = new Map<string, Run>()

/** The run holding [id] now, if any. */
export const runOf = (id: string): Run | undefined => runBySession.get(id)
/** Every run's container name (tests, the CLI's status). */
export const liveRuns = (): { ref: string; name: string; ids: string[]; dir: string; endBy: number | null; ending: boolean }[] =>
  [...runs.values()].map((r) => ({ ref: r.ref, name: r.name, ids: [...r.ids], dir: r.dir, endBy: r.endBy, ending: r.ending }))

function uidGid(): { uid: number; gid: number } {
  return { uid: process.getuid?.() ?? 1000, gid: process.getgid?.() ?? 1000 }
}

/** The folder context for the checks: this server's own folders and the other runs' writable folders. */
export function folderContext(exceptRun?: string): FolderContext {
  const others: string[] = []
  for (const r of runs.values()) if (r.ref !== exceptRun) for (const f of r.folders) if (f.writable) others.push(f.path)
  const extra = host?.setting('isolatedRefusedFolders')
  return {
    home: HOME, claudeDir: CLAUDE_DIR, supportDir: STATE_DIR, logsDir: JOURNAL_DIR, installDir: join(import.meta.dirname, '..', '..'),
    pathDirs: (process.env.PATH ?? '').split(':'), imageSource: recordedImage()?.from ?? null,
    extraRefused: Array.isArray(extra) ? extra.filter((x): x is string => typeof x === 'string') : [], othersWritable: others, mountinfo: readMountinfo(),
  }
}

/** Checks the project folder (writable) and the extra folders; the real paths, or a refusal. */
/** Why a folder was refused, in words (the refusal's obstacle is the code). */
const REFUSED_WORDS: Record<string, string> = {
  bad_path: 'that isn’t a folder path', not_absolute: 'the path must start with /', missing: 'it doesn’t exist',
  link_in_path: 'a link is on its path', not_folder: 'it isn’t a folder', root: 'it’s the whole disk',
  home: 'it’s the home folder, or holds it', agent_folder: 'it holds Claude Code’s or Codex’s own files',
  server_folder: 'it holds this server’s own files', key_place: 'it holds keys or sign-ins',
  system_folder: 'it’s a system folder', stacks_folder: 'it’s a Docker stacks folder or part of one',
  network_filesystem: 'it’s on a network file system', refused_by_setting: 'the server’s settings refuse it',
  other_session: 'another isolated session can write it', on_path: 'its programs are on the server’s PATH',
  agent_install: 'Claude Code’s own program is in it', runs_at_login: 'what’s in it runs at login',
  image_source: 'the isolated image is built from it',
}

export function checkFolders(cwd: string, extras: Folder[]): Folder[] {
  const ctx = folderContext()
  const out: Folder[] = []
  const all = [{ path: cwd, writable: true }, ...extras]
  for (const [i, f] of all.entries()) {
    const v = checkFolder(f.path, f.writable, ctx)
    if (!v.ok) throw new IsoRefusal(400, 'isolated_folder_refused', `${f.path} can’t go into an isolated session: ${REFUSED_WORDS[v.reason] ?? v.reason.replace(/_/g, ' ')}.`, { location: f.path, obstacle: v.reason })
    if (out.some((o) => o.path === v.real)) continue
    if (i > 0 && out.some((o) => v.real.startsWith(`${o.path}/`) || o.path.startsWith(`${v.real}/`))) {
      throw new IsoRefusal(400, 'isolated_folder_refused', `${f.path} can’t go into an isolated session: it’s inside another of its folders, or holds one.`, { location: f.path, obstacle: 'nested' })
    }
    out.push({ path: v.real, writable: f.writable })
  }
  return out
}

const shellQuote = (s: string): string => `'${s.replace(/'/g, `'\\''`)}'`

/** Starts a run's folder now (its terminal can start at once and waits for it); the container comes in [prepare]. */
function beginRun(cwd: string, network: Network, folders: Folder[], o: { endBy?: number; startedBy?: string } = {}): Run {
  const ref = randomBytes(8).toString('base64url').replace(/[^A-Za-z0-9]/g, '').toLowerCase().slice(0, 10).padEnd(10, '0')
  mkdirSync(RUNS_DIR, { recursive: true, mode: 0o700 })
  const dir = join(RUNS_DIR, ref)
  mkdirSync(dir, { mode: 0o700 })
  mkdirSync(join(dir, 'bin'), { mode: 0o700 })
  // The holder runs a program called claude (so everything that reads a holder knows it as Claude Code); it relays to `docker exec`.
  const relay = join(import.meta.dirname, 'relay.ts')
  writeFileSync(join(dir, 'bin', 'claude'), `#!/bin/sh\nexec ${shellQuote(process.execPath)} --no-warnings ${shellQuote(relay)} ${shellQuote(dir)} "$@"\n`, { mode: 0o700 })
  const r: Run = {
    ref, name: containerName(ref), dir, cwd, slug: workspaceSlug(cwd), network, folders, secret: freshToken(24), ids: new Set(), bound: false,
    image: '', ready: Promise.resolve(), sock: null, volumes: [], overlays: [], stopWatch: null, startedTime: Date.now(), lastHeld: Date.now(),
    ending: false, isUp: false, made: Promise.resolve(), end: null, offsets: new Map(), stoppedFor: null, homePublic: null, admit: { clearedFrom: null },
    endBy: o.endBy ?? null, startedBy: o.startedBy ?? null, starts: new Map(), warn: { time: null, isSending: false, retry: 0 }, isLookingForNotice: false,
  }
  runs.set(ref, r)
  return r
}

function saveState(r: Run): void {
  storeJson(join(r.dir, 'state.json'), {
    ref: r.ref, name: r.name, cwd: r.cwd, network: r.network, folders: r.folders, secret: r.secret, ids: [...r.ids], image: r.image,
    volumes: r.volumes, overlays: r.overlays, startedTime: r.startedTime, offsets: Object.fromEntries(r.offsets), ...(r.endBy === null ? {} : { endBy: r.endBy }), ...(r.startedBy === null ? {} : { startedBy: r.startedBy }),
    ...(r.starts.size === 0 ? {} : { starts: Object.fromEntries(r.starts) }),
  })
}

/** Copies a session's mirrored transcript (and its subagents') into the run, for a resume, a fork or a rewind's copy. */
function seedFrom(r: Run, ids: string[]): void {
  const files: { name: string; data: Buffer }[] = []
  const projectDir = join(MIRROR_DIR, 'projects', r.slug)
  for (const id of ids) {
    const main = readSmall(join(projectDir, `${id}.jsonl`), 256 * 1024 * 1024)
    if (main) files.push({ name: `${id}.jsonl`, data: main })
  }
  seedTranscripts(join(r.dir, 'h'), r.slug, files)
  for (const id of ids) {
    const subs = listRealDir(MIRROR_DIR, ['projects', r.slug, id, 'subagents'])
    if (!subs) continue
    const to = join(r.dir, 'h', 'rec', 'projects', r.slug, id, 'subagents')
    mkdirSync(to, { recursive: true, mode: 0o700 })
    for (const n of subs) {
      const b = readSmall(join(projectDir, id, 'subagents', n), 256 * 1024 * 1024)
      if (b) writeFileSync(join(to, n), b, { mode: 0o600 })
    }
  }
}

/** Starts making the run's container; its end waits until that has stopped (doEnd), so nothing is made after it. */
function beginPrepare(r: Run, seedIds: string[]): Promise<void> {
  const p = prepare(r, seedIds)
  r.made = p.then(() => {}, () => {})
  return p
}

/** Throws once [r]'s end was asked: called after every wait of [prepare], before it makes anything more. */
function stillWanted(r: Run): void {
  if (r.ending) throw new IsoRefusal(500, 'isolated_failed', 'The isolated session was ended while it was starting.')
}

/** Prepares the run's container: everything before Claude Code starts in it. */
async function prepare(r: Run, seedIds: string[]): Promise<void> {
  const h = host
  if (!h) throw new IsoRefusal(503, 'isolated_off', 'Isolated sessions aren’t ready on this server.')
  const image = recordedImage()
  if (!image) throw new IsoRefusal(409, 'isolated_image_missing', 'The isolated sessions’ image isn’t built yet. Run hypernova isolated image on the server.')
  r.image = image.id
  const claude = locateClaude()
  if (!claude) throw new IsoRefusal(409, 'claude_missing','Claude Code isn’t installed on this server.')
  if (!hasToken()) throw new IsoRefusal(409, 'isolated_token_missing', 'Isolated sessions have no sign-in yet. Run hypernova isolated token --setup on the server.')
  // The home's public address, refused by its firewall: never started without it (iso/net.ts).
  const home_ = await lookPublic(h)
  if (!home_.known) throw addressUnknown()
  stillWanted(r)
  const claudeBin = realpathSync(claude)
  const { uid, gid } = uidGid()
  let home: PreparedHome
  home = prepareHome({ runDir: join(r.dir, 'h'), claudeDir: CLAUDE_DIR, configFile: claudeConfigFile(), home: HOME, cwd: r.cwd, slug: r.slug, secret: r.secret })
  if (seedIds.length > 0) seedFrom(r, seedIds)
  for (const [i, f] of r.folders.entries()) if (f.writable) snapshot(f.path, join(r.dir, 'snap', `${i}`))
  // Where its git stands, to tell what it committed since (iso/keep.ts at the end of the command's runs, iso/review.ts for every session).
  for (const [i, f] of r.folders.entries()) {
    const at = f.writable ? await gitStart(f.path) : null
    if (at) r.starts.set(i, at)
  }
  stillWanted(r)
  noteStart(r)
  r.sock = await openHookSocket({
    path: join(r.dir, 'h', 'run', 'hooks.sock'), secret: r.secret, firstId: null,
    knownElsewhere: (id) => !r.ids.has(id) && (h.knownSession(id) || isIsolated(id)),
    admit: (id, ev) => admitsFor(r, id, ev),
    newId: (id) => bind(r, id),
    facts: (id) => ({ cwd: r.cwd, transcriptPath: mirrorPathFor(r.cwd, id) }),
    handle: (ev, req, res) => {
      const id = typeof ev.session_id === 'string' ? ev.session_id : ''
      if (id) {
        noteEvent(r.admit, id, ev, r.ids, Date.now())
        syncRun(r)
      }
      return h.handleHook(ev, req, res)
    },
    refused: (why) => h.log('isolated hook refused', r.ref, why),
  })
  stillWanted(r)
  const volumes: { name: string; dst: string }[] = []
  for (const o of home.overlays) {
    const name = volumeName(r.ref, o.folder)
    // Noted first, so it's removed at the end also when Docker made it without saying so.
    r.volumes.push(name)
    const made = await run_(overlayVolumeArgs(name, r.ref, [...r.ids][0] ?? '', o))
    stillWanted(r)
    if (made.code !== 0) throw new IsoRefusal(500, 'isolated_failed', 'Docker refused a volume for the isolated session.')
    r.overlays.push(o.folder)
    volumes.push({ name, dst: join(HOME, '.claude', o.folder) })
  }
  const gitGuards: string[] = []
  for (const f of r.folders) {
    if (!f.writable) continue
    for (const g of ['config', 'hooks', 'info']) {
      const p = join(f.path, '.git', g)
      try {
        const st = lstatSync(p)
        if (st.isFile() || st.isDirectory()) gitGuards.push(p)
      } catch {}
    }
  }
  const spec: RunSpec = {
    name: r.name, image: r.image, run: r.ref, session: [...r.ids][0] ?? '', home: HOME, cwd: r.cwd, uid, gid, network: r.network,
    hostAddrs: hostAddresses(), ownPorts: ownPorts(),
    homePublic: home_.addresses,
    claudeBin, codexBin: null, homeMounts: home.mounts, volumes, folders: r.folders, gitGuards,
  }
  r.homePublic = spec.homePublic
  saveState(r)
  const started = await run_(runArgs(spec), { timeoutMs: 120_000 })
  stillWanted(r)
  if (started.code !== 0) throw new IsoRefusal(500, 'isolated_failed', `Docker couldn’t start the isolated session: ${started.stderr.trim().split('\n').pop() ?? ''}`)
  const ready = await waitReady(run_, r.name, uid)
  stillWanted(r)
  if (!ready.ok) throw new IsoRefusal(500, 'isolated_failed', `The isolated session’s container didn’t start: ${ready.why}.`)
  const inspected = await run_(['inspect', r.name])
  stillWanted(r)
  let problems: string[]
  try {
    problems = mountProblems(spec, JSON.parse(inspected.stdout)[0])
  } catch {
    problems = ['docker inspect gave nothing']
  }
  if (problems.length > 0) throw new IsoRefusal(500, 'isolated_failed', `The isolated session’s mounts weren’t as asked: ${problems.join('; ')}.`)
  await bringUp(r, h)
  r.stopWatch = startWatch({
    runDir: r.dir, writable: r.folders.filter((f) => f.writable).map((f) => f.path), limits: limitsFromEnv(),
    stop: (why) => {
      r.stoppedFor = why
      h.log('isolated session stopped by the disk watch', r.ref, why)
      void run_(['kill', r.name], { timeoutMs: 30_000 })
    },
  })
  // The token's file is named here, by the server: the relay never works out the server's folder for itself.
  writeFileSync(join(r.dir, 'relay.json'), JSON.stringify({ name: r.name, uid, gid, cwd: r.cwd, home: HOME, program: CLAUDE_IN, tokenFile: TOKEN_FILE }), { mode: 0o600 })
  writeFileSync(join(r.dir, 'ready'), 'ok\n', { mode: 0o600 })
}

/**
 * The last step before Claude Code may start: its firewall gets the address the home has by now, if that changed while the
 * container was being made, or the start fails. From then on the ten-minute look keeps it current (refreshHomePublic): nothing
 * is awaited between finding the two the same and [isUp], so no change falls in between.
 */
async function bringUp(r: Run, h: IsoHost): Promise<void> {
  for (;;) {
    await lookPublic(h)
    stillWanted(r)
    if (!newestPublic.known) throw addressUnknown()
    const now = newestPublic.addresses
    if (r.homePublic?.join(',') === now.join(',')) break
    if (!(await pushPublic(r, now))) throw new IsoRefusal(500, 'isolated_failed', 'The home’s public address changed while the isolated session was starting, and its firewall didn’t take the new one. Try again.')
    h.log('isolated firewall: the home’s public address changed during the start of', r.ref)
  }
  r.isUp = true
}

function failRun(r: Run, why: string): void {
  try {
    writeFileSync(join(r.dir, 'failed'), `${why}\n`, { mode: 0o600 })
  } catch {}
}

/** Binds session [id] to run [r]: its hooks, its mirror and its flag. */
function bind(r: Run, id: string): void {
  if (!UUID.test(id)) return
  r.ids.add(id)
  r.sock?.ids.add(id)
  r.bound = true
  runBySession.set(id, r)
  if (!isIsolated(id)) markSticky(id, { cwd: r.cwd, network: r.network, folders: r.folders, madeTime: Date.now(), ...(r.startedBy === null ? {} : { startedBy: r.startedBy }), ...(r.starts.get(0) ? { start: r.starts.get(0) } : {}) })
  else noteStart(r)
  if (r.endBy !== null) noteCommandSession(id, { run: r.ref, cwd: r.cwd, reads: r.folders.slice(1).map((f) => f.path), startedTime: r.startedTime, endBy: r.endBy })
  if (existsSync(join(r.dir, 'state.json'))) saveState(r)
}

/** Whether run [r]'s socket may take the new id [id] (iso/admit.ts): its Claude Code moved to it. */
function admitsFor(r: Run, id: string, ev: Record<string, unknown>): boolean {
  // One the server bound itself (the session it started or resumed, bound before its socket opened).
  if (r.ids.has(id)) return true
  const ok = admits(r.admit, id, ev, { ids: r.ids, readChild: (child) => childHead(r, child), now: Date.now() })
  if (!ok) host?.log('isolated hook: a new id not admitted', r.ref, String(ev.hook_event_name ?? '').slice(0, 40))
  return ok
}

/** The start of the run's own transcript for [id], through the guard; null when there's none. */
function childHead(r: Run, id: string): Buffer | null {
  if (!UUID.test(id)) return null
  const f = openRecordFile(join(r.dir, 'h', 'rec'), ['projects', r.slug], `${id}.jsonl`)
  if (!('fd' in f)) return null
  try {
    return readAt(f.fd, 0, Math.min(f.size, CHILD_HEAD_MAX))
  } finally {
    closeSync(f.fd)
  }
}

// ── Starting ───────────────────────────────────────────────────────────────────────────────────

/** [endBy]: when the server ends it at the latest, and [startedBy]: the session that asked, for a start by the server's own command; absent for the apps'. */
export type IsoStartAsk = { cwd: string; network: Network; folders: Folder[]; endBy?: number; startedBy?: string }
/**
 * The run a client's start is for, known only to what that start itself does ([startNew]'s [during], and everything it awaits):
 * each start binds to its own container, however many go on at once, and no other start sees one. [isOpen] ends with it.
 */
type Arming = { run: Run; isOpen: boolean }
const arming = new AsyncLocalStorage<Arming>()
/** The runs whose start is going on, so the tick leaves them be. */
const starting = new Set<Run>()
/** The run of the start this is part of, while it goes on; null anywhere else. */
const armedRun = (): Run | null => {
  const a = arming.getStore()
  return a?.isOpen ? a.run : null
}

/** A new isolated session from a client: the run is prepared and waits for the start that follows (in [during]). */
export async function startNew(ask: IsoStartAsk, during: () => Promise<void>): Promise<void> {
  const folders = checkFolders(ask.cwd, ask.folders)
  const r = beginRun(folders[0].path, ask.network, folders, ask)
  starting.add(r)
  const mine: Arming = { run: r, isOpen: true }
  try {
    try {
      r.ready = beginPrepare(r, [])
      await r.ready
      stillWanted(r)
    } catch (e) {
      failRun(r, e instanceof Error ? e.message : 'failed')
      await endRun(r, 'failed_to_start')
      throw e
    }
    await arming.run(mine, during)
  } finally {
    mine.isOpen = false
    starting.delete(r)
    if (!r.bound) await endRun(r, 'never_started')
  }
}

/** Whether this is part of a client start being made isolated (within [startNew]'s [during]); another start at the same time isn't. */
export const startArmed = (): boolean => armedRun() !== null

let sendingIsolated = 0
/** Runs [f], a request about an isolated session, with [isolatedSendOn] true meanwhile. */
export async function duringIsolatedSend<T>(f: () => Promise<T>): Promise<T> {
  sendingIsolated++
  try {
    return await f()
  } finally {
    sendingIsolated--
  }
}
/** Whether a request about an isolated session is being handled now: it goes on in a shared terminal. */
export const isolatedSendOn = (): boolean => sendingIsolated > 0

/** The environment entries git is given (changes/git.ts), passed into the container by name. */
const GIT_ENV_NAMES = ['GIT_TERMINAL_PROMPT', 'GIT_PAGER', 'PAGER', 'GIT_EXTERNAL_DIFF', 'LC_ALL', 'GIT_OPTIONAL_LOCKS', 'GIT_LITERAL_PATHSPECS']

/**
 * Where "What changed" runs git for [folder]: inside the container of the running isolated session that can write it
 * (its files there are the session's to plant), as the session's user. Null when no running session can: git runs here,
 * with the backstop of changes/git.ts.
 */
export function gitPlaceFor(folder: string): { program: string; args: string[] } | null {
  let real: string
  try {
    real = realpathSync(folder)
  } catch {
    return null
  }
  for (const r of runs.values()) {
    if (r.ending || !r.bound) continue
    if (!r.folders.some((f) => f.writable && (real === f.path || real.startsWith(`${f.path}/`)))) continue
    const { uid, gid } = uidGid()
    const env = GIT_ENV_NAMES.flatMap((n) => ['-e', n])
    return { program: 'docker', args: ['exec', '-u', `${uid}:${gid}`, '-w', real, ...env, r.name, 'git'] }
  }
  return null
}

export type TermStart = { sessionId: string; cwd: string; args: string[]; env?: Record<string, string> }

/** The id a start resumes or forks from, from Claude Code's arguments. */
function resumedFrom(args: string[]): string | null {
  const i = args.indexOf('--resume')
  return i >= 0 && typeof args[i + 1] === 'string' ? args[i + 1] : null
}

/** Claude Code's arguments in the container: no permission mode (it runs with every ask skipped, there only), the extra folders added. */
export function isoArgs(args: string[], folders: Folder[]): string[] {
  const out: string[] = []
  let i = 0
  const end = args.indexOf('--')
  const head = end >= 0 ? args.slice(0, end) : args
  const tail = end >= 0 ? args.slice(end) : []
  while (i < head.length) {
    const a = head[i]
    if (a === '--permission-mode') {
      i += 2
      continue
    }
    if (a.startsWith('--permission-mode=') || a === '--dangerously-skip-permissions' || a === '--allow-dangerously-skip-permissions') {
      i++
      continue
    }
    out.push(a)
    i++
  }
  out.push('--dangerously-skip-permissions')
  for (const f of folders.slice(1)) out.push('--add-dir', f.path)
  return [...out, ...tail]
}

/**
 * What a session the server's command started is told beside Claude Code's own instructions (the apps' sessions have a person
 * who reads along): the owner's own rules go in with it, and some of them say to wait for a choice, which nobody is there to make.
 */
export const ALONE_NOTE = 'You run by yourself in a container. The owner has already agreed to the task, and nobody reads along to choose an option or approve a plan. ' +
  'Where a rule says to offer approaches or wait, pick the simplest way yourself and go on. Every limit in the task and every “never” in the owner’s rules still holds; ' +
  'what needs the owner’s yes beyond the task stays undone. ' +
  'End by saying what you did and what you couldn’t.'

/** [args] with [ALONE_NOTE] for Claude Code, joined to an --append-system-prompt there already (only the last one counts). */
export function withAloneNote(args: string[]): string[] {
  const end = args.indexOf('--')
  const head = end >= 0 ? args.slice(0, end) : args
  const i = head.lastIndexOf('--append-system-prompt')
  const tail = end >= 0 ? args.slice(end) : []
  if (i >= 0 && i + 1 < head.length) return [...head.slice(0, i + 1), `${head[i + 1]}\n\n${ALONE_NOTE}`, ...head.slice(i + 2), ...tail]
  return [...head, '--append-system-prompt', ALONE_NOTE, ...tail]
}

/**
 * The holder's start for [o] when it must run isolated (a client's isolated start, or any start of a session that
 * ran isolated, resumed or forked): the program the holder runs and its arguments. Null for every other start.
 */
export function isoStart(o: TermStart): { file: string; args: string[]; envNames: string[] } | null {
  const from = resumedFrom(o.args)
  let r: Run
  const armed = armedRun()
  if (armed && !armed.bound) {
    // Ended in the meantime: refused, never started anywhere else.
    stillWanted(armed)
    r = armed
    bind(r, o.sessionId)
  } else {
    const was = stickyOf(o.sessionId) ?? (from ? stickyOf(from) : null)
    if (!was) return null
    // The local network only while the server still allows it; a session that loses it keeps the internet only.
    const e = { ...was, network: runNetwork(was.network, localNetworkAllowed()) }
    const own = stickyOf(o.sessionId)
    if (!own) markSticky(o.sessionId, { ...e, madeTime: Date.now() })
    else if (own.network !== e.network) markSticky(o.sessionId, { ...own, network: e.network })
    // The folders were checked when it first started; they're checked again, as things may have changed since.
    let folders: Folder[]
    try {
      folders = checkFolders(e.cwd, e.folders.slice(1))
    } catch (err) {
      folders = []
      host?.log('isolated resume refused', o.sessionId.slice(0, 8), err instanceof Error ? err.message : err)
    }
    r = beginRun(e.cwd, e.network, folders.length > 0 ? folders : e.folders, { startedBy: e.startedBy })
    bind(r, o.sessionId)
    if (folders.length === 0) {
      failRun(r, 'A folder of this isolated session can’t be used any more.')
      void endRun(r, 'folder_refused')
    } else {
      const seeds = [...new Set([from, o.sessionId].filter((x): x is string => !!x))]
      r.ready = beginPrepare(r, seeds).catch((err) => {
        failRun(r, err instanceof Error ? err.message : 'failed')
        host?.log('isolated start failed', r.ref, err instanceof Error ? err.message : err)
        void endRun(r, 'failed_to_start')
      })
    }
  }
  const args = isoArgs(o.args, r.folders)
  return { file: join(r.dir, 'bin', 'claude'), args: r.endBy === null ? args : withAloneNote(args), envNames: Object.keys(o.env ?? {}).filter((n) => n !== CODE_MODE) }
}

// ── Mirroring, the registry, liveness ──────────────────────────────────────────────────────────

/** Copies what's new in the run's transcripts into the mirror, whole lines only, through the guard. */
function syncRun(r: Run): void {
  const root = join(r.dir, 'h', 'rec')
  const names = listRealDir(root, ['projects', r.slug]) ?? []
  for (const n of names) {
    if (JSONL.test(n)) copyNew(r, ['projects', r.slug], n, join(MIRROR_DIR, 'projects', r.slug, n))
    else if (UUID.test(n)) {
      for (const s of listRealDir(root, ['projects', r.slug, n, 'subagents']) ?? []) {
        if (/^[A-Za-z0-9._-]+\.jsonl$/.test(s)) copyNew(r, ['projects', r.slug, n, 'subagents'], s, join(MIRROR_DIR, 'projects', r.slug, n, 'subagents', s))
      }
    }
  }
}

function copyNew(r: Run, folders: string[], name: string, to: string): void {
  const key = [...folders, name].join('/')
  const from = r.offsets.get(key) ?? 0
  const f = openRecordFile(join(r.dir, 'h', 'rec'), folders, name)
  if (!('fd' in f)) return
  try {
    if (f.size <= from) return
    const want = Math.min(f.size - from, LINE_MAX + 1)
    const data = readAt(f.fd, from, want)
    const { lines, dropped, rest } = splitCapped(data)
    let used = data.length - rest.length
    // A line longer than the cap with no newline yet: skipped up to where it ends.
    if (lines.length === 0 && dropped === 0 && rest.length > LINE_MAX) used = data.length
    if (used === 0) return
    mkdirSync(dirname(to), { recursive: true, mode: 0o700 })
    if (lines.length > 0) appendFileSync(to, Buffer.concat(lines.flatMap((l) => [l, Buffer.from('\n')])), { mode: 0o600 })
    else if (!existsSync(to)) closeSync(openSync(to, 'a', 0o600))
    r.offsets.set(key, from + used)
  } finally {
    closeSync(f.fd)
  }
}

/** The run's own registry entries (keyed by its root and the pid in the container), onto its sessions. */
function readRegistry(r: Run): void {
  const h = host
  if (!h) return
  const root = join(r.dir, 'h', 'rec')
  for (const n of listRealDir(root, ['sessions']) ?? []) {
    if (!/^\d{1,9}\.json$/.test(n)) continue
    const b = readSmall(join(root, 'sessions', n), 64 * 1024)
    if (!b) continue
    let e: Record<string, unknown>
    try {
      e = JSON.parse(b.toString('utf8'))
    } catch {
      continue
    }
    const id = typeof e.sessionId === 'string' ? e.sessionId : ''
    if (!r.ids.has(id)) continue
    const cond = h.condition(id)
    if (cond === 'over' || cond === null) continue
    const state = h.hasPending(id) ? 'your_turn' : e.status === 'busy' ? 'busy' : e.status === 'waiting' ? 'your_turn' : 'resting'
    const patch: Record<string, unknown> = {}
    if (state !== cond) patch.condition = state
    if (state === 'resting') patch.busyWith = null
    const name = typeof e.name === 'string' && e.name.trim() !== '' ? e.name.trim().slice(0, 200) : null
    if (name && h.heading(id) === 'New session') patch.heading = name
    if (Object.keys(patch).length > 0) h.update(id, patch)
  }
}

/** Why a run ended at its time limit, on the wire and in `hypernova isolated watch`. */
export const TIME_LIMIT = 'time_limit'

/** How long before its end a run is told its time is nearly up: 10 minutes, or a third of its time for one under 30 minutes. */
export function warnLead(r: { startedTime: number; endBy: number }): number {
  // Its time in whole minutes, as it was asked for: the few milliseconds between the asking and the start don't move it.
  const minutes = Math.round((r.endBy - r.startedTime) / 60_000)
  return Math.min(10, minutes / 3) * 60_000
}
/** A warning that couldn't be typed in (a question is up, its terminal isn't there yet) is tried again after this long. */
const WARN_RETRY_MS = 10_000

/** [time] as the server's clock reads it, HH:MM. */
export function clockOf(time: number): string {
  const at = new Date(time)
  return `${`${at.getHours()}`.padStart(2, '0')}:${`${at.getMinutes()}`.padStart(2, '0')}`
}

/** The words of the warning: when its time ends, and how long that is from [now] (the container's clock may not be the server's). */
export function warningWords(endBy: number, now: number): string {
  const minutes = Math.round((endBy - now) / 60_000)
  const left = minutes < 1 ? 'less than a minute from now' : `${minutes} minute${minutes === 1 ? '' : 's'} from now`
  return `From the server: your time ends at ${clockOf(endBy)}, ${left}. Commit what is worth keeping, and write your report now.`
}

/** Tells the paired devices, through the server, that session [id]'s time is nearly up: said once per run, as its warning is kept (warnOf). */
export function announceEnding(id: string, endBy: number): void {
  host?.ending?.(id, endBy)
}

/** Types the warning into [r]'s session once, when its last [warnLead] begins; never into one that is ending, and never again. */
function warnOf(r: Run, now: number): void {
  const h = host
  if (!h?.tell || r.endBy === null || !r.isUp || r.ending || r.warn.time !== null || r.warn.isSending || now < r.warn.retry) return
  if (now < r.endBy - warnLead({ startedTime: r.startedTime, endBy: r.endBy })) return
  const id = [...r.ids].at(-1) ?? ''
  const endBy = r.endBy
  r.warn.isSending = true
  const words = warningWords(endBy, now)
  // Through a promise, so a host that throws at once can't stop the tick that looks at every other run.
  void Promise.resolve().then(() => h.tell!(id, words)).then(() => {
    const at = Date.now()
    r.warn.time = at
    try {
      noteCommandWarned(r.ref, at)
    } catch (e) {
      h.log('isolated command: the warning couldn’t be kept', r.ref, e instanceof Error ? e.message : e)
    }
    h.log('isolated command: warned of the time limit,', r.ref, id.slice(0, 8))
    // The devices hear it once with the warning: the same latch, so a restart (which keeps the warning's time) doesn't say it again.
    try {
      announceEnding(id, endBy)
    } catch (e) {
      h.log('isolated command: the devices couldn’t be told of the time limit', r.ref, e instanceof Error ? e.message : e)
    }
  }, (e) => {
    r.warn.retry = now + WARN_RETRY_MS
    h.log('isolated command: the warning couldn’t be typed in,', r.ref, e instanceof Error ? e.message : e)
  }).finally(() => {
    r.warn.isSending = false
  })
}

/**
 * A one-time question of Claude Code's that waited in a run nobody reads along with (only the server's own command's runs have a time limit): the keeper presses
 * the choice that keeps things as they are, once, when it's one it may answer (iso/notice.ts), and the answer is put on the run's record for `watch`.
 */
function lookForNotice(r: Run): void {
  const k = keeper
  const h = host
  const id = [...r.ids].at(-1)
  if (!k || !h || !id || r.endBy === null || !r.isUp || !r.bound || r.ending || r.isLookingForNotice) return
  r.isLookingForNotice = true
  void k.look(r.ref, id, true).then((settled) => {
    if (settled) noteCommandSettled(r.ref, settled)
  }).catch((e) => h.log('isolated command: a look for a one-time question failed', r.ref, e instanceof Error ? e.message : e)).finally(() => {
    r.isLookingForNotice = false
  })
}

/**
 * Warns every run whose time is nearly up (warnOf) and ends every run past its time limit (one still being prepared, once it's
 * started): looked at each tick, so also after a restart.
 */
export function checkTimeLimits(now: number = Date.now()): void {
  for (const r of runs.values()) {
    if (r.endBy === null || r.ending || !r.bound) continue
    if (now < r.endBy) {
      warnOf(r, now)
      continue
    }
    const id = [...r.ids].at(-1) ?? ''
    host?.log('isolated command: time limit reached,', r.ref, id.slice(0, 8))
    r.stoppedFor = TIME_LIMIT
    void endRun(r, TIME_LIMIT).then(() => host?.say?.(id, 'This isolated session was started from the server and has reached its time limit, so the server ended it.'))
  }
}

const HELD_GRACE_MS = 8000
const UNBOUND_MS = 120_000

function tick(): void {
  const h = host
  if (!h) return
  const now = Date.now()
  checkTimeLimits(now)
  for (const r of runs.values()) {
    if (r.ending) continue
    if (r.bound) {
      lookForNotice(r)
      try {
        syncRun(r)
        readRegistry(r)
      } catch (e) {
        h.log('isolated mirror', r.ref, e instanceof Error ? e.message : e)
      }
      if ([...r.ids].some((id) => h.held(id))) r.lastHeld = now
      else if (now - r.lastHeld > HELD_GRACE_MS) void endRun(r, r.stoppedFor ?? 'ended')
    } else if (now - r.startedTime > UNBOUND_MS && !starting.has(r)) void endRun(r, 'never_started')
  }
  if (now - publicCheckedTime > PUBLIC_EVERY_MS && runs.size > 0) {
    publicCheckedTime = now
    void refreshHomePublic()
  }
}

/** The what's-my-IP service (iso/net.ts); a test server names a stand-in on its own loopback. */
const addressService = (): string => process.env.HYPERNOVA_ISO_ADDRESS_URL || ADDRESS_SERVICE

/** How often the home's public addresses are looked up again and pushed into running sessions' firewalls. */
const PUBLIC_EVERY_MS = 10 * 60_000
let publicCheckedTime = Date.now()

/** What the latest look said ([asked]: which look), so one that began earlier and took longer doesn't undo it. */
let newestPublic: { addresses: string[]; known: boolean; asked: number } = { addresses: [], known: false, asked: 0 }
let looks = 0
/** The home's public addresses: asked now when [fresh], else the kept ones while they're fresh. */
async function lookPublic(h: IsoHost, fresh = false): Promise<{ addresses: string[]; known: boolean }> {
  const asked = ++looks
  const found = await homePublic(h.setting('isolatedHomeAddresses'), { file: HOME_ADDRESS_FILE, url: addressService(), fresh })
  if (asked > newestPublic.asked) newestPublic = { ...found, asked }
  return found
}
const addressUnknown = (): Refusal =>
  new IsoRefusal(503, 'isolated_address_unknown', 'The server couldn’t learn this home’s public address, so it can’t keep an isolated session off it. Try again, or set isolatedHomeAddresses on the server.')

/** Has run [r]'s firewall refuse [now] as the home's public addresses; whether it took them. */
async function pushPublic(r: Run, now: string[]): Promise<boolean> {
  const done = await run_(['exec', '-u', '0', r.name, '/iso-image/firewall.sh', 'public', now.join(',')], { timeoutMs: 30_000 })
  if (done.code === 0) r.homePublic = now
  return done.code === 0
}

/**
 * Looks the home's public addresses up again; a running session whose firewall has others gets the new ones. One whose
 * container is still being made is left alone: there may be nothing to change yet, and its start ends with a look of its
 * own ([bringUp]).
 */
export async function refreshHomePublic(): Promise<number> {
  const h = host
  if (!h) return 0
  // Asked again now; a failed lookup keeps the last address, so nothing changes in the firewalls.
  await lookPublic(h, true)
  let pushed = 0
  for (const r of runs.values()) {
    if (r.ending || !r.isUp) continue
    const now = newestPublic.addresses
    if (!newestPublic.known) {
      // Never learnt (nothing kept, nothing set): fail closed.
      h.log('isolated firewall: the home’s public address isn’t known', r.ref, '- stopping it')
      r.stoppedFor = 'firewall_stale'
      void endRun(r, 'firewall_stale')
      continue
    }
    if (r.homePublic && r.homePublic.join(',') === now.join(',')) continue
    if (await pushPublic(r, now)) {
      pushed++
      h.log('isolated firewall: the home’s public addresses for', r.ref, 'now', now.length)
    } else if (!r.ending) {
      // A firewall that can't be kept current isn't one to keep running behind.
      h.log('isolated firewall: couldn’t update', r.ref, '- stopping it')
      r.stoppedFor = 'firewall_stale'
      void endRun(r, 'firewall_stale')
    }
  }
  return pushed
}
let ticker: NodeJS.Timeout | null = null
export function startTicking(every = 1000): void {
  ticker ??= setInterval(tick, every)
  ticker.unref()
}
export function stopTicking(): void {
  if (ticker) clearInterval(ticker)
  ticker = null
}

// ── Ending ─────────────────────────────────────────────────────────────────────────────────────

export { endChecks, type CheckRecord } from './checks.ts'

/**
 * Ends run [r]: the container stopped, the end check, every object and folder of it removed. Never throws. Done only once all
 * of that is, also for whoever asks a second time; the first one's [why] stands.
 */
export function endRun(r: Run, why: string): Promise<void> {
  if (r.end) return r.end
  r.ending = true
  return (r.end = doEnd(r, why))
}

async function doEnd(r: Run, why: string): Promise<void> {
  const h = host
  if (!r.isUp) {
    // Still being made: what there is of its container goes now, so nothing waits for it, and the rest once the making has
    // stopped (it does at its next step, stillWanted): a container Docker was just creating is there only then.
    await run_(['rm', '-f', r.name], { timeoutMs: 60_000 }).catch(() => null)
    await r.made
  }
  r.stopWatch?.()
  try {
    await run_(['rm', '-f', r.name], { timeoutMs: 60_000 })
    if (r.endBy !== null) r.isLeft = !(await sureGone(r))
  } catch {}
  try {
    await r.sock?.close()
  } catch {}
  try {
    if (r.bound) syncRun(r)
  } catch {}
  const results: CheckFolder[] = []
  for (const [i, f] of r.folders.entries()) {
    const snapDir = join(r.dir, 'snap', `${i}`)
    if (!f.writable || !existsSync(join(snapDir, 'snapshot.json'))) continue
    const quarantine = join(QUARANTINE_DIR, r.ref, `${i}`)
    try {
      results.push({ ...endCheck(f.path, snapDir, quarantine), quarantine })
    } catch (e) {
      h?.log('isolated end check failed', r.ref, f.path, e instanceof Error ? e.message : e)
    }
  }
  if (results.length > 0) {
    const rec: CheckRecord = { ref: r.ref, sessionIds: [...r.ids], endedTime: Date.now(), why, folders: results }
    addEndCheck(rec)
    const found = foundIn(results)
    if (found > 0) {
      h?.log('isolated end check', r.ref, 'found', found, 'thing(s)')
      // One notice for the whole check (the owner's choice, 2026-12-08): the session holds the list.
      try {
        h?.notify?.(noticeWords(results, h.heading([...r.ids][0] ?? '')))
      } catch {}
    }
  }
  for (const v of r.volumes) await run_(['volume', 'rm', '-f', v], { timeoutMs: 60_000 }).catch(() => null)
  // What it left in its folder that its start didn't have, for the one who started it (iso/keep.ts): the container is gone, so nothing writes while it's read.
  let kept: KeptFolder[] | null = null
  if (r.endBy !== null && r.isUp) {
    try {
      kept = await keepWork(r)
    } catch (e) {
      h?.log('isolated command: what it left couldn’t be kept', r.ref, e instanceof Error ? e.message : e)
    }
  }
  if (r.endBy !== null) {
    // Before its folder goes: a server stopped in between finds the folder at its next start, and the end on record.
    try {
      noteCommandEnd(r.ref, { time: Date.now(), cause: why, copied: copiedBy(r), ...(r.isLeft ? { left: r.name } : {}), ...(kept ? { kept } : {}) })
    } catch (e) {
      h?.log('isolated command: the end couldn’t be kept', r.ref, e instanceof Error ? e.message : e)
    }
  }
  await removeRunDir(r.dir, r.image, r.ref)
  keeper?.forget(r.ref)
  runs.delete(r.ref)
  for (const id of r.ids) {
    if (runBySession.get(id) === r) runBySession.delete(id)
    const c = h?.condition(id)
    if (h && c !== null && c !== 'over') h.update(id, { condition: 'over', busyWith: null })
  }
  h?.log('isolated session ended', r.ref, why)
}

/** Each writable folder of [r] as it is now: its uncommitted work kept as a patch, its commits since the start listed. The folders themselves stay as they are. */
async function keepWork(r: Run): Promise<KeptFolder[]> {
  const out: KeptFolder[] = []
  for (const [i, f] of r.folders.entries()) {
    if (f.writable) out.push(await keepFolder(f.path, r.starts.get(i), join(KEPT_DIR, r.ref), i === 0 ? 'uncommitted.patch' : `uncommitted-${i}.patch`))
  }
  return out
}

/** For a run with a time limit: whether its container is really gone, Docker asked again to remove it while it isn't. */
async function sureGone(r: Run): Promise<boolean> {
  for (let i = 0; i < 5; i++) {
    const there = await run_(['ps', '-a', '-q', '--filter', `name=^/${r.name}$`], { timeoutMs: 30_000 })
    if (there.code === 0 && there.stdout.trim() === '') return true
    host?.log('isolated command: Docker hasn’t removed', r.name, '- trying again')
    await new Promise((done) => setTimeout(done, 1000))
    await run_(['rm', '-f', r.name], { timeoutMs: 60_000 })
  }
  const last = await run_(['ps', '-a', '-q', '--filter', `name=^/${r.name}$`], { timeoutMs: 30_000 })
  return last.code === 0 && last.stdout.trim() === ''
}

/** How much of the server's copy of each of [r]'s transcripts there is now (file under MIRROR_DIR → bytes). */
function copiedBy(r: Run): Record<string, number> {
  const out: Record<string, number> = {}
  for (const file of r.offsets.keys()) {
    try {
      out[file] = statSync(join(MIRROR_DIR, file)).size
    } catch {}
  }
  return out
}

/** Removes a run's folder; the overlays' work folders are root's, so a labelled helper container removes those first. */
async function removeRunDir(dir: string, image: string, ref: string): Promise<void> {
  const wk = join(dir, 'h', 'wk')
  const up = join(dir, 'h', 'up')
  if ((existsSync(wk) || existsSync(up)) && image) {
    await run_(['run', '--rm', ...labelArgs('helper', ref), '--runtime', 'runc', '--network', 'none', '--cap-drop', 'ALL', '--cap-add', 'DAC_OVERRIDE',
      '--cap-add', 'FOWNER', '--security-opt', 'no-new-privileges', '--read-only', '--log-driver', 'none', '--entrypoint', '/bin/rm',
      '--mount', `type=bind,src=${join(dir, 'h')},dst=/r`, image, '-rf', '/r/wk', '/r/up'], { timeoutMs: 120_000 }).catch(() => null)
  }
  try {
    rmSync(dir, { recursive: true, force: true })
  } catch {
    // Something root's was left: made writable where we can, tried once more.
    try {
      chmodSync(dir, 0o700)
      rmSync(dir, { recursive: true, force: true })
    } catch {}
  }
}

/** Every run ended (the server stopping, or tests). */
export async function endAll(why = 'server_stopped'): Promise<void> {
  await Promise.all([...runs.values()].map((r) => endRun(r, why)))
}

// ── At start: take back what still runs, sweep the rest ────────────────────────────────────────

/** Runs that outlived a server restart: taken back when their state is here, ended otherwise; leftovers removed. */
export async function adoptOrSweep(): Promise<{ adopted: number; swept: number }> {
  let adopted = 0
  let swept = 0
  const ps = await run_(['ps', '-a', ...ownFilter('session'), '--format', `{{.Names}}\t{{.Label "${LABEL_RUN}"}}`], { timeoutMs: 30_000 })
  const live = new Set<string>()
  for (const line of ps.stdout.split('\n')) {
    const [name, ref] = line.trim().split('\t')
    if (!name || !ref || !/^[a-z0-9]{10}$/.test(ref) || name !== containerName(ref)) continue
    const st = loadJson<Record<string, any> | null>(join(RUNS_DIR, ref, 'state.json'), null)
    if (st && !runs.has(ref) && existsSync(join(RUNS_DIR, ref, 'ready'))) {
      const r = readopt(ref, st)
      if (r) {
        live.add(ref)
        adopted++
        continue
      }
    }
    await run_(['rm', '-f', name], { timeoutMs: 60_000 })
    swept++
  }
  // Runs whose container is gone: their end check, then their folder.
  let dirs: string[] = []
  try {
    dirs = readdirSync(RUNS_DIR)
  } catch {}
  for (const ref of dirs) {
    if (live.has(ref) || runs.has(ref) || !/^[a-z0-9]{10}$/.test(ref)) continue
    const st = loadJson<Record<string, any> | null>(join(RUNS_DIR, ref, 'state.json'), null)
    const r = st ? fromState(ref, st) : null
    if (r) {
      runs.set(ref, r)
      await endRun(r, 'server_restarted')
    } else await removeRunDir(join(RUNS_DIR, ref), recordedImage()?.id ?? '', ref)
    swept++
  }
  const vols = await run_(['volume', 'ls', '-q', ...ownFilter('volume')], { timeoutMs: 30_000 })
  for (const v of vols.stdout.split('\n').map((s) => s.trim()).filter(Boolean)) {
    const ref = v.split('-')[2] ?? ''
    if (runs.has(ref)) continue
    await run_(['volume', 'rm', '-f', v], { timeoutMs: 30_000 })
  }
  return { adopted, swept }
}

/** The git starts a run's state file has (saveState), as a map by the folder's place; what isn't one is left out. */
function startsFrom(v: unknown): Map<number, GitStart> {
  const out = new Map<number, GitStart>()
  if (typeof v !== 'object' || v === null) return out
  for (const [k, at] of Object.entries(v)) {
    const head = (at as { head?: unknown } | null)?.head
    if (/^\d{1,3}$/.test(k) && (head === null || typeof head === 'string')) out.set(Number(k), { head })
  }
  return out
}

function fromState(ref: string, st: Record<string, any>): Run | null {
  if (typeof st.cwd !== 'string' || !Array.isArray(st.folders) || typeof st.secret !== 'string') return null
  const r: Run = {
    ref, name: containerName(ref), dir: join(RUNS_DIR, ref), cwd: st.cwd, slug: workspaceSlug(st.cwd), network: st.network === 'lan' ? 'lan' : 'internet',
    folders: st.folders, secret: st.secret, ids: new Set(Array.isArray(st.ids) ? st.ids : []), bound: Array.isArray(st.ids) && st.ids.length > 0,
    image: typeof st.image === 'string' ? st.image : '', ready: Promise.resolve(), sock: null, volumes: Array.isArray(st.volumes) ? st.volumes : [],
    overlays: Array.isArray(st.overlays) ? st.overlays : [], stopWatch: null, startedTime: Number(st.startedTime) || Date.now(), lastHeld: Date.now(),
    ending: false, isUp: true, made: Promise.resolve(), end: null, offsets: new Map(Object.entries(st.offsets ?? {}).map(([k, v]) => [k, Number(v) || 0])), stoppedFor: null, homePublic: null, admit: { clearedFrom: null },
    endBy: Number.isFinite(st.endBy) ? st.endBy : null, startedBy: typeof st.startedBy === 'string' ? st.startedBy : null,
    starts: startsFrom(st.starts),
    warn: { time: commandWarnedTime(ref), isSending: false, retry: 0 }, isLookingForNotice: false,
  }
  return r
}

function readopt(ref: string, st: Record<string, any>): Run | null {
  const h = host
  const r = fromState(ref, st)
  if (!r || !h) return null
  runs.set(ref, r)
  for (const id of r.ids) runBySession.set(id, r)
  r.lastHeld = Date.now() + 20_000 // a terminal gets time to be found again after a restart
  void openHookSocket({
    path: join(r.dir, 'h', 'run', 'hooks.sock'), secret: r.secret, firstId: null,
    knownElsewhere: (id) => !r.ids.has(id) && (h.knownSession(id) || isIsolated(id)),
    admit: (id, ev) => admitsFor(r, id, ev),
    newId: (id) => bind(r, id),
    facts: (id) => ({ cwd: r.cwd, transcriptPath: mirrorPathFor(r.cwd, id) }),
    handle: (ev, req, res) => {
      const id = typeof ev.session_id === 'string' ? ev.session_id : ''
      if (id) noteEvent(r.admit, id, ev, r.ids, Date.now())
      syncRun(r)
      return h.handleHook(ev, req, res)
    },
  }).then((s) => {
    r.sock = s
    for (const id of r.ids) s.ids.add(id)
  })
  r.stopWatch = startWatch({
    runDir: r.dir, writable: r.folders.filter((f) => f.writable).map((f) => f.path), limits: limitsFromEnv(),
    stop: (why) => {
      r.stoppedFor = why
      void run_(['kill', r.name], { timeoutMs: 30_000 })
    },
  })
  return r
}

// ── Rewind's copy of an isolated session ────────────────────────────────────────────────────────

/**
 * The SDK's fork of an isolated session, run against the server's mirror (a child process whose Claude Code folder is
 * the mirror), so the copy is written beside the original there and never in the owner's ~/.claude.
 */
export function forkIsolated(id: string, o: Record<string, unknown>): Promise<{ sessionId: string }> {
  const e = stickyOf(id)
  if (!e) return Promise.reject(new Error('not an isolated session'))
  const child = join(import.meta.dirname, 'fork-child.ts')
  return new Promise((resolve, reject) => {
    execFile(process.execPath, ['--no-warnings', child, id, JSON.stringify(o)], {
      env: { ...process.env, CLAUDE_CONFIG_DIR: MIRROR_DIR }, timeout: 120_000, maxBuffer: 4 * 1024 * 1024,
    }, (err, stdout) => {
      if (err) return reject(new Error('the isolated fork failed'))
      try {
        const r = JSON.parse(String(stdout).trim().split('\n').pop() ?? '')
        if (typeof r?.sessionId !== 'string' || !UUID.test(r.sessionId)) return reject(new Error('the isolated fork gave no session'))
        markSticky(r.sessionId, { ...e, madeTime: Date.now() })
        resolve(r)
      } catch {
        reject(new Error('the isolated fork gave no session'))
      }
    })
  })
}

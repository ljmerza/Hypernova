// What a phone may browse, list, view and download.
import * as fs from 'node:fs'
import * as fsp from 'node:fs/promises'
import * as path from 'node:path'
import type { IncomingMessage, ServerResponse } from 'node:http'
import type {
  Decision, FileInfo, FilesHost, FolderStanding, DirPage, PickerPage, PickerRow, DirItem, SendInfo, Setting, Standing,
} from './contract.ts'
import { holdsKeys, isReadablePlan, keyPlacePathsUnder } from './keep-back.ts'
import { dispositionHeader, readRangeHeader } from './headers.ts'

export const VIEWER_LIMIT = 20 * 1024 * 1024
export const DOWNLOAD_LIMIT = 500 * 1024 * 1024
export const ROW_LIMIT = 2000

const MEMO_MS = 10_000
const CACHE_ENTRIES = 2000
const BATCH = 64
const SNIFF_BYTES = 8192
const MAX_LEVELS = 64

export class FileRefusal extends Error {
  status: number
  code: string
  extra?: Record<string, unknown>
  constructor(status: number, code: string, message: string, extra?: Record<string, unknown>) {
    super(message)
    this.name = 'FileRefusal'
    this.status = status
    this.code = code
    if (extra !== undefined) this.extra = extra
  }
}

const MIB = 1024 * 1024

/** A byte count in words. */
export function bytesInWords(n: number): string {
  if (n >= MIB) return `${Math.round(n / MIB)} MB`
  return `${Math.max(1, Math.round(n / 1024))} KB`
}

/** Plain path check: [p] equals [folder] or starts with it followed by the separator. */
export function inside(p: string, folder: string): boolean {
  if (p === folder) return true
  const prefix = folder.endsWith(path.sep) ? folder : folder + path.sep
  return p.startsWith(prefix)
}

function errCode(err: unknown): string | undefined {
  if (err && typeof err === 'object' && 'code' in err && typeof (err as { code: unknown }).code === 'string') {
    return (err as { code: string }).code
  }
  return undefined
}

/** A disk call's error as a refusal. Never carries the system's own text or a path. */
export function diskFailure(err: unknown, what: 'folder' | 'file', machine: string, onMac: boolean): FileRefusal {
  const code = errCode(err)
  switch (code) {
    case 'ENOENT':
    case 'ELOOP':
      return new FileRefusal(404, 'nothing_there', `That ${what} isn’t on the ${machine} any more.`)
    case 'ENOTDIR':
      return new FileRefusal(400, 'file_not_folder', 'That’s a file, not a folder.')
    case 'EISDIR':
      return new FileRefusal(400, 'folder_not_file', 'That’s a folder, not a file.')
    case 'EPERM':
      if (onMac) {
        return new FileRefusal(
          403,
          'computer_privacy',
          `macOS doesn’t let Hypernova open this ${what}. Allow it on the Mac: System Settings → Privacy & Security → Files and Folders (or Full Disk Access) → node.`,
        )
      }
      return new FileRefusal(403, 'opening_refused', `Hypernova isn’t allowed to open this ${what} on this computer.`)
    case 'EACCES':
      return new FileRefusal(403, 'opening_refused', `Hypernova isn’t allowed to open this ${what} on this computer.`)
    default:
      return new FileRefusal(500, 'failure_inside', `Couldn’t open that ${what}.`)
  }
}

const collator = new Intl.Collator(undefined, { numeric: false })

type Memo<T> = { value: T; at: number }

export function openFiles(host: FilesHost) {
  const machine = host.machine

  // ---- clock-bound caches; nothing here outlives this object ----

  function fresh(at: number): boolean {
    const age = host.now() - at
    return age >= 0 && age <= MEMO_MS
  }

  const rootCache = new Map<string, Memo<string>>()
  const standingCache = new Map<string, Memo<FolderStanding>>()
  let keyPlaceCache: Memo<string[]> | null = null

  function remember<T>(map: Map<string, Memo<T>>, key: string, value: T): T {
    if (map.size >= CACHE_ENTRIES) map.clear()
    map.set(key, { value, at: host.now() })
    return value
  }

  // ---- disk failures ----

  function diskRefusal(err: unknown, what: 'folder' | 'file'): FileRefusal {
    return diskFailure(err, what, machine, host.onMac)
  }

  function outsideRefusal(withSetting: boolean, message?: string): FileRefusal {
    // Keys by the table's `Error` rows; the setting is named by its wire word (`Error.preference` value row).
    const extra: Record<string, unknown> = { workspacesBase: host.projectsFolder() }
    if (withSetting) extra.preference = 'openBeyondWorkspaces'
    return new FileRefusal(
      403,
      'beyond_workspaces',
      message ??
        'That’s outside the folders the phone can open: your projects folder, and with Browse outside projects on, your sessions’ own folders.',
      extra,
    )
  }

  function lockedRefusal(): FileRefusal {
    return new FileRefusal(403, 'folder_shut', `Keys, passwords and private data live there, so it stays on the ${machine}.`)
  }

  function refusalFor(d: Decision): FileRefusal | null {
    if (d.allowed) return null
    return d.code === 'folder_shut' ? lockedRefusal() : outsideRefusal(d.settingWouldOpen)
  }

  // ---- real paths ----

  /** The stand-in for what a path really is. */
  function realPath(p: string): string {
    const abs = path.resolve(p)
    let current = abs
    const rest: string[] = []
    for (let level = 0; level <= MAX_LEVELS; level++) {
      try {
        const real = fs.realpathSync.native(current)
        return rest.length ? path.join(real, ...rest.reverse()) : real
      } catch {
        // go up one folder
      }
      const parent = path.dirname(current)
      if (parent === current) break
      rest.push(path.basename(current))
      current = parent
    }
    return abs
  }

  const MAC_ASKS = ['Desktop', 'Documents', 'Downloads', 'Pictures', 'Movies', 'Music', 'Library/Mobile Documents', 'Library/CloudStorage']

  function macWouldAsk(p: string): boolean {
    if (!host.onMac) return false
    const r = path.resolve(p)
    const home = path.resolve(host.home)
    if (inside(r, path.join(path.sep, 'Volumes'))) return true
    return MAC_ASKS.some(place => inside(r, path.join(home, ...place.split('/'))))
  }

  /** A root's real path, remembered for a while. A place the Mac asks about is used as written. */
  function rootReal(p: string): string {
    if (macWouldAsk(p)) return path.resolve(p)
    const hit = rootCache.get(p)
    if (hit && fresh(hit.at)) return hit.value
    return remember(rootCache, p, realPath(p))
  }

  function homeReal(): string {
    return rootReal(host.home)
  }

  function tooWideToOffer(real: string): boolean {
    if (inside(homeReal(), real)) return true
    for (const dir of [host.stateDir, host.agentDir]) {
      const dr = rootReal(dir)
      if (inside(dr, real) || inside(real, dr)) return true
    }
    return false
  }

  function keyPlaces(): string[] {
    if (keyPlaceCache && fresh(keyPlaceCache.at)) return keyPlaceCache.value
    const all = new Set<string>()
    const add = (p: string) => {
      all.add(path.resolve(p).toLowerCase())
      all.add(rootReal(p).toLowerCase())
    }
    const homes = new Set([path.resolve(host.home), homeReal()])
    for (const h of homes) for (const place of keyPlacePathsUnder(h)) add(place)
    add(host.stateDir)
    add(host.agentDir)
    const value = [...all]
    keyPlaceCache = { value, at: host.now() }
    return value
  }

  function isKeyPlace(real: string): boolean {
    const lower = real.toLowerCase()
    return keyPlaces().some(place => inside(lower, place))
  }

  function projectsReal(): string | null {
    const configured = host.projectsFolder()
    if (!configured) return null
    const real = rootReal(configured)
    return tooWideToOffer(real) ? null : real
  }

  function standing(real: string): Standing {
    if (isKeyPlace(real)) return 'none'
    const projects = projectsReal()
    if (projects !== null && inside(real, projects)) return 'projects'
    if (inside(real, homeReal()) || inside(real, path.resolve(host.home))) return 'home'
    return 'none'
  }

  function browseRoots(outside: boolean = host.browseOutside()): string[] {
    const roots = new Set<string>()
    const projects = projectsReal()
    if (projects !== null) roots.add(projects)
    if (outside) {
      for (const s of host.sessions()) {
        if (!s.workFolder) continue
        const real = rootReal(s.workFolder)
        if (standing(real) === 'home') roots.add(real)
      }
    }
    return [...roots]
  }

  function decide(p: string): Decision {
    if (!p) return { allowed: false, code: 'beyond_workspaces', settingWouldOpen: false }
    const full = realPath(p)
    if (isKeyPlace(full)) return { allowed: false, code: 'folder_shut', settingWouldOpen: false }
    if (browseRoots().some(root => inside(full, root))) return { allowed: true, real: full }
    const settingWouldOpen = !host.browseOutside() && browseRoots(true).some(root => inside(full, root))
    return { allowed: false, code: 'beyond_workspaces', settingWouldOpen }
  }

  function openable(p: string): string | null {
    const d = decide(p)
    return d.allowed ? d.real : null
  }

  // ---- the setting ----

  function folderStanding(cwd: string): FolderStanding {
    const hit = standingCache.get(cwd)
    if (hit && fresh(hit.at)) return hit.value
    return remember(standingCache, cwd, judgeFolder(cwd))
  }

  function judgeFolder(cwd: string): FolderStanding {
    const none = { canOpenFolder: false, beyondWorkspaces: false }
    if (!cwd) return none
    try {
      let real: string
      if (macWouldAsk(cwd)) {
        real = path.resolve(cwd)
      } else {
        real = fs.realpathSync.native(cwd)
        if (!fs.statSync(real).isDirectory()) return none
      }
      const where = standing(real)
      return {
        canOpenFolder: where === 'projects' || (where === 'home' && host.browseOutside()),
        beyondWorkspaces: where === 'home',
      }
    } catch {
      return none
    }
  }

  function outsideOn(): boolean {
    return host.browseOutside()
  }

  function settingNow(): Setting {
    return { openBeyondWorkspaces: host.browseOutside() }
  }

  function setOutside(on: boolean): boolean {
    if (host.browseOutside() === on) return on
    const sessions = host.sessions()
    const before = sessions.map(s => folderStanding(s.workFolder).canOpenFolder)
    host.saveOutsideSetting(on)
    standingCache.clear()
    host.log('browse outside projects:', on ? 'on' : 'off')
    host.broadcast({ topic: 'browsing.changed', browsing: settingNow() })
    sessions.forEach((s, i) => {
      if (folderStanding(s.workFolder).canOpenFolder !== before[i]) {
        host.broadcast({ topic: 'chat.changed', chat: host.sessionView(s) })
      }
    })
    return on
  }

  async function folderReadable(full: string, ms = 3000): Promise<{ code: string; message: string } | null> {
    let timer: NodeJS.Timeout | undefined
    const timedOut = Symbol('timeout')
    const read = fsp.readdir(full).then(() => null, (err: unknown) => ({ err }))
    const waited = new Promise<typeof timedOut>(resolve => {
      timer = setTimeout(() => resolve(timedOut), ms)
    })
    let outcome: null | { err: unknown } | typeof timedOut
    try {
      outcome = await Promise.race([read, waited])
    } finally {
      clearTimeout(timer)
    }
    if (outcome === timedOut) {
      return { code: 'computer_privacy', message: 'The Mac is asking whether Hypernova may open that folder. Allow it on the Mac, then try again.' }
    }
    if (outcome === null) return null
    const code = errCode(outcome.err)
    if (code === 'ENOENT' || code === 'ENOTDIR') return null
    const refusal = diskRefusal(outcome.err, 'folder')
    return { code: refusal.code, message: refusal.message }
  }

  // ---- reading a little ----

  /** The type by a file's first bytes; null on any failure. Never opens anything that could block. */
  async function typeByFirstBytes(p: string): Promise<string | null> {
    let handle: fsp.FileHandle | undefined
    try {
      handle = await fsp.open(p, fs.constants.O_RDONLY | fs.constants.O_NONBLOCK)
      const buf = Buffer.alloc(SNIFF_BYTES)
      const { bytesRead } = await handle.read(buf, 0, SNIFF_BYTES, 0)
      return host.typeByContent(buf.subarray(0, bytesRead))
    } catch {
      return null
    } finally {
      await handle?.close().catch(() => {})
    }
  }

  async function inBatches<T, R>(items: readonly T[], work: (item: T) => Promise<R>): Promise<R[]> {
    const out: R[] = []
    for (let i = 0; i < items.length; i += BATCH) {
      out.push(...(await Promise.all(items.slice(i, i + BATCH).map(work))))
    }
    return out
  }

  // ---- listings ----

  async function folderPage(p: string): Promise<DirPage> {
    const d = decide(p)
    const refusal = refusalFor(d)
    if (refusal || !d.allowed) throw refusal
    const full = d.real
    if (holdsKeys(path.join(full, '_'))) throw new FileRefusal(403, 'private_file', `Folders with keys stay on the ${machine}.`)
    let entries: fs.Dirent[]
    try {
      entries = await fsp.readdir(full, { withFileTypes: true })
    } catch (err) {
      throw diskRefusal(err, 'folder')
    }
    entries = entries.filter(e => e.name !== '.DS_Store')
    const total = entries.length
    entries.sort((a, b) => {
      const ad = a.isDirectory(), bd = b.isDirectory()
      if (ad !== bd) return ad ? -1 : 1
      return collator.compare(a.name, b.name)
    })
    const kept = entries.slice(0, ROW_LIMIT)
    const rows = await inBatches(kept, entry => buildRow(full, entry))
    rows.sort((a, b) => {
      if (a.category !== b.category) return a.category === 'directory' ? -1 : 1
      return collator.compare(a.handle, b.handle)
    })
    return { location: full, listing: rows, cutShort: kept.length < total, count: total }
  }

  async function buildRow(folder: string, entry: fs.Dirent): Promise<DirItem> {
    const name = entry.name
    const p = path.join(folder, name)
    let size = 0
    let mtime = 0
    let isDir = entry.isDirectory()
    try {
      const st = await fsp.stat(p)
      size = st.size
      mtime = st.mtimeMs
      isDir = st.isDirectory()
    } catch {
      // a broken link, or gone: the defaults stand
    }
    const category: DirItem['category'] = isDir ? 'directory' : 'document'
    let mime: string | null = null
    if (!isDir) {
      mime = host.typeByName(p)
      if (mime === null && host.needsContent(p) && size > 0) mime = await typeByFirstBytes(p)
    }
    const keys = (x: string) => (isDir ? holdsKeys(path.join(x, '_')) : holdsKeys(x))
    let locked: DirItem['guardedBy']
    let decided: Decision | null = null
    let real = p
    if (entry.isSymbolicLink()) {
      decided = decide(p)
      if (decided.allowed) real = decided.real
    }
    if (decided && !decided.allowed && decided.code === 'beyond_workspaces') {
      locked = 'beyond'
    } else if ((decided && !decided.allowed) || isKeyPlace(real) || keys(p) || keys(real)) {
      locked = isDir ? 'directory' : 'private'
    }
    const row: DirItem = { handle: name, location: p, category, byteCount: size, modifiedTime: mtime, mediaType: mime }
    if (locked) row.guardedBy = locked
    return row
  }

  async function pickerPage(p: string | null, hidden = false): Promise<PickerPage> {
    let asked: string
    if (p === null || p === '' || p === '~') asked = host.home
    else if (p.startsWith('~/')) asked = path.join(host.home, p.slice(2))
    else asked = p
    if (!path.isAbsolute(asked)) throw new FileRefusal(400, 'location_wrong', 'Type a full path, starting with / or ~.')

    let real: string
    try {
      real = fs.realpathSync.native(asked)
      if (!fs.statSync(real).isDirectory()) throw new FileRefusal(400, 'file_not_folder', 'That’s a file, not a folder.')
    } catch (err) {
      if (err instanceof FileRefusal) throw err
      if (errCode(err) === 'ENOENT') throw new FileRefusal(404, 'nothing_there', 'There’s no folder there.')
      throw diskRefusal(err, 'folder')
    }

    const barred = (x: string) => isKeyPlace(x) || holdsKeys(path.join(x, '_'))
    if (barred(real)) throw lockedRefusal()
    if (standing(real) !== 'projects' && !host.browseOutside()) {
      throw outsideRefusal(true, 'Folders outside your projects folder show once Browse outside projects is on in Settings.')
    }

    let entries: fs.Dirent[]
    try {
      entries = await fsp.readdir(real, { withFileTypes: true })
    } catch (err) {
      throw diskRefusal(err, 'folder')
    }
    entries = entries.filter(e => (e.isDirectory() || e.isSymbolicLink()) && (hidden || !e.name.startsWith('.')))

    const found = await inBatches(entries, async (entry): Promise<PickerRow | null> => {
      const own = path.join(real, entry.name)
      let target = own
      if (entry.isSymbolicLink()) {
        try {
          if (!(await fsp.stat(own)).isDirectory()) return null
        } catch {
          return null
        }
        target = realPath(own)
      }
      if (barred(own) || barred(target)) return null
      return { handle: entry.name, location: own }
    })
    const rows = found.filter((r): r is PickerRow => r !== null)
    rows.sort((a, b) => collator.compare(a.handle, b.handle))
    const parent = path.dirname(real)
    return {
      location: real,
      spawnedBy: parent === real ? null : parent,
      userDir: homeReal(),
      directories: rows.slice(0, ROW_LIMIT),
      cutShort: rows.length > ROW_LIMIT,
      count: rows.length,
    }
  }

  // ---- one file ----

  function tooLarge(size: number, limit: number, max: number | null, viewOnly: boolean): FileRefusal {
    const verb = max === DOWNLOAD_LIMIT ? 'downloads' : 'opens'
    const extra: Record<string, unknown> = { byteCount: size, upper: limit }
    if (viewOnly) extra.viewOnly = true
    return new FileRefusal(
      413,
      'oversized',
      `That file is ${bytesInWords(size)}; the phone ${verb} files up to ${bytesInWords(limit)}.`,
      extra,
    )
  }

  /**
   * Whether [real] sits where a session keeps its own pictures: `<agent folder>/jobs/<id>/tmp/<at least one more part>`,
   * the agent folder's real path read fresh, the folders' own case exactly.
   */
  function inSessionTmp(real: string, agentReal: string): boolean {
    const prefix = (agentReal.endsWith(path.sep) ? agentReal : agentReal + path.sep) + 'jobs' + path.sep
    if (!real.startsWith(prefix)) return false
    const parts = real.slice(prefix.length).split(path.sep)
    if (parts.length < 3) return false
    const [id, tmp, ...rest] = parts
    if (!id || tmp !== 'tmp') return false
    return rest.length > 0 && rest.every(part => part !== '' && part !== '.' && part !== '..')
  }

  const PICTURE_NAME = /^.+\.(png|jpe?g|gif|webp)$/is

  /**
   * A file's first [n] bytes (fewer if it is shorter), or null on any failure. Opens read-only, never following a link,
   * never blocking, and always closes. The bytes are only ever looked at here, never passed on.
   */
  async function firstBytesOf(real: string, n: number): Promise<Buffer | null> {
    let handle: fsp.FileHandle | undefined
    try {
      handle = await fsp.open(real, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW | fs.constants.O_NONBLOCK)
      const buf = Buffer.alloc(n)
      const { bytesRead } = await handle.read(buf, 0, n, 0)
      return buf.subarray(0, bytesRead)
    } catch {
      return null
    } finally {
      await handle?.close().catch(() => {})
    }
  }

  /** The picture type its first bytes say, or null. */
  async function pictureType(real: string): Promise<string | null> {
    const b = await firstBytesOf(real, 12)
    if (b === null) return null
    const starts = (bytes: number[] | string, at = 0) => {
      const want = typeof bytes === 'string' ? Buffer.from(bytes, 'latin1') : Buffer.from(bytes)
      return b.length >= at + want.length && b.subarray(at, at + want.length).equals(want)
    }
    if (starts([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) return 'image/png'
    if (starts([0xff, 0xd8, 0xff])) return 'image/jpeg'
    if (starts('GIF87a') || starts('GIF89a')) return 'image/gif'
    if (starts('RIFF') && starts('WEBP', 8)) return 'image/webp'
    return null
  }

  /** Whether a content type (its parameters ignored) is one a session's text file may have. */
  function isTextType(type: string | null): boolean {
    if (type === null) return false
    const bare = type.split(';')[0]!.trim().toLowerCase()
    if (bare === 'application/json' || bare === 'application/xml') return true
    return /^text\/[^/\s]+$/.test(bare) && bare !== 'text/html'
  }

  /**
   * The type of a session's text file, as the host gives it (parameters and all), or null when it isn't one: the type
   * by name, or by first bytes when the host says the name needs them, must be text; and its first bytes must hold no
   * NUL and be readable.
   */
  async function textType(real: string): Promise<string | null> {
    let type = host.typeByName(real)
    if (type === null && !host.needsContent(real)) return null
    if (type !== null && !isTextType(type)) return null
    const bytes = await firstBytesOf(real, SNIFF_BYTES)
    if (bytes === null) return null
    if (type === null) {
      try {
        type = host.typeByContent(bytes)
      } catch {
        return null
      }
    }
    if (!isTextType(type)) return null
    if (bytes.includes(0)) return null
    return type
  }

  /**
   * A session's own picture or text file, for viewing only; null when [p] is neither (then the ordinary rule judges
   * it). A picture is tried first, then a text file.
   */
  async function sessionOwnFile(p: string): Promise<FileInfo | null> {
    const real = realPath(p)
    // Fresh every time, as for plans: never remembered.
    const agentReal = realPath(host.agentDir)
    if (!inSessionTmp(real, agentReal)) return null
    if (holdsKeys(real)) return null
    let st: fs.Stats
    try {
      st = fs.lstatSync(real)
    } catch (err) {
      throw diskRefusal(err, 'file')
    }
    if (!st.isFile()) return null
    let contentType: string | null = null
    if (PICTURE_NAME.test(path.basename(real))) contentType = await pictureType(real)
    if (contentType === null) contentType = await textType(real)
    if (contentType === null) return null
    if (st.size > VIEWER_LIMIT) throw tooLarge(st.size, VIEWER_LIMIT, null, true)
    return { real, size: st.size, modified: st.mtimeMs, contentType, ownAttachment: false, viewOnly: true }
  }

  async function findFile(asked: string, max: number | null): Promise<FileInfo> {
    // `~/` is the home folder joined to the rest, before anything else. `~` alone and `~someone/x` stay as written.
    const p = asked.startsWith('~/') ? path.join(host.home, asked.slice(2)) : asked
    const attached = p ? host.attachmentFile(p) : null
    if (attached === null && p) {
      const dir = host.attachmentsDir
      const prefix = dir.endsWith(path.sep) ? dir : dir + path.sep
      if (path.resolve(p).startsWith(prefix)) {
        throw new FileRefusal(404, 'upload_missing', `This attachment is no longer on the ${machine} (they’re kept for 30 days).`)
      }
    }

    let plan: string | null = null
    if (attached === null && max === null && p) {
      const real = realPath(p)
      // Fresh every time: a plan's folders are never remembered.
      const folders = [realPath(path.join(host.home, '.codex')), realPath(host.agentDir)]
      if (isReadablePlan(real, folders)) {
        try {
          if (fs.lstatSync(real).isFile()) plan = real
        } catch {
          plan = real // gone: stat below says so
        }
      }
    }

    if (attached === null && max === null && plan === null && p) {
      const own = await sessionOwnFile(p)
      if (own !== null) return own
    }

    let full: string
    if (attached !== null) full = attached
    else if (plan !== null) full = plan
    else {
      const d = decide(p)
      const refusal = refusalFor(d)
      if (refusal || !d.allowed) throw refusal
      full = d.real
    }

    let st: fs.Stats
    try {
      st = await fsp.stat(full)
    } catch (err) {
      throw diskRefusal(err, 'file')
    }
    if (st.isDirectory()) throw new FileRefusal(400, 'folder_not_file', 'That’s a folder, not a file.')
    if (attached === null && holdsKeys(full)) {
      throw new FileRefusal(403, 'private_file', `Files with keys and passwords stay on the ${machine}.`)
    }

    const limit = max ?? (attached !== null ? host.attachmentLimit : VIEWER_LIMIT)
    if (st.size > limit) throw tooLarge(st.size, limit, max, plan !== null)

    let contentType = host.typeByName(full)
    if (contentType === null && host.needsContent(full)) contentType = await typeByFirstBytes(full)
    return {
      real: full,
      size: st.size,
      modified: st.mtimeMs,
      contentType: contentType ?? 'application/octet-stream',
      ownAttachment: attached !== null,
      viewOnly: plan !== null,
    }
  }

  async function sendFile(
    req: IncomingMessage,
    res: ServerResponse,
    info: SendInfo,
    download: boolean,
    name: string = path.basename(info.real),
  ): Promise<void> {
    let flags = fs.constants.O_RDONLY | fs.constants.O_NONBLOCK
    if (info.ownAttachment === false) flags |= fs.constants.O_NOFOLLOW
    let handle: fsp.FileHandle
    try {
      handle = await fsp.open(info.real, flags)
    } catch (err) {
      throw diskRefusal(err, 'file')
    }

    const size = info.size
    const etag = `"${size.toString(16)}-${Math.floor(info.modified).toString(16)}"`
    const lastModified = new Date(info.modified).toUTCString()
    const ifRange = req.headers['if-range']
    // An empty If-Range is the same as none.
    const rangeAllowed = ifRange === undefined || ifRange === '' || ifRange === etag || ifRange === lastModified
    const range = rangeAllowed ? readRangeHeader(req.headers.range, size) : null

    if (range === 'bad') {
      await handle.close().catch(() => {})
      res.writeHead(416, { 'content-range': `bytes */${size}`, 'cache-control': 'no-store' })
      res.end()
      return
    }

    const start = range ? range.start : 0
    const end = range ? range.end : size - 1
    const length = size === 0 ? 0 : end - start + 1

    const headers: Record<string, string | number> = {
      'content-type': info.contentType,
      'cache-control': 'no-store',
      'accept-ranges': 'bytes',
      etag,
      'last-modified': lastModified,
      'content-disposition': dispositionHeader(name, download ? 'attachment' : 'inline'),
    }
    if (info.viewOnly) headers['watch-only'] = '1'
    if (range) headers['content-range'] = `bytes ${start}-${end}/${size}`
    headers['content-length'] = length
    res.writeHead(range ? 206 : 200, headers)

    if (req.method === 'HEAD' || length === 0) {
      await handle.close().catch(() => {})
      res.end()
      return
    }

    await new Promise<void>(resolve => {
      const stream = handle.createReadStream({ start, end, autoClose: true })
      let settled = false
      const done = () => {
        if (!settled) {
          settled = true
          resolve()
        }
      }
      stream.on('error', (err: Error) => {
        host.log('file send failed', info.real, err.message)
        res.destroy()
        done()
      })
      res.on('close', () => {
        stream.destroy()
        done()
      })
      stream.pipe(res)
    })
  }

  // ---- first run ----

  function pickProjectsFolder(): string {
    const current = host.projectsFolder()
    if (current && (macWouldAsk(current) || fs.existsSync(current))) return current
    const fallback = path.join(host.home, 'Projects')
    if (current && current !== fallback) return current

    const names = ['Developer', 'Programming', 'Projects', 'code', 'Code', 'src', 'dev', 'repos', 'GitHub', 'git', 'workspace']
    if (!host.onMac) names.push('Documents/GitHub')
    let best: { dir: string; count: number } | null = null
    for (const name of names) {
      const dir = path.join(host.home, ...name.split('/'))
      let entries: fs.Dirent[]
      try {
        entries = fs.readdirSync(dir, { withFileTypes: true })
      } catch {
        continue
      }
      let count = 0
      for (const e of entries) {
        if (!e.isDirectory()) continue
        // Following links, as the disk says: a folder, a file, or a link that leads somewhere.
        if (fs.existsSync(path.join(dir, e.name, '.git'))) count++
      }
      if (count > 0 && (best === null || count > best.count)) best = { dir, count }
    }

    let pick: string
    if (best) pick = best.dir
    else {
      try {
        fs.mkdirSync(fallback, { recursive: true })
      } catch {
        // ignored: the pick stands
      }
      pick = fallback
    }
    if (pick !== current) host.setProjectsFolder(pick)
    host.log('projects folder:', pick, best ? `(${best.count} repositories)` : '(made)')
    return pick
  }

  return {
    realPath,
    macWouldAsk,
    tooWideToOffer,
    isKeyPlace,
    standing,
    browseRoots,
    decide,
    openable,
    folderStanding,
    outsideOn,
    settingNow,
    setOutside,
    folderReadable,
    folderPage,
    pickerPage,
    findFile,
    sendFile,
    pickProjectsFolder,
  }
}

export type Files = ReturnType<typeof openFiles>

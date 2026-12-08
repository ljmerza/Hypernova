// Which folders an isolated session may have (docs/PROTOCOL.md, "Isolated sessions", "Folders"). The project folder
// is writable; extra folders are read-only unless asked. Each is checked by its real path, a link anywhere in the
// path is refused rather than followed, and the real path is what reaches Docker.
import { lstatSync, readdirSync, readFileSync, realpathSync, statSync } from 'node:fs'
import { isAbsolute, join, resolve } from 'node:path'
import { holdsKeys, keyPlacePathsUnder } from '../files/keep-back.ts'

export type FolderContext = {
  home: string
  claudeDir: string
  supportDir: string
  logsDir: string
  installDir: string
  /** The server's PATH, split. */
  pathDirs: string[]
  /** The folder the image was built from, when known. */
  imageSource: string | null
  /** The owner's own list (`isolatedRefusedFolders`). */
  extraRefused: string[]
  /** Every writable folder of the other running isolated sessions. */
  othersWritable: string[]
  /** /proc/self/mountinfo's text ('' when not known). */
  mountinfo: string
}

export type FolderVerdict = { ok: true; real: string } | { ok: false; reason: string }

/** Folders no session gets, nor anything in them. */
const SYSTEM = ['/bin', '/boot', '/dev', '/etc', '/lib', '/lib32', '/lib64', '/libx32', '/opt', '/proc', '/root', '/run', '/sbin', '/snap', '/srv', '/sys', '/usr', '/var']
/** Folders refused themselves, whose sub-folders are fine. */
const SYSTEM_EXACT = ['/tmp', '/var/tmp', '/home', '/media', '/mnt']
/** File systems that aren't this machine's own disks, or that join several. */
const REMOTE_FS = /^(nfs|nfs4|cifs|smb3|smbfs|9p|fuse\.mergerfs|fuse\.sshfs|fuse\.rclone|afs|ceph|glusterfs|fuse\.glusterfs)$/
const COMPOSE_FILE = /^(docker-)?compose([.-][A-Za-z0-9_.-]*)?\.ya?ml$/
/**
 * The names that mark a home folder's keys when seen inside a folder (a copy of a home, a folder holding homes). Only
 * the ones a project never has of its own: a project's own `.claude`, `.docker`, `.codex` or `.wrangler` is normal.
 */
const KEY_NAMES = new Set(['.ssh', '.gnupg', '.aws', '.kube', '.password-store', '.vault-token', '.claude.json', '.netrc'])

export const inside = (a: string, b: string): boolean => a === b || a.startsWith(b === '/' ? '/' : `${b}/`)
export const overlaps = (a: string, b: string): boolean => inside(a, b) || inside(b, a)

/** Checks [path] for an isolated session, writable or read-only; the verdict carries the real path. */
export function checkFolder(path: string, writable: boolean, ctx: FolderContext): FolderVerdict {
  const no = (reason: string): FolderVerdict => ({ ok: false, reason })
  if (typeof path !== 'string' || path.length === 0 || path.length > 4096) return no('bad_path')
  if (!isAbsolute(path)) return no('not_absolute')
  // Docker's --mount splits on commas; control characters have no place in a folder we hand it.
  if (/[,\u0000-\u001f\u007f]/.test(path)) return no('bad_path')
  const asked = resolve(path)
  let real: string
  try {
    real = realpathSync(asked)
  } catch {
    return no('missing')
  }
  if (real !== asked) return no('link_in_path')
  try {
    if (!statSync(real).isDirectory()) return no('not_folder')
  } catch {
    return no('missing')
  }

  if (real === '/') return no('root')
  if (inside(ctx.home, real)) return no('home')
  if ([ctx.claudeDir, join(ctx.home, '.claude')].some((d) => overlaps(real, d))) return no('agent_folder')
  if ([ctx.supportDir, ctx.logsDir, ctx.installDir].some((d) => d && overlaps(real, d))) return no('server_folder')
  if (keyPlacePathsUnder(ctx.home).some((k) => overlaps(real, k)) || holdsKeys(real)) return no('key_place')
  if (SYSTEM.some((s) => inside(real, s)) || SYSTEM_EXACT.includes(real)) return no('system_folder')
  if (inStacks(real) || holdsBelow(real, 2, stacksHere)) return no('stacks_folder')
  if (holdsBelow(real, 2, keyHere)) return no('key_place')
  if (onRemoteFs(real, ctx.mountinfo)) return no('network_filesystem')
  if (ctx.extraRefused.some((d) => isAbsolute(d) && overlaps(real, d))) return no('refused_by_setting')
  if (ctx.othersWritable.some((d) => overlaps(real, d))) return no('other_session')

  if (writable) {
    if (overlaps(real, join(ctx.home, '.local', 'bin')) || ctx.pathDirs.some((d) => isAbsolute(d) && overlaps(real, resolve(d)))) return no('on_path')
    if (overlaps(real, join(ctx.home, '.local', 'share', 'claude'))) return no('agent_install')
    if (['systemd', 'autostart'].some((d) => overlaps(real, join(ctx.home, '.config', d)))) return no('runs_at_login')
    if (ctx.imageSource && overlaps(real, ctx.imageSource)) return no('image_source')
  }
  return { ok: true, real }
}

function names(dir: string): string[] {
  try {
    return readdirSync(dir)
  } catch {
    return []
  }
}

const isDir = (p: string): boolean => {
  try {
    return lstatSync(p).isDirectory()
  } catch {
    return false
  }
}

/** A compose stacks folder: compose files beside an env/ or volumes/ folder. */
function stacksHere(dir: string): boolean {
  const here = names(dir)
  return here.some((n) => COMPOSE_FILE.test(n)) && (here.includes('env') || here.includes('volumes')) && (isDir(join(dir, 'env')) || isDir(join(dir, 'volumes')))
}

function keyHere(dir: string): boolean {
  return names(dir).some((n) => KEY_NAMES.has(n))
}

/** [real] is a stacks folder's env/ or volumes/, or inside one. */
function inStacks(real: string): boolean {
  const parts = real.split('/')
  for (let i = parts.length - 1; i >= 1; i--) {
    const name = parts[i]
    if (name !== 'env' && name !== 'volumes') continue
    const parent = parts.slice(0, i).join('/') || '/'
    if (stacksHere(parent)) return true
  }
  return false
}

/** Whether [dir], or a real folder up to [depth] levels below it (links not followed), passes [test]. At most 4000 folders are looked at. */
function holdsBelow(dir: string, depth: number, test: (d: string) => boolean): boolean {
  let level = [dir]
  let seen = 0
  for (let d = 0; d <= depth && level.length > 0; d++) {
    const next: string[] = []
    for (const f of level) {
      if (++seen > 4000) return false
      if (test(f)) return true
      if (d < depth) for (const n of names(f)) if (n !== 'node_modules' && n !== '.git' && isDir(join(f, n))) next.push(join(f, n))
    }
    level = next
  }
  return false
}

const unescapeMount = (s: string): string => s.replace(/\\([0-7]{3})/g, (_m, o: string) => String.fromCharCode(parseInt(o, 8)))

/** The file system type of the mount [real] is on, from mountinfo; a remote or joined one is refused. */
function onRemoteFs(real: string, mountinfo: string): boolean {
  let best = ''
  let type = ''
  for (const line of mountinfo.split('\n')) {
    const parts = line.split(' ')
    const dash = parts.indexOf('-')
    if (parts.length < 5 || dash < 0) continue
    const point = unescapeMount(parts[4])
    if (inside(real, point) && point.length >= best.length) {
      best = point
      type = parts[dash + 1] ?? ''
    }
  }
  return REMOTE_FS.test(type)
}

/** The live context for this server. */
export function readMountinfo(): string {
  try {
    return readFileSync('/proc/self/mountinfo', 'utf8')
  } catch {
    return ''
  }
}

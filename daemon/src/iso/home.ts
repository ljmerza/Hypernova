// An isolated session's ~/.claude, as an allowlist (docs/SECURITY-MODEL.md, "Isolated sessions"): a fresh folder
// per start with copies of three small files (settings.json with our hooks and nothing secret), one overlay per
// allowed folder (so what the session changes stays in its layer), empty folders for what Claude Code writes,
// plugins/data masked, this project's memory copied in, and only this session's MCP servers. Nothing else of the
// owner's ~/.claude, and never ~/.claude.json, enters the container.
import { closeSync, constants, fstatSync, lstatSync, mkdirSync, openSync, readdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { readAt } from './guard.ts'

/** Folders of ~/.claude the session sees, each through its own overlay. */
export const ALLOW_DIRS = ['skills', 'plugins', 'agents', 'commands', 'hooks', 'lib', 'writing_style', 'output-styles', 'rules'] as const
/** Files of ~/.claude copied in. */
export const ALLOW_FILES = ['CLAUDE.md', 'settings.json', 'keybindings.json'] as const
/** Folders Claude Code writes to, made empty for each start. */
export const REC_DIRS = ['projects', 'sessions', 'todos', 'tasks', 'file-history', 'shell-snapshots', 'session-env', 'paste-cache', 'debug', 'plans',
  'backups', 'ide', 'telemetry', 'usage-data', 'cache', 'state', 'statsig'] as const

/** The port the in-container forwarder listens on. */
export const FWD_PORT = 47322
const CONFIG_MAX = 4 * 1024 * 1024
const CLAUDE_JSON_MAX = 64 * 1024 * 1024
const MEMORY_MAX = 16 * 1024 * 1024

/** Hook events sent over the socket, with Claude Code's timeouts (seconds). */
const HTTP_EVENTS: Record<string, number> = {
  PermissionRequest: 660, PreToolUse: 10, PostToolUse: 10, PostToolUseFailure: 10, UserPromptSubmit: 10, Stop: 10, Notification: 10,
  SessionEnd: 10, StopFailure: 10, SubagentStop: 10, PermissionDenied: 10, Interrupt: 10,
}
const TOOL_EVENTS = new Set(['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'PermissionDenied'])
/** Settings keys that run a helper to make a credential, or carry one. */
const HELPER_KEYS = ['apiKeyHelper', 'awsAuthRefresh', 'awsCredentialExport', 'otelHeadersHelper', 'statusLine', 'disableAllHooks']
const SECRET_NAME = /TOKEN|KEY|SECRET|PASSWORD|PASSWD|AUTH|CREDENTIAL|COOKIE|SESSION/i

type Json = Record<string, unknown>
const isObj = (v: unknown): v is Json => typeof v === 'object' && v !== null && !Array.isArray(v)

/** A regular file's bytes (never through a link, never waiting on a fifo), at most [max]; null otherwise. */
export function readConfig(path: string, max = CONFIG_MAX): Buffer | null {
  let fd: number
  try {
    fd = openSync(path, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK)
  } catch {
    return null
  }
  try {
    const s = fstatSync(fd)
    if (!s.isFile() || s.size > max) return null
    return readAt(fd, 0, s.size)
  } catch {
    return null
  } finally {
    closeSync(fd)
  }
}

function readJson(path: string, max = CONFIG_MAX): Json {
  const b = readConfig(path, max)
  if (!b) return {}
  try {
    const v = JSON.parse(b.toString('utf8'))
    return isObj(v) ? v : {}
  } catch {
    return {}
  }
}

const loopbackHook = (h: unknown): boolean =>
  isObj(h) && typeof h.url === 'string' && /^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(:\d+)?\/hooks\//.test(h.url)

/** The owner's settings for an isolated session: the server's own hooks and the tap out, nothing that carries or makes a credential, our hooks in. */
export function sessionSettings(owner: Json, secret: string): Json {
  const out: Json = JSON.parse(JSON.stringify(owner))
  for (const k of HELPER_KEYS) delete out[k]
  if (isObj(out.env)) {
    const env: Json = {}
    for (const [k, v] of Object.entries(out.env)) if (!SECRET_NAME.test(k)) env[k] = v
    out.env = env
  }
  const hooks: Json = {}
  if (isObj(out.hooks)) {
    for (const [event, groups] of Object.entries(out.hooks)) {
      if (!Array.isArray(groups)) continue
      const kept = groups.flatMap((g) => {
        if (!isObj(g) || !Array.isArray(g.hooks)) return [g]
        const left = g.hooks.filter((h) => !loopbackHook(h))
        return left.length > 0 ? [{ ...g, hooks: left }] : []
      })
      if (kept.length > 0) hooks[event] = kept
    }
  }
  const url = `http://127.0.0.1:${FWD_PORT}/hooks/${secret}`
  for (const [event, timeout] of Object.entries(HTTP_EVENTS)) {
    const group: Json = { hooks: [{ type: 'http', url, timeout }] }
    if (TOOL_EVENTS.has(event)) group.matcher = '*'
    hooks[event] = [...((hooks[event] as unknown[]) ?? []), group]
  }
  // Claude Code calls no http hook at SessionStart, so that one is a command posting the same body.
  const command = `curl -s -m 10 -o /dev/null -X POST -H 'Content-Type: application/json' --data-binary @- ${url}`
  hooks.SessionStart = [...((hooks.SessionStart as unknown[]) ?? []), { hooks: [{ type: 'command', command, timeout: 10 }] }]
  out.hooks = hooks
  out.skipDangerousModePermissionPrompt = true
  return out
}

/** This session's MCP servers from the owner's config file: the user's and this folder's, nothing else. */
export function pickMcp(configFile: string, cwd: string): { user: Json; local: Json } {
  const c = readJson(configFile, CLAUDE_JSON_MAX)
  const user = isObj(c.mcpServers) ? c.mcpServers : {}
  const projects = isObj(c.projects) ? c.projects : {}
  const p = projects[cwd]
  const local = isObj(p) && isObj(p.mcpServers) ? p.mcpServers : {}
  return { user, local }
}

export type HomeMount = { kind: 'bind' | 'volume'; src: string; dst: string; readonly: boolean }
export type Overlay = { folder: string; lower: string; upper: string; work: string }
export type PreparedHome = { mounts: HomeMount[]; overlays: Overlay[] }

export type HomeOptions = {
  runDir: string
  claudeDir: string
  configFile: string
  home: string
  cwd: string
  slug: string
  secret: string
}

/** Makes the run's ~/.claude under [runDir] (which must not exist yet) and says what to mount where. */
export function prepareHome(o: HomeOptions): PreparedHome {
  mkdirSync(o.runDir, { mode: 0o700 }) // never -p: a run's folder is never reused
  const at = (...p: string[]): string => join(o.runDir, ...p)
  for (const d of ['claude', 'rec', 'up', 'wk', 'mask', 'cfg', 'run']) mkdirSync(at(d), { mode: 0o700 })
  const dst = join(o.home, '.claude')
  const mounts: HomeMount[] = [{ kind: 'bind', src: at('claude'), dst, readonly: false }]
  const overlays: Overlay[] = []

  for (const f of ALLOW_FILES) {
    if (f === 'settings.json') continue
    const src = join(o.claudeDir, f)
    const b = readConfig(src)
    if (b) writeFileSync(at('claude', f), b, { mode: 0o600 })
  }
  writeFileSync(at('claude', 'settings.json'), `${JSON.stringify(sessionSettings(readJson(join(o.claudeDir, 'settings.json')), o.secret), null, 2)}\n`, { mode: 0o600 })

  for (const d of ALLOW_DIRS) {
    const lower = join(o.claudeDir, d)
    if (!realDir(lower)) continue
    mkdirSync(at('claude', d), { mode: 0o700 })
    mkdirSync(at('up', d), { mode: 0o700 })
    mkdirSync(at('wk', d), { mode: 0o700 })
    overlays.push({ folder: d, lower, upper: at('up', d), work: at('wk', d) })
    if (d === 'plugins' && realDir(join(lower, 'data'))) {
      mounts.push({ kind: 'bind', src: at('mask'), dst: join(dst, 'plugins', 'data'), readonly: true })
    }
  }
  for (const d of REC_DIRS) {
    mkdirSync(at('rec', d), { mode: 0o700 })
    mkdirSync(at('claude', d), { mode: 0o700 })
    mounts.push({ kind: 'bind', src: at('rec', d), dst: join(dst, d), readonly: false })
  }

  const memory = join(o.claudeDir, 'projects', o.slug, 'memory')
  if (realDir(memory)) {
    mkdirSync(at('rec', 'projects', o.slug), { mode: 0o700 })
    copyTree(memory, at('rec', 'projects', o.slug, 'memory'), { left: MEMORY_MAX })
  }

  writeFileSync(at('cfg', 'mcp.json'), `${JSON.stringify(pickMcp(o.configFile, o.cwd))}\n`, { mode: 0o600 })
  mounts.push({ kind: 'bind', src: at('cfg', 'mcp.json'), dst: '/host-claude/mcp.json', readonly: true })
  mounts.push({ kind: 'bind', src: at('run'), dst: '/run/hn', readonly: true })
  return { mounts, overlays }
}

function realDir(p: string): boolean {
  try {
    return lstatSync(p).isDirectory()
  } catch {
    return false
  }
}

/** Copies regular files and real folders from [from] to [to]; links, fifos and devices are left out. */
function copyTree(from: string, to: string, budget: { left: number }): void {
  mkdirSync(to, { mode: 0o700 })
  let names: string[]
  try {
    names = readdirSync(from)
  } catch {
    return
  }
  for (const n of names) {
    const src = join(from, n)
    let s
    try {
      s = lstatSync(src)
    } catch {
      continue
    }
    if (s.isDirectory()) copyTree(src, join(to, n), budget)
    else if (s.isFile() && s.size <= budget.left) {
      const b = readConfig(src, budget.left)
      if (!b) continue
      budget.left -= b.length
      writeFileSync(join(to, n), b, { mode: 0o600 })
    }
  }
}

/** Seeds a run's transcripts folder from earlier ones (a resume, a fork or a rewind's copy). */
export function seedTranscripts(runDir: string, slug: string, files: { name: string; data: Buffer }[]): void {
  const dir = join(runDir, 'rec', 'projects', slug)
  mkdirSync(dir, { recursive: true, mode: 0o700 })
  for (const f of files) writeFileSync(join(dir, f.name), f.data, { mode: 0o600 })
}

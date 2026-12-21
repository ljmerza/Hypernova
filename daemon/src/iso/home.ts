// An isolated session's ~/.claude, as an allowlist (docs/SECURITY-MODEL.md, "Isolated sessions"): a fresh folder
// per start with copies of three small files (settings.json with our hooks and nothing secret), one overlay per
// allowed folder (so what the session changes stays in its layer), empty folders for what Claude Code writes,
// plugins/data masked, this project's memory copied in, and only this session's MCP servers. Nothing else of the
// owner's ~/.claude, and never ~/.claude.json, enters the container. No ask rule does either ([sessionSettings], [policyOf]):
// nothing asks in there, and the container is the limit.
import { closeSync, constants, fstatSync, lstatSync, mkdirSync, openSync, readdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { openRecordFile, readAt } from './guard.ts'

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
/** What turns the experimental Code Mode on, which asks before the first prompt (and is read only from the owner's settings and the environment). */
export const CODE_MODE = 'CLAUDE_CODE_EXPERIMENTAL_CODE_MODE'
const SECRET_NAME = /TOKEN|KEY|SECRET|PASSWORD|PASSWD|AUTH|CREDENTIAL|COOKIE|SESSION/i
/**
 * What the answers to Claude Code's known one-time notices leave in settings.json, put there unless the owner's own settings already say
 * (their own answer stands, copied as it is): nobody is there to answer in a run nobody watches, and a notice that waits stalls it
 * (src/iso/notice.ts is for the ones not known yet). Each is the answer that keeps what was.
 * - `autoCompactWindow`: 2.1.353's "Autocompact now defaults to 400k tokens", answered "Keep 1M": an explicit 1M, which the binary's own words say that
 *   Keep saves ("Autocompact set to 1M tokens for the models that were on auto"). Not run against a real Claude Code: notice.ts is there for when it still asks.
 */
export const SETTLED: Record<string, unknown> = { autoCompactWindow: 1_000_000 }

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
  return asJson(readConfig(path, max))
}

/** A file of the project's, which an earlier session could have written: read through the guard. */
function readProjectJson(cwd: string, name: string): Json {
  const f = openRecordFile(cwd, ['.claude'], name, undefined, CONFIG_MAX)
  if (!('fd' in f)) return {}
  try {
    return asJson(readAt(f.fd, 0, f.size))
  } catch {
    return {}
  } finally {
    closeSync(f.fd)
  }
}

function asJson(b: Buffer | null): Json {
  if (!b) return {}
  try {
    const v = JSON.parse(b.toString('utf8'))
    return isObj(v) ? v : {}
  } catch {
    return {}
  }
}

/** A hook of the server's own: the http ones by their address, and the command at a session's start (hooks/integration.ts) by its script. */
const loopbackHook = (h: unknown): boolean =>
  isObj(h) && ((typeof h.url === 'string' && /^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(:\d+)?\/hooks\//.test(h.url)) ||
    (typeof h.command === 'string' && h.command.includes('/bin/hypernova-session-start.sh')))

/**
 * The owner's settings for an isolated session: the server's own hooks and the tap out, nothing that carries or makes a
 * credential, no ask rule (it beats Bypass) and nothing that turns Code Mode on, our hooks in. Deny rules stay.
 */
export function sessionSettings(owner: Json, secret: string): Json {
  const out: Json = JSON.parse(JSON.stringify(owner))
  for (const k of HELPER_KEYS) delete out[k]
  if (isObj(out.env)) {
    const env: Json = {}
    for (const [k, v] of Object.entries(out.env)) if (!SECRET_NAME.test(k) && k !== CODE_MODE) env[k] = v
    out.env = env
  }
  if (isObj(out.permissions)) delete out.permissions.ask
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
  for (const [k, v] of Object.entries(SETTLED)) if (!(k in out)) out[k] = v
  return out
}

const PATH_RULE = /^(Read|Edit|Write|NotebookEdit|MultiEdit|Glob|Grep)\((.*)\)$/s
const denyOf = (settings: Json): string[] =>
  isObj(settings.permissions) && Array.isArray(settings.permissions.deny) ? settings.permissions.deny.filter((x): x is string => typeof x === 'string' && x.trim() !== '') : []

/**
 * Claude Code's managed settings for the session (/etc/claude-code, read-only there), so that no settings file's ask rule counts,
 * the project's own among them, with none of those files changed: permission rules are taken from here alone
 * (`allowManagedPermissionRulesOnly`), and here are the deny rules of them all. A path that begins with one `/` hangs on the
 * file it's written in, so it's written out whole. An exception (`Read(!x)`) carves out of the rules before it in its own file
 * only: where another file's path rules come first it's left out, so a "never" can only get wider by being put here.
 */
export function policyOf(s: { user: Json; project: Json; local: Json }, at: { claudeDir: string; cwd: string }): Json {
  const deny: string[] = []
  let hasPathsBefore = false
  for (const [settings, base] of [[s.user, at.claudeDir], [s.project, at.cwd], [s.local, at.cwd]] as const) {
    const rules = denyOf(settings).flatMap((rule) => {
      const [, tool, path] = PATH_RULE.exec(rule) ?? []
      if (tool === undefined) return [rule]
      if (path.startsWith('!')) return hasPathsBefore ? [] : [rule]
      return [/^\/(?!\/)/.test(path) ? `${tool}(/${base.replace(/[\\*?[\]]/g, '\\$&')}${path})` : rule]
    })
    if (rules.some((rule) => PATH_RULE.test(rule))) hasPathsBefore = true
    deny.push(...rules)
  }
  return { allowManagedPermissionRulesOnly: true, permissions: { deny } }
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
  const owner = readJson(join(o.claudeDir, 'settings.json'))
  writeFileSync(at('claude', 'settings.json'), `${JSON.stringify(sessionSettings(owner, o.secret), null, 2)}\n`, { mode: 0o600 })
  const policy = policyOf({ user: owner, project: readProjectJson(o.cwd, 'settings.json'), local: readProjectJson(o.cwd, 'settings.local.json') }, { claudeDir: dst, cwd: o.cwd })
  writeFileSync(at('cfg', 'managed-settings.json'), `${JSON.stringify(policy, null, 2)}\n`, { mode: 0o600 })
  mounts.push({ kind: 'bind', src: at('cfg', 'managed-settings.json'), dst: '/etc/claude-code/managed-settings.json', readonly: true })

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

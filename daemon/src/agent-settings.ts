// What the phone may see of Claude Code's and Codex's user-level settings (docs/PROTOCOL.md, "Agent
// settings"; docs/DECISIONS.md, "The agents' settings, viewed"). This file only reads; the one way a
// value changes is agent-settings-edit.ts, from its own shorter list.
//
// A strict allow-list. CLAUDE_SHOWN and CODEX_SHOWN are the only values that leave, each checked
// for its type and shape; the summaries are counts and names, the names checked too. Nothing else
// in these files is looked at, so `env`, hook and status line commands, `awsAuthRefresh`,
// marketplace sources, `autoMode.environment`, `skip*` keys and MCP commands, args and env can't
// leave: there's no path out for them, and test/agent-settings.test.ts plants a secret in each.
//
// A file's trouble is a state, never its text: a parse error can quote the file, so none is kept.
//
// The user-level file only. A project's own settings can override what's here, which `scope: "user"`
// says and the screen says in words.
//
// MCP servers aren't kept in that file, so `claude.mcp` also reads `mcpServers` from Claude Code's own
// `~/.claude.json` (user and local scope) and from each project's `.mcp.json` (project scope). That
// file holds the account's details, OAuth data and history, so the same rule holds harder: only the
// keys of those `mcpServers` tables are looked at, and each name is checked before it's sent.

import { constants as fsConstants, readFileSync, statSync } from 'node:fs'
import { open, realpath, stat } from 'node:fs/promises'
import { basename, dirname, isAbsolute, join, normalize, resolve } from 'node:path'
import { maskSecrets } from './normalize.ts'
import { OTHER, scanToml } from './toml-reader.ts'
import { CLAUDE_DIR, HOME } from './util.ts'

/** How a file went: it's there and read, not there (the agent's defaults), not parseable, or not readable. */
export type FileState = 'ok' | 'missing' | 'malformed' | 'unreadable'
/** The same, in the wire's words: what a phone is told about a file. */
export type FileCondition = 'fine' | 'absent' | 'malformed' | 'cannot_read'
export const conditionOf = (s: FileState): FileCondition => (s === 'ok' ? 'fine' : s === 'missing' ? 'absent' : s === 'unreadable' ? 'cannot_read' : 'malformed')

/** One shown key (the wire's names): not in the file, in it with a value of the known shape (applied), or in it with anything else (which stays here). */
export type ShownValue =
  | { field: string; condition: 'unset' }
  | { field: string; condition: 'unrecognised' }
  | { field: string; condition: 'applied'; setTo: string | boolean }

export type ClaudeSummary = {
  /** Null where the file has something other than a list. Claude Code's allow, ask and deny lists. */
  policies: { permitList: number | null; checkFirst: number | null; refuseList: number | null }
  extensions: { handle: string; engaged: boolean | null }[] | null
  mcpServers: string[] | null
  hookTriggers: string[] | null
  /** Names not sent, of all these lists: they don't look like a name, might be a secret, or are past the cap. */
  notShown: number
  /** The part of [notShown] that's hook events: the one list here a client still shows. */
  hiddenHooks: number
}
export type CodexSummary = { workspaces: number | null; mcpServers: string[] | null; notShown: number }

export type AgentSettings<S> = { condition: FileCondition; readings: ShownValue[]; gist: S | null }
/** One MCP server's name, and where it's set. [workspace]: the base name of the folder, never its path. */
export type McpName = { handle: string; reach: 'user' | 'local' | 'project'; workspace?: string }
/** Beside the file's state: Claude Code's MCP servers don't depend on settings.json being there. [condition] is `~/.claude.json`'s. */
export type ClaudeMcp = { condition: FileCondition; connectors: McpName[]; notShown: number; foldersNotRead: number }

/**
 * One server of a session's folder: only what's shown. [launcher] is a command's base name, [hostname] a host, either
 * left out when it doesn't pass the check; [startPoint] is a folder's base name when it isn't the session's own.
 */
export type SessionMcpServer = { handle: string; reach: 'local' | 'project'; connectVia: 'stdio' | 'http' | 'sse' | 'ws' | null; launcher?: string; hostname?: string; startPoint?: string }
export type SessionMcpReply = { condition: FileCondition; connectors: SessionMcpServer[]; everyWorkspace: number; notShown: number; foldersNotRead: number }

export type AgentSettingsReply = { reach: 'user'; claude: AgentSettings<ClaudeSummary> & { mcp: ClaudeMcp }; codex: AgentSettings<CodexSummary> }

/**
 * A shown key: its path in the file (dots go one table deeper) and what's accepted. [of]: one of
 * these words, from the agent's own schema (checked against Claude Code 2.1.316 and Codex 0.164.0).
 * 'id': free text in a model id's shape. What may be set is a list of its own: agent-settings-edit.ts.
 */
export type Shown = { key: string; kind: 'boolean' } | { key: string; kind: 'word'; of: readonly string[] } | { key: string; kind: 'id' }

export const CLAUDE_SHOWN: readonly Shown[] = [
  { key: 'effortLevel', kind: 'word', of: ['low', 'medium', 'high', 'xhigh'] },
  { key: 'permissions.defaultMode', kind: 'word', of: ['default', 'manual', 'acceptEdits', 'plan', 'auto', 'dontAsk', 'bypassPermissions'] },
  { key: 'showThinkingSummaries', kind: 'boolean' },
  { key: 'autoDreamEnabled', kind: 'boolean' },
  { key: 'includeCoAuthoredBy', kind: 'boolean' },
  { key: 'autoUpdatesChannel', kind: 'word', of: ['latest', 'stable', 'rc'] },
  { key: 'inputNeededNotifEnabled', kind: 'boolean' },
  { key: 'agentPushNotifEnabled', kind: 'boolean' },
  // Its default model, what `/model` saves: an alias or a full id (docs/DECISIONS.md, "A default model for each agent").
  { key: 'model', kind: 'id' },
]

export const CODEX_SHOWN: readonly Shown[] = [
  { key: 'model', kind: 'id' },
  { key: 'model_reasoning_effort', kind: 'word', of: ['none', 'minimal', 'low', 'medium', 'high', 'xhigh', 'max', 'ultra'] },
  { key: 'approval_policy', kind: 'word', of: ['untrusted', 'on-failure', 'on-request', 'never'] },
  { key: 'sandbox_mode', kind: 'word', of: ['read-only', 'workspace-write', 'danger-full-access'] },
  { key: 'web_search', kind: 'word', of: ['disabled', 'cached', 'indexed', 'live'] },
  { key: 'personality', kind: 'word', of: ['none', 'friendly', 'pragmatic'] },
]

/** Longest string value sent, and a name's shape: an MCP server, a plugin, a hook event. */
const VALUE_MAX = 80
const MODEL_ID = /^[A-Za-z0-9][A-Za-z0-9._:/[\]@-]*$/
const NAME = /^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$/
export const MCP_NAME = NAME
/** Names sent per list at most. */
const NAMES_MAX = 200
/** A settings file past this isn't read: nobody's is, and the reply stays small. */
const FILE_MAX = 4 * 1024 * 1024
/** `~/.claude.json` keeps history too, so it can be far bigger than a settings file. Past this it isn't read. */
const CONFIG_MAX = 16 * 1024 * 1024
export const MCP_CONFIG_MAX = CONFIG_MAX
/** A project's `.mcp.json` past this isn't read. */
export const MCP_JSON_MAX = 256 * 1024
/** Project folders whose `.mcp.json` is read per request, and how long the whole walk may take (a dead network mount doesn't hold the reply up). */
const PROJECTS_MAX = 200
const MCP_WALK_MS = 2000
/** Parent folders walked at most, from a session's own up. */
const PARENTS_MAX = 64
/** A host as it comes out of a URL, or an IPv6 address in its brackets. */
const HOST = /^(?:[A-Za-z0-9][A-Za-z0-9-]{0,62}(?:\.[A-Za-z0-9][A-Za-z0-9-]{0,62})*|\[[0-9A-Fa-f:.]+\])$/
/** A folder's base name that may leave: a folder can have spaces and any letter, but not a path's or a command's characters. */
const FOLDER = /^[\p{L}\p{N}][\p{L}\p{N} _.+-]{0,63}$/u

/** Whether [s] passes: short, and with nothing in it that maskSecrets would hide. */
const clean = (s: string) => s.length <= VALUE_MAX && maskSecrets(s) === s
export const nameIsClean = clean
/** Whether [s] could be shown as a model's id. */
export const modelIdFits = (s: string) => clean(s) && MODEL_ID.test(s)

export function shown(rule: Shown, found: boolean, v: unknown): ShownValue {
  const field = rule.key
  if (!found) return { field, condition: 'unset' }
  if (rule.kind === 'boolean') return typeof v === 'boolean' ? { field, condition: 'applied', setTo: v } : { field, condition: 'unrecognised' }
  if (typeof v !== 'string' || !clean(v)) return { field, condition: 'unrecognised' }
  const fits = rule.kind === 'word' ? rule.of.includes(v) : MODEL_ID.test(v)
  return fits ? { field, condition: 'applied', setTo: v } : { field, condition: 'unrecognised' }
}

/** The names of [all] that may leave, up to the cap, and how many didn't. */
function names(all: readonly string[]): { names: string[]; hidden: number } {
  const ok = all.filter((n) => NAME.test(n) && clean(n))
  const sent = ok.slice(0, NAMES_MAX)
  return { names: sent, hidden: all.length - sent.length }
}

/** The file's text, or why not. It follows links (Claude Code's own file may be one) and reads only a regular file, so a pipe can't hang the daemon. */
function read(file: string): { text: string } | { state: FileState } {
  try {
    const st = statSync(file)
    if (!st.isFile() || st.size > FILE_MAX) return { state: 'unreadable' }
    return { text: readFileSync(file, 'utf8') }
  } catch (e) {
    const code = (e as NodeJS.ErrnoException).code
    return { state: code === 'ENOENT' || code === 'ENOTDIR' ? 'missing' : 'unreadable' }
  }
}

export const isTable = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v)
export const own = (o: Record<string, unknown>, k: string) => (Object.hasOwn(o, k) ? o[k] : undefined)

/** Claude Code's `<CLAUDE_DIR>/settings.json`. */
export function claudeSettings(dir: string = CLAUDE_DIR): AgentSettings<ClaudeSummary> {
  const file = read(join(dir, 'settings.json'))
  if ('state' in file) return { condition: conditionOf(file.state), readings: [], gist: null }
  let doc: unknown
  try {
    doc = JSON.parse(file.text)
  } catch {
    return { condition: 'malformed', readings: [], gist: null }
  }
  if (!isTable(doc)) return { condition: 'malformed', readings: [], gist: null }
  const root = doc
  const values = CLAUDE_SHOWN.map((rule) => {
    const [first, second] = rule.key.split('.') as [string, string | undefined]
    if (second === undefined) return shown(rule, Object.hasOwn(root, first), own(root, first))
    const table = own(root, first)
    return shown(rule, isTable(table) && Object.hasOwn(table, second), isTable(table) ? own(table, second) : undefined)
  })

  let hidden = 0
  const permissions = own(root, 'permissions')
  const rule = (k: string): number | null => {
    if (!isTable(permissions)) return permissions === undefined ? 0 : null
    const list = own(permissions, k)
    return list === undefined ? 0 : Array.isArray(list) ? list.length : null
  }
  /** Keys of a table in the file: null when it's something else. Only their names. */
  const keysOf = (k: string): string[] | null => {
    const t = own(root, k)
    return t === undefined ? [] : isTable(t) ? Object.keys(t) : null
  }
  const sendable = (k: string): string[] | null => {
    const keys = keysOf(k)
    if (!keys) return null
    const n = names(keys)
    hidden += n.hidden
    return n.names
  }
  const plugins = (): ClaudeSummary['extensions'] => {
    const t = own(root, 'enabledPlugins')
    if (t === undefined) return []
    if (!isTable(t)) return null
    // Keyed `plugin@marketplace`: the plugin's name only. A value that isn't on or off (the extended form with versions) is null.
    const out: { handle: string; engaged: boolean | null }[] = []
    let seen = 0
    for (const [id, on] of Object.entries(t)) {
      seen++
      const name = id.split('@')[0]!
      if (!NAME.test(name) || !clean(name) || out.length >= NAMES_MAX) continue
      out.push({ handle: name, engaged: typeof on === 'boolean' ? on : null })
    }
    hidden += seen - out.length
    return out
  }
  const summary: ClaudeSummary = {
    policies: { permitList: rule('allow'), checkFirst: rule('ask'), refuseList: rule('deny') },
    extensions: plugins(),
    mcpServers: sendable('mcpServers'),
    hookTriggers: null,
    notShown: 0,
    hiddenHooks: 0,
  }
  const beforeHooks = hidden
  summary.hookTriggers = sendable('hooks')
  summary.hiddenHooks = hidden - beforeHooks
  summary.notShown = hidden
  return { condition: 'fine', readings: values, gist: summary }
}

/** Where Codex keeps its config: `CODEX_HOME` as it is for the daemon, else `~/.codex`, as Codex does. */
export const codexHome = () => process.env.CODEX_HOME || join(HOME, '.codex')

/** Codex's `config.toml`: its top-level keys, and the names of two of its tables. */
export function codexSettings(dir: string = codexHome()): AgentSettings<CodexSummary> {
  const file = read(join(dir, 'config.toml'))
  if ('state' in file) return { condition: conditionOf(file.state), readings: [], gist: null }
  const top = new Map<string, unknown>()
  const projects = new Set<string>()
  const servers = new Set<string>()
  try {
    scanToml(file.text, (path, v) => {
      const [first, second] = path as [string, string | undefined]
      // A table's header has no value, and one written inline is OTHER: either way not a plain value.
      if (second === undefined) {
        top.set(first, v === undefined ? OTHER : v)
        return
      }
      if (!top.has(first)) top.set(first, OTHER)
      if (first === 'projects') projects.add(second)
      else if (first === 'mcp_servers') servers.add(second)
    })
  } catch {
    return { condition: 'malformed', readings: [], gist: null }
  }
  // A plain value where a table belongs (`projects = "x"`). A number or an array is OTHER, as a table is: it shows as none.
  const plain = (k: string) => typeof top.get(k) === 'string' || typeof top.get(k) === 'boolean'

  const values = CODEX_SHOWN.map((rule) => {
    const v = top.get(rule.key)
    // A table, an array, a number or a date isn't any of these keys' shapes: unrecognised, not passed through.
    return shown(rule, top.has(rule.key), v === OTHER ? undefined : v)
  })
  const n = names([...servers])
  return {
    condition: 'fine',
    readings: values,
    gist: { workspaces: plain('projects') ? null : projects.size, mcpServers: plain('mcp_servers') ? null : n.names, notShown: n.hidden },
  }
}

/**
 * Where Claude Code keeps `mcpServers`, as its binary finds the file (2.1.316): `<config dir>/.config.json`
 * while that old name is a file with something in it, else `.claude.json` in `CLAUDE_CONFIG_DIR` when
 * that's set and in the home folder when it isn't. So it's `~/.claude.json`, not `~/.claude/.claude.json`,
 * until the config folder is moved.
 */
export function claudeConfigFile(env: NodeJS.ProcessEnv = process.env, home: string = HOME): string {
  const moved = env.CLAUDE_CONFIG_DIR
  try {
    const legacy = join(moved ?? join(home, '.claude'), '.config.json')
    const st = statSync(legacy)
    if (st.isFile() && st.size > 0) return legacy
  } catch {}
  return join(moved || home, '.claude.json')
}

/** A folder's name as the phone may see it: a base name, `~` for the home folder (whose name is the username), or null. */
export function folderName(path: string, home: string = HOME): string | null {
  if (path === home) return '~'
  const base = basename(path)
  return FOLDER.test(base) && clean(base) ? base : null
}

/**
 * A file's text, at most [max] bytes, or why not. It opens first and asks about what it opened, so a
 * pipe can't hang it and nothing can be swapped in between; without [follow], a link is refused.
 */
export async function readCapped(file: string, max: number, follow: boolean): Promise<{ text: string } | { state: FileState }> {
  let h: Awaited<ReturnType<typeof open>> | undefined
  try {
    h = await open(file, fsConstants.O_RDONLY | fsConstants.O_NONBLOCK | (follow ? 0 : fsConstants.O_NOFOLLOW))
    const st = await h.stat()
    if (!st.isFile() || st.size > max) return { state: 'unreadable' }
    const buf = Buffer.alloc(st.size)
    const { bytesRead } = await h.read(buf, 0, st.size, 0)
    return { text: buf.toString('utf8', 0, bytesRead) }
  } catch (e) {
    const code = (e as NodeJS.ErrnoException).code
    return { state: code === 'ENOENT' || code === 'ENOTDIR' ? 'missing' : 'unreadable' }
  } finally {
    await h?.close().catch(() => {})
  }
}

/** [work], or null once [ms] have passed. */
export async function within<T>(work: Promise<T>, ms: number): Promise<T | null> {
  let timer: NodeJS.Timeout | undefined
  const late = new Promise<null>((resolve) => {
    timer = setTimeout(() => resolve(null), Math.max(0, ms))
  })
  try {
    return await Promise.race([work, late])
  } finally {
    clearTimeout(timer)
  }
}

/** A JSON file's object, or its state. An empty file is an empty object, as Claude Code takes an empty `.mcp.json`. Never a parse error: it can quote the file. */
export function parseTable(text: string): Record<string, unknown> | null {
  if (!text.trim()) return {}
  try {
    const doc: unknown = JSON.parse(text.replace(/^\ufeff/, ''))
    return isTable(doc) ? doc : null
  } catch {
    return null
  }
}

/** The keys of [table]'s `mcpServers`. Only their names: the values aren't looked at. */
const serverNames = (table: unknown): string[] => {
  const t = isTable(table) ? own(table, 'mcpServers') : undefined
  return isTable(t) ? Object.keys(t) : []
}

/**
 * Whether to read a project's `.mcp.json`: its folder is a clean absolute path, and not one of the
 * worktrees under `.claude/worktrees`, each a copy of the repository's own file.
 */
export const projectFolder = (path: string) => isAbsolute(path) && normalize(path) === path && !path.includes('/.claude/worktrees/')

/**
 * `~/.claude.json`, as far as MCP goes. The whole file is read per request and nothing of it is kept;
 * [settingsNames] are the names already taken from settings.json, listed as the user's. Each project
 * in the file's `projects` has its local servers and its `.mcp.json`; a project's trust isn't asked.
 */
export async function claudeMcp(settingsNames: readonly string[] = [], file: string = claudeConfigFile()): Promise<ClaudeMcp> {
  const servers = new Map<string, McpName>()
  let hidden = 0
  const add = (name: string, scope: McpName['reach'], project?: string) => {
    if (!NAME.test(name) || !clean(name)) {
      hidden++
      return
    }
    const key = `${scope}\0${project ?? ''}\0${name}`
    if (servers.has(key)) return
    if (servers.size >= NAMES_MAX) {
      hidden++
      return
    }
    servers.set(key, project === undefined ? { handle: name, reach: scope } : { handle: name, reach: scope, workspace: project })
  }
  const inFolder = (names: string[], scope: McpName['reach'], path: string) => {
    const folder = folderName(path)
    if (folder === null) hidden += names.length
    else for (const n of names) add(n, scope, folder)
  }
  for (const n of settingsNames) add(n, 'user')

  const read = await readCapped(file, CONFIG_MAX, true)
  let state: FileState = 'ok'
  let foldersNotRead = 0
  if ('state' in read) state = read.state
  else {
    const root = parseTable(read.text)
    if (!root) state = 'malformed'
    else {
      for (const n of serverNames(root)) add(n, 'user')
      const raw = own(root, 'projects')
      const projects = isTable(raw) ? Object.keys(raw) : []
      if (isTable(raw)) for (const path of projects) inFolder(serverNames(own(raw, path)), 'local', path)
      const end = Date.now() + MCP_WALK_MS
      let walked = 0
      for (const path of projects) {
        if (!projectFolder(path)) continue
        const left = end - Date.now()
        if (walked >= PROJECTS_MAX || left <= 0) {
          foldersNotRead++
          continue
        }
        walked++
        const mcp = await within(readCapped(join(path, '.mcp.json'), MCP_JSON_MAX, false), left)
        if (mcp === null) foldersNotRead++
        else if ('text' in mcp) inFolder(serverNames(parseTable(mcp.text)), 'project', path)
      }
    }
  }
  return { condition: conditionOf(state), connectors: [...servers.values()], notShown: hidden, foldersNotRead }
}

/**
 * A command's base name (`npx`, not `/home/me/bin/npx`), or nothing: never its args, and never a name
 * that isn't one, might be a secret, or says the username.
 */
function commandBase(command: unknown): string | undefined {
  if (typeof command !== 'string') return undefined
  const base = basename(command)
  const user = basename(HOME)
  if (!NAME.test(base) || !clean(base) || base === user || (user.length >= 3 && base.includes(user))) return undefined
  return base
}

/** A URL's host, or nothing: never its path, query, port or credentials. */
function urlHost(url: unknown): string | undefined {
  if (typeof url !== 'string') return undefined
  try {
    const u = new URL(url)
    if (!['http:', 'https:', 'ws:', 'wss:'].includes(u.protocol)) return undefined
    return HOST.test(u.hostname) && clean(u.hostname) ? u.hostname : undefined
  } catch {
    return undefined
  }
}

/** What may be said of a server, from named fields only. `type` is optional for stdio alone (Claude Code's own schema). Any other type is null. */
function serverDetail(v: unknown): Pick<SessionMcpServer, 'connectVia' | 'launcher' | 'hostname'> {
  if (!isTable(v)) return { connectVia: null }
  const type = own(v, 'type')
  if (type === 'stdio' || (type === undefined && typeof own(v, 'command') === 'string')) {
    const command = commandBase(own(v, 'command'))
    return command === undefined ? { connectVia: 'stdio' } : { connectVia: 'stdio', launcher: command }
  }
  if (type === 'http' || type === 'sse' || type === 'ws') {
    const host = urlHost(own(v, 'url'))
    return host === undefined ? { connectVia: type } : { connectVia: type, hostname: host }
  }
  return { connectVia: null }
}

/**
 * The folder Claude Code files [cwd]'s local servers under (Claude Code 2.1.316's `projectPathForConfig`,
 * and its changelog): the repository's root, the main checkout's for a linked worktree, or null out of a repository.
 */
export async function repoRoot(cwd: string): Promise<string | null> {
  let d = cwd
  for (let i = 0; i < PARENTS_MAX; i++) {
    const dotGit = join(d, '.git')
    const st = await stat(dotGit).catch(() => null)
    if (st?.isDirectory()) return d
    if (st?.isFile()) {
      const pointer = await readCapped(dotGit, 4096, false)
      const gitdir = 'text' in pointer ? /^gitdir:\s*(.+)$/m.exec(pointer.text)?.[1]?.trim() : undefined
      if (!gitdir) return d
      const at = resolve(d, gitdir)
      const common = await readCapped(join(at, 'commondir'), 4096, false)
      const main = 'text' in common && common.text.trim() ? resolve(at, common.text.trim()) : at
      return basename(main) === '.git' ? dirname(main) : d
    }
    const up = dirname(d)
    if (up === d) return null
    d = up
  }
  return null
}

/**
 * GET /api/chats/{chat}/tool-servers: the MCP servers set up for one folder, not the user-level ones (only
 * their count). Project scope is `.mcp.json` in [cwd] and every parent up to, not including, the
 * filesystem's root, and the nearer file wins a name, as Claude Code does. Local scope is
 * `~/.claude.json`'s entry for that exact folder and for the repository's root, where Claude Code files it.
 * What's set up, not what's connected: the daemon doesn't know that, and a project's server may wait
 * for its approval.
 */
export async function sessionMcp(cwd: string, file: string = claudeConfigFile(), settingsDir: string = CLAUDE_DIR): Promise<SessionMcpReply> {
  const end = Date.now() + MCP_WALK_MS
  const left = () => end - Date.now()
  let hidden = 0
  let foldersNotRead = 0
  const local = new Map<string, SessionMcpServer>()
  const project = new Map<string, SessionMcpServer>()
  const real = (await within(realpath(cwd).catch(() => cwd), left())) ?? cwd
  const isOwn = (folder: string) => folder === cwd || folder === real
  const put = (into: Map<string, SessionMcpServer>, scope: SessionMcpServer['reach'], table: unknown, folder: string) => {
    const servers = isTable(table) ? own(table, 'mcpServers') : undefined
    if (!isTable(servers)) return
    const from = isOwn(folder) ? null : folderName(folder)
    for (const name of Object.keys(servers)) {
      if (!NAME.test(name) || !clean(name)) {
        hidden++
        continue
      }
      into.set(name, { handle: name, reach: scope, ...serverDetail(own(servers, name)), ...(from === null ? {} : { startPoint: from }) })
    }
  }

  let state: FileState = 'ok'
  const names = new Set(claudeSettings(settingsDir).gist?.mcpServers ?? [])
  const read = await readCapped(file, CONFIG_MAX, true)
  if ('state' in read) state = read.state
  else {
    const root = parseTable(read.text)
    if (!root) state = 'malformed'
    else {
      for (const n of serverNames(root)) names.add(n)
      const projects = own(root, 'projects')
      if (isTable(projects)) {
        const repo = isAbsolute(cwd) ? await within(repoRoot(real), left()) : null
        for (const key of new Set([cwd, real, ...(repo === null ? [] : [repo])])) put(local, 'local', own(projects, key), key)
      }
    }
  }

  if (isAbsolute(cwd)) {
    const folders: string[] = []
    for (let d = normalize(cwd); dirname(d) !== d && folders.length < PARENTS_MAX; d = dirname(d)) folders.push(d)
    for (const folder of folders.reverse()) {
      if (left() <= 0) {
        foldersNotRead++
        continue
      }
      const mcp = await within(readCapped(join(folder, '.mcp.json'), MCP_JSON_MAX, false), left())
      if (mcp === null) foldersNotRead++
      else if ('text' in mcp) put(project, 'project', parseTable(mcp.text), folder)
    }
  }

  const all = [...local.values(), ...project.values()]
  const servers = all.slice(0, NAMES_MAX)
  return { condition: conditionOf(state), connectors: servers, everyWorkspace: names.size, notShown: hidden + all.length - servers.length, foldersNotRead }
}

/** GET /api/engines/preferences. It doesn't throw: what's wrong with a file is that agent's condition. */
export async function agentSettings(dirs: { claude?: string; codex?: string; claudeConfig?: string } = {}): Promise<AgentSettingsReply> {
  const claude = claudeSettings(dirs.claude)
  return { reach: 'user', claude: { ...claude, mcp: await claudeMcp(claude.gist?.mcpServers ?? [], dirs.claudeConfig) }, codex: codexSettings(dirs.codex) }
}

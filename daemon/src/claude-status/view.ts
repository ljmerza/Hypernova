// What Claude Code's `/status` says, as the clients get it (docs/PROTOCOL.md, "ClaudeStatus"): the facts
// asked for by name, the problems each with its file, and the rest of the rows. Everything a client sees
// goes through the masking that tool rows and MCP servers' words go through. The account's email and
// organization are never taken: the server doesn't send them anywhere else either.
import { existsSync } from 'node:fs'
import { join } from 'node:path'
import { maskText } from '../mcp-view.ts'
import { rowValue, type StatusScreen } from './screen.ts'

/** The first version whose `/status` lists broken files, keybinding errors and other problems. */
export const PROBLEMS_SINCE = '2.1.327'

export type SignInKind = 'subscription' | 'api_key' | 'auth_token' | 'api_key_helper' | 'profile' | 'provider' | 'none'

export type StatusProblem = {
  /** The file it's about when the screen names one or it can be told from the name; null when it's about no file. */
  file: string | null
  /** What the screen puts before the message: a path, `/name`, `Keybindings`, `User settings`; null for a sentence of its own. */
  subject: string | null
  /** Claude Code's own words, as they are on the screen after the subject. */
  message: string
}

export type ClaudeStatusFacts = {
  version: string | null
  signIn: { kind: SignInKind; label: string | null; value: string | null }
  model: string | null
  settingSources: string[]
  mcp: string | null
  memory: string | null
  /** This version lists problems (2.1.327 and later). False: an empty list says nothing. */
  problemsShown: boolean
  problems: StatusProblem[]
  /** `… +7 problems`: how many more Claude Code has and didn't show. */
  moreProblems: number
  /** Every other row, in the screen's order. */
  rows: { label: string; value: string }[]
}

/** Rows that are about the probe's own hidden terminal, not the server, or say who the account is. Never sent. */
const LEFT_OUT = new Set([
  'Session name', 'Session ID', 'Cloud session ID', 'Session kind', 'Peer address', 'cwd', 'tmux session', 'Channels',
  'Email', 'Organization', 'Gateway account',
])
/** Rows taken into a fact of their own. */
const TAKEN = new Set(['Version', 'Model', 'Setting sources', 'MCP servers', 'Memory', 'Login method', 'Auth token', 'API key', 'apiKeyHelper', 'Profile', 'API provider'])
/** A settings source's name, as `/status` writes it, and where the user's own is. */
const SETTINGS_SOURCE = /^(User settings|Project settings|Project local settings|Local settings|Command line arguments|Flag settings|Enterprise managed settings.*|Managed settings.*|Policy settings)$/

const mask = (s: string) => maskText(s)

/** Newer than or the same as [than], both `major.minor.patch`. */
export function notOlderThan(version: string | null, than: string): boolean {
  if (!version) return false
  const a = version.split('.').map((n) => Number.parseInt(n, 10))
  const b = than.split('.').map((n) => Number.parseInt(n, 10))
  for (let i = 0; i < 3; i++) {
    const x = a[i] ?? 0
    const y = b[i] ?? 0
    if (Number.isNaN(x)) return false
    if (x !== y) return x > y
  }
  return true
}

/** The parts of a comma-separated list, leaving commas inside brackets alone. */
function listOf(value: string): string[] {
  const out: string[] = []
  let depth = 0
  let part = ''
  for (const c of value) {
    if (c === '(') depth++
    if (c === ')') depth = Math.max(0, depth - 1)
    if (c === ',' && depth === 0) {
      if (part.trim()) out.push(part.trim())
      part = ''
    } else part += c
  }
  if (part.trim()) out.push(part.trim())
  return out
}

const inUse = (value: string | null): value is string => value !== null && value !== 'none' && !/·\s*not in use$/.test(value)

function signInOf(screen: StatusScreen): ClaudeStatusFacts['signIn'] {
  const pick = (kind: SignInKind, label: string): ClaudeStatusFacts['signIn'] | null => {
    const value = rowValue(screen, label)
    return inUse(value) ? { kind, label, value: mask(value) } : null
  }
  return (
    pick('subscription', 'Login method') ??
    pick('provider', 'API provider') ??
    pick('api_key', 'API key') ??
    pick('auth_token', 'Auth token') ??
    pick('api_key_helper', 'apiKeyHelper') ??
    pick('profile', 'Profile') ?? { kind: 'none', label: null, value: null }
  )
}

/**
 * Where a `/name` (a command or a skill) lives, in Claude Code's folder [configDir], when it can be told:
 * `skills/<name>/SKILL.md`, then `commands/<a>/<b>.md` for `/a:b`. Null when neither is there (a plugin's, a folder's).
 */
export function fileOfName(name: string, configDir: string): string | null {
  if (!/^[\w.:-]+$/.test(name) || name.includes('..')) return null
  const skill = join(configDir, 'skills', name, 'SKILL.md')
  if (!name.includes(':') && existsSync(skill)) return skill
  const command = join(configDir, 'commands', ...name.split(':')) + '.md'
  return existsSync(command) ? command : null
}

/** One `⚠` item as a problem: its file where one is named or can be told, and Claude Code's words. */
export function issueOf(text: string, configDir: string): StatusProblem {
  const file = /^(\/\S.*?) (not loaded|frontmatter): (.+)$/s.exec(text)
  if (file) {
    const subject = file[1]!
    const message = `${file[2]}: ${file[3]}`
    if (subject.indexOf('/', 1) > 0) return { file: mask(subject), subject: mask(subject), message: mask(message) }
    return { file: fileOfName(subject.slice(1), configDir), subject: mask(subject), message: mask(message) }
  }
  const keys = /^Keybindings: (.+)$/s.exec(text)
  if (keys) return { file: join(configDir, 'keybindings.json'), subject: 'Keybindings', message: mask(keys[1]!) }
  const colon = text.indexOf(': ')
  if (colon > 0 && SETTINGS_SOURCE.test(text.slice(0, colon))) {
    const subject = text.slice(0, colon)
    return { file: subject === 'User settings' ? join(configDir, 'settings.json') : null, subject, message: mask(text.slice(colon + 2)) }
  }
  const large = /^Large (\/\S+) will impact performance/.exec(text)
  if (large) return { file: mask(large[1]!), subject: null, message: mask(text) }
  if (text.startsWith('Sandbox not running: ')) return { file: null, subject: 'Sandbox not running', message: mask(text.slice('Sandbox not running: '.length)) }
  return { file: null, subject: null, message: mask(text) }
}

/** The facts of a Status tab read by readStatusScreen. [configDir]: Claude Code's folder, to tell a `/name`'s file. */
export function statusFacts(screen: StatusScreen, configDir: string): ClaudeStatusFacts {
  const version = /\d+\.\d+\.\d+/.exec(rowValue(screen, 'Version') ?? '')?.[0] ?? null
  const mcp = rowValue(screen, 'MCP servers')
  const problems: StatusProblem[] = []
  let moreProblems = 0
  for (const d of screen.diagnostics) {
    const more = /^… \+(\d+) problems?$/.exec(d)
    if (more) moreProblems += Number(more[1])
    else problems.push(issueOf(d, configDir))
  }
  const memory = rowValue(screen, 'Memory')
  return {
    version,
    signIn: signInOf(screen),
    model: maskOr(rowValue(screen, 'Model')),
    settingSources: listOf(rowValue(screen, 'Setting sources') ?? '').map(mask),
    mcp: mcp === null ? null : mask(mcp.replace(/\s*·\s*\/mcp\s*$/, '')),
    memory: maskOr(memory),
    problemsShown: notOlderThan(version, PROBLEMS_SINCE),
    problems,
    moreProblems,
    rows: screen.rows.filter((r) => !LEFT_OUT.has(r.label) && !TAKEN.has(r.label)).map((r) => ({ label: r.label, value: mask(r.value) })),
  }
}

function maskOr(s: string | null): string | null {
  return s === null ? null : mask(s)
}

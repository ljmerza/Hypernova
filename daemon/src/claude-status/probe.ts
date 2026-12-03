// Reading Claude Code's `/status` on this server, on a client's ask: Claude Code in a hidden shared
// terminal in a folder of its own, hooks off and nothing unapproved started, `/status` typed, the Status tab
// read once it has settled, one Esc, the terminal ended and its transcript (if any) deleted. No turn is
// made, so no usage and nothing reaches a provider. Kept a few minutes, and never two reads at once.
//
// The rules this file keeps (test/claude-status/probe.test.ts):
//   1. The only text typed is `/status`; the only key pressed is one Esc, at the end. No dialog is answered.
//   2. Every terminal started is ended before the read returns, and its transcript deleted.
//   3. Two reads never run at once: an ask while one runs gets that one's answer.
import { randomUUID } from 'node:crypto'
import { existsSync } from 'node:fs'
import { readStatusScreen, type StatusScreen } from './screen.ts'
import { statusFacts, type ClaudeStatusFacts, type SignInKind } from './view.ts'

export type ScreenText = { text: string }
export type MenuSeen = { title: string | null; options: { label: string }[] }
export type KeysSent = { ok: true } | { ok: false; reason: string }

export type StatusHost = {
  /** The probe's own folder (`<support>/status-probe`). */
  folder: string
  /** Claude Code's configuration folder. */
  claudeConfigDir: string
  /** The Claude Code program, or null when there is none. */
  findClaude(): string | null
  /** Makes [dir] exist, marked hidden (never listed as a session), and returns it. */
  hideFolder(dir: string): string
  /** The project folders where Claude Code would write a transcript for a session in [cwd]. */
  transcriptFolders(configDir: string, cwd: string): string[]
  /** Deletes exactly that session's transcript, and a project folder that didn't exist before once empty. */
  deleteTranscript(configDir: string, cwd: string, sessionId: string, existed: Record<string, boolean>): boolean
  /** The flags of a process that isn't a person's session, for [folder]: hooks off, nothing unapproved started. */
  guardFlags(folder: string): Promise<string[]>
  /** Variables added to the owner's environment. */
  env: Record<string, string>
  newTerminalId(): string
  /** Starts a hidden shared terminal; it answers the folder-trust question itself. The process id, or null. */
  startTerminal(o: { id: string; cwd: string; file: string; args: string[]; extraEnv: Record<string, string>; cols: number; rows: number; sessionId: string }): number | null
  linkTerminal(id: string): void
  terminalScreen(id: string): Promise<ScreenText | null>
  terminalAlive(id: string, pid: number | null): boolean
  typeInto(id: string, text: string): Promise<KeysSent>
  pressKeys(id: string, keys: string): void
  endTerminal(id: string): Promise<boolean>
  killProcess(pid: number): void
  /** Claude Code's input box, if these lines show it (non-null: it's there). */
  inputBox(lines: string[]): unknown
  /** The dialog these lines show, if any. */
  menuOn(lines: string[]): MenuSeen | null
  log(...parts: unknown[]): void
  /** The debug log's line for a read. */
  debug(event: 'read', fields: { ok: boolean; why: string; ms: number }): void
}

export type StatusClock = { now(): number; sleep(ms: number): Promise<void> }

/** docs/PROTOCOL.md, "ClaudeStatus", in the wire's names. */
export type ClaudeStatus = {
  engine: 'claude'
  present: boolean
  /** A read is running now. */
  busyChecking: boolean
  /** The last try failed, in words; the facts are then the last good read's, if any. */
  trouble: string | null
  release: string | null
  signIn: { category: string; caption: string | null; setTo: string | null } | null
  llm: string | null
  settingSources: string[]
  mcp: string | null
  instructionFiles: string | null
  problemsShown: boolean
  problems: { document: string | null; about: string | null; sentence: string }[]
  moreProblems: number
  fields: { caption: string; setTo: string }[]
  /** When the facts were read (epoch ms); null: never read here, and the facts are empty. */
  moment: number | null
}

/** How it's signed in, as a phone reads it. */
const KIND_WORDS: Record<SignInKind, string> = { subscription: 'plan_signin', api_key: 'secret_key', auth_token: 'auth_token', api_key_helper: 'api_key_helper', profile: 'saved_login', provider: 'backend', none: 'nothing' }

type Facts = Omit<ClaudeStatusFacts, 'signIn'> & { signIn: ClaudeStatusFacts['signIn'] | null }
/** The facts, and what's known about reading them, in the wire's names. */
function wireStatus(base: { installed: boolean; reading: boolean; error: string | null }, f: Facts, at: number | null): ClaudeStatus {
  return {
    engine: 'claude',
    present: base.installed,
    busyChecking: base.reading,
    trouble: base.error,
    release: f.version,
    signIn: f.signIn ? { category: KIND_WORDS[f.signIn.kind], caption: f.signIn.label, setTo: f.signIn.value } : null,
    llm: f.model,
    settingSources: f.settingSources,
    mcp: f.mcp,
    instructionFiles: f.memory,
    problemsShown: f.problemsShown,
    problems: f.problems.map((p) => ({ document: p.file, about: p.subject, sentence: p.message })),
    moreProblems: f.moreProblems,
    fields: f.rows.map((r) => ({ caption: r.label, setTo: r.value })),
    moment: at,
  }
}

const NO_FACTS: Omit<ClaudeStatusFacts, 'signIn'> & { signIn: null } = {
  version: null, signIn: null, model: null, settingSources: [], mcp: null, memory: null,
  problemsShown: false, problems: [], moreProblems: 0, rows: [],
}

/** What one read found: the screen's facts, or why there are none. */
export type StatusLook = { ok: true; facts: ClaudeStatusFacts; text: string; at: number } | { ok: false; why: string; text: string | null }

/** The only text typed, and the only key pressed. */
const STATUS_COMMAND = '/status'
const ESC = '\x1b'

/** Wide and tall, so Claude Code doesn't wrap a path or a problem, and the whole tab fits. */
export const STATUS_COLS = 400
export const STATUS_ROWS = 120

const BOX_WAIT_MS = 30_000
const LOOK_MS = 300
const BEFORE_TYPING_MS = 700
/** From typing to a settled tab. */
const TAB_WAIT_MS = 25_000
/** The diagnostics come after the rows: the tab is taken once it has been there this long… */
const QUIET_FLOOR_MS = 2_500
/** …and hasn't changed for this long. */
const STILL_MS = 1_200
/** MCP servers still connecting are waited on up to this long after the tab showed. */
const MCP_PENDING_MS = 12_000

/** A read is kept this long: opening the page again within it answers from it. */
export const RETAIN_MS = 5 * 60_000
/** A failed read is kept this long, so a page opened again doesn't start one after another. */
const ERROR_KEEP_MS = 60_000
/** Read again within this long of the last answers from it. */
const AGAIN_GAP_MS = 5_000

const realClock: StatusClock = { now: () => Date.now(), sleep: (ms) => new Promise((done) => setTimeout(done, ms)) }

const WORDS: Record<string, string> = {
  no_claude: 'Claude Code isn’t installed here.',
  no_input: 'Claude Code didn’t open its prompt in time.',
  ended: 'Claude Code closed before showing its status.',
  no_screen: 'Claude Code didn’t show its status in time.',
  failed: 'Reading Claude Code’s status failed.',
}

/** A look's reason in words for a person. */
export function whyWords(why: string): string {
  if (why.startsWith('blocked: ')) return `Claude Code stopped at a question first: ${why.slice('blocked: '.length)}.`
  if (why.startsWith('not_typed')) return 'Claude Code didn’t take /status.'
  return WORDS[why] ?? WORDS.failed!
}

export type StatusProbe = {
  /** One read, with a terminal; while one runs, that one. */
  read(o?: { file?: string | null; configDir?: string }): Promise<StatusLook>
  /** The answer for a client: a read younger than KEEP_MS, else a fresh one. */
  get(): Promise<ClaudeStatus>
  /** A fresh read, unless one is running or the last is a few seconds old. */
  refresh(): Promise<ClaudeStatus>
  /** What's known now, without reading. */
  current(): ClaudeStatus
  /** Tests: forget what's kept. */
  forget(): void
}

export function openStatusProbe(host: StatusHost, clock: StatusClock = realClock): StatusProbe {
  let running: Promise<StatusLook> | null = null
  let last: { facts: ClaudeStatusFacts; at: number } | null = null
  let lastError: { why: string; at: number } | null = null
  let lastTry = 0

  async function look(o: { file?: string | null; configDir?: string }): Promise<StatusLook> {
    const file = o.file === undefined ? host.findClaude() : o.file
    if (!file) return { ok: false, why: 'no_claude', text: null }
    const configDir = o.configDir ?? host.claudeConfigDir
    let text: string | null = null
    let term: { id: string; sessionId: string; pid: number | null; folder: string; existed: Record<string, boolean> } | null = null
    const began = clock.now()
    let result: StatusLook
    try {
      const folder = host.hideFolder(host.folder)
      const existed: Record<string, boolean> = {}
      for (const dir of host.transcriptFolders(configDir, folder)) existed[dir] = existsSync(dir)
      const id = host.newTerminalId()
      const sessionId = randomUUID()
      term = { id, sessionId, pid: null, folder, existed }
      const flags = await host.guardFlags(folder)
      term.pid = host.startTerminal({
        id, cwd: folder, file,
        args: [...flags, '--session-id', sessionId],
        extraEnv: host.env,
        cols: STATUS_COLS, rows: STATUS_ROWS, sessionId,
      })
      const box = await waitForBox(id, term.pid, (t) => { text = t })
      if (box) result = { ok: false, why: box, text }
      else {
        await clock.sleep(BEFORE_TYPING_MS)
        const typed = await host.typeInto(id, STATUS_COMMAND)
        if (!typed.ok) result = { ok: false, why: `not_typed: ${typed.reason}`, text }
        else {
          const tab = await waitForTab(id, term.pid, (t) => { text = t })
          result = typeof tab === 'string' ? { ok: false, why: tab, text } : { ok: true, facts: statusFacts(tab.screen, configDir), text: tab.text, at: clock.now() }
        }
      }
    } catch (e) {
      host.log('claude status: reading failed', e)
      result = { ok: false, why: 'failed', text }
    } finally {
      if (term) await endAndClean(term, configDir)
    }
    host.debug('read', { ok: result.ok, why: result.ok ? 'read' : result.why, ms: clock.now() - began })
    return result
  }

  /** Null once the input box is there; else why not. */
  async function waitForBox(id: string, pid: number | null, seen: (t: string) => void): Promise<string | null> {
    const deadline = clock.now() + BOX_WAIT_MS
    for (;;) {
      host.linkTerminal(id)
      const shot = await host.terminalScreen(id)
      if (shot === null) {
        if (!host.terminalAlive(id, pid)) return 'ended'
      } else {
        seen(shot.text)
        // The trust question is the terminal's to answer, never the probe's.
        if (!/trust this folder/i.test(shot.text)) {
          const lines = shot.text.split('\n')
          if (host.inputBox(lines) != null) return null
          const menu = host.menuOn(lines)
          if (menu) return `blocked: ${menu.title || menu.options[0]?.label || 'a dialog'}`
        }
      }
      if (clock.now() >= deadline) return 'no_input'
      await clock.sleep(LOOK_MS)
    }
  }

  async function waitForTab(id: string, pid: number | null, seen: (t: string) => void): Promise<{ screen: StatusScreen; text: string } | string> {
    const deadline = clock.now() + TAB_WAIT_MS
    let firstAt: number | null = null
    let still: { text: string; since: number } | null = null
    let best: { screen: StatusScreen; text: string } | null = null
    for (;;) {
      const shot = await host.terminalScreen(id)
      const now = clock.now()
      if (shot === null) {
        if (!host.terminalAlive(id, pid)) return 'ended'
      } else {
        seen(shot.text)
        const screen = readStatusScreen(shot.text)
        if (screen.ok) {
          firstAt ??= now
          best = { screen, text: shot.text }
          if (!still || still.text !== shot.text) still = { text: shot.text, since: now }
          const pending = /\bpending\b/.test(screen.rows.find((r) => r.label === 'MCP servers')?.value ?? '')
          const settled = now - firstAt >= QUIET_FLOOR_MS && now - still.since >= STILL_MS
          if (settled && (!pending || now - firstAt >= MCP_PENDING_MS)) return best
        }
      }
      if (now >= deadline) return best ?? 'no_screen'
      await clock.sleep(LOOK_MS)
    }
  }

  async function endAndClean(term: { id: string; sessionId: string; pid: number | null; folder: string; existed: Record<string, boolean> }, configDir: string): Promise<void> {
    try {
      host.pressKeys(term.id, ESC)
    } catch (e) {
      host.log('claude status: Esc failed', e)
    }
    let ended = false
    try {
      ended = await host.endTerminal(term.id)
    } catch (e) {
      host.log('claude status: ending the terminal failed', e)
    }
    if (!ended && term.pid !== null) host.killProcess(term.pid)
    try {
      host.deleteTranscript(configDir, term.folder, term.sessionId, term.existed)
    } catch (e) {
      host.log('claude status: deleting the transcript failed', e)
    }
  }

  function read(o: { file?: string | null; configDir?: string } = {}): Promise<StatusLook> {
    if (running) return running
    lastTry = clock.now()
    const p = look(o).catch((e: unknown): StatusLook => {
      host.log('claude status: reading failed', e)
      return { ok: false, why: 'failed', text: null }
    }).then((r) => {
      if (r.ok) {
        last = { facts: r.facts, at: r.at }
        lastError = null
      } else lastError = { why: r.why, at: clock.now() }
      return r
    })
    running = p
    void p.finally(() => {
      if (running === p) running = null
    })
    return p
  }

  function current(): ClaudeStatus {
    const installed = host.findClaude() !== null
    const base = { installed, reading: running !== null, error: lastError ? whyWords(lastError.why) : null }
    if (!installed) return wireStatus({ ...base, error: null }, NO_FACTS, null)
    return last ? wireStatus(base, last.facts, last.at) : wireStatus(base, NO_FACTS, null)
  }

  /** The last answer still holds: a read younger than KEEP_MS, or a failure younger than ERROR_KEEP_MS. */
  function kept(): boolean {
    const now = clock.now()
    if (lastError) return now - lastError.at < ERROR_KEEP_MS
    return last !== null && now - last.at < RETAIN_MS
  }

  async function get(): Promise<ClaudeStatus> {
    if (host.findClaude() === null) return current()
    if (running) await running
    else if (!kept()) await read()
    return current()
  }

  async function refresh(): Promise<ClaudeStatus> {
    if (host.findClaude() === null) return current()
    if (running) await running
    else if (clock.now() - lastTry >= AGAIN_GAP_MS) await read()
    return current()
  }

  return {
    read,
    get,
    refresh,
    current,
    forget: () => {
      last = null
      lastError = null
      lastTry = 0
    },
  }
}

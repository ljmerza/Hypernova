// Shared pieces for the hub-link tests: a throwaway world for one test file, Claude Code transcript lines
// written in its own format, and a client that keeps every message the hub sends it.
//
// A test file calls makeWorld() before its `await import('../../src/…')` lines: the server's modules read
// the environment when first loaded. Nothing here starts a program or sends a signal.
import { appendFileSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { randomBytes, randomUUID } from 'node:crypto'
import { dirname, join } from 'node:path'
import { clearAgentEnv, scratchDir, sleep, throwawayEnv } from '../helpers/e2e.ts'

export type Scene = {
  scratch: string
  home: string
  claudeDir: string
  /** A working folder for a session, made inside this world's home folder. */
  folder(name: string): string
  /** Where Claude Code files the transcript of session [id] run in [cwd]. */
  transcriptFor(cwd: string, id: string): string
  remove(): void
}

/**
 * Makes one fresh folder under the system's temporary folder and points the server, Claude Code and the
 * shell at folders inside it: HYPERNOVA_SUPPORT, HYPERNOVA_LOGS, CLAUDE_CONFIG_DIR and HOME (all made).
 */
export function makeWorld(name: string): Scene {
  const scratch = scratchDir(`hub-link-${name}-`)
  const claudeDir = join(scratch, 'claude-config')
  clearAgentEnv()
  throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir })
  const home = join(scratch, 'home')
  for (const dir of [home, join(scratch, 'support'), join(scratch, 'logs'), join(scratch, 'zdot'), join(scratch, 'tmp'), join(claudeDir, 'projects')]) {
    mkdirSync(dir, { recursive: true })
  }
  return {
    scratch,
    home,
    claudeDir,
    folder(folderName) {
      const made = join(home, 'code', folderName)
      mkdirSync(made, { recursive: true })
      return made
    },
    transcriptFor(cwd, id) {
      return join(claudeDir, 'projects', projectFolder(cwd), `${id}.jsonl`)
    },
    remove() {
      rmSync(scratch, { recursive: true, force: true })
    },
  }
}

/** Claude Code's folder name for a working folder: every character that isn't a letter or digit becomes `-`. */
export function projectFolder(cwd: string): string {
  return cwd.replace(/[^A-Za-z0-9]/g, '-')
}

// ── Transcript lines ──────────────────────────────────────────────────────────────────────────────────

type Line = Record<string, unknown>

/**
 * Writes lines for one session in order, chaining each prompt line's parentUuid to the line before's uuid,
 * with timestamps of the moment each line is made (never going back).
 */
export class Transcript {
  readonly path: string
  readonly sessionId: string
  readonly cwd: string
  private last: string | null = null
  private clock: number

  constructor(path: string, sessionId: string, cwd: string) {
    this.path = path
    this.sessionId = sessionId
    this.cwd = cwd
    this.clock = 0
    mkdirSync(dirname(path), { recursive: true })
  }

  private stamp(): string {
    this.clock = Math.max(this.clock + 1, Date.now())
    return new Date(this.clock).toISOString()
  }

  /** A prompt (or command record) line; returns it, uuid included. */
  prompt(content: string | { type: 'text'; text: string }[], more: Line = {}): Line & { uuid: string } {
    const uuid = (more.uuid as string | undefined) ?? randomUUID()
    const line = {
      parentUuid: this.last,
      isSidechain: false,
      type: 'user',
      message: { role: 'user', content },
      uuid,
      timestamp: this.stamp(),
      sessionId: this.sessionId,
      cwd: this.cwd,
      ...more,
    }
    this.last = uuid
    return line
  }

  /** One of Claude Code's own built-in commands, as Claude Code 2.1.328 records it. */
  builtin(name: string, args: string, more: Line = {}): Line & { uuid: string } {
    const bare = name.replace(/^\//, '')
    const content = `<command-name>/${bare}</command-name>\n            <command-message>${bare}</command-message>\n            <command-args>${args}</command-args>`
    return this.prompt(content, more)
  }

  /** A skill or custom command, with its words when it has any. */
  custom(name: string, args: string | null, more: Line = {}): Line & { uuid: string } {
    const bare = name.replace(/^\//, '')
    let content = `<command-message>${bare}</command-message>\n<command-name>/${bare}</command-name>`
    if (args) content += `\n<command-args>${args}</command-args>`
    return this.prompt(content, more)
  }

  /** The isMeta line Claude Code writes once a command turns out to be a skill; its parent is [commandUuid]. */
  skillBase(commandUuid: string, folder: string, body: string): Line & { uuid: string } {
    const uuid = randomUUID()
    const line = {
      parentUuid: commandUuid,
      isSidechain: false,
      type: 'user',
      isMeta: true,
      message: { role: 'user', content: [{ type: 'text', text: `Base directory for this skill: ${folder}\n\n${body}` }] },
      uuid,
      timestamp: this.stamp(),
      sessionId: this.sessionId,
      cwd: this.cwd,
    }
    this.last = uuid
    return line
  }

  /** A line of Claude Code's own queue. */
  queue(operation: 'enqueue' | 'dequeue' | 'remove', more: Line = {}): Line {
    return { type: 'queue-operation', operation, timestamp: this.stamp(), sessionId: this.sessionId, ...more }
  }

  write(...lines: Line[]): void {
    writeFileSync(this.path, lines.map((l) => JSON.stringify(l) + '\n').join(''))
  }

  append(...lines: Line[]): void {
    appendFileSync(this.path, lines.map((l) => JSON.stringify(l) + '\n').join(''))
  }
}

// ── A client that keeps what it got ──────────────────────────────────────────────────────────────────

export type Inbox = {
  /** Every message so far, parsed, in the order sent. */
  got: any[]
  /** Messages from index [from] on. */
  since(from: number): any[]
  remove(): void
}

export function listen(addClient: (c: { send(text: string): void }) => () => void): Inbox {
  const got: any[] = []
  const remove = addClient({
    send(text: string) {
      got.push(JSON.parse(text))
    },
  })
  return { got, since: (from) => got.slice(from), remove }
}

export const sessionMsgs = (msgs: any[], id: string): any[] => msgs.filter((m) => m?.topic === 'chat.changed' && m.chat?.ref === id)
export const eventMsgs = (msgs: any[], id: string): any[] => msgs.filter((m) => m?.topic === 'post.added' && m.chatRef === id)

/** Runs [f] with Date.now reading [ms] ahead, and always puts the real one back. */
export function withClockAhead<T>(ms: number, f: () => T): T {
  const real = Date.now
  Date.now = () => real.call(Date) + ms
  try {
    return f()
  } finally {
    Date.now = real
  }
}

/** Gives a hub that answers on a later tick or a short timer time to send what it would send. */
export const settle = (): Promise<void> => sleep(150)

// ── Sample values ────────────────────────────────────────────────────────────────────────────────────

const ALNUM = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789'
const UPPER = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789'

function pick(from: string, n: number): string {
  const bytes = randomBytes(n)
  let out = ''
  for (let i = 0; i < n; i++) out += from[bytes[i]! % from.length]
  return out
}

/**
 * Key-shaped values, made at run time so no such string sits in the file: `sk-` + 28, `ghp_` + 36,
 * `AKIA` + 16.
 */
export const fakeKey = {
  sk: (): string => ['s', 'k', '-'].join('') + pick(ALNUM, 28),
  ghp: (): string => ['g', 'h', 'p', '_'].join('') + pick(ALNUM, 36),
  akia: (): string => ['A', 'K', 'I', 'A'].join('') + pick(UPPER, 16),
}

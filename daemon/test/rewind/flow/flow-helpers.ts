// Helpers for the "rewind through the whole server" tests. This file has no side effects when it loads
// and imports nothing from the server: a test file calls `openScratch()` (which sets the environment)
// before it loads any server module with `await import(…)`.
import { randomUUID } from 'node:crypto'
import { mkdirSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import type { Stops } from '../../../src/rewind.ts'

/** The Claude Code version every made-up line claims. */
export const CLAUDE_VERSION = '2.1.326'

const DAY_MS = 24 * 60 * 60 * 1000

/** A throwaway folder for one test file, and the folders the server is pointed at inside it. */
export type Scratch = {
  /** The scratch folder itself (a real path). */
  root: string
  /** `HYPERNOVA_SUPPORT`: the server's own data. */
  support: string
  /** `HYPERNOVA_LOGS`: the server's log. */
  logs: string
  /** `CLAUDE_CONFIG_DIR`: Claude Code's folder. */
  claudeDir: string
  /** A real folder the sessions work in. */
  cwd: string
  /** Removes the whole scratch folder. */
  remove: () => void
}

/**
 * Makes the scratch folder under the (real path of the) temporary folder and points the server at it through the
 * environment. Must be called before any server module is loaded.
 */
export function openScratch(prefix: string): Scratch {
  const root = mkdtempSync(join(realpathSync(tmpdir()), `${prefix}-`))
  const support = join(root, 'support')
  const logs = join(root, 'logs')
  const claudeDir = join(root, 'claude-config')
  const cwd = join(root, 'project', 'ledger-app')
  for (const dir of [support, logs, claudeDir, join(claudeDir, 'projects'), join(claudeDir, 'sessions'), cwd]) {
    mkdirSync(dir, { recursive: true })
  }
  process.env.HYPERNOVA_SUPPORT = support
  process.env.HYPERNOVA_LOGS = logs
  process.env.CLAUDE_CONFIG_DIR = claudeDir
  process.env.HYPERNOVA_BOOTED_AT = String(Date.now() - DAY_MS)
  return {
    root,
    support,
    logs,
    claudeDir,
    cwd: realpathSync(cwd),
    remove: () => rmSync(root, { recursive: true, force: true }),
  }
}

/** One exchange: what the person typed, and what came back. */
export type Exchange = { prompt: string; reply: string }

/** A conversation written as a transcript: its text, and each prompt's line `uuid` (its chat row id) in order. */
export type Conversation = { jsonl: string; prompts: { id: string; text: string }[] }

/**
 * A main transcript: one `custom-title` line, then for each exchange a `user` line (the prompt as a string) and an
 * `assistant` line (a `text` block and `usage`), each line chained to the one before by `parentUuid`.
 */
export function conversation(sessionId: string, cwd: string, title: string, exchanges: Exchange[]): Conversation {
  const lines: unknown[] = [{ type: 'custom-title', customTitle: title, sessionId }]
  const prompts: { id: string; text: string }[] = []
  // The conversation happened an hour ago, a few seconds between lines.
  let at = Date.now() - 60 * 60 * 1000
  let parentUuid: string | null = null
  const common = () => {
    at += 3_000
    return { parentUuid, timestamp: new Date(at).toISOString(), sessionId, cwd, isSidechain: false, userType: 'external', version: CLAUDE_VERSION }
  }
  exchanges.forEach((ex, i) => {
    const promptId = randomUUID()
    lines.push({ type: 'user', uuid: promptId, ...common(), message: { role: 'user', content: ex.prompt } })
    prompts.push({ id: promptId, text: ex.prompt })
    parentUuid = promptId
    const replyId = randomUUID()
    lines.push({
      type: 'assistant',
      uuid: replyId,
      ...common(),
      message: {
        id: `msg_flow${String(i + 1).padStart(4, '0')}${sessionId.slice(0, 8)}`,
        type: 'message',
        role: 'assistant',
        model: 'claude-opus-5-5',
        content: [{ type: 'text', text: ex.reply }],
        stop_reason: 'end_turn',
        usage: { input_tokens: 12 + i, output_tokens: 20 + i },
      },
    })
    parentUuid = replyId
  })
  return { jsonl: lines.map((l) => JSON.stringify(l)).join('\n') + '\n', prompts }
}

/** Writes [text] at [path], making its folder first. */
export function writeFileMaking(path: string, text: string): void {
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, text)
}

/** Stops that only record what they were asked (`term <id>`, `job <id>`, `interrupt <id>`) and answer success. */
export function recordingStops(): { stops: Stops; asked: string[] } {
  const asked: string[] = []
  const stops: Stops = {
    endTerm: async (termId) => {
      asked.push(`term ${termId}`)
      return true
    },
    stopJob: async (job) => {
      asked.push(`job ${job}`)
      return { ok: true, said: '' }
    },
    interrupt: async (sessionId) => {
      asked.push(`interrupt ${sessionId}`)
    },
  }
  return { stops, asked }
}

/** One file of Claude Code's registry of running processes. */
export type RegistryEntry = {
  pid: number
  sessionId: string
  cwd: string
  kind: string
  status: 'busy' | 'idle' | 'waiting'
  startedAt: number
  updatedAt: number
}

/** Writes a registry file `$CLAUDE_CONFIG_DIR/sessions/<name>.json`; returns its path. */
export function writeRegistry(claudeDir: string, name: string, entry: RegistryEntry): string {
  const path = join(claudeDir, 'sessions', `${name}.json`)
  writeFileMaking(path, JSON.stringify(entry))
  return path
}

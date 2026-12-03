// Shared builders for test transcripts. Each test file sets process.env.TZ before using dates.

import { appendFileSync, mkdirSync, mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { openLedger, type Ledger, type LedgerOptions } from '../../src/activity/ledger.ts'

export const MIN = 60_000
export const HOUR = 60 * MIN

export function tmp(): { dir: string; home: string; store: string } {
  const dir = mkdtempSync(join(tmpdir(), 'ledger-test-'))
  const home = join(dir, 'claude')
  mkdirSync(join(home, 'projects'), { recursive: true })
  return { dir, home, store: join(dir, 'ledger.json') }
}

/** Local time helper: L(2026, 3, 10, 9, 30) is 09:30 local on 10 March 2026. */
export function L(y: number, mo: number, d: number, h = 0, mi = 0, s = 0): number {
  return new Date(y, mo - 1, d, h, mi, s).getTime()
}

export const iso = (ms: number): string => new Date(ms).toISOString()

export function sessionPath(home: string, folder: string, sid: string): string {
  return join(home, 'projects', folder, `${sid}.jsonl`)
}
export function agentPath(home: string, folder: string, sid: string, agent: string, run?: string): string {
  const base = join(home, 'projects', folder, sid, 'subagents')
  return run ? join(base, 'workflows', run, `agent-${agent}.jsonl`) : join(base, `agent-${agent}.jsonl`)
}

export function writeLines(file: string, lines: object[], append = false): void {
  mkdirSync(dirname(file), { recursive: true })
  const text = lines.map((l) => JSON.stringify(l) + '\n').join('')
  if (append) appendFileSync(file, text)
  else writeFileSync(file, text)
}

let n = 0
const uid = (): string => `u-${++n}`

type Base = { sid?: string; cwd?: string; extra?: Record<string, unknown> }

export function user(ts: number, content: unknown, o: Base & { promptSource?: string } = {}): object {
  return {
    type: 'user', timestamp: iso(ts), uuid: uid(), sessionId: o.sid ?? 's', cwd: o.cwd ?? '/work/proj',
    ...(o.promptSource ? { promptSource: o.promptSource } : {}),
    message: { role: 'user', content }, ...o.extra,
  }
}

export function prompt(ts: number, text: string, o: Base & { promptSource?: string } = {}): object {
  return user(ts, text, { promptSource: 'typed', ...o })
}

export function toolOutput(ts: number, o: Base = {}): object {
  return user(ts, [{ type: 'tool_result', tool_use_id: 't', content: 'ok' }], { ...o, extra: { toolUseResult: { ok: true }, ...o.extra } })
}

export type TokenUse = { input?: number; output?: number; cacheRead?: number; cacheWrite?: number }
export function replyLine(ts: number, id: string, o: Base & { usage?: TokenUse; tools?: { name: string; input?: object; id?: string }[]; text?: string } = {}): object {
  const u = o.usage ?? {}
  const content: object[] = []
  if (o.text) content.push({ type: 'text', text: o.text })
  for (const t of o.tools ?? []) content.push({ type: 'tool_use', id: t.id ?? `tu-${++n}`, name: t.name, input: t.input ?? {} })
  return {
    type: 'assistant', timestamp: iso(ts), uuid: uid(), sessionId: o.sid ?? 's', cwd: o.cwd ?? '/work/proj',
    message: {
      id, role: 'assistant', content,
      usage: { input_tokens: u.input ?? 0, output_tokens: u.output ?? 0, cache_read_input_tokens: u.cacheRead ?? 0, cache_creation_input_tokens: u.cacheWrite ?? 0 },
    },
    ...o.extra,
  }
}

export function apiError(ts: number, text: string, o: Base = {}): object {
  return {
    type: 'assistant', timestamp: iso(ts), uuid: uid(), sessionId: o.sid ?? 's', cwd: o.cwd ?? '/work/proj',
    isApiErrorMessage: true,
    message: { id: `err-${++n}`, role: 'assistant', content: [{ type: 'text', text }], usage: { input_tokens: 0, output_tokens: 0 } },
  }
}

export function queued(ts: number, text: string, mode = 'prompt'): object {
  return {
    type: 'attachment', timestamp: iso(ts), uuid: uid(), sessionId: 's', cwd: '/work/proj',
    attachment: { type: 'queued_command', prompt: text, commandMode: mode, timestamp: iso(ts) },
  }
}

/** A simple turn: prompt at `start`, assistant replies every `step` until `start + len`. */
export function turn(start: number, len: number, o: Base & { step?: number; idPrefix?: string; text?: string; usage?: TokenUse } = {}): object[] {
  const step = o.step ?? MIN
  const out: object[] = [prompt(start, o.text ?? `do work ${start}`, o)]
  let i = 0
  for (let t = start + step; t <= start + len; t += step) out.push(replyLine(t, `${o.idPrefix ?? 'm'}-${start}-${i++}`, o))
  if ((len % step) !== 0) out.push(replyLine(start + len, `${o.idPrefix ?? 'm'}-${start}-end`, o))
  return out
}

export function clock(start: number): { now: () => number; set: (ms: number) => void; add: (ms: number) => void } {
  let t = start
  return { now: () => t, set: (ms) => { t = ms }, add: (ms) => { t += ms } }
}

export function ledger(o: Partial<LedgerOptions> & { home: string; store: string; now: () => number }, warnings: string[] = []): Ledger {
  const { home, store, ...rest } = o
  return openLedger({ claudeHome: home, storeFile: store, warn: (m) => warnings.push(m), ...rest })
}

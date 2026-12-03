// The stand-in host for the tests, and small helpers.

import { mkdtempSync, rmSync, writeFileSync, utimesSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { openShells } from '../../../src/agents/shells/shells.ts'
import type { DetachedRun, ShellCounts, ShellMessage, ShellStart, Shells, ShellsHost, TaskFinish } from '../../../src/agents/shells/shells.ts'

export const T0 = 1_800_000_000_000

export type TestHost = {
  host: ShellsHost
  shells: Shells
  states: Map<string, string>
  counts: { sessionId: string; counts: ShellCounts }[]
  sent: DetachedRun[]
  /** Every message as sent, whole (Change 2: `{ topic, process }`). */
  messages: ShellMessage[]
  timers: { fn: () => void; ms: number }[]
  masked: string[]
  clock: { now: number }
  setQuiet(q: boolean): void
  fire(): void
  advance(ms: number): void
  take(): DetachedRun[]
}

export function makeHost(sessions: Record<string, string> = { S: 'working' }): TestHost {
  const states = new Map(Object.entries(sessions))
  const counts: { sessionId: string; counts: ShellCounts }[] = []
  const sent: DetachedRun[] = []
  const messages: ShellMessage[] = []
  const timers: { fn: () => void; ms: number }[] = []
  const masked: string[] = []
  const clock = { now: T0 }
  let quiet = false
  const host: ShellsHost = {
    sessionState: id => states.get(id) ?? null,
    setCounts: (sessionId, c) => { counts.push({ sessionId, counts: { ...c } }) },
    send: m => {
      assert(m.topic === 'process.changed', 'message topic')
      messages.push(structuredClone(m))
      sent.push(structuredClone(m.process))
    },
    quiet: () => quiet,
    mask: text => { masked.push(text); return text.replace(/sk-ant-\S*/g, '•••') },
    shorten: (text, max) => (text.length <= max ? text : text.slice(0, max - 1) + '…'),
    now: () => clock.now,
    timer: (fn, ms) => { timers.push({ fn, ms }) },
  }
  const shells = openShells(host)
  return {
    host, shells, states, counts, sent, messages, timers, masked, clock,
    setQuiet(q) { quiet = q },
    fire() {
      const due = timers.splice(0)
      for (const t of due) t.fn()
    },
    advance(ms) { clock.now += ms },
    take() { return sent.splice(0) },
  }
}

function assert(ok: boolean, what: string): void {
  if (!ok) throw new Error(what)
}

export function start(taskId: string, more: Partial<ShellStart> = {}): ShellStart {
  return {
    taskId, toolUseId: `toolu_${taskId}`, monitor: false,
    command: `echo ${taskId}`, description: `Run ${taskId}`,
    until: 0, output: null, ...more,
  }
}

export function end(taskId: string, status: string, summary: string | null = null): TaskFinish {
  return {
    taskId, toolUseId: null, status, summary, result: null, tokens: null, toolUses: null,
    durationMs: null, agentCount: null, agentsError: null, waiting: null,
  }
}

/** A throwaway folder under the temporary folder; call the returned cleanup at the end. */
export function tempDir(): { dir: string; cleanup: () => void } {
  const dir = mkdtempSync(join(tmpdir(), 'shells-test-'))
  return { dir, cleanup: () => rmSync(dir, { recursive: true, force: true }) }
}

/** Writes an output file with the given content and modification time; returns its path. */
export function writeOutput(dir: string, taskId: string, content: string, mtime: number, name = `${taskId}.output`): string {
  const path = join(dir, name)
  writeFileSync(path, content)
  utimesSync(path, mtime / 1000, mtime / 1000)
  return path
}

export function shellOf(t: TestHost, sessionId: string, id: string): DetachedRun {
  const s = t.shells.list(sessionId).find(x => x.ref === id)
  if (!s) throw new Error(`no command ${id}`)
  return s
}

// A stand-in host that records every call it gets, in order.

import type { ApprovalsHost, RuleValue, ApprovalAsk } from '../../../src/hub/approvals/approvals.ts'

export type Call = { fn: string; args: unknown[] }
type Ev = { id: string; kind: string; ts: number; [k: string]: unknown }
type Sess = { id: string; state: string; activity: string | null; agent?: string }

export type StandIn = ApprovalsHost & {
  calls: Call[]
  sessions: Map<string, Sess>
  events: Map<string, Map<string, Ev>>
  logs: string[]
  idle: Set<string>
  background: Set<string>
  grants: { sessionId: string; tool: string; input: unknown }[]
  devices: number
  /** Hook: runs inside setState, before it records the state. */
  onSetState?: (sessionId: string) => void
  callsOf(fn: string): unknown[][]
  broadcasts(t?: string): Record<string, any>[]
  clear(): void
}

export const S1 = '11111111-aaaa-4bbb-8ccc-000000000001'
export const S2 = '22222222-aaaa-4bbb-8ccc-000000000002'
export const CODEX = 'cccccccc-aaaa-4bbb-8ccc-000000000003'

export function standIn(): StandIn {
  const calls: Call[] = []
  const sessions = new Map<string, Sess>()
  const events = new Map<string, Map<string, Ev>>()
  const logs: string[] = []
  const rec = (fn: string, ...args: unknown[]): void => { calls.push({ fn, args }) }
  const evs = (s: string): Map<string, Ev> => {
    let m = events.get(s)
    if (!m) { m = new Map(); events.set(s, m) }
    return m
  }
  for (const id of [S1, S2]) sessions.set(id, { id, state: 'working', activity: 'Thinking' })
  sessions.set(CODEX, { id: CODEX, state: 'working', activity: null, agent: 'codex' })

  const h: StandIn = {
    calls, sessions, events, logs,
    idle: new Set(), background: new Set(), grants: [], devices: 0,
    getSession(id) { return sessions.get(id) },
    eventOf(s, e) { return events.get(s)?.get(e) },
    putEvent(s, ev) { rec('putEvent', s, structuredClone(ev)); const e = ev as Ev; evs(s).set(e.id, e) },
    emitEvent(s, e) { rec('emitEvent', s, e, structuredClone(events.get(s)?.get(e))) },
    dropEvent(s, e) { rec('dropEvent', s, e); events.get(s)?.delete(e) },
    notice(s, text, tone) { rec('notice', s, text, tone) },
    setState(s, state, activity) {
      h.onSetState?.(s)
      rec('setState', s, state, activity)
      const r = sessions.get(s)
      if (r) { r.state = state; if (activity !== undefined) r.activity = activity }
    },
    upsertSession(s, patch) { rec('upsertSession', s, patch) },
    broadcast(msg) { rec('broadcast', structuredClone(msg)) },
    takeRetryGrant(s, tool, input) {
      rec('takeRetryGrant', s, tool, input)
      const i = h.grants.findIndex(g => g.sessionId === s && g.tool === tool && JSON.stringify(g.input) === JSON.stringify(input))
      if (i < 0) return false
      h.grants.splice(i, 1)
      return true
    },
    noteBlocked(s, call) { rec('noteBlocked', s, call) },
    ruleString(v: RuleValue) { return v.ruleContent === undefined ? v.toolName : `${v.toolName}(${v.ruleContent})` },
    mainIdle(s) { return h.idle.has(s) },
    backgroundRunning(s) { return h.background.has(s) },
    deviceCount() { return h.devices },
    log(line, ...rest) { rec('log', line, ...rest); logs.push(line) },
    callsOf(fn) { return calls.filter(c => c.fn === fn).map(c => c.args) },
    broadcasts(t) {
      return calls.filter(c => c.fn === 'broadcast').map(c => c.args[0] as Record<string, any>)
        .filter(m => t === undefined || m.t === t)
    },
    clear() { calls.length = 0; logs.length = 0 },
  }
  return h
}

export function toolAsk(over: Partial<ApprovalAsk> = {}): ApprovalAsk {
  return {
    sessionId: S1,
    kind: 'tool',
    toolName: 'Bash',
    summary: 'Run npm test',
    input: { command: 'npm test' },
    reason: null,
    canAlways: false,
    questions: null,
    plan: null,
    ...over,
  }
}

export function questionAsk(over: Partial<ApprovalAsk> = {}): ApprovalAsk {
  return toolAsk({ kind: 'question', toolName: 'AskUserQuestion', summary: 'Which one?', input: {}, questions: [{ q: 'a or b' }], ...over })
}

export function planAsk(over: Partial<ApprovalAsk> = {}): ApprovalAsk {
  return toolAsk({ kind: 'plan', toolName: 'ExitPlanMode', summary: 'Plan', input: {}, plan: '1. do it', ...over })
}

/** Lets pending promise callbacks run. */
export const flush = (): Promise<void> => new Promise(r => setImmediate(r))

/** Tracks a promise: what it resolved with, if it has. */
export function track<T>(p: Promise<T>): { value: T | undefined; done: boolean } {
  const t: { value: T | undefined; done: boolean } = { value: undefined, done: false }
  p.then(v => { t.value = v; t.done = true })
  return t
}

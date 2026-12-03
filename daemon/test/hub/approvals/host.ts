// A stand-in host that records every call it gets, in order.

import type { ApprovalsHost, RuleValue, ApprovalAsk } from '../../../src/hub/approvals/approvals.ts'

export type Recorded = { fn: string; args: unknown[] }
type Post = { id: string; kind: string; ts: number; [k: string]: unknown }
type Sess = { ref: string; condition: string; busyWith: string | null; engine?: string }

export type StandIn = ApprovalsHost & {
  calls: Recorded[]
  sessions: Map<string, Sess>
  events: Map<string, Map<string, Post>>
  logs: string[]
  idle: Set<string>
  background: Set<string>
  grants: { sessionId: string; tool: string; input: unknown }[]
  devices: number
  /** Hook: runs inside setState, before it records the state. */
  onSetState?: (sessionId: string) => void
  callsOf(fn: string): unknown[][]
  broadcasts(topic?: string): Record<string, any>[]
  clear(): void
}

export const S1 = '11111111-aaaa-4bbb-8ccc-000000000001'
export const S2 = '22222222-aaaa-4bbb-8ccc-000000000002'
export const CODEX = 'cccccccc-aaaa-4bbb-8ccc-000000000003'

export function standIn(): StandIn {
  const calls: Recorded[] = []
  const sessions = new Map<string, Sess>()
  const events = new Map<string, Map<string, Post>>()
  const logs: string[] = []
  const rec = (fn: string, ...args: unknown[]): void => { calls.push({ fn, args }) }
  const evs = (s: string): Map<string, Post> => {
    let m = events.get(s)
    if (!m) { m = new Map(); events.set(s, m) }
    return m
  }
  for (const id of [S1, S2]) sessions.set(id, { ref: id, condition: 'busy', busyWith: 'Thinking' })
  sessions.set(CODEX, { ref: CODEX, condition: 'busy', busyWith: null, engine: 'codex' })

  const h: StandIn = {
    calls, sessions, events, logs,
    idle: new Set(), background: new Set(), grants: [], devices: 0,
    getSession(id) { return sessions.get(id) },
    eventOf(s, e) { return events.get(s)?.get(e) },
    putEvent(s, ev) { rec('putEvent', s, structuredClone(ev)); const e = ev as Post; evs(s).set(e.id, e) },
    emitEvent(s, e) { rec('emitEvent', s, e, structuredClone(events.get(s)?.get(e))) },
    dropEvent(s, e) { rec('dropEvent', s, e); events.get(s)?.delete(e) },
    notice(s, text, tone) { rec('notice', s, text, tone) },
    setState(s, state, activity) {
      h.onSetState?.(s)
      rec('setState', s, state, activity)
      const r = sessions.get(s)
      if (r) { r.condition = state; if (activity !== undefined) r.busyWith = activity }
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
    broadcasts(topic) {
      return calls.filter(c => c.fn === 'broadcast').map(c => c.args[0] as Record<string, any>)
        .filter(m => topic === undefined || m.topic === topic)
    },
    clear() { calls.length = 0; logs.length = 0 },
  }
  return h
}

export function toolAsk(over: Partial<ApprovalAsk> = {}): ApprovalAsk {
  return {
    chatRef: S1,
    category: 'call',
    function: 'Bash',
    gist: 'Run npm test',
    toolArgs: { command: 'npm test' },
    cause: null,
    canRemember: false,
    inquiries: null,
    proposal: null,
    ...over,
  }
}

export function questionAsk(over: Partial<ApprovalAsk> = {}): ApprovalAsk {
  return toolAsk({ category: 'inquiry', function: 'AskUserQuestion', gist: 'Which one?', toolArgs: {}, inquiries: [{ q: 'a or b' }], ...over })
}

export function planAsk(over: Partial<ApprovalAsk> = {}): ApprovalAsk {
  return toolAsk({ category: 'proposal', function: 'ExitPlanMode', gist: 'Plan', toolArgs: {}, proposal: '1. do it', ...over })
}

/** Lets pending promise callbacks run. */
export const flush = (): Promise<void> => new Promise(r => setImmediate(r))

/** Tracks a promise: what it resolved with, if it has. */
export function track<T>(p: Promise<T>): { value: T | undefined; done: boolean } {
  const t: { value: T | undefined; done: boolean } = { value: undefined, done: false }
  p.then(v => { t.value = v; t.done = true })
  return t
}

// A stand-in host for the records piece: every answer is a field a test can set, and every call is recorded.

import type { TestContext } from 'node:test'
import { questionWords } from '../../../src/question-words.ts'
import { openRecords } from '../../../src/hub/records/records.ts'
import type { Blocked, Ev, Managed, Parse, Records, RecordsHost, TodoNow } from '../../../src/hub/records/records.ts'

export type Call = { fn: string; args: unknown[] }

export type Stand = {
  managed: Map<string, Managed>
  sdk: Set<string>
  subscription: (providerId: string) => boolean
  root: boolean
  cleared: Map<string, string>
  deleted: Set<string>
  replaced: Set<string>
  cutByRestart: Set<string>
  folder: { browsable: boolean; outsideProjects: boolean }
  links: Map<string, { from?: string; to?: string }>
  blockedCounts: Map<string, number>
  held: Map<string, unknown[]>
  jobs: Map<string, string>
  died: Map<string, { reason: string | null }>
  approvals: Map<string, string[]>
  background: Set<string>
  backgroundLaunches: Set<string>   // `${id}/${toolUseId}`
  launchers: Set<string>
  turnOutput: (parse: Parse) => number
  todoNow: (events: Ev[]) => TodoNow | null
  stillBlocks: (b: Blocked, providerId: string, at: number) => boolean
  calls: Call[]
  dbg: Array<{ area: string; event: string; fields?: Record<string, unknown> }>
  logs: unknown[][]
}

export function stand(): Stand {
  return {
    managed: new Map(),
    sdk: new Set(),
    subscription: (p) => p === 'anthropic',
    root: false,
    cleared: new Map(),
    deleted: new Set(),
    replaced: new Set(),
    cutByRestart: new Set(),
    folder: { browsable: true, outsideProjects: false },
    links: new Map(),
    blockedCounts: new Map(),
    held: new Map(),
    jobs: new Map(),
    died: new Map(),
    approvals: new Map(),
    background: new Set(),
    backgroundLaunches: new Set(),
    launchers: new Set(['Agent', 'Task']),
    turnOutput: (p) => (typeof p.output === 'number' ? p.output : 0),
    todoNow: () => null,
    stillBlocks: () => true,
    calls: [],
    dbg: [],
    logs: [],
  }
}

export function hostOf(s: Stand): RecordsHost {
  const note = (fn: string, ...args: unknown[]) => { s.calls.push({ fn, args }) }
  return {
    claudeDir: () => '/claude',
    home: () => '/home/person',
    projectSlug: (cwd) => cwd.replace(/[^A-Za-z0-9]/g, '-'),
    projectNameOf: (cwd) => cwd.split('/').filter(Boolean).pop() ?? '~',
    managed: (id) => s.managed.get(id),
    isSdk: (id) => s.sdk.has(id),
    isSubscription: (p) => s.subscription(p),
    bypassBlockedByRoot: () => s.root,
    clearedFrom: (id) => s.cleared.get(id) ?? null,
    isDeleted: (id) => s.deleted.has(id),
    isReplaced: (id) => s.replaced.has(id),
    cutByRestart: (id) => s.cutByRestart.has(id),
    runsAgain: (id) => note('runsAgain', id),
    folderView: () => ({ ...s.folder }),
    switchLink: (id) => ({ ...(s.links.get(id) ?? {}) }),
    blockedCount: (id) => s.blockedCounts.get(id) ?? 0,
    heldView: (id) => (s.held.has(id) ? { held: s.held.get(id) } : {}),
    agentJobOf: (id) => s.jobs.get(id) ?? null,
    jobDied: (id) => s.died.get(id) ?? null,
    pendingApprovalIds: (id) => [...(s.approvals.get(id) ?? [])],
    sessionEnded: (id) => note('sessionEnded', id),
    backgroundRunning: (id) => s.background.has(id),
    launchedInBackground: (id, toolUseId) => s.backgroundLaunches.has(`${id}/${toolUseId}`),
    isLauncher: (name) => s.launchers.has(name),
    maskSecrets: (text) => text.replace(/sk-[A-Za-z0-9]+/g, 'sk-***'),
    turnOutput: (p) => s.turnOutput(p),
    todoNow: (evs) => s.todoNow(evs),
    questionWords: (t) => questionWords(t),
    noteBlocker: (b, o) => note('noteBlocker', b, o),
    noteHealthy: (p, at, model) => note('noteHealthy', p, at, model),
    noteLogin: (at) => note('noteLogin', at),
    noteLimitNotice: (n, at) => note('noteLimitNotice', n, at),
    stillBlocks: (b, p, at) => { note('stillBlocks', b, p, at); return s.stillBlocks(b, p, at) },
    dbg: (area, event, fields) => { s.dbg.push({ area, event, fields }) },
    log: (...parts) => { s.logs.push(parts) },
  }
}

/** A records piece on a stand-in host, a feed that keeps what it was sent, and a clock tests move. */
export function setup() {
  const s = stand()
  const recs: Records = openRecords(hostOf(s))
  const sent: any[] = []
  recs.addClient({ send: (m) => sent.push(JSON.parse(m)) })
  return { s, recs, sent, sessionMsgs: () => sent.filter((m) => m.t === 'session') }
}

/** Date.now, moved by the test. */
export function fakeClock(t: TestContext, start = 1_000_000) {
  const c = { now: start }
  t.mock.method(Date, 'now', () => c.now)
  return c
}

export function parseOf(p: Partial<Parse> = {}): Parse {
  return { events: [], turnAt: 0, modelAt: 0, account: [], blocker: null, ...p }
}

/** Every key a phone may receive: the fields of Session. */
export const SESSION_KEYS = new Set([
  'id', 'title', 'cwd', 'projectName', 'origin', 'state', 'providerId', 'model', 'effort', 'permissionMode',
  'bypassAvailable', 'createdAt', 'lastActivityAt', 'turnStartedAt', 'turn', 'lastText', 'activity', 'todo',
  'pendingApprovalIds', 'questionText', 'stoppedForAway', 'contextPct', 'costUsd', 'queue', 'queued', 'term',
  'menu', 'loginScreen', 'agentsRunning', 'shellsRunning', 'monitorsRunning', 'blocked', 'endedBy', 'browsable',
  'outsideProjects', 'agent', 'switchedFrom', 'switchedTo', 'agentJob', 'agentRunning', 'agentOutdated', 'died',
  'blockedCalls', 'question', 'held', 'queueEdit', 'removeLeavesOpen',
])

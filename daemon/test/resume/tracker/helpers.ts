// A stand-in host for the tracker: it only records what it is asked and answers what the test sets.
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import assert from 'node:assert/strict'
import type { TestContext } from 'node:test'
import type {
  AccountFacts,
  Block,
  DeliveryOutcome,
  Entry,
  ProviderTrouble,
  ResumeHost,
  ScreenReaders,
  SessionFacts,
  TerminalPort,
  TimelineItem,
  TypeOutcome,
} from '../../../src/resume/contract.ts'
import { openResumeTracker } from '../../../src/resume/tracker.ts'
import type { ResumeTracker } from '../../../src/resume/tracker.ts'

export const SEC = 1000
export const MIN = 60 * SEC
export const HOUR = 60 * MIN
export const T0 = Date.UTC(2026, 10, 17, 12, 0, 0)

/** Words that must never reach a log line. */
export const SECRET = 'SECRET-WORDS'

export const SUB = 'anthropic'
export const OTHER = 'otherai'

/** The account as the host now gives it (Change 3: the protocol's new names). */
export type HostAccount = {
  condition: string
  beganTime: number | null
  cap: { refillTime: number | null; onCredits: boolean } | null
}

export type FakeTimer = { fn: () => void; ms: number; cancelled: boolean; cancel(): void }

export type Host = ResumeHost & {
  time: number
  dice: number
  dir: string
  sessions: Map<string, SessionFacts>
  sdk: Set<string>
  stopped: Set<string>
  approvals: Set<string>
  timelines: Map<string, TimelineItem[]>
  acct: HostAccount
  troubles: Map<string, ProviderTrouble>
  loginOn: boolean
  stored: unknown
  loadThrows: boolean
  saves: Entry[][]
  publishes: string[]
  logs: (string | number)[][]
  timers: FakeTimer[]
  everys: FakeTimer[]
  delivered: { sid: string; text: string }[]
  deliverScript: (DeliveryOutcome | (() => Promise<DeliveryOutcome>))[]
  terminals: Map<string, TerminalPort>
  terminalFor: Map<string, string>
  storedLoginContinue: boolean[]
  setSettings(content: string | null): void
  activeTimers(): FakeTimer[]
  activeEverys(): FakeTimer[]
  lastSaved(): Entry[]
}

export const WORDS_FOR = {
  afterSubscription: `go on sub ${SECRET}`,
  afterProvider: `go on provider ${SECRET}`,
  afterLogin: `go on login ${SECRET}`,
  manual: `manual ${SECRET}`,
  manualAfterLogin: `manual login ${SECRET}`,
}

export function makeHost(t: TestContext, opts: { stored?: unknown } = {}): Host {
  const dir = mkdtempSync(join(tmpdir(), 'resume-test-'))
  const settingsPath = join(dir, 'settings.json')
  const h: Host = {
    time: T0,
    dice: 0.5,
    dir,
    sessions: new Map(),
    sdk: new Set(),
    stopped: new Set(),
    approvals: new Set(),
    timelines: new Map(),
    acct: { condition: 'fine', beganTime: null, cap: null },
    troubles: new Map(),
    loginOn: true,
    stored: opts.stored ?? [],
    loadThrows: false,
    saves: [],
    publishes: [],
    logs: [],
    timers: [],
    everys: [],
    delivered: [],
    deliverScript: [],
    terminals: new Map(),
    terminalFor: new Map(),
    storedLoginContinue: [],
    claudeSettingsPath: settingsPath,
    words: WORDS_FOR,
    machineWord: 'Mac mini',
    readers: fakeReaders,
    now() {
      return h.time
    },
    random() {
      return h.dice
    },
    setTimer(fn, ms) {
      const tm: FakeTimer = { fn, ms, cancelled: false, cancel: () => { tm.cancelled = true } }
      h.timers.push(tm)
      return tm
    },
    every(fn, ms) {
      const tm: FakeTimer = { fn, ms, cancelled: false, cancel: () => { tm.cancelled = true } }
      h.everys.push(tm)
      return tm
    },
    loadStored() {
      if (h.loadThrows) throw new Error('disk on fire')
      return h.stored
    },
    saveStored(entries) {
      h.saves.push(JSON.parse(JSON.stringify(entries)) as Entry[])
    },
    session(id) {
      return h.sessions.get(id) ?? null
    },
    publish(id) {
      h.publishes.push(id)
    },
    jobStopped(id) {
      return h.stopped.has(id)
    },
    hasOpenApproval(id) {
      return h.approvals.has(id)
    },
    timeline(id) {
      return h.timelines.get(id) ?? []
    },
    isSdkSession(id) {
      return h.sdk.has(id)
    },
    isSubscription(providerId) {
      return providerId === SUB
    },
    account() {
      // The contract still names the old shape; the host now gives the new names.
      return h.acct as unknown as AccountFacts
    },
    providerTrouble(providerId) {
      return h.troubles.get(providerId) ?? null
    },
    loginContinue() {
      return h.loginOn
    },
    storeLoginContinue(on) {
      h.storedLoginContinue.push(on)
      h.loginOn = on
    },
    parseClockPhrase(s, now) {
      // "in N min" is the only phrase this stand-in understands.
      const m = /^in (\d+) min$/.exec(s)
      return m ? now + Number(m[1]) * MIN : null
    },
    async deliver(session, text) {
      h.delivered.push({ sid: session.id, text })
      const next = h.deliverScript.shift() ?? 'sent'
      return typeof next === 'function' ? next() : next
    },
    terminal(id) {
      const term = h.terminals.get(id)
      if (!term) throw new Error('no such terminal')
      return term
    },
    terminalOf(sid) {
      return h.terminalFor.get(sid) ?? null
    },
    log(...parts) {
      h.logs.push(parts)
    },
    setSettings(content) {
      if (content === null) rmSync(settingsPath, { force: true })
      else writeFileSync(settingsPath, content)
    },
    activeTimers() {
      return h.timers.filter((x) => !x.cancelled)
    },
    activeEverys() {
      return h.everys.filter((x) => !x.cancelled)
    },
    lastSaved() {
      const s = h.saves[h.saves.length - 1]
      assert.ok(s, 'nothing was saved')
      return s
    },
  }
  t.after(() => {
    rmSync(dir, { recursive: true, force: true })
    for (const parts of h.logs) {
      for (const p of parts) {
        assert.ok(!String(p).includes(SECRET), 'a log line carries a session’s words')
        assert.ok(!String(p).includes('limit text'), 'a log line carries a block’s words')
      }
    }
  })
  return h
}

/** Runs a timer as the host would: it is spent once it has run. Waits for the look it starts. */
export async function fire(tm: FakeTimer, repeating = false): Promise<void> {
  if (!repeating) tm.cancelled = true
  tm.fn()
  await new Promise((r) => setImmediate(r))
}

export function open(h: Host): ResumeTracker {
  return openResumeTracker(h)
}

export function addSession(h: Host, s: Partial<SessionFacts> & { id: string }): SessionFacts {
  const full: SessionFacts = {
    providerId: SUB,
    cwd: '/work',
    state: 'idle',
    term: { id: 'term-' + s.id },
    menu: null,
    blocked: null,
    ...s,
  }
  h.sessions.set(full.id, full)
  return full
}

export function block(kind: Block['kind'], over: Partial<Block> = {}): Block {
  return { kind, text: `limit text ${SECRET}`, resetsAt: null, autoResumeAt: null, ...over }
}

export function entry(over: Partial<Entry> & { sid: string }): Entry {
  return {
    providerId: SUB,
    since: T0,
    kind: 'limit',
    text: `limit text ${SECRET}`,
    resetsAt: null,
    state: 'off',
    at: null,
    by: 'hypernova',
    why: null,
    rearms: 0,
    createdAt: T0,
    noticed: false,
    noticeAt: 0,
    firedAt: null,
    liftedAt: null,
    ...over,
  }
}

/** The stored record of a session, from the latest save. */
export function rec(h: Host, sid: string): Entry | undefined {
  if (h.saves.length === 0) return undefined
  return h.lastSaved().find((e) => e.sid === sid)
}

// ---- A fake Claude Code terminal and screen readers ----
// Screen layout: history lines, then either "MENU:<title>" with "- <option>" lines, or a box line "> <text>".
// A line "BUSY" above the box means Claude is working.

export const fakeReaders: ScreenReaders = {
  findBox(lines) {
    const i = lines.findIndex((l) => l.startsWith('>'))
    if (i < 0) return null
    return { top: i, bottom: i, above: lines.slice(0, i), below: lines.slice(i + 1) }
  },
  boxWords(lines, box) {
    return (lines[box.top] ?? '').slice(1)
  },
  looksBusy(box) {
    return box.above.includes('BUSY')
  },
  findMenu(lines) {
    const i = lines.findIndex((l) => l.startsWith('MENU:'))
    if (i < 0) return null
    const options = lines.slice(i + 1).filter((l) => l.startsWith('- ')).map((l) => ({ label: l.slice(2) }))
    return { id: 'menu-1', title: lines[i]!.slice(5), options }
  },
}

export type FakeTerm = TerminalPort & {
  history: string[]
  box: string
  busy: boolean
  menu: { title: string; options: string[] } | null
  offerArm: boolean
  offerCancel: boolean
  armTime: string | null
  silent: boolean
  /** When set, picking an option changes nothing on screen (the transcript may confirm instead). */
  deaf: boolean
  pressed: string[]
  typed: string[]
  chosen: number[]
  typeAnswer: TypeOutcome | null
  onChoose: (() => void) | null
}

export function fakeTerm(): FakeTerm {
  const ft: FakeTerm = {
    history: ['Usage limit reached'],
    box: '',
    busy: false,
    menu: null,
    offerArm: true,
    offerCancel: true,
    armTime: 'in 7 min',
    silent: false,
    deaf: false,
    pressed: [],
    typed: [],
    chosen: [],
    typeAnswer: null,
    onChoose: null,
    async screen() {
      if (ft.silent) return null
      const lines = [...ft.history]
      if (ft.busy) lines.push('BUSY')
      if (ft.menu) {
        lines.push('MENU:' + ft.menu.title)
        for (const o of ft.menu.options) lines.push('- ' + o)
      } else {
        lines.push('>' + ft.box)
      }
      return lines.join('\n')
    },
    press(data) {
      ft.pressed.push(data)
      if (data === '\x1b') {
        if (ft.menu) ft.menu = null
        else if (!ft.deaf) ft.history.push('Automatic continue cancelled')
      } else if (/^\x7f+$/.test(data)) {
        ft.box = ft.box.slice(0, Math.max(0, ft.box.length - data.length))
      }
    },
    async type(text) {
      ft.typed.push(text)
      if (ft.typeAnswer) return ft.typeAnswer
      if (text === '/rate-limit-options') {
        const options: string[] = []
        if (ft.offerArm) options.push('Wait here, then continue automatically')
        if (ft.offerCancel) options.push('Don’t continue automatically')
        options.push('Stop and wait')
        ft.menu = { title: 'What do you want to do?', options }
      }
      return { ok: true }
    },
    async choose(_id, index) {
      ft.chosen.push(index)
      const label = ft.menu?.options[index] ?? ''
      ft.menu = null
      ft.onChoose?.()
      if (ft.deaf) return true
      if (label.startsWith('Wait here')) {
        ft.history.push('Usage limit reached · continuing automatically' + (ft.armTime ? ' at ' + ft.armTime : ''))
      } else if (label.startsWith('Don')) {
        ft.history.push('Automatic continue cancelled')
      }
      return true
    },
    async sleep() {
      await Promise.resolve()
    },
  }
  return ft
}

export async function rejects(p: Promise<unknown>, status: number, code: string, words: string, extra?: unknown): Promise<void> {
  await assert.rejects(p, (e: unknown) => {
    const err = e as { name: string; status: number; code: string; message: string; extra?: unknown }
    assert.equal(err.name, 'ResumeRefusal')
    assert.equal(err.status, status)
    assert.equal(err.code, code)
    assert.equal(err.message, words)
    assert.deepEqual(err.extra, extra)
    return true
  })
}

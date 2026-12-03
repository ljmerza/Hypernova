// Fakes for every test: a fake clock, fake timers, a fake host, a fake terminal and screen readers.
// Nothing here starts a process, opens a real terminal or touches a real home folder.
import { mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import type {
  AccountFacts,
  Block,
  DeliveryOutcome,
  Stoppage,
  ProviderTrouble,
  ResumeHost,
  ScreenReaders,
  SessionFacts,
  TerminalPort,
  TimelineItem,
  TypeOutcome,
} from '../../src/resume/contract.ts'

// Every test process gets a throwaway HOME, made fresh.
process.env.HOME = mkdtempSync(join(tmpdir(), 'resume-home-'))

export const SEC = 1000
export const MIN = 60 * SEC
export const HOUR = 60 * MIN
export const T0 = Date.UTC(2026, 10, 9, 12, 0, 0) // a fixed clock start; never the real clock

// ---- screens, exactly as Claude Code draws them (A2) --------------------------------------------
export const RULE = '─'.repeat(80)
const BOX = [RULE, '❯ ', RULE, '  ? for shortcuts']
function boxWith(text: string): string[] {
  return [RULE, '❯ ' + text, RULE, '  ? for shortcuts']
}
const HEAD = ['> summarise the migration plan', '', '● Reading the schema files first.', '', "  ⎿  You've hit your session limit · resets 2am (Europe/Moscow)", '']
const ARMED_LINE = '  ⎿  Usage limit reached · continuing automatically at 2am (Europe/Moscow) · esc to cancel'
const CANCELLED_LINE = '  ⎿  Automatic continue cancelled · /rate-limit-options to re-arm'
const CONFIRM_LINE =
  '  ⎿  Claude Code will continue automatically at 2am (Europe/Moscow). Keep this session open; it may still pause for permission prompts. Press esc to cancel the wait.'

export const SCREEN_ARMED = [...HEAD, ARMED_LINE, '', ...BOX].join('\n')
export const SCREEN_CANCELLED = [...HEAD, ARMED_LINE, '', CANCELLED_LINE, '', ...BOX].join('\n')
export const SCREEN_NOT_ARMED = [...HEAD, ...BOX].join('\n')
export const SCREEN_CANCELLED_PREFILL = [...HEAD, ARMED_LINE, '', CANCELLED_LINE, '', ...boxWith('continue')].join('\n')
export const SCREEN_CANCELLED_TEXT = [...HEAD, ARMED_LINE, '', CANCELLED_LINE, '', ...boxWith('please also fix the tests')].join('\n')
export const SCREEN_REARMED = [...HEAD, ARMED_LINE, '', CANCELLED_LINE, '', '> /rate-limit-options', CONFIRM_LINE, '', ...BOX].join('\n')
export const SCREEN_ARMED_CONFIRMED = [...HEAD, '> /rate-limit-options', CONFIRM_LINE, '', ...BOX].join('\n')
export const SCREEN_BUSY = [
  ...HEAD,
  '  ⎿  Usage limit reset · continuing automatically',
  '',
  '✻ Pondering… (4s · ↓ 120 tokens · esc to interrupt)',
  '',
  ...BOX,
].join('\n')
export const SCREEN_SLEPT_PREFILL = [...HEAD, ARMED_LINE, '', '  ⎿  Usage limit has reset · press enter to continue', '', ...boxWith('continue')].join('\n')

function menuScreen(above: string[], second: string): string {
  return [
    ...above,
    '> /rate-limit-options',
    '',
    RULE,
    ' What do you want to do?',
    '',
    ' ❯ 1. Stop and wait for limit to reset',
    '   2. ' + second,
    '   3. Upgrade your plan',
    '',
    ' Enter to confirm · Esc to cancel',
  ].join('\n')
}
export const MENU_OFFER_ARM = menuScreen([...HEAD, ARMED_LINE, '', CANCELLED_LINE, ''], 'Wait here, then continue automatically at 2am (Europe/Moscow)')
export const MENU_OFFER_ARM_FRESH = menuScreen([...HEAD], 'Wait here, then continue automatically at 2am (Europe/Moscow)')
export const MENU_OFFER_CANCEL = menuScreen([...HEAD, ARMED_LINE, ''], 'Don’t continue automatically')
export const MENU_OFFER_CANCEL_ASCII = menuScreen([...HEAD, ARMED_LINE, ''], "Don't continue automatically")
export const MENU_NEITHER = [
  ...HEAD,
  RULE,
  ' What do you want to do?',
  '',
  ' ❯ 1. Stop and wait for limit to reset',
  '   2. Upgrade your plan',
  '',
  ' Enter to confirm · Esc to cancel',
].join('\n')
export const MENU_OTHER = [
  ...HEAD,
  RULE,
  ' Do you want to make this edit to schema.sql?',
  ' ❯ 1. Yes',
  '   2. No, and tell Claude what to do differently',
].join('\n')

// ---- readers ------------------------------------------------------------------------------------
const isRule = (l: string | undefined): boolean => l !== undefined && /^─{3,}\s*$/.test(l)

export const readers: ScreenReaders = {
  findBox(lines) {
    for (let i = lines.length - 2; i >= 1; i--) {
      if (lines[i]!.startsWith('❯') && isRule(lines[i - 1]) && isRule(lines[i + 1])) {
        return { top: i - 1, bottom: i + 1, above: lines.slice(0, i - 1), below: lines.slice(i + 2) }
      }
    }
    return null
  },
  boxWords(lines, box) {
    return lines
      .slice(box.top + 1, box.bottom)
      .map((l) => l.replace(/^❯ ?/, ''))
      .join('\n')
  },
  looksBusy(box) {
    return box.above.some((l) => /^\s*[✻✶✳✢✽]\s.*esc to interrupt/.test(l))
  },
  findMenu(lines) {
    const opt = /^\s*(?:❯\s*)?(\d+)\.\s+(.+?)\s*$/
    let first = -1
    const options: { label: string }[] = []
    for (let i = 0; i < lines.length; i++) {
      const m = opt.exec(lines[i]!)
      if (m && Number(m[1]) === options.length + 1) {
        if (first < 0) first = i
        options.push({ label: m[2]! })
      } else if (first >= 0 && lines[i]!.trim() !== '') break
    }
    if (first < 0) return null
    let title: string | null = null
    for (let i = first - 1; i >= 0; i--) {
      const l = lines[i]!.trim()
      if (l === '') continue
      if (isRule(lines[i])) break
      title = l
      break
    }
    return { id: 'menu:' + (title ?? '?'), title, options }
  },
}

// ---- terminal -----------------------------------------------------------------------------------
export class FakeTerminal implements TerminalPort {
  screens: (string | null)[]
  i = 0
  pressed: string[] = []
  typed: string[] = []
  chosen: [string, number][] = []
  slept: number[] = []
  actions: string[] = []
  typeAnswers: TypeOutcome[] = []
  chooseAnswer = true
  agentBusy?: () => boolean
  onAction?: (t: FakeTerminal) => void

  constructor(screens: (string | null)[], busy?: () => boolean) {
    this.screens = screens
    if (busy) this.agentBusy = busy
  }
  advance(): void {
    if (this.i < this.screens.length - 1) this.i += 1
    this.onAction?.(this)
  }
  async screen(): Promise<string | null> {
    return this.screens[this.i] ?? null
  }
  press(data: string): void {
    this.pressed.push(data)
    this.actions.push('press:' + JSON.stringify(data))
    this.advance()
  }
  async type(text: string): Promise<TypeOutcome> {
    this.typed.push(text)
    this.actions.push('type:' + text)
    const out = this.typeAnswers.shift() ?? { ok: true }
    if (out.ok) this.advance()
    return out
  }
  async choose(menuId: string, index: number): Promise<boolean> {
    this.chosen.push([menuId, index])
    this.actions.push(`choose:${menuId}:${index}`)
    if (this.chooseAnswer) this.advance()
    return this.chooseAnswer
  }
  async sleep(ms: number): Promise<void> {
    this.slept.push(ms)
  }
  keyActions(): string[] {
    return this.actions.filter((a) => !a.startsWith('sleep'))
  }
}

// ---- host ---------------------------------------------------------------------------------------
export type FakeTimer = { kind: 'once' | 'every'; fn: () => void; ms: number; due: number; cancelled: boolean }

export const SUB = 'claude'
export const OTHER = 'zai'

export const WORDS = {
  afterSubscription: 'carry on (subscription)',
  afterProvider: 'carry on (provider)',
  afterLogin: 'carry on (login)',
  manual: 'continue please',
  manualAfterLogin: 'continue after login',
}

export type Scene = ReturnType<typeof makeWorld>

export function makeWorld(opts: { stored?: unknown } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'resume-test-'))
  const w = {
    dir,
    now: T0,
    rand: 0.5,
    sessions: new Map<string, SessionFacts>(),
    stored: (opts.stored ?? []) as unknown,
    saves: [] as Stoppage[][],
    published: [] as string[],
    logs: [] as (string | number)[][],
    timers: [] as FakeTimer[],
    account: { condition: 'fine', beganTime: null, cap: null } as AccountFacts,
    trouble: new Map<string, ProviderTrouble>(),
    sdk: new Set<string>(),
    approvals: new Set<string>(),
    stoppedJobs: new Set<string>(),
    timelines: new Map<string, TimelineItem[]>(),
    terminals: new Map<string, FakeTerminal>(),
    termOf: new Map<string, string>(),
    loginOn: true,
    loginStores: [] as boolean[],
    delivered: [] as { sid: string; text: string }[],
    deliverAnswers: [] as DeliveryOutcome[],
    deliverHook: null as null | (() => Promise<void>),
    clock: new Map<string, number>(),
    settingsPath: join(dir, 'settings.json'),
  }
  const host: ResumeHost = {
    now: () => w.now,
    random: () => w.rand,
    setTimer(fn, ms) {
      const t: FakeTimer = { kind: 'once', fn, ms, due: w.now + ms, cancelled: false }
      w.timers.push(t)
      return { cancel: () => void (t.cancelled = true) }
    },
    every(fn, ms) {
      const t: FakeTimer = { kind: 'every', fn, ms, due: w.now + ms, cancelled: false }
      w.timers.push(t)
      return { cancel: () => void (t.cancelled = true) }
    },
    loadStored: () => w.stored,
    saveStored(entries) {
      const copy = JSON.parse(JSON.stringify(entries)) as Stoppage[]
      w.saves.push(copy)
      w.stored = copy
    },
    session: (id) => w.sessions.get(id) ?? null,
    publish: (id) => void w.published.push(id),
    jobStopped: (id) => w.stoppedJobs.has(id),
    hasOpenApproval: (id) => w.approvals.has(id),
    timeline: (id) => w.timelines.get(id) ?? [],
    isSdkSession: (id) => w.sdk.has(id),
    isSubscription: (p) => p === SUB,
    account: () => w.account,
    providerTrouble: (p) => w.trouble.get(p) ?? null,
    claudeSettingsPath: w.settingsPath,
    loginContinue: () => w.loginOn,
    storeLoginContinue(on) {
      w.loginStores.push(on)
      w.loginOn = on
    },
    words: WORDS,
    machineWord: 'server',
    parseClockPhrase: (s) => w.clock.get(s) ?? null,
    async deliver(session, text) {
      w.delivered.push({ sid: session.id, text })
      if (w.deliverHook) await w.deliverHook()
      return w.deliverAnswers.shift() ?? 'sent'
    },
    terminal(id) {
      const t = w.terminals.get(id)
      if (!t) throw new Error('no fake terminal ' + id)
      return t
    },
    terminalOf: (sid) => w.termOf.get(sid) ?? null,
    readers,
    log: (...parts) => void w.logs.push(parts),
  }

  return {
    w,
    host,
    /** Active one-shot timers. */
    onceTimers: () => w.timers.filter((t) => t.kind === 'once' && !t.cancelled),
    sweeps: () => w.timers.filter((t) => t.kind === 'every' && !t.cancelled),
    advance(ms: number) {
      w.now += ms
    },
    settings(content: string) {
      writeFileSync(w.settingsPath, content)
    },
    addSession(id: string, over: Partial<SessionFacts> = {}): SessionFacts {
      const s: SessionFacts = { id, providerId: SUB, cwd: '/tmp/project', state: 'idle', term: null, menu: null, blocked: null, ...over }
      w.sessions.set(id, s)
      return s
    },
    lastSaved(): Stoppage[] {
      return w.saves[w.saves.length - 1] ?? []
    },
  }
}

export function block(kind: Block['kind'], over: Partial<Block> = {}): Block {
  return { kind, text: 'You hit a limit', resetsAt: null, autoResumeAt: null, ...over }
}

/** A complete stored entry with every field of A1. */
export function storedEntry(over: Partial<Stoppage> & { sid: string }): Stoppage {
  return {
    providerId: SUB,
    since: T0 - 10 * MIN,
    kind: 'limit',
    text: 'You hit a limit',
    resetsAt: T0 + HOUR,
    state: 'off',
    at: T0 + HOUR,
    by: 'hypernova',
    why: null,
    rearms: 0,
    createdAt: T0 - 10 * MIN,
    noticed: false,
    noticeAt: 0,
    firedAt: null,
    liftedAt: null,
    ...over,
  }
}

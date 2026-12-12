// Stand-ins for the probe's tests: a host that starts nothing and records every call, and a virtual clock.
import { mkdtempSync, mkdirSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import type { AccountNow, MenuSeen, LlmWeek, PlanBucket, ProbeClock, ProbeHost, SdkLook, KeysSent } from '../../../src/usage/probe/contract.ts'

export const FIXTURES = join(import.meta.dirname, 'fixtures')
export const fixture = (name: string): string => readFileSync(join(FIXTURES, name), 'utf8')

/** Claude Code's welcome header: the lines of a fixture above its `❯ /usage`. */
const welcome = (text: string): string => {
  const lines = text.split('\n')
  return lines.slice(0, lines.findIndex(l => l.startsWith('❯ /usage'))).join('\n')
}
/** Claude Code's start, with its input box (the stand-in's `inputBox` looks for `❯`). */
export const BOX_SCREEN = `${welcome(fixture('max-fable.txt'))}\n${'─'.repeat(100)}\n❯ \n${'─'.repeat(100)}\n`
/** Drawn as a dialog too (`menuOn` sees it), so a probe that didn't know it would give up on it. */
export const TRUST_SCREEN = '\n  DIALOG Accessing workspace|Yes, I Trust This Folder|No, exit\n'
/** A dialog for the stand-in's `menuOn`: `DIALOG <title>|<option>|<option>`. */
export const dialog = (title: string, ...options: string[]): string => `\n  DIALOG ${title}|${options.join('|')}\n`

export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

/** Virtual time: `sleep` moves the clock on at once; timers run when `advance` passes them. */
export class FakeClock implements ProbeClock {
  t: number
  timers: { at: number; every: number | null; f: () => void; gone: boolean }[] = []
  sleeps: number[] = []
  constructor(t = Date.UTC(2026, 9, 19, 4, 30)) {
    this.t = t
  }
  now = (): number => this.t
  sleep = async (ms: number): Promise<void> => {
    this.sleeps.push(ms)
    this.t += ms
    await Promise.resolve()
  }
  every = (ms: number, f: () => void): void => {
    this.timers.push({ at: this.t + ms, every: ms, f, gone: false })
  }
  after = (ms: number, f: () => void): void => {
    this.timers.push({ at: this.t + ms, every: null, f, gone: false })
  }
  /** Moves the clock on by [ms], running the timers that fall due on the way, in order. */
  async advance(ms: number): Promise<void> {
    const end = this.t + ms
    for (;;) {
      const due = this.timers.filter(x => !x.gone && x.at <= end).sort((a, b) => a.at - b.at)[0]
      if (!due) break
      this.t = Math.max(this.t, due.at)
      if (due.every === null) due.gone = true
      else due.at += due.every
      due.f()
      await settle()
    }
    this.t = end
  }
}

/** Lets pending promise callbacks run. */
export async function settle(): Promise<void> {
  for (let i = 0; i < 50; i++) await new Promise<void>(r => setImmediate(r))
}

type Recorded = { name: string; args: unknown[]; t: number }

/** The probe's host, standing in: starts nothing, sends no signal, writes only under its own mkdtemp folder. */
export class FakeHost implements ProbeHost {
  readonly root: string
  folder: string
  statusLineFolder: string
  claudeConfigDir: string
  calls: Recorded[] = []
  logs: string[] = []
  clock: FakeClock

  // What the stand-in does; tests change these.
  claude: string | null = '/stand-in/claude-never-run'
  pid: number | null = 4242
  startThrows: Error | null = null
  /** Screens shown before `/usage` is typed, then after; each read takes the next, the last one stays. */
  boxScreens: (string | null)[] = [BOX_SCREEN]
  rowScreens: (string | null)[] = [fixture('max-fable.txt')]
  /** Screens shown after the Esc (Claude Code back at its prompt); each read takes the next, the last one stays. */
  escScreens: (string | null)[] = [BOX_SCREEN]
  alive = true
  typed: KeysSent = { ok: true }
  endResult = true
  endThrows = false
  sdk: SdkLook = { ok: false, why: 'no sdk here' }
  sdkGate: Promise<void> | null = null
  stale = false
  accountNow: AccountNow = { condition: 'fine', cap: null }
  working = false
  clients = 1
  phones = 1
  broadcast: ((msg: unknown) => void) | null = null

  private reads = 0
  private hasTyped = false
  private escaped = false

  constructor(clock: FakeClock) {
    this.clock = clock
    this.root = mkdtempSync(join(tmpdir(), 'usage-probe-test-'))
    this.folder = join(this.root, 'state', 'usage-probe')
    this.statusLineFolder = join(this.root, 'state', 'statusline')
    this.claudeConfigDir = join(this.root, 'config')
    // One transcript folder exists before the look, one doesn't.
    mkdirSync(join(this.claudeConfigDir, 'projects', 'existing'), { recursive: true })
  }

  cleanup(): void {
    rmSync(this.root, { recursive: true, force: true })
  }

  private rec(name: string, ...args: unknown[]): void {
    this.calls.push({ name, args, t: this.clock.t })
  }
  called(name: string): Recorded[] {
    return this.calls.filter(c => c.name === name)
  }
  names(): string[] {
    return this.calls.map(c => c.name)
  }

  findClaude(): string | null {
    this.rec('findClaude')
    return this.claude
  }
  hideFolder(dir: string): string {
    this.rec('hideFolder', dir)
    mkdirSync(dir, { recursive: true })
    return dir
  }
  transcriptFolders(configDir: string, cwd: string): string[] {
    this.rec('transcriptFolders', configDir, cwd)
    return [join(configDir, 'projects', 'existing'), join(configDir, 'projects', 'new-one')]
  }
  deleteTranscript(configDir: string, cwd: string, sessionId: string, existed: Record<string, boolean>): boolean {
    this.rec('deleteTranscript', configDir, cwd, sessionId, { ...existed })
    return true
  }
  newTerminalId(): string {
    this.rec('newTerminalId')
    return `term-${this.called('newTerminalId').length}`
  }
  startTerminal(o: { id: string; cwd: string; file: string; args: string[]; extraEnv: Record<string, string>; cols: number; rows: number; sessionId: string }): number | null {
    this.rec('startTerminal', { ...o, args: [...o.args], extraEnv: { ...o.extraEnv } })
    if (this.startThrows) throw this.startThrows
    this.reads = 0
    this.hasTyped = false
    this.escaped = false
    return this.pid
  }
  linkTerminal(id: string): void {
    this.rec('linkTerminal', id)
  }
  async terminalScreen(id: string): Promise<{ text: string } | null> {
    this.rec('terminalScreen', id)
    const list = this.escaped ? this.escScreens : this.hasTyped ? this.rowScreens : this.boxScreens
    const text = list[Math.min(this.reads, list.length - 1)]
    this.reads += 1
    return text === null || text === undefined ? null : { text }
  }
  terminalAlive(id: string, pid: number | null): boolean {
    this.rec('terminalAlive', id, pid)
    return this.alive
  }
  async typeInto(id: string, text: string): Promise<KeysSent> {
    this.rec('typeInto', id, text)
    if (this.typed.ok) {
      this.hasTyped = true
      this.reads = 0
    }
    return this.typed
  }
  pressKeys(id: string, keys: string): void {
    this.rec('pressKeys', id, keys)
    if (keys === '\x1b' && !this.escaped) {
      this.escaped = true
      this.reads = 0
    }
  }
  async endTerminal(id: string): Promise<boolean> {
    this.rec('endTerminal', id)
    if (this.endThrows) throw new Error('the end threw')
    return this.endResult
  }
  killProcess(pid: number): void {
    this.rec('killProcess', pid) // records only: never a signal
  }
  inputBox(lines: string[]): unknown {
    return lines.some(l => l.startsWith('❯')) ? { line: lines.findIndex(l => l.startsWith('❯')) } : null
  }
  menuOn(lines: string[]): MenuSeen | null {
    const line = lines.find(l => l.trim().startsWith('DIALOG'))
    if (!line) return null
    const [title, ...options] = line.trim().slice('DIALOG'.length).trim().split('|')
    return { title: title.trim() || null, options: options.filter(Boolean).map(label => ({ label })) }
  }
  async askSdk(folder: string, env: Record<string, string>): Promise<SdkLook> {
    this.rec('askSdk', folder, { ...env })
    if (this.sdkGate) await this.sdkGate
    return this.sdk
  }
  offerPlanWindows(fiveHour: PlanBucket | null, sevenDay: PlanBucket | null, at: number, noFive: boolean): void {
    this.rec('offerPlanWindows', fiveHour, sevenDay, at, noFive)
  }
  offerModelWeeks(...args: [LlmWeek[], number?]): void {
    this.rec('offerModelWeeks', ...args)
  }
  markModelWeeksStale(): void {
    this.rec('markModelWeeksStale')
  }
  setProbeHealth(ok: boolean, since: number | null): void {
    this.rec('setProbeHealth', ok, since)
  }
  usage(): unknown {
    this.rec('usage')
    return { the: 'usage' }
  }
  usageStale(): boolean {
    return this.stale
  }
  account(): AccountNow {
    return this.accountNow
  }
  anythingWorking(): boolean {
    return this.working
  }
  clientCount(): number {
    return this.clients
  }
  phoneCount(): number {
    return this.phones
  }
  onBroadcast(f: (msg: unknown) => void): void {
    this.rec('onBroadcast')
    this.broadcast = f
  }
  log(...parts: unknown[]): void {
    this.logs.push(parts.map(p => (p instanceof Error ? p.message : String(p))).join(' '))
  }
  debugStart(fields: { reason: string }): void {
    this.rec('debugStart', fields)
  }
  debugEnd(fields: { reason: string; ok: boolean; read: string; ms: number }): void {
    this.rec('debugEnd', fields)
  }
}

// An in-memory stand-in for the daemon's CodexHost. Records calls; simulates a little.
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import type { Card, ChatEvent, CodexHost, OwnerAnswer, Parsed, QueueItem, ChatRecord, ChatState } from '../../src/codex/contract.ts'

export type Ask = { card: Card; toolUseId: string | null; signal: AbortSignal; answer(a: OwnerAnswer): void; settled: Promise<OwnerAnswer> }

export type StubHost = CodexHost & {
  sessions: Map<string, ChatRecord>
  chats: Map<string, Parsed>
  sent: ChatEvent[]
  resent: { id: string; evId: string; at: number }[]
  states: { id: string; state: ChatState; activity: string | null | undefined }[]
  logs: string[]
  traces: { area: string; event: string; fields?: object }[]
  broadcasts: any[]
  asks: Ask[]
  settled: string[]
  offHome: Set<string>
  forgotten: string[]
  outputTokens: { id: string; total: number; last: number }[]
  ledger: { turns: any[]; usage: any[]; baselines: any[] }
  codexOn: boolean
  pmDirs: string[]
  shell: string
  events(id: string): ChatEvent[]
  notices(id: string): ChatEvent[]
  nextAsk(ms?: number): Promise<Ask>
  cleanup(): void
}

export function tempDir(prefix = 'codex-test-'): string {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix))
}

export function makeHost(opts: { stateDir?: string; homeDir?: string; codexOn?: boolean } = {}): StubHost {
  const own: string[] = []
  const stateDir = opts.stateDir ?? (() => { const d = tempDir('codex-state-'); own.push(d); return d })()
  const homeDir = opts.homeDir ?? (() => { const d = tempDir('codex-home-'); own.push(d); return d })()
  const sessions = new Map<string, ChatRecord>()
  const chats = new Map<string, Parsed>()
  const askWaiters: ((a: Ask) => void)[] = []
  let noticeN = 0

  const h: StubHost = {
    stateDir, homeDir, appVersion: '9.9.9-test', platform: 'linux',
    sessions, chats,
    sent: [], resent: [], states: [], logs: [], traces: [], broadcasts: [], asks: [], settled: [],
    offHome: new Set(), forgotten: [], outputTokens: [],
    ledger: { turns: [], usage: [], baselines: [] },
    codexOn: opts.codexOn ?? true,
    pmDirs: [],
    shell: '/bin/false',

    readJsonFile<T>(p: string, fallback: T): T {
      try { return JSON.parse(fs.readFileSync(p, 'utf8')) as T } catch { return fallback }
    },
    writeJsonFile(p: string, value: unknown): void {
      const tmp = p + '.tmp-' + process.pid
      fs.writeFileSync(tmp, JSON.stringify(value, null, 2), { mode: 0o600 })
      fs.renameSync(tmp, p)
    },
    clip(text, max) {
      if (text === null || text === undefined) return null
      return text.length > max ? text.slice(0, max - 1) + '…' : text
    },
    keepTail(text) { return text.length > 65536 ? '…\n' + text.slice(-65536) : text },
    maskSecrets(text) { return text.replaceAll('sk-secret', '***') },
    splitPrompt(text) {
      const files: { name: string; path: string; mime: string | null }[] = []
      const kept: string[] = []
      for (const line of text.split('\n')) {
        const m = /^@file (.+)$/.exec(line)
        if (m) {
          const p = m[1]!
          files.push({ name: path.basename(p), path: p, mime: /\.(png|jpe?g|gif)$/i.test(p) ? 'image/png' : null })
        } else kept.push(line)
      }
      return { text: kept.join('\n'), files }
    },
    joinFiles(text, filePaths) { return [text, ...filePaths.map((p) => '@file ' + p)].join('\n') },
    toolRow(id, name, input, ts) {
      return {
        id, kind: 'tool', ts, toolUseId: id, name, summary: h.toolLine(name, input), input,
        status: 'running', output: null, exitCode: null, durationMs: null, diff: null,
        path: typeof input.file_path === 'string' ? input.file_path : null,
      }
    },
    userRow(id, ts, prompt) {
      if (prompt.startsWith('[auto-continue]')) return { id, kind: 'notice', ts, text: 'Continuing.', tone: 'info' }
      const sp = h.splitPrompt(prompt)
      return { id, kind: 'user', ts, text: sp.text, ...(sp.files.length ? { files: sp.files } : {}) }
    },
    toolLine(_name, input) { return String(input.command ?? input.file_path ?? input.pattern ?? input.query ?? '') },
    titleOfPrompt(prompt) { return prompt.trim().split('\n')[0]!.slice(0, 50) },
    queueRows(items: QueueItem[]) { return items.map((i) => ({ id: i.id, text: i.content, at: i.at, clientId: i.clientId })) },
    unsentOf(items: QueueItem[]) { return items.map((i) => ({ text: i.content, clientId: i.clientId })) },

    session(id) { return sessions.get(id) },
    updateSession(id, patch) {
      let r = sessions.get(id)
      if (!r) {
        r = { id, state: 'starting', title: '', cwd: '', queued: 0, model: null }
        sessions.set(id, r)
      }
      Object.assign(r, patch)
      return r
    },
    setState(id, state, activity) {
      h.states.push({ id, state, activity })
      h.updateSession(id, { state, activity: activity ?? null })
    },
    chatOf(id) {
      let c = chats.get(id)
      if (!c) { c = { events: [], byId: new Map() }; chats.set(id, c) }
      return c
    },
    putEvent(id, ev) {
      const c = h.chatOf(id)
      const i = c.events.findIndex((e) => e.id === ev.id)
      if (i >= 0) c.events[i] = ev
      else c.events.push(ev)
      c.byId.set(ev.id, ev)
      h.sent.push(structuredClone({ ...ev, session: id }))
    },
    resendEvent(id, evId) { h.resent.push({ id, evId, at: Date.now() }) },
    setHistory(id, events) {
      const c = h.chatOf(id)
      c.events = [...events]
      c.byId = new Map(events.map((e) => [e.id, e]))
    },
    addNotice(id, text, tone) {
      h.putEvent(id, { id: 'notice:' + ++noticeN, kind: 'notice', ts: Date.now(), text, tone })
    },
    noteOutputTokens(id, total, last) { h.outputTokens.push({ id, total, last }) },
    forgetSession(id) { sessions.delete(id); chats.delete(id); h.forgotten.push(id) },
    takeOffHome(id) { h.offHome.add(id) },
    bringBackOntoHome(id) { h.offHome.delete(id) },
    isOffHome(id) { return h.offHome.has(id) },
    broadcast(message) { h.broadcasts.push(structuredClone(message)) },

    askOwner(card, toolUseId, signal) {
      let answer!: (a: OwnerAnswer) => void
      const settled = new Promise<OwnerAnswer>((resolve) => {
        answer = resolve
        signal.addEventListener('abort', () => resolve({ decision: 'terminal' }), { once: true })
      })
      const ask: Ask = { card, toolUseId, signal, answer, settled }
      h.asks.push(ask)
      for (const w of askWaiters.splice(0)) w(ask)
      return settled
    },
    settleAsksOf(id) { h.settled.push(id) },

    isCodexOn() { return h.codexOn },
    setCodexOn(on) { h.codexOn = on },
    startMode() { return 'default' },

    activity: {
      noteCodexTurn(t) { h.ledger.turns.push(t) },
      noteCodexUsage(u) { h.ledger.usage.push(u) },
      noteCodexBaseline(b) { h.ledger.baselines.push(b) },
    },

    packageManagerDirs() { return h.pmDirs },
    underWsl() { return false },
    onWindowsDrive() { return false },
    loginShell() { return h.shell },

    log(...parts) { h.logs.push(parts.map(String).join(' ')) },
    trace(area, event, fields) { h.traces.push({ area, event, fields }) },
    describeExit(error: any) { return error ? (error.code ?? error.status ?? 'error') : 0 },
    describeArgs(args) { return { sub: args.filter((a) => !a.startsWith('-')).join(' '), flags: args.filter((a) => a.startsWith('-')) } },

    events(id) { return chats.get(id)?.events ?? [] },
    notices(id) { return h.events(id).filter((e) => e.kind === 'notice') },
    nextAsk(ms = 3000) {
      return new Promise<Ask>((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('no approval card came')), ms)
        askWaiters.push((a) => { clearTimeout(timer); resolve(a) })
      })
    },
    cleanup() { for (const d of own) fs.rmSync(d, { recursive: true, force: true }) },
  }
  return h
}

// A stand-in host and a fake SDK query. Nothing here starts a process: the "program path"
// is a made-up file name inside a mkdtemp folder that is never executed.

import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import type {
  Ruling, ApiErrorFacts, Ask, AskOptions, Obstacle, Post, LiveSession, Managed, Parsed, PermissionResult, Provider,
  QueryFn, QueryOptions, UpcomingEntry, RunnerHost, SdkQuery,
} from '../../src/runner/contract.ts'
import { openRunner } from '../../src/runner/core.ts'

export type Recorded = { fn: string; args: unknown[] }

export type Deferred<T = void> = { promise: Promise<T>; resolve: (v: T) => void; reject: (e: unknown) => void }
export function deferred<T = void>(): Deferred<T> {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

/** One step of a scripted stream. */
export type Beat =
  | { msg: unknown }
  | { wait: Promise<unknown> }
  | { throw: unknown }
  | { run: () => void }

export type FakeQueryObject = SdkQuery & {
  interruptCalls: number
  modeCalls: string[]
  extra(): string
}

export type QueryCall = { prompt: string; options: QueryOptions; q: FakeQueryObject }

export type FakeQuery = {
  fn: QueryFn
  calls: QueryCall[]
  /** Scripts for the next calls, in order. With none left, a turn yields one good result. */
  scripts: Beat[][]
  interruptThrows: boolean
  modeThrows: 'sync' | 'async' | false
}

export const OK_RESULT = { type: 'result', subtype: 'success', is_error: false, duration_ms: 5, num_turns: 1, total_cost_usd: 0.01, result: 'done' }

export function fakeQuery(): FakeQuery {
  const fq: FakeQuery = { fn: null as unknown as QueryFn, calls: [], scripts: [], interruptThrows: false, modeThrows: false }
  fq.fn = ({ prompt, options }) => {
    const steps = fq.scripts.shift() ?? [{ msg: OK_RESULT }]
    let interrupted = false
    const interruptSignal = deferred<'interrupted'>()
    const abortSignal = deferred<'aborted'>()
    options.abortController.signal.addEventListener('abort', () => abortSignal.resolve('aborted'))
    if (options.abortController.signal.aborted) abortSignal.resolve('aborted')
    const q: FakeQueryObject = {
      interruptCalls: 0,
      modeCalls: [],
      extra: () => 'more methods',
      async interrupt() {
        q.interruptCalls++
        if (fq.interruptThrows) throw new Error('interrupt failed')
        interrupted = true
        interruptSignal.resolve('interrupted')
      },
      setPermissionMode(mode: string) {
        q.modeCalls.push(mode)
        if (fq.modeThrows === 'sync') throw new Error('mode sync')
        if (fq.modeThrows === 'async') return Promise.reject(new Error('mode async'))
        return Promise.resolve()
      },
      async *[Symbol.asyncIterator]() {
        for (const step of steps) {
          if (options.abortController.signal.aborted) throw new Error('Claude Code process aborted by user')
          if (interrupted) {
            yield { type: 'result', subtype: 'error_during_execution', is_error: true }
            return
          }
          if ('msg' in step) yield step.msg
          else if ('throw' in step) throw step.throw
          else if ('run' in step) step.run()
          else {
            const r = await Promise.race([step.wait.then(() => 'go' as const), interruptSignal.promise, abortSignal.promise])
            if (r === 'aborted') throw new Error('Claude Code process aborted by user')
            if (r === 'interrupted') {
              yield { type: 'result', subtype: 'error_during_execution', is_error: true }
              return
            }
          }
        }
      },
    }
    fq.calls.push({ prompt, options, q })
    return q
  }
  return fq
}

export type TestHost = RunnerHost & {
  calls: Recorded[]
  dir: string
  program: string
  sessions: Map<string, LiveSession & Record<string, unknown>>
  managed: Map<string, Managed>
  parsed: Map<string, Parsed>
  existing: Set<string>
  providers: Map<string, Provider>
  env: Record<string, string | undefined>
  fq: FakeQuery
  answers: Array<Ruling | unknown>
  asks: Ask[]
  /** Overridable behaviours. */
  claudePath: string | null
  rootBlocked: boolean
  sdkError: unknown
  mcp: { settings: string; strict: boolean }
  traces: Array<{ program: string; fields: unknown; ends: number[] }>
  why: { sdk: unknown; suggestions: unknown; rules: unknown; throws: boolean }
  attachment: boolean
  launchers: Set<string>
  /** What the stand-in `contextPct` answers (a number, or a function of its arguments), and whether it throws instead. */
  context: { answer: number | ((id: string, model: string | null, used: number) => number); throws: boolean }
  of(fn: string): unknown[][]
  events(id: string): Post[]
  cleanup(): void
}

/** A server-like host with everything in memory; every call recorded. */
export function makeHost(): TestHost {
  const dir = mkdtempSync(join(tmpdir(), 'runner-test-'))
  const calls: Recorded[] = []
  const rec = (fn: string, args: unknown[]) => calls.push({ fn, args })
  const fq = fakeQuery()

  const h = {} as TestHost
  Object.assign(h, {
    calls,
    dir,
    program: join(dir, 'bin', 'not-a-real-program'),
    sessions: new Map(),
    managed: new Map(),
    parsed: new Map(),
    existing: new Set<string>(),
    providers: new Map<string, Provider>([
      ['anthropic', { id: 'anthropic', kind: 'anthropic' }],
      ['or', { id: 'or', kind: 'openrouter', key: 'k' }],
      ['gone', { id: 'gone', kind: 'custom', removed: true }],
    ]),
    env: { PATH: '/usr/bin', HOME: join(dir, 'home'), CLAUDECODE: '1', ANTHROPIC_MODEL: 'x', EMPTY: undefined },
    fq,
    answers: [],
    asks: [],
    claudePath: 'program',
    rootBlocked: false,
    sdkError: null,
    mcp: { settings: '{"mcpServers":{}}', strict: true },
    traces: [],
    why: { sdk: null, suggestions: null, rules: { from: 'rules' }, throws: false },
    attachment: false,
    launchers: new Set(['Task', 'Agent', 'Workflow']),
    context: { answer: 0, throws: false },

    machine: 'server',
    removedText: 'This provider was removed.',
    awayMessage: 'Nobody answered in time.',

    baseEnv() {
      rec('baseEnv', [])
      return h.env
    },
    findClaude() {
      rec('findClaude', [])
      return h.claudePath === 'program' ? h.program : h.claudePath
    },
    exists(path: string) {
      rec('exists', [path])
      return h.existing.has(path)
    },
    bypassBlockedByRoot() {
      return h.rootBlocked
    },
    log(...parts: unknown[]) {
      rec('log', parts)
    },
    traceTurn(program: string, fields: unknown) {
      const tr = { program, fields, ends: [] as number[] }
      h.traces.push(tr)
      rec('traceTurn', [program, fields])
      return (code: number) => {
        tr.ends.push(code)
      }
    },
    async loadQuery() {
      rec('loadQuery', [])
      if (h.sdkError) throw h.sdkError
      return fq.fn
    },
    getManaged(id: string) {
      return h.managed.get(id)
    },
    saveManaged(m: Managed) {
      rec('saveManaged', [structuredClone(m)])
      h.managed.set(m.id, structuredClone(m))
    },
    getProvider(id: string | null | undefined) {
      return h.providers.get(id ?? 'anthropic') ?? { id: String(id), kind: 'custom', removed: true }
    },
    useProvider(id: string | null | undefined) {
      const p = h.getProvider(id)
      if (p.removed) throw Object.assign(new Error('no such provider'), { status: 404, code: 'no_provider' })
      return p
    },
    providerEnv(p: Provider) {
      return p.kind === 'openrouter' ? { ANTHROPIC_BASE_URL: 'https://openrouter.example', PROVIDER: p.id } : { PROVIDER: p.id }
    },
    getSession(id: string) {
      return h.sessions.get(id)
    },
    upsertSession(id: string, patch: Record<string, unknown>) {
      rec('upsertSession', [id, patch])
      const s = h.sessions.get(id) ?? { transcriptPath: join(dir, 'transcripts', id + '.jsonl') }
      Object.assign(s, patch)
      h.sessions.set(id, s)
    },
    setState(id: string, state: string, activity?: string | null) {
      rec('setState', [id, state, activity])
      const s = h.sessions.get(id)
      if (!s) return
      s.state = state
      if (activity !== undefined) s.activity = activity
      if (state === 'idle') s.activity = null
    },
    ensureParsed(s: LiveSession) {
      const id = [...h.sessions.entries()].find(([, v]) => v === s)?.[0] ?? '?'
      let p = h.parsed.get(id)
      if (!p) {
        p = { events: [], byId: new Map() }
        h.parsed.set(id, p)
      }
      return p
    },
    putEvent(id: string, ev: Post) {
      rec('putEvent', [id, ev])
      const s = h.sessions.get(id)
      if (!s) return
      const p = h.ensureParsed(s)
      const i = p.events.findIndex((e) => e.id === ev.id)
      if (i >= 0) p.events[i] = ev
      else p.events.push(ev)
      p.byId.set(ev.id, ev)
    },
    emitEvent(id: string, eventId: string) {
      rec('emitEvent', [id, eventId])
    },
    dropEvent(id: string, eventId: string) {
      rec('dropEvent', [id, eventId])
      const p = h.parsed.get(id)
      if (!p) return
      const i = p.events.findIndex((e) => e.id === eventId)
      if (i >= 0) p.events.splice(i, 1)
      p.byId.delete(eventId)
    },
    notice(id: string, text: string, tone: string) {
      rec('notice', [id, text, tone])
    },
    seedFrom(id: string, parentId: string) {
      rec('seedFrom', [id, parentId])
    },
    blockSession(id: string, b: Obstacle) {
      rec('blockSession', [id, b])
    },
    setBlocked(id: string, b: unknown, at: number) {
      rec('setBlocked', [id, b, at])
    },
    sessionHealthy(id: string, at: number, model: string) {
      rec('sessionHealthy', [id, at, model])
    },
    contextPct(id: string, model: string | null, used: number) {
      rec('contextPct', [id, model, used])
      if (h.context.throws) throw new Error('no context window')
      const a = h.context.answer
      return typeof a === 'function' ? a(id, model, used) : a
    },
    offerUsage(five: unknown, seven: unknown, at: number) {
      rec('offerUsage', [five, seven, at])
    },
    startTool(id: string, toolUseId: string, name: string, input: Record<string, unknown>) {
      rec('startTool', [id, toolUseId, name, input])
      const ev: Post = { id: toolUseId, kind: 'tool', ts: Date.now(), name, input, status: 'running' }
      h.putEvent(id, ev)
      return { summary: 'sum(' + name + ')' }
    },
    sdkTask(id: string, message: unknown) {
      rec('sdkTask', [id, message])
    },
    agentLabel(id: string, agentId: string) {
      return 'Agent ' + agentId
    },
    applyLinks(id: string, links: unknown[]) {
      rec('applyLinks', [id, links])
    },
    trimText(text: string | null | undefined, max: number) {
      if (text == null) return null
      const t = text.trim()
      return t ? t.slice(0, max) : null
    },
    promptTitle(prompt: string) {
      return prompt.split('\n')[0] ?? ''
    },
    userEvent(eventId: string, ts: number, prompt: string): Post {
      if (prompt.startsWith('[[files]]')) return { id: eventId, kind: 'user', ts, text: prompt.slice(9), files: ['a.png'] }
      if (prompt.startsWith('[[other]]')) return { id: eventId, kind: 'other', ts, text: prompt }
      return { id: eventId, kind: 'user', ts, text: prompt }
    },
    typedCommand(text: string) {
      return text.startsWith('/') || text.startsWith('!') ? { command: text.split(' ')[0] } : null
    },
    queueView(entries: UpcomingEntry[]) {
      return entries.map((e) => ({ id: e.id, text: e.content }))
    },
    unsentPrompts(entries: UpcomingEntry[]) {
      return entries.map((e) => ({ text: e.content, clientId: e.clientId }))
    },
    toolSummary(name: string, input: Record<string, unknown>) {
      return `${name}(${Object.keys(input).join(',')})`
    },
    feedAssistantBlock(p: Parsed, messageId: string, block: unknown, ts: number) {
      rec('feedAssistantBlock', [messageId, block, ts])
      const b = block as { type?: string; text?: string; thinking?: string }
      if (b.type === 'text') {
        const ev: Post = { id: 't:' + messageId, kind: 'assistant', ts, text: b.text }
        const old = p.byId.get(ev.id)
        if (old) Object.assign(old, ev)
        else {
          p.events.push(ev)
          p.byId.set(ev.id, ev)
        }
      }
    },
    applyToolResult(ev: Post, block: unknown, toolUseResult: unknown, ts: number) {
      rec('applyToolResult', [ev.id, block, toolUseResult, ts])
      ev.status = 'done'
    },
    resultLinks(ev: Post, toolUseId: string, toolUseResult: unknown, ts: number, script: string | undefined, content: unknown) {
      rec('resultLinks', [ev.id, toolUseId, toolUseResult, ts, script, content])
      return [{ link: toolUseId, script }]
    },
    isLauncher(toolName: string) {
      return h.launchers.has(toolName)
    },
    classifyApiError(facts: ApiErrorFacts): Obstacle {
      rec('classifyApiError', [facts])
      return { kind: 'k:' + facts.error, tone: 'error', text: 'blocked: ' + facts.error, facts }
    },
    cleanText(text: string, max: number) {
      return text.trim().slice(0, max)
    },
    async requestApproval(ask: Ask, toolUseId: string | null, signal: AbortSignal | undefined, away: 'never') {
      rec('requestApproval', [ask, toolUseId, signal, away])
      h.asks.push(ask)
      return (h.answers.shift() ?? { decision: 'deny' }) as Ruling
    },
    readsAttachment(toolName: string, input: Record<string, unknown>) {
      rec('readsAttachment', [toolName, input])
      return h.attachment
    },
    attachmentReadInput(id: string, input: Record<string, unknown>) {
      return { ...input, file_path: '/attachments/' + id + '/a.png' }
    },
    suggestedRules(suggestions: unknown) {
      return Array.isArray(suggestions) ? suggestions.map((s) => 'rule:' + String((s as { r?: string }).r)) : []
    },
    suggestedScope(suggestions: unknown) {
      return Array.isArray(suggestions) && suggestions.length ? 'project' : null
    },
    alwaysUpdates(suggestions: unknown, choice: unknown) {
      return [{ always: suggestions, choice }]
    },
    sessionRule(toolName: string) {
      return [{ session: toolName }]
    },
    sessionAllowedTools(_id: string) {
      return ['Read', 'Grep']
    },
    sessionAlwaysRules(_id: string) {
      return ['Grep', 'Bash(ls:*)']
    },
    whyFromSdk(opts: AskOptions) {
      rec('whyFromSdk', [opts])
      if (h.why.throws) throw new Error('why broke')
      return h.why.sdk
    },
    whyFromSuggestions(s: unknown) {
      rec('whyFromSuggestions', [s])
      return h.why.suggestions
    },
    whyFromRules(toolName: string, input: Record<string, unknown>, mode: string | null, cwd: string, rules: unknown) {
      rec('whyFromRules', [toolName, input, mode, cwd, rules])
      return h.why.rules
    },
    rulesInEffect(cwd: string, own: { allow: string[] }) {
      rec('rulesInEffect', [cwd, own])
      return { cwd, own }
    },
    async approvedMcp(cwd: string) {
      rec('approvedMcp', [cwd])
      return h.mcp
    },

    of(fn: string) {
      return calls.filter((c) => c.fn === fn).map((c) => c.args)
    },
    events(id: string) {
      return h.parsed.get(id)?.events ?? []
    },
    cleanup() {
      rmSync(dir, { recursive: true, force: true })
    },
  })
  return h
}

/** Let promises and timers settle until no turn runs for the session (or give up). */
export async function settle(isRunning: (id: string) => boolean, id: string): Promise<void> {
  const deadline = performance.now() + 2000
  for (let i = 0; i < 100000 && performance.now() < deadline; i++) {
    if (!isRunning(id)) {
      // a few more ticks for trailing work
      for (let j = 0; j < 5; j++) await new Promise((r) => setImmediate(r))
      return
    }
    await new Promise((r) => (i % 50 === 49 ? setTimeout(r, 1) : setImmediate(r)))
  }
  throw new Error('turn never ended')
}

export async function ticks(n = 20): Promise<void> {
  for (let i = 0; i < n; i++) await new Promise((r) => setImmediate(r))
}

/** A host, a runner and one ready session (provider 'anthropic' unless given). */
export function setup(opts: { providerId?: string } = {}) {
  const host = makeHost()
  const runner = openRunner(host)
  return { host, runner, fq: host.fq }
}

/** Make a session record by hand (no prompt). */
export function addSession(host: TestHost, id: string, m: Partial<Managed> = {}): void {
  host.managed.set(id, { id, cwd: join(host.dir, 'proj'), providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1, ...m })
  host.sessions.set(id, { transcriptPath: join(host.dir, 'transcripts', id + '.jsonl'), permissionMode: m.permissionMode ?? 'default' })
}

export type { PermissionResult }

/** A stand-in host for the tests: records every call, starts nothing, touches only its own mkdtemp folder. */
import { mkdirSync, rmSync, existsSync, statSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { scratchDir } from '../helpers/e2e.ts'
import type { SendHost, SessionRec, Managed, KeysSent, AskTyped, CodexLlm, Provider, LlmChoice } from '../../src/http/send.ts'
import { Refusal } from '../../src/http/kit.ts'

export type CallRec = { name: string; args: unknown[] }

export type Stand = {
  host: SendHost
  dir: string
  projects: string
  calls: CallRec[]
  /** The calls made to `name`, their arguments. */
  called(name: string): unknown[][]
  sessions: Map<string, SessionRec>
  managed: Map<string, Managed>
  terms: Map<string, string>
  drifted: Set<string>
  jobs: Map<string, string>
  pending: Set<string>
  live: Set<string>
  restarting: Set<string>
  sdk: Set<string>
  codex: Set<string>
  switched: Map<string, string>
  cleared: Map<string, string>
  rebuilding: Set<string>
  heldList: { id: string; session: string; text: string; clientId: string | null }[]
  flags: { shared: boolean; hooks: boolean; agentsOn: boolean; root: boolean; claudeHere: boolean; codexInstalled: boolean; sdkMissing: boolean; ranAsJob: boolean }
  providers: Provider[]
  models: Record<string, LlmChoice[]>
  codexModels: CodexLlm[]
  /** Change 9: what the stand-in `trustWorkspace` throws (each call is recorded); null: it trusts. */
  trust: { refusal: Refusal | null }
  /** A session in the wire's names, as the host now gives it (`ref`, `condition`, `workFolder`…). */
  addSession(s: Partial<SessionRec> & { ref: string }): SessionRec
  /** A file in the attachments folder. */
  attachment(name: string): string
  /** A transcript file for a session. */
  transcript(id: string): string
  cleanup(): void
}

let counter = 0

export function makeStand(): Stand {
  const dir = scratchDir('send-test-', false)
  const projects = join(dir, 'projects')
  const attachDir = join(dir, 'attach')
  mkdirSync(projects)
  mkdirSync(attachDir)
  mkdirSync(join(dir, 'transcripts'))
  const calls: CallRec[] = []
  const rec = (name: string, ...args: unknown[]) => { calls.push({ name, args }) }
  const sessions = new Map<string, SessionRec>()
  const managed = new Map<string, Managed>()
  const terms = new Map<string, string>()
  const drifted = new Set<string>()
  const jobs = new Map<string, string>()
  const pending = new Set<string>()
  const live = new Set<string>()
  const restarting = new Set<string>()
  const sdk = new Set<string>()
  const codex = new Set<string>()
  const switched = new Map<string, string>()
  const cleared = new Map<string, string>()
  const rebuilding = new Set<string>()
  const heldList: Stand['heldList'] = []
  const flags = { shared: true, hooks: true, agentsOn: false, root: false, claudeHere: true, codexInstalled: true, sdkMissing: false, ranAsJob: true }
  const providers: Provider[] = [
    { ref: 'anthropic', handle: 'Anthropic', category: 'anthropic' },
    { ref: 'or', handle: 'OpenRouter', category: 'openrouter' },
  ]
  const models: Record<string, LlmChoice[]> = {
    anthropic: [{ setTo: null, llm: 'claude-default' }, { setTo: 'opus', llm: 'claude-opus' }, { setTo: 'sonnet' }],
    or: [{ setTo: null, llm: 'or-default', cost: { input: 1, output: 2 } }, { setTo: 'free-one', llm: 'free/one', cost: { input: 0, output: 0 } }, { setTo: 'paid-one', llm: 'paid/one', cost: { input: 3, output: 4 } }],
  }
  const codexModels: CodexLlm[] = [
    { setTo: 'gpt-a', handle: 'GPT A', isUsual: true, thinkingLevels: ['low', 'medium', 'high'] },
    { setTo: 'gpt-b', handle: 'GPT B', isUsual: false, thinkingLevels: ['medium'] },
  ]
  const trust: Stand['trust'] = { refusal: null }
  const next = (p: string) => `${p}${++counter}`

  const host: SendHost = {
    now: () => 1_000_000,
    machine: 'Mac',
    claudeAgentsOn: () => flags.agentsOn,
    exists: (p) => existsSync(p),
    isDir: (p) => { try { return statSync(p).isDirectory() } catch { return false } },
    getSession: (id) => sessions.get(id),
    sessionView: (id) => { const s = sessions.get(id); return s ? { ref: s.ref, condition: s.condition, llm: s.llm ?? null } : undefined },
    upsertSession: (id, patch) => {
      rec('upsertSession', id, patch)
      const s = sessions.get(id)
      if (s) Object.assign(s, patch)
    },
    pendingApproval: (id) => pending.has(id),
    isLiveTerminal: (id) => live.has(id),
    isRestarting: (id) => restarting.has(id),
    markRestarting: (id, pid, ms) => { rec('markRestarting', id, pid, ms); restarting.add(id) },
    clearRestarting: (id) => { rec('clearRestarting', id); restarting.delete(id) },
    resolveSession: (id) => rec('resolveSession', id),
    endSessionAgents: (id) => rec('endSessionAgents', id),
    noteEffortSet: (id) => rec('noteEffortSet', id),
    putEvent: (id, ev) => rec('putEvent', id, ev),
    switchedTo: (id) => switched.get(id) ?? null,
    undelete: (id) => rec('undelete', id),
    isSdk: (id) => sdk.has(id),
    isCodex: (id) => codex.has(id),
    getManaged: (id) => managed.get(id),
    saveManaged: (m) => { rec('saveManaged', m); managed.set(m.id, m) },
    setManagedProvider: (id, p) => { rec('setManagedProvider', id, p); const m = managed.get(id); if (m) m.providerId = p },
    needSdk: async () => { rec('needSdk'); if (flags.sdkMissing) throw new Refusal(409, 'agent_kit_absent', 'The SDK isn’t installed.') },
    runPrompt: (id, text, clientId) => { rec('runPrompt', id, text, clientId); return false },
    createRun: (o) => { rec('createRun', o); return next('run') },
    runIsBusy: () => false,
    setRunEffort: (id, e) => { rec('setRunEffort', id, e); return 'now' },
    prepareFork: (id, cwd, p, title) => { rec('prepareFork', id, cwd, p, title); return next('pf') },
    sharedTerminalsAvailable: async () => flags.shared,
    hooksInstalled: () => flags.hooks,
    termOf: (id) => terms.get(id) ?? null,
    attachDrifted: (term) => drifted.has(term),
    agentJobOf: (id) => jobs.get(id) ?? null,
    attachAgentsTerm: async (id, cwd, job) => { rec('attachAgentsTerm', id, cwd, job); return 'jt-' + job },
    ranAsJob: async () => flags.ranAsJob,
    createSharedTerminal: (o) => { rec('createSharedTerminal', o); return (o.resume as string | undefined) ?? next('st') },
    createAgentsJob: async (o) => { rec('createAgentsJob', o); if (o.resume) { jobs.set(o.resume, 'job-' + o.resume); return o.resume } return next('job') },
    typeInto: async (term, text, replace, clientId): Promise<KeysSent> => { rec('typeInto', term, text, replace, clientId); return { ok: true } },
    pressKeys: (term, keys) => rec('pressKeys', term, keys),
    typeContinue: async (io, text) => { rec('typeContinue', text); io.keys('\x15'); await io.sleep(1); return io.type(text) },
    continueText: () => 'continue please',
    typeAsking: async (term, kind, command, confirm): Promise<AskTyped> => { rec('typeAsking', term, kind, command, confirm); return { typed: { ok: true }, asked: null } },
    endTermAndWait: async (term) => { rec('endTermAndWait', term); return true },
    termChildPid: () => 4242,
    scanTerms: () => rec('scanTerms'),
    promptCodex: async (id, text, clientId) => { rec('promptCodex', id, text, clientId); return { queued: false } },
    resumeCodex: async (id) => rec('resumeCodex', id),
    codexModels: async () => codexModels,
    setCodexModel: (id, model, effort) => { rec('setCodexModel', id, model, effort); return 'now' },
    isCodexMode: (m) => m === 'read-only' || m === 'workspace-write',
    codexInstalled: () => flags.codexInstalled,
    claudeHere: () => flags.claudeHere,
    createCodexSession: async (o) => { rec('createCodexSession', o); return next('cx') },
    findProvider: (id) => providers.find(p => p.ref === id) ?? null,
    getProvider: (id) => providers.find(p => p.ref === id) ?? providers[0]!,
    listModels: async (pid) => [{ llms: models[pid] ?? [] }],
    isClaudeEffort: (v): v is string => typeof v === 'string' && ['low', 'medium', 'high', 'xhigh', 'max'].includes(v),
    bypassBlockedByRoot: () => flags.root,
    allowedPath: (p) => { const r = resolve(projects, p); return r.startsWith(projects + '/') ? r : null },
    folderOpens: async (p) => (p.endsWith('guarded') ? { code: 'folder_guarded', message: 'The system guards that folder.' } : null),
    trustWorkspace: async (folder) => { rec('trustWorkspace', folder); if (trust.refusal) throw trust.refusal },
    createProject: (name, git) => { rec('createProject', name, git); const p = join(projects, name); mkdirSync(p, { recursive: true }); return { path: p } },
    attachDir,
    attachmentFile: (p) => existsSync(p),
    withAttachments: (text, files) => (files.length ? `${text}\n[files: ${files.join(', ')}]` : text),
    hold: (id, text, clientId) => { const h = { id: next('h'), session: id, text, clientId }; heldList.push(h); rec('hold', id, text, clientId); return { id: h.id } },
    heldCount: (id) => heldList.filter(h => h.session === id).length,
    rebuildingQueue: (id) => rebuilding.has(id),
    kickHeld: (id) => rec('kickHeld', id),
    isImmediateCommand: (t) => t === '/btw' || t.startsWith('/btw ') || t === '/status',
    waitsInQueue: (t) => t.startsWith('/') && !t.startsWith('/btw'),
    splitCommand: (t) => { const m = /^(\/[a-z-]+)\s+(\S[\s\S]*)$/.exec(t); return m ? { command: m[1]!, words: m[2]! } : null },
    clearedTo: (id) => cleared.get(id) ?? id,
    noteCleared: (id) => rec('noteCleared', id),
    unnoteCleared: (id) => rec('unnoteCleared', id),
    wentOn: (id) => id,
    noteInbound: (call, via) => rec('noteInbound', call, via),
  }

  const stand: Stand = {
    host, dir, projects, calls,
    called: (name) => calls.filter(c => c.name === name).map(c => c.args),
    sessions, managed, terms, drifted, jobs, pending, live, restarting, sdk, codex, switched, cleared, rebuilding, heldList,
    flags, providers, models, codexModels, trust,
    addSession(s) {
      const cwd = join(projects, 'p-' + s.ref)
      mkdirSync(cwd, { recursive: true })
      const full: SessionRec = { condition: 'resting', workFolder: cwd, transcriptPath: join(dir, 'transcripts', s.ref + '.jsonl'), upcoming: [], ...s }
      sessions.set(full.ref, full)
      return full
    },
    attachment(name) { const p = join(attachDir, name); writeFileSync(p, 'x'); return p },
    transcript(id) { const p = join(dir, 'transcripts', id + '.jsonl'); writeFileSync(p, '{}\n'); return p },
    cleanup() { rmSync(dir, { recursive: true, force: true }) },
  }
  return stand
}

/** Runs `fn` expecting a refusal with this status and code (and, when given, these words and extra). */
export async function refused(fn: () => unknown, status: number, code: string, message?: string, extra?: Record<string, unknown>): Promise<Refusal> {
  try {
    await fn()
  } catch (e) {
    const r = e as Refusal
    if (r.status !== status || r.code !== code) throw new Error(`expected ${status} ${code}, got ${r.status} ${r.code}: ${r.message}`)
    if (message !== undefined && r.message !== message) throw new Error(`expected words ${JSON.stringify(message)}, got ${JSON.stringify(r.message)}`)
    if (extra !== undefined) {
      const got = JSON.stringify(r.extra ?? null)
      if (got !== JSON.stringify(extra)) throw new Error(`expected extra ${JSON.stringify(extra)}, got ${got}`)
    }
    return r
  }
  throw new Error(`expected ${status} ${code}, but it went through`)
}

export const noSleep = { sleep: async () => {} }

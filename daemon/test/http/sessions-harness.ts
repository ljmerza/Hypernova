// A stand-in host that starts nothing and records every call, and a small loopback front door.
import { mkdtempSync, rmSync } from 'node:fs'
import { createServer, request, type Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { answer, bodyJson, type Exchange } from '../../src/http/kit.ts'
import { openSessionRoutes, type Deferred, type Post, type SessionRec, type SessionsHost } from '../../src/http/sessions.ts'

export type Logged = { name: string; args: unknown[] }

/** An error like the host's own refusals: a numeric status, a code, a message, maybe an extra. */
export class HostRefusal extends Error {
  status: number
  code: string
  extra?: Record<string, unknown>
  constructor(status: number, code: string, message: string, extra?: Record<string, unknown>) {
    super(message)
    this.status = status
    this.code = code
    if (extra) this.extra = extra
  }
}

/** The store's own error, recognised by deferredRefusal. */
export class StoreError extends Error {
  code: string
  constructor(code: string, message: string) {
    super(message)
    this.code = code
  }
}

export type Double = {
  host: SessionsHost
  calls: Logged[]
  sessions: Map<string, SessionRec>
  evs: Map<string, Post[]>
  dir: string
  /** Replaces one host function (or field) for this test. */
  set<K extends keyof SessionsHost>(k: K, v: SessionsHost[K]): void
  /** The recorded calls of one host function. */
  of(name: string): unknown[][]
  addSession(rec: Partial<SessionRec> & { ref: string }): SessionRec
}

export function makeFake(dir: string): Double {
  const calls: Logged[] = []
  const sessions = new Map<string, SessionRec>()
  const evs = new Map<string, Post[]>()
  const deferredItems: Deferred[] = []
  // Renames kept waiting for the session's prompt (Change 8), by session.
  const waitingRenames = new Map<string, string>()
  let paused = false
  let nextDeferred = 1

  const store = {
    list: (sessionId?: string) => deferredItems.filter(i => sessionId === undefined || i['sessionId'] === sessionId),
    paused: () => paused,
    pauseAll: (on: boolean) => { paused = on },
    add: (o: { sessionId?: unknown; newSession?: unknown; text: unknown; when: unknown }) => {
      if (typeof o.text !== 'string' || o.text === '') throw new StoreError('bad_text', 'store words')
      const item: Deferred = { id: `d${nextDeferred++}`, ...o }
      deferredItems.push(item)
      return item
    },
    edit: (id: string, o: { text?: unknown; when?: unknown; newSession?: unknown }) => {
      const item = deferredItems.find(i => i.id === id)
      if (!item) throw new StoreError('not_found', 'gone')
      Object.assign(item, o)
      return item
    },
    cancel: (id: string) => {
      const i = deferredItems.findIndex(x => x.id === id)
      if (i < 0) return false
      deferredItems.splice(i, 1)
      return true
    },
    retry: (id: string) => {
      const item = deferredItems.find(i => i.id === id)
      if (!item) throw new StoreError('not_found', 'gone')
      return item
    },
  }

  const base: SessionsHost = {
    machine: 'Mac',
    claudeAgentsOn: () => false,
    log: () => {},
    broadcast: () => {},
    getSession: id => sessions.get(id),
    listSessions: () => [...sessions.values()],
    sessionView: id => ({
      view: id, heading: sessions.get(id)?.['heading'] ?? null, askMode: sessions.get(id)?.askMode ?? null,
      // Only while a rename waits, so every other view keeps its shape.
      ...(waitingRenames.has(id) ? { waitingName: waitingRenames.get(id) } : {}),
    }),
    upsertSession: (id, patch) => {
      const rec = sessions.get(id)
      if (rec) Object.assign(rec, patch)
    },
    events: rec => evs.get(rec.ref) ?? [],
    tail: (text, max) => '…' + text.slice(-max),
    pendingApproval: () => false,
    isLiveTerminal: () => false,
    isSdk: () => false,
    isCodex: id => sessions.get(id)?.backendRef === 'codex',
    isCodexMode: mode => mode === 'read-only' || mode === 'workspace-write',
    getManagedModel: () => null,
    removeFromHome: () => {},
    backgroundRunning: () => false,
    termOf: () => null,
    attachDrifted: () => false,
    agentJobOf: () => null,
    attachAgentsTerm: async () => null,
    endTermAndWait: async () => true,
    agentJobCommand: async () => ({ ok: true, said: '' }),
    pressKeys: () => {},
    answerMenu: async () => ({ ok: true }),
    switchTermMode: async () => ({ ok: true }),
    terminalTicket: (term, deviceId) => `tk-${term}-${deviceId}`,
    openOnComputer: async term => ({ opened: term }),
    interruptRun: async () => {},
    setRunMode: async () => 'now',
    ensureCodexHistory: async () => {},
    renameCodex: async () => true,
    interruptCodex: async () => {},
    removeCodex: async () => {},
    openCodexTerminal: async id => `cx-${id}`,
    setCodexMode: () => 'next_turn',
    codexSessionUsage: rec => ({ codex: rec.ref }),
    promptSession: async id => ({ id, queued: false }),
    restartShared: async () => {},
    renameWaits: () => false,
    holdRename: (id, name) => { waitingRenames.set(id, name) },
    renamed: (id, name) => {
      waitingRenames.delete(id)
      const rec = sessions.get(id)
      if (rec) rec['heading'] = name
    },
    checkScheduledStart: ns => ({ checked: ns }),
    attachedFiles: () => [],
    continuesIn: id => id,
    tooLate: () => {},
    sharedTerminals: async () => true,
    sessionMcp: async cwd => ({ servers: [], cwd }),
    sessionMcpLive: async () => ({ live: true }),
    sessionMcpTools: async (_id, name) => ({ tools: [], name }),
    sessionMcpAct: async () => ({ response: { engine: 'claude' }, ending: 'finished' }),
    listAgents: id => ({ agents: [], id }),
    validAgentId: id => /^[a-f0-9]{1,32}$/.test(id),
    agentEvents: (_id, agentId) => ({ events: [], agentId }),
    sessionUsage: rec => ({ llm: rec.llm ?? null }),
    todosOf: () => null,
    rewindTo: async (_rec, eventId, shared) => ({ rewound: eventId, shared }),
    changesOf: async (_cwd, wrote, all) => ({ wrote, all }),
    diffOf: async (_cwd, path) => ({ diff: path }),
    toolPath: (_name, input) => {
      const p = (input as { file_path?: unknown } | null)?.file_path
      return typeof p === 'string' ? p : null
    },
    previewSwitch: async (_id, to, context) => ({ to, context }),
    commitSwitch: async (id, body) => ({ switched: id, body }),
    setAutoContinue: async () => {},
    blockedList: () => [],
    retryBlocked: async (id, _bid, send) => send(id, 'again'),
    dismissBlocked: () => true,
    asideOf: () => null,
    askAside: async (_id, question) => ({ question }),
    sessionRules: () => [],
    rulesInEffect: (_cwd, session) => ({ settingFiles: [{ layer: 'session', allow: session.allow, ask: [], deny: [] }] }),
    maskRule: rule => rule.replace(/(token=)[^\s)]+/g, '$1•••'),
    allowSeveral: (_id, ids) => ({ granted: ids, vanished: [] }),
    readAlwaysChoice: () => ({ scope: 'project' }),
    answerApproval: () => true,
    noteDecision: () => {},
    holdsIt: () => true,
    editHeld: () => 'ok',
    setHeldEditing: () => 'ok',
    removeHeld: () => 'ok',
    takeFromQueue: async () => ({ ok: true }),
    deferred: () => store,
    // The wire's shape of a store item (the store keeps its own names).
    deferredView: item => ({
      ref: item.id, chatRef: item['sessionId'] ?? null, startChat: item['newSession'] ?? null,
      content: item['text'], schedule: item['when'], documents: [],
    }),
    editedText: (_item, text, files) => ({ edited: text, files }),
    sendNow: id => {
      const item = deferredItems.find(i => i.id === id)
      if (!item) throw new StoreError('not_found', 'gone')
      return item
    },
    withAttachments: (text, files) => `${text}\n[${files.join(', ')}]`,
    deferredRefusal: e => (e instanceof StoreError ? { code: e.code, message: e.message } : null),
  }

  const over: Partial<Record<keyof SessionsHost, unknown>> = {}
  const host = {} as SessionsHost
  for (const key of Object.keys(base) as (keyof SessionsHost)[]) {
    Object.defineProperty(host, key, {
      enumerable: true,
      get() {
        const v = key in over ? over[key] : base[key]
        if (typeof v !== 'function') return v
        return (...args: unknown[]) => {
          calls.push({ name: key, args })
          return (v as (...a: unknown[]) => unknown)(...args)
        }
      },
    })
  }

  return {
    host,
    calls,
    sessions,
    evs,
    dir,
    set(k, v) { over[k] = v },
    of(name) { return calls.filter(c => c.name === name).map(c => c.args) },
    addSession(rec) {
      const full: SessionRec = { condition: 'resting', workFolder: dir, transcriptPath: join(dir, `${rec.ref}.jsonl`), ...rec }
      sessions.set(rec.ref, full)
      return full
    },
  }
}

export type Got = { status: number; body: any; headers: Record<string, unknown> }

export type Rig = {
  fake: Double
  /** One request over loopback. `as`: 'admin', a device id, or nothing (no token). */
  ask(method: string, path: string, o?: { body?: unknown; raw?: string; as?: string }): Promise<Got>
  close(): Promise<void>
}

/**
 * A front door like the server's: who a request is, the route, the 404, and refusals turned into answers: on an
 * `/api/…` path `{refusal: {cause, sentence, …extra}}`, on any other path today's `{error: {code, message, …extra}}`.
 */
export async function rig(): Promise<Rig> {
  const dir = mkdtempSync(join(tmpdir(), 'sessions-test-'))
  const fake = makeFake(dir)
  const route = openSessionRoutes(fake.host)
  const server: Server = createServer(async (req, res) => {
    const url = new URL(req.url ?? '/', 'http://x')
    const token = /^Bearer (.+)$/.exec(req.headers.authorization ?? '')?.[1] ?? null
    let read: Promise<any> | null = null
    const call: Exchange = {
      req, res, url,
      method: req.method ?? 'GET',
      path: url.pathname,
      deviceId: token && token !== 'admin' ? token : null,
      admin: token === 'admin',
      lan: false,
      body: () => (read ??= bodyJson(req)),
    }
    const wire = call.path.startsWith('/api/')
    const refusal = (status: number, code: unknown, message: unknown, extra?: Record<string, unknown>) =>
      answer(res, status, wire
        ? { refusal: { cause: code, sentence: message, ...(extra ?? {}) } }
        : { error: { code, message, ...(extra ?? {}) } })
    try {
      if (!(await route(call))) refusal(404, wire ? 'nothing_there' : 'not_found', 'Unknown endpoint.')
    } catch (e) {
      const err = e as { status?: unknown; code?: unknown; message?: unknown; extra?: Record<string, unknown> }
      if (typeof err?.status === 'number') refusal(err.status, err.code, err.message, err.extra)
      else refusal(500, 'internal', 'Something went wrong.')
    }
  })
  await new Promise<void>(r => server.listen(0, '127.0.0.1', r))
  const port = (server.address() as AddressInfo).port

  const ask: Rig['ask'] = (method, path, o = {}) =>
    new Promise((resolve, reject) => {
      const payload = o.raw ?? (o.body === undefined ? '' : JSON.stringify(o.body))
      const headers: Record<string, string> = { 'content-type': 'application/json', 'content-length': String(Buffer.byteLength(payload)) }
      if (o.as) headers['authorization'] = `Bearer ${o.as}`
      const req = request({ host: '127.0.0.1', port, method, path, headers }, res => {
        const chunks: Buffer[] = []
        res.on('data', c => chunks.push(c))
        res.on('end', () => {
          const text = Buffer.concat(chunks).toString('utf8')
          resolve({ status: res.statusCode ?? 0, body: text ? JSON.parse(text) : null, headers: res.headers })
        })
        res.on('error', reject)
      })
      req.on('error', reject)
      req.end(payload)
    })

  return {
    fake,
    ask,
    close: async () => {
      await new Promise<void>(r => server.close(() => r()))
      rmSync(dir, { recursive: true, force: true })
    },
  }
}

/** The error answer's parts: the new shape's cause and sentence read as code and message; the old shape as it is. */
export function err(r: Got): { status: number; code: unknown; message: unknown; [k: string]: unknown } {
  if (r.body?.refusal) {
    const { cause, sentence, ...extra } = r.body.refusal
    return { status: r.status, code: cause, message: sentence, ...extra }
  }
  return { status: r.status, ...(r.body?.error ?? {}) }
}

/** True when the answer is in the old error shape (the front door's, for a path this piece didn't answer). */
export const oldShape = (r: Got): boolean => r.body !== null && typeof r.body === 'object' && 'error' in r.body && !('refusal' in r.body)

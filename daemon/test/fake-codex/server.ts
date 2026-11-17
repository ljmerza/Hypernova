// Modified by Leonardo Merza, 2026. See NOTICE.
// A stand-in for Codex's app-server, used only by tests: a WebSocket server on
// a unix socket speaking Codex's JSON-RPC-style messages (no `jsonrpc` field).
import { createServer } from 'node:http'
import type { Server } from 'node:http'
import { randomUUID } from 'node:crypto'
import { chmodSync, writeFileSync } from 'node:fs'
import { WebSocket, WebSocketServer } from 'ws'

export type Call = { method: string; params: any; ws: WebSocket }

/** The Codex version the stand-in claims to be, unless told otherwise. */
export const DEFAULT_VERSION = '0.163.0'

/** Pause between the steps of a played turn, in milliseconds. */
export const STEP_MS = 20

/** What each played turn counts (exact: these reach recorded fixtures). */
export const TURN_INPUT_TOKENS = 1000
export const TURN_CACHED_INPUT_TOKENS = 200
export const TURN_OUTPUT_TOKENS = 50
export const MODEL_CONTEXT_WINDOW = 100000

/** The two models `model/list` answers (exact: these reach recorded fixtures). */
export const MODELS = [
  {
    model: 'gpt-test',
    displayName: 'GPT-Test',
    description: 'The default',
    hidden: false,
    isDefault: true,
    supportedReasoningEfforts: [{ reasoningEffort: 'low' }, { reasoningEffort: 'high' }],
    defaultReasoningEffort: 'low',
  },
  {
    model: 'gpt-other',
    displayName: 'GPT-Other',
    hidden: false,
    isDefault: false,
    supportedReasoningEfforts: [{ reasoningEffort: 'medium' }],
    defaultReasoningEffort: 'medium',
  },
]

/** The words `end(…, "failed")` puts in the turn's error. */
export const FAILED_MESSAGE = 'The fake Codex turn failed.'

function shellQuote(s: string): string {
  return `'${s.replace(/'/g, `'\\''`)}'`
}

/**
 * Writes an executable shell script at `path` that prints
 * `codex-cli <version>` when run with `--version` first, and otherwise
 * prints nothing; it always exits 0. Returns `path`.
 */
export function fakeCodexBin(path: string, version: string = DEFAULT_VERSION): string {
  const script = [
    '#!/bin/sh',
    'if [ "$1" = "--version" ]; then',
    `  printf '%s\\n' ${shellQuote(`codex-cli ${version}`)}`,
    'fi',
    'exit 0',
    '',
  ].join('\n')
  writeFileSync(path, script, { mode: 0o755 })
  chmodSync(path, 0o755) // the umask may have narrowed the mode given above
  return path
}

type Usage = {
  totalTokens: number
  inputTokens: number
  cachedInputTokens: number
  cacheWriteInputTokens: number
  outputTokens: number
  reasoningOutputTokens: number
}

function usage(turns: number): Usage {
  const input = TURN_INPUT_TOKENS * turns
  const output = TURN_OUTPUT_TOKENS * turns
  return {
    totalTokens: input + output,
    inputTokens: input,
    cachedInputTokens: TURN_CACHED_INPUT_TOKENS * turns,
    cacheWriteInputTokens: 0,
    outputTokens: output,
    reasoningOutputTokens: 0,
  }
}

type Waiter = {
  method: string
  test: (params: any) => boolean
  resolve: (call: Call) => void
}

function nowSeconds(): number {
  return Math.floor(Date.now() / 1000)
}

export class FakeCodex {
  /** Every request from a client, in arrival order. */
  calls: Call[] = []
  /** Clients' answers to this stand-in's requests: id → result (or error). */
  answers: Map<number | string, unknown> = new Map()
  /** Threads with nothing written down yet (`thread/resume` refuses them). */
  empty: Set<string> = new Set()
  /** Whether `turn/start` plays its turn out. */
  autoTurn = true
  /** The agent's reply in a played turn. */
  reply = 'Hello from the fake Codex.'
  /** threadId → the id of its running turn. */
  running: Map<string, string> = new Map()
  /** method → handler; its return value is the result. */
  handlers: Record<string, (params: any, ws: WebSocket) => unknown>

  private http: Server | undefined
  private wss: WebSocketServer | undefined
  private clients = new Set<WebSocket>()
  private nextId = 1000
  private waiters: Waiter[] = []
  private timers = new Set<NodeJS.Timeout>()
  private closed = false
  /** threadId → how many turns it has played (its running token totals). */
  private playedTurns = new Map<string, number>()
  /** turnId → when it started (ms), for `durationMs`. */
  private turnStartedAt = new Map<string, number>()

  constructor() {
    this.handlers = this.defaultHandlers()
  }

  // ---- the wire ----------------------------------------------------------

  start(socket: string): Promise<void> {
    this.closed = false
    const http = createServer((_req, res) => {
      res.writeHead(426, { 'content-type': 'text/plain' })
      res.end('WebSocket upgrade required\n')
    })
    const wss = new WebSocketServer({ server: http })
    this.http = http
    this.wss = wss
    wss.on('connection', (ws) => {
      this.clients.add(ws)
      ws.on('close', () => this.clients.delete(ws))
      ws.on('error', () => this.clients.delete(ws))
      ws.on('message', (data) => this.receive(ws, data.toString()))
    })
    wss.on('error', () => {})
    return new Promise((resolve, reject) => {
      const onError = (err: Error) => reject(err)
      http.once('error', onError)
      http.listen(socket, () => {
        http.off('error', onError)
        http.on('error', () => {})
        resolve()
      })
    })
  }

  private receive(ws: WebSocket, text: string): void {
    let msg: any
    try {
      msg = JSON.parse(text)
    } catch {
      return
    }
    if (msg === null || typeof msg !== 'object' || Array.isArray(msg)) return
    const hasId = msg.id !== undefined && msg.id !== null
    if (typeof msg.method === 'string') {
      if (!hasId) return // a client notification: ignored, not recorded
      this.handleRequest(ws, msg.id, msg.method, msg.params)
    } else if (hasId) {
      this.answers.set(msg.id, 'result' in msg ? msg.result : msg.error)
    }
  }

  private handleRequest(ws: WebSocket, id: number | string, method: string, params: any): void {
    const call: Call = { method, params, ws }
    this.calls.push(call)
    this.wake(call)
    const handler = this.handlers[method]
    if (!handler) {
      this.send(ws, { id, result: {} })
      return
    }
    let result: unknown
    try {
      result = handler(params, ws)
    } catch (err: any) {
      const code = typeof err?.code === 'number' ? err.code : -32603
      const message = typeof err?.message === 'string' ? err.message : String(err)
      this.send(ws, { id, error: { code, message } })
      return
    }
    this.send(ws, { id, result: result === undefined ? null : result })
  }

  private send(ws: WebSocket, msg: unknown): void {
    if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(msg))
  }

  private broadcast(msg: unknown): void {
    const text = JSON.stringify(msg)
    for (const ws of this.clients) {
      if (ws.readyState === WebSocket.OPEN) ws.send(text)
    }
  }

  notify(method: string, params: unknown): void {
    this.broadcast({ method, params })
  }

  request(method: string, params: unknown): number {
    const id = this.nextId++
    this.broadcast({ id, method, params })
    return id
  }

  // ---- looking at calls --------------------------------------------------

  waitFor(method: string, test: (params: any) => boolean = () => true, ms = 5000): Promise<Call> {
    const made = this.calls.find((c) => c.method === method && test(c.params))
    if (made) return Promise.resolve(made)
    return new Promise((resolve, reject) => {
      const waiter: Waiter = {
        method,
        test,
        resolve: (call) => {
          clearTimeout(timer)
          resolve(call)
        },
      }
      const timer = setTimeout(() => {
        this.waiters = this.waiters.filter((w) => w !== waiter)
        reject(new Error(`fake codex: no ${method} call within ${ms} ms`))
      }, ms)
      this.waiters.push(waiter)
    })
  }

  private wake(call: Call): void {
    const left: Waiter[] = []
    for (const w of this.waiters) {
      let passes = false
      if (w.method === call.method) {
        try {
          passes = w.test(call.params)
        } catch {
          passes = false
        }
      }
      if (passes) w.resolve(call)
      else left.push(w)
    }
    this.waiters = left
  }

  count(method: string): number {
    return this.calls.filter((c) => c.method === method).length
  }

  // ---- turns -------------------------------------------------------------

  end(threadId: string, status: string): void {
    const turnId = this.running.get(threadId)
    if (turnId === undefined) return
    this.running.delete(threadId)
    const startedAt = this.turnStartedAt.get(turnId)
    this.turnStartedAt.delete(turnId)
    const durationMs = Math.max(1, startedAt === undefined ? 1 : Date.now() - startedAt)
    this.notify('turn/completed', {
      threadId,
      turn: {
        id: turnId,
        status,
        items: [],
        error: status === 'failed' ? { message: FAILED_MESSAGE } : null,
        durationMs,
      },
    })
  }

  private after(ms: number): Promise<boolean> {
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.timers.delete(timer)
        resolve(!this.closed)
      }, ms)
      this.timers.add(timer)
    })
  }

  private async play(threadId: string, turnId: string, params: any): Promise<void> {
    const steps: Array<() => boolean> = []
    const texts = Array.isArray(params?.input)
      ? params.input.filter((e: any) => e?.type === 'text').map((e: any) => String(e.text ?? ''))
      : []
    const userItem = {
      type: 'userMessage',
      id: randomUUID(),
      clientId: params?.clientUserMessageId ?? null,
      content: [{ type: 'text', text: texts.join('\n'), text_elements: [] }],
    }
    const agentItem = { type: 'agentMessage', id: `msg_${randomUUID()}`, text: '', phase: 'final_answer' }
    let reply = ''
    steps.push(() => {
      this.notify('turn/started', { threadId, turn: { id: turnId, status: 'inProgress', items: [] } })
      return true
    })
    steps.push(() => {
      this.notify('item/started', { threadId, turnId, item: userItem })
      return true
    })
    steps.push(() => {
      this.notify('item/completed', { threadId, turnId, item: userItem })
      return true
    })
    steps.push(() => {
      this.notify('item/started', { threadId, turnId, item: agentItem })
      return true
    })
    steps.push(() => {
      reply = this.reply
      this.notify('item/agentMessage/delta', { threadId, turnId, itemId: agentItem.id, delta: reply })
      return true
    })
    steps.push(() => {
      if (this.running.get(threadId) !== turnId) return false // ended or replaced: stop silently
      this.notify('item/completed', { threadId, turnId, item: { ...agentItem, text: reply } })
      return true
    })
    steps.push(() => {
      const turns = (this.playedTurns.get(threadId) ?? 0) + 1
      this.playedTurns.set(threadId, turns)
      this.notify('thread/tokenUsage/updated', {
        threadId,
        turnId,
        tokenUsage: { total: usage(turns), last: usage(1), modelContextWindow: MODEL_CONTEXT_WINDOW },
      })
      return true
    })
    steps.push(() => {
      // Only this turn: never complete a turn that replaced it.
      if (this.running.get(threadId) === turnId) this.end(threadId, 'completed')
      return true
    })
    for (const step of steps) {
      if (!(await this.after(STEP_MS))) return
      if (!step()) return
    }
  }

  // ---- default handlers --------------------------------------------------

  private defaultHandlers(): Record<string, (params: any, ws: WebSocket) => unknown> {
    return {
      initialize: () => ({ userAgent: `fake-codex/${DEFAULT_VERSION}`, platformOs: 'linux' }),
      'account/read': () => ({
        account: { type: 'chatgpt', email: 'tester@example.com', planType: 'plus' },
        requiresOpenaiAuth: true,
      }),
      'account/rateLimits/read': () => {
        const now = nowSeconds()
        return {
          rateLimits: {
            primary: { usedPercent: 25, windowDurationMins: 300, resetsAt: now + 2 * 3600 },
            secondary: { usedPercent: 40, windowDurationMins: 10080, resetsAt: now + 3 * 86400 },
            rateLimitReachedType: null,
          },
        }
      },
      'model/list': () => ({ data: structuredClone(MODELS), nextCursor: null }),
      'thread/start': (params) => {
        const id = randomUUID()
        this.empty.add(id)
        return {
          thread: { id, path: null, status: { type: 'idle' } },
          model: params?.model ?? 'gpt-test',
          reasoningEffort: 'low',
        }
      },
      'thread/inject_items': (params) => {
        this.empty.delete(params?.threadId)
        return {}
      },
      'thread/resume': (params) => {
        const threadId = params?.threadId
        if (this.empty.has(threadId)) {
          throw { code: -32600, message: `no rollout found for thread id ${threadId}` }
        }
        return { thread: { id: threadId, status: { type: this.running.has(threadId) ? 'active' : 'idle' } } }
      },
      'thread/read': (params) => ({ thread: { id: params?.threadId, turns: [] } }),
      'thread/unsubscribe': () => ({ status: 'unsubscribed' }),
      'thread/name/set': (params) => {
        this.notify('thread/name/updated', { threadId: params?.threadId, threadName: params?.name })
        return {}
      },
      'thread/delete': (params) => {
        const threadId = params?.threadId
        const turnId = this.running.get(threadId)
        if (turnId !== undefined) this.turnStartedAt.delete(turnId)
        this.running.delete(threadId)
        this.notify('thread/deleted', { threadId })
        return {}
      },
      'turn/start': (params) => {
        const threadId = params?.threadId
        this.empty.delete(threadId)
        const turnId = randomUUID()
        const old = this.running.get(threadId)
        if (old !== undefined) this.turnStartedAt.delete(old)
        this.running.set(threadId, turnId)
        this.turnStartedAt.set(turnId, Date.now())
        // The play's first step is a timer away, so the result is answered first.
        if (this.autoTurn) void this.play(threadId, turnId, params)
        return { turn: { id: turnId, status: 'inProgress', items: [] } }
      },
      'turn/interrupt': (params) => {
        this.end(params?.threadId, 'interrupted')
        return {}
      },
    }
  }

  // ---- closing -----------------------------------------------------------

  close(): Promise<void> {
    this.closed = true
    for (const timer of this.timers) clearTimeout(timer)
    this.timers.clear()
    for (const ws of this.clients) ws.terminate()
    this.clients.clear()
    const wss = this.wss
    const http = this.http
    this.wss = undefined
    this.http = undefined
    if (!http || !wss) return Promise.resolve()
    return new Promise((resolve) => {
      wss.close(() => {
        http.closeAllConnections()
        http.close(() => resolve())
      })
    })
  }
}

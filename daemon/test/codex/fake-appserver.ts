// A fake Codex app-server: a real WebSocket server on a temp unix socket speaking the wire format.
import fs from 'node:fs'
import http from 'node:http'
import os from 'node:os'
import path from 'node:path'
import { randomUUID } from 'node:crypto'
import { WebSocketServer, WebSocket } from 'ws'

export type Recorded = { method: string; params: any; ws: WebSocket; id?: number | string; at: number }
export type RequestFn = (params: any, call: Recorded) => any
export type FakeThread = {
  id: string
  empty: boolean
  turn: string | null
  sandbox?: any
  model?: string
  history?: any[]
}

const tick = (ms: number) => new Promise((r) => setTimeout(r, ms))

export class FakeAppServer {
  dir: string
  socketPath: string
  calls: Recorded[] = []
  handlers: Record<string, RequestFn> = {}
  answers = new Map<number | string, any>()
  threads = new Map<string, FakeThread>()
  autoPlay = true
  stepMs = 30
  refuse = false
  upgrades: number[] = []
  #server: http.Server
  #wss: WebSocketServer
  #clients = new Set<WebSocket>()
  #nextRequest = 1000
  #nextTurn = 0
  #waiters: { method: string; test?: (c: Recorded) => boolean; resolve: (c: Recorded) => void }[] = []

  private constructor() {
    this.dir = fs.mkdtempSync(path.join(os.tmpdir(), 'fake codex '))
    this.socketPath = path.join(this.dir, 'app server.sock')
    this.#server = http.createServer((_req, res) => { res.statusCode = 404; res.end() })
    this.#wss = new WebSocketServer({ noServer: true })
    this.#server.on('upgrade', (req, socket, head) => {
      this.upgrades.push(Date.now())
      if (this.refuse || req.url !== '/rpc') { socket.destroy(); return }
      this.#wss.handleUpgrade(req, socket, head, (ws) => this.#accept(ws))
    })
    this.#installDefaults()
  }

  static async start(): Promise<FakeAppServer> {
    const f = new FakeAppServer()
    await new Promise<void>((resolve) => f.#server.listen(f.socketPath, resolve))
    return f
  }

  get connections(): number { return this.#clients.size }

  #accept(ws: WebSocket): void {
    this.#clients.add(ws)
    ws.on('close', () => this.#clients.delete(ws))
    ws.on('error', () => {})
    ws.on('message', (data) => {
      let m: any
      try { m = JSON.parse(data.toString()) } catch { return }
      if (typeof m.method === 'string') {
        const call: Recorded = { method: m.method, params: m.params, ws, id: m.id, at: Date.now() }
        this.calls.push(call)
        for (const w of [...this.#waiters]) {
          if (w.method === call.method && (!w.test || w.test(call))) {
            this.#waiters.splice(this.#waiters.indexOf(w), 1)
            w.resolve(call)
          }
        }
        if (m.id !== undefined) void this.#answer(call)
      } else if (m.id !== undefined) {
        this.answers.set(m.id, m.result ?? { error: m.error })
      }
    })
  }

  async #answer(call: Recorded): Promise<void> {
    const h = this.handlers[call.method]
    let msg: object
    try {
      if (!h) throw { code: -32601, message: `Method not found: ${call.method}` }
      const result = await h(call.params ?? {}, call)
      msg = { id: call.id, result: result ?? {} }
    } catch (e: any) {
      msg = { id: call.id, error: { code: typeof e?.code === 'number' ? e.code : -32000, message: String(e?.message ?? e) } }
    }
    if (call.ws.readyState === WebSocket.OPEN) call.ws.send(JSON.stringify(msg))
  }

  /** Waits for a call (one already made counts). */
  waitFor(method: string, test?: (c: Recorded) => boolean, ms = 3000): Promise<Recorded> {
    const done = this.calls.find((c) => c.method === method && (!test || test(c)))
    if (done) return Promise.resolve(done)
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.#waiters.splice(this.#waiters.indexOf(w), 1)
        reject(new Error(`fake app-server: no ${method} within ${ms} ms`))
      }, ms)
      const w = { method, test, resolve: (c: Recorded) => { clearTimeout(timer); resolve(c) } }
      this.#waiters.push(w)
    })
  }

  /** Waits for the n-th call (1-based) of a method. */
  waitForCount(method: string, n: number, ms = 3000): Promise<Recorded> {
    return this.waitFor(method, (c) => this.calls.filter((x) => x.method === method).indexOf(c) === n - 1, ms)
  }

  count(method: string): number { return this.calls.filter((c) => c.method === method).length }
  callsOf(method: string): Recorded[] { return this.calls.filter((c) => c.method === method) }

  notify(method: string, params: object): void {
    const text = JSON.stringify({ method, params })
    for (const ws of this.#clients) if (ws.readyState === WebSocket.OPEN) ws.send(text)
  }

  request(method: string, params: object, id: number | string = this.#nextRequest++): number | string {
    const text = JSON.stringify({ id, method, params })
    for (const ws of this.#clients) if (ws.readyState === WebSocket.OPEN) ws.send(text)
    return id
  }

  async waitForAnswer(id: number | string, ms = 3000): Promise<any> {
    const until = Date.now() + ms
    while (!this.answers.has(id)) {
      if (Date.now() > until) throw new Error(`fake app-server: no answer to ${id}`)
      await tick(5)
    }
    return this.answers.get(id)
  }

  sendRaw(text: string): void {
    for (const ws of this.#clients) if (ws.readyState === WebSocket.OPEN) ws.send(text)
  }

  addThread(id: string, t: Partial<FakeThread> = {}): FakeThread {
    const th: FakeThread = { id, empty: false, turn: null, ...t }
    this.threads.set(id, th)
    return th
  }

  /** Ends the running turn of a thread. */
  end(threadId: string, status: string = 'completed', extra: object = {}): void {
    const t = this.threads.get(threadId)
    if (!t?.turn) return
    const id = t.turn
    t.turn = null
    this.notify('turn/completed', {
      threadId,
      turn: { id, status, durationMs: 5, ...(status === 'failed' ? { error: { message: 'It broke.' } } : {}), ...extra },
    })
  }

  /** Closes every connection from the server side. */
  dropConnections(): void {
    for (const ws of this.#clients) ws.terminate()
  }

  async close(): Promise<void> {
    for (const ws of this.#clients) ws.terminate()
    this.#wss.close()
    await new Promise<void>((resolve) => this.#server.close(() => resolve()))
    fs.rmSync(this.dir, { recursive: true, force: true })
  }

  async #playTurn(threadId: string, turnId: string, text: string, clientId: string): Promise<void> {
    const t = this.threads.get(threadId)!
    const live = () => t.turn === turnId
    const step = async () => { await tick(this.stepMs); return live() }
    if (!(await step())) return
    const user = { id: `u-${turnId}`, type: 'userMessage', content: [{ type: 'text', text }], clientId }
    this.notify('item/started', { threadId, turnId, item: user })
    this.notify('item/completed', { threadId, turnId, item: user })
    if (!(await step())) return
    const msgId = `a-${turnId}`
    this.notify('item/started', { threadId, turnId, item: { id: msgId, type: 'agentMessage', text: '' } })
    if (!(await step())) return
    this.notify('item/agentMessage/delta', { threadId, itemId: msgId, delta: 'Done: ' })
    if (!(await step())) return
    this.notify('item/completed', { threadId, turnId, item: { id: msgId, type: 'agentMessage', text: `Done: ${text}` } })
    if (!(await step())) return
    this.notify('thread/tokenUsage/updated', {
      threadId, turnId,
      tokenUsage: { total: { inputTokens: 1200, cachedInputTokens: 200, outputTokens: 300 }, last: { inputTokens: 1000, outputTokens: 300 }, modelContextWindow: 10000 },
    })
    if (!(await step())) return
    this.end(threadId, 'completed')
  }

  #installDefaults(): void {
    this.handlers['initialize'] = () => ({ userAgent: 'fake-codex/0.164.0' })
    this.handlers['account/read'] = () => ({ account: { type: 'chatgpt', planType: 'plus', email: 'person@example.com' }, requiresOpenaiAuth: true })
    this.handlers['account/rateLimits/read'] = () => ({
      rateLimits: {
        primary: { usedPercent: 12, windowDurationMins: 300, resetsAt: Math.floor(Date.now() / 1000) + 3600 },
        secondary: { usedPercent: 40, windowDurationMins: 10080, resetsAt: Math.floor(Date.now() / 1000) + 86400 },
        rateLimitReachedType: null,
      },
    })
    this.handlers['model/list'] = () => ({
      data: [
        { model: 'gpt-test', displayName: 'GPT Test', description: 'The test model', isDefault: true, supportedReasoningEfforts: [{ reasoningEffort: 'low' }, { reasoningEffort: 'high' }], defaultReasoningEffort: 'low' },
        { model: 'gpt-mini', displayName: 'GPT Mini', supportedReasoningEfforts: [{ reasoningEffort: 'low' }], defaultReasoningEffort: 'low' },
        { model: 'gpt-secret', displayName: 'Hidden', hidden: true },
      ],
    })
    this.handlers['config/read'] = () => ({ config: {} })
    this.handlers['thread/start'] = (p) => {
      const id = randomUUID()
      this.threads.set(id, { id, empty: true, turn: null, sandbox: p.sandbox, model: p.model })
      return { thread: { id, status: { type: 'idle' } }, model: 'gpt-test', reasoningEffort: 'low' }
    }
    this.handlers['thread/inject_items'] = (p) => {
      const t = this.threads.get(p.threadId)
      if (t) t.empty = false
      return {}
    }
    this.handlers['thread/resume'] = (p) => {
      const t = this.threads.get(p.threadId)
      if (!t || t.empty) throw { code: -32600, message: `no rollout found for thread id ${p.threadId}` }
      return {
        thread: { id: t.id, status: { type: t.turn ? 'active' : 'idle' } },
        ...(t.sandbox !== undefined && typeof t.sandbox === 'object' ? { sandbox: t.sandbox } : {}),
        ...(t.model ? { model: t.model } : {}),
      }
    }
    this.handlers['thread/read'] = (p) => ({ thread: { id: p.threadId, turns: this.threads.get(p.threadId)?.history ?? [] } })
    this.handlers['thread/unsubscribe'] = () => ({})
    this.handlers['thread/name/set'] = (p) => {
      setTimeout(() => this.notify('thread/name/updated', { threadId: p.threadId, threadName: p.name }), 1)
      return {}
    }
    this.handlers['turn/start'] = (p) => {
      let t = this.threads.get(p.threadId)
      if (!t) t = this.addThread(p.threadId)
      t.empty = false
      if (t.turn) throw { code: -32000, message: 'a turn is already running' }
      const turnId = `turn-${++this.#nextTurn}`
      t.turn = turnId
      const text = (p.input ?? []).filter((i: any) => i.type === 'text').map((i: any) => i.text).join('\n')
      setTimeout(() => {
        if (t.turn !== turnId) return
        this.notify('turn/started', { threadId: p.threadId, turn: { id: turnId, status: 'inProgress' } })
        if (this.autoPlay) void this.#playTurn(p.threadId, turnId, text, p.clientUserMessageId)
      }, 1)
      return { turn: { id: turnId, status: 'inProgress', items: [] } }
    }
    this.handlers['turn/interrupt'] = (p) => {
      setTimeout(() => this.end(p.threadId, 'interrupted'), 1)
      return {}
    }
  }
}

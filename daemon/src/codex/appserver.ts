// One JSON-RPC connection to Codex's app-server over its unix socket.
import WebSocket from 'ws'
import net from 'node:net'

export function connectToSocket(socketPath: string, urlPath: string = '/rpc'): WebSocket {
  // A ws+unix: URL would percent-encode spaces in the path, so the socket is handed over directly.
  return new WebSocket('ws://localhost' + urlPath, {
    createConnection: () => net.connect(socketPath),
    maxPayload: 64 * 1024 * 1024,
    handshakeTimeout: 5000,
  })
}

export type WireMessage = { id?: string | number; method?: string; params?: any; result?: any; error?: { code: number; message: string; data?: unknown } }

/** Codex's own error answer to a request. */
export class ServerRefused extends Error {
  code: number
  constructor(code: number, message: string) {
    super(message)
    this.name = 'ServerRefused'
    this.code = code
  }
}

type Waiting = { resolve: (v: any) => void; reject: (e: Error) => void; timer: ReturnType<typeof setTimeout> }

export class AppServerLink {
  onNotification: (m: WireMessage) => void = () => {}
  onServerRequest: (m: WireMessage) => void = () => {}
  onClosed: () => void = () => {}

  #ws: WebSocket | null = null
  #open = false
  #closed = false
  #nextId = 0
  #waiting = new Map<number, Waiting>()

  async connect(socketPath: string, clientVersion: string): Promise<unknown> {
    if (this.#ws) throw new Error('This link was already used')
    const ws = connectToSocket(socketPath)
    this.#ws = ws
    try {
      await new Promise<void>((resolve, reject) => {
        const failed = (e: unknown) => reject(e instanceof Error ? e : new Error(String(e)))
        ws.once('open', () => { ws.off('error', failed); resolve() })
        ws.once('error', failed)
        ws.once('close', () => reject(new Error('Codex disconnected')))
      })
    } catch (e) {
      this.#markClosed(false)
      try { ws.terminate() } catch { /* already gone */ }
      throw e
    }
    // Later errors are followed by a close; they need no handling of their own.
    ws.on('error', () => {})
    ws.on('message', (data, isBinary) => { if (!isBinary) this.#receive(data.toString()) })
    ws.on('close', () => this.#markClosed(true))
    this.#open = true
    if (this.#closed) throw new Error('Codex disconnected')
    try {
      const result = await this.call('initialize', {
        clientInfo: { name: 'hypernova', title: 'Hypernova', version: clientVersion },
        capabilities: { experimentalApi: true },
      }, 10_000)
      this.#send({ method: 'initialized' })
      return result
    } catch (e) {
      this.close()
      throw e
    }
  }

  get isOpen(): boolean {
    return this.#open && !this.#closed && this.#ws?.readyState === WebSocket.OPEN
  }

  call<T = any>(method: string, params?: unknown, timeoutMs: number = 30_000): Promise<T> {
    if (!this.isOpen) return Promise.reject(new Error('Codex is disconnected'))
    const id = ++this.#nextId
    return new Promise<T>((resolve, reject) => {
      const timer = setTimeout(() => {
        this.#waiting.delete(id)
        reject(new Error(`Codex didn’t answer ${method} in time.`))
      }, timeoutMs)
      this.#waiting.set(id, { resolve, reject, timer })
      try {
        this.#send(params === undefined ? { id, method } : { id, method, params })
      } catch (e) {
        clearTimeout(timer)
        this.#waiting.delete(id)
        reject(e instanceof Error ? e : new Error(String(e)))
      }
    })
  }

  reply(id: string | number, result: unknown): void {
    this.#send({ id, result })
  }

  close(): void {
    const ws = this.#ws
    const wasOpen = this.#open && !this.#closed
    this.#markClosed(wasOpen)
    if (ws) {
      try { ws.close() } catch { /* not open yet */ }
      // Don't wait for a closing handshake on a link we've given up on.
      setTimeout(() => { try { ws.terminate() } catch { /* gone */ } }, 1000).unref()
    }
  }

  #send(m: object): void {
    if (!this.isOpen) throw new Error('Codex is disconnected')
    this.#ws!.send(JSON.stringify(m))
  }

  #markClosed(notify: boolean): void {
    if (this.#closed) return
    this.#closed = true
    const waiting = [...this.#waiting.values()]
    this.#waiting.clear()
    for (const w of waiting) {
      clearTimeout(w.timer)
      w.reject(new Error('Codex disconnected'))
    }
    // After the rejections have been seen by those waiting.
    if (notify) queueMicrotask(() => this.onClosed())
  }

  #receive(text: string): void {
    let m: any
    try { m = JSON.parse(text) } catch { return }
    if (!m || typeof m !== 'object' || Array.isArray(m)) return
    if (typeof m.method === 'string') {
      if (m.id !== undefined && m.id !== null) this.onServerRequest(m)
      else this.onNotification(m)
      return
    }
    if (typeof m.id !== 'number') return
    const w = this.#waiting.get(m.id)
    if (!w) return
    this.#waiting.delete(m.id)
    clearTimeout(w.timer)
    if (m.error && typeof m.error === 'object') {
      w.reject(new ServerRefused(Number(m.error.code) || 0, String(m.error.message ?? 'Codex refused')))
    } else {
      w.resolve(m.result)
    }
  }
}

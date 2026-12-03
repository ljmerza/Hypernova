// Client-side helpers for the stand-in's tests.
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { WebSocket } from 'ws'
import { StandInCodex } from '../fake-codex/server.ts'

export type Msg = { id?: number | string; method?: string; params?: any; result?: any; error?: any }

/** A test's scratch folder and a stand-in listening on a socket inside it. */
export async function setup(): Promise<{ dir: string; socket: string; fake: StandInCodex; done: () => Promise<void> }> {
  const dir = mkdtempSync(join(tmpdir(), 'fake-codex-test-'))
  const socket = join(dir, 'codex.sock')
  const fake = new StandInCodex()
  await fake.start(socket)
  return {
    dir,
    socket,
    fake,
    done: async () => {
      await fake.close()
      rmSync(dir, { recursive: true, force: true })
    },
  }
}

/** A connected client that keeps every message it receives. */
export class WsPeer {
  ws: WebSocket
  messages: Msg[] = []
  private nextId = 1
  private listeners = new Set<() => void>()

  private constructor(ws: WebSocket) {
    this.ws = ws
    ws.on('message', (data) => {
      this.messages.push(JSON.parse(data.toString()))
      for (const l of [...this.listeners]) l()
    })
  }

  static connect(socket: string, path = '/rpc'): Promise<WsPeer> {
    const ws = new WebSocket(`ws+unix://${socket}:${path}`)
    const client = new WsPeer(ws)
    return new Promise((resolve, reject) => {
      ws.once('open', () => resolve(client))
      ws.once('error', reject)
    })
  }

  sendRaw(msg: unknown): void {
    this.ws.send(JSON.stringify(msg))
  }

  /** Sends a request and resolves with the whole answer message. */
  async call(method: string, params?: unknown): Promise<Msg> {
    const id = this.nextId++
    this.sendRaw(params === undefined ? { id, method } : { id, method, params })
    return this.next((m) => m.id === id && m.method === undefined)
  }

  /** The first message (already received or yet to come) passing `test`. */
  next(test: (m: Msg) => boolean, ms = 3000): Promise<Msg> {
    const found = this.messages.find(test)
    if (found) return Promise.resolve(found)
    return new Promise((resolve, reject) => {
      const listener = () => {
        const m = this.messages.find(test)
        if (m) {
          this.listeners.delete(listener)
          clearTimeout(timer)
          resolve(m)
        }
      }
      const timer = setTimeout(() => {
        this.listeners.delete(listener)
        reject(new Error('client: expected message did not arrive'))
      }, ms)
      this.listeners.add(listener)
    })
  }

  notifications(method?: string): Msg[] {
    return this.messages.filter((m) => m.method !== undefined && m.id === undefined && (method === undefined || m.method === method))
  }

  closed(): Promise<number> {
    if (this.ws.readyState === WebSocket.CLOSED) return Promise.resolve(-1)
    return new Promise((resolve) => this.ws.once('close', (code) => resolve(code)))
  }

  close(): void {
    this.ws.terminate()
  }
}

export function delay(ms: number): Promise<void> {
  return new Promise((r) => setTimeout(r, ms))
}

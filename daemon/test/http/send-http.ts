/** A small front door for the tests: real loopback HTTP on 127.0.0.1, port picked by the system. */
import { createServer, type Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import { answer, bodyJson, type Exchange, type Route } from '../../src/http/kit.ts'

export type Door = { base: string; close(): Promise<void>; send(method: string, path: string, body?: unknown): Promise<{ status: number; body: any }> }

export async function openDoor(routes: Route): Promise<Door> {
  const server: Server = createServer(async (req, res) => {
    const url = new URL(req.url ?? '/', 'http://x')
    let read: Promise<any> | null = null
    const call: Exchange = {
      req, res, url,
      method: req.method ?? 'GET',
      path: url.pathname,
      deviceId: (req.headers['x-device'] as string | undefined) ?? null,
      admin: req.headers['x-admin'] === '1',
      lan: false,
      body: () => (read ??= bodyJson(req)),
    }
    // Change 3: on an `/api/…` path the error answer is `{refusal:{cause, sentence, …extra}}`; elsewhere today's shape.
    const fail = (status: number, code: string, message: string | undefined, extra: Record<string, unknown> = {}) =>
      answer(res, status, url.pathname.startsWith('/api/')
        ? { refusal: { cause: code, sentence: message, ...extra } }
        : { error: { code, message, ...extra } })
    try {
      const mine = await routes(call)
      if (!mine) fail(404, 'not_found', 'Not here.')
    } catch (e) {
      const r = e as { status?: unknown; code?: unknown; message?: string; extra?: Record<string, unknown> }
      if (typeof r.status === 'number' && typeof r.code === 'string') {
        fail(r.status, r.code, r.message, r.extra ?? {})
      } else {
        fail(500, 'internal', String((e as Error)?.message ?? e))
      }
    }
  })
  await new Promise<void>(r => server.listen(0, '127.0.0.1', r))
  const port = (server.address() as AddressInfo).port
  const base = `http://127.0.0.1:${port}`
  return {
    base,
    close: () => new Promise<void>(r => { server.closeAllConnections(); server.close(() => r()) }),
    async send(method, path, body) {
      const init: RequestInit = { method, headers: { 'content-type': 'application/json', 'x-device': 'dev1' } }
      if (body !== undefined) init.body = JSON.stringify(body)
      const res = await fetch(base + path, init)
      const text = await res.text()
      return { status: res.status, body: text ? JSON.parse(text) : null }
    },
  }
}

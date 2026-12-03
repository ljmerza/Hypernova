import { createServer, request } from 'node:http'
import type { Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import { Refusal, answer, bodyJson } from '../../src/http/kit.ts'
import type { Exchange, Route } from '../../src/http/kit.ts'

/**
 * A minimal front door on 127.0.0.1 (port 0). Who a request is comes from test-only headers
 * (`x-test-lan: 1`, `x-test-device: <id>`, `x-test-admin: 1`); the routes are tried in order;
 * a thrown Refusal becomes, with its status, `{refusal:{cause,sentence,...extra}}` on an `/api/…` path and
 * `{error:{code,message,...extra}}` on a kept path, as the real front door does.
 */
export type TestServer = { port: number; close(): Promise<void>; errors: unknown[] }

export async function serve(routes: Route[]): Promise<TestServer> {
  const errors: unknown[] = []
  const server: Server = createServer(async (req, res) => {
    const url = new URL(req.url ?? '/', 'http://dummy.invalid')
    let bodyRead: Promise<any> | null = null
    const call: Exchange = {
      req,
      res,
      url,
      method: req.method ?? 'GET',
      path: url.pathname,
      deviceId: (req.headers['x-test-device'] as string | undefined) ?? null,
      admin: req.headers['x-test-admin'] === '1',
      lan: req.headers['x-test-lan'] === '1',
      body: () => (bodyRead ??= bodyJson(req)),
    }
    try {
      for (const r of routes) if (await r(call)) return
      answer(res, 404, { error: { code: 'not_found', message: 'Unknown endpoint.' } })
    } catch (e) {
      if (e instanceof Refusal) {
        const body = url.pathname.startsWith('/api/')
          ? { refusal: { cause: e.code, sentence: e.message, ...(e.extra ?? {}) } }
          : { error: { code: e.code, message: e.message, ...(e.extra ?? {}) } }
        answer(res, e.status, body)
      } else {
        errors.push(e)
        answer(res, 500, { error: { code: 'internal', message: 'Something went wrong.' } })
      }
    }
  })
  await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve))
  const port = (server.address() as AddressInfo).port
  return {
    port,
    errors,
    close: () => new Promise<void>(resolve => { server.closeAllConnections(); server.close(() => resolve()) }),
  }
}

export type Got = { status: number; headers: Record<string, string | string[] | undefined>; text: string; json: any }

export function call(port: number, method: string, path: string, opts: { body?: unknown; raw?: string; headers?: Record<string, string> } = {}): Promise<Got> {
  return new Promise((resolve, reject) => {
    const payload = opts.raw ?? (opts.body === undefined ? undefined : JSON.stringify(opts.body))
    const headers: Record<string, string> = { ...(opts.headers ?? {}) }
    if (payload !== undefined) headers['content-type'] = 'application/json'
    const req = request({ host: '127.0.0.1', port, method, path, headers }, res => {
      const chunks: Buffer[] = []
      res.on('data', c => chunks.push(c))
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8')
        let json: any = undefined
        try { json = JSON.parse(text) } catch { /* html */ }
        resolve({ status: res.statusCode ?? 0, headers: res.headers, text, json })
      })
      res.on('error', reject)
    })
    req.on('error', reject)
    if (payload !== undefined) req.write(payload)
    req.end()
  })
}

export const LAN = { 'x-test-lan': '1' }

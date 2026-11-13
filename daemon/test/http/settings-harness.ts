// A small front door for the tests: a node:http server on 127.0.0.1, port 0, that builds a Call,
// tries the piece's routes (or its local ones for /local/…) and answers like the real front door.
import http from 'node:http'
import type { AddressInfo } from 'node:net'
import { answer, bodyJson } from '../../src/http/kit.ts'
import type { Call } from '../../src/http/kit.ts'
import { openSettings } from '../../src/http/settings.ts'
import type { SettingsPiece } from '../../src/http/settings.ts'
import { standIn } from './settings-host.ts'
import type { Stand } from './settings-host.ts'

export const ADMIN = 'admin-token'
export const DEVICE = (id: string) => `device-token:${id}`

export type Reply = { status: number; headers: http.IncomingHttpHeaders; body: any; text: string }

export type Rig = Stand & {
  piece: SettingsPiece
  port: number
  /** One request. `token` is ADMIN, DEVICE(id) or nothing. */
  ask(method: string, path: string, o?: { token?: string; body?: unknown; raw?: string | Buffer; headers?: Record<string, string> }): Promise<Reply>
  close(): Promise<void>
}

function who(req: http.IncomingMessage): { deviceId: string | null; admin: boolean } {
  const auth = req.headers.authorization ?? ''
  const token = auth.startsWith('Bearer ') ? auth.slice(7) : ''
  if (token === ADMIN) return { deviceId: null, admin: true }
  if (token.startsWith('device-token:')) return { deviceId: token.slice('device-token:'.length), admin: false }
  return { deviceId: null, admin: false }
}

export async function rig(over: Parameters<typeof standIn>[0] = {}): Promise<Rig> {
  const stand = standIn(over)
  const piece = openSettings(stand.host)
  const server = http.createServer((req, res) => {
    const url = new URL(req.url ?? '/', 'http://x.invalid')
    const { deviceId, admin } = who(req)
    let read: Promise<any> | null = null
    const call: Call = {
      req,
      res,
      url,
      method: req.method ?? 'GET',
      path: url.pathname,
      deviceId,
      admin,
      lan: false,
      body: () => (read ??= bodyJson(req)),
    }
    const route = url.pathname.startsWith('/local/') ? piece.local : piece.routes
    route(call).then(
      (handled) => {
        if (!handled) answer(res, 404, { error: { code: 'not_found', message: 'Unknown endpoint.' } })
      },
      (e: any) => {
        if (res.headersSent || res.writableEnded) return
        if (e && typeof e.status === 'number') {
          answer(res, e.status, { error: { code: e.code, message: e.message, ...(e.extra ?? {}) } })
        } else {
          answer(res, 500, { error: { code: 'internal', message: String(e?.message ?? e) } })
        }
      },
    )
  })
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r))
  const port = (server.address() as AddressInfo).port

  const ask: Rig['ask'] = (method, path, o = {}) =>
    new Promise<Reply>((resolve, reject) => {
      const headers: Record<string, string> = { ...(o.headers ?? {}) }
      if (o.token) headers.authorization = `Bearer ${o.token}`
      let payload: string | Buffer | undefined
      if (o.raw !== undefined) payload = o.raw
      else if (o.body !== undefined) {
        payload = JSON.stringify(o.body)
        headers['content-type'] ??= 'application/json'
      }
      if (payload !== undefined && headers['content-length'] === undefined) headers['content-length'] = String(Buffer.byteLength(payload))
      const req = http.request({ host: '127.0.0.1', port, method, path, headers, agent: false }, (res) => {
        const chunks: Buffer[] = []
        res.on('data', (c: Buffer) => chunks.push(c))
        res.on('end', () => {
          const text = Buffer.concat(chunks).toString('utf8')
          let body: any = null
          try {
            body = text === '' ? null : JSON.parse(text)
          } catch {
            body = undefined
          }
          resolve({ status: res.statusCode ?? 0, headers: res.headers, body, text })
        })
        res.on('error', reject)
      })
      req.on('error', reject)
      if (payload !== undefined) req.write(payload)
      req.end()
    })

  const close = () =>
    new Promise<void>((r) => {
      server.closeAllConnections()
      server.close(() => r())
    })

  return { ...stand, piece, port, ask, close }
}

/** An error answer's shape, for assert.deepEqual. */
export function refusal(status: number, code: string, message: string) {
  return { status, body: { error: { code, message } } }
}

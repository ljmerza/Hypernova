import * as fs from 'node:fs'
import * as path from 'node:path'
import type { Machine } from './contract.ts'
import { sleep, timing } from './timing.ts'

export class DaemonCallError extends Error {
  status: number
  code: string
  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'DaemonCallError'
    this.status = status
    this.code = code
  }
}

function ownerToken(m: Pick<Machine, 'stateDir'>): string | null {
  try {
    const t = fs.readFileSync(path.join(m.stateDir, 'admin-token'), 'utf8').trim()
    return t || null
  } catch {
    return null
  }
}

function objectFromText(text: string): any {
  if (!text) return null
  try { return JSON.parse(text) } catch { return null }
}

// The `Protocol` header every `/api/…` call carries; the server refuses one without it (426).
const WIRE_PROTOCOL = '2'

// An error answer: `{"refusal": {"cause", "sentence"}}` on `/api/…` paths, `{"error": {"code", "message"}}`
// on `/local/…` and the other kept paths. Either becomes the same code and message.
function refusalOf(json: any): { code: string; message: string } {
  const pick = (v: unknown) => (typeof v === 'string' && v ? v : '')
  if (!json || typeof json !== 'object') return { code: '', message: '' }
  const r = json.refusal && typeof json.refusal === 'object' ? json.refusal : null
  const e = json.error && typeof json.error === 'object' ? json.error : null
  return {
    code: pick(r?.cause) || pick(e?.code),
    message: pick(r?.sentence) || pick(e?.message),
  }
}

export async function daemonCall(m: Machine, method: string, urlPath: string, body?: unknown, timeoutMs = 10000): Promise<any> {
  const headers: Record<string, string> = {}
  const token = ownerToken(m)
  if (token) headers.authorization = `Bearer ${token}`
  if (body !== undefined) headers['content-type'] = 'application/json'
  if (urlPath.startsWith('/api/')) headers.protocol = WIRE_PROTOCOL
  let status: number
  let text: string
  try {
    const res = await fetch(`http://127.0.0.1:${m.localPort}${urlPath}`, {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(timeoutMs),
    })
    status = res.status
    text = await res.text()
  } catch {
    throw new DaemonCallError(0, 'not_running', `The daemon isn’t answering on 127.0.0.1:${m.localPort}.`)
  }
  const json = objectFromText(text)
  if (status < 200 || status > 299) {
    const { code: c, message: msg } = refusalOf(json)
    const code = c || 'error'
    const message = msg || `The daemon answered ${status}.`
    throw new DaemonCallError(status, code, message)
  }
  return json
}

export async function daemonHealth(port: number, timeoutMs = 3000): Promise<{ ok: boolean; protocol: number; name: string } | null> {
  try {
    const res = await fetch(`http://127.0.0.1:${port}/v1/health`, { signal: AbortSignal.timeout(timeoutMs) })
    const text = await res.text()
    if (!res.ok) return null
    const json = objectFromText(text)
    if (!json || typeof json !== 'object' || !json.ok) return null
    return json
  } catch {
    return null
  }
}

export async function waitUntilAnswering(m: Machine, ms: number): Promise<boolean> {
  const deadline = Date.now() + ms
  for (;;) {
    const [a, b] = await Promise.all([daemonHealth(m.apiPort, 1000), daemonHealth(m.localPort, 1000)])
    if (a && b) return true
    if (Date.now() >= deadline) return false
    await sleep(Math.min(timing.answerPollMs, Math.max(0, deadline - Date.now())))
  }
}

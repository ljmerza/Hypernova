import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { launchStub, type Double, type Scripted } from '../fake-provider/server.ts'

export type Started = Double & { dir: string; root: string; stop: () => Promise<void> }

/** Starts a stand-in on 127.0.0.1 port 0 inside its own mkdtemp folder. */
export async function start(o: {
  token?: string
  onMessages?: (sid: string, body: Record<string, any>) => void
  script?: (sid: string, body: Record<string, any>) => Scripted | null
  dir?: (root: string) => string
} = {}): Promise<Started> {
  const root = await mkdtemp(join(tmpdir(), 'fake-provider-test-'))
  const dir = o.dir ? o.dir(root) : join(root, 'fp')
  const fake = await launchStub({ dir, token: o.token, onMessages: o.onMessages, script: o.script })
  return {
    ...fake,
    dir,
    root,
    stop: async () => {
      fake.server.closeAllConnections()
      await fake.close()
      await rm(root, { recursive: true, force: true })
    },
  }
}

export async function tempDir(): Promise<{ root: string; done: () => Promise<void> }> {
  const root = await mkdtemp(join(tmpdir(), 'fake-provider-test-'))
  return { root, done: () => rm(root, { recursive: true, force: true }) }
}

/** A control API call with the right token (or the token given). */
export async function ctl(f: Double, method: string, path: string, body?: unknown, token: string | null = f.token): Promise<{ status: number; json: any }> {
  const headers: Record<string, string> = {}
  if (token !== null) headers['x-fake-token'] = token
  if (body !== undefined) headers['content-type'] = 'application/json'
  const res = await fetch(f.url + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  const text = await res.text()
  return { status: res.status, json: text ? JSON.parse(text) : null }
}

export function addFault(f: Double, fault: Record<string, unknown>) {
  return ctl(f, 'POST', '/_fake/faults', fault)
}

export async function faultsAndLog(f: Double): Promise<{ faults: any[]; log: any[] }> {
  const r = await ctl(f, 'GET', '/_fake/faults')
  return r.json
}

/** Sends a message request the way Claude Code does. */
export function message(f: Double, o: { sid?: string; stream?: boolean; body?: Record<string, unknown>; path?: string; headers?: Record<string, string> } = {}) {
  const headers: Record<string, string> = { 'content-type': 'application/json', 'x-api-key': 'k', 'anthropic-version': '2023-06-01', ...o.headers }
  if (o.sid !== undefined) headers['x-claude-code-session-id'] = o.sid
  const body = { model: 'claude-test', max_tokens: 100, messages: [{ role: 'user', content: 'hi' }], stream: o.stream ?? true, ...o.body }
  return fetch(f.url + (o.path ?? '/v1/messages'), { method: 'POST', headers, body: JSON.stringify(body) })
}

export type SseEvent = { event: string; data: any; raw: string }

/** Parses a complete server-sent events text, insisting on Anthropic's exact framing. */
export function parseSse(text: string): SseEvent[] {
  if (!text.endsWith('\n\n')) throw new Error('stream does not end with a blank line')
  const out: SseEvent[] = []
  for (const chunk of text.slice(0, -2).split('\n\n')) {
    const lines = chunk.split('\n')
    if (lines.length !== 2 || !lines[0]!.startsWith('event: ') || !lines[1]!.startsWith('data: ')) {
      throw new Error(`bad event framing: ${JSON.stringify(chunk)}`)
    }
    out.push({ event: lines[0]!.slice(7), data: JSON.parse(lines[1]!.slice(6)), raw: chunk })
  }
  return out
}

export async function streamEvents(res: Response): Promise<SseEvent[]> {
  return parseSse(await res.text())
}

export function delay(ms: number): Promise<void> {
  return new Promise((r) => setTimeout(r, ms))
}

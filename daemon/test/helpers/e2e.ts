// Shared setup for the tests that run a whole daemon (and often a real Claude Code) in a throwaway world:
// a scratch folder, the environment that keeps everything inside it, free loopback ports, a paired test
// phone, the phone's HTTP calls, and waiting for something to happen.
//
// Order matters to the callers: the daemon's modules read the environment when first imported, so a test
// calls these before its own `await import('../src/…')` lines.
import { existsSync, mkdtempSync, realpathSync } from 'node:fs'
import { request, type IncomingHttpHeaders } from 'node:http'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

/** Why a test that needs the real Claude Code is skipped. */
export const CLAUDE_MISSING = 'Claude Code isn’t installed here'

export const sleep = (ms: number): Promise<void> => new Promise((done) => setTimeout(done, ms))

/** A loopback port nothing listens on right now (the OS picks it, then lets it go). */
export function freePort(): Promise<number> {
  return new Promise((done, fail) => {
    const probe = createServer()
    probe.once('error', fail)
    probe.listen({ port: 0, host: '127.0.0.1' }, () => {
      const where = probe.address()
      const port = where && typeof where === 'object' ? where.port : 0
      probe.close(() => done(port))
    })
  })
}

/**
 * The daemon's three listeners for this test: the API and the local route on free loopback ports, the
 * local-network listener off. Sets HYPERNOVA_API_PORT, HYPERNOVA_LOCAL_PORT and HYPERNOVA_LAN_PORT.
 */
export async function usePorts(): Promise<{ api: number; local: number }> {
  const api = await freePort()
  const local = await freePort()
  process.env.HYPERNOVA_API_PORT = `${api}`
  process.env.HYPERNOVA_LOCAL_PORT = `${local}`
  process.env.HYPERNOVA_LAN_PORT = '0'
  return { api, local }
}

/** A new folder under the system's temporary folder, named from [prefix]; resolved through links unless [resolve] is false. */
export function scratchDir(prefix: string, resolve = true): string {
  const made = mkdtempSync(join(tmpdir(), prefix))
  return resolve ? realpathSync(made) : made
}

/**
 * Where the real Claude Code is, for the tests that drive it: HN_E2E_CLAUDE when it names a file, else the
 * usual per-user install. Undefined when neither exists. Call it before HOME is moved.
 */
export function findClaude(): string | undefined {
  const named = process.env.HN_E2E_CLAUDE
  if (named && existsSync(named)) return named
  const usual = join(homedir(), '.local', 'bin', 'claude')
  return existsSync(usual) ? usual : undefined
}

/** Takes out every variable that could point Claude Code, a provider or a daemon at something real. */
export function clearAgentEnv(): void {
  for (const name of Object.keys(process.env)) {
    if (name.startsWith('CLAUDE') || name.startsWith('ANTHROPIC') || name.startsWith('HYPERNOVA') || name.startsWith('HN_')) delete process.env[name]
  }
}

/**
 * Points the daemon, Claude Code and the shells at folders inside [scratch] (support, logs, home, zdot, tmp),
 * with Claude Code's update checks and other traffic off. [more] adds or overrides variables (CLAUDE_CONFIG_DIR,
 * CLAUDE_BIN, …).
 */
export function throwawayEnv(scratch: string, more: Record<string, string> = {}): void {
  Object.assign(process.env, {
    HYPERNOVA_SUPPORT: join(scratch, 'support'),
    HYPERNOVA_LOGS: join(scratch, 'logs'),
    HOME: join(scratch, 'home'),
    ZDOTDIR: join(scratch, 'zdot'),
    TMPDIR: join(scratch, 'tmp'),
    DISABLE_AUTOUPDATER: '1',
    CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
    ...more,
  })
}

type DeviceStore = (device: { id: string; name: string; model: string; createdAt: number; lastSeenAt: number }, token: string) => unknown

/** Pairs a test device with the store's own addDevice, seen just now. */
export function addPhone(addDevice: DeviceStore, token: string, o: { id?: string; name: string; model: string }): void {
  const now = Date.now()
  addDevice({ id: o.id ?? 'phone', name: o.name, model: o.model, createdAt: now, lastSeenAt: now }, token)
}

export type Answer = { status: number; headers: IncomingHttpHeaders; text: string; json: any }

/**
 * The headers an app sends for [method] [path]: `{ protocol: '2' }` for a path (its query left out) under
 * `/api/`, except `GET /api/health`, which needs none; `{}` for any other path (`/v1/…`, `/local/…`, `/qa…`,
 * `/hooks/…`…).
 */
export function protocolHeaders(method: string, path: string): Record<string, string> {
  const bare = path.split('?')[0]
  if (!bare.startsWith('/api/')) return {}
  if (method.toUpperCase() === 'GET' && bare === '/api/health') return {}
  return { protocol: '2' }
}

/**
 * One HTTP call to the daemon on 127.0.0.1:[port], as a paired client makes it: the headers
 * `protocolHeaders` gives for [method] and [path], a bearer [token] (none when null), a JSON body when one is given. The answer's `json` is its parsed body, or null when it was empty or
 * not JSON.
 */
export function callDaemon(port: number, token: string | null, method: string, path: string, body?: unknown): Promise<Answer> {
  const sent = body === undefined ? undefined : JSON.stringify(body)
  const headers: Record<string, string | number> = { host: `127.0.0.1:${port}`, ...protocolHeaders(method, path) }
  if (token) headers.authorization = `Bearer ${token}`
  if (sent !== undefined) {
    headers['content-type'] = 'application/json'
    headers['content-length'] = Buffer.byteLength(sent)
  }
  return new Promise((done, fail) => {
    const req = request({ host: '127.0.0.1', port, method, path, headers }, (res) => {
      const parts: Buffer[] = []
      res.on('data', (part: Buffer) => parts.push(part))
      res.on('end', () => {
        const text = Buffer.concat(parts).toString('utf8')
        let json: any = null
        if (text) {
          try {
            json = JSON.parse(text)
          } catch {
            json = null
          }
        }
        done({ status: res.statusCode ?? 0, headers: res.headers, text, json })
      })
    })
    req.on('error', fail)
    req.end(sent)
  })
}

/** callDaemon bound to one port and token: `call(method, path, body?)`, answering `{ status, json }` and the rest. */
export function phoneCalls(port: number, token: string): (method: string, path: string, body?: unknown) => Promise<Answer> {
  return (method, path, body) => callDaemon(port, token, method, path, body)
}

/**
 * A waiting function: `until(what, check, ms?)` asks [check] every [every] ms until it holds, and fails with
 * what it waited for once [ms] (default [o.ms]) have gone by. [detail] adds a line of state to that failure.
 */
export function waiter(o: { ms: number; every: number; detail?: () => string }): (what: string, check: () => unknown, ms?: number) => Promise<void> {
  return async (what, check, ms = o.ms) => {
    const started = Date.now()
    while (!(await check())) {
      if (Date.now() - started > ms) throw new Error(`gave up after ${ms} ms waiting for ${what}${o.detail ? `: ${o.detail()}` : ''}`)
      await sleep(o.every)
    }
  }
}

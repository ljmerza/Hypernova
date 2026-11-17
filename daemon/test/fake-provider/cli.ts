// Modified by Leonardo Merza, 2026. See NOTICE.
// The stand-in provider's command line: start it, or drive a running one by hand.
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { startFake, KINDS } from './server.ts'

const DEFAULT_PORT = 48279
const REAL_DAEMON_PORT = 47322
const USAGE =
  'usage: node fake-provider/cli.ts <start|setup|fault|clear|log|balance> [--port n]   ' +
  '(start [--port n] | setup [--daemon 127.0.0.1:<port>] | fault <kind> [--sid s] [--times n] [--for d] [--retry-after s] [--ms n] [--bytes n] [--window min|day] | clear | log | balance <usd|none|401>)'

class CliError extends Error {}

type Parsed = { positional: string[]; flags: Map<string, string> }

export function parseArgs(argv: string[]): Parsed {
  const positional: string[] = []
  const flags = new Map<string, string>()
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]!
    if (a.startsWith('--') && a.length > 2) {
      const eq = a.indexOf('=')
      if (eq > 0) flags.set(a.slice(2, eq), a.slice(eq + 1))
      else {
        const v = argv[i + 1]
        if (v === undefined) throw new CliError(`${a} needs a value`)
        flags.set(a.slice(2), v)
        i++
      }
    } else positional.push(a)
  }
  return { positional, flags }
}

/** A duration such as 90, 90s, 10m, 2h or 1.5h, in whole seconds. */
export function parseDuration(s: string): number {
  const m = /^(\d+(?:\.\d+)?|\.\d+)([smh]?)$/.exec(s.trim())
  if (!m) throw new CliError(`${JSON.stringify(s)} isn't a duration (use a number with an optional s, m or h, like 90s, 10m or 1.5h)`)
  const mult = m[2] === 'h' ? 3600 : m[2] === 'm' ? 60 : 1
  return Math.round(Number(m[1]) * mult)
}

function folder(env: NodeJS.ProcessEnv): string {
  if (env.HYPERNOVA_SUPPORT) return join(env.HYPERNOVA_SUPPORT, 'fake-provider')
  const uid = typeof process.getuid === 'function' ? process.getuid() : 'user'
  return join(tmpdir(), `hypernova-fake-${uid}`)
}

function portOf(flags: Map<string, string>, env: NodeJS.ProcessEnv): number {
  const raw = flags.get('port') ?? env.FAKE_PORT ?? String(DEFAULT_PORT)
  if (!/^\d+$/.test(raw) || Number(raw) > 65535) throw new CliError(`${JSON.stringify(raw)} isn't a port`)
  return Number(raw)
}

function count(flag: string, v: string): number {
  const n = Number(v)
  if (v.trim() === '' || !Number.isFinite(n) || n < 0) throw new CliError(`--${flag} wants a number ≥ 0, not ${JSON.stringify(v)}`)
  return n
}

async function readToken(dir: string): Promise<string> {
  const p = join(dir, 'token')
  try {
    return (await readFile(p, 'utf8')).trim()
  } catch {
    throw new CliError(`no token file at ${p}: is the stand-in started (node fake-provider/cli.ts start)?`)
  }
}

async function call(port: number, dir: string, method: string, path: string, body?: unknown): Promise<unknown> {
  const token = await readToken(dir)
  let res: Response
  try {
    res = await fetch(`http://127.0.0.1:${port}${path}`, {
      method,
      headers: { 'x-fake-token': token, ...(body !== undefined ? { 'content-type': 'application/json' } : {}) },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    })
  } catch (e) {
    throw new CliError(`could not reach the stand-in at 127.0.0.1:${port}: ${(e as Error).message}`)
  }
  const text = await res.text()
  let json: unknown = text
  try {
    json = JSON.parse(text)
  } catch {}
  if (res.status < 200 || res.status > 299) throw new CliError(`${method} ${path} answered ${res.status} ${JSON.stringify(json)}`)
  return json
}

export async function main(argv: string[], env: NodeJS.ProcessEnv, out: (s: string) => void): Promise<number> {
  const { positional, flags } = parseArgs(argv)
  const [cmd, ...rest] = positional
  const dir = folder(env)

  switch (cmd) {
    case 'start': {
      const port = portOf(flags, env)
      const fake = await startFake({ dir, port })
      out(`fake provider at ${fake.url} (OpenRouter-style: ${fake.url}/or), token in ${join(dir, 'token')}`)
      await new Promise<void>((resolve) => {
        // `on`, not `once`: a second signal while closing must not kill it uncleanly.
        const stop = () => resolve()
        process.on('SIGINT', stop)
        process.on('SIGTERM', stop)
      })
      fake.server.closeAllConnections()
      await fake.close()
      return 0
    }
    case 'setup': {
      const support = env.HYPERNOVA_SUPPORT
      if (!support) throw new CliError("HYPERNOVA_SUPPORT isn't set: set it to the test daemon's folder")
      const daemon = flags.get('daemon') ?? `127.0.0.1:${env.HYPERNOVA_LOCAL_PORT ?? ''}`
      const m = /^127\.0\.0\.1:(\d+)$/.exec(daemon)
      const dport = m ? Number(m[1]) : NaN
      if (!m || dport === REAL_DAEMON_PORT || dport < 1 || dport > 65535) {
        throw new CliError(`${JSON.stringify(daemon)} isn't a test daemon: name a test daemon's local port as --daemon 127.0.0.1:<port> (not ${REAL_DAEMON_PORT})`)
      }
      const port = portOf(flags, env)
      const tokenPath = join(support, 'admin-token')
      let admin: string
      try {
        admin = (await readFile(tokenPath, 'utf8')).trim()
      } catch {
        throw new CliError(`no admin token at ${tokenPath}`)
      }
      const body = {
        name: 'Fake OpenRouter',
        kind: 'openrouter',
        baseUrl: `http://127.0.0.1:${port}/or`,
        apiKey: 'fake-or-key',
        models: { default: 'fake-model', opus: 'fake-model', sonnet: 'fake-model', haiku: 'fake-model' },
      }
      let res: Response
      try {
        res = await fetch(`http://${daemon}/v1/providers`, {
          method: 'POST',
          headers: { authorization: `Bearer ${admin}`, 'content-type': 'application/json' },
          body: JSON.stringify(body),
        })
      } catch (e) {
        throw new CliError(`could not reach the daemon at ${daemon}: ${(e as Error).message}`)
      }
      const text = await res.text()
      let json: unknown = text
      try {
        json = JSON.parse(text)
      } catch {}
      if (res.status < 200 || res.status > 299) throw new CliError(`the daemon answered ${res.status} ${JSON.stringify(json)}`)
      out(`${res.status} ${JSON.stringify(json)}`)
      return 0
    }
    case 'fault': {
      const kind = rest[0]
      if (!kind || !(KINDS as readonly string[]).includes(kind)) {
        throw new CliError(`unknown fault kind ${JSON.stringify(kind ?? '')}: the kinds are ${KINDS.join(', ')}`)
      }
      const port = portOf(flags, env)
      const f: Record<string, unknown> = { kind }
      const sid = flags.get('sid')
      if (sid !== undefined) f.sid = sid
      for (const [flag, field] of [['times', 'times'], ['retry-after', 'retryAfter'], ['ms', 'ms'], ['bytes', 'bytes']] as const) {
        const v = flags.get(flag)
        if (v !== undefined) f[field] = count(flag, v)
      }
      const d = flags.get('for')
      if (d !== undefined) f.for = parseDuration(d)
      const w = flags.get('window')
      if (w !== undefined) {
        if (w !== 'min' && w !== 'day') throw new CliError(`--window is min or day, not ${JSON.stringify(w)}`)
        f.window = w
      }
      out(JSON.stringify(await call(port, dir, 'POST', '/_fake/faults', f)))
      return 0
    }
    case 'clear': {
      out(JSON.stringify(await call(portOf(flags, env), dir, 'DELETE', '/_fake/faults')))
      return 0
    }
    case 'log': {
      const r = (await call(portOf(flags, env), dir, 'GET', '/_fake/faults')) as { faults?: unknown; log?: Array<Record<string, any>> }
      out(JSON.stringify(r.faults ?? []))
      for (const l of r.log ?? []) {
        const parts = [new Date(l.at).toISOString(), l.sid === '' ? '-' : l.sid, l.method, l.path, String(l.status), `${l.ms}ms`]
        if (l.fault) parts.push(l.fault)
        out(parts.join(' '))
      }
      return 0
    }
    case 'balance': {
      const v = rest[0]
      let body: Record<string, unknown>
      if (v === '401') body = { status: 401 }
      else if (v === 'none') body = { remaining: null }
      else if (v !== undefined && v.trim() !== '' && Number.isFinite(Number(v))) body = { remaining: Number(v) }
      else throw new CliError(`balance wants a number of dollars, none or 401, not ${JSON.stringify(v ?? '')}`)
      out(JSON.stringify(await call(portOf(flags, env), dir, 'POST', '/_fake/balance', body)))
      return 0
    }
    default:
      out(USAGE)
      return 0
  }
}

if (import.meta.main) {
  main(process.argv.slice(2), process.env, (s) => process.stdout.write(s + '\n')).then(
    (code) => process.exit(code),
    (e: unknown) => {
      process.stderr.write(`${e instanceof Error ? e.message : String(e)}\n`)
      process.exit(1)
    },
  )
}

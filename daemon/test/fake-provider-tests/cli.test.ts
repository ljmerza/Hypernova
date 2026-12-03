import { test } from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { writeFile, mkdir, stat, readFile } from 'node:fs/promises'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import http from 'node:http'
import net from 'node:net'
import { start, tempDir, ctl, faultsAndLog, message, delay } from './helpers.ts'

const WORK = join(dirname(fileURLToPath(import.meta.url)), '..')
const CLI = join(WORK, 'fake-provider', 'cli.ts')

function baseEnv(extra: Record<string, string | undefined>): NodeJS.ProcessEnv {
  const env: NodeJS.ProcessEnv = { ...process.env }
  for (const k of ['HYPERNOVA_SUPPORT', 'HYPERNOVA_LOCAL_PORT', 'FAKE_PORT', 'NODE_TEST_CONTEXT']) delete env[k]
  for (const [k, v] of Object.entries(extra)) if (v !== undefined) env[k] = v
  return env
}

type Exit = { code: number | null; stdout: string; stderr: string }

/** Runs the command line with node (only ever node, on our own cli.ts). */
function run(args: string[], env: NodeJS.ProcessEnv): Promise<Exit> {
  return new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [CLI, ...args], { cwd: WORK, env, stdio: ['ignore', 'pipe', 'pipe'] })
    let stdout = ''
    let stderr = ''
    child.stdout.on('data', (c) => (stdout += c))
    child.stderr.on('data', (c) => (stderr += c))
    child.on('error', reject)
    child.on('close', (code) => resolve({ code, stdout, stderr }))
  })
}

async function unusedPort(): Promise<number> {
  const s = net.createServer()
  await new Promise<void>((r) => s.listen(0, '127.0.0.1', () => r()))
  const port = (s.address() as net.AddressInfo).port
  await new Promise<void>((r) => s.close(() => r()))
  return port
}

/** A stand-in using <support>/fake-provider, as the command line expects. */
async function withSupport() {
  const f = await start({ dir: (root) => join(root, 'support', 'fake-provider') })
  const support = join(f.root, 'support')
  return { f, support, env: baseEnv({ HYPERNOVA_SUPPORT: support, FAKE_PORT: String(f.port) }) }
}

test('cli fault adds what it says', async () => {
  const { f, support, env } = await withSupport()
  try {
    const r = await run(['fault', 'rate', '--sid', 'abc', '--times', '2', '--for', '10m', '--retry-after', '30', '--window', 'day'], env)
    assert.equal(r.code, 0, r.stderr)
    const printed = JSON.parse(r.stdout.trim())
    const { faults } = await faultsAndLog(f)
    assert.equal(faults.length, 1)
    const x = faults[0]
    assert.deepEqual(printed, { fault: x })
    assert.equal(x.kind, 'rate')
    assert.equal(x.sid, 'abc')
    assert.equal(x.times, 2)
    assert.equal(x.retryAfter, 30)
    assert.equal(x.window, 'day')
    assert.equal(x.ms, null)
    assert.equal(x.bytes, null)
    assert.ok(Math.abs(x.until - (Date.now() / 1000 + 600)) < 3, `until ${x.until}`)

    // --port instead of FAKE_PORT; other flags; flags not given are left out.
    const env2 = baseEnv({ HYPERNOVA_SUPPORT: support })
    const r2 = await run(['fault', 'slow', '--port', String(f.port), '--ms', '250', '--bytes', '12'], env2)
    assert.equal(r2.code, 0, r2.stderr)
    const y = (await faultsAndLog(f)).faults[1]
    assert.deepEqual({ ...y, id: 'x' }, { id: 'x', kind: 'slow', sid: null, times: null, until: null, retryAfter: null, ms: 250, bytes: 12, window: 'min', used: 0 })

    for (const [d, s] of [['90', 90], ['90s', 90], ['2h', 7200], ['1.5h', 5400]] as const) {
      const rr = await run(['fault', 'cut', '--for', d], env)
      assert.equal(rr.code, 0, rr.stderr)
      const u = JSON.parse(rr.stdout).fault.until
      assert.ok(Math.abs(u - (Date.now() / 1000 + s)) < 3, `${d} → ${u}`)
    }

    const c = await run(['clear'], env)
    assert.equal(c.code, 0, c.stderr)
    assert.deepEqual(JSON.parse(c.stdout), { ok: true })
    assert.deepEqual((await faultsAndLog(f)).faults, [])
  } finally {
    await f.stop()
  }
})

test('cli refuses an unknown kind, a bad duration, a bad number and a missing token file', async () => {
  const { f, support, env } = await withSupport()
  try {
    const k = await run(['fault', 'nonsense'], env)
    assert.equal(k.code, 1)
    assert.match(k.stderr, /nonsense/)
    for (const kind of ['credits', 'rate_short', 'limit_sub', 'error_event']) assert.ok(k.stderr.includes(kind), `lists ${kind}`)
    assert.equal(k.stdout, '')

    for (const bad of ['10x', 'abc', '-5', '1h30m', '']) {
      const d = await run(['fault', 'rate', '--for', bad], env)
      assert.equal(d.code, 1, bad)
      assert.match(d.stderr, /isn't a duration/)
    }
    const n = await run(['fault', 'rate', '--times', 'many'], env)
    assert.equal(n.code, 1)
    assert.ok(n.stderr.length > 0)
    assert.deepEqual((await faultsAndLog(f)).faults, [], 'nothing was added')

    const b = await run(['balance', 'lots'], env)
    assert.equal(b.code, 1)

    const missing = await run(['clear'], baseEnv({ HYPERNOVA_SUPPORT: join(support, 'nowhere'), FAKE_PORT: String(f.port) }))
    assert.equal(missing.code, 1)
    assert.match(missing.stderr, /token/)

    // A control call answered with a non-2xx status: the status and JSON on stderr.
    await writeFile(join(support, 'fake-provider', 'token'), 'wrong\n')
    const w = await run(['clear'], env)
    assert.equal(w.code, 1)
    assert.match(w.stderr, /401/)
    assert.match(w.stderr, /\{"error":"token"\}/)
  } finally {
    await f.stop()
  }
})

test('cli balance and log', async () => {
  const { f, env } = await withSupport()
  try {
    const keyData = async () => (await fetch(f.url + '/v1/key', { headers: { authorization: 'Bearer k' } })).json() as Promise<any>
    const a = await run(['balance', '1.5'], env)
    assert.equal(a.code, 0, a.stderr)
    assert.equal(JSON.parse(a.stdout).balance.remaining, 1.5)
    assert.equal((await keyData()).data.limit_remaining, 1.5)
    const b = await run(['balance', 'none'], env)
    assert.equal(b.code, 0, b.stderr)
    assert.equal(JSON.parse(b.stdout).balance.remaining, null)
    assert.equal((await keyData()).data.limit, null)
    const c = await run(['balance', '401'], env)
    assert.equal(c.code, 0, c.stderr)
    assert.deepEqual(JSON.parse(c.stdout), { balance: { status: 401 } })
    assert.equal((await fetch(f.url + '/v1/key', { headers: { authorization: 'Bearer k' } })).status, 401)

    await ctl(f, 'POST', '/_fake/faults', { kind: 'overloaded', times: 1 })
    await (await message(f, { sid: 'abcdefghijkl' })).text()
    await (await fetch(f.url + '/api/hello')).text()
    const { log, faults } = await faultsAndLog(f)
    const l = await run(['log'], env)
    assert.equal(l.code, 0, l.stderr)
    const lines = l.stdout.trimEnd().split('\n')
    assert.deepEqual(JSON.parse(lines[0]!), faults)
    assert.equal(lines.length, 1 + log.length)
    assert.equal(log.length, 3 + 2, 'three /v1/key calls, the message, the hello')
    const last = lines.slice(-2)
    assert.match(last[0]!, new RegExp(`^\\d{4}-\\d\\d-\\d\\dT\\S+Z abcdefgh POST /v1/messages 529 \\d+ms ${faults[0].id}$`))
    assert.match(last[1]!, /^\d{4}-\d\d-\d\dT\S+Z \S+ GET \/api\/hello 200 \d+ms$/)
  } finally {
    await f.stop()
  }
})

test('cli with nothing or an unknown command prints a usage line and exits 0', async () => {
  const t = await tempDir()
  try {
    for (const args of [[], ['what']]) {
      const r = await run(args, baseEnv({ HYPERNOVA_SUPPORT: t.root }))
      assert.equal(r.code, 0)
      assert.equal(r.stdout.trimEnd().split('\n').length, 1)
      for (const c of ['start', 'setup', 'fault', 'clear', 'log', 'balance']) assert.ok(r.stdout.includes(c))
    }
  } finally {
    await t.done()
  }
})

test('cli setup refuses the real daemon, a non-loopback daemon and a missing HYPERNOVA_SUPPORT', async () => {
  const t = await tempDir()
  try {
    await writeFile(join(t.root, 'admin-token'), 'adm\n')
    const env = baseEnv({ HYPERNOVA_SUPPORT: t.root })
    const real = await run(['setup', '--daemon', '127.0.0.1:47322'], env)
    assert.equal(real.code, 1)
    assert.match(real.stderr, /test daemon/)
    const realEnv = await run(['setup'], baseEnv({ HYPERNOVA_SUPPORT: t.root, HYPERNOVA_LOCAL_PORT: '47322' }))
    assert.equal(realEnv.code, 1)
    for (const d of ['10.0.0.1:4000', 'localhost:4000', '0.0.0.0:4000', 'example.com:80', '127.0.0.1', '127.0.0.1:', '127.0.0.1:80/x', 'http://127.0.0.1:4000']) {
      const r = await run(['setup', '--daemon', d], env)
      assert.equal(r.code, 1, d)
      assert.match(r.stderr, /test daemon/)
    }
    const noPort = await run(['setup'], env)
    assert.equal(noPort.code, 1)
    const noSupport = await run(['setup', '--daemon', '127.0.0.1:4000'], baseEnv({}))
    assert.equal(noSupport.code, 1)
    assert.match(noSupport.stderr, /HYPERNOVA_SUPPORT/)
  } finally {
    await t.done()
  }
})

test('cli setup sends exactly the request given to a test daemon on loopback', async () => {
  const t = await tempDir()
  const got: Array<{ method?: string; url?: string; headers: http.IncomingHttpHeaders; body: string }> = []
  const daemon = http.createServer((req, res) => {
    let body = ''
    req.on('data', (c) => (body += c))
    req.on('end', () => {
      got.push({ method: req.method, url: req.url, headers: req.headers, body })
      res.writeHead(201, { 'content-type': 'application/json' })
      res.end(JSON.stringify({ provider: { id: 'p1' } }))
    })
  })
  await new Promise<void>((r) => daemon.listen(0, '127.0.0.1', () => r()))
  const dport = (daemon.address() as net.AddressInfo).port
  try {
    await writeFile(join(t.root, 'admin-token'), '  the-admin-token \n')
    const expected = (port: number) => ({
      name: 'Fake OpenRouter',
      kind: 'openrouter',
      baseUrl: `http://127.0.0.1:${port}/or`,
      apiKey: 'fake-or-key',
      models: { default: 'fake-model', opus: 'fake-model', sonnet: 'fake-model', haiku: 'fake-model' },
    })
    const r = await run(['setup', '--daemon', `127.0.0.1:${dport}`], baseEnv({ HYPERNOVA_SUPPORT: t.root, FAKE_PORT: '40123' }))
    assert.equal(r.code, 0, r.stderr)
    assert.equal(got.length, 1)
    assert.equal(got[0]!.method, 'POST')
    assert.equal(got[0]!.url, '/v1/providers')
    assert.equal(got[0]!.headers.authorization, 'Bearer the-admin-token')
    assert.deepEqual(JSON.parse(got[0]!.body), expected(40123))
    assert.equal(r.stdout.trimEnd().split('\n').length, 1)
    assert.match(r.stdout, /201/)
    assert.ok(r.stdout.includes('{"provider":{"id":"p1"}}'))

    // The daemon from HYPERNOVA_LOCAL_PORT, the stand-in's port from --port, or the default.
    const r2 = await run(['setup', '--port', '40999'], baseEnv({ HYPERNOVA_SUPPORT: t.root, HYPERNOVA_LOCAL_PORT: String(dport) }))
    assert.equal(r2.code, 0, r2.stderr)
    assert.deepEqual(JSON.parse(got[1]!.body), expected(40999))
    const r3 = await run(['setup'], baseEnv({ HYPERNOVA_SUPPORT: t.root, HYPERNOVA_LOCAL_PORT: String(dport) }))
    assert.equal(r3.code, 0, r3.stderr)
    assert.deepEqual(JSON.parse(got[2]!.body), expected(48279))
  } finally {
    daemon.closeAllConnections()
    await new Promise<void>((r) => daemon.close(() => r()))
    await t.done()
  }
})

test('cli start on a free port answers /api/hello and exits 0 on SIGTERM', async () => {
  const t = await tempDir()
  const port = await unusedPort()
  const support = join(t.root, 'support')
  await mkdir(support)
  const child = spawn(process.execPath, [CLI, 'start', '--port', String(port)], {
    cwd: WORK,
    env: baseEnv({ HYPERNOVA_SUPPORT: support }),
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  let stdout = ''
  let stderr = ''
  child.stdout.on('data', (c) => (stdout += c))
  child.stderr.on('data', (c) => (stderr += c))
  const exited = new Promise<number | null>((r) => child.on('close', (code) => r(code)))
  try {
    for (let i = 0; i < 100 && !stdout.includes('\n'); i++) await delay(50)
    assert.ok(stdout.includes(`http://127.0.0.1:${port}`), stdout + stderr)
    assert.ok(stdout.includes(`http://127.0.0.1:${port}/or`))
    const tokenFile = join(support, 'fake-provider', 'token')
    assert.ok(stdout.includes(tokenFile))
    assert.equal((await stat(tokenFile)).mode & 0o777, 0o600)
    const r = await fetch(`http://127.0.0.1:${port}/api/hello`)
    assert.deepEqual(await r.json(), { ok: true })
    // A request still waiting on a slow fault: the stop must not hang on it.
    const token = (await readFile(tokenFile, 'utf8')).trim()
    const fakeLike = { url: `http://127.0.0.1:${port}`, token, port, server: null as any, close: async () => {} }
    assert.equal((await ctl(fakeLike, 'POST', '/_fake/faults', { kind: 'slow' })).status, 200)
    const pending = message(fakeLike).then((x) => x.text()).catch(() => 'dropped')
    await delay(100)
    child.kill('SIGTERM')
    assert.equal(await pending, 'dropped')
    assert.equal(await exited, 0)
  } finally {
    // Only if it is still running (a failed assertion above): stop the child we started.
    if (child.exitCode === null && child.signalCode === null) child.kill('SIGTERM')
    await exited
    await t.done()
  }
})
